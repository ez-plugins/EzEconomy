package com.skyblockexp.ezeconomy.security;

import com.skyblockexp.ezeconomy.bootstrap.component.ConfigComponent;
import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.feature.support.TestSupport;
import com.skyblockexp.ezeconomy.storage.SQLiteStorageProvider;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

import java.io.File;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Upgrading repairs what the audited bugs left behind, without touching valid data. */
class UpgradeRepairTest {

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

    private SQLiteStorageProvider openSqlite(String file) {
        YamlConfiguration config = new YamlConfiguration();
        config.set("sqlite.file", file);
        return new SQLiteStorageProvider(plugin, config);
    }

    @Test
    void sqliteStartup_resetsNegativeBalancesAndKeepsTheRest() {
        String file = "repair-" + UUID.randomUUID() + ".db";
        UUID broken = UUID.randomUUID();
        UUID fine = UUID.randomUUID();
        SQLiteStorageProvider before = openSqlite(file);
        before.setBalance(broken, "dollar", -25.0);
        before.setBalance(fine, "dollar", 40.0);
        before.shutdown();

        SQLiteStorageProvider after = openSqlite(file);

        assertEquals(0.0, after.getAllBalances("dollar").get(broken));
        assertEquals(40.0, after.getAllBalances("dollar").get(fine));
        after.shutdown();
        new File(plugin.getDataFolder(), file).delete();
    }

    @Test
    void oldDefaultRate_isReplaced() {
        plugin.getConfig().set("multi-currency.conversion.euro.gem", 0.012);

        new ConfigComponent(plugin).start();

        assertEquals(0.01, plugin.getConfig().getDouble("multi-currency.conversion.euro.gem"));
    }

    @Test
    void customRate_isKept() {
        plugin.getConfig().set("multi-currency.conversion.euro.gem", 0.005);

        new ConfigComponent(plugin).start();

        assertEquals(0.005, plugin.getConfig().getDouble("multi-currency.conversion.euro.gem"));
    }
}
