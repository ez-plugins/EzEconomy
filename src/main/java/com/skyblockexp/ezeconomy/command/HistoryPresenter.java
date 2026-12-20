package com.skyblockexp.ezeconomy.command;

import com.skyblockexp.ezeconomy.api.ledger.LedgerEntry;
import com.skyblockexp.ezeconomy.api.ledger.LedgerPage;
import com.skyblockexp.ezeconomy.api.ledger.LedgerQuery;
import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.util.MessageUtils;
import com.skyblockexp.ezeconomy.util.scheduler.PlatformScheduler;
import org.bukkit.command.CommandSender;

import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Shared output for {@code /balance history} and {@code /eco history <player>}. */
public final class HistoryPresenter {
    private HistoryPresenter() {}

    /** Currencies configured under multi-currency, used to validate the optional currency filter. */
    public static Set<String> configuredCurrencies(EzEconomyPlugin plugin) {
        org.bukkit.configuration.ConfigurationSection section =
                plugin.getConfig().getConfigurationSection("multi-currency.currencies");
        return section == null ? Collections.<String>emptySet() : section.getKeys(false);
    }

    /**
     * Sends one page of {@code account}'s history to {@code sender}. The read happens off the main
     * thread; the reply is sent back on it.
     */
    public static void show(EzEconomyPlugin plugin, CommandSender sender, UUID account, String accountName,
                            LedgerQuery query) {
        if (!plugin.getLedgerService().isEnabled()) {
            MessageUtils.send(sender, plugin, "history_disabled");
            return;
        }
        plugin.getLedgerService().query(account, query).thenAccept(page ->
                PlatformScheduler.runTask(plugin, () -> send(plugin, sender, accountName, query, page, false)));
    }

    /** The audit view: entries of every account (or of one when {@code account} is not null), with the account named on each line. */
    public static void showAudit(EzEconomyPlugin plugin, CommandSender sender, UUID account, String accountName,
                                 LedgerQuery query) {
        if (!plugin.getLedgerService().isEnabled()) {
            MessageUtils.send(sender, plugin, "history_disabled");
            return;
        }
        java.util.concurrent.CompletableFuture<LedgerPage> read = account == null
                ? plugin.getLedgerService().queryAll(query)
                : plugin.getLedgerService().query(account, query);
        read.thenAccept(page -> PlatformScheduler.runTask(plugin, () -> send(plugin, sender, accountName, query, page, true)));
    }

    private static void send(EzEconomyPlugin plugin, CommandSender sender, String accountName,
                             LedgerQuery query, LedgerPage page, boolean audit) {
        String prefix = audit ? "audit_" : "history_";
        if (page.getTotalEntries() == 0) {
            MessageUtils.send(sender, plugin, "history_empty", Map.of("player", accountName));
            return;
        }
        if (query.getPage() > page.getTotalPages()) {
            MessageUtils.send(sender, plugin, "history_page_out_of_range",
                    Map.of("pages", String.valueOf(page.getTotalPages())));
            return;
        }
        Map<String, String> header = new HashMap<>();
        header.put("player", accountName);
        header.put("page", String.valueOf(page.getPage()));
        header.put("pages", String.valueOf(page.getTotalPages()));
        header.put("filter", query.getCategory() == null ? "all" : query.getCategory().name().toLowerCase(Locale.ROOT));
        MessageUtils.send(sender, plugin, prefix + "header", header);
        for (LedgerEntry entry : page.getEntries()) {
            Map<String, String> values = lineValues(plugin, entry);
            values.put("player", nameOf(entry.getAccount()));
            MessageUtils.send(sender, plugin, prefix + (entry.isIncoming() ? "line_in" : "line_out"), values);
        }
        if (page.hasNext()) {
            MessageUtils.send(sender, plugin, prefix + "footer_more", Map.of("next", String.valueOf(page.getPage() + 1)));
        }
    }

    private static String nameOf(UUID account) {
        String name = org.bukkit.Bukkit.getOfflinePlayer(account).getName();
        return name == null ? account.toString().substring(0, 8) : name;
    }

    private static Map<String, String> lineValues(EzEconomyPlugin plugin, LedgerEntry entry) {
        String pattern = plugin.getConfig().getString("ledger.date-format", "yyyy-MM-dd HH:mm");
        Map<String, String> values = new LinkedHashMap<>();
        values.put("date", new SimpleDateFormat(pattern).format(new Date(entry.getTimestamp())));
        values.put("amount", plugin.getCurrencyFormatter().formatPriceForMessage(entry.getAmount().abs().doubleValue(), entry.getCurrency()));
        values.put("category", entry.getCategory().name().toLowerCase(Locale.ROOT));
        values.put("counterparty", entry.getCounterparty() == null ? "-" : entry.getCounterparty());
        values.put("details", entry.getDetails() == null ? "" : " &7- " + entry.getDetails());
        values.put("balance", entry.getBalanceAfter() == null ? "-"
                : plugin.getCurrencyFormatter().formatPriceForMessage(entry.getBalanceAfter().doubleValue(), entry.getCurrency()));
        return values;
    }
}
