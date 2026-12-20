package com.skyblockexp.ezeconomy.command.ezeconomy;

import com.skyblockexp.ezeconomy.api.ledger.LedgerQuery;
import com.skyblockexp.ezeconomy.command.HistoryArgs;
import com.skyblockexp.ezeconomy.command.HistoryPresenter;
import com.skyblockexp.ezeconomy.command.Subcommand;
import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.util.MessageUtils;
import com.skyblockexp.ezeconomy.util.PlayerLookup;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;

import java.util.Arrays;
import java.util.UUID;

/**
 * {@code /ezeconomy audit <player|*> [page] [category] [currency] [since:<duration>] [by:<name>]}:
 * the ledger of one player, or of every account, filtered by time and by who made the change.
 */
public class AuditSubcommand implements Subcommand {
    private final EzEconomyPlugin plugin;

    public AuditSubcommand(EzEconomyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean execute(CommandSender sender, String[] args) {
        if (!sender.hasPermission("ezeconomy.audit")) {
            MessageUtils.send(sender, plugin, "no_permission");
            return true;
        }
        if (args.length < 1) {
            MessageUtils.send(sender, plugin, "usage_audit");
            return true;
        }
        UUID account = null;
        String name = "everyone";
        if (!args[0].equals("*")) {
            OfflinePlayer target = PlayerLookup.findByName(args[0]).orElse(null);
            if (target == null || (!target.hasPlayedBefore() && !target.isOnline())) {
                MessageUtils.send(sender, plugin, "player_not_found");
                return true;
            }
            account = target.getUniqueId();
            name = target.getName() == null ? args[0] : target.getName();
        }
        LedgerQuery query = HistoryArgs.parse(Arrays.copyOfRange(args, 1, args.length),
                HistoryPresenter.configuredCurrencies(plugin));
        if (query == null) {
            MessageUtils.send(sender, plugin, "usage_audit");
            return true;
        }
        HistoryPresenter.showAudit(plugin, sender, account, name, query);
        return true;
    }
}
