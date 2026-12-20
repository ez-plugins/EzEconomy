package com.skyblockexp.ezeconomy.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.skyblockexp.ezeconomy.api.ledger.LedgerCategory;
import com.skyblockexp.ezeconomy.api.ledger.LedgerQuery;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;

class HistoryArgsTest {
    private final List<String> currencies = Arrays.asList("dollar", "gems");

    @Test
    void noArguments_meansFirstPageOfEverything() {
        LedgerQuery q = HistoryArgs.parse(new String[0], currencies);

        assertEquals(1, q.getPage());
        assertNull(q.getCategory());
        assertNull(q.getCurrency());
    }

    @Test
    void pageCategoryAndCurrency_areAcceptedInAnyOrder() {
        LedgerQuery q = HistoryArgs.parse(new String[] {"GEMS", "3", "Shop"}, currencies);

        assertEquals(3, q.getPage());
        assertEquals(LedgerCategory.SHOP, q.getCategory());
        assertEquals("gems", q.getCurrency());
    }

    @Test
    void all_clearsAnEarlierCategory() {
        LedgerQuery q = HistoryArgs.parse(new String[] {"pay", "all"}, currencies);

        assertNull(q.getCategory());
    }

    @Test
    void unknownToken_isRejected() {
        assertNull(HistoryArgs.parse(new String[] {"nonsense"}, currencies));
        assertNull(HistoryArgs.parse(new String[] {"gems"}, Collections.<String>emptyList()));
    }

    @Test
    void pageZero_isClampedToTheFirstPage() {
        assertEquals(1, HistoryArgs.parse(new String[] {"0"}, currencies).getPage());
    }

    @Test
    void sinceAndBy_areParsedRelativeToNow() {
        LedgerQuery q = HistoryArgs.parse(new String[] {"since:2h", "by:Steve", "admin"}, currencies, 10_000_000L);

        assertEquals(10_000_000L - 7_200_000L, q.getSince());
        assertEquals("steve", q.getActor());
        assertEquals(LedgerCategory.ADMIN, q.getCategory());
    }

    @Test
    void invalidSince_isRejected() {
        assertNull(HistoryArgs.parse(new String[] {"since:soon"}, currencies));
        assertNull(HistoryArgs.parse(new String[] {"since:"}, currencies));
    }

    @Test
    void rollbackIsAFilterToo() {
        assertEquals(LedgerCategory.ROLLBACK, HistoryArgs.parse(new String[] {"rollback"}, currencies).getCategory());
    }
}
