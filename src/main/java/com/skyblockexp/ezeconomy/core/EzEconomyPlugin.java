package com.skyblockexp.ezeconomy.core;

import com.skyblockexp.ezeconomy.api.storage.StorageProvider;
import com.skyblockexp.ezeconomy.compat.registry.RegistryCompat;
import com.skyblockexp.ezeconomy.manager.BankInterestManager;
import com.skyblockexp.ezeconomy.manager.CurrencyManager;
import com.skyblockexp.ezeconomy.manager.CurrencyPreferenceManager;
import com.skyblockexp.ezeconomy.manager.DailyRewardManager;
import com.skyblockexp.ezeconomy.update.SpigotUpdateChecker;
import java.io.File;
import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import net.milkbowl.vault.economy.Economy;

public class EzEconomyPlugin extends JavaPlugin {
    private static final int SPIGOT_RESOURCE_ID = 130975;
    private static final long DEFAULT_INTEREST_INTERVAL_TICKS = 72_000L;
        private static final List<String> DEFAULT_CONFIGS = List.of(
            "config-yml.yml",
            "config-mysql.yml",
            "config-sqlite.yml",
            "config-mongodb.yml",
            "languages/en.yml",
            "languages/nl.yml",
            "languages/es.yml",
            "languages/fr.yml",
            "languages/zh.yml",
            "user-gui.yml"
        );

    private StorageProvider storage;
    private boolean storageWarningLogged;
    private CurrencyPreferenceManager currencyPreferenceManager;
    private CurrencyManager currencyManager;
    private EzEconomyMetrics metrics;
    private BankInterestManager bankInterestManager;
    private DailyRewardManager dailyRewardManager;
    private MessageProvider messageProvider;
    private VaultEconomyImpl vaultEconomy;
    private FileConfiguration messagesConfig;
    private FileConfiguration userGuiConfig;
    private com.skyblockexp.ezeconomy.gui.PayFlowManager payFlowManager;
    private com.skyblockexp.ezeconomy.bootstrap.Bootstrap bootstrap;
    private com.skyblockexp.ezeconomy.lock.LockManager lockManager;
    private com.skyblockexp.ezeconomy.messaging.MessagingService messagingService;
    private static EzEconomyPlugin INSTANCE;
    // Extracted services
    private com.skyblockexp.ezeconomy.service.metrics.TransactionMetricsService transactionMetricsService;
    private com.skyblockexp.ezeconomy.service.format.CurrencyFormatter currencyFormatter;
    private com.skyblockexp.ezeconomy.service.storage.StorageConfigLoader storageConfigLoader;
    private volatile com.skyblockexp.ezeconomy.service.ledger.LedgerService ledgerService;

    

    public VaultEconomyImpl getEconomy() {
        return vaultEconomy;
    }

    @Override
    public void onEnable() {
        INSTANCE = this;
        // Silence noisy logs from the shaded Jaloquent library used by the plugin.
        // These logs spam the server during tight benchmark loops and can cause
        // excessive I/O to the console. Reduce to WARNING/SEVERE only.
        try {
            java.util.logging.Logger.getLogger("com.skyblockexp.ezeconomy.shaded.jaloquent").setLevel(java.util.logging.Level.WARNING);
            java.util.logging.Logger.getLogger("com.skyblockexp.ezeconomy.shaded.jaloquent.model.ModelRepository").setLevel(java.util.logging.Level.SEVERE);
        } catch (SecurityException ignored) {
        }
        this.bootstrap = new com.skyblockexp.ezeconomy.bootstrap.Bootstrap(this);
        try {
            if (!RegistryCompat.hasBukkitRegistry()) {
                getLogger().warning("Compatibility mode: Bukkit Registry API is unavailable; optional registry-based features are disabled.");
            }
            if (!RegistryCompat.hasPaperRegistryKeyField("COW_SOUND_VARIANT")) {
                getLogger().warning("Compatibility mode: modern Paper registry keys are unavailable; using fallback metadata paths.");
            }
            this.bootstrap.start();
            // Initialize extracted services after bootstrap so components/config/storage exist
            this.storageConfigLoader = new com.skyblockexp.ezeconomy.service.storage.StorageConfigLoader(this);
            this.currencyFormatter = new com.skyblockexp.ezeconomy.service.format.CurrencyFormatter(this);
            this.transactionMetricsService = new com.skyblockexp.ezeconomy.service.metrics.TransactionMetricsService(this);
            new SpigotUpdateChecker(this, SPIGOT_RESOURCE_ID).checkForUpdates();
            getLogger().info("EzEconomy enabled and registered as Vault provider.");
        } catch (RuntimeException ex) {
            getLogger().severe("Bootstrap failed: " + ex.getMessage());
            getServer().getPluginManager().disablePlugin(this);
        }
    }

    public EzEconomyMetrics getMetrics() {
        return metrics;
    }

    /** Held by a bulk import while it writes one batch and its history, off the main thread. */
    private final Object bulkWriteLock = new Object();

    public Object getBulkWriteLock() {
        return bulkWriteLock;
    }

    @Override
    public void onDisable() {
        // Let an import finish its batch before the history and storage close. The plugin already
        // reports itself disabled here, so no further batch starts.
        synchronized (bulkWriteLock) {
            // Nothing to do while holding it.
        }
        if (this.ledgerService != null) {
            this.ledgerService.shutdown();
            this.ledgerService = null;
        }
        if (this.bootstrap != null) {
            this.bootstrap.stop();
        } else {
            Bukkit.getServicesManager().unregister(Economy.class, vaultEconomy);
        }
        getLogger().info("EzEconomy disabled.");
        INSTANCE = null;
    }

    public MessageProvider getMessageProvider() {
        return messageProvider;
    }
    public void loadMessageProvider() {
        // Delegate runtime reload of messages to the ConfigComponent implementation.
        new com.skyblockexp.ezeconomy.bootstrap.component.ConfigComponent(this).start();
    }

    public VaultEconomyImpl getVaultEconomy() {
        return vaultEconomy;
    }
    
    public BankInterestManager getBankInterestManager() {
        return bankInterestManager;
    }

    /**
     * Returns the default currency as defined in config or "dollar" if not set.
     */
    public String getDefaultCurrency() {
        return currencyManager.getDefaultCurrency();
    }

    /**
     * Returns the CurrencyManager instance.
     */
    public com.skyblockexp.ezeconomy.manager.CurrencyManager getCurrencyManager() {
        return currencyManager;
    }

    /**
     * Returns the storage provider, logging a warning if not available.
     */
    public StorageProvider getStorageOrWarn() {
        // Callers act on storage directly, so Vault changes still waiting to be written go first.
        VaultEconomyImpl vault = vaultEconomy;
        if (vault != null) vault.flushPendingWrites();
        if (storage == null && !storageWarningLogged) {
            getLogger().warning("Storage provider is not initialized!");
            storageWarningLogged = true;
        }
        return storage;
    }

    /**
     * Returns the storage provider (may be null if not initialized).
     */
    public StorageProvider getStorage() {
        return storage;
    }

    /**
     * Returns the CurrencyPreferenceManager instance.
     */
    public CurrencyPreferenceManager getCurrencyPreferenceManager() {
        return currencyPreferenceManager;
    }

    /**
     * Retrieves transaction history for a player and currency.
     */
    public java.util.List<com.skyblockexp.ezeconomy.api.storage.models.Transaction> getTransactions(java.util.UUID uuid, String currency) {
        if (storage != null) {
            return storage.getTransactions(uuid, currency);
        }
        return java.util.Collections.emptyList();
    }

    public void setMessagesConfig(FileConfiguration messagesConfig) {
        this.messagesConfig = messagesConfig;
    }

    public void setMessageProvider(MessageProvider provider) {
        this.messageProvider = provider;
    }

    

    public void setStorage(StorageProvider provider) {
        this.storage = provider;
    }

    public void setCurrencyPreferenceManager(CurrencyPreferenceManager m) {
        this.currencyPreferenceManager = m;
    }

    public void setCurrencyManager(CurrencyManager m) {
        this.currencyManager = m;
    }

    public void setBankInterestManager(BankInterestManager m) {
        this.bankInterestManager = m;
    }

    public void setDailyRewardManager(DailyRewardManager m) {
        this.dailyRewardManager = m;
    }

    public void setPayFlowManager(com.skyblockexp.ezeconomy.gui.PayFlowManager m) {
        this.payFlowManager = m;
    }

    public com.skyblockexp.ezeconomy.gui.PayFlowManager getPayFlowManager() {
        return this.payFlowManager;
    }

    public DailyRewardManager getDailyRewardManager() {
        return this.dailyRewardManager;
    }

    public void setMetrics(EzEconomyMetrics metrics) {
        this.metrics = metrics;
    }

    public void setVaultEconomy(VaultEconomyImpl impl) {
        this.vaultEconomy = impl;
    }

    /**
     * @deprecated Economy registration is handled by the EconomyComponent during bootstrap.
     * This transitional shim delegates to the EconomyComponent to preserve test compatibility.
     */
    @Deprecated
    public void registerEconomy() {
        new com.skyblockexp.ezeconomy.bootstrap.component.EconomyComponent(this).start();
    }

    public FileConfiguration getUserGuiConfig() {
        return this.userGuiConfig == null ? YamlConfiguration.loadConfiguration(new File(getDataFolder(), "user-gui.yml")) : this.userGuiConfig;
    }

    public void setUserGuiConfig(FileConfiguration cfg) {
        this.userGuiConfig = cfg;
    }

    public com.skyblockexp.ezeconomy.lock.LockManager getLockManager() {
        return this.lockManager;
    }

    public void setLockManager(com.skyblockexp.ezeconomy.lock.LockManager m) {
        this.lockManager = m;
    }

    public com.skyblockexp.ezeconomy.messaging.MessagingService getMessagingService() {
        return this.messagingService;
    }

    public void setMessagingService(com.skyblockexp.ezeconomy.messaging.MessagingService m) {
        this.messagingService = m;
    }

    public long getLockTtlMs() {
        return getConfig().getLong("locking.ttl-ms", 5000L);
    }

    public long getLockRetryMs() {
        return getConfig().getLong("locking.retry-ms", 50L);
    }

    public int getLockMaxAttempts() {
        return getConfig().getInt("locking.max-attempts", 100);
    }

    /**
     * Returns the active plugin instance, or null if not set.
     */
    public static EzEconomyPlugin getInstance() {
        return INSTANCE;
    }

    /**
     * Accessor for the CurrencyFormatter service.
     */
    public com.skyblockexp.ezeconomy.service.format.CurrencyFormatter getCurrencyFormatter() {
        if (currencyFormatter == null) currencyFormatter = new com.skyblockexp.ezeconomy.service.format.CurrencyFormatter(this);
        return currencyFormatter;
    }

    /**
     * Per-account transaction history. Created on first use; controlled by {@code ledger.enabled}
     * and {@code ledger.max-entries-per-account} in config.yml.
     */
    public synchronized com.skyblockexp.ezeconomy.service.ledger.LedgerService getLedgerService() {
        if (ledgerService == null) {
            boolean enabled = getConfig().getBoolean("ledger.enabled", true);
            int max = getConfig().getInt("ledger.max-entries-per-account", 1000);
            java.nio.file.Path legacyDir = new java.io.File(getDataFolder(), "ledger").toPath();
            com.skyblockexp.ezeconomy.api.ledger.LedgerStore legacy =
                    new com.skyblockexp.ezeconomy.storage.ledger.FileLedgerStore(legacyDir, max);
            ledgerService = new com.skyblockexp.ezeconomy.service.ledger.DefaultLedgerService(
                    () -> resolveLedgerStore(max, legacy), legacy, legacyDir, getLogger(), enabled);
        }
        return ledgerService;
    }

    private volatile com.skyblockexp.ezeconomy.service.ledger.CallerResolver callerResolver;

    /**
     * Name of the plugin whose code is calling right now, for ledger lines of changes made through
     * Vault. {@code null} when unknown or when {@code ledger.resolve-calling-plugin} is off.
     */
    public String resolveCallingPlugin() {
        if (!getConfig().getBoolean("ledger.resolve-calling-plugin", true)) return null;
        com.skyblockexp.ezeconomy.service.ledger.CallerResolver resolver = callerResolver;
        if (resolver == null) {
            resolver = new com.skyblockexp.ezeconomy.service.ledger.CallerResolver(type -> {
                try {
                    return org.bukkit.plugin.java.JavaPlugin.getProvidingPlugin(type).getName();
                } catch (IllegalArgumentException | IllegalStateException notFromAPlugin) {
                    return null;
                }
            }, java.util.Set.of(getName(), "Vault"));
            callerResolver = resolver;
        }
        try {
            return resolver.resolve();
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private com.skyblockexp.ezeconomy.api.storage.StorageProvider ledgerStoreOwner;
    private com.skyblockexp.ezeconomy.api.ledger.LedgerStore ledgerStore;

    /**
     * The ledger lives in the configured storage provider (SQLite, MySQL, MongoDB, YML or a custom one)
     * so it shares the balances' database. Providers without a ledger of their own get the file ledger.
     * The store is created once per provider, because stores keep state such as their schema check.
     */
    private synchronized com.skyblockexp.ezeconomy.api.ledger.LedgerStore resolveLedgerStore(
            int max, com.skyblockexp.ezeconomy.api.ledger.LedgerStore fallback) {
        com.skyblockexp.ezeconomy.api.storage.StorageProvider provider = getStorage();
        if (provider == null) return fallback;
        if (provider != ledgerStoreOwner) {
            com.skyblockexp.ezeconomy.api.ledger.LedgerStore own = provider.ledgerStore(max);
            ledgerStore = own != null ? own : fallback;
            ledgerStoreOwner = provider;
        }
        return ledgerStore;
    }

    /**
     * Accessor for the TransactionMetricsService.
     */
    public com.skyblockexp.ezeconomy.service.metrics.TransactionMetricsService getTransactionMetricsService() {
        if (transactionMetricsService == null) transactionMetricsService = new com.skyblockexp.ezeconomy.service.metrics.TransactionMetricsService(this);
        return transactionMetricsService;
    }

    /**
     * Accessor for the StorageConfigLoader.
     */
    public com.skyblockexp.ezeconomy.service.storage.StorageConfigLoader getStorageConfigLoader() {
        if (storageConfigLoader == null) storageConfigLoader = new com.skyblockexp.ezeconomy.service.storage.StorageConfigLoader(this);
        return storageConfigLoader;
    }

    /**
     * Returns whether debug/verbose logging is enabled, as configured by {@code debug: true/false}
     * in {@code config.yml}.
     */
    public boolean isDebugEnabled() {
        return getConfig().getBoolean("debug", false);
    }
}
