package com.skyblockexp.ezeconomy.service.ledger;

import com.skyblockexp.ezeconomy.api.ledger.LedgerCategory;
import com.skyblockexp.ezeconomy.api.ledger.LedgerPage;
import com.skyblockexp.ezeconomy.api.ledger.LedgerQuery;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Per-account transaction history ("where did my money go"). Recording never blocks the caller and
 * never throws: a failing ledger must not make a payment fail.
 */
public interface LedgerService {
    boolean isEnabled();

    /**
     * Records one change to {@code account}.
     *
     * @param amount       signed change from the account's point of view (negative = money left)
     * @param balanceAfter balance right after the change, or {@code null} if unknown
     * @param counterparty the other side (player, bank, plugin, staff member), or {@code null}
     */
    void record(UUID account, String currency, BigDecimal amount, BigDecimal balanceAfter,
                LedgerCategory category, String counterparty);

    /** Same as above with free-text {@code details} (for example a conversion rate). */
    void record(UUID account, String currency, BigDecimal amount, BigDecimal balanceAfter,
                LedgerCategory category, String counterparty, String details);

    /** Reads a page of history, newest first, off the calling thread. */
    CompletableFuture<LedgerPage> query(UUID account, LedgerQuery query);

    /** Reads a page across every account (the audit view), newest first, off the calling thread. */
    CompletableFuture<LedgerPage> queryAll(LedgerQuery query);

    /** Waits for queued writes and stops the writer thread. */
    void shutdown();
}
