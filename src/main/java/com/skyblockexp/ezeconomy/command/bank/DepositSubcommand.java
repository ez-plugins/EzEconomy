package com.skyblockexp.ezeconomy.command.bank;

import com.skyblockexp.ezeconomy.command.Subcommand;
import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.util.NumberUtil;
import com.skyblockexp.ezeconomy.api.storage.StorageProvider;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.command.CommandSender;

/**
 * Subcommand for /bank deposit <name> <amount> [currency]
 */
public class DepositSubcommand implements Subcommand {
    private final EzEconomyPlugin plugin;

    public DepositSubcommand(EzEconomyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean execute(CommandSender sender, String[] args) {
        if (!(sender.hasPermission("ezeconomy.user.bank.deposit") || sender.hasPermission("ezeconomy.bank.deposit")) && !sender.hasPermission("ezeconomy.bank.admin")) {
            com.skyblockexp.ezeconomy.util.MessageUtils.send(sender, plugin, "no_permission");
            return true;
        }
        if (args.length < 1) {
            com.skyblockexp.ezeconomy.util.MessageUtils.send(sender, plugin, "usage_bank_deposit");
            return true;
        }

        // Resolve bank name and amount:
        // /bank deposit <amount>          — deposits into the sender's own bank
        // /bank deposit <name> <amount>   — deposits into the named bank
        final String bankName;
        final String amountStr;
        final String currency;
        if (args.length == 1) {
            if (!(sender instanceof org.bukkit.entity.Player)) {
                com.skyblockexp.ezeconomy.util.MessageUtils.send(sender, plugin, "only_players");
                return true;
            }
            bankName = sender.getName();
            amountStr = args[0];
            currency = plugin.getDefaultCurrency();
        } else {
            bankName = args[0];
            amountStr = args[1];
            currency = args.length >= 3 ? args[2] : plugin.getDefaultCurrency();
        }

        Double amount = NumberUtil.parseDouble(amountStr);
        if (amount == null || !(amount > 0) || amount.isInfinite()) {
            com.skyblockexp.ezeconomy.util.MessageUtils.send(sender, plugin, "invalid_amount");
            return true;
        }
        StorageProvider storage = plugin.getStorageOrWarn();
        if (storage == null) return true;

        // The shorthand picks a bank by the sender's name, which anyone may have registered first.
        if (args.length == 1 && storage.bankExists(bankName) && !BankAccess.isOwnerOrMember(storage, sender, bankName)) {
            com.skyblockexp.ezeconomy.util.MessageUtils.send(sender, plugin, "no_permission");
            return true;
        }

        boolean walletDebited = false;
        org.bukkit.entity.Player playerSender = sender instanceof org.bukkit.entity.Player ? (org.bukkit.entity.Player) sender : null;
        if (playerSender != null) {
            walletDebited = storage.tryWithdraw(playerSender.getUniqueId(), currency, amount);
            if (!walletDebited) {
                com.skyblockexp.ezeconomy.util.MessageUtils.send(sender, plugin, "not_enough_money");
                return true;
            }
        }

        EconomyResponse depositResponse = plugin.getEconomy().bankDeposit(bankName, currency, amount);
        if (handleEconomyFailure(sender, depositResponse, bankName)) {
            if (walletDebited && playerSender != null) {
                storage.deposit(playerSender.getUniqueId(), currency, amount);
            }
            return true;
        }
        if (playerSender != null) {
            com.skyblockexp.ezeconomy.service.ledger.LedgerRecorder.record(plugin, playerSender.getUniqueId(), currency, -amount, com.skyblockexp.ezeconomy.api.ledger.LedgerCategory.BANK, bankName);
        }
        String formattedAmount = plugin.getCurrencyFormatter().formatPriceForMessage(amount, currency);
        java.util.HashMap<String, String> placeholders = new java.util.HashMap<>();
        placeholders.put("name", bankName);
        placeholders.put("amount", formattedAmount);
        placeholders.put("currency", currency);
        com.skyblockexp.ezeconomy.util.MessageUtils.send(sender, plugin, "deposited", placeholders);
        return true;
    }
    private boolean handleEconomyFailure(CommandSender sender, EconomyResponse response, String bankName) {
        return BankResponseMessages.handleFailure(sender, plugin, response, bankName);
    }
}
