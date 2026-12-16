package com.skyblockexp.ezeconomy.command.ezeconomy;

import com.skyblockexp.ezeconomy.command.Subcommand;
import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.core.MessageProvider;
import com.skyblockexp.ezeconomy.storage.MongoDBStorageProvider;
import com.skyblockexp.ezeconomy.storage.MySQLStorageProvider;
import com.skyblockexp.ezeconomy.storage.SQLiteStorageProvider;
import com.skyblockexp.ezeconomy.storage.YMLStorageProvider;
import org.bukkit.command.CommandSender;

import java.util.Map;
import java.util.Set;

/**
 * Handles the /ezeconomy cleanup subcommand.
 */
public class CleanupSubcommand implements Subcommand {
    private final EzEconomyPlugin plugin;

    public CleanupSubcommand(EzEconomyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean execute(CommandSender sender, String[] args) {
        if (!sender.hasPermission("ezeconomy.admin.cleanup")) {
            com.skyblockexp.ezeconomy.util.MessageUtils.send(sender, plugin, "no_permission");
            return true;
        }
        Object storage = plugin.getStorageOrWarn();
        Set<String> orphaned = new java.util.HashSet<>();
        // Preview orphaned entries/files
        if (storage instanceof YMLStorageProvider) {
            orphaned = ((YMLStorageProvider) storage).previewOrphanedPlayers();
        } else if (storage instanceof MySQLStorageProvider) {
            orphaned = ((MySQLStorageProvider) storage).previewOrphanedPlayers();
        } else if (storage instanceof SQLiteStorageProvider) {
            orphaned = ((SQLiteStorageProvider) storage).previewOrphanedPlayers();
        } else if (storage instanceof MongoDBStorageProvider) {
            orphaned = ((MongoDBStorageProvider) storage).previewOrphanedPlayers();
        }
        if (orphaned.isEmpty()) {
            com.skyblockexp.ezeconomy.util.MessageUtils.send(sender, plugin, "cleanup_preview_empty");
        } else {
            com.skyblockexp.ezeconomy.util.MessageUtils.send(sender, plugin, "cleanup_preview", Map.of("entries", String.join(", ", orphaned)));
        }
        // Deleting is irreversible: show what would go and wait for the confirmation.
        if (args.length < 1 || !args[0].equalsIgnoreCase("confirm")) {
            if (!orphaned.isEmpty()) {
                com.skyblockexp.ezeconomy.util.MessageUtils.send(sender, plugin, "cleanup_confirm");
            }
            return true;
        }

        // Actual cleanup
        Set<String> removed = new java.util.HashSet<>();
        if (storage instanceof YMLStorageProvider) {
            removed = ((YMLStorageProvider) storage).cleanupOrphanedPlayers();
        } else if (storage instanceof MySQLStorageProvider) {
            removed = ((MySQLStorageProvider) storage).cleanupOrphanedPlayers();
        } else if (storage instanceof SQLiteStorageProvider) {
            removed = ((SQLiteStorageProvider) storage).cleanupOrphanedPlayers();
        } else if (storage instanceof MongoDBStorageProvider) {
            removed = ((MongoDBStorageProvider) storage).cleanupOrphanedPlayers();
        }
        if (removed.isEmpty()) {
            com.skyblockexp.ezeconomy.util.MessageUtils.send(sender, plugin, "cleanup_complete_empty");
        } else {
            com.skyblockexp.ezeconomy.util.MessageUtils.send(sender, plugin, "cleanup_complete", Map.of("entries", String.join(", ", removed)));
        }
        return true;
    }
}