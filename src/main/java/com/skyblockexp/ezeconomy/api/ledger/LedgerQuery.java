package com.skyblockexp.ezeconomy.api.ledger;

import java.util.Locale;

/** Which ledger entries to return and which page of them. Pages are 1-based. */
public final class LedgerQuery {
    public static final int DEFAULT_PAGE_SIZE = 10;
    public static final int MAX_PAGE_SIZE = 100;

    private final String currency;          // null = every currency
    private final LedgerCategory category;  // null = every category
    private final long since;               // epoch millis, 0 = no lower bound
    private final String actor;             // lower-case counterparty, null = anyone
    private final int page;
    private final int pageSize;

    public LedgerQuery(String currency, LedgerCategory category, int page, int pageSize) {
        this(currency, category, 0L, null, page, pageSize);
    }

    public LedgerQuery(String currency, LedgerCategory category, long since, String actor, int page, int pageSize) {
        this.currency = currency == null || currency.isEmpty() ? null : currency.toLowerCase(Locale.ROOT);
        this.category = category;
        this.since = Math.max(0L, since);
        this.actor = actor == null || actor.isEmpty() ? null : actor.toLowerCase(Locale.ROOT);
        this.page = Math.max(1, page);
        this.pageSize = Math.min(MAX_PAGE_SIZE, Math.max(1, pageSize));
    }

    public static LedgerQuery firstPage() {
        return new LedgerQuery(null, null, 1, DEFAULT_PAGE_SIZE);
    }

    public LedgerQuery withPage(int newPage) { return new LedgerQuery(currency, category, since, actor, newPage, pageSize); }
    public LedgerQuery withCategory(LedgerCategory newCategory) { return new LedgerQuery(currency, newCategory, since, actor, 1, pageSize); }
    public LedgerQuery withCurrency(String newCurrency) { return new LedgerQuery(newCurrency, category, since, actor, 1, pageSize); }
    public LedgerQuery withPageSize(int newSize) { return new LedgerQuery(currency, category, since, actor, page, newSize); }
    /** Only entries recorded at or after {@code epochMillis}. */
    public LedgerQuery withSince(long epochMillis) { return new LedgerQuery(currency, category, epochMillis, actor, 1, pageSize); }
    /** Only entries whose other party (staff member, plugin, player) is {@code name}, ignoring case. */
    public LedgerQuery withActor(String name) { return new LedgerQuery(currency, category, since, name, 1, pageSize); }

    public String getCurrency() { return currency; }
    public LedgerCategory getCategory() { return category; }
    public long getSince() { return since; }
    /** Lower-case name of the required other party, or {@code null}. */
    public String getActor() { return actor; }
    public int getPage() { return page; }
    public int getPageSize() { return pageSize; }

    public boolean matches(LedgerEntry entry) {
        if (category != null && entry.getCategory() != category) return false;
        if (currency != null && !currency.equalsIgnoreCase(entry.getCurrency())) return false;
        if (entry.getTimestamp() < since) return false;
        if (actor != null) {
            String other = entry.getCounterparty();
            if (other == null || !actor.equals(other.toLowerCase(Locale.ROOT))) return false;
        }
        return true;
    }
}
