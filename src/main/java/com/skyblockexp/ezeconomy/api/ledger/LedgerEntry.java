package com.skyblockexp.ezeconomy.api.ledger;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/**
 * One immutable line in an account's ledger. {@code amount} is signed from the account's point of
 * view: positive when money came in, negative when it went out.
 */
public final class LedgerEntry {
    private final UUID account;
    private final String currency;
    private final BigDecimal amount;
    private final BigDecimal balanceAfter; // may be null when unknown
    private final LedgerCategory category;
    private final String counterparty;     // player name, bank name, plugin or staff member; may be null
    private final String details;         // free text such as a conversion rate; may be null
    private final long timestamp;

    public LedgerEntry(UUID account, String currency, BigDecimal amount, BigDecimal balanceAfter,
                       LedgerCategory category, String counterparty, long timestamp) {
        this(account, currency, amount, balanceAfter, category, counterparty, null, timestamp);
    }

    public LedgerEntry(UUID account, String currency, BigDecimal amount, BigDecimal balanceAfter,
                       LedgerCategory category, String counterparty, String details, long timestamp) {
        this.account = Objects.requireNonNull(account, "account");
        this.currency = Objects.requireNonNull(currency, "currency");
        this.amount = Objects.requireNonNull(amount, "amount");
        this.balanceAfter = balanceAfter;
        this.category = Objects.requireNonNull(category, "category");
        this.counterparty = counterparty;
        this.details = details;
        this.timestamp = timestamp;
    }

    public UUID getAccount() { return account; }
    public String getCurrency() { return currency; }
    public BigDecimal getAmount() { return amount; }
    /** Balance of the account right after this change, or {@code null} if it was not known. */
    public BigDecimal getBalanceAfter() { return balanceAfter; }
    public LedgerCategory getCategory() { return category; }
    /** The other side of the transaction, or {@code null}. */
    public String getCounterparty() { return counterparty; }
    /** Extra context (conversion rate, old balance of a /eco set, ...), or {@code null}. */
    public String getDetails() { return details; }
    public long getTimestamp() { return timestamp; }

    public boolean isIncoming() { return amount.signum() >= 0; }
}
