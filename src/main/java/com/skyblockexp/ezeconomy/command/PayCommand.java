
package com.skyblockexp.ezeconomy.command;

import com.skyblockexp.ezeconomy.util.MessageUtils;
import com.skyblockexp.ezeconomy.util.NumberUtil;
import com.skyblockexp.ezeconomy.core.Money;

import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.api.storage.StorageProvider;
import java.util.UUID;
import java.math.BigDecimal;
import com.skyblockexp.ezeconomy.util.scheduler.PlatformScheduler;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
 

public class PayCommand implements CommandExecutor {
    private final EzEconomyPlugin plugin;
    // Pending confirmation transfers are managed by PayFlowManager

    public PayCommand(EzEconomyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player)) {
            MessageUtils.send(sender, plugin, "only_players");
            return true;
        }
        if (!(sender.hasPermission("ezeconomy.user.pay") || sender.hasPermission("ezeconomy.pay"))) {
            MessageUtils.send(sender, plugin, "no_permission");
            return true;
        }
        // Support: /payall <amount> as alias for /pay * <amount>
        String[] computedArgs;
        if (command != null && command.getName().equalsIgnoreCase("payall")) {
            String[] newArgs = new String[args.length + 1];
            newArgs[0] = "*";
            if (args.length > 0) System.arraycopy(args, 0, newArgs, 1, args.length);
            computedArgs = newArgs;
        } else {
            computedArgs = args;
        }
        final String[] operands = computedArgs;
        // Support: /pay confirm
        if (operands.length == 1 && operands[0].equalsIgnoreCase("confirm")) {
            if (!(sender instanceof Player)) {
                MessageUtils.send(sender, plugin, "only_players");
                return true;
            }
            Player p = (Player) sender;
            var pt = plugin.getPayFlowManager().pollPendingTransfer(p.getUniqueId());
            if (pt == null || System.currentTimeMillis() > pt.getExpiresAtMillis()) {
                MessageUtils.send(sender, plugin, "no_pending_payment");
                return true;
            }
            // Execute pending transfer via PaymentExecutor
            java.math.BigDecimal amountDecimal = pt.getAmount().getAmount();
            String toName = pt.getToName();
            if ("*".equals(toName)) {
                return com.skyblockexp.ezeconomy.service.PayAllExecutor.execute(plugin, p, amountDecimal, pt.getCurrency());
            }
            com.skyblockexp.ezeconomy.service.PaymentExecutor.execute(plugin, p, toName, amountDecimal, pt.getCurrency());
            return true;
        }

        if (operands.length < 2) {
            MessageUtils.send(sender, plugin, "usage_pay");
            return true;
        }
        // Accept either: /pay <player> <amount> OR /pay <player> <amount> <currency>
        if (operands.length > 3) {
            MessageUtils.send(sender, plugin, "usage_pay");
            return true;
        }
        Player from = (Player) sender;
        // Prefer online exact match to avoid blocking lookups.
        Player online = Bukkit.getPlayerExact(operands[0]);
        OfflinePlayer to = (online != null) ? online : null;
        // Determine currency (optional 3rd arg) — use before parsing so parseMoney can know currency context
        final String currency;
        if (operands.length == 3) {
            String tmpCurrency = operands[2].toLowerCase();
            java.util.Map<String, Object> currencies = plugin.getConfig().getConfigurationSection("multi-currency.currencies") != null
                ? plugin.getConfig().getConfigurationSection("multi-currency.currencies").getValues(false)
                : java.util.Collections.emptyMap();
            if (!currencies.containsKey(tmpCurrency)) {
                MessageUtils.send(sender, plugin, "unknown_currency", java.util.Map.of("currency", tmpCurrency));
                return true;
            }
            currency = tmpCurrency;
        } else {
            currency = plugin.getDefaultCurrency();
        }

        Money money = NumberUtil.parseMoney(operands[1], currency);

        // Validate amount and parsing
        if (money == null) {
            MessageUtils.send(sender, plugin, "invalid_amount", java.util.Map.of("input", operands[1]));
            return true;
        }
        java.math.BigDecimal amountDecimal = money.getAmount();
        if (amountDecimal.compareTo(java.math.BigDecimal.ZERO) <= 0) {
            MessageUtils.send(sender, plugin, "must_be_positive");
            return true;
        }

        // Legacy validations removed; using Money/BigDecimal checks above


        // Confirmation threshold check: if configured and amount >= threshold, create pending transfer
        double threshold = plugin.getConfig().getDouble("pay.confirmation.threshold", -1.0);
        int timeoutSeconds = plugin.getConfig().getInt("pay.confirmation.timeout_seconds", 30);
        boolean requireConfirm = threshold >= 0 && amountDecimal.compareTo(java.math.BigDecimal.valueOf(threshold)) >= 0;
        if (requireConfirm && !operands[1].equalsIgnoreCase("confirm")) {
            // Store pending transfer via PayFlowManager and instruct user to confirm
            long expiresAt = System.currentTimeMillis() + (timeoutSeconds * 1000L);
            plugin.getPayFlowManager().createPendingTransfer(from.getUniqueId(), to == null ? null : to.getUniqueId(), operands[0], money, currency, expiresAt);
            MessageUtils.send(sender, plugin, "payment_confirm_required", java.util.Map.of("amount", plugin.getCurrencyFormatter().formatPriceForMessage(amountDecimal.doubleValue(), currency), "timeout", String.valueOf(timeoutSeconds)));
            // Schedule cleanup
            PlatformScheduler.runTaskLater(plugin, () -> plugin.getPayFlowManager().removeIfExpired(from.getUniqueId()), timeoutSeconds * 20L);
            return true;
        }

        // Support: /pay * <amount>  -> pay all accounts
        if (operands[0].equals("*")) {
            return com.skyblockexp.ezeconomy.service.PayAllExecutor.execute(plugin, from, amountDecimal, currency);
        }

        // Delegate the actual transfer logic to PaymentExecutor (handles online/offline flows)
        // If the recipient is currently online, run synchronously so callers see immediate result in tests.
        // If recipient is offline, run asynchronously to avoid blocking I/O.
        // Determine whether the recipient is known to the server (main-thread check)
        boolean knownOffline = false;
        if (online != null) {
            knownOffline = true;
        } else {
            var maybe = com.skyblockexp.ezeconomy.util.PlayerLookup.findByName(operands[0]);
            if (maybe.isPresent()) {
                OfflinePlayer sample = maybe.get();
                if (sample.hasPlayedBefore()) {
                    knownOffline = true;
                } else {
                    try {
                        var storage = plugin.getStorageOrWarn();
                        if (storage != null) {
                            java.util.Map<java.util.UUID, Double> all = storage.getAllBalances(currency);
                            if (all.containsKey(sample.getUniqueId())) {
                                knownOffline = true;
                            }
                        }
                    } catch (Exception ignored) {}
                }
            }
            if (!knownOffline) {
                com.skyblockexp.ezeconomy.messaging.MessagingService ms = plugin.getMessagingService();
                if (ms != null && ms.isNetworkPlayer(operands[0])) {
                    knownOffline = true;
                } else {
                    var storage = plugin.getStorageOrWarn();
                    if (storage != null) {
                        UUID resolved = storage.resolvePlayerByName(operands[0]);
                        if (resolved != null) {
                            knownOffline = true;
                        }
                    }
                }
            }
        }

        if (online != null) {
            // Execute immediately on current thread for online recipient (tests expect immediate result)
            com.skyblockexp.ezeconomy.service.PaymentExecutor.execute(plugin, from, operands[0], amountDecimal, currency, knownOffline);
        } else {
            boolean ko = knownOffline;
            PlatformScheduler.runTaskAsync(plugin, () -> {
                com.skyblockexp.ezeconomy.service.PaymentExecutor.execute(plugin, from, operands[0], amountDecimal, currency, ko);
            });
        }
        return true;
    }

    // executeTransfer removed: PaymentExecutor centralizes transfer logic
}
