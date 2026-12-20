package com.skyblockexp.ezeconomy.ledger;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.skyblockexp.ezeconomy.api.ledger.LedgerCategory;
import com.skyblockexp.ezeconomy.api.ledger.LedgerEntry;
import com.skyblockexp.ezeconomy.api.ledger.LedgerQuery;
import com.skyblockexp.ezeconomy.api.ledger.LedgerStore;
import com.skyblockexp.ezeconomy.storage.ledger.FileLedgerStore;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import org.junit.jupiter.api.Test;

class FileLedgerStoreTest extends LedgerStoreContractTest {
    @Override
    protected LedgerStore create(Path dir, int max) {
        return new FileLedgerStore(dir, max);
    }

    @Test
    void query_skipsCorruptLinesInsteadOfHidingTheHistory() throws Exception {
        store.append(new LedgerEntry(account(), "dollar", BigDecimal.ONE, null, LedgerCategory.PAY, "good", 1));
        Files.write(dir.resolve(account() + ".log"), "garbage line\nx\ty\tz\n".getBytes(StandardCharsets.UTF_8),
                StandardOpenOption.APPEND);
        store.append(new LedgerEntry(account(), "dollar", BigDecimal.ONE, null, LedgerCategory.PAY, "also good", 2));

        assertEquals(2, store.query(account(), LedgerQuery.firstPage()).getTotalEntries());
    }

    @Test
    void query_readsLinesWrittenBeforeDetailsExisted() throws Exception {
        Files.write(dir.resolve(account() + ".log"),
                "5\tdollar\t2.5\t10\tPAY\tSteve\n".getBytes(StandardCharsets.UTF_8));

        LedgerEntry entry = store.query(account(), LedgerQuery.firstPage()).getEntries().get(0);

        assertEquals("Steve", entry.getCounterparty());
        assertEquals(null, entry.getDetails());
    }
}
