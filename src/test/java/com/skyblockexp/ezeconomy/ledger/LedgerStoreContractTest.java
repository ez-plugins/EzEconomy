package com.skyblockexp.ezeconomy.ledger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.skyblockexp.ezeconomy.api.ledger.LedgerCategory;
import com.skyblockexp.ezeconomy.api.ledger.LedgerEntry;
import com.skyblockexp.ezeconomy.api.ledger.LedgerPage;
import com.skyblockexp.ezeconomy.api.ledger.LedgerQuery;
import com.skyblockexp.ezeconomy.api.ledger.LedgerStore;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

abstract class LedgerStoreContractTest {
    @TempDir protected Path dir;
    protected final UUID account = UUID.randomUUID();
    protected UUID account() { return account; }
    protected LedgerStore store;

    /** A fresh, empty store that keeps roughly {@code maxEntriesPerAccount} entries per account. */
    protected abstract LedgerStore create(Path dir, int maxEntriesPerAccount) throws Exception;

    @BeforeEach
    void setUp() throws Exception {
        store = create(dir, 1000);
    }

    private LedgerEntry entry(String amount, LedgerCategory category, String who, long time) {
        return new LedgerEntry(account, "dollar", new BigDecimal(amount), new BigDecimal("100.50"), category, who, time);
    }

    @Test
    void query_returnsNewestEntryFirst() throws Exception {
        store.append(entry("1", LedgerCategory.PAY, "a", 1000));
        store.append(entry("2", LedgerCategory.PAY, "b", 2000));

        LedgerPage page = store.query(account, LedgerQuery.firstPage());

        assertEquals(2, page.getTotalEntries());
        assertEquals(2000, page.getEntries().get(0).getTimestamp());
        assertEquals(1000, page.getEntries().get(1).getTimestamp());
    }

    @Test
    void query_withCategoryFilter_returnsOnlyThatCategory() throws Exception {
        store.append(entry("1", LedgerCategory.PAY, "a", 1));
        store.append(entry("5", LedgerCategory.ADMIN, "console", 2));
        store.append(entry("-3", LedgerCategory.BANK, "vault", 3));

        LedgerPage page = store.query(account, LedgerQuery.firstPage().withCategory(LedgerCategory.ADMIN));

        assertEquals(1, page.getTotalEntries());
        assertEquals("console", page.getEntries().get(0).getCounterparty());
    }

    @Test
    void query_withCurrencyFilter_ignoresOtherCurrencies() throws Exception {
        store.append(entry("1", LedgerCategory.PAY, "a", 1));
        store.append(new LedgerEntry(account, "gems", BigDecimal.TEN, null, LedgerCategory.SHOP, null, 2));

        LedgerPage page = store.query(account, LedgerQuery.firstPage().withCurrency("GEMS"));

        assertEquals(1, page.getTotalEntries());
        assertEquals("gems", page.getEntries().get(0).getCurrency());
    }

    @Test
    void query_pagesThroughEntries() throws Exception {
        for (int i = 1; i <= 25; i++) store.append(entry("1", LedgerCategory.PAY, "p" + i, i));

        LedgerPage second = store.query(account, new LedgerQuery(null, null, 2, 10));
        LedgerPage third = store.query(account, new LedgerQuery(null, null, 3, 10));

        assertEquals(3, second.getTotalPages());
        assertEquals("p15", second.getEntries().get(0).getCounterparty());
        assertEquals(5, third.getEntries().size());
        assertEquals("p5", third.getEntries().get(0).getCounterparty());
        assertTrue(second.hasPrevious());
        assertTrue(second.hasNext());
        assertFalse(third.hasNext());
    }

    @Test
    void query_pagePastTheEnd_returnsNoEntriesButKeepsTotals() throws Exception {
        store.append(entry("1", LedgerCategory.PAY, "a", 1));

        LedgerPage page = store.query(account, new LedgerQuery(null, null, 9, 10));

        assertTrue(page.getEntries().isEmpty());
        assertEquals(1, page.getTotalEntries());
    }

    @Test
    void query_unknownAccount_isEmpty() throws Exception {
        LedgerPage page = store.query(UUID.randomUUID(), LedgerQuery.firstPage());

        assertEquals(0, page.getTotalEntries());
        assertEquals(1, page.getTotalPages());
    }

    @Test
    void roundTrip_preservesAmountSignBalanceAndSpecialCharacters() throws Exception {
        String nasty = "tab\there\nnewline\\backslash";
        store.append(new LedgerEntry(account, "dollar", new BigDecimal("-12.345"), new BigDecimal("7.5"),
                LedgerCategory.BANK, nasty, 42L));
        store.append(new LedgerEntry(account, "dollar", new BigDecimal("1"), null, LedgerCategory.SHOP, null, 43L));

        LedgerPage page = store.query(account, LedgerQuery.firstPage());

        LedgerEntry noBalance = page.getEntries().get(0);
        assertNull(noBalance.getBalanceAfter());
        assertNull(noBalance.getCounterparty());
        LedgerEntry out = page.getEntries().get(1);
        assertEquals(new BigDecimal("-12.345"), out.getAmount());
        assertFalse(out.isIncoming());
        assertEquals(new BigDecimal("7.5"), out.getBalanceAfter());
        assertEquals(nasty, out.getCounterparty());
    }

    @Test
    void entriesOfDifferentAccounts_stayApart() throws Exception {
        UUID other = UUID.randomUUID();
        store.append(entry("1", LedgerCategory.PAY, "mine", 1));
        store.append(new LedgerEntry(other, "dollar", BigDecimal.ONE, null, LedgerCategory.PAY, "theirs", 2));

        assertEquals("mine", store.query(account, LedgerQuery.firstPage()).getEntries().get(0).getCounterparty());
        assertEquals("theirs", store.query(other, LedgerQuery.firstPage()).getEntries().get(0).getCounterparty());
    }

    @Test
    void roundTrip_preservesDetails() throws Exception {
        store.append(new LedgerEntry(account, "dollar", BigDecimal.ONE, null, LedgerCategory.CONVERSION,
                "gems", "100 dollar -> 50 gems @ 0.5", 7L));

        assertEquals("100 dollar -> 50 gems @ 0.5",
                store.query(account, LedgerQuery.firstPage()).getEntries().get(0).getDetails());
    }

    @Test
    void append_pastMaximum_eventuallyDropsTheOldestEntriesAndKeepsTheNewest() throws Exception {
        LedgerStore small = create(dir.resolve("small"), 10);
        for (int i = 1; i <= 200; i++) small.append(entry("1", LedgerCategory.PAY, "p" + i, i));

        LedgerPage page = small.query(account, new LedgerQuery(null, null, 1, 100));

        assertTrue(page.getTotalEntries() >= 10 && page.getTotalEntries() <= 60, "kept " + page.getTotalEntries());
        assertEquals("p200", page.getEntries().get(0).getCounterparty());
        assertFalse(page.getEntries().stream().anyMatch(e -> "p1".equals(e.getCounterparty())));
    }

    @Test
    void query_withSince_dropsOlderEntries() throws Exception {
        store.append(entry("1", LedgerCategory.PAY, "old", 100));
        store.append(entry("1", LedgerCategory.PAY, "edge", 200));
        store.append(entry("1", LedgerCategory.PAY, "new", 300));

        LedgerPage page = store.query(account, LedgerQuery.firstPage().withSince(200));

        assertEquals(2, page.getTotalEntries());
        assertEquals("new", page.getEntries().get(0).getCounterparty());
        assertEquals("edge", page.getEntries().get(1).getCounterparty());
    }

    @Test
    void query_withActor_matchesTheCounterpartyIgnoringCase() throws Exception {
        store.append(entry("1", LedgerCategory.ADMIN, "Steve", 1));
        store.append(entry("2", LedgerCategory.ADMIN, "Alex", 2));
        store.append(entry("3", LedgerCategory.SHOP, null, 3));

        LedgerPage page = store.query(account, LedgerQuery.firstPage().withActor("sTEVE"));

        assertEquals(1, page.getTotalEntries());
        assertEquals(new BigDecimal("1"), page.getEntries().get(0).getAmount());
    }

    @Test
    void queryAll_mergesAccountsNewestFirstAndTellsWhichAccountEachEntryBelongsTo() throws Exception {
        UUID other = UUID.randomUUID();
        store.append(entry("1", LedgerCategory.PAY, "mine", 10));
        store.append(new LedgerEntry(other, "dollar", BigDecimal.TEN, null, LedgerCategory.ADMIN, "theirs", 20));
        store.append(entry("2", LedgerCategory.PAY, "mine2", 30));

        LedgerPage page = store.queryAll(LedgerQuery.firstPage());

        assertEquals(3, page.getTotalEntries());
        assertEquals(account, page.getEntries().get(0).getAccount());
        assertEquals(other, page.getEntries().get(1).getAccount());
        assertEquals("mine", page.getEntries().get(2).getCounterparty());
    }

    @Test
    void queryAll_appliesTheSameFiltersAsQuery() throws Exception {
        UUID other = UUID.randomUUID();
        store.append(entry("1", LedgerCategory.PAY, "a", 10));
        store.append(new LedgerEntry(other, "dollar", BigDecimal.TEN, null, LedgerCategory.ADMIN, "console", 20));

        LedgerPage admin = store.queryAll(LedgerQuery.firstPage().withCategory(LedgerCategory.ADMIN));

        assertEquals(1, admin.getTotalEntries());
        assertEquals(other, admin.getEntries().get(0).getAccount());
    }
}
