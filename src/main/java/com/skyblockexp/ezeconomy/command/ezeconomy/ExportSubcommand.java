package com.skyblockexp.ezeconomy.command.ezeconomy;

import com.skyblockexp.ezeconomy.api.storage.StorageProvider;
import com.skyblockexp.ezeconomy.command.Subcommand;
import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.service.BalanceTransferService;
import com.skyblockexp.ezeconomy.util.Currencies;
import com.skyblockexp.ezeconomy.util.MessageUtils;
import com.skyblockexp.ezeconomy.util.scheduler.PlatformScheduler;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** {@code /ezeconomy export [file]}: writes all balances to a CSV file in the exports folder. */
public class ExportSubcommand implements Subcommand {
    private final EzEconomyPlugin plugin;

    public ExportSubcommand(EzEconomyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean execute(CommandSender sender, String[] args) {
        if (!sender.hasPermission("ezeconomy.export")) {
            MessageUtils.send(sender, plugin, "no_permission");
            return true;
        }
        if (args.length > 1) {
            MessageUtils.send(sender, plugin, "usage_export");
            return true;
        }
        String name = TransferFiles.fileName(args.length == 1 ? args[0]
                : "balances-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")));
        if (name == null) {
            MessageUtils.send(sender, plugin, "transfer_invalid_file");
            return true;
        }
        StorageProvider storage = plugin.getStorageOrWarn();
        if (storage == null) {
            MessageUtils.send(sender, plugin, "storage_unavailable");
            return true;
        }
        Set<String> currencies = Currencies.active(plugin);
        PlatformScheduler.runTaskAsync(plugin, () -> export(sender, storage, currencies, name));
        return true;
    }

    private void export(CommandSender sender, StorageProvider storage, Set<String> currencies, String name) {
        try {
            Path folder = TransferFiles.folder(plugin);
            Files.createDirectories(folder);
            Map<UUID, String> known = storage.getKnownPlayers();
            int count = BalanceTransferService.export(storage, currencies,
                    id -> known.containsKey(id) ? known.get(id) : Bukkit.getOfflinePlayer(id).getName(),
                    folder.resolve(name));
            MessageUtils.send(sender, plugin, "export_done", Map.of("count", String.valueOf(count), "file", name));
        } catch (FileAlreadyExistsException ex) {
            MessageUtils.send(sender, plugin, "export_exists", Map.of("file", name));
        } catch (IOException | RuntimeException ex) {
            plugin.getLogger().severe("Balance export failed: " + ex);
            MessageUtils.send(sender, plugin, "transfer_failed");
        }
    }
}
