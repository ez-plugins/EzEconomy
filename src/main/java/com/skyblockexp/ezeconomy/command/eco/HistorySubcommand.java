package com.skyblockexp.ezeconomy.command.eco;

import com.skyblockexp.ezeconomy.api.ledger.LedgerQuery;
import com.skyblockexp.ezeconomy.command.HistoryArgs;
import com.skyblockexp.ezeconomy.command.HistoryPresenter;
import com.skyblockexp.ezeconomy.command.Subcommand;
import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.util.MessageUtils;
import com.skyblockexp.ezeconomy.util.PlayerLookup;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;

import java.util.Arrays;

/** {@code /eco history <player> [page] [pay|bank|admin|shop|conversion|all] [currency]} */
public class HistorySubcommand implements Subcommand {
    private final EzEconomyPlugin plugin;

    public HistorySubcommand(EzEconomyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean execute(CommandSender sender, String[] args) {
        if (!(sender instanceof ConsoleCommandSender) && !sender.hasPermission("ezeconomy.eco.history")
                && !sender.hasPermission("ezeconomy.eco")) {
            MessageUtils.send(sender, plugin, "no_permission");
            return true;
        }
        if (args.length < 1) {
            MessageUtils.send(sender, plugin, "usage_eco_history");
            return true;
        }
        OfflinePlayer target = PlayerLookup.findByName(args[0]).orElse(null);
        if (target == null || (!target.hasPlayedBefore() && !target.isOnline())) {
            MessageUtils.send(sender, plugin, "player_not_found");
            return true;
        }
        LedgerQuery query = HistoryArgs.parse(Arrays.copyOfRange(args, 1, args.length),
                HistoryPresenter.configuredCurrencies(plugin));
        if (query == null) {
            MessageUtils.send(sender, plugin, "usage_eco_history");
            return true;
        }
        String name = target.getName() == null ? args[0] : target.getName();
        HistoryPresenter.show(plugin, sender, target.getUniqueId(), name, query);
        return true;
    }
}
