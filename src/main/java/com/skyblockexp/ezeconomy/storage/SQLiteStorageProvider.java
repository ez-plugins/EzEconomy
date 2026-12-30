package com.skyblockexp.ezeconomy.storage;

import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.api.storage.EconomyMutationResult;
import com.skyblockexp.ezeconomy.api.storage.StorageProvider;
import com.skyblockexp.ezeconomy.api.storage.exceptions.StorageInitException;
import com.skyblockexp.ezeconomy.api.storage.exceptions.StorageLoadException;
import com.skyblockexp.ezeconomy.api.storage.exceptions.StorageSaveException;
import com.skyblockexp.ezeconomy.api.storage.models.Transaction;
import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.PreparedStatement;
import java.util.HashSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import java.math.BigDecimal;
import com.skyblockexp.ezeconomy.api.events.BankPreTransactionEvent;
import com.skyblockexp.ezeconomy.api.events.BankPostTransactionEvent;
import com.skyblockexp.ezeconomy.api.events.TransactionType;
import com.skyblockexp.ezeconomy.util.EventDispatcher;
import org.bukkit.configuration.file.YamlConfiguration;
import com.github.ezframework.jaloquent.model.ModelRepository;
import com.github.ezframework.jaloquent.exception.StorageException;
import com.github.ezframework.javaquerybuilder.query.builder.QueryBuilder;
import com.github.ezframework.javaquerybuilder.query.sql.SqlDialect;
import com.skyblockexp.ezeconomy.storage.jaloquent.EzSQLiteJdbcStore;
import com.skyblockexp.ezeconomy.storage.jaloquent.EzTableRegistry;
import com.skyblockexp.ezeconomy.storage.jaloquent.model.BalanceModel;
import com.skyblockexp.ezeconomy.storage.jaloquent.model.BankMemberModel;
import com.skyblockexp.ezeconomy.storage.jaloquent.model.BankModel;
import com.skyblockexp.ezeconomy.storage.jaloquent.model.PlayerModel;
import com.skyblockexp.ezeconomy.storage.jaloquent.model.TransactionModel;
import com.skyblockexp.ezeconomy.cache.CacheManager;
import com.skyblockexp.ezeconomy.cache.CacheProvider;
import com.skyblockexp.ezeconomy.cache.ExpiringCache;

/**
 * SQLite implementation of the StorageProvider interface for EzEconomy.
 * Handles player and bank balances using a local SQLite database.
 * Thread-safe and ready for open-source use.
 *
 * <p>Usage: Instantiate with plugin and config, or call init() if using the default constructor.</p>
 */
public class SQLiteStorageProvider implements StorageProvider {
    // --- Fields ---
    private String fileName;
    private final EzEconomyPlugin plugin;
    private Connection connection;
    private String table;
    private final Object lock = new Object();
    /** Cache keys written by the batch in progress, so a rollback can drop them. Guarded by lock. */
    private java.util.List<String> batchedKeys;
    private final YamlConfiguration dbConfig;
    private EzSQLiteJdbcStore jdbcStore;
    private ModelRepository<BalanceModel>     balanceRepo;
    private ModelRepository<PlayerModel>      playerRepo;
    private ModelRepository<BankModel>        bankRepo;
    private ModelRepository<BankMemberModel>  bankMemberRepo;
    private ModelRepository<TransactionModel> transactionRepo;
    private final boolean balanceCacheEnabled;
    private final long balanceCacheTtlMs;
    private PreparedStatement psDepositUpsert;
    private PreparedStatement psWithdrawIfEnough;
    private PreparedStatement psSelectBalanceById;

    // --- Constructors ---
    /**
     * Default constructor for legacy compatibility. Not recommended for production.
     */
    public SQLiteStorageProvider(EzEconomyPlugin plugin) {
        this.plugin = plugin;
        this.dbConfig = null;
        this.fileName = "economy.db";
        this.table = "balances";
        this.balanceCacheEnabled = plugin.getConfig().getBoolean("performance.balance-cache.enabled", true);
        this.balanceCacheTtlMs = plugin.getConfig().getLong("performance.balance-cache.ttl-ms", 2500L);
    }

    /**
     * Main constructor. Reads config and initializes tables if needed.
     * Throws RuntimeException if initialization fails.
     * @param plugin EzEconomy plugin instance
     * @param dbConfig YAML configuration for SQLite
     */
    public SQLiteStorageProvider(EzEconomyPlugin plugin, YamlConfiguration dbConfig) {
        this.plugin = plugin;
        this.dbConfig = dbConfig;
        this.balanceCacheEnabled = plugin.getConfig().getBoolean("performance.balance-cache.enabled", true);
        this.balanceCacheTtlMs = plugin.getConfig().getLong("performance.balance-cache.ttl-ms", 2500L);
        if (dbConfig == null) throw new IllegalArgumentException("SQLite config is missing!");
        this.fileName = dbConfig.getString("sqlite.file", "ezeconomy.db");
        this.table = dbConfig.getString("sqlite.table", "balances");
        try {
            File file = new File(plugin.getDataFolder(), this.fileName);
            connection = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
            applyJournalMode(dbConfig.getString("sqlite.journal-mode", "WAL"));
            EzSQLiteJdbcStore tempJdbc = new EzSQLiteJdbcStore(connection);
            java.util.List<Object> noParams = java.util.Collections.emptyList();
            tempJdbc.executeUpdate(QueryBuilder.createTable(table).ifNotExists()
                    .column("id", "TEXT").primaryKey("id")
                    .column("uuid", "TEXT").column("currency", "TEXT").column("balance", "DOUBLE")
                    .build(SqlDialect.SQLITE).getSql(), noParams);
            tempJdbc.executeUpdate(QueryBuilder.createTable("players").ifNotExists()
                    .column("id", "TEXT").primaryKey("id")
                    .column("name", "TEXT").column("displayName", "TEXT")
                    .build(SqlDialect.SQLITE).getSql(), noParams);
            tempJdbc.executeUpdate(QueryBuilder.createTable("banks").ifNotExists()
                    .column("id", "TEXT").primaryKey("id")
                    .column("name", "TEXT").column("currency", "TEXT").column("balance", "DOUBLE")
                    .build(SqlDialect.SQLITE).getSql(), noParams);
            tempJdbc.executeUpdate(QueryBuilder.createTable("bank_members").ifNotExists()
                    .column("id", "TEXT").primaryKey("id")
                    .column("bank", "TEXT").column("uuid", "TEXT").column("owner", "INTEGER")
                    .build(SqlDialect.SQLITE).getSql(), noParams);
            tempJdbc.executeUpdate(QueryBuilder.createTable("transactions").ifNotExists()
                    .column("id", "TEXT").primaryKey("id")
                    .column("uuid", "TEXT").column("currency", "TEXT").column("amount", "DOUBLE").column("timestamp", "INTEGER")
                    .build(SqlDialect.SQLITE).getSql(), noParams);
            tempJdbc.executeUpdate("CREATE TABLE IF NOT EXISTS ezeconomy_pending_notifications ("
                    + "id INTEGER PRIMARY KEY AUTOINCREMENT, "
                    + "uuid TEXT NOT NULL, "
                    + "message TEXT NOT NULL, "
                    + "created_at INTEGER DEFAULT (strftime('%s','now'))"
                    + ")", noParams);
            initRepositories();
            repairInvalidBalances();
        } catch (Exception e) {
            plugin.getLogger().severe("SQLite connection failed: " + e.getMessage());
            throw new RuntimeException("Failed to initialize SQLiteStorageProvider", e);
        }
    }

    /**
     * Sets how SQLite journals writes. WAL needs less disk work per commit than the rollback journal
     * ({@code DELETE}). {@code synchronous=FULL} is kept so a committed balance survives a power cut.
     * The mode is stored in the database file, so {@code DELETE} has to be set explicitly to go back.
     * A failure is logged and leaves the database in the mode it was in.
     */
    private void applyJournalMode(String configured) {
        String mode = "DELETE".equalsIgnoreCase(configured) ? "DELETE" : "WAL";
        if (!mode.equalsIgnoreCase(configured)) {
            plugin.getLogger().warning("Unknown sqlite.journal-mode '" + configured + "', using WAL.");
        }
        try (Statement st = connection.createStatement()) {
            try (ResultSet rs = st.executeQuery("PRAGMA journal_mode=" + mode)) {
                String actual = rs.next() ? rs.getString(1) : null;
                if (!mode.equalsIgnoreCase(actual)) {
                    plugin.getLogger().warning("SQLite kept journal mode '" + actual + "' instead of " + mode + ".");
                }
            }
            st.execute("PRAGMA synchronous=FULL");
        } catch (SQLException e) {
            plugin.getLogger().warning("Could not set SQLite journal mode " + mode + ": " + e.getMessage());
        }
    }

    /**
     * A balance can't legitimately be negative or missing. Earlier versions could leave both: spending
     * duplicated money, or a NaN amount that SQLite stores as NULL. Each old value is logged.
     */
    private void repairInvalidBalances() throws java.sql.SQLException {
        for (String name : new String[] {table, "banks"}) {
            String invalid = " WHERE balance IS NULL OR balance < 0";
            int found = 0;
            try (java.sql.Statement st = connection.createStatement();
                 ResultSet rs = st.executeQuery("SELECT id, balance FROM " + name + invalid)) {
                while (rs.next()) {
                    found++;
                    plugin.getLogger().warning("Resetting invalid balance to 0 in " + name + ": "
                            + rs.getString(1) + " was " + rs.getString(2));
                }
            }
            if (found == 0) continue;
            try (java.sql.Statement st = connection.createStatement()) {
                st.executeUpdate("UPDATE " + name + " SET balance = 0" + invalid);
            }
        }
    }

    private String balanceCacheKey(UUID uuid, String currency) {
        return "bal:" + uuid + ":" + currency;
    }

    private String bankBalanceCacheKey(String name, String currency) {
        return "bank:" + name + ":" + currency;
    }

    private Double getCached(String key) {
        if (!balanceCacheEnabled) return null;
        try {
            CacheProvider<String, Double> cache = CacheManager.getProvider();
            ExpiringCache.Entry<Double> entry = cache.getEntry(key);
            if (entry == null || entry.value == null) return null;
            if (entry.expiresAt < System.currentTimeMillis()) return null;
            return entry.value;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private void putCached(String key, double value) {
        if (batchedKeys != null) batchedKeys.add(key);
        if (!balanceCacheEnabled) return;
        try {
            CacheProvider<String, Double> cache = CacheManager.getProvider();
            cache.put(key, value, balanceCacheTtlMs);
        } catch (Throwable ignored) {
        }
    }

    // --- Public API: StorageProvider interface ---
    @Override
    public com.skyblockexp.ezeconomy.api.ledger.LedgerStore ledgerStore(int maxEntriesPerAccount) {
        // The connection is shared with every other query of this provider, so the store uses the same lock.
        return new com.skyblockexp.ezeconomy.storage.ledger.SqlLedgerStore(
                new com.skyblockexp.ezeconomy.storage.ledger.SqlLedgerStore.ConnectionSource() {
                    @Override public Connection acquire() { return connection; }
                    @Override public void release(Connection c) { /* shared connection stays open */ }
                },
                com.skyblockexp.ezeconomy.storage.ledger.SqlLedgerStore.Dialect.SQLITE, maxEntriesPerAccount, lock);
    }

    @Override
    public java.util.List<Transaction> getTransactions(java.util.UUID uuid, String currency) {
        java.util.List<Transaction> transactions = new java.util.ArrayList<>();
        synchronized (lock) {
            try {
                java.util.List<TransactionModel> rows = transactionRepo.query(
                    TransactionModel.queryBuilder()
                        .whereEquals("uuid", uuid.toString())
                        .whereEquals("currency", currency)
                        .orderBy("timestamp", false)
                        .build());
                for (TransactionModel tm : rows) {
                    transactions.add(new Transaction(uuid, currency, tm.getAmount(), tm.getTimestamp()));
                }
            } catch (StorageException e) {
                plugin.getLogger().severe("SQLite getTransactions failed for " + uuid + " (" + currency + "): " + e.getMessage());
            }
        }
        return transactions;
    }

    /**
     * Initializes the SQLite connection and tables. Call before use if not using the config constructor.
     * @throws StorageInitException if the JDBC driver is missing or connection fails
     */
    public void init() throws StorageInitException {
        try {
            Class.forName("org.sqlite.JDBC");
            this.connection = DriverManager.getConnection("jdbc:sqlite:" + new File(plugin.getDataFolder(), fileName).getAbsolutePath());
            createTableIfNotExists();
        } catch (ClassNotFoundException e) {
            throw new StorageInitException("SQLite JDBC driver not found.", e);
        } catch (SQLException e) {
            throw new StorageInitException("Failed to connect to the database.", e);
        }
    }

    /**
     * Creates the default economy table if it does not exist.
     */
    private void createTableIfNotExists() throws StorageInitException {
        String sql = "CREATE TABLE IF NOT EXISTS economy (" +
                "uuid TEXT PRIMARY KEY NOT NULL," +
                "balance REAL DEFAULT 0," +
                "last_updated INTEGER" +
                ");";
        try (Statement stmt = connection.createStatement()) {
            stmt.executeUpdate(sql);
        } catch (SQLException e) {
            throw new StorageInitException("Failed to create table in the database.", e);
        }
    }

    /**
     * Loads all player balances from the economy table. No-op unless you add caching.
     * @throws StorageLoadException if loading fails
     */
    public void load() throws StorageLoadException {
        // No in-memory cache, so nothing to load. If you add caching, load from DB here.
    }

    /**
     * Saves all in-memory data to the database. No-op unless you add caching.
     * @throws StorageSaveException if saving fails
     */
    public void save() throws StorageSaveException {
        // No in-memory cache, so nothing to save. If you add caching, flush to DB here.
    }
    // Optionally, override equals/hashCode/toString if needed for provider management
    @Override
    public String toString() {
        return "SQLiteStorageProvider{" +
                "fileName='" + fileName + '\'' +
                ", table='" + table + '\'' +
                '}' ;
    }

    /**
     * Closes the SQLite connection.
     */
    public void close() {
        if (connection != null) {
            try {
                connection.close();
            } catch (SQLException e) {
                plugin.getLogger().log(Level.SEVERE, "Failed to close the database connection.", e);
            }
        }
    }

    /**
     * Initialises Jaloquent repositories for balances, players, and transactions.
     * Called automatically at the end of the config constructor.
     */
    public void initRepositories() {
        EzTableRegistry.registerAll(table, "players", "banks", "bank_members", "transactions");
        jdbcStore       = new EzSQLiteJdbcStore(connection);
        balanceRepo     = new ModelRepository<>(jdbcStore, BalanceModel.PREFIX,    BalanceModel::new,    SqlDialect.SQLITE);
        playerRepo      = new ModelRepository<>(jdbcStore, PlayerModel.PREFIX,     PlayerModel::new,     SqlDialect.SQLITE);
        bankRepo        = new ModelRepository<>(jdbcStore, BankModel.PREFIX,       BankModel::new,       SqlDialect.SQLITE);
        bankMemberRepo  = new ModelRepository<>(jdbcStore, BankMemberModel.PREFIX, BankMemberModel::new, SqlDialect.SQLITE);
        transactionRepo = new ModelRepository<>(jdbcStore, TransactionModel.PREFIX,TransactionModel::new,SqlDialect.SQLITE);
    }

    @Override
    public double getBalance(UUID uuid, String currency) {
        Double cached = getCached(balanceCacheKey(uuid, currency));
        if (cached != null) return cached.doubleValue();
        synchronized (lock) {
            try {
                double value = balanceRepo.find(BalanceModel.idFor(uuid, currency)).map(BalanceModel::getBalance).orElse(0.0);
                putCached(balanceCacheKey(uuid, currency), value);
                return value;
            } catch (StorageException e) {
                plugin.getLogger().severe("SQLite getBalance failed for " + uuid + " (" + currency + "): " + e.getMessage());
            }
            return 0.0;
        }
    }

    @Override
    public com.skyblockexp.ezeconomy.dto.EconomyPlayer getPlayer(UUID uuid) {
        com.skyblockexp.ezeconomy.lock.LockManager lm = plugin.getLockManager();
        if (playerRepo == null) {
            org.bukkit.OfflinePlayer of = plugin.getServer().getOfflinePlayer(uuid);
            String name = of != null && of.getName() != null ? of.getName() : uuid.toString();
            String display = (of instanceof org.bukkit.entity.Player) ? ((org.bukkit.entity.Player) of).getDisplayName() : name;
            return new com.skyblockexp.ezeconomy.dto.EconomyPlayer(uuid, name, display);
        }
        if (lm != null) {
            String token = null;
            try {
                token = lm.acquire(uuid, plugin.getLockTtlMs(), plugin.getLockRetryMs(), plugin.getLockMaxAttempts());
                if (token != null) {
                    try {
                        java.util.Optional<PlayerModel> opt = playerRepo.find(uuid.toString());
                        if (opt.isPresent()) {
                            PlayerModel pm = opt.get();
                            return new com.skyblockexp.ezeconomy.dto.EconomyPlayer(uuid, pm.getName(), pm.getDisplayName());
                        }
                    } catch (StorageException ignored) {}
                    org.bukkit.OfflinePlayer of = plugin.getServer().getOfflinePlayer(uuid);
                    String name = of != null && of.getName() != null ? of.getName() : uuid.toString();
                    String display = (of instanceof org.bukkit.entity.Player) ? ((org.bukkit.entity.Player) of).getDisplayName() : name;
                    return new com.skyblockexp.ezeconomy.dto.EconomyPlayer(uuid, name, display);
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                if (token != null) lm.release(uuid, token);
            }
        }
        synchronized (lock) {
            try {
                java.util.Optional<PlayerModel> opt = playerRepo.find(uuid.toString());
                if (opt.isPresent()) {
                    PlayerModel pm = opt.get();
                    return new com.skyblockexp.ezeconomy.dto.EconomyPlayer(uuid, pm.getName(), pm.getDisplayName());
                }
            } catch (StorageException ignored) {}
            org.bukkit.OfflinePlayer of = plugin.getServer().getOfflinePlayer(uuid);
            String name = of != null && of.getName() != null ? of.getName() : uuid.toString();
            String display = (of instanceof org.bukkit.entity.Player) ? ((org.bukkit.entity.Player) of).getDisplayName() : name;
            return new com.skyblockexp.ezeconomy.dto.EconomyPlayer(uuid, name, display);
        }
    }

    @Override
    public Map<UUID, String> getKnownPlayers() {
        Map<UUID, String> out = new HashMap<>();
        synchronized (lock) {
            try {
                if (playerRepo == null) return out;
                for (PlayerModel pm : playerRepo.query(PlayerModel.queryBuilder().build())) {
                    StorageProvider.collectKnownPlayer(out, pm.getId(), pm.getName());
                }
            } catch (StorageException e) {
                plugin.getLogger().warning("SQLite getKnownPlayers failed: " + e.getMessage());
            }
        }
        return out;
    }

    @Override
    public boolean playerExists(UUID uuid) {
        synchronized (lock) {
            try {
                return !balanceRepo.query(BalanceModel.queryBuilder().whereEquals("uuid", uuid.toString()).limit(1).build()).isEmpty();
            } catch (StorageException e) {
                plugin.getLogger().severe("SQLite playerExists failed for " + uuid + ": " + e.getMessage());
                return false;
            }
        }
    }

    @Override
    public void setBalance(UUID uuid, String currency, double amount) {
        com.skyblockexp.ezeconomy.lock.LockManager lm = plugin.getLockManager();
        if (lm != null) {
            String token = null;
            try {
                token = lm.acquire(uuid, plugin.getLockTtlMs(), plugin.getLockRetryMs(), plugin.getLockMaxAttempts());
                if (token != null) {
                    try {
                        balanceRepo.save(BalanceModel.create(uuid, currency, amount));
                        putCached(balanceCacheKey(uuid, currency), amount);
                        org.bukkit.OfflinePlayer of = plugin.getServer().getOfflinePlayer(uuid);
                        String name = of != null && of.getName() != null ? of.getName() : uuid.toString();
                        String display = (of instanceof org.bukkit.entity.Player) ? ((org.bukkit.entity.Player) of).getDisplayName() : name;
                        try { playerRepo.save(PlayerModel.create(uuid, name, display)); } catch (StorageException ignored) {}
                        return;
                    } catch (StorageException e) {
                        plugin.getLogger().severe("SQLite setBalance failed for " + uuid + " (" + currency + "): " + e.getMessage());
                        return;
                    }
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                if (token != null) lm.release(uuid, token);
            }
        }
        synchronized (lock) {
            try {
                balanceRepo.save(BalanceModel.create(uuid, currency, amount));
                putCached(balanceCacheKey(uuid, currency), amount);
                org.bukkit.OfflinePlayer of = plugin.getServer().getOfflinePlayer(uuid);
                String name = of != null && of.getName() != null ? of.getName() : uuid.toString();
                String display = (of instanceof org.bukkit.entity.Player) ? ((org.bukkit.entity.Player) of).getDisplayName() : name;
                try { playerRepo.save(PlayerModel.create(uuid, name, display)); } catch (StorageException ignored) {}
            } catch (StorageException e) {
                plugin.getLogger().severe("SQLite setBalance failed for " + uuid + " (" + currency + "): " + e.getMessage());
            }
        }
    }

    @Override
    public boolean tryWithdraw(UUID uuid, String currency, double amount) {
        return withdrawAndGetBalance(uuid, currency, amount).isSuccess();
    }

    @Override
    public void deposit(UUID uuid, String currency, double amount) {
        depositAndGetBalance(uuid, currency, amount);
    }

    @Override
    public EconomyMutationResult depositAndGetBalance(UUID uuid, String currency, double amount) {
        String cacheKey = balanceCacheKey(uuid, currency);
        synchronized (lock) {
            try {
                String id = BalanceModel.idFor(uuid, currency);
                ensureHotStatements();
                psDepositUpsert.setString(1, id);
                psDepositUpsert.setString(2, uuid.toString());
                psDepositUpsert.setString(3, currency);
                psDepositUpsert.setDouble(4, amount);
                psDepositUpsert.executeUpdate();
                double updated;
                psSelectBalanceById.setString(1, id);
                try (ResultSet rs = psSelectBalanceById.executeQuery()) {
                    updated = rs.next() ? rs.getDouble(1) : amount;
                }
                putCached(cacheKey, updated);
                return EconomyMutationResult.success(updated);
            } catch (Exception e) {
                plugin.getLogger().severe("SQLite depositAndGetBalance failed for " + uuid + " (" + currency + "): " + e.getMessage());
                return EconomyMutationResult.failure(0.0, "Storage failure");
            }
        }
    }

    @Override
    public EconomyMutationResult withdrawAndGetBalance(UUID uuid, String currency, double amount) {
        String cacheKey = balanceCacheKey(uuid, currency);
        synchronized (lock) {
            try {
                String id = BalanceModel.idFor(uuid, currency);
                ensureHotStatements();
                psWithdrawIfEnough.setDouble(1, amount);
                psWithdrawIfEnough.setString(2, id);
                psWithdrawIfEnough.setDouble(3, amount);
                int rows = psWithdrawIfEnough.executeUpdate();
                double current;
                psSelectBalanceById.setString(1, id);
                try (ResultSet rs = psSelectBalanceById.executeQuery()) {
                    current = rs.next() ? rs.getDouble(1) : 0.0;
                }
                if (rows <= 0) return EconomyMutationResult.failure(current, "Insufficient funds");
                putCached(cacheKey, current);
                return EconomyMutationResult.success(current);
            } catch (Exception e) {
                plugin.getLogger().severe("SQLite withdrawAndGetBalance failed for " + uuid + " (" + currency + "): " + e.getMessage());
                return EconomyMutationResult.failure(0.0, "Storage failure");
            }
        }
    }

    @Override
    public Map<UUID, Double> getAllBalances(String currency) {
        Map<UUID, Double> map = new HashMap<>();
        synchronized (lock) {
            try {
                java.util.List<BalanceModel> rows = balanceRepo.query(
                    BalanceModel.queryBuilder().whereEquals("currency", currency).build());
                for (BalanceModel bm : rows) {
                    try {
                        map.put(UUID.fromString(bm.getUuid()), bm.getBalance());
                    } catch (IllegalArgumentException ignored) {}
                }
            } catch (StorageException e) {
                plugin.getLogger().severe("SQLite getAllBalances failed: " + e.getMessage());
            }
        }
        return map;
    }

    @Override
    public com.skyblockexp.ezeconomy.storage.TransferResult transfer(UUID fromUuid, UUID toUuid, String currency, double debitAmount, double creditAmount) {
        if (!(debitAmount >= 0) || !(creditAmount >= 0)) {
            return com.skyblockexp.ezeconomy.storage.TransferResult.failure(getBalance(fromUuid, currency), getBalance(toUuid, currency));
        }
        com.skyblockexp.ezeconomy.lock.LockManager lm = plugin.getLockManager();
        if (lm == null) {
            double fromBefore = getBalance(fromUuid, currency);
            double toBefore = getBalance(toUuid, currency);
            com.skyblockexp.ezeconomy.api.events.PreTransactionEvent pre = new com.skyblockexp.ezeconomy.api.events.PreTransactionEvent(fromUuid, toUuid, java.math.BigDecimal.valueOf(debitAmount), com.skyblockexp.ezeconomy.api.events.TransactionType.TRANSFER);
            if (!EventDispatcher.fireSyncAndAllow(plugin, pre)) {
                return com.skyblockexp.ezeconomy.storage.TransferResult.failure(fromBefore, toBefore);
            }
            com.skyblockexp.ezeconomy.storage.TransferResult result = StorageProvider.super.transfer(fromUuid, toUuid, currency, debitAmount, creditAmount);
            com.skyblockexp.ezeconomy.api.events.PostTransactionEvent post = new com.skyblockexp.ezeconomy.api.events.PostTransactionEvent(
                fromUuid, toUuid, java.math.BigDecimal.valueOf(debitAmount), com.skyblockexp.ezeconomy.api.events.TransactionType.TRANSFER,
                result.isSuccess(), java.math.BigDecimal.valueOf(fromBefore), java.math.BigDecimal.valueOf(result.getFromBalance()),
                java.math.BigDecimal.valueOf(toBefore), java.math.BigDecimal.valueOf(result.getToBalance())
            );
            EventDispatcher.fireSync(plugin, post);
            return result;
        }

        UUID[] ordered = new UUID[]{fromUuid, toUuid};
        if (fromUuid.compareTo(toUuid) > 0) ordered = new UUID[]{toUuid, fromUuid};
        String[] tokens = null;
        try {
            tokens = lm.acquireOrdered(ordered, plugin.getLockTtlMs(), plugin.getLockRetryMs(), plugin.getLockMaxAttempts());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
        if (tokens == null) {
            return StorageProvider.super.transfer(fromUuid, toUuid, currency, debitAmount, creditAmount);
        }

        try {
            double fromBefore;
            double toBefore;
            try {
                fromBefore = balanceRepo.find(BalanceModel.idFor(fromUuid, currency)).map(BalanceModel::getBalance).orElse(0.0);
                toBefore = balanceRepo.find(BalanceModel.idFor(toUuid, currency)).map(BalanceModel::getBalance).orElse(0.0);
            } catch (StorageException e) {
                plugin.getLogger().severe("SQLite transfer balance read failed: " + e.getMessage());
                return com.skyblockexp.ezeconomy.storage.TransferResult.failure(0.0, 0.0);
            }

            com.skyblockexp.ezeconomy.api.events.PreTransactionEvent pre = new com.skyblockexp.ezeconomy.api.events.PreTransactionEvent(fromUuid, toUuid, java.math.BigDecimal.valueOf(debitAmount), com.skyblockexp.ezeconomy.api.events.TransactionType.TRANSFER);
            if (!EventDispatcher.fireSyncAndAllow(plugin, pre)) return com.skyblockexp.ezeconomy.storage.TransferResult.failure(fromBefore, toBefore);

            try {
                java.util.Optional<BalanceModel> fromOpt = balanceRepo.find(BalanceModel.idFor(fromUuid, currency));
                double fromBal = fromOpt.map(BalanceModel::getBalance).orElse(0.0);
                if (fromBal < debitAmount) {
                    double refreshedFrom = getBalance(fromUuid, currency);
                    double refreshedTo = getBalance(toUuid, currency);
                    return com.skyblockexp.ezeconomy.storage.TransferResult.failure(refreshedFrom, refreshedTo);
                }
                balanceRepo.transaction(() -> {
                    balanceRepo.save(BalanceModel.create(fromUuid, currency, fromBal - debitAmount));
                    if (creditAmount > 0) {
                        java.util.Optional<BalanceModel> toOpt = balanceRepo.find(BalanceModel.idFor(toUuid, currency));
                        double toBal = toOpt.map(BalanceModel::getBalance).orElse(0.0);
                        balanceRepo.save(BalanceModel.create(toUuid, currency, toBal + creditAmount));
                    }
                });
                double updatedFrom = getBalance(fromUuid, currency);
                double updatedTo = getBalance(toUuid, currency);
                com.skyblockexp.ezeconomy.storage.TransferResult tr = com.skyblockexp.ezeconomy.storage.TransferResult.success(updatedFrom, updatedTo);

                com.skyblockexp.ezeconomy.api.events.PostTransactionEvent post = new com.skyblockexp.ezeconomy.api.events.PostTransactionEvent(
                    fromUuid, toUuid, java.math.BigDecimal.valueOf(debitAmount), com.skyblockexp.ezeconomy.api.events.TransactionType.TRANSFER,
                    tr.isSuccess(), java.math.BigDecimal.valueOf(fromBefore), java.math.BigDecimal.valueOf(tr.getFromBalance()),
                    java.math.BigDecimal.valueOf(toBefore), java.math.BigDecimal.valueOf(tr.getToBalance())
                );
                EventDispatcher.fireSync(plugin, post);
                return tr;
            } catch (StorageException e) {
                plugin.getLogger().severe("SQLite transfer failed: " + e.getMessage());
                return com.skyblockexp.ezeconomy.storage.TransferResult.failure(fromBefore, toBefore);
            }
        } finally {
            lm.releaseOrdered(ordered, tokens);
        }
    }

    @Override
    public void shutdown() {
        // Waits for a batch in progress to commit instead of closing the connection under it.
        synchronized (lock) {
            closeHotStatements();
            try { if (connection != null) connection.close(); } catch (SQLException ignored) {}
        }
    }

    @Override
    public void runBatch(Runnable writes) {
        synchronized (lock) {
            boolean committed = false;
            batchedKeys = new java.util.ArrayList<>();
            try {
                connection.setAutoCommit(false);
                writes.run();
                connection.commit();
                committed = true;
            } catch (SQLException e) {
                throw new IllegalStateException("SQLite batch failed: " + e.getMessage(), e);
            } finally {
                java.util.List<String> keys = batchedKeys;
                batchedKeys = null;
                try {
                    if (!committed) {
                        connection.rollback();
                        if (balanceCacheEnabled) keys.forEach(key -> CacheManager.<String, Double>getProvider().remove(key));
                    }
                    connection.setAutoCommit(true);
                } catch (SQLException e) {
                    plugin.getLogger().severe("SQLite could not end a batch: " + e.getMessage());
                }
            }
        }
    }

    private void ensureHotStatements() throws SQLException {
        if (psDepositUpsert == null || psDepositUpsert.isClosed()) {
            psDepositUpsert = connection.prepareStatement(
                    "INSERT INTO " + table + " (id, uuid, currency, balance) VALUES (?, ?, ?, ?) "
                            + "ON CONFLICT(id) DO UPDATE SET balance = ROUND(balance + excluded.balance, 10)");
        }
        if (psWithdrawIfEnough == null || psWithdrawIfEnough.isClosed()) {
            psWithdrawIfEnough = connection.prepareStatement(
                    "UPDATE " + table + " SET balance = ROUND(balance - ?, 10) WHERE id = ? AND balance >= ?");
        }
        if (psSelectBalanceById == null || psSelectBalanceById.isClosed()) {
            psSelectBalanceById = connection.prepareStatement(
                    "SELECT balance FROM " + table + " WHERE id = ?");
        }
    }

    private void closeHotStatements() {
        try { if (psDepositUpsert != null) psDepositUpsert.close(); } catch (SQLException ignored) {}
        try { if (psWithdrawIfEnough != null) psWithdrawIfEnough.close(); } catch (SQLException ignored) {}
        try { if (psSelectBalanceById != null) psSelectBalanceById.close(); } catch (SQLException ignored) {}
        psDepositUpsert = null;
        psWithdrawIfEnough = null;
        psSelectBalanceById = null;
    }

    // --- Bank support ---

    @Override
    public boolean supportsQueuedBankWrites() {
        return true;
    }

    @Override
    public boolean createBank(String name, UUID owner) {
        com.skyblockexp.ezeconomy.lock.LockManager lm = plugin.getLockManager();
        UUID bankId = UUID.nameUUIDFromBytes(name.getBytes());
        if (lm != null) {
            String token = null;
            try {
                token = lm.acquire(bankId, plugin.getLockTtlMs(), plugin.getLockRetryMs(), plugin.getLockMaxAttempts());
                if (token != null) {
                    try {
                        if (bankExists(name)) return false;
                        bankRepo.save(BankModel.create(name, "dollar", 0.0));
                        bankMemberRepo.save(BankMemberModel.create(name, owner, true));
                        return true;
                    } catch (StorageException e) {
                        plugin.getLogger().severe("SQLite createBank failed: " + e.getMessage());
                        return false;
                    }
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                if (token != null) lm.release(bankId, token);
            }
        }
        synchronized (lock) {
            try {
                if (bankExists(name)) return false;
                bankRepo.save(BankModel.create(name, "dollar", 0.0));
                bankMemberRepo.save(BankMemberModel.create(name, owner, true));
                return true;
            } catch (StorageException e) {
                plugin.getLogger().severe("SQLite createBank failed: " + e.getMessage());
                return false;
            }
        }
    }

    @Override
    public boolean deleteBank(String name) {
        com.skyblockexp.ezeconomy.lock.LockManager lm = plugin.getLockManager();
        UUID bankId = UUID.nameUUIDFromBytes(name.getBytes());
        if (lm != null) {
            String token = null;
            try {
                token = lm.acquire(bankId, plugin.getLockTtlMs(), plugin.getLockRetryMs(), plugin.getLockMaxAttempts());
                if (token != null) {
                    try {
                        java.util.List<BankModel> existing = bankRepo.query(BankModel.queryBuilder().whereEquals("name", name).build());
                        bankRepo.deleteWhere("name", name);
                        existing.forEach(bank -> putCached(bankBalanceCacheKey(name, bank.getCurrency()), 0.0));
                        bankMemberRepo.deleteWhere("bank", name);
                        return !existing.isEmpty();
                    } catch (StorageException e) {
                        plugin.getLogger().severe("SQLite deleteBank failed: " + e.getMessage());
                        return false;
                    }
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                if (token != null) lm.release(bankId, token);
            }
        }
        synchronized (lock) {
            try {
                java.util.List<BankModel> existing = bankRepo.query(BankModel.queryBuilder().whereEquals("name", name).build());
                bankRepo.deleteWhere("name", name);
                existing.forEach(bank -> putCached(bankBalanceCacheKey(name, bank.getCurrency()), 0.0));
                bankMemberRepo.deleteWhere("bank", name);
                return !existing.isEmpty();
            } catch (StorageException e) {
                plugin.getLogger().severe("SQLite deleteBank failed: " + e.getMessage());
                return false;
            }
        }
    }

    @Override
    public boolean bankExists(String name) {
        synchronized (lock) {
            try {
                return !bankRepo.query(BankModel.queryBuilder().whereEquals("name", name).build()).isEmpty();
            } catch (StorageException e) {
                plugin.getLogger().severe("SQLite bankExists failed: " + e.getMessage());
                return false;
            }
        }
    }

    @Override
    public double getBankBalance(String name, String currency) {
        Double cached = getCached(bankBalanceCacheKey(name, currency));
        if (cached != null) return cached.doubleValue();
        synchronized (lock) {
            try {
                double value = bankRepo.find(BankModel.idFor(name, currency)).map(BankModel::getBalance).orElse(0.0);
                putCached(bankBalanceCacheKey(name, currency), value);
                return value;
            } catch (StorageException e) {}
            return 0.0;
        }
    }

    @Override
    public void setBankBalance(String name, String currency, double amount) {
        com.skyblockexp.ezeconomy.lock.LockManager lm = plugin.getLockManager();
        UUID bankId = UUID.nameUUIDFromBytes(name.getBytes());
        if (lm != null) {
            String token = null;
            try {
                token = lm.acquire(bankId, plugin.getLockTtlMs(), plugin.getLockRetryMs(), plugin.getLockMaxAttempts());
                if (token != null) {
                    try {
                        bankRepo.save(BankModel.create(name, currency, amount));
                        putCached(bankBalanceCacheKey(name, currency), amount);
                        return;
                    } catch (StorageException e) {}
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                if (token != null) lm.release(bankId, token);
            }
        }
        synchronized (lock) {
            try {
                bankRepo.save(BankModel.create(name, currency, amount));
                putCached(bankBalanceCacheKey(name, currency), amount);
            } catch (StorageException e) {}
        }
    }

    @Override
    public boolean tryWithdrawBank(String name, String currency, double amount) {
        com.skyblockexp.ezeconomy.lock.LockManager lm = plugin.getLockManager();
        UUID bankId = UUID.nameUUIDFromBytes(name.getBytes());
        if (lm != null) {
            String token = null;
            try {
                token = lm.acquire(bankId, plugin.getLockTtlMs(), plugin.getLockRetryMs(), plugin.getLockMaxAttempts());
                if (token != null) {
                    try {
                        java.util.Optional<BankModel> bankOpt = bankRepo.find(BankModel.idFor(name, currency));
                        if (!bankOpt.isPresent()) return false;
                        double current = bankOpt.get().getBalance();
                        BankPreTransactionEvent pre = new BankPreTransactionEvent(name, null, BigDecimal.valueOf(amount), TransactionType.BANK_WITHDRAW);
                        if (!EventDispatcher.fireSyncAndAllow(plugin, pre)) return false;
                        if (current < amount) return false;
                        bankRepo.save(BankModel.create(name, currency, com.skyblockexp.ezeconomy.util.DecimalMath.subtract(current, amount)));
                        putCached(bankBalanceCacheKey(name, currency), com.skyblockexp.ezeconomy.util.DecimalMath.subtract(current, amount));
                        EventDispatcher.fireSync(plugin, new BankPostTransactionEvent(name, null, BigDecimal.valueOf(amount), TransactionType.BANK_WITHDRAW, true, BigDecimal.valueOf(current), BigDecimal.valueOf(com.skyblockexp.ezeconomy.util.DecimalMath.subtract(current, amount))));
                        return true;
                    } catch (StorageException e) {
                        plugin.getLogger().severe("SQLite tryWithdrawBank failed: " + e.getMessage());
                        return false;
                    }
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                if (token != null) lm.release(bankId, token);
            }
        }
        synchronized (lock) {
            try {
                java.util.Optional<BankModel> bankOpt = bankRepo.find(BankModel.idFor(name, currency));
                if (!bankOpt.isPresent()) return false;
                double current = bankOpt.get().getBalance();
                BankPreTransactionEvent pre = new BankPreTransactionEvent(name, null, BigDecimal.valueOf(amount), TransactionType.BANK_WITHDRAW);
                if (!EventDispatcher.fireSyncAndAllow(plugin, pre)) return false;
                if (current < amount) return false;
                bankRepo.save(BankModel.create(name, currency, com.skyblockexp.ezeconomy.util.DecimalMath.subtract(current, amount)));
                putCached(bankBalanceCacheKey(name, currency), com.skyblockexp.ezeconomy.util.DecimalMath.subtract(current, amount));
                EventDispatcher.fireSync(plugin, new BankPostTransactionEvent(name, null, BigDecimal.valueOf(amount), TransactionType.BANK_WITHDRAW, true, BigDecimal.valueOf(current), BigDecimal.valueOf(com.skyblockexp.ezeconomy.util.DecimalMath.subtract(current, amount))));
                return true;
            } catch (StorageException e) {
                plugin.getLogger().severe("SQLite tryWithdrawBank failed: " + e.getMessage());
                return false;
            }
        }
    }

    @Override
    public void depositBank(String name, String currency, double amount) {
        com.skyblockexp.ezeconomy.lock.LockManager lm = plugin.getLockManager();
        UUID bankId = UUID.nameUUIDFromBytes(name.getBytes());
        if (lm != null) {
            String token = null;
            try {
                token = lm.acquire(bankId, plugin.getLockTtlMs(), plugin.getLockRetryMs(), plugin.getLockMaxAttempts());
                if (token != null) {
                    try {
                        java.util.Optional<BankModel> bankOpt = bankRepo.find(BankModel.idFor(name, currency));
                        double before = bankOpt.map(BankModel::getBalance).orElse(0.0);
                        BankPreTransactionEvent pre = new BankPreTransactionEvent(name, null, BigDecimal.valueOf(amount), TransactionType.BANK_DEPOSIT);
                        if (!EventDispatcher.fireSyncAndAllow(plugin, pre)) return;
                        bankRepo.save(BankModel.create(name, currency, com.skyblockexp.ezeconomy.util.DecimalMath.add(before, amount)));
                        putCached(bankBalanceCacheKey(name, currency), com.skyblockexp.ezeconomy.util.DecimalMath.add(before, amount));
                        EventDispatcher.fireSync(plugin, new BankPostTransactionEvent(name, null, BigDecimal.valueOf(amount), TransactionType.BANK_DEPOSIT, true, BigDecimal.valueOf(before), BigDecimal.valueOf(com.skyblockexp.ezeconomy.util.DecimalMath.add(before, amount))));
                        return;
                    } catch (StorageException e) {
                        plugin.getLogger().severe("SQLite depositBank failed: " + e.getMessage());
                        return;
                    }
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                if (token != null) lm.release(bankId, token);
            }
        }
        synchronized (lock) {
            try {
                java.util.Optional<BankModel> bankOpt = bankRepo.find(BankModel.idFor(name, currency));
                double before = bankOpt.map(BankModel::getBalance).orElse(0.0);
                BankPreTransactionEvent pre = new BankPreTransactionEvent(name, null, BigDecimal.valueOf(amount), TransactionType.BANK_DEPOSIT);
                if (!EventDispatcher.fireSyncAndAllow(plugin, pre)) return;
                bankRepo.save(BankModel.create(name, currency, com.skyblockexp.ezeconomy.util.DecimalMath.add(before, amount)));
                putCached(bankBalanceCacheKey(name, currency), com.skyblockexp.ezeconomy.util.DecimalMath.add(before, amount));
                EventDispatcher.fireSync(plugin, new BankPostTransactionEvent(name, null, BigDecimal.valueOf(amount), TransactionType.BANK_DEPOSIT, true, BigDecimal.valueOf(before), BigDecimal.valueOf(com.skyblockexp.ezeconomy.util.DecimalMath.add(before, amount))));
            } catch (StorageException e) {
                plugin.getLogger().severe("SQLite depositBank failed: " + e.getMessage());
            }
        }
    }

    @Override
    public EconomyMutationResult depositBankAndGetBalance(String name, String currency, double amount) {
        return BankEventGuard.apply(plugin, name, amount, com.skyblockexp.ezeconomy.api.events.TransactionType.BANK_DEPOSIT,
                () -> depositBankUnchecked(name, currency, amount));
    }

    private EconomyMutationResult depositBankUnchecked(String name, String currency, double amount) {
        com.skyblockexp.ezeconomy.lock.LockManager lm = plugin.getLockManager();
        UUID bankId = UUID.nameUUIDFromBytes(name.getBytes());
        String cacheKey = bankBalanceCacheKey(name, currency);
        if (lm != null) {
            String token = null;
            try {
                token = lm.acquire(bankId, plugin.getLockTtlMs(), plugin.getLockRetryMs(), plugin.getLockMaxAttempts());
                if (token != null) {
                    java.util.Optional<BankModel> bankOpt = bankRepo.find(BankModel.idFor(name, currency));
                    if (!bankOpt.isPresent()) return EconomyMutationResult.failure(0.0, "Bank does not exist");
                    double updated = com.skyblockexp.ezeconomy.util.DecimalMath.add(bankOpt.get().getBalance(), amount);
                    bankRepo.save(BankModel.create(name, currency, updated));
                    putCached(cacheKey, updated);
                    return EconomyMutationResult.success(updated);
                }
            } catch (Exception e) {
                plugin.getLogger().severe("SQLite depositBankAndGetBalance failed: " + e.getMessage());
                return EconomyMutationResult.failure(0.0, "Storage failure");
            } finally {
                if (token != null) lm.release(bankId, token);
            }
        }
        synchronized (lock) {
            try {
                java.util.Optional<BankModel> bankOpt = bankRepo.find(BankModel.idFor(name, currency));
                if (!bankOpt.isPresent()) return EconomyMutationResult.failure(0.0, "Bank does not exist");
                double updated = com.skyblockexp.ezeconomy.util.DecimalMath.add(bankOpt.get().getBalance(), amount);
                bankRepo.save(BankModel.create(name, currency, updated));
                putCached(cacheKey, updated);
                return EconomyMutationResult.success(updated);
            } catch (Exception e) {
                plugin.getLogger().severe("SQLite depositBankAndGetBalance failed: " + e.getMessage());
                return EconomyMutationResult.failure(0.0, "Storage failure");
            }
        }
    }

    @Override
    public EconomyMutationResult withdrawBankAndGetBalance(String name, String currency, double amount) {
        return BankEventGuard.apply(plugin, name, amount, com.skyblockexp.ezeconomy.api.events.TransactionType.BANK_WITHDRAW,
                () -> withdrawBankUnchecked(name, currency, amount));
    }

    private EconomyMutationResult withdrawBankUnchecked(String name, String currency, double amount) {
        com.skyblockexp.ezeconomy.lock.LockManager lm = plugin.getLockManager();
        UUID bankId = UUID.nameUUIDFromBytes(name.getBytes());
        String cacheKey = bankBalanceCacheKey(name, currency);
        if (lm != null) {
            String token = null;
            try {
                token = lm.acquire(bankId, plugin.getLockTtlMs(), plugin.getLockRetryMs(), plugin.getLockMaxAttempts());
                if (token != null) {
                    java.util.Optional<BankModel> bankOpt = bankRepo.find(BankModel.idFor(name, currency));
                    if (!bankOpt.isPresent()) return EconomyMutationResult.failure(0.0, "Bank does not exist");
                    double current = bankOpt.get().getBalance();
                    if (current < amount) return EconomyMutationResult.failure(current, "Insufficient funds");
                    double updated = com.skyblockexp.ezeconomy.util.DecimalMath.subtract(current, amount);
                    bankRepo.save(BankModel.create(name, currency, updated));
                    putCached(cacheKey, updated);
                    return EconomyMutationResult.success(updated);
                }
            } catch (Exception e) {
                plugin.getLogger().severe("SQLite withdrawBankAndGetBalance failed: " + e.getMessage());
                return EconomyMutationResult.failure(0.0, "Storage failure");
            } finally {
                if (token != null) lm.release(bankId, token);
            }
        }
        synchronized (lock) {
            try {
                java.util.Optional<BankModel> bankOpt = bankRepo.find(BankModel.idFor(name, currency));
                if (!bankOpt.isPresent()) return EconomyMutationResult.failure(0.0, "Bank does not exist");
                double current = bankOpt.get().getBalance();
                if (current < amount) return EconomyMutationResult.failure(current, "Insufficient funds");
                double updated = com.skyblockexp.ezeconomy.util.DecimalMath.subtract(current, amount);
                bankRepo.save(BankModel.create(name, currency, updated));
                putCached(cacheKey, updated);
                return EconomyMutationResult.success(updated);
            } catch (Exception e) {
                plugin.getLogger().severe("SQLite withdrawBankAndGetBalance failed: " + e.getMessage());
                return EconomyMutationResult.failure(0.0, "Storage failure");
            }
        }
    }

    @Override
    public Set<String> getBanks() {
        synchronized (lock) {
            try {
                return bankRepo.query(BankModel.queryBuilder().build()).stream()
                    .map(BankModel::getName).collect(java.util.stream.Collectors.toSet());
            } catch (StorageException e) {
                plugin.getLogger().severe("SQLite getBanks failed: " + e.getMessage());
                return new HashSet<>();
            }
        }
    }

    @Override
    public boolean isBankOwner(String name, UUID uuid) {
        com.skyblockexp.ezeconomy.lock.LockManager lm = plugin.getLockManager();
        UUID bankId = UUID.nameUUIDFromBytes(name.getBytes());
        if (lm != null) {
            String token = null;
            try {
                token = lm.acquire(bankId, plugin.getLockTtlMs(), plugin.getLockRetryMs(), plugin.getLockMaxAttempts());
                if (token != null) {
                    try {
                        return bankMemberRepo.find(BankMemberModel.idFor(name, uuid)).map(BankMemberModel::isOwner).orElse(false);
                    } catch (StorageException e) {}
                    return false;
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                if (token != null) lm.release(bankId, token);
            }
        }
        synchronized (lock) {
            try {
                return bankMemberRepo.find(BankMemberModel.idFor(name, uuid)).map(BankMemberModel::isOwner).orElse(false);
            } catch (StorageException e) {}
            return false;
        }
    }

    @Override
    public boolean isBankMember(String name, UUID uuid) {
        com.skyblockexp.ezeconomy.lock.LockManager lm = plugin.getLockManager();
        UUID bankId = UUID.nameUUIDFromBytes(name.getBytes());
        if (lm != null) {
            String token = null;
            try {
                token = lm.acquire(bankId, plugin.getLockTtlMs(), plugin.getLockRetryMs(), plugin.getLockMaxAttempts());
                if (token != null) {
                    try {
                        return bankMemberRepo.exists(BankMemberModel.idFor(name, uuid));
                    } catch (StorageException e) {}
                    return false;
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                if (token != null) lm.release(bankId, token);
            }
        }
        synchronized (lock) {
            try {
                return bankMemberRepo.exists(BankMemberModel.idFor(name, uuid));
            } catch (StorageException e) {}
            return false;
        }
    }

    @Override
    public boolean addBankMember(String name, UUID uuid) {
        com.skyblockexp.ezeconomy.lock.LockManager lm = plugin.getLockManager();
        UUID bankId = UUID.nameUUIDFromBytes(name.getBytes());
        if (lm != null) {
            String token = null;
            try {
                token = lm.acquire(bankId, plugin.getLockTtlMs(), plugin.getLockRetryMs(), plugin.getLockMaxAttempts());
                if (token != null) {
                    if (isBankMember(name, uuid)) return false;
                    try {
                        bankMemberRepo.save(BankMemberModel.create(name, uuid, false));
                        return true;
                    } catch (StorageException e) { return false; }
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                if (token != null) lm.release(bankId, token);
            }
        }
        synchronized (lock) {
            if (isBankMember(name, uuid)) return false;
            try {
                bankMemberRepo.save(BankMemberModel.create(name, uuid, false));
                return true;
            } catch (StorageException e) { return false; }
        }
    }

    @Override
    public boolean removeBankMember(String name, UUID uuid) {
        com.skyblockexp.ezeconomy.lock.LockManager lm = plugin.getLockManager();
        UUID bankId = UUID.nameUUIDFromBytes(name.getBytes());
        if (lm != null) {
            String token = null;
            try {
                token = lm.acquire(bankId, plugin.getLockTtlMs(), plugin.getLockRetryMs(), plugin.getLockMaxAttempts());
                if (token != null) {
                    try {
                        boolean existed = bankMemberRepo.exists(BankMemberModel.idFor(name, uuid));
                        bankMemberRepo.delete(BankMemberModel.idFor(name, uuid));
                        return existed;
                    } catch (StorageException e) { return false; }
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                if (token != null) lm.release(bankId, token);
            }
        }
        synchronized (lock) {
            try {
                boolean existed = bankMemberRepo.exists(BankMemberModel.idFor(name, uuid));
                bankMemberRepo.delete(BankMemberModel.idFor(name, uuid));
                return existed;
            } catch (StorageException e) { return false; }
        }
    }

    @Override
    public Set<UUID> getBankMembers(String name) {
        Set<UUID> set = new HashSet<>();
        synchronized (lock) {
            try {
                // Navigate via the BankModel.members() relationship: creates a lookup
                // instance with the bank name set to drive the HasMany query.
                BankModel nameLookup = BankModel.create(name, "", 0.0);
                nameLookup.members(bankMemberRepo).get()
                    .forEach(m -> { try { set.add(UUID.fromString(m.getMemberUuid())); } catch (IllegalArgumentException ignored) {} });
            } catch (StorageException e) {
                plugin.getLogger().severe("SQLite getBankMembers failed: " + e.getMessage());
            }
        }
        return set;
    }

    @Override
    public void logTransaction(com.skyblockexp.ezeconomy.api.storage.models.Transaction tx) {
        synchronized (lock) {
            try {
                transactionRepo.save(TransactionModel.fromTransaction(tx));
            } catch (StorageException e) {
                plugin.getLogger().severe("SQLite logTransaction failed: " + e.getMessage());
            }
        }
    }

    @Override
    public void insertPendingNotification(UUID targetUuid, String message) {
        synchronized (lock) {
            try {
                if (connection == null || connection.isClosed()) return;
                try (PreparedStatement stmt = connection.prepareStatement(
                        "INSERT INTO ezeconomy_pending_notifications (uuid, message) VALUES (?, ?)")) {
                    stmt.setString(1, targetUuid.toString());
                    stmt.setString(2, message);
                    stmt.executeUpdate();
                }
            } catch (Exception e) {
                plugin.getLogger().warning("SQLite insertPendingNotification failed: " + e.getMessage());
            }
        }
    }

    @Override
    public java.util.List<String> pollPendingNotifications(UUID targetUuid) {
        java.util.List<String> messages = new java.util.ArrayList<>();
        synchronized (lock) {
            try {
                if (connection == null || connection.isClosed()) return messages;
                try (PreparedStatement stmt = connection.prepareStatement(
                        "SELECT id, message FROM ezeconomy_pending_notifications WHERE uuid = ? ORDER BY created_at ASC")) {
                    stmt.setString(1, targetUuid.toString());
                    try (ResultSet rs = stmt.executeQuery()) {
                        java.util.List<Long> ids = new java.util.ArrayList<>();
                        while (rs.next()) {
                            ids.add(rs.getLong("id"));
                            messages.add(rs.getString("message"));
                        }
                        for (Long id : ids) {
                            try (PreparedStatement del = connection.prepareStatement(
                                    "DELETE FROM ezeconomy_pending_notifications WHERE id = ?")) {
                                del.setLong(1, id);
                                del.executeUpdate();
                            }
                        }
                    }
                }
            } catch (Exception e) {
                plugin.getLogger().warning("SQLite pollPendingNotifications failed: " + e.getMessage());
            }
        }
        return messages;
    }

    @Override
    public void cleanupOldNotifications(long olderThanMs) {
        synchronized (lock) {
            try {
                if (connection == null || connection.isClosed()) return;
                long cutoff = (System.currentTimeMillis() - olderThanMs) / 1000;
                try (PreparedStatement stmt = connection.prepareStatement(
                        "DELETE FROM ezeconomy_pending_notifications WHERE created_at < ?")) {
                    stmt.setLong(1, cutoff);
                    stmt.executeUpdate();
                }
            } catch (Exception e) {
                plugin.getLogger().warning("SQLite cleanupOldNotifications failed: " + e.getMessage());
            }
        }
    }

    public java.util.Set<String> previewOrphanedPlayers() {
        java.util.Set<String> orphaned = new java.util.HashSet<>();
        synchronized (lock) {
            try {
                java.util.List<BalanceModel> all = balanceRepo.query(BalanceModel.queryBuilder().build());
                java.util.Set<String> seen = new java.util.HashSet<>();
                for (BalanceModel bm : all) {
                    String uuidStr = bm.getUuid();
                    if (!seen.add(uuidStr)) continue;
                    try {
                        UUID uuid = UUID.fromString(uuidStr);
                        org.bukkit.OfflinePlayer player = org.bukkit.Bukkit.getOfflinePlayer(uuid);
                        if (player == null || player.getName() == null) {
                            orphaned.add(uuidStr);
                        }
                    } catch (IllegalArgumentException ignored) {}
                }
            } catch (StorageException e) {
                plugin.getLogger().severe("SQLite previewOrphanedPlayers failed: " + e.getMessage());
            }
        }
        return orphaned;
    }
}

