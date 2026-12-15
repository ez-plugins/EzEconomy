package com.skyblockexp.ezeconomy.storage;

import com.skyblockexp.ezeconomy.api.storage.StorageProvider;
import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.feature.support.TestSupport;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Storage-backed player names for tab completion: only real stored names may be returned,
 * so completion never has to scan the server's playerdata folder.
 */
class KnownPlayersTest {
    private static final String DATA_FOLDER = "test-known-players";
    private EzEconomyPlugin plugin;
    private Object server;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        plugin = (EzEconomyPlugin) MockBukkit.load(EzEconomyPlugin.class);
    }

    @AfterEach
    void tearDown() {
        TestSupport.cleanupTestDataFolder(plugin, DATA_FOLDER);
        MockBukkit.unmock();
    }

    @Test
    void collectKnownPlayer_validPair_isCollectedAndTrimmed() {
        Map<UUID, String> out = new HashMap<>();
        UUID id = UUID.randomUUID();

        StorageProvider.collectKnownPlayer(out, id.toString(), "  Steve ");

        assertEquals("Steve", out.get(id));
    }

    @Test
    void collectKnownPlayer_uuidPlaceholderName_isIgnored() {
        Map<UUID, String> out = new HashMap<>();
        UUID id = UUID.randomUUID();

        StorageProvider.collectKnownPlayer(out, id.toString(), id.toString());

        assertTrue(out.isEmpty());
    }

    @Test
    void collectKnownPlayer_invalidUuidOrBlankName_isIgnored() {
        Map<UUID, String> out = new HashMap<>();

        StorageProvider.collectKnownPlayer(out, "not-a-uuid", "Alex");
        StorageProvider.collectKnownPlayer(out, UUID.randomUUID().toString(), "   ");
        StorageProvider.collectKnownPlayer(out, null, "Alex");
        StorageProvider.collectKnownPlayer(out, UUID.randomUUID().toString(), null);

        assertTrue(out.isEmpty());
    }

    @Test
    void ymlGetKnownPlayers_returnsStoredNamesOfAccounts() throws Exception {
        YamlConfiguration cfg = new YamlConfiguration();
        cfg.set("yml.data-folder", DATA_FOLDER);
        cfg.set("yml.per-player-file-naming", "uuid");
        YMLStorageProvider yml = new YMLStorageProvider(plugin, cfg);
        TestSupport.createTestDataFolder(plugin, DATA_FOLDER);
        UUID id = addPlayer("KnownYml");
        yml.setBalance(id, plugin.getDefaultCurrency(), 5.0);

        Map<UUID, String> known = yml.getKnownPlayers();

        assertEquals("KnownYml", known.get(id));
    }

    @Test
    void sqliteGetKnownPlayers_returnsStoredNamesOfAccounts() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(sqliteDriverPresent(), "SQLite JDBC driver not available");
        String dbFile = "known-" + System.nanoTime() + ".db";
        YamlConfiguration cfg = new YamlConfiguration();
        cfg.set("sqlite.file", dbFile);
        SQLiteStorageProvider sqlite = new SQLiteStorageProvider(plugin, cfg);
        try {
            UUID id = addPlayer("KnownSql");
            sqlite.setBalance(id, "dollar", 1.0);

            Map<UUID, String> known = sqlite.getKnownPlayers();

            assertEquals("KnownSql", known.get(id));
        } finally {
            sqlite.shutdown();
            new java.io.File(plugin.getDataFolder(), dbFile).delete();
        }
    }

    private UUID addPlayer(String name) throws Exception {
        Object p = server.getClass().getMethod("addPlayer", String.class).invoke(server, name);
        return ((org.bukkit.entity.Player) p).getUniqueId();
    }

    private static boolean sqliteDriverPresent() {
        try {
            Class.forName("org.sqlite.JDBC");
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }
}
