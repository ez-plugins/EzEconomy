package com.skyblockexp.ezeconomy.storage;

import com.skyblockexp.ezeconomy.api.events.BankPostTransactionEvent;
import com.skyblockexp.ezeconomy.api.events.BankPreTransactionEvent;
import com.skyblockexp.ezeconomy.api.storage.EconomyMutationResult;
import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.feature.support.TestSupport;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Other plugins must be able to veto and observe bank mutations on SQL storage. */
class SqliteBankEventsTest {

    private EzEconomyPlugin plugin;
    private SQLiteStorageProvider storage;
    private Recorder recorder;

    static final class Recorder implements Listener {
        boolean veto;
        final List<BankPostTransactionEvent> posted = new ArrayList<>();

        @EventHandler
        public void pre(BankPreTransactionEvent event) {
            if (veto) event.setCancelled(true);
        }

        @EventHandler
        public void post(BankPostTransactionEvent event) {
            posted.add(event);
        }
    }

    @BeforeEach
    void setup() throws Exception {
        TestSupport.setupMockServer();
        plugin = MockBukkit.load(EzEconomyPlugin.class);
        YamlConfiguration cfg = new YamlConfiguration();
        cfg.set("sqlite.file", "bank-events-" + UUID.randomUUID() + ".db");
        storage = new SQLiteStorageProvider(plugin, cfg);
        storage.createBank("vault", UUID.randomUUID());
        storage.setBankBalance("vault", "dollar", 100.0);
        recorder = new Recorder();
        Bukkit.getPluginManager().registerEvents(recorder, plugin);
    }

    @AfterEach
    void teardown() {
        MockBukkit.unmock();
    }

    @Test
    void cancelledDeposit_leavesBankUnchanged() {
        recorder.veto = true;

        EconomyMutationResult result = storage.depositBankAndGetBalance("vault", "dollar", 25.0);

        assertFalse(result.isSuccess());
        assertEquals(100.0, storage.getBankBalance("vault", "dollar"), 0.0001);
    }

    @Test
    void cancelledWithdrawal_leavesBankUnchanged() {
        recorder.veto = true;

        EconomyMutationResult result = storage.withdrawBankAndGetBalance("vault", "dollar", 25.0);

        assertFalse(result.isSuccess());
        assertEquals(100.0, storage.getBankBalance("vault", "dollar"), 0.0001);
    }

    @Test
    void completedMutations_reportBalanceBeforeAndAfter() {
        assertTrue(storage.depositBankAndGetBalance("vault", "dollar", 25.0).isSuccess());
        assertTrue(storage.withdrawBankAndGetBalance("vault", "dollar", 5.0).isSuccess());

        assertEquals(2, recorder.posted.size());
        assertEquals(100.0, recorder.posted.get(0).getBefore().doubleValue(), 0.0001);
        assertEquals(125.0, recorder.posted.get(0).getAfter().doubleValue(), 0.0001);
        assertEquals(125.0, recorder.posted.get(1).getBefore().doubleValue(), 0.0001);
        assertEquals(120.0, recorder.posted.get(1).getAfter().doubleValue(), 0.0001);
    }
}
