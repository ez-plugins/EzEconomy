package com.skyblockexp.ezeconomy.storage;

import com.skyblockexp.ezeconomy.api.storage.StorageProvider;
import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.feature.support.TestSupport;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Balances are doubles, so arithmetic on them must not leave players a fraction of a cent short. */
class DecimalPrecisionTest {

    private EzEconomyPlugin plugin;

    @BeforeEach
    void setup() throws Exception {
        TestSupport.setupMockServer();
        plugin = MockBukkit.load(EzEconomyPlugin.class);
    }

    @AfterEach
    void teardown() {
        MockBukkit.unmock();
    }

    private StorageProvider yml() {
        YamlConfiguration cfg = new YamlConfiguration();
        cfg.set("yml.data-folder", "precision-" + UUID.randomUUID());
        return new YMLStorageProvider(plugin, cfg);
    }

    private StorageProvider sqlite() {
        YamlConfiguration cfg = new YamlConfiguration();
        cfg.set("sqlite.file", "precision-" + UUID.randomUUID() + ".db");
        return new SQLiteStorageProvider(plugin, cfg);
    }

    private void spendsExactlyWhatIsThere(StorageProvider storage) {
        UUID player = UUID.randomUUID();
        storage.setBalance(player, "dollar", 0.3);

        assertTrue(storage.tryWithdraw(player, "dollar", 0.1));
        assertTrue(storage.tryWithdraw(player, "dollar", 0.2), "the remaining 0.20 must be spendable");
        assertEquals(0.0, storage.getBalance(player, "dollar"));
    }

    private void addsUpExactly(StorageProvider storage) {
        UUID player = UUID.randomUUID();
        for (int i = 0; i < 3; i++) {
            storage.deposit(player, "dollar", 0.1);
        }

        assertEquals(0.3, storage.getBalance(player, "dollar"));
    }

    @Test
    void yml_spendsExactlyWhatIsThere() {
        spendsExactlyWhatIsThere(yml());
    }

    @Test
    void yml_depositsAddUpExactly() {
        addsUpExactly(yml());
    }

    @Test
    void sqlite_spendsExactlyWhatIsThere() {
        spendsExactlyWhatIsThere(sqlite());
    }

    @Test
    void sqlite_depositsAddUpExactly() {
        addsUpExactly(sqlite());
    }
}
