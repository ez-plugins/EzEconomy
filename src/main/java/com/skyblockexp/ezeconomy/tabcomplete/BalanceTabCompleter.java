package com.skyblockexp.ezeconomy.tabcomplete;

import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.util.PlayerLookup;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;

public class BalanceTabCompleter implements TabCompleter {
    private final EzEconomyPlugin plugin;
    private static final int MAX_NAME_SUGGESTIONS = 50;

    public BalanceTabCompleter(EzEconomyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!(sender.hasPermission("ezeconomy.user.balance") || sender.hasPermission("ezeconomy.balance"))) return Collections.emptyList();
        // /balance [player|currency] [currency]
        if (args.length == 1) {
            String partial = args[0].toLowerCase();
            List<String> res = new ArrayList<>();
            boolean canLookupOthers = sender.hasPermission("ezeconomy.user.balance.others") || sender.hasPermission("ezeconomy.balance.others");
            if (canLookupOthers) {
                res.addAll(PlayerNameSuggester.suggest(plugin, partial));
            }

            if ("history".startsWith(partial) && sender.hasPermission("ezeconomy.history")) res.add("history");

            // suggest currencies
            var cfg = plugin.getConfig();
            if (cfg.isConfigurationSection("multi-currency.currencies")) {
                for (String k : cfg.getConfigurationSection("multi-currency.currencies").getKeys(false)) {
                    if (k.toLowerCase().startsWith(partial)) res.add(k);
                }
            }
            return res;
        }
        if (args[0].equalsIgnoreCase("history") && sender.hasPermission("ezeconomy.history")) {
            return historySuggestions(args[args.length - 1]);
        }
        if (args.length == 2) {
            if (!(sender.hasPermission("ezeconomy.user.balance.others") || sender.hasPermission("ezeconomy.balance.others"))) return Collections.emptyList();
            String partial = args[1].toLowerCase();
            var cfg = plugin.getConfig();
            if (cfg.isConfigurationSection("multi-currency.currencies")) {
                List<String> out = new ArrayList<>();
                for (String k : cfg.getConfigurationSection("multi-currency.currencies").getKeys(false)) {
                    if (k.toLowerCase().startsWith(partial)) out.add(k);
                }
                return out;
            }
        }
        return Collections.emptyList();
    }

    private List<String> historySuggestions(String partial) {
        String lower = partial.toLowerCase();
        List<String> out = new ArrayList<>();
        for (com.skyblockexp.ezeconomy.api.ledger.LedgerCategory c : com.skyblockexp.ezeconomy.api.ledger.LedgerCategory.values()) {
            if (c.name().toLowerCase().startsWith(lower)) out.add(c.name().toLowerCase());
        }
        if ("all".startsWith(lower)) out.add("all");
        for (String currency : com.skyblockexp.ezeconomy.command.HistoryPresenter.configuredCurrencies(plugin)) {
            if (currency.toLowerCase().startsWith(lower)) out.add(currency);
        }
        return out;
    }
}
