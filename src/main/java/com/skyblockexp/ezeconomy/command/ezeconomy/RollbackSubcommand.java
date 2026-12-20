package com.skyblockexp.ezeconomy.command.ezeconomy;

import com.skyblockexp.ezeconomy.api.storage.StorageProvider;
import com.skyblockexp.ezeconomy.command.Subcommand;
import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.service.ledger.RollbackService;
import com.skyblockexp.ezeconomy.util.DurationParser;
import com.skyblockexp.ezeconomy.util.MessageUtils;
import com.skyblockexp.ezeconomy.util.PlayerLookup;
import com.skyblockexp.ezeconomy.util.scheduler.PlatformScheduler;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * {@code /ezeconomy rollback <player> <duration> [confirm]}. Without {@code confirm} it only shows
 * what would change. See {@link RollbackService} for what a rollback does and does not undo.
 */
public class RollbackSubcommand implements Subcommand {
    private final EzEconomyPlugin plugin;

    public RollbackSubcommand(EzEconomyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean execute(CommandSender sender, String[] args) {
        if (!sender.hasPermission("ezeconomy.rollback")) {
            MessageUtils.send(sender, plugin, "no_permission");
            return true;
        }
        if (args.length < 2 || args.length > 3 || (args.length == 3 && !args[2].equalsIgnoreCase("confirm"))) {
            MessageUtils.send(sender, plugin, "usage_rollback");
            return true;
        }
        long window = DurationParser.parseMillis(args[1]);
        if (window < 0) {
            MessageUtils.send(sender, plugin, "rollback_invalid_duration", Map.of("input", args[1]));
            return true;
        }
        OfflinePlayer target = PlayerLookup.findByName(args[0]).orElse(null);
        if (target == null || (!target.hasPlayedBefore() && !target.isOnline())) {
            MessageUtils.send(sender, plugin, "player_not_found");
            return true;
        }
        StorageProvider storage = plugin.getStorageOrWarn();
        if (storage == null || !plugin.getLedgerService().isEnabled()) {
            MessageUtils.send(sender, plugin, storage == null ? "storage_unavailable" : "history_disabled");
            return true;
        }
        boolean confirm = args.length == 3;
        String name = target.getName() == null ? args[0] : target.getName();
        UUID account = target.getUniqueId();
        long since = System.currentTimeMillis() - window;
        RollbackService service = new RollbackService(plugin.getLedgerService(), new StorageBalances(storage));

        service.plan(account, since).thenAccept(plan -> PlatformScheduler.runTaskAsync(plugin, () -> {
            if (plan.isEmpty()) {
                reply(sender, "rollback_nothing", Map.of("player", name, "entries", String.valueOf(plan.getEntryCount())));
                return;
            }
            if (!confirm) {
                preview(sender, name, args[1], plan);
                return;
            }
            RollbackService.Result result = service.execute(plan, sender.getName());
            Map<String, String> done = new HashMap<>();
            done.put("player", name);
            done.put("entries", String.valueOf(plan.getEntryCount()));
            reply(sender, "rollback_done", done);
            for (Map.Entry<String, BigDecimal> e : result.getApplied().entrySet()) {
                BigDecimal net = plan.getNet().get(e.getKey());
                reply(sender, net.signum() > 0 ? "rollback_line_taken" : "rollback_line_returned",
                        Map.of("amount", money(e.getValue(), e.getKey())));
            }
            for (Map.Entry<String, BigDecimal> e : result.getShortfall().entrySet()) {
                reply(sender, "rollback_shortfall", Map.of("player", name, "amount", money(e.getValue(), e.getKey())));
            }
        }));
        return true;
    }

    private void preview(CommandSender sender, String name, String duration, RollbackService.Plan plan) {
        Map<String, String> header = new HashMap<>();
        header.put("player", name);
        header.put("duration", duration);
        header.put("entries", String.valueOf(plan.getEntryCount()));
        reply(sender, "rollback_preview_header", header);
        for (Map.Entry<String, BigDecimal> e : plan.getNet().entrySet()) {
            reply(sender, e.getValue().signum() > 0 ? "rollback_preview_take" : "rollback_preview_return",
                    Map.of("amount", money(e.getValue().abs(), e.getKey())));
        }
        if (plan.isTruncated()) {
            reply(sender, "rollback_truncated", Map.of("max", String.valueOf(RollbackService.MAX_ENTRIES)));
        }
        reply(sender, "rollback_confirm_hint", Map.of("player", name, "duration", duration));
    }

    private String money(BigDecimal amount, String currency) {
        return plugin.getCurrencyFormatter().formatPriceForMessage(amount.doubleValue(), currency);
    }

    /** Messages are sent from the async task; Bukkit's sendMessage is safe to call from any thread. */
    private void reply(CommandSender sender, String key, Map<String, String> placeholders) {
        MessageUtils.send(sender, plugin, key, placeholders);
    }

    /** Adapts the storage provider to what the rollback needs. */
    static final class StorageBalances implements RollbackService.Balances {
        private final StorageProvider storage;

        StorageBalances(StorageProvider storage) {
            this.storage = storage;
        }

        @Override public double get(UUID account, String currency) { return storage.getBalance(account, currency); }
        @Override public boolean tryWithdraw(UUID account, String currency, double amount) { return storage.tryWithdraw(account, currency, amount); }
        @Override public void deposit(UUID account, String currency, double amount) { storage.deposit(account, currency, amount); }
    }
}
