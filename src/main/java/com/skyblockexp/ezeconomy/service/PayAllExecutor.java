package com.skyblockexp.ezeconomy.service;

import com.skyblockexp.ezeconomy.api.events.PlayerPayPlayerEvent;
import com.skyblockexp.ezeconomy.api.storage.StorageProvider;
import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.api.storage.EconomyMutationResult;
import com.skyblockexp.ezeconomy.util.CurrencyUtil;
import com.skyblockexp.ezeconomy.util.EventDispatcher;
import com.skyblockexp.ezeconomy.util.MessageUtils;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Executes {@code /pay *} and {@code /payall}. */
public final class PayAllExecutor {

    private PayAllExecutor() {}

    /** One payment that passed its {@link PlayerPayPlayerEvent}. */
    private static final class Payment {
        private final UUID recipient;
        private final String creditCurrency;
        private final double creditAmount;
        private final BigDecimal fee;
        private final UUID feeRecipient;

        private Payment(UUID recipient, String creditCurrency, double creditAmount, BigDecimal fee, UUID feeRecipient) {
            this.recipient = recipient;
            this.creditCurrency = creditCurrency;
            this.creditAmount = creditAmount;
            this.fee = fee;
            this.feeRecipient = feeRecipient;
        }
    }

    /**
     * Pays {@code amount} to every recipient. Each recipient gets its own pay event, so listeners can
     * skip it or add a fee. All events and conversions are resolved before any money moves, and the
     * total is withdrawn in one step.
     *
     * <p>Players with the bypass-withdraw permission are not debited, so no fee is charged either.</p>
     *
     * <p>Must be called on the main thread.</p>
     */
    public static boolean execute(EzEconomyPlugin plugin, Player from, BigDecimal amount, String currency) {
        if (amount.signum() <= 0) {
            MessageUtils.send(from, plugin, "must_be_positive");
            return true;
        }
        StorageProvider storage = plugin.getStorageOrWarn();
        if (storage == null) return true;

        if (!plugin.getConfig().getBoolean("pay.pay_all.enabled", true)) {
            MessageUtils.send(from, plugin, "no_permission");
            return true;
        }
        boolean requirePerm = plugin.getConfig().getBoolean("pay.pay_all.require_permission", true);
        if (requirePerm && !(from.hasPermission("ezeconomy.user.payall") || from.hasPermission("ezeconomy.payall"))) {
            MessageUtils.send(from, plugin, "no_permission");
            return true;
        }
        boolean bypassWithdraw = from.hasPermission("ezeconomy.user.payall.bypasswithdraw")
                || from.hasPermission("ezeconomy.payall.bypasswithdraw");

        UUID fromUuid = from.getUniqueId();
        List<UUID> recipients = findRecipients(plugin, storage, fromUuid, currency);
        if (recipients.isEmpty()) {
            MessageUtils.send(from, plugin, "player_not_found");
            return true;
        }

        List<Payment> payments = new ArrayList<>();
        Set<String> cancelReasons = new LinkedHashSet<>();
        boolean cancelledWithoutReason = false;
        BigDecimal total = BigDecimal.ZERO;
        for (UUID recipient : recipients) {
            PlayerPayPlayerEvent event = new PlayerPayPlayerEvent(fromUuid, recipient, amount, currency);
            EventDispatcher.fireSync(plugin, event);
            if (event.isCancelled()) {
                String reason = event.getCancelReason();
                if (reason != null && !reason.isEmpty()) cancelReasons.add(reason);
                else cancelledWithoutReason = true;
                continue;
            }
            String creditCurrency = currency;
            double creditAmount = amount.doubleValue();
            String preferred = plugin.getCurrencyPreferenceManager().getPreferredCurrency(recipient);
            if (preferred != null && !preferred.equalsIgnoreCase(currency)
                    && !CurrencyUtil.isConversionBlocked(plugin, currency, preferred)) {
                creditCurrency = preferred;
                creditAmount = CurrencyUtil.convert(plugin, amount.doubleValue(), currency, preferred);
                if (Double.isNaN(creditAmount)) {
                    MessageUtils.send(from, plugin, "unknown_currency", Map.of("currency", preferred));
                    return true;
                }
            }
            if (creditAmount <= 0) {
                MessageUtils.send(from, plugin, "conversion_too_small");
                continue;
            }
            BigDecimal fee = bypassWithdraw ? BigDecimal.ZERO : event.getFee();
            payments.add(new Payment(recipient, creditCurrency, creditAmount, fee,
                    bypassWithdraw ? null : event.getFeeRecipient()));
            total = total.add(amount).add(fee);
        }

        cancelReasons.forEach(from::sendMessage);
        if (cancelledWithoutReason) MessageUtils.send(from, plugin, "payment_cancelled");
        if (payments.isEmpty()) return true;

        // With pay.use_vault the default currency moves through Vault; other currencies use storage.
        Economy vault = VaultPayments.find(plugin, currency);
        // Payer balance before the payments, reported in the post events.
        double balance = storage.getBalance(fromUuid, currency);
        if (!bypassWithdraw) {
            if (vault != null) {
                EconomyResponse withdrawal = vault.has(from, total.doubleValue())
                        ? vault.withdrawPlayer(from, total.doubleValue()) : null;
                if (withdrawal == null || !withdrawal.transactionSuccess()) {
                    MessageUtils.send(from, plugin, "not_enough_money");
                    return true;
                }
                balance = withdrawal.balance + total.doubleValue();
            } else if (balance < total.doubleValue() || !storage.tryWithdraw(fromUuid, currency, total.doubleValue())) {
                MessageUtils.send(from, plugin, "not_enough_money");
                return true;
            }
        }

        String amountDisplay = plugin.getCurrencyFormatter().formatPriceForMessage(amount.doubleValue(), currency);
        int paid = 0;
        for (Payment payment : payments) {
            double debit = bypassWithdraw ? 0.0 : amount.add(payment.fee).doubleValue();
            Economy recipientVault = payment.creditCurrency.equalsIgnoreCase(currency) ? vault : null;
            Double recipientAfter = creditRecipient(plugin, storage, recipientVault, payment);
            if (recipientAfter == null) {
                plugin.getLogger().warning("PayAllExecutor: could not credit " + payment.recipient);
                if (!bypassWithdraw) {
                    if (vault != null) VaultPayments.deposit(plugin, vault, fromUuid, debit);
                    else storage.deposit(fromUuid, currency, debit);
                }
                continue;
            }
            paid++;
            boolean feeCharged = PaymentExecutor.creditFee(plugin, storage, vault, fromUuid, currency, payment.fee, payment.feeRecipient);
            PaymentExecutor.firePostEvent(plugin, fromUuid, payment.recipient, currency, amount,
                    feeCharged ? payment.fee : BigDecimal.ZERO, feeCharged ? payment.feeRecipient : null,
                    balance, balance - debit,
                    recipientAfter - payment.creditAmount, recipientAfter);
            balance -= debit;

            OfflinePlayer op = Bukkit.getOfflinePlayer(payment.recipient);
            if (op != null && op.isOnline() && op.getPlayer() != null) {
                MessageUtils.send(op.getPlayer(), plugin, "received", Map.of("player", from.getName(), "amount", amountDisplay));
            }
        }

        String totalDisplay = plugin.getCurrencyFormatter().formatPriceForMessage(
                amount.multiply(BigDecimal.valueOf(paid)).doubleValue(), currency);
        String summary = MessageUtils.format(plugin, "paid_all_summary",
                Map.of("count", String.valueOf(paid), "total", totalDisplay, "amount", amountDisplay));
        // Fallback: if message key missing, send simple text
        if (summary == null || summary.isEmpty() || summary.contains("Message system not initialized")) {
            from.sendMessage("Paid " + paid + " players " + amountDisplay + " each (total " + totalDisplay + ")");
        } else {
            from.sendMessage(summary);
        }
        return true;
    }

    /** Returns the recipient's balance after the credit, or null if the credit failed. */
    private static Double creditRecipient(EzEconomyPlugin plugin, StorageProvider storage, Economy vault, Payment payment) {
        if (vault == null) {
            try {
                EconomyMutationResult result = storage.depositAndGetBalance(payment.recipient, payment.creditCurrency, payment.creditAmount);
                return result.isSuccess() ? result.getBalance() : null;
            } catch (RuntimeException e) {
                plugin.getLogger().warning("PayAllExecutor: deposit threw: " + e);
                return null;
            }
        }
        try {
            EconomyResponse response = vault.depositPlayer(Bukkit.getOfflinePlayer(payment.recipient), payment.creditAmount);
            return response.transactionSuccess() ? response.balance : null;
        } catch (RuntimeException e) {
            plugin.getLogger().warning("PayAllExecutor: Vault deposit threw: " + e);
            return null;
        }
    }

    private static List<UUID> findRecipients(EzEconomyPlugin plugin, StorageProvider storage, UUID payer, String currency) {
        List<UUID> recipients = new ArrayList<>();
        if (plugin.getConfig().getBoolean("pay.pay_all.include_offline", false)) {
            Map<UUID, Double> all = storage.getAllBalances(currency);
            if (all != null) {
                for (UUID uuid : all.keySet()) {
                    if (!uuid.equals(payer)) recipients.add(uuid);
                }
            }
        } else {
            // default: only online players
            for (Player player : Bukkit.getOnlinePlayers()) {
                if (!player.getUniqueId().equals(payer)) recipients.add(player.getUniqueId());
            }
        }
        return recipients;
    }
}
