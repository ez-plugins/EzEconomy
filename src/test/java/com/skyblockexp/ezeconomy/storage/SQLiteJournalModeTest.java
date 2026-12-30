package com.skyblockexp.ezeconomy.storage;

import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.feature.support.TestSupport;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class SQLiteJournalModeTest {
    private EzEconomyPlugin plugin;

    @BeforeEach
    public void setUp() {
        MockBukkit.mock();
        plugin = MockBukkit.load(EzEconomyPlugin.class);
    }

    @AfterEach
    public void tearDown() {
        TestSupport.cleanupTestDataFolder(plugin, "test-journal");
        MockBukkit.unmock();
    }

    @Test
    public void defaultConfig_opensDatabaseInWalMode() throws Exception {
        SQLiteStorageProvider sqlite = new SQLiteStorageProvider(plugin, config("test-journal-wal.db", null));

        assertEquals("wal", journalMode("test-journal-wal.db"));
        sqlite.shutdown();
    }

    @Test
    public void deleteMode_switchesWalDatabaseBackAndKeepsBalances() throws Exception {
        UUID player = UUID.randomUUID();
        SQLiteStorageProvider wal = new SQLiteStorageProvider(plugin, config("test-journal-back.db", "WAL"));
        wal.setBalance(player, plugin.getDefaultCurrency(), 25.0);
        wal.shutdown();

        SQLiteStorageProvider delete = new SQLiteStorageProvider(plugin, config("test-journal-back.db", "DELETE"));

        assertEquals("delete", journalMode("test-journal-back.db"));
        assertEquals(25.0, delete.getBalance(player, plugin.getDefaultCurrency()));
        delete.shutdown();
    }

    private YamlConfiguration config(String file, String journalMode) {
        YamlConfiguration cfg = new YamlConfiguration();
        cfg.set("sqlite.file", file);
        cfg.set("sqlite.table", "balances");
        cfg.set("sqlite.journal-mode", journalMode);
        return cfg;
    }

    private String journalMode(String file) throws Exception {
        String url = "jdbc:sqlite:" + new File(plugin.getDataFolder(), file).getAbsolutePath();
        try (Connection c = DriverManager.getConnection(url);
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("PRAGMA journal_mode")) {
            rs.next();
            return rs.getString(1);
        }
    }
}
