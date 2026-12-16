package com.skyblockexp.ezeconomy.security;

import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.feature.support.TestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Spamming /baltop must not read every balance again each time. */
class BaltopLoadTest {

    static final class CountingStorage extends TestSupport.MockStorage {
        int fullReads;

        @Override
        public Map<UUID, Double> getAllBalances(String currency) {
            fullReads++;
            return super.getAllBalances(currency);
        }
    }

    private EzEconomyPlugin plugin;
    private CountingStorage storage;
    private PlayerMock player;

    @BeforeEach
    void setup() throws Exception {
        ServerMock server = (ServerMock) TestSupport.setupMockServer();
        plugin = MockBukkit.load(EzEconomyPlugin.class);
        storage = new CountingStorage();
        TestSupport.injectField(plugin, "storage", storage);
        player = server.addPlayer("spammer");
        player.setOp(true);
        storage.setBalance(player.getUniqueId(), "dollar", 5.0);
    }

    @AfterEach
    void teardown() {
        MockBukkit.unmock();
    }

    @Test
    void repeatedBaltop_readsBalancesOnce() {
        for (int i = 0; i < 20; i++) {
            player.performCommand("baltop");
        }

        assertEquals(1, storage.fullReads);
    }

    @Test
    void cacheSecondsZero_readsEveryTime() {
        plugin.getConfig().set("baltop.cache-seconds", 0);

        player.performCommand("baltop");
        player.performCommand("baltop");

        assertEquals(2, storage.fullReads);
    }
}
