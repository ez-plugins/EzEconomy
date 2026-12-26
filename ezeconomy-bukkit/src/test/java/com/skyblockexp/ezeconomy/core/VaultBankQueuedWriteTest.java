package com.skyblockexp.ezeconomy.core;

import com.skyblockexp.ezeconomy.api.events.BankPostTransactionEvent;
import com.skyblockexp.ezeconomy.api.events.BankPreTransactionEvent;
import com.skyblockexp.ezeconomy.api.storage.EconomyMutationResult;
import com.skyblockexp.ezeconomy.feature.support.TestSupport;
import com.skyblockexp.ezeconomy.storage.SQLiteStorageProvider;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Vault bank changes are written in the background, so a slow disk does not stall the server thread. */
class VaultBankQueuedWriteTest {
    private EzEconomyPlugin plugin;
    private SlowStorage storage;
    private VaultEconomyImpl vault;
    private Recorder events;

    @BeforeEach
    void setUp() throws Exception {
        TestSupport.setupMockServer();
        plugin = MockBukkit.load(EzEconomyPlugin.class);
        YamlConfiguration db = new YamlConfiguration();
        db.set("sqlite.file", "queued-bank-" + UUID.randomUUID() + ".db");
        storage = new SlowStorage(plugin, db);
        storage.createBank("guild", UUID.randomUUID());
        storage.setBankBalance("guild", "dollar", 100.0);
        TestSupport.injectField(plugin, "storage", storage);
        plugin.getConfig().set("performance.fast-vault-mutations.enabled", true);
        plugin.getConfig().set("performance.balance-cache.enabled", true);
        plugin.getConfig().set("caching-strategy", "LOCAL");
        plugin.setLockManager(null);
        vault = new VaultEconomyImpl(plugin);
        events = new Recorder();
        Bukkit.getPluginManager().registerEvents(events, plugin);
    }

    @AfterEach
    void tearDown() {
        storage.releaseWrite.countDown();
        vault.shutdown();
        MockBukkit.unmock();
    }

    @Test
    void bankChanges_whileAWriteIsInProgress_returnWithoutWaitingForIt() throws Exception {
        storage.holdWrites = true;
        vault.bankDeposit("guild", 5.0);
        assertTrue(storage.writeStarted.await(5, TimeUnit.SECONDS));

        CompletableFuture<double[]> next = CompletableFuture.supplyAsync(() -> new double[] {
                vault.bankBalance("guild").balance,
                vault.bankHas("guild", 105.0).balance
        });
        double[] seen;
        try {
            seen = next.get(2, TimeUnit.SECONDS);
        } finally {
            storage.releaseWrite.countDown();
        }

        assertEquals(105.0, seen[0], 0.0001);
        assertEquals(105.0, seen[1], 0.0001);
    }

    @Test
    void queuedChanges_reachStorageAndFireEachEventOnce() {
        EconomyResponse deposit = vault.bankDeposit("guild", 25.0);
        EconomyResponse withdraw = vault.bankWithdraw("guild", 5.0);
        vault.shutdown();

        assertEquals(125.0, deposit.balance, 0.0001);
        assertEquals(120.0, withdraw.balance, 0.0001);
        assertEquals(120.0, storage.getBankBalance("guild", "dollar"), 0.0001);
        assertEquals(2, events.pre);
        assertEquals(2, events.posted.size());
        assertEquals(125.0, events.posted.get(1).getBefore().doubleValue(), 0.0001);
        assertEquals(120.0, events.posted.get(1).getAfter().doubleValue(), 0.0001);
    }

    @Test
    void bankWithdraw_countsQueuedChangesWhenCheckingFunds() {
        vault.bankWithdraw("guild", 80.0);

        EconomyResponse second = vault.bankWithdraw("guild", 30.0);
        vault.shutdown();

        assertFalse(second.transactionSuccess());
        assertEquals(20.0, second.balance, 0.0001);
        assertEquals(20.0, storage.getBankBalance("guild", "dollar"), 0.0001);
    }

    @Test
    void cancelledVaultBankChange_isRefusedAndNotWritten() {
        events.veto = true;

        EconomyResponse response = vault.bankDeposit("guild", 25.0);
        vault.shutdown();

        assertFalse(response.transactionSuccess());
        assertEquals(100.0, storage.getBankBalance("guild", "dollar"), 0.0001);
        assertTrue(events.posted.isEmpty());
    }

    @Test
    void deleteBank_thenRecreate_doesNotCarryOverQueuedChanges() {
        vault.bankDeposit("guild", 25.0);

        vault.deleteBank("guild");
        vault.createBank("guild", Bukkit.getOfflinePlayer(UUID.randomUUID()));
        vault.shutdown();

        assertEquals(0.0, vault.bankBalance("guild").balance, 0.0001);
    }

    static final class Recorder implements Listener {
        boolean veto;
        int pre;
        final List<BankPostTransactionEvent> posted = new ArrayList<>();

        @EventHandler
        public void pre(BankPreTransactionEvent event) {
            pre++;
            if (veto) event.setCancelled(true);
        }

        @EventHandler
        public void post(BankPostTransactionEvent event) {
            posted.add(event);
        }
    }

    private static final class SlowStorage extends SQLiteStorageProvider {
        private final CountDownLatch writeStarted = new CountDownLatch(1);
        private final CountDownLatch releaseWrite = new CountDownLatch(1);
        private volatile boolean holdWrites;

        private SlowStorage(EzEconomyPlugin plugin, YamlConfiguration db) {
            super(plugin, db);
        }

        @Override
        public EconomyMutationResult depositBankAndGetBalance(String name, String currency, double amount) {
            if (holdWrites) {
                writeStarted.countDown();
                try {
                    releaseWrite.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return super.depositBankAndGetBalance(name, currency, amount);
        }
    }
}
