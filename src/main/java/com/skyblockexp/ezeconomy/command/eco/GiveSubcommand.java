package com.skyblockexp.ezeconomy.command.eco;

import com.skyblockexp.ezeconomy.api.ledger.LedgerCategory;
import com.skyblockexp.ezeconomy.api.storage.StorageProvider;
import com.skyblockexp.ezeconomy.command.Subcommand;
import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.service.ledger.LedgerContext;
import com.skyblockexp.ezeconomy.service.ledger.LedgerRecorder;
import com.skyblockexp.ezeconomy.util.Currencies;
import com.skyblockexp.ezeconomy.util.MessageUtils;
import com.skyblockexp.ezeconomy.util.NumberUtil;
import com.skyblockexp.ezeconomy.core.Money;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Subcommand for /eco give <player|*> <amount> [currency]
 */
public class GiveSubcommand implements Subcommand {
    private final EzEconomyPlugin plugin;

    public GiveSubcommand(EzEconomyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean execute(CommandSender sender, String[] args) {
        if (!(sender instanceof ConsoleCommandSender) && !(sender.hasPermission("ezeconomy.user.eco.give") || sender.hasPermission("ezeconomy.eco.give"))) {
            MessageUtils.send(sender, plugin, "no_permission");
            return true;
        }
        if (args.length < 2 || args.length > 3) {
            MessageUtils.send(sender, plugin, "usage_eco");
            return true;
        }
        Money money = NumberUtil.parseMoney(args[1], null);
        if (money == null || money.getAmount().compareTo(java.math.BigDecimal.ZERO) <= 0) {
            MessageUtils.send(sender, plugin, "invalid_amount", Map.of("input", args[1]));
            return true;
        }
        double amount = money.getAmount().doubleValue();

        String currency = plugin.getDefaultCurrency();
        if (args.length == 3) {
            currency = args[2].toLowerCase();
            ConfigurationSection currencies = plugin.getConfig().getConfigurationSection("multi-currency.currencies");
            if (currencies == null || !currencies.getValues(false).containsKey(currency)) {
                MessageUtils.send(sender, plugin, "unknown_currency", Map.of("currency", currency));
                return true;
            }
        }
        // /eco give <player> <amount> goes through the Vault economy; with a currency it goes to storage.
        boolean viaVault = args.length == 2;
        StorageProvider storage = null;
        if (!viaVault || args[0].equals("*")) {
            storage = plugin.getStorageOrWarn();
            if (storage == null) {
                MessageUtils.send(sender, plugin, "storage_unavailable");
                return true;
            }
        }
        String formatted = plugin.getCurrencyFormatter().formatPriceForMessage(amount, currency);

        if (args[0].equals("*")) {
            giveAll(sender, storage, currency, amount, formatted, viaVault);
            return true;
        }

        OfflinePlayer target = Bukkit.getOfflinePlayer(args[0]);
        if (!give(sender, storage, target, currency, amount, viaVault)) {
            MessageUtils.send(sender, plugin, "storage_unavailable");
            return true;
        }
        MessageUtils.send(sender, plugin, "paid", Map.of("player", target.getName() == null ? args[0] : target.getName(), "amount", formatted));
        return true;
    }

    /** Credits one account and records it in the history. */
    private boolean give(CommandSender sender, StorageProvider storage, OfflinePlayer target, String currency,
                         double amount, boolean viaVault) {
        if (viaVault) {
            boolean deposited = LedgerContext.suppressed(
                    () -> plugin.getEconomy().depositPlayer(target, amount).transactionSuccess());
            if (!deposited) return false;
        } else {
            storage.deposit(target.getUniqueId(), currency, amount);
        }
        LedgerRecorder.record(plugin, target.getUniqueId(), currency, amount, LedgerCategory.ADMIN, sender.getName());
        return true;
    }

    /**
     * {@code /eco give *}: creates the amount for every online player, or for every account with
     * {@code eco.give_all.include_offline}. Nothing is taken from the sender.
     */
    private void giveAll(CommandSender sender, StorageProvider storage, String currency, double amount,
                         String formatted, boolean viaVault) {
        Set<UUID> recipients = new LinkedHashSet<>();
        for (Player online : Bukkit.getOnlinePlayers()) recipients.add(online.getUniqueId());
        if (plugin.getConfig().getBoolean("eco.give_all.include_offline", false)) {
            // An account may hold only some currencies, so look through all of them.
            for (String known : Currencies.active(plugin)) {
                recipients.addAll(storage.getStoredBalances(known).keySet());
            }
        }
        if (recipients.isEmpty()) {
            MessageUtils.send(sender, plugin, "give_all_no_players");
            return;
        }
        int given = 0;
        for (UUID recipient : recipients) {
            OfflinePlayer target = Bukkit.getOfflinePlayer(recipient);
            try {
                if (!give(sender, storage, target, currency, amount, viaVault)) continue;
            } catch (RuntimeException ex) {
                plugin.getLogger().warning("Could not give money to " + recipient + ": " + ex);
                continue;
            }
            given++;
            Player online = Bukkit.getPlayer(recipient);
            if (online != null) MessageUtils.send(online, plugin, "give_all_received", Map.of("amount", formatted));
        }
        MessageUtils.send(sender, plugin, "give_all_summary", Map.of("count", String.valueOf(given), "amount", formatted));
        if (given < recipients.size()) {
            MessageUtils.send(sender, plugin, "give_all_failed", Map.of("count", String.valueOf(recipients.size() - given)));
        }
    }
}
