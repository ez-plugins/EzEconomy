package com.skyblockexp.ezeconomy.ledger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.skyblockexp.ezeconomy.api.ledger.LedgerCategory;
import com.skyblockexp.ezeconomy.api.ledger.LedgerPage;
import com.skyblockexp.ezeconomy.api.ledger.LedgerQuery;
import com.skyblockexp.ezeconomy.service.ledger.DefaultLedgerService;
import com.skyblockexp.ezeconomy.service.ledger.LedgerContext;
import com.skyblockexp.ezeconomy.storage.ledger.FileLedgerStore;
import com.skyblockexp.ezeconomy.api.ledger.LedgerStore;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.UUID;
import java.util.logging.Logger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DefaultLedgerServiceTest {
    @TempDir Path dir;
    private final UUID account = UUID.randomUUID();
    private DefaultLedgerService service;

    @AfterEach
    void tearDown() {
        if (service != null) service.shutdown();
    }

    private DefaultLedgerService create(boolean enabled) {
        service = new DefaultLedgerService(new FileLedgerStore(dir, 1000), Logger.getAnonymousLogger(), enabled);
        return service;
    }

    @Test
    void query_afterRecord_seesTheEntryBecauseWritesAreOrdered() throws Exception {
        create(true).record(account, "Dollar", new BigDecimal("-5"), new BigDecimal("95"), LedgerCategory.PAY, "Steve");

        LedgerPage page = service.query(account, LedgerQuery.firstPage()).get();

        assertEquals(1, page.getTotalEntries());
        assertEquals("dollar", page.getEntries().get(0).getCurrency());
        assertEquals(new BigDecimal("-5"), page.getEntries().get(0).getAmount());
    }

    @Test
    void record_whenDisabled_storesNothing() throws Exception {
        create(false).record(account, "dollar", BigDecimal.ONE, null, LedgerCategory.ADMIN, "console");

        assertEquals(0, service.query(account, LedgerQuery.firstPage()).get().getTotalEntries());
    }

    @Test
    void record_zeroAmount_isIgnored() throws Exception {
        create(true).record(account, "dollar", BigDecimal.ZERO, null, LedgerCategory.ADMIN, "console");

        assertEquals(0, service.query(account, LedgerQuery.firstPage()).get().getTotalEntries());
    }

    @Test
    void record_whenStoreFails_doesNotThrowAndLaterWritesStillWork() throws Exception {
        final boolean[] failNext = {true};
        LedgerStore flaky = new LedgerStore() {
            private final FileLedgerStore real = new FileLedgerStore(dir, 1000);
            @Override public void append(com.skyblockexp.ezeconomy.api.ledger.LedgerEntry entry) throws IOException {
                if (failNext[0]) { failNext[0] = false; throw new IOException("disk full"); }
                real.append(entry);
            }
            @Override public LedgerPage query(UUID a, LedgerQuery q) throws IOException { return real.query(a, q); }
            @Override public LedgerPage queryAll(LedgerQuery q) throws IOException { return real.queryAll(q); }
        };
        service = new DefaultLedgerService(flaky, Logger.getAnonymousLogger(), true);

        service.record(account, "dollar", BigDecimal.ONE, null, LedgerCategory.PAY, "lost");
        service.record(account, "dollar", BigDecimal.TEN, null, LedgerCategory.PAY, "kept");

        LedgerPage page = service.query(account, LedgerQuery.firstPage()).get();
        assertEquals(1, page.getTotalEntries());
        assertEquals("kept", page.getEntries().get(0).getCounterparty());
    }

    /** Each commit is slow on a real disk; a burst must still be saved before shutdown gives up. */
    @Test
    void shutdown_afterABurstOnASlowStore_savesEveryEntry() throws Exception {
        final java.util.List<com.skyblockexp.ezeconomy.api.ledger.LedgerEntry> saved =
                java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        LedgerStore slow = new LedgerStore() {
            @Override public void append(com.skyblockexp.ezeconomy.api.ledger.LedgerEntry entry) {
                commit();
                saved.add(entry);
            }
            public void appendAll(java.util.List<com.skyblockexp.ezeconomy.api.ledger.LedgerEntry> entries) {
                commit();
                saved.addAll(entries);
            }
            private void commit() {
                try { Thread.sleep(50); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
            @Override public LedgerPage query(UUID a, LedgerQuery q) { throw new UnsupportedOperationException(); }
            @Override public LedgerPage queryAll(LedgerQuery q) { throw new UnsupportedOperationException(); }
        };
        service = new DefaultLedgerService(slow, Logger.getAnonymousLogger(), true);
        for (int i = 1; i <= 400; i++) {
            service.record(account, "dollar", BigDecimal.valueOf(i), null, LedgerCategory.SHOP, "Shop");
        }

        service.shutdown();

        assertEquals(400, saved.size());
        assertEquals(BigDecimal.valueOf(1), saved.get(0).getAmount());
        assertEquals(BigDecimal.valueOf(400), saved.get(399).getAmount());
    }

    @Test
    void query_afterShutdown_completesWithAnEmptyPage() throws Exception {
        create(true).shutdown();

        assertEquals(0, service.query(account, LedgerQuery.firstPage()).get().getTotalEntries());
    }

    @Test
    void ledgerContext_suppressesOnlyInsideTheBlockAndRestores() {
        assertTrue(!LedgerContext.isSuppressed());

        LedgerContext.suppressed(() -> {
            assertTrue(LedgerContext.isSuppressed());
            LedgerContext.suppressed(() -> assertTrue(LedgerContext.isSuppressed()));
            assertTrue(LedgerContext.isSuppressed());
        });

        assertTrue(!LedgerContext.isSuppressed());
    }

    @Test
    void whenTheStoreIsNotTheLegacyFileLedger_oldFilesAreImportedOnceAndTheFolderRenamed() throws Exception {
        Path legacyDir = dir.resolve("ledger");
        FileLedgerStore legacy = new FileLedgerStore(legacyDir, 1000);
        legacy.append(new com.skyblockexp.ezeconomy.api.ledger.LedgerEntry(account, "dollar", BigDecimal.ONE, null, LedgerCategory.PAY, "first", 1));
        legacy.append(new com.skyblockexp.ezeconomy.api.ledger.LedgerEntry(account, "dollar", BigDecimal.TEN, null, LedgerCategory.PAY, "second", 2));
        FileLedgerStore target = new FileLedgerStore(dir.resolve("db"), 1000);
        service = new DefaultLedgerService(() -> target, legacy, legacyDir, Logger.getAnonymousLogger(), true);

        LedgerPage page = service.query(account, LedgerQuery.firstPage()).get();

        assertEquals(2, page.getTotalEntries());
        assertEquals("second", page.getEntries().get(0).getCounterparty());
        assertTrue(!java.nio.file.Files.exists(legacyDir));
        assertTrue(java.nio.file.Files.exists(dir.resolve("ledger.imported")));
        assertEquals(2, service.query(account, LedgerQuery.firstPage()).get().getTotalEntries());
    }

    @Test
    void whenTheStoreIsTheLegacyFileLedger_nothingIsImportedOrRenamed() throws Exception {
        Path legacyDir = dir.resolve("ledger");
        FileLedgerStore legacy = new FileLedgerStore(legacyDir, 1000);
        service = new DefaultLedgerService(() -> legacy, legacy, legacyDir, Logger.getAnonymousLogger(), true);
        service.record(account, "dollar", BigDecimal.ONE, null, LedgerCategory.PAY, "x", "rate 1");

        LedgerPage page = service.query(account, LedgerQuery.firstPage()).get();

        assertEquals(1, page.getTotalEntries());
        assertEquals("rate 1", page.getEntries().get(0).getDetails());
        assertTrue(java.nio.file.Files.exists(legacyDir));
    }
}
