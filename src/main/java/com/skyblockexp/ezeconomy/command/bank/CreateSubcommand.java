package com.skyblockexp.ezeconomy.command.bank;

import com.skyblockexp.ezeconomy.command.Subcommand;
import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.util.MessageUtils;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;

import java.util.Map;

/**
 * Subcommand for /bank create <name>
 */
public class CreateSubcommand implements Subcommand {
    private static final java.util.regex.Pattern VALID_NAME = java.util.regex.Pattern.compile("[A-Za-z0-9_-]{1,32}");

    private final EzEconomyPlugin plugin;

    public CreateSubcommand(EzEconomyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean execute(CommandSender sender, String[] args) {
        if (!(sender.hasPermission("ezeconomy.user.bank.create") || sender.hasPermission("ezeconomy.bank.create")) && !sender.hasPermission("ezeconomy.bank.admin")) {
            MessageUtils.send(sender, plugin, "no_permission");
            return true;
        }
        if (args.length < 1) {
            MessageUtils.send(sender, plugin, "usage_bank_create");
            return true;
        }
        if (!(sender instanceof OfflinePlayer)) {
            MessageUtils.send(sender, plugin, "only_players");
            return true;
        }
        String name = args[0];
        // Bank names become storage keys; "." and similar would nest into or shadow other banks.
        if (!VALID_NAME.matcher(name).matches()) {
            MessageUtils.send(sender, plugin, "usage_bank_create");
            return true;
        }
        OfflinePlayer owner = (OfflinePlayer) sender;
        EconomyResponse createResponse = plugin.getEconomy().createBank(name, owner);
        if (handleEconomyFailure(sender, createResponse, name)) {
            return true;
        }
        MessageUtils.send(sender, plugin, "bank_created", Map.of("name", name, "owner", owner.getName()));
        return true;
    }

    private boolean handleEconomyFailure(CommandSender sender, EconomyResponse response, String bankName) {
        return BankResponseMessages.handleFailure(sender, plugin, response, bankName);
    }
}