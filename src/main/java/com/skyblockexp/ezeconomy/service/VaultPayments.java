package com.skyblockexp.ezeconomy.service;

import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.util.MessageUtils;
import com.skyblockexp.ezeconomy.util.scheduler.PlatformScheduler;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.RegisteredServiceProvider;

import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;

/**
 * Moves payment money through the registered Vault economy when {@code pay.use_vault} is enabled, so
 * plugins that wrap Vault see player payments. All Vault calls are made on the main thread.
 */
final class VaultPayments {

    private VaultPayments() {}

    /** Balances reported by Vault after a transfer. */
    static final class Balances {
        final double sourceAfter;
        final double targetAfter;

        private Balances(double sourceAfter, double targetAfter) {
            this.sourceAfter = sourceAfter;
            this.targetAfter = targetAfter;
        }
    }

    /**
     * Returns the Vault economy to pay through, or {@code null} to pay through storage directly:
     * the option is off, the currency is not the default one (Vault calls cannot name a currency),
     * or no economy is registered.
     */
    static Economy find(EzEconomyPlugin plugin, String currency) {
        if (!plugin.getConfig().getBoolean("pay.use_vault", false)) return null;
        if (!plugin.getDefaultCurrency().equalsIgnoreCase(currency)) return null;
        RegisteredServiceProvider<Economy> registration =
                plugin.getServer().getServicesManager().getRegistration(Economy.class);
        return registration == null ? null : registration.getProvider();
    }

    /**
     * Withdraws {@code debit} from the payer and deposits {@code amount} to the payee. These are two
     * separate calls, so a failed deposit is refunded. Returns null, after telling the payer, if the
     * payment did not happen.
     */
    static Balances transfer(EzEconomyPlugin plugin, Economy economy, Player from, OfflinePlayer to,
                             double debit, double amount) {
        return onMainThread(plugin, () -> {
            if (!economy.has(from, debit)) {
                MessageUtils.send(from, plugin, "not_enough_money");
                return null;
            }
            EconomyResponse withdrawal = economy.withdrawPlayer(from, debit);
            if (!withdrawal.transactionSuccess()) {
                MessageUtils.send(from, plugin, "payment_cancelled");
                return null;
            }
            EconomyResponse deposit = deposit(plugin, economy, to, amount);
            if (deposit == null || !deposit.transactionSuccess()) {
                refund(plugin, economy, from, debit);
                MessageUtils.send(from, plugin, "payment_cancelled");
                return null;
            }
            return new Balances(withdrawal.balance, deposit.balance);
        });
    }

    /** Deposits through Vault. Returns false if the economy refused or threw. */
    static boolean deposit(EzEconomyPlugin plugin, Economy economy, UUID to, double amount) {
        Boolean deposited = onMainThread(plugin, () -> {
            EconomyResponse response = deposit(plugin, economy, Bukkit.getOfflinePlayer(to), amount);
            return response != null && response.transactionSuccess();
        });
        return Boolean.TRUE.equals(deposited);
    }

    private static EconomyResponse deposit(EzEconomyPlugin plugin, Economy economy, OfflinePlayer to, double amount) {
        try {
            return economy.depositPlayer(to, amount);
        } catch (RuntimeException e) {
            // A third-party wrapper must not leave the payer debited with no refund.
            plugin.getLogger().warning("Vault deposit of " + amount + " to " + to.getUniqueId() + " threw: " + e);
            return null;
        }
    }

    private static void refund(EzEconomyPlugin plugin, Economy economy, OfflinePlayer payer, double amount) {
        EconomyResponse response = deposit(plugin, economy, payer, amount);
        if (response == null || !response.transactionSuccess()) {
            plugin.getLogger().severe("Could not refund " + amount + " to " + payer.getUniqueId()
                    + " after a failed Vault payment");
        }
    }

    private static <T> T onMainThread(EzEconomyPlugin plugin, Callable<T> task) {
        try {
            // Payments record their own PAY ledger entries; keep the Vault hook from adding SHOP duplicates.
            Callable<T> quiet = () -> com.skyblockexp.ezeconomy.service.ledger.LedgerContext.callSuppressed(task);
            if (plugin.getServer().isPrimaryThread()) return quiet.call();
            return PlatformScheduler.callSync(plugin, quiet);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException e) {
            plugin.getLogger().warning("Vault payment failed: " + e.getCause());
        } catch (Exception e) {
            plugin.getLogger().warning("Vault payment failed: " + e);
        }
        return null;
    }
}
