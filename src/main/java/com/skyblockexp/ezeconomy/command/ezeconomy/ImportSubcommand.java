package com.skyblockexp.ezeconomy.command.ezeconomy;

import com.skyblockexp.ezeconomy.api.ledger.LedgerCategory;
import com.skyblockexp.ezeconomy.api.ledger.LedgerQuery;
import com.skyblockexp.ezeconomy.api.storage.StorageProvider;
import com.skyblockexp.ezeconomy.command.Subcommand;
import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.service.BalanceTransferService;
import com.skyblockexp.ezeconomy.service.ExternalEconomySource;
import com.skyblockexp.ezeconomy.service.ledger.LedgerRecorder;
import com.skyblockexp.ezeconomy.storage.YMLStorageProvider;
import com.skyblockexp.ezeconomy.util.Currencies;
import com.skyblockexp.ezeconomy.util.MessageUtils;
import com.skyblockexp.ezeconomy.util.PlayerLookup;
import com.skyblockexp.ezeconomy.util.scheduler.PlatformScheduler;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

/**
 * {@code /ezeconomy import <file|essentials|cmi|xconomy> [confirm]}. Without {@code confirm} it only
 * shows what would be added. Accounts that already have a balance in a currency keep it.
 */
public class ImportSubcommand implements Subcommand {
    private static final int LINES_SHOWN = 10;
    private static final int BATCH = 500;
    /** Progress goes to the log every this many batches. */
    private static final int BATCHES_PER_REPORT = 50;

    private final EzEconomyPlugin plugin;
    /** Two imports at once would both see an account as missing and add its balance twice. */
    private final AtomicBoolean running = new AtomicBoolean();

    public ImportSubcommand(EzEconomyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean execute(CommandSender sender, String[] args) {
        if (!sender.hasPermission("ezeconomy.import")) {
            MessageUtils.send(sender, plugin, "no_permission");
            return true;
        }
        if (args.length < 1 || args.length > 2 || (args.length == 2 && !args[1].equalsIgnoreCase("confirm"))) {
            MessageUtils.send(sender, plugin, "usage_import");
            return true;
        }
        ExternalEconomySource source = ExternalEconomySource.byName(args[0]);
        String name = source != null ? source.getCommandName() : TransferFiles.fileName(args[0]);
        if (name == null) {
            MessageUtils.send(sender, plugin, "transfer_invalid_file");
            return true;
        }
        Path file = source != null ? null : TransferFiles.folder(plugin).resolve(name);
        if (file != null && !Files.isRegularFile(file)) {
            MessageUtils.send(sender, plugin, "import_not_found", Map.of("file", name));
            return true;
        }
        StorageProvider storage = plugin.getStorageOrWarn();
        if (storage == null) {
            MessageUtils.send(sender, plugin, "storage_unavailable");
            return true;
        }
        if (!running.compareAndSet(false, true)) {
            MessageUtils.send(sender, plugin, "import_running");
            return true;
        }
        boolean confirm = args.length == 2;
        Set<String> currencies = Currencies.active(plugin);
        String defaultCurrency = plugin.getDefaultCurrency();
        PlatformScheduler.runTaskAsync(plugin, () -> {
            try {
                List<String> lines;
                try {
                    lines = source == null ? Files.readAllLines(file, StandardCharsets.UTF_8)
                            : source.readLines(plugin.getDataFolder().getAbsoluteFile().getParentFile());
                } catch (IOException | SQLException ex) {
                    if (source == null) throw ex;
                    plugin.getLogger().warning("Could not read " + name + " data: " + ex.getMessage());
                    MessageUtils.send(sender, plugin, "import_source_failed",
                            Map.of("source", name, "reason", String.valueOf(ex.getMessage())));
                    return;
                }
                run(sender, storage, lines, source != null, name, currencies, defaultCurrency, confirm);
            } catch (IOException | SQLException | RuntimeException ex) {
                plugin.getLogger().severe("Balance import failed: " + ex);
                MessageUtils.send(sender, plugin, "transfer_failed");
            } finally {
                running.set(false);
            }
        });
        return true;
    }

    private void run(CommandSender sender, StorageProvider storage, List<String> lines, boolean fromPlugin,
                     String name, Set<String> currencies, String defaultCurrency, boolean confirm) {
        Map<String, UUID> byName = new HashMap<>();
        storage.getKnownPlayers().forEach((id, known) -> byName.put(known.toLowerCase(Locale.ROOT), id));
        BalanceTransferService.Plan plan = BalanceTransferService.plan(storage, lines, currencies, defaultCurrency,
                player -> {
                    UUID known = byName.get(player.toLowerCase(Locale.ROOT));
                    return known != null ? known
                            : PlayerLookup.findByName(player).map(OfflinePlayer::getUniqueId).orElse(null);
                });
        if (storage instanceof YMLStorageProvider
                && plan.getEntries().stream().anyMatch(e -> !((YMLStorageProvider) storage).canStore(e.getAccount()))) {
            MessageUtils.send(sender, plugin, "import_username_files");
            return;
        }

        if (!plan.getInvalidLines().isEmpty()) {
            // Line numbers mean nothing for another plugin's data, so name the accounts instead.
            MessageUtils.send(sender, plugin, fromPlugin ? "import_invalid_accounts" : "import_invalid", Map.of(
                    "count", String.valueOf(plan.getInvalidLines().size()),
                    "lines", plan.getInvalidLines().stream().limit(LINES_SHOWN)
                            .map(number -> fromPlugin ? describe(lines.get(number - 1)) : String.valueOf(number))
                            .collect(Collectors.joining(", "))));
        }
        Map<String, String> counts = Map.of("count", String.valueOf(plan.getEntries().size()),
                "skipped", String.valueOf(plan.getExisting()), "file", name);
        if (!confirm) {
            MessageUtils.send(sender, plugin, "import_preview", counts);
            return;
        }
        write(sender, storage, plan.getEntries(), name, counts);
    }

    /** Adds the planned balances in batches, stopping if the plugin is disabled. */
    private void write(CommandSender sender, StorageProvider storage, List<BalanceTransferService.Entry> entries,
                       String name, Map<String, String> counts) {
        int imported = 0;
        int failed = 0;
        for (int from = 0; from < entries.size() && plugin.isEnabled(); from += BATCH) {
            List<BalanceTransferService.Entry> batch = entries.subList(from, Math.min(entries.size(), from + BATCH));
            List<BalanceTransferService.Entry> written = new ArrayList<>(batch.size());
            List<BalanceTransferService.Entry> refused = new ArrayList<>();
            synchronized (plugin.getBulkWriteLock()) {
                if (!plugin.isEnabled()) break;
                storage.runBatch(() -> {
                    for (BalanceTransferService.Entry entry : batch) {
                        if (!plugin.isEnabled()) return;
                        // Added rather than set, so money that arrived since the plan was made is kept.
                        boolean added = storage.depositAndGetBalance(entry.getAccount(), entry.getCurrency(),
                                entry.getBalance()).isSuccess();
                        (added ? written : refused).add(entry);
                    }
                });
                // Recorded after the commit, so history never lists money that was rolled back.
                for (BalanceTransferService.Entry entry : written) {
                    LedgerRecorder.record(plugin, entry.getAccount(), entry.getCurrency(), entry.getBalance(),
                            LedgerCategory.ADMIN, sender.getName(), "imported from " + name);
                }
                // A read is queued behind those writes, so this waits for them. It keeps the history
                // writer from falling behind, where a shutdown would drop what it had not written.
                if (!written.isEmpty()) {
                    plugin.getLedgerService().query(written.get(0).getAccount(), new LedgerQuery(null, null, 1, 1)).join();
                }
            }
            imported += written.size();
            failed += refused.size();
            if ((from / BATCH + 1) % BATCHES_PER_REPORT == 0 && plugin.isEnabled()) {
                plugin.getLogger().info("Importing " + name + ": " + (imported + failed) + "/" + entries.size());
            }
        }
        if (imported + failed < entries.size()) {
            plugin.getLogger().warning("Import of " + name + " stopped by shutdown after " + imported + " of "
                    + entries.size() + " balances. Run it again to add the rest.");
            return;
        }
        if (failed > 0) {
            MessageUtils.send(sender, plugin, "import_failed_rows", Map.of("count", String.valueOf(failed)));
        }
        MessageUtils.send(sender, plugin, "import_done", Map.of("count", String.valueOf(imported),
                "skipped", counts.get("skipped"), "file", name));
    }

    private static String describe(String line) {
        String[] columns = line.split(",", -1);
        return columns[1].isEmpty() ? columns[0] : columns[1];
    }
}
