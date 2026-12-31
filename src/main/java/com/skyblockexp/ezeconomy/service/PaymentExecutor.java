package com.skyblockexp.ezeconomy.service;

import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.util.MessageUtils;
import com.skyblockexp.ezeconomy.util.CurrencyUtil;
import com.skyblockexp.ezeconomy.storage.TransferLockManager;
import com.skyblockexp.ezeconomy.storage.TransferResult;
import com.skyblockexp.ezeconomy.api.events.PlayerPayPlayerEvent;
import com.skyblockexp.ezeconomy.api.events.PostTransactionEvent;
import com.skyblockexp.ezeconomy.api.events.TransactionType;
import com.skyblockexp.ezeconomy.api.storage.EconomyMutationResult;
import com.skyblockexp.ezeconomy.api.storage.StorageProvider;
import com.skyblockexp.ezeconomy.util.EventDispatcher;

import net.milkbowl.vault.economy.Economy;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

import java.math.BigDecimal;
import java.util.UUID;

public class PaymentExecutor {
    private static void debug(EzEconomyPlugin plugin, String message) {
        if (plugin != null && plugin.getConfig().getBoolean("debug", false)) {
            plugin.getLogger().info(message);
        }
    }
    /**
     * Execute a payment between players. Returns true if the operation completed (success or handled failure).
     */
    public static boolean execute(EzEconomyPlugin plugin, Player from, String toName, BigDecimal amountDecimal, String currency) {
        return execute(plugin, from, toName, amountDecimal, currency, false);
    }

    public static boolean execute(EzEconomyPlugin plugin, Player from, String toName, BigDecimal amountDecimal, String currency, boolean knownOffline) {
        if (from == null || toName == null || amountDecimal == null) return false;
        // A negative payment would move money from the recipient to the payer.
        if (amountDecimal.signum() <= 0) {
            MessageUtils.send(from, plugin, "must_be_positive");
            return true;
        }
        double netAmount = amountDecimal.doubleValue();
        StorageProvider storage = plugin.getStorageOrWarn();
        if (storage == null) return true;
        debug(plugin, "PaymentExecutor: start execute from=" + from.getName() + " toName=" + toName + " amount=" + netAmount + " currency=" + currency + " knownOffline=" + knownOffline);

        Player online = Bukkit.getPlayerExact(toName);
        OfflinePlayer toOffline = online != null ? online : null;

        UUID fromUuid = from.getUniqueId();

        if (online == null) {
            OfflinePlayer localOffline = Bukkit.getOfflinePlayer(toName);
            boolean localKnown = localOffline != null && localOffline.hasPlayedBefore();

            if (localKnown) {
                toOffline = localOffline;
            } else if (knownOffline) {
                UUID resolvedUuid = null;
                com.skyblockexp.ezeconomy.messaging.MessagingService ms = plugin.getMessagingService();
                if (ms != null) {
                    resolvedUuid = ms.getNetworkPlayerUuid(toName);
                }
                if (resolvedUuid == null) {
                    StorageProvider storageForResolve = plugin.getStorageOrWarn();
                    if (storageForResolve != null) {
                        resolvedUuid = storageForResolve.resolvePlayerByName(toName);
                    }
                }
                if (resolvedUuid != null) {
                    toOffline = Bukkit.getOfflinePlayer(resolvedUuid);
                } else {
                    toOffline = localOffline;
                }
            }

            if (toOffline == null) {
                debug(plugin, "PaymentExecutor: recipient not found, aborting");
                MessageUtils.send(from, plugin, "player_not_found");
                return true;
            }
        }
        debug(plugin, "PaymentExecutor: executing transfer from=" + from.getName() + " to=" + toName + " online=" + (online!=null));

        if (toOffline.getUniqueId().equals(fromUuid)) {
            MessageUtils.send(from, plugin, "cannot_pay_self");
            return true;
        }

        // Fire event (must be synchronous)
        final PlayerPayPlayerEvent payEvent = new PlayerPayPlayerEvent(fromUuid, toOffline.getUniqueId(), amountDecimal, currency);
        EventDispatcher.fireSync(plugin, payEvent);
        if (payEvent.isCancelled()) {
            String reason = payEvent.getCancelReason();
            if (reason != null && !reason.isEmpty()) {
                from.sendMessage(reason);
            } else {
                MessageUtils.send(from, plugin, "payment_cancelled");
            }
            return true;
        }
        // The payer is debited amount + fee; the payee is credited the amount only.
        final BigDecimal fee = payEvent.getFee();
        final UUID feeRecipient = payEvent.getFeeRecipient();
        final double debitAmount = amountDecimal.add(fee).doubleValue();

        // Recipient currency preference
        String recipientCurrency = plugin.getCurrencyPreferenceManager().getPreferredCurrency(toOffline.getUniqueId());
        // With a blocked conversion the recipient is paid in the currency that was sent
        if (recipientCurrency != null && !recipientCurrency.equalsIgnoreCase(currency)
                && !CurrencyUtil.isConversionBlocked(plugin, currency, recipientCurrency)) {
            UUID toUuid = toOffline.getUniqueId();
            UUID first = fromUuid.compareTo(toUuid) <= 0 ? fromUuid : toUuid;
            UUID second = fromUuid.compareTo(toUuid) <= 0 ? toUuid : fromUuid;

            ConvertedTransfer moved = null;
            boolean done = false;

            // Prefer distributed locking if available
            com.skyblockexp.ezeconomy.lock.LockManager lm = plugin.getLockManager();
            if (lm != null) {
                UUID[] uuids = new UUID[]{first, second};
                String[] tokens = null;
                try {
                    tokens = lm.acquireOrdered(uuids, 5000L, 50L, 100);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    tokens = null;
                }
                if (tokens != null) {
                    try {
                        moved = transferConverted(plugin, storage, from, toUuid, currency, recipientCurrency, netAmount, debitAmount);
                        done = true;
                    } finally {
                        lm.releaseOrdered(uuids, tokens);
                    }
                }
                // fallthrough to local locking
            }

            // Fallback: local in-JVM locks
            if (!done) {
                java.util.concurrent.locks.ReentrantLock firstLock = TransferLockManager.getLock(first);
                java.util.concurrent.locks.ReentrantLock secondLock = first.equals(second) ? firstLock : TransferLockManager.getLock(second);
                firstLock.lock();
                if (!first.equals(second)) secondLock.lock();
                try {
                    moved = transferConverted(plugin, storage, from, toUuid, currency, recipientCurrency, netAmount, debitAmount);
                } finally {
                    if (!first.equals(second)) secondLock.unlock();
                    firstLock.unlock();
                }
            }
            if (moved == null) return true;

            // Fee and post event run after the locks are released: dispatching the event may have to
            // wait for the main thread, which could itself be waiting on one of these locks.
            boolean feeCharged = creditFee(plugin, storage, null, fromUuid, currency, fee, feeRecipient);
            firePostEvent(plugin, fromUuid, toUuid, currency, amountDecimal,
                    feeCharged ? fee : BigDecimal.ZERO, feeCharged ? feeRecipient : null,
                    moved.sourceAfter + debitAmount, moved.sourceAfter,
                    moved.targetAfter - moved.creditAmount, moved.targetAfter,
                    recipientCurrency, moved.creditAmount);

            double creditAmount = moved.creditAmount;
            String payerDisplay = plugin.getCurrencyFormatter().formatPriceForMessage(netAmount, currency);
            String receiverDisplay = plugin.getCurrencyFormatter().formatPriceForMessage(creditAmount, recipientCurrency);
            String defaultCur = plugin.getDefaultCurrency();
            if (!currency.equalsIgnoreCase(defaultCur)) {
                double equiv = CurrencyUtil.convert(plugin, netAmount, currency, defaultCur);
                if (!Double.isNaN(equiv)) {
                    String equivDisplay = plugin.getCurrencyFormatter().formatPriceForMessage(equiv, defaultCur);
                    MessageUtils.send(from, plugin, "paid_other_currency", java.util.Map.of("player", nameOf(toOffline, toName), "amount", payerDisplay, "amount_default", equivDisplay));
                } else {
                    MessageUtils.send(from, plugin, "paid", java.util.Map.of("player", nameOf(toOffline, toName), "amount", payerDisplay));
                }
            } else {
                MessageUtils.send(from, plugin, "paid", java.util.Map.of("player", nameOf(toOffline, toName), "amount", payerDisplay));
            }
            if (toOffline.isOnline() && toOffline.getPlayer() != null) {
                if (!currency.equalsIgnoreCase(defaultCur)) {
                    double equiv = CurrencyUtil.convert(plugin, creditAmount, recipientCurrency, defaultCur);
                    if (!Double.isNaN(equiv)) {
                        String equivDisplay = plugin.getCurrencyFormatter().formatPriceForMessage(equiv, defaultCur);
                        MessageUtils.send(toOffline.getPlayer(), plugin, "received_other_currency", java.util.Map.of("player", from.getName(), "amount", receiverDisplay, "amount_default", equivDisplay));
                    } else {
                        MessageUtils.send(toOffline.getPlayer(), plugin, "received", java.util.Map.of("player", from.getName(), "amount", receiverDisplay));
                    }
                } else {
                    MessageUtils.send(toOffline.getPlayer(), plugin, "received", java.util.Map.of("player", from.getName(), "amount", receiverDisplay));
                }
            } else {
                notifyCrossServer(plugin, toUuid, nameOf(toOffline, toName), from.getName(), receiverDisplay, recipientCurrency);
            }
            return true;
        }

        // Simple transfer: through Vault when enabled, otherwise one atomic storage transfer
        final double sourceAfter;
        final double targetAfter;
        final Economy vault = VaultPayments.find(plugin, currency);
        if (vault != null) {
            debug(plugin, "PaymentExecutor: performing transfer via Vault");
            VaultPayments.Balances balances = VaultPayments.transfer(plugin, vault, from, toOffline, debitAmount, netAmount);
            if (balances == null) return true;
            sourceAfter = balances.sourceAfter;
            targetAfter = balances.targetAfter;
        } else {
            debug(plugin, "PaymentExecutor: performing simple transfer via storage.transfer");
            TransferResult transfer = fee.signum() == 0
                    ? storage.transfer(fromUuid, toOffline.getUniqueId(), currency, netAmount)
                    : storage.transfer(fromUuid, toOffline.getUniqueId(), currency, debitAmount, netAmount);
            plugin.getLogger().info("PaymentExecutor: transfer result success=" + transfer.isSuccess()
                    + " debit=" + debitAmount + " " + currency
                    + " fromBalancePost=" + transfer.getFromBalance()
                    + " toBalancePost=" + transfer.getToBalance());
            if (!transfer.isSuccess()) {
                debug(plugin, "PaymentExecutor: transfer failed, sending not_enough_money");
                MessageUtils.send(from, plugin, "not_enough_money");
                return true;
            }
            sourceAfter = transfer.getFromBalance();
            targetAfter = transfer.getToBalance();
        }

        boolean feeCharged = creditFee(plugin, storage, vault, fromUuid, currency, fee, feeRecipient);
        firePostEvent(plugin, fromUuid, toOffline.getUniqueId(), currency, amountDecimal,
                feeCharged ? fee : BigDecimal.ZERO, feeCharged ? feeRecipient : null,
                sourceAfter + debitAmount, sourceAfter,
                targetAfter - netAmount, targetAfter);

        String amountWithSymbol = plugin.getCurrencyFormatter().formatPriceForMessage(netAmount, currency);
        String defaultCur = plugin.getDefaultCurrency();
        if (!currency.equalsIgnoreCase(defaultCur)) {
            double equiv = CurrencyUtil.convert(plugin, netAmount, currency, defaultCur);
            if (!Double.isNaN(equiv)) {
                String equivDisplay = plugin.getCurrencyFormatter().formatPriceForMessage(equiv, defaultCur);
                MessageUtils.send(from, plugin, "paid_other_currency", java.util.Map.of("player", nameOf(toOffline, toName), "amount", amountWithSymbol, "amount_default", equivDisplay));
            } else {
                MessageUtils.send(from, plugin, "paid", java.util.Map.of("player", nameOf(toOffline, toName), "amount", amountWithSymbol));
            }
        } else {
            MessageUtils.send(from, plugin, "paid", java.util.Map.of("player", nameOf(toOffline, toName), "amount", amountWithSymbol));
        }
        if (toOffline.isOnline() && toOffline.getPlayer() != null) {
            MessageUtils.send(toOffline.getPlayer(), plugin, "received", java.util.Map.of("player", from.getName(), "amount", amountWithSymbol));
        } else {
            notifyCrossServer(plugin, toOffline.getUniqueId(), nameOf(toOffline, toName), from.getName(), amountWithSymbol, currency);
        }
        return true;
    }

    /** Balances after a converted-currency transfer. */
    private static String nameOf(OfflinePlayer player, String typed) {
        return player.getName() == null ? typed : player.getName();
    }

    private static final class ConvertedTransfer {
        private final double creditAmount;
        private final double sourceAfter;
        private final double targetAfter;

        private ConvertedTransfer(double creditAmount, double sourceAfter, double targetAfter) {
            this.creditAmount = creditAmount;
            this.sourceAfter = sourceAfter;
            this.targetAfter = targetAfter;
        }
    }

    /**
     * Debits the payer and credits the converted amount to the payee. The caller must hold the locks
     * for both accounts. Returns null, after telling the payer why, if nothing was moved.
     */
    private static ConvertedTransfer transferConverted(EzEconomyPlugin plugin, StorageProvider storage, Player from,
                                                       UUID toUuid, String currency, String recipientCurrency,
                                                       double netAmount, double debitAmount) {
        UUID fromUuid = from.getUniqueId();
        double fromBalance = storage.getBalance(fromUuid, currency);
        debug(plugin, "PaymentExecutor: currency-preference path fromBalance=" + fromBalance + " debitAmount=" + debitAmount);
        if (fromBalance < debitAmount) {
            debug(plugin, "PaymentExecutor: not enough money (balance < amount)");
            MessageUtils.send(from, plugin, "not_enough_money");
            return null;
        }
        double creditAmount = CurrencyUtil.convert(plugin, netAmount, currency, recipientCurrency);
        if (Double.isNaN(creditAmount)) {
            MessageUtils.send(from, plugin, "unknown_currency", java.util.Map.of("currency", recipientCurrency));
            return null;
        }
        if (creditAmount <= 0) {
            MessageUtils.send(from, plugin, "conversion_too_small");
            return null;
        }
        boolean withdrew = storage.tryWithdraw(fromUuid, currency, debitAmount);
        debug(plugin, "PaymentExecutor: tryWithdraw result=" + withdrew);
        if (!withdrew) {
            MessageUtils.send(from, plugin, "not_enough_money");
            return null;
        }
        debug(plugin, "PaymentExecutor: depositing " + creditAmount + " " + recipientCurrency + " to " + toUuid);
        EconomyMutationResult credit;
        try {
            credit = storage.depositAndGetBalance(toUuid, recipientCurrency, creditAmount);
        } catch (RuntimeException e) {
            plugin.getLogger().warning("PaymentExecutor: deposit threw: " + e);
            credit = EconomyMutationResult.failure(0.0, "Storage failure");
        }
        if (!credit.isSuccess()) {
            storage.deposit(fromUuid, currency, debitAmount);
            MessageUtils.send(from, plugin, "payment_cancelled");
            return null;
        }
        return new ConvertedTransfer(creditAmount, fromBalance - debitAmount, credit.getBalance());
    }

    /**
     * Pays an already debited fee to its recipient. Without a recipient the fee stays out of the
     * economy. If the recipient cannot be credited the payer is refunded and false is returned.
     * A non-null {@code vault} is used instead of storage.
     */
    static boolean creditFee(EzEconomyPlugin plugin, StorageProvider storage, Economy vault, UUID payer,
                             String currency, BigDecimal fee, UUID feeRecipient) {
        if (fee.signum() == 0 || feeRecipient == null) return true;
        if (credit(plugin, storage, vault, feeRecipient, currency, fee.doubleValue())) return true;
        plugin.getLogger().warning("PaymentExecutor: could not credit fee of " + fee + " " + currency
                + " to " + feeRecipient + ", refunding " + payer);
        if (!credit(plugin, storage, vault, payer, currency, fee.doubleValue())) {
            plugin.getLogger().severe("PaymentExecutor: could not refund fee of " + fee + " " + currency + " to " + payer);
        }
        return false;
    }

    private static boolean credit(EzEconomyPlugin plugin, StorageProvider storage, Economy vault, UUID uuid,
                                  String currency, double amount) {
        if (vault != null) return VaultPayments.deposit(plugin, vault, uuid, amount);
        return storage.depositAndGetBalance(uuid, currency, amount).isSuccess();
    }

    static void firePostEvent(EzEconomyPlugin plugin, UUID from, UUID to, String currency, BigDecimal amount,
                              BigDecimal fee, UUID feeRecipient, double sourceBefore, double sourceAfter,
                              double targetBefore, double targetAfter) {
        firePostEvent(plugin, from, to, currency, amount, fee, feeRecipient, sourceBefore, sourceAfter,
                targetBefore, targetAfter, null, 0);
    }

    /**
     * @param recipientCurrency currency the payee was credited in when it differs from {@code currency}, else null
     * @param creditAmount      amount credited in {@code recipientCurrency}
     */
    static void firePostEvent(EzEconomyPlugin plugin, UUID from, UUID to, String currency, BigDecimal amount,
                              BigDecimal fee, UUID feeRecipient, double sourceBefore, double sourceAfter,
                              double targetBefore, double targetAfter, String recipientCurrency, double creditAmount) {
        recordPayLedger(plugin, from, to, currency, amount, fee, feeRecipient,
                sourceAfter, targetAfter, recipientCurrency, creditAmount);
        EventDispatcher.fireSync(plugin, new PostTransactionEvent(from, to, amount, TransactionType.PAY, true,
                BigDecimal.valueOf(sourceBefore), BigDecimal.valueOf(sourceAfter),
                BigDecimal.valueOf(targetBefore), BigDecimal.valueOf(targetAfter),
                currency, fee, feeRecipient));
    }

    /** Writes both sides of a payment (and the fee, if any) to the ledger. Never throws. */
    private static void recordPayLedger(EzEconomyPlugin plugin, UUID from, UUID to, String currency,
                                        BigDecimal amount, BigDecimal fee, UUID feeRecipient,
                                        double sourceAfter, double targetAfter,
                                        String recipientCurrency, double creditAmount) {
        try {
            com.skyblockexp.ezeconomy.service.ledger.LedgerService ledger = plugin.getLedgerService();
            if (!ledger.isEnabled()) return;
            com.skyblockexp.ezeconomy.api.ledger.LedgerCategory pay = com.skyblockexp.ezeconomy.api.ledger.LedgerCategory.PAY;
            String fromName = nameOf(from);
            String toName = nameOf(to);
            BigDecimal paid = amount.add(fee == null ? BigDecimal.ZERO : fee);
            boolean hasFee = fee != null && fee.signum() > 0;
            boolean converted = recipientCurrency != null && !recipientCurrency.equalsIgnoreCase(currency);
            StringBuilder payerDetails = new StringBuilder();
            if (hasFee) payerDetails.append("includes fee of ").append(fee.stripTrailingZeros().toPlainString());
            if (converted) {
                if (payerDetails.length() > 0) payerDetails.append("; ");
                payerDetails.append("recipient got ").append(BigDecimal.valueOf(creditAmount).stripTrailingZeros().toPlainString())
                        .append(' ').append(recipientCurrency);
            }
            ledger.record(from, currency, paid.negate(), BigDecimal.valueOf(sourceAfter), pay, toName,
                    payerDetails.length() == 0 ? null : payerDetails.toString());
            if (converted) {
                ledger.record(to, recipientCurrency, BigDecimal.valueOf(creditAmount), BigDecimal.valueOf(targetAfter), pay, fromName,
                        "sent as " + amount.stripTrailingZeros().toPlainString() + " " + currency);
            } else {
                ledger.record(to, currency, amount, BigDecimal.valueOf(targetAfter), pay, fromName);
            }
            if (feeRecipient != null && hasFee) {
                ledger.record(feeRecipient, currency, fee, null, pay, fromName, "payment fee");
            }
        } catch (RuntimeException ex) {
            plugin.getLogger().warning("Could not record payment in the ledger: " + ex);
        }
    }

    private static String nameOf(UUID uuid) {
        String name = Bukkit.getOfflinePlayer(uuid).getName();
        return name == null ? uuid.toString() : name;
    }

    private static void notifyCrossServer(EzEconomyPlugin plugin, UUID recipientUuid,
                                           String recipientName, String senderName,
                                           String amount, String currency) {
        if (!plugin.getConfig().getBoolean("cross-server.enabled", false)) return;
        com.skyblockexp.ezeconomy.messaging.MessagingService ms = plugin.getMessagingService();
        if (ms == null) return;
        ms.sendPaymentNotification(recipientUuid, recipientName, senderName, amount, currency);
        debug(plugin, "PaymentExecutor: sent cross-server notification for " + recipientName);
    }
}
