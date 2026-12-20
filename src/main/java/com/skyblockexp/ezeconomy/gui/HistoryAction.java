package com.skyblockexp.ezeconomy.gui;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import com.skyblockexp.ezeconomy.api.ledger.LedgerCategory;
import com.skyblockexp.ezeconomy.api.ledger.LedgerEntry;
import com.skyblockexp.ezeconomy.api.ledger.LedgerPage;
import com.skyblockexp.ezeconomy.api.ledger.LedgerQuery;
import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.util.MessageUtils;
import com.skyblockexp.ezeconomy.util.scheduler.PlatformScheduler;

/**
 * Paged transaction history. Entries fill the top 5 rows; the bottom row has Back, Previous,
 * a filter button that cycles through the categories, and Next.
 */
public class HistoryAction extends GuiAction {
    static final int ENTRIES_PER_PAGE = 45;
    static final int SLOT_BACK = 45;
    static final int SLOT_PREVIOUS = 47;
    static final int SLOT_FILTER = 49;
    static final int SLOT_NEXT = 51;

    public HistoryAction() {
        super("history", "\u00A7cHistory");
    }

    @Override
    public void open(EzEconomyPlugin plugin, Player player) {
        open(plugin, player, new LedgerQuery(null, null, 1, ENTRIES_PER_PAGE));
    }

    /** Opens the page described by an action string such as {@code pay:2}; {@code all:1} means no filter. */
    public static void open(EzEconomyPlugin plugin, Player player, String filterAndPage) {
        String[] parts = filterAndPage.split(":");
        LedgerCategory category = parts.length > 0 ? LedgerCategory.parse(parts[0]) : null;
        int page = 1;
        try {
            if (parts.length > 1) page = Integer.parseInt(parts[1]);
        } catch (NumberFormatException ignored) {
            // fall back to the first page
        }
        new HistoryAction().open(plugin, player, new LedgerQuery(null, category, page, ENTRIES_PER_PAGE));
    }

    public void open(EzEconomyPlugin plugin, Player player, LedgerQuery query) {
        if (!plugin.getLedgerService().isEnabled()) {
            MessageUtils.send(player, plugin, "history_disabled");
            return;
        }
        plugin.getLedgerService().query(player.getUniqueId(), query).thenAccept(page ->
                PlatformScheduler.runTask(plugin, () -> {
                    if (player.isOnline()) player.openInventory(build(plugin, query, page));
                }));
    }

    private Inventory build(EzEconomyPlugin plugin, LedgerQuery query, LedgerPage page) {
        String title = plugin.getUserGuiConfig().getString("title.history", "EzEconomy - History");
        Inventory inv = Bukkit.createInventory(new GuiInventoryHolder("history"), 54, GuiUtils.formatMiniMessage(title));
        String datePattern = plugin.getConfig().getString("ledger.date-format", "yyyy-MM-dd HH:mm");
        int slot = 0;
        for (LedgerEntry entry : page.getEntries()) {
            if (slot >= ENTRIES_PER_PAGE) break;
            inv.setItem(slot++, entryItem(plugin, entry, datePattern));
        }
        String filterKey = query.getCategory() == null ? "all" : query.getCategory().name().toLowerCase(Locale.ROOT);

        inv.setItem(SLOT_BACK, backButton(plugin));
        if (page.hasPrevious()) {
            inv.setItem(SLOT_PREVIOUS, navButton(plugin, "Previous page", "history:" + filterKey + ":" + (page.getPage() - 1)));
        }
        inv.setItem(SLOT_FILTER, filterButton(plugin, query, page, filterKey));
        if (page.hasNext()) {
            inv.setItem(SLOT_NEXT, navButton(plugin, "Next page", "history:" + filterKey + ":" + (page.getPage() + 1)));
        }
        return inv;
    }

    private ItemStack entryItem(EzEconomyPlugin plugin, LedgerEntry entry, String datePattern) {
        ItemStack item = new ItemStack(Material.PAPER);
        ItemMeta meta = item.getItemMeta();
        String sign = entry.isIncoming() ? "+" : "-";
        ChatColor color = entry.isIncoming() ? ChatColor.GREEN : ChatColor.RED;
        String amount = plugin.getCurrencyFormatter().formatPriceForMessage(entry.getAmount().abs().doubleValue(), entry.getCurrency());
        meta.setDisplayName(color + sign + plain(amount));
        List<String> lore = new ArrayList<>();
        lore.add(ChatColor.GRAY + new SimpleDateFormat(datePattern).format(new Date(entry.getTimestamp())));
        lore.add(ChatColor.GRAY + "Type: " + ChatColor.WHITE + entry.getCategory().name().toLowerCase(Locale.ROOT));
        if (entry.getCounterparty() != null) {
            lore.add(ChatColor.GRAY + "With: " + ChatColor.WHITE + entry.getCounterparty());
        }
        if (entry.getDetails() != null) {
            lore.add(ChatColor.GRAY + "Note: " + ChatColor.WHITE + entry.getDetails());
        }
        if (entry.getBalanceAfter() != null) {
            String balance = plugin.getCurrencyFormatter().formatPriceForMessage(entry.getBalanceAfter().doubleValue(), entry.getCurrency());
            lore.add(ChatColor.GRAY + "Balance after: " + ChatColor.WHITE + plain(balance));
        }
        meta.setLore(lore);
        item.setItemMeta(meta);
        return item;
    }

    /**
     * Strips colour codes from formatter output. The currency formatter returns ampersand codes
     * ({@code &a}), which {@link ChatColor#stripColor} does not recognise, so they showed up as
     * literal "&a250.00 $&r" in the item names.
     */
    static String plain(String formatted) {
        if (formatted == null) return "";
        return ChatColor.stripColor(ChatColor.translateAlternateColorCodes('&', formatted));
    }

    private ItemStack navButton(EzEconomyPlugin plugin, String label, String action) {
        ItemStack item = new ItemStack(Material.ARROW);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(ChatColor.GOLD + label);
        GuiUtils.setGuiAction(meta, plugin, action);
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack filterButton(EzEconomyPlugin plugin, LedgerQuery query, LedgerPage page, String filterKey) {
        ItemStack item = new ItemStack(Material.HOPPER);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(ChatColor.YELLOW + ChatColor.stripColor(MessageUtils.format(plugin, "history_gui_filter", Map.of("filter", filterKey))));
        List<String> lore = new ArrayList<>();
        lore.add(ChatColor.GRAY + "Page " + page.getPage() + "/" + page.getTotalPages()
                + " (" + page.getTotalEntries() + " entries)");
        lore.add(ChatColor.GRAY + "Click to switch filter");
        meta.setLore(lore);
        GuiUtils.setGuiAction(meta, plugin, "history:" + nextFilter(query.getCategory()) + ":1");
        item.setItemMeta(meta);
        return item;
    }

    /** all -> pay -> bank -> admin -> shop -> conversion -> all */
    static String nextFilter(LedgerCategory current) {
        LedgerCategory[] all = LedgerCategory.values();
        if (current == null) return all[0].name().toLowerCase(Locale.ROOT);
        int next = current.ordinal() + 1;
        return next >= all.length ? "all" : all[next].name().toLowerCase(Locale.ROOT);
    }

    private ItemStack backButton(EzEconomyPlugin plugin) {
        String backIcon = plugin.getUserGuiConfig().getString("back.icon", "ARROW");
        Material mat = Material.ARROW;
        try { mat = Material.valueOf(backIcon.toUpperCase()); } catch (Exception ex) { /* keep ARROW */ }
        ItemStack back = new ItemStack(mat);
        ItemMeta bm = back.getItemMeta();
        bm.setDisplayName(GuiUtils.formatMiniMessage(plugin.getUserGuiConfig().getString("back.display-name", "&cBack")));
        List<String> lore = plugin.getUserGuiConfig().getStringList("back.lore");
        if (lore == null || lore.isEmpty()) lore = java.util.Collections.singletonList("&7Return to menu");
        List<String> formatted = new ArrayList<>();
        for (String l : lore) formatted.add(GuiUtils.formatMiniMessage(l));
        bm.setLore(formatted);
        GuiUtils.setGuiAction(bm, plugin, "back");
        back.setItemMeta(bm);
        return back;
    }
}
