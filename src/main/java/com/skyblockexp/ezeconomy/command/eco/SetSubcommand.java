package com.skyblockexp.ezeconomy.command.eco;

import com.skyblockexp.ezeconomy.api.storage.StorageProvider;
import com.skyblockexp.ezeconomy.command.Subcommand;
import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.util.MessageUtils;
import com.skyblockexp.ezeconomy.util.NumberUtil;
import com.skyblockexp.ezeconomy.core.Money;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;

import java.util.Map;

/**
 * Subcommand for /eco set <player> <amount>
 */
public class SetSubcommand implements Subcommand {
    private final EzEconomyPlugin plugin;

    public SetSubcommand(EzEconomyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean execute(CommandSender sender, String[] args) {
        if (!(sender instanceof ConsoleCommandSender) && !(sender.hasPermission("ezeconomy.user.eco.set") || sender.hasPermission("ezeconomy.eco.set"))) {
            MessageUtils.send(sender, plugin, "no_permission");
            return true;
        }
        if (args.length < 2 || args.length > 3) {
            MessageUtils.send(sender, plugin, "usage_eco");
            return true;
        }
        OfflinePlayer target = Bukkit.getOfflinePlayer(args[0]);
        Money money = NumberUtil.parseMoney(args[1], null);
        if (money == null || money.getAmount().compareTo(java.math.BigDecimal.ZERO) < 0) {
            MessageUtils.send(sender, plugin, "invalid_amount", java.util.Map.of("input", args[1]));
            return true;
        }
        double amount = money.getAmount().doubleValue();
        StorageProvider storage = plugin.getStorageOrWarn();
        if (storage == null) {
            MessageUtils.send(sender, plugin, "storage_unavailable");
            return true;
        }

        String currency = plugin.getDefaultCurrency();
        if (args.length == 3) {
            currency = args[2].toLowerCase();
            java.util.Map<String, Object> currencies = plugin.getConfig().getConfigurationSection("multi-currency.currencies") != null
                ? plugin.getConfig().getConfigurationSection("multi-currency.currencies").getValues(false)
                : java.util.Collections.emptyMap();
            if (!currencies.containsKey(currency)) {
                MessageUtils.send(sender, plugin, "unknown_currency", java.util.Map.of("currency", currency));
                return true;
            }
        }

        double previous = storage.getBalance(target.getUniqueId(), currency);
        storage.setBalance(target.getUniqueId(), currency, amount);
        com.skyblockexp.ezeconomy.service.ledger.LedgerRecorder.record(plugin, target.getUniqueId(), currency, amount - previous,
                com.skyblockexp.ezeconomy.api.ledger.LedgerCategory.ADMIN, sender.getName(),
                "balance set from " + java.math.BigDecimal.valueOf(previous).stripTrailingZeros().toPlainString()
                + " to " + java.math.BigDecimal.valueOf(amount).stripTrailingZeros().toPlainString());
        String amountWithSymbol = plugin.getCurrencyFormatter().formatPriceForMessage(amount, currency);
        MessageUtils.send(sender, plugin, "set", Map.of("player", target.getName() == null ? args[0] : target.getName(), "balance", amountWithSymbol));
        return true;
    }
}