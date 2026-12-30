package com.skyblockexp.ezeconomy.feature;

import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.core.VaultEconomyImpl;
import com.skyblockexp.ezeconomy.feature.support.TestSupport;
import com.skyblockexp.ezeconomy.feature.support.TestSupport.MockStorage;
import com.skyblockexp.ezeconomy.manager.DailyRewardManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** {@code /eco give *} and daily rewards in several currencies. */
public class GiveAllAndDailyRewardFeatureTest {
    private ServerMock server;
    private EzEconomyPlugin plugin;
    private MockStorage storage;

    @BeforeEach
    public void setup() throws Exception {
        System.setProperty("ezeconomy.test", "true");
        server = (ServerMock) TestSupport.setupMockServer();
        plugin = TestSupport.loadPlugin(server);
        plugin.loadMessageProvider();
        storage = new MockStorage();
        TestSupport.injectField(plugin, "storage", storage);
        TestSupport.injectField(plugin, "vaultEconomy", new VaultEconomyImpl(plugin));
    }

    @AfterEach
    public void teardown() {
        TestSupport.tearDown();
        System.clearProperty("ezeconomy.test");
    }

    @Test
    public void giveAll_creditsEveryOnlinePlayerWithoutDebitingSender() {
        PlayerMock admin = server.addPlayer("giveAdmin");
        admin.setOp(true);
        PlayerMock other = server.addPlayer("giveOther");
        UUID offline = UUID.randomUUID();
        String currency = plugin.getDefaultCurrency();
        storage.setBalance(admin.getUniqueId(), currency, 5.0);
        storage.setBalance(offline, currency, 1.0);

        admin.performCommand("eco give * 10");
        plugin.getEconomy().flushPendingWrites();

        assertEquals(15.0, storage.getBalance(admin.getUniqueId(), currency), 0.0001);
        assertEquals(10.0, storage.getBalance(other.getUniqueId(), currency), 0.0001);
        assertEquals(1.0, storage.getBalance(offline, currency), 0.0001);
    }

    @Test
    public void giveAll_includeOffline_reachesStoredAccounts() {
        plugin.getConfig().set("eco.give_all.include_offline", true);
        plugin.getConfig().set("multi-currency.enabled", true);
        PlayerMock admin = server.addPlayer("giveAdmin2");
        admin.setOp(true);
        UUID offline = UUID.randomUUID();
        storage.setBalance(offline, "euro", 1.0); // holds no gems yet

        admin.performCommand("eco give * 4 gem");

        assertEquals(4.0, storage.getBalance(offline, "gem"), 0.0001);
        assertEquals(4.0, storage.getBalance(admin.getUniqueId(), "gem"), 0.0001);
    }

    @Test
    public void dailyReward_paysEveryListedCurrencyOncePerCooldown() {
        plugin.getConfig().set("daily-reward.enabled", true);
        plugin.getConfig().set("multi-currency.enabled", true);
        plugin.getConfig().set("daily-reward.rewards.dollar", 100);
        plugin.getConfig().set("daily-reward.rewards.gem", 5);
        plugin.getConfig().set("daily-reward.rewards.ruby", 9); // not configured: skipped
        PlayerMock player = server.addPlayer("dailyMulti");
        player.setOp(true);
        DailyRewardManager rewards = new DailyRewardManager(plugin);
        rewards.resetReward(player.getUniqueId());
        double dollars = storage.getBalance(player.getUniqueId(), "dollar");
        double gems = storage.getBalance(player.getUniqueId(), "gem");

        rewards.handleJoin(player);
        rewards.handleJoin(player);

        assertEquals(dollars + 100.0, storage.getBalance(player.getUniqueId(), "dollar"), 0.0001);
        assertEquals(gems + 5.0, storage.getBalance(player.getUniqueId(), "gem"), 0.0001);
        assertEquals(0.0, storage.getBalance(player.getUniqueId(), "ruby"), 0.0001);
        rewards.resetReward(player.getUniqueId());
    }
}
