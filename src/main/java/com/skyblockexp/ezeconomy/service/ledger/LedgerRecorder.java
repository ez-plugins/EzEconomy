package com.skyblockexp.ezeconomy.service.ledger;

import com.skyblockexp.ezeconomy.api.ledger.LedgerCategory;
import com.skyblockexp.ezeconomy.api.storage.StorageProvider;
import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;

import java.math.BigDecimal;
import java.util.UUID;

/** Small helper for commands: records a change and reads the balance it left behind. Never throws. */
public final class LedgerRecorder {
    private LedgerRecorder() {}

    /** Records {@code delta} for {@code account}; the balance after is read from storage. */
    public static void record(EzEconomyPlugin plugin, UUID account, String currency, double delta,
                              LedgerCategory category, String counterparty) {
        record(plugin, account, currency, delta, category, counterparty, null);
    }

    /** Same as above with free-text {@code details}. */
    public static void record(EzEconomyPlugin plugin, UUID account, String currency, double delta,
                              LedgerCategory category, String counterparty, String details) {
        try {
            LedgerService ledger = plugin.getLedgerService();
            if (!ledger.isEnabled()) return;
            BigDecimal after = null;
            StorageProvider storage = plugin.getStorage();
            if (storage != null) after = BigDecimal.valueOf(storage.getBalance(account, currency));
            ledger.record(account, currency, BigDecimal.valueOf(delta), after, category, counterparty, details);
        } catch (RuntimeException ex) {
            plugin.getLogger().warning("Could not record ledger entry: " + ex);
        }
    }
}
