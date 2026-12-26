package com.skyblockexp.ezeconomy.service.ledger;

import com.skyblockexp.ezeconomy.api.ledger.LedgerCategory;
import com.skyblockexp.ezeconomy.api.ledger.LedgerEntry;
import com.skyblockexp.ezeconomy.api.ledger.LedgerPage;
import com.skyblockexp.ezeconomy.api.ledger.LedgerQuery;
import com.skyblockexp.ezeconomy.api.ledger.LedgerStore;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Runs every ledger read and write on one background thread. Using a single thread keeps entries in
 * the order they were recorded, and a query queued after a write always sees that write.
 *
 * <p>The store is looked up for every operation, so it follows the storage provider when that is
 * reloaded. When it is not the {@code legacyStore}, files written by the earlier file-based ledger
 * are copied into it once and the old folder is renamed.
 */
public final class DefaultLedgerService implements LedgerService {
    private static final int IMPORT_PAGE = LedgerQuery.MAX_PAGE_SIZE;

    private final Supplier<LedgerStore> storeSupplier;
    private final LedgerStore legacyStore;
    private final Path legacyDir;
    private final Logger logger;
    private final boolean enabled;
    private static final int WRITE_BATCH = 100;
    private final Queue<LedgerEntry> unwritten = new ConcurrentLinkedQueue<>();
    private LedgerStore importedInto; // only touched on the executor thread
    private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "EzEconomy-Ledger");
        thread.setDaemon(true);
        return thread;
    });

    /** Uses one fixed store; there is nothing to import. */
    public DefaultLedgerService(LedgerStore store, Logger logger, boolean enabled) {
        this(() -> store, store, null, logger, enabled);
    }

    /**
     * @param legacyStore the file ledger of earlier versions, read once to import into another store
     * @param legacyDir   folder of that file ledger, or {@code null} when there is none to import
     */
    public DefaultLedgerService(Supplier<LedgerStore> storeSupplier, LedgerStore legacyStore, Path legacyDir,
                                Logger logger, boolean enabled) {
        this.storeSupplier = storeSupplier;
        this.legacyStore = legacyStore;
        this.legacyDir = legacyDir;
        this.logger = logger;
        this.enabled = enabled;
    }

    @Override
    public boolean isEnabled() { return enabled; }

    @Override
    public void record(UUID account, String currency, BigDecimal amount, BigDecimal balanceAfter,
                       LedgerCategory category, String counterparty) {
        record(account, currency, amount, balanceAfter, category, counterparty, null);
    }

    @Override
    public void record(UUID account, String currency, BigDecimal amount, BigDecimal balanceAfter,
                       LedgerCategory category, String counterparty, String details) {
        if (!enabled || account == null || currency == null || amount == null || amount.signum() == 0) return;
        LedgerEntry entry = new LedgerEntry(account, currency.toLowerCase(), amount, balanceAfter,
                category, counterparty, details, System.currentTimeMillis());
        unwritten.add(entry);
        try {
            executor.execute(this::writeUnwritten);
        } catch (RejectedExecutionException ignored) {
            // Shutting down: nothing left to record into.
        }
    }

    /**
     * Saves everything recorded so far in as few commits as the store allows. Each record() queues
     * one run, so a query queued after a write still sees it; later runs often find nothing to do.
     */
    private void writeUnwritten() {
        while (!unwritten.isEmpty()) {
            List<LedgerEntry> batch = new ArrayList<>();
            for (LedgerEntry e; batch.size() < WRITE_BATCH && (e = unwritten.poll()) != null; ) batch.add(e);
            try {
                currentStore().appendAll(batch);
            } catch (IOException | RuntimeException ex) {
                logger.log(Level.WARNING, "[EzEconomy] Could not write " + batch.size() + " ledger entries", ex);
            }
        }
    }

    @Override
    public CompletableFuture<LedgerPage> query(UUID account, LedgerQuery query) {
        CompletableFuture<LedgerPage> result = new CompletableFuture<>();
        try {
            executor.execute(() -> {
                try {
                    result.complete(currentStore().query(account, query));
                } catch (IOException | RuntimeException ex) {
                    logger.log(Level.WARNING, "[EzEconomy] Could not read ledger for " + account, ex);
                    result.complete(empty(query));
                }
            });
        } catch (RejectedExecutionException ex) {
            result.complete(empty(query));
        }
        return result;
    }

    @Override
    public CompletableFuture<LedgerPage> queryAll(LedgerQuery query) {
        CompletableFuture<LedgerPage> result = new CompletableFuture<>();
        try {
            executor.execute(() -> {
                try {
                    result.complete(currentStore().queryAll(query));
                } catch (IOException | RuntimeException ex) {
                    logger.log(Level.WARNING, "[EzEconomy] Could not read the audit log", ex);
                    result.complete(empty(query));
                }
            });
        } catch (RejectedExecutionException ex) {
            result.complete(empty(query));
        }
        return result;
    }

    private static LedgerPage empty(LedgerQuery query) {
        return new LedgerPage(Collections.<LedgerEntry>emptyList(), query.getPage(), query.getPageSize(), 0);
    }

    private LedgerStore currentStore() {
        LedgerStore store = storeSupplier.get();
        if (store != importedInto) {
            importedInto = store;
            importLegacyFiles(store);
        }
        return store;
    }

    /** Copies the entries of the old file ledger into {@code target}, then renames the old folder. */
    private void importLegacyFiles(LedgerStore target) {
        if (legacyDir == null || target == legacyStore || !Files.isDirectory(legacyDir)) return;
        List<Path> files = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(legacyDir, "*.log")) {
            for (Path p : stream) files.add(p);
        } catch (IOException ex) {
            logger.log(Level.WARNING, "[EzEconomy] Could not list the old ledger files", ex);
            return;
        }
        if (files.isEmpty()) return;
        int imported = 0;
        try {
            for (Path file : files) {
                UUID account = accountOf(file);
                if (account == null) continue;
                List<LedgerEntry> all = new ArrayList<>();
                for (int page = 1; ; page++) {
                    LedgerPage p = legacyStore.query(account, new LedgerQuery(null, null, page, IMPORT_PAGE));
                    all.addAll(p.getEntries());
                    if (!p.hasNext()) break;
                }
                Collections.reverse(all); // oldest first, so the new store keeps the original order
                for (LedgerEntry entry : all) target.append(entry);
                imported += all.size();
            }
            Path done = legacyDir.resolveSibling(legacyDir.getFileName() + ".imported");
            for (int i = 2; Files.exists(done); i++) {
                done = legacyDir.resolveSibling(legacyDir.getFileName() + ".imported-" + i);
            }
            Files.move(legacyDir, done);
            logger.info("[EzEconomy] Imported " + imported + " transaction history entries into the storage backend.");
        } catch (IOException | RuntimeException ex) {
            // The folder stays in place, so the import is retried the next time the store changes.
            importedInto = null;
            logger.log(Level.WARNING, "[EzEconomy] Importing the old transaction history failed", ex);
        }
    }

    private static UUID accountOf(Path file) {
        String name = file.getFileName().toString();
        try {
            return UUID.fromString(name.substring(0, name.length() - ".log".length()));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    @Override
    public void shutdown() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(15, TimeUnit.SECONDS)) {
                logger.warning("[EzEconomy] Gave up writing transaction history; " + unwritten.size()
                        + " entries were not saved.");
                executor.shutdownNow();
            }
        } catch (InterruptedException ex) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
