package com.skyblockexp.ezeconomy.security;

import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.feature.support.TestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Money taken from a wallet must come back when the matching credit blows up. */
class FailedCreditTest {

    /** Storage whose next credit in one currency fails the way a lost database connection does. */
    static final class FlakyStorage extends TestSupport.MockStorage {
        String failingCurrency;

        @Override
        public void deposit(UUID uuid, String currency, double amount) {
            failIfRequested(currency);
            super.deposit(uuid, currency, amount);
        }

        @Override
        public com.skyblockexp.ezeconomy.api.storage.EconomyMutationResult depositAndGetBalance(UUID uuid, String currency, double amount) {
            failIfRequested(currency);
            return super.depositAndGetBalance(uuid, currency, amount);
        }

        private void failIfRequested(String currency) {
            if (currency.equals(failingCurrency)) {
                failingCurrency = null;
                throw new IllegalStateException("connection lost");
            }
        }
    }

    private ServerMock server;
    private EzEconomyPlugin plugin;
    private FlakyStorage storage;
    private PlayerMock player;

    @BeforeEach
    void setup() throws Exception {
        server = (ServerMock) TestSupport.setupMockServer();
        plugin = MockBukkit.load(EzEconomyPlugin.class);
        storage = new FlakyStorage();
        TestSupport.injectField(plugin, "storage", storage);
        plugin.getConfig().set("multi-currency.enabled", true);
        plugin.getConfig().set("multi-currency.conversion.dollar.euro", 0.5);
        player = server.addPlayer("converter");
        player.setOp(true);
        storage.setBalance(player.getUniqueId(), "dollar", 100.0);
    }

    @AfterEach
    void teardown() {
        MockBukkit.unmock();
    }

    @Test
    void conversion_refundsSourceWhenTargetCreditFails() {
        storage.failingCurrency = "euro";

        player.performCommand("currency convert dollar euro 40");

        assertEquals(100.0, storage.getBalance(player.getUniqueId(), "dollar"), 0.0001);
        assertEquals(0.0, storage.getBalance(player.getUniqueId(), "euro"), 0.0001);
    }
}
