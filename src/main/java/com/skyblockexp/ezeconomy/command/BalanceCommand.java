package com.skyblockexp.ezeconomy.command;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.util.MessageUtils;
import com.skyblockexp.ezeconomy.manager.CurrencyPreferenceManager;
import com.skyblockexp.ezeconomy.api.storage.StorageProvider;

public class BalanceCommand implements CommandExecutor {
    private final EzEconomyPlugin plugin;

    public BalanceCommand(EzEconomyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        // Using MessageUtils for localized messages
        CurrencyPreferenceManager preferenceManager = plugin.getCurrencyPreferenceManager();
        StorageProvider storage = plugin.getStorageOrWarn();
        // Get available currencies from config
        java.util.Map<String, Object> currencies = plugin.getConfig().getConfigurationSection("multi-currency.currencies") != null
            ? plugin.getConfig().getConfigurationSection("multi-currency.currencies").getValues(false)
            : java.util.Collections.emptyMap();

        if (args.length >= 1 && args[0].equalsIgnoreCase("history") && !isConfigured(currencies, "history")) {
            return showOwnHistory(sender, java.util.Arrays.copyOfRange(args, 1, args.length));
        }

        if (args.length == 0) {
            if (!(sender instanceof Player)) {
                MessageUtils.send(sender, plugin, "only_players");
                return true;
            }
            Player player = (Player) sender;
            String currency = preferenceManager.getPreferredCurrency(player.getUniqueId());
            double balance = storage != null ? storage.getBalance(player.getUniqueId(), currency) : plugin.getEconomy().getBalance(player);
            MessageUtils.send(sender, plugin, "your_balance", java.util.Map.of("balance", plugin.getCurrencyFormatter().formatPriceForMessage(balance, currency), "currency", currency));
            return true;
        } else if (args.length == 1) {
            // /balance <currency> OR /balance <player>
            String lower = args[0].toLowerCase();
            // Prefer treating the argument as a currency if it matches configured currencies.
            if (isConfigured(currencies, lower)) {
                if (!(sender instanceof Player)) {
                    MessageUtils.send(sender, plugin, "only_players");
                    return true;
                }
                Player player = (Player) sender;
                String currency = lower;
                double balance = storage != null ? storage.getBalance(player.getUniqueId(), currency) : plugin.getEconomy().getBalance(player);
                MessageUtils.send(sender, plugin, "your_balance", java.util.Map.of("balance", plugin.getCurrencyFormatter().formatPriceForMessage(balance, currency), "currency", currency));
                return true;
            }

            // Otherwise treat as a player name. Check online players first to avoid Mojang lookups.
            var maybe = com.skyblockexp.ezeconomy.util.PlayerLookup.findByName(args[0]);
            OfflinePlayer target = maybe.orElse(null);

            if (target == null || (!target.hasPlayedBefore() && !target.isOnline())) {
                MessageUtils.send(sender, plugin, "player_not_found");
                return true;
            }

            // /balance <player>
            if (!(sender.hasPermission("ezeconomy.user.balance.others") || sender.hasPermission("ezeconomy.balance.others"))) {
                MessageUtils.send(sender, plugin, "no_permission_others_balance");
                return true;
            }
            // For cross-player queries keep accounting consistent with transfer logs:
            // default to plugin base currency unless caller explicitly requests one.
            String currency = plugin.getDefaultCurrency();
            double balance = storage != null ? storage.getBalance(target.getUniqueId(), currency) : plugin.getEconomy().getBalance(target);
            MessageUtils.send(sender, plugin, "others_balance", java.util.Map.of("player", target.getName(), "balance", plugin.getCurrencyFormatter().formatPriceForMessage(balance, currency), "currency", currency));
            return true;
        } else if (args.length == 2) {
            // /balance <player> <currency>
            if (!(sender.hasPermission("ezeconomy.user.balance.others") || sender.hasPermission("ezeconomy.balance.others"))) {
                MessageUtils.send(sender, plugin, "no_permission_others_balance");
                return true;
            }
            // Use PlayerLookup to avoid expensive or blocking lookups.
            var maybe2 = com.skyblockexp.ezeconomy.util.PlayerLookup.findByName(args[0]);
            OfflinePlayer target = maybe2.orElse(null);
            if (target == null) {
                MessageUtils.send(sender, plugin, "player_not_found");
                return true;
            }
            String currency = args[1].toLowerCase();
            if (!isConfigured(currencies, currency)) {
                MessageUtils.send(sender, plugin, "unknown_currency", java.util.Map.of("currency", currency));
                return true;
            }
            double balance = storage != null ? storage.getBalance(target.getUniqueId(), currency) : plugin.getEconomy().getBalance(target);
            MessageUtils.send(sender, plugin, "others_balance", java.util.Map.of("player", target.getName(), "balance", plugin.getCurrencyFormatter().formatPriceForMessage(balance, currency), "currency", currency));
            return true;
        }
        MessageUtils.send(sender, plugin, "usage_balance");
        return true;
    }

    /** {@code /balance history [page] [pay|bank|admin|shop|conversion|all] [currency]} */
    private boolean showOwnHistory(CommandSender sender, String[] args) {
        if (!(sender instanceof Player)) {
            MessageUtils.send(sender, plugin, "only_players");
            return true;
        }
        if (!sender.hasPermission("ezeconomy.history")) {
            MessageUtils.send(sender, plugin, "no_permission");
            return true;
        }
        com.skyblockexp.ezeconomy.api.ledger.LedgerQuery query = HistoryArgs.parse(args, HistoryPresenter.configuredCurrencies(plugin));
        if (query == null) {
            MessageUtils.send(sender, plugin, "usage_history");
            return true;
        }
        Player player = (Player) sender;
        HistoryPresenter.show(plugin, sender, player.getUniqueId(), player.getName(), query);
        return true;
    }

    private static boolean isConfigured(java.util.Map<String, Object> currencies, String currency) {
        return currencies.keySet().stream().anyMatch(id -> id.equalsIgnoreCase(currency));
    }
}
