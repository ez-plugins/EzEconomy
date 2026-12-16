package com.skyblockexp.ezeconomy.security;

import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.feature.support.TestSupport;
import com.skyblockexp.ezeconomy.manager.BankInterestManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

import java.lang.reflect.Method;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Interest must not be paid by writing back a balance read earlier, which restores spent money. */
class BankInterestTest {

    @AfterEach
    void teardown() {
        MockBukkit.unmock();
    }

    @Test
    void interest_doesNotRestoreSpentMoneyFromAStaleRead() throws Exception {
        TestSupport.setupMockServer();
        EzEconomyPlugin plugin = MockBukkit.load(EzEconomyPlugin.class);
        UUID member = UUID.randomUUID();
        TestSupport.MockStorage storage = new TestSupport.MockStorage() {
            @Override
            public double getBalance(UUID uuid, String currency) {
                return 100.0; // cached from before the money was spent
            }

            @Override
            public void deposit(UUID uuid, String currency, double amount) {
                setBalance(uuid, currency, getAllBalances(currency).getOrDefault(uuid, 0.0) + amount); // atomic
            }

            @Override
            public Set<String> getBanks() {
                return Set.of("vault");
            }

            @Override
            public double getBankBalance(String name, String currency) {
                return 1000.0;
            }

            @Override
            public Set<UUID> getBankMembers(String name) {
                return Set.of(member);
            }
        };
        TestSupport.injectField(plugin, "storage", storage);
        plugin.getConfig().set("multi-currency.enabled", false);
        BankInterestManager interest = new BankInterestManager(plugin);
        Method calculate = BankInterestManager.class.getDeclaredMethod("calculateInterest", double.class);
        calculate.setAccessible(true);
        double expected = (double) calculate.invoke(interest, 1000.0);

        Method pay = BankInterestManager.class.getDeclaredMethod("payInterestToAll");
        pay.setAccessible(true);
        pay.invoke(interest);

        assertEquals(expected, storage.getAllBalances("dollar").getOrDefault(member, 0.0));
    }
}
