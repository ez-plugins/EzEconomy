package com.skyblockexp.ezeconomy.storage;

import com.skyblockexp.ezeconomy.api.events.BankPostTransactionEvent;
import com.skyblockexp.ezeconomy.api.events.BankPreTransactionEvent;
import com.skyblockexp.ezeconomy.api.events.TransactionType;
import com.skyblockexp.ezeconomy.api.storage.EconomyMutationResult;
import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.util.EventDispatcher;
import java.math.BigDecimal;
import java.util.function.Supplier;

/**
 * Fires the bank transaction events around a single bank mutation, so every code path of a
 * provider lets other plugins veto and observe it.
 */
final class BankEventGuard {

    private BankEventGuard() {
    }

    static EconomyMutationResult apply(EzEconomyPlugin plugin, String name, double amount, TransactionType type,
                                       Supplier<EconomyMutationResult> mutation) {
        BigDecimal value = BigDecimal.valueOf(amount);
        BankPreTransactionEvent pre = new BankPreTransactionEvent(name, null, value, type);
        if (!EventDispatcher.fireSyncAndAllow(plugin, pre)) {
            return EconomyMutationResult.failure(0.0, "Transaction cancelled");
        }
        EconomyMutationResult result = mutation.get();
        if (result.isSuccess()) {
            BigDecimal after = BigDecimal.valueOf(result.getBalance());
            BigDecimal before = type == TransactionType.BANK_DEPOSIT ? after.subtract(value) : after.add(value);
            EventDispatcher.fireSync(plugin, new BankPostTransactionEvent(name, null, value, type, true, before, after));
        }
        return result;
    }
}
