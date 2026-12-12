package com.skyblockexp.ezeconomy.command.bank;

import com.skyblockexp.ezeconomy.command.Subcommand;
import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.core.MessageProvider;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.command.CommandSender;

import java.util.Map;

/**
 * Subcommand for /bank delete <name>
 */
public class DeleteSubcommand implements Subcommand {
    private final EzEconomyPlugin plugin;

    public DeleteSubcommand(EzEconomyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean execute(CommandSender sender, String[] args) {
        if (!sender.hasPermission("ezeconomy.bank.delete") && !sender.hasPermission("ezeconomy.bank.admin")) {
            com.skyblockexp.ezeconomy.util.MessageUtils.send(sender, plugin, "no_permission");
            return true;
        }
        if (args.length < 1) {
            com.skyblockexp.ezeconomy.util.MessageUtils.send(sender, plugin, "usage_bank");
            return true;
        }
        EconomyResponse deleteResponse = plugin.getEconomy().deleteBank(args[0]);
        if (handleEconomyFailure(sender, deleteResponse, args[0])) {
            return true;
        }
        com.skyblockexp.ezeconomy.util.MessageUtils.send(sender, plugin, "bank_deleted", Map.of("name", args[0]));
        return true;
    }
    private boolean handleEconomyFailure(CommandSender sender, EconomyResponse response, String bankName) {
        return BankResponseMessages.handleFailure(sender, plugin, response, bankName);
    }
}