package com.skyblockexp.ezeconomy.api.ledger;

import java.util.Collections;
import java.util.List;

/** One page of ledger entries, newest first, plus the totals needed to page through the rest. */
public final class LedgerPage {
    private final List<LedgerEntry> entries;
    private final int page;
    private final int pageSize;
    private final int totalEntries;

    public LedgerPage(List<LedgerEntry> entries, int page, int pageSize, int totalEntries) {
        this.entries = Collections.unmodifiableList(entries);
        this.page = page;
        this.pageSize = pageSize;
        this.totalEntries = totalEntries;
    }

    public List<LedgerEntry> getEntries() { return entries; }
    public int getPage() { return page; }
    public int getPageSize() { return pageSize; }
    public int getTotalEntries() { return totalEntries; }
    public int getTotalPages() { return Math.max(1, (totalEntries + pageSize - 1) / pageSize); }
    public boolean hasPrevious() { return page > 1; }
    public boolean hasNext() { return page < getTotalPages(); }
}
