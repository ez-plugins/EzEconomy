package com.skyblockexp.ezeconomy.feature;

import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.feature.support.TestSupport;
import com.skyblockexp.ezeconomy.feature.support.TestSupport.MockStorage;
import com.skyblockexp.ezeconomy.service.BalanceTransferService;
import com.skyblockexp.ezeconomy.service.ExternalEconomySource;
import com.skyblockexp.ezeconomy.storage.SQLiteStorageProvider;
import com.skyblockexp.ezeconomy.storage.YMLStorageProvider;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@code /ezeconomy export} and {@code import}: balances move over without overwriting any. */
public class BalanceTransferFeatureTest {
    private static final List<String> CURRENCIES = Arrays.asList("dollar", "gem");

    private ServerMock server;
    private EzEconomyPlugin plugin;

    @BeforeEach
    public void setup() {
        System.setProperty("ezeconomy.test", "true");
        server = (ServerMock) TestSupport.setupMockServer();
        plugin = TestSupport.loadPlugin(server);
        plugin.loadMessageProvider();
    }

    @AfterEach
    public void teardown() {
        TestSupport.tearDown();
        System.clearProperty("ezeconomy.test");
    }

    @Test
    public void plan_keepsExistingBalancesAndReportsBadRows() {
        MockStorage storage = new MockStorage();
        UUID existing = UUID.randomUUID();
        UUID fresh = UUID.randomUUID();
        UUID named = UUID.randomUUID();
        storage.setBalance(existing, "dollar", 0.0);

        BalanceTransferService.Plan plan = BalanceTransferService.plan(storage, Arrays.asList(
                BalanceTransferService.HEADER,
                existing + ",A,dollar,50",          // has a (zero) balance already
                existing + ",A,GEM,3",              // but none in this currency
                fresh + ",B,,12.5",                 // empty currency means the default
                fresh + ",B,dollar,99",             // second row for the same balance
                ",Carol,dollar,7",                  // found by name
                ",Nobody,dollar,7",                 // line 7: unknown name
                fresh + ",B,ruby,1",                // line 8: unknown currency
                fresh + ",B,gem,-1",                // line 9: negative
                "not-a-uuid,B,gem,1",               // line 10
                "too,few"),                         // line 11
                CURRENCIES, "dollar", name -> name.equals("Carol") ? named : null);

        assertEquals(3, plan.getEntries().size());
        assertEquals("gem", plan.getEntries().get(0).getCurrency());
        assertEquals(existing, plan.getEntries().get(0).getAccount());
        assertEquals(12.5, plan.getEntries().get(1).getBalance(), 0.0001);
        assertEquals(named, plan.getEntries().get(2).getAccount());
        assertEquals(2, plan.getExisting());
        assertEquals(Arrays.asList(7, 8, 9, 10, 11), plan.getInvalidLines());
    }

    @Test
    public void ymlExport_listsOnlyStoredBalances() throws Exception {
        YamlConfiguration config = new YamlConfiguration();
        config.set("yml.data-folder", "test-export-yml");
        YMLStorageProvider yml = new YMLStorageProvider(plugin, config);
        UUID rich = UUID.randomUUID();
        yml.setBalance(rich, "dollar", 1234567.25);
        Path file = plugin.getDataFolder().toPath().resolve("export-test.csv");
        Files.deleteIfExists(file);

        int count = BalanceTransferService.export(yml, CURRENCIES, id -> "Rich", file);

        assertEquals(1, count, "no gem balance was ever stored, so none is exported");
        assertEquals(Arrays.asList(BalanceTransferService.HEADER, rich + ",Rich,dollar,1234567.25"),
                Files.readAllLines(file));
        Files.delete(file);
        TestSupport.cleanupTestDataFolder(plugin, "test-export-yml");
    }

    @Test
    public void importCommand_changesNothingUntilConfirmed() throws Exception {
        MockStorage storage = new MockStorage();
        TestSupport.injectField(plugin, "storage", storage);
        UUID existing = UUID.randomUUID();
        UUID fresh = UUID.randomUUID();
        storage.setBalance(existing, "dollar", 10.0);
        Path folder = plugin.getDataFolder().toPath().resolve("exports");
        Files.createDirectories(folder);
        Files.write(folder.resolve("old.csv"), (BalanceTransferService.HEADER + "\n"
                + existing + ",A,dollar,500\n" + fresh + ",B,dollar,25\n").getBytes(StandardCharsets.UTF_8));
        PlayerMock admin = server.addPlayer("importAdmin");
        admin.setOp(true);

        assertTrue(admin.performCommand("ezeconomy import old"));
        awaitReply(admin, "to add");
        assertEquals(0.0, storage.getBalance(fresh, "dollar"), 0.0001);

        assertTrue(admin.performCommand("ezeconomy import old confirm"));
        awaitReply(admin, "Imported");
        assertEquals(25.0, storage.getBalance(fresh, "dollar"), 0.0001);
        assertEquals(10.0, storage.getBalance(existing, "dollar"), 0.0001);
        Files.delete(folder.resolve("old.csv"));
    }

    @Test
    public void sqliteBatch_rollsBackEveryWriteWhenOneFails() throws Exception {
        YamlConfiguration config = new YamlConfiguration();
        config.set("sqlite.file", "test-batch.db");
        SQLiteStorageProvider sqlite = new SQLiteStorageProvider(plugin, config);
        sqlite.init();
        sqlite.load();
        UUID kept = UUID.randomUUID();
        UUID rolledBack = UUID.randomUUID();
        sqlite.runBatch(() -> sqlite.deposit(kept, "dollar", 5.0));

        assertThrows(IllegalStateException.class, () -> sqlite.runBatch(() -> {
            sqlite.deposit(rolledBack, "dollar", 7.0);
            sqlite.deposit(kept, "dollar", 7.0);
            throw new IllegalStateException("interrupted");
        }));

        assertEquals(5.0, sqlite.getBalance(kept, "dollar"), 0.0001);
        assertEquals(0.0, sqlite.getBalance(rolledBack, "dollar"), 0.0001);
        sqlite.shutdown();
        Files.deleteIfExists(plugin.getDataFolder().toPath().resolve("test-batch.db"));
    }

    @Test
    public void export_isRefusedWithoutPermission() {
        TestSupport.injectField(plugin, "storage", new MockStorage());
        Path file = plugin.getDataFolder().toPath().resolve("exports").resolve("denied.csv");
        PlayerMock player = server.addPlayer("noExport");

        player.performCommand("ezeconomy export denied");
        finishAsync();

        assertFalse(Files.exists(file));
        assertTrue(player.nextMessage().contains("permission"));
    }

    @Test
    public void importCommand_readsEssentialsWithoutOverwriting() throws Exception {
        MockStorage storage = new MockStorage();
        TestSupport.injectField(plugin, "storage", storage);
        UUID fresh = UUID.randomUUID();
        UUID existing = UUID.randomUUID();
        storage.setBalance(existing, "dollar", 10.0);
        Path userdata = plugin.getDataFolder().getAbsoluteFile().getParentFile().toPath()
                .resolve("Essentials").resolve("userdata");
        Files.createDirectories(userdata);
        write(userdata.resolve(fresh + ".yml"), "money: '42.5'\nlast-account-name: Fresh\n");
        write(userdata.resolve(existing + ".yml"), "money: '900'\n");
        PlayerMock admin = server.addPlayer("essAdmin");
        admin.setOp(true);

        admin.performCommand("ezeconomy import essentials confirm");
        awaitReply(admin, "Imported");

        assertEquals(42.5, storage.getBalance(fresh, "dollar"), 0.0001);
        assertEquals(10.0, storage.getBalance(existing, "dollar"), 0.0001);
        Files.delete(userdata.resolve(fresh + ".yml"));
        Files.delete(userdata.resolve(existing + ".yml"));
    }

    @Test
    public void essentials_skipsNpcsAndAccountsWithoutMoney(@TempDir Path plugins) throws Exception {
        Path userdata = Files.createDirectories(plugins.resolve("Essentials").resolve("userdata"));
        UUID id = UUID.randomUUID();
        write(userdata.resolve(id + ".yml"), "money: '5'\nlast-account-name: Real\n");
        write(userdata.resolve(UUID.randomUUID() + ".yml"), "money: '7'\nnpc: true\n");
        write(userdata.resolve(UUID.randomUUID() + ".yml"), "last-account-name: NoMoney\n");

        assertEquals(Arrays.asList(BalanceTransferService.HEADER, id + ",Real,,5"),
                ExternalEconomySource.ESSENTIALS.readLines(plugins.toFile()));
    }

    @Test
    public void xconomyAndCmi_readTheirSqliteTables(@TempDir Path plugins) throws Exception {
        UUID id = UUID.randomUUID();
        sql(Files.createDirectories(plugins.resolve("XConomy").resolve("playerdata")).resolve("data.db"),
                "CREATE TABLE xconomy(UID varchar(50), player varchar(50), balance double(20,2), hidden int(5))",
                "INSERT INTO xconomy VALUES ('" + id + "', 'Xavi', 1234567.25, 0)");
        sql(Files.createDirectories(plugins.resolve("CMI")).resolve("cmi.sqlite.db"),
                "CREATE TABLE CMI_users(id integer, player_uuid text, username text, Balance double)",
                "INSERT INTO CMI_users VALUES (1, '" + id + "', 'Cem', 8.5)",
                "INSERT INTO CMI_users VALUES (2, '" + UUID.randomUUID() + "', 'Nil', NULL)");

        assertEquals(Arrays.asList(BalanceTransferService.HEADER, id + ",Xavi,,1234567.25"),
                ExternalEconomySource.XCONOMY.readLines(plugins.toFile()));
        assertEquals(Arrays.asList(BalanceTransferService.HEADER, id + ",Cem,,8.5"),
                ExternalEconomySource.CMI.readLines(plugins.toFile()));
    }

    @Test
    public void missingDatabase_isReportedAndNotCreated(@TempDir Path plugins) throws Exception {
        Path cmi = Files.createDirectories(plugins.resolve("CMI"));

        assertThrows(IOException.class, () -> ExternalEconomySource.CMI.readLines(plugins.toFile()));

        assertFalse(Files.exists(cmi.resolve("cmi.sqlite.db")));
    }

    private static void write(Path file, String content) throws IOException {
        Files.write(file, content.getBytes(StandardCharsets.UTF_8));
    }

    private static void sql(Path database, String... statements) throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             Statement statement = connection.createStatement()) {
            for (String sql : statements) statement.executeUpdate(sql);
        }
    }

    /**
     * Waits for the command's reply. MockBukkit's {@code waitAsyncTasksFinished} can return before a
     * worker thread has picked the task up, which made these tests fail on runners with few cores.
     */
    private void awaitReply(PlayerMock player, String expected) throws InterruptedException {
        server.getScheduler().performOneTick();
        long deadline = System.currentTimeMillis() + 10_000;
        String message = player.nextMessage();
        while (message == null || !message.contains(expected)) {
            assertTrue(System.currentTimeMillis() < deadline, "no reply containing: " + expected);
            Thread.sleep(10);
            message = player.nextMessage();
        }
        // The task is running by now, so this waits for it to end and release the import lock.
        server.getScheduler().waitAsyncTasksFinished();
    }

    private void finishAsync() {
        server.getScheduler().performOneTick();
        server.getScheduler().waitAsyncTasksFinished();
    }
}
