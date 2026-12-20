package com.skyblockexp.ezeconomy.ledger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.skyblockexp.ezeconomy.api.ledger.LedgerCategory;
import com.skyblockexp.ezeconomy.api.ledger.LedgerPage;
import com.skyblockexp.ezeconomy.api.ledger.LedgerQuery;
import com.skyblockexp.ezeconomy.service.ledger.DefaultLedgerService;
import com.skyblockexp.ezeconomy.service.ledger.RollbackService;
import com.skyblockexp.ezeconomy.storage.ledger.FileLedgerStore;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Rollback undoes the ledger's net since a time, never goes below zero and is safe to repeat. */
class RollbackServiceTest {
    @TempDir Path dir;
    private final UUID account = UUID.randomUUID();
    private DefaultLedgerService ledger;
    private FakeBalances balances;
    private RollbackService service;

    /** In-memory balances; the real ones are the storage provider. */
    private static final class FakeBalances implements RollbackService.Balances {
        final Map<String, Double> money = new HashMap<>();
        @Override public double get(UUID a, String c) { return money.getOrDefault(c, 0.0); }
        @Override public boolean tryWithdraw(UUID a, String c, double amount) {
            if (get(a, c) < amount) return false;
            money.put(c, get(a, c) - amount);
            return true;
        }
        @Override public void deposit(UUID a, String c, double amount) { money.merge(c, amount, Double::sum); }
    }

    @BeforeEach
    void setUp() {
        ledger = new DefaultLedgerService(new FileLedgerStore(dir, 1000), Logger.getAnonymousLogger(), true);
        balances = new FakeBalances();
        service = new RollbackService(ledger, balances);
    }

    @AfterEach
    void tearDown() {
        ledger.shutdown();
    }

    private void record(String currency, String amount, LedgerCategory category, String who) {
        ledger.record(account, currency, new BigDecimal(amount), null, category, who);
    }

    @Test
    void plan_sumsEntriesPerCurrencyAndDropsCurrenciesThatCancelOut() throws Exception {
        record("dollar", "100", LedgerCategory.ADMIN, "Griefer");
        record("dollar", "-30", LedgerCategory.PAY, "Alex");
        record("gems", "5", LedgerCategory.SHOP, "Shop");
        record("gems", "-5", LedgerCategory.SHOP, "Shop");

        RollbackService.Plan plan = service.plan(account, 0).get();

        assertEquals(4, plan.getEntryCount());
        assertEquals(1, plan.getNet().size());
        assertEquals(0, new BigDecimal("70").compareTo(plan.getNet().get("dollar")));
    }

    @Test
    void plan_onlyCountsEntriesSinceTheGivenTime() throws Exception {
        record("dollar", "500", LedgerCategory.ADMIN, "before");
        Thread.sleep(30);
        long cutoff = System.currentTimeMillis();
        Thread.sleep(30);
        record("dollar", "10", LedgerCategory.ADMIN, "after");

        RollbackService.Plan plan = service.plan(account, cutoff).get();

        assertEquals(1, plan.getEntryCount());
        assertEquals(0, BigDecimal.TEN.compareTo(plan.getNet().get("dollar")));
    }

    @Test
    void execute_takesBackGainedMoneyAndRecordsARollbackEntry() throws Exception {
        record("dollar", "100", LedgerCategory.ADMIN, "Griefer");
        balances.money.put("dollar", 160.0);

        RollbackService.Result result = service.execute(service.plan(account, 0).get(), "Admin");

        assertEquals(60.0, balances.get(account, "dollar"), 1e-9);
        assertTrue(result.getShortfall().isEmpty());
        LedgerPage page = ledger.query(account, LedgerQuery.firstPage().withCategory(LedgerCategory.ROLLBACK)).get();
        assertEquals(1, page.getTotalEntries());
        assertEquals(0, new BigDecimal("-100").compareTo(page.getEntries().get(0).getAmount()));
        assertEquals("Admin", page.getEntries().get(0).getCounterparty());
    }

    @Test
    void execute_givesBackMoneyThatWasLost() throws Exception {
        record("dollar", "-40", LedgerCategory.ADMIN, "Griefer");
        balances.money.put("dollar", 10.0);

        service.execute(service.plan(account, 0).get(), "Admin");

        assertEquals(50.0, balances.get(account, "dollar"), 1e-9);
    }

    @Test
    void execute_neverTakesMoreThanTheAccountHas_andReportsTheShortfall() throws Exception {
        record("dollar", "100", LedgerCategory.ADMIN, "Griefer");
        balances.money.put("dollar", 30.0);

        RollbackService.Result result = service.execute(service.plan(account, 0).get(), "Admin");

        assertEquals(0.0, balances.get(account, "dollar"), 1e-9);
        assertEquals(0, new BigDecimal("70").compareTo(result.getShortfall().get("dollar")));
    }

    @Test
    void repeatingTheSameRollback_findsNothingLeftToUndo() throws Exception {
        record("dollar", "100", LedgerCategory.ADMIN, "Griefer");
        balances.money.put("dollar", 100.0);
        service.execute(service.plan(account, 0).get(), "Admin");

        RollbackService.Plan second = service.plan(account, 0).get();

        assertTrue(second.isEmpty());
        assertEquals(0.0, balances.get(account, "dollar"), 1e-9);
    }
}
