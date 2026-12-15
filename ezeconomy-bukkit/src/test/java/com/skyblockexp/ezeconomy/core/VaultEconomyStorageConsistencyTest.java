package com.skyblockexp.ezeconomy.core;

import com.skyblockexp.ezeconomy.api.storage.EconomyMutationResult;
import com.skyblockexp.ezeconomy.feature.support.TestSupport;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Regression: fast Vault mutations cached balances and wrote them back as absolute values, which
 * overwrote changes made directly in storage (for example by /eco give or /pay).
 */
class VaultEconomyStorageConsistencyTest {
    private EzEconomyPlugin plugin;
    private TestSupport.MockStorage storage;
    private VaultEconomyImpl vault;
    private final UUID uuid = UUID.randomUUID();
    private OfflinePlayer player;

    @BeforeEach
    void setUp() {
        MockBukkit.mock();
        plugin = MockBukkit.load(EzEconomyPlugin.class);
        storage = new TestSupport.MockStorage();
        TestSupport.injectField(plugin, "storage", storage);
        plugin.getConfig().set("performance.fast-vault-mutations.enabled", true);
        plugin.getConfig().set("performance.balance-cache.enabled", true);
        plugin.getConfig().set("caching-strategy", "LOCAL");
        plugin.setLockManager(null);
        vault = new VaultEconomyImpl(plugin);
        player = Bukkit.getOfflinePlayer(uuid);
        storage.setBalance(uuid, "dollar", 100.0);
    }

    @AfterEach
    void tearDown() {
        vault.shutdown();
        MockBukkit.unmock();
    }

    @Test
    void withdrawAfterDirectStorageWrite_startsFromTheStoredBalance() {
        vault.withdrawPlayer(player, 10.0);
        vault.shutdown(); // wait for the asynchronous write
        storage.setBalance(uuid, "dollar", 500.0);

        assertEquals(490.0, vault.withdrawPlayer(player, 10.0).balance, 1e-9);
        vault.shutdown();

        assertEquals(490.0, storage.getBalance(uuid, "dollar"), 1e-9);
    }

    @Test
    void readsAfterDirectStorageWrite_seeTheStoredBalance() {
        vault.depositPlayer(player, 10.0);
        vault.shutdown();
        storage.setBalance(uuid, "dollar", 5.0);

        assertEquals(5.0, vault.getBalance(player), 1e-9);
        assertEquals(false, vault.has(player, 6.0));
    }

    @Test
    void storageUsedByCommands_alreadyContainsPendingVaultChanges() {
        plugin.setVaultEconomy(vault);

        vault.withdrawPlayer(player, 10.0);

        assertEquals(90.0, plugin.getStorageOrWarn().getBalance(uuid, "dollar"), 1e-9);
    }

    /**
     * Changes still waiting to be written are summed exactly, so 0.1 + 0.2 does not exceed 0.3. The
     * writer thread is held on another account to keep both withdrawals pending.
     */
    @Test
    void pendingDecimalWithdrawals_canSpendTheExactBalance() {
        CountDownLatch release = new CountDownLatch(1);
        UUID other = UUID.randomUUID();
        TestSupport.MockStorage blocking = new TestSupport.MockStorage() {
            @Override
            public EconomyMutationResult depositAndGetBalance(UUID account, String currency, double amount) {
                if (account.equals(other)) {
                    try {
                        release.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                return super.depositAndGetBalance(account, currency, amount);
            }
        };
        blocking.setBalance(uuid, "dollar", 0.3);
        TestSupport.injectField(plugin, "storage", blocking);
        vault.depositPlayer(Bukkit.getOfflinePlayer(other), 1.0);

        assertEquals(EconomyResponse.ResponseType.SUCCESS, vault.withdrawPlayer(player, 0.1).type);
        assertEquals(EconomyResponse.ResponseType.SUCCESS, vault.withdrawPlayer(player, 0.2).type);
        release.countDown();
        vault.shutdown();

        assertEquals(0.0, blocking.getBalance(uuid, "dollar"), 1e-9);
    }
}
