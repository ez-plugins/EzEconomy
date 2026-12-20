package com.skyblockexp.ezeconomy.core;

import com.skyblockexp.ezeconomy.api.storage.EconomyMutationResult;
import com.skyblockexp.ezeconomy.api.storage.StorageProvider;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.OfflinePlayer;
import com.skyblockexp.ezeconomy.util.MessageUtils;

/**
 * Vault Economy implementation for EzEconomy.
 */
public class VaultEconomyImpl implements Economy {
    /** Stable, English Vault-facing error messages. Localization happens in the command layer. */
    public static final String BANK_DOES_NOT_EXIST = "Bank does not exist";
    public static final String INSUFFICIENT_FUNDS = "Insufficient funds";
    private static final Map<String, String> MESSAGE_KEYS = Map.ofEntries(
            Map.entry("Storage unavailable", "storage_unavailable"),
            Map.entry(INSUFFICIENT_FUNDS, "not_enough_money"),
            Map.entry("Deposit failed", "vault_deposit_failed"),
            Map.entry("Bank already exists", "vault_bank_already_exists"),
            Map.entry("Unable to create bank", "vault_bank_create_failed"),
            Map.entry(BANK_DOES_NOT_EXIST, "bank_not_found"),
            Map.entry("Unable to delete bank", "vault_bank_delete_failed"),
            Map.entry("Not a bank owner", "vault_not_bank_owner"),
            Map.entry("Not a bank member", "vault_not_bank_member"),
            Map.entry("Bank support not implemented", "vault_bank_support_not_implemented"));

    /**
     * Returns the customizable message key for one of the stable English Vault errors,
     * or {@code null} if the text is not a known error.
     */
    public static String messageKeyFor(String englishError) {
        if (englishError == null) return null;
        for (Map.Entry<String, String> entry : MESSAGE_KEYS.entrySet()) {
            if (englishError.startsWith(entry.getKey())) return entry.getValue();
        }
        return null;
    }
    private final EzEconomyPlugin plugin;
    private final boolean fastVaultMutationsEnabled;
    private final long fastVaultMutationShutdownTimeoutMs;
    private final Map<String, Object> fastBalanceLocks = new ConcurrentHashMap<>();
    private final Map<String, PendingPlayerBalanceWrite> pendingPlayerWrites = new ConcurrentHashMap<>();
    private final Object fastMutationExecutorLock = new Object();
    private volatile ExecutorService fastMutationExecutor;

    public VaultEconomyImpl(EzEconomyPlugin plugin) {
        this.plugin = plugin;
        FileConfiguration config = getConfigSafely();
        this.fastVaultMutationsEnabled = isFastVaultMutationConfigEnabled(config);
        this.fastVaultMutationShutdownTimeoutMs = config == null
                ? 15000L
                : config.getLong("performance.fast-vault-mutations.shutdown-flush-timeout-ms", 15000L);
    }

    // ----------------------------------------------------------------------
    // Economy metadata
    // ----------------------------------------------------------------------

    @Override
    public boolean hasAccount(OfflinePlayer player) {
        StorageProvider storage = getStorageProvider();
        if (storage == null) {
            warnStorage("checking account for", player.getName());
            return false;
        }
        try {
            storage.getBalance(player.getUniqueId(), plugin.getDefaultCurrency());
            return true;
        } catch (Exception ex) {
            plugin.getLogger().warning("Exception when checking account for " + player.getName() + ": " + ex.getMessage());
            return false;
        }
    }

    @Override
    public boolean hasAccount(String playerName, String worldName) {
        return hasAccount(playerName);
    }

    public Object getStorage() {
        return plugin.getStorage();
    }

    @Override
    public boolean hasAccount(OfflinePlayer player, String worldName) {
        return hasAccount(player);
    }

    @Override
    public boolean isEnabled() {
        return plugin.isEnabled();
    }

    @Override
    public String getName() {
        return "EzEconomy";
    }

    @Override
    public boolean hasBankSupport() {
        boolean bankingEnabled = plugin.getConfig().getBoolean("banking.enabled", true);
        return bankingEnabled && getStorageProvider() != null;
    }

    @Override
    public int fractionalDigits() {
        return 2;
    }

    @Override
    public String format(double amount) {
        return plugin.getCurrencyFormatter().format(amount);
    }

    @Override
    public String currencyNamePlural() {
        return localized("vault_currency_plural", "Dollars", null);
    }

    @Override
    public String currencyNameSingular() {
        return localized("vault_currency_singular", "Dollar", null);
    }

    @Override
    public boolean hasAccount(String playerName) {
        return true;
    }

    @Override
    public double getBalance(String playerName) {
        return getBalance(plugin.getServer().getOfflinePlayer(playerName));
    }

    @Override
    public double getBalance(OfflinePlayer player) {
        StorageProvider storage = getStorageProvider();
        if (storage == null) {
            warnStorage("reading balance of", player.getName());
            return 0.0;
        }
        return currentBalance(storage, player.getUniqueId(), plugin.getDefaultCurrency());
    }

    // ----------------------------------------------------------------------
    // Player funds
    // ----------------------------------------------------------------------

    @Override
    public boolean has(String playerName, double amount) {
        return has(plugin.getServer().getOfflinePlayer(playerName), amount);
    }

    @Override
    public boolean has(OfflinePlayer player, double amount) {
        StorageProvider storage = getStorageProvider();
        if (storage == null) {
            warnStorage("checking funds for", player.getName());
            return false;
        }
        try {
            return currentBalance(storage, player.getUniqueId(), plugin.getDefaultCurrency()) >= amount;
        } catch (Exception ex) {
            plugin.getLogger().warning("Exception when checking funds for " + player.getName() + ": " + ex.getMessage());
            return false;
        }
    }

    @Override
    public EconomyResponse withdrawPlayer(String playerName, double amount) {
        OfflinePlayer player = plugin.getServer().getOfflinePlayer(playerName);
        return withdrawPlayer(player, amount);
    }

    @Override
    public EconomyResponse withdrawPlayer(OfflinePlayer player, double amount) {
        return withdrawPlayer(player, amount, plugin.getDefaultCurrency());
    }

    public EconomyResponse withdrawPlayer(OfflinePlayer player, double amount, String currency) {
        EconomyResponse response = withdrawPlayerInternal(player, amount, currency);
        recordLedger(player, currency, -amount, response);
        return response;
    }

    public EconomyResponse depositPlayer(OfflinePlayer player, double amount, String currency) {
        EconomyResponse response = depositPlayerInternal(player, amount, currency);
        recordLedger(player, currency, amount, response);
        return response;
    }

    /** Logs a successful change made through Vault (shops, jobs, quests, ...) as SHOP in the ledger. */
    private void recordLedger(OfflinePlayer player, String currency, double signedAmount, EconomyResponse response) {
        if (response == null || !response.transactionSuccess()) return;
        if (com.skyblockexp.ezeconomy.service.ledger.LedgerContext.isSuppressed()) return;
        try {
            plugin.getLedgerService().record(player.getUniqueId(), currency, BigDecimal.valueOf(signedAmount),
                    BigDecimal.valueOf(response.balance), com.skyblockexp.ezeconomy.api.ledger.LedgerCategory.SHOP,
                    plugin.resolveCallingPlugin());
        } catch (RuntimeException ignored) {
            // The ledger must never make a Vault call fail.
        }
    }

    private EconomyResponse withdrawPlayerInternal(OfflinePlayer player, double amount, String currency) {
        if (!isValidAmount(amount)) {
            return failure("Invalid amount");
        }
        StorageProvider storage = getStorageProvider();
        if (storage == null) {
            return failure("Storage unavailable");
        }
        UUID uuid = player.getUniqueId();
        if (canUseFastVaultMutations(storage)) {
            EconomyMutationResult result = mutateFastPlayerBalance(storage, uuid, currency, amount, true);
            boolean success = result.isSuccess();
            double balance = result.getBalance();
            return success
                    ? new EconomyResponse(amount, balance, EconomyResponse.ResponseType.SUCCESS, null)
                    : failure(INSUFFICIENT_FUNDS, balance);
        }
        EconomyMutationResult result = storage.withdrawAndGetBalance(uuid, currency, amount);
        boolean success = result.isSuccess();
        double balance = result.getBalance();
        return success
                ? new EconomyResponse(amount, balance, EconomyResponse.ResponseType.SUCCESS, null)
                : failure(INSUFFICIENT_FUNDS, balance);
    }

    @Override
    public EconomyResponse depositPlayer(String playerName, double amount) {
        OfflinePlayer player = plugin.getServer().getOfflinePlayer(playerName);
        return depositPlayer(player, amount);
    }

    @Override
    public EconomyResponse depositPlayer(OfflinePlayer player, double amount) {
        return depositPlayer(player, amount, plugin.getDefaultCurrency());
    }

    private EconomyResponse depositPlayerInternal(OfflinePlayer player, double amount, String currency) {
        if (!isValidAmount(amount)) {
            return failure("Invalid amount");
        }
        StorageProvider storage = getStorageProvider();
        if (storage == null) {
            return failure("Storage unavailable");
        }
        if (canUseFastVaultMutations(storage)) {
            EconomyMutationResult result = mutateFastPlayerBalance(storage, player.getUniqueId(), currency, amount, false);
            double balance = result.getBalance();
            return result.isSuccess()
                    ? new EconomyResponse(amount, balance, EconomyResponse.ResponseType.SUCCESS, null)
                    : failure("Deposit failed", balance);
        }
        EconomyMutationResult result = storage.depositAndGetBalance(player.getUniqueId(), currency, amount);
        boolean success = result.isSuccess();
        double balance = result.getBalance();
        return success
                ? new EconomyResponse(amount, balance, EconomyResponse.ResponseType.SUCCESS, null)
                : failure("Deposit failed", balance);
    }

    // --- Bank methods ---
    @Override
    public EconomyResponse createBank(String name, String player) {
        OfflinePlayer owner = plugin.getServer().getOfflinePlayer(player);
        return createBank(name, owner);
    }

    @Override
    public EconomyResponse createBank(String name, OfflinePlayer player) {
        boolean bankingEnabled = plugin.getConfig().getBoolean("banking.enabled", true);
        if (!bankingEnabled) return notSupported();
        StorageProvider storage = getStorageProvider();
        if (storage == null) {
            return notSupported();
        }
        if (storage.bankExists(name)) {
            return failure("Bank already exists", storage.getBankBalance(name), name);
        }
        boolean created = storage.createBank(name, player.getUniqueId());
        if (!created) {
            return failure("Unable to create bank");
        }
        return new EconomyResponse(0, 0, EconomyResponse.ResponseType.SUCCESS, null);
    }

    @Override
    public EconomyResponse deleteBank(String name) {
        boolean bankingEnabled = plugin.getConfig().getBoolean("banking.enabled", true);
        if (!bankingEnabled) return notSupported();
        StorageProvider storage = getStorageProvider();
        if (storage == null) {
            return notSupported();
        }
        if (!storage.bankExists(name)) {
            return failure(BANK_DOES_NOT_EXIST, 0, name);
        }
        boolean deleted = storage.deleteBank(name);
        if (!deleted) {
            return failure("Unable to delete bank");
        }
        return new EconomyResponse(0, 0, EconomyResponse.ResponseType.SUCCESS, null);
    }

    @Override
    public EconomyResponse bankBalance(String name) {
        boolean bankingEnabled = plugin.getConfig().getBoolean("banking.enabled", true);
        if (!bankingEnabled) return notSupported();
        StorageProvider storage = getStorageProvider();
        if (storage == null) {
            return notSupported();
        }
        if (!storage.bankExists(name)) {
            return failure(BANK_DOES_NOT_EXIST, 0, name);
        }
        double balance = storage.getBankBalance(name, plugin.getDefaultCurrency());
        return new EconomyResponse(balance, balance, EconomyResponse.ResponseType.SUCCESS, null);
    }

    @Override
    public EconomyResponse bankHas(String name, double amount) {
        boolean bankingEnabled = plugin.getConfig().getBoolean("banking.enabled", true);
        if (!bankingEnabled) return notSupported();
        StorageProvider storage = getStorageProvider();
        if (storage == null) {
            return notSupported();
        }
        if (!storage.bankExists(name)) {
            return failure(BANK_DOES_NOT_EXIST, 0, name);
        }
        String currency = plugin.getDefaultCurrency();
        double balance = storage.getBankBalance(name, currency);
        if (balance < amount) {
            return failure(INSUFFICIENT_FUNDS, balance);
        }
        return new EconomyResponse(amount, balance, EconomyResponse.ResponseType.SUCCESS, null);
    }

    @Override
    public EconomyResponse bankWithdraw(String name, double amount) {
        if (!isValidAmount(amount)) {
            return failure("Invalid amount");
        }
        boolean bankingEnabled = plugin.getConfig().getBoolean("banking.enabled", true);
        if (!bankingEnabled) return notSupported();
        StorageProvider storage = getStorageProvider();
        if (storage == null) {
            return notSupported();
        }
        String currency = plugin.getDefaultCurrency();
        EconomyMutationResult result = storage.withdrawBankAndGetBalance(name, currency, amount);
        boolean success = result.isSuccess();
        double balance = result.getBalance();
        if (!success && "Bank does not exist".equalsIgnoreCase(result.getFailureReason())) {
            return failure(BANK_DOES_NOT_EXIST, 0, name);
        }
        if (!success) {
            return failure(INSUFFICIENT_FUNDS, balance);
        }
        return new EconomyResponse(amount, balance, EconomyResponse.ResponseType.SUCCESS, null);
    }

    @Override
    public EconomyResponse bankDeposit(String name, double amount) {
        if (!isValidAmount(amount)) {
            return failure("Invalid amount");
        }
        boolean bankingEnabled = plugin.getConfig().getBoolean("banking.enabled", true);
        if (!bankingEnabled) return notSupported();
        StorageProvider storage = getStorageProvider();
        if (storage == null) {
            return notSupported();
        }
        String currency = plugin.getDefaultCurrency();
        EconomyMutationResult result = storage.depositBankAndGetBalance(name, currency, amount);
        if (!result.isSuccess() && "Bank does not exist".equalsIgnoreCase(result.getFailureReason())) {
            return failure(BANK_DOES_NOT_EXIST, 0, name);
        }
        double balance = result.getBalance();
        if (!result.isSuccess()) {
            return failure("Deposit failed", balance);
        }
        return new EconomyResponse(amount, balance, EconomyResponse.ResponseType.SUCCESS, null);
    }

    @Override
    public EconomyResponse isBankOwner(String name, String player) {
        OfflinePlayer owner = plugin.getServer().getOfflinePlayer(player);
        return isBankOwner(name, owner);
    }

    @Override
    public EconomyResponse isBankOwner(String name, OfflinePlayer player) {
        boolean bankingEnabled = plugin.getConfig().getBoolean("banking.enabled", true);
        if (!bankingEnabled) return notSupported();
        StorageProvider storage = getStorageProvider();
        if (storage == null) {
            return notSupported();
        }
        if (!storage.bankExists(name)) {
            return failure(BANK_DOES_NOT_EXIST, 0, name);
        }
        double balance = storage.getBankBalance(name, plugin.getDefaultCurrency());
        if (!storage.isBankOwner(name, player.getUniqueId())) {
            return failure("Not a bank owner", balance);
        }
        return new EconomyResponse(0, balance, EconomyResponse.ResponseType.SUCCESS, null);
    }

    @Override
    public EconomyResponse isBankMember(String name, String player) {
        OfflinePlayer member = plugin.getServer().getOfflinePlayer(player);
        return isBankMember(name, member);
    }

    @Override
    public EconomyResponse isBankMember(String name, OfflinePlayer player) {
        boolean bankingEnabled = plugin.getConfig().getBoolean("banking.enabled", true);
        if (!bankingEnabled) return notSupported();
        StorageProvider storage = getStorageProvider();
        if (storage == null) {
            return notSupported();
        }
        if (!storage.bankExists(name)) {
            return failure(BANK_DOES_NOT_EXIST, 0, name);
        }
        double balance = storage.getBankBalance(name, plugin.getDefaultCurrency());
        if (!storage.isBankMember(name, player.getUniqueId())) {
            return failure("Not a bank member", balance);
        }
        return new EconomyResponse(0, balance, EconomyResponse.ResponseType.SUCCESS, null);
    }

    @Override
    public List<String> getBanks() {
        boolean bankingEnabled = plugin.getConfig().getBoolean("banking.enabled", true);
        if (!bankingEnabled) return Collections.emptyList();
        StorageProvider storage = getStorageProvider();
        if (storage == null) return Collections.emptyList();
        return new ArrayList<>(storage.getBanks());
    }

    private EconomyResponse notSupported() {
        return new EconomyResponse(0, 0, EconomyResponse.ResponseType.NOT_IMPLEMENTED,
                errorText("Bank support not implemented", null));
    }

    private EconomyResponse failure(String message) {
        return failure(message, 0, null);
    }

    private EconomyResponse failure(String message, double balance) {
        return failure(message, balance, null);
    }

    private EconomyResponse failure(String message, double balance, String bankName) {
        return new EconomyResponse(0, balance, EconomyResponse.ResponseType.FAILURE, errorText(message, bankName));
    }

    /**
     * Vault error text: stable English by default so other plugins can rely on it. When
     * {@code vault.localized-errors} is true, the customizable message from the language files is used.
     */
    private String errorText(String english, String bankName) {
        FileConfiguration config = plugin.getConfig();
        if (config == null || !config.getBoolean("vault.localized-errors", false)) {
            return english;
        }
        String key = messageKeyFor(english);
        if (key == null) return english;
        return localized(key, english, bankName == null ? null : Map.of("name", bankName));
    }

    private String localized(String key, String fallback, Map<String, String> placeholders) {
        if (plugin.getMessageProvider() == null) return fallback;
        return placeholders == null ? MessageUtils.format(plugin, key) : MessageUtils.format(plugin, key, placeholders);
    }

    private StorageProvider getStorageProvider() {
        Object storage = getStorage();
        return (storage instanceof StorageProvider provider) ? provider : null;
    }

    private void warnStorage(String action, String target) {
        plugin.getLogger().warning("Storage unavailable when " + action + " " + target);
    }

    private boolean canUseFastVaultMutations(StorageProvider storage) {
        // With pay.use_vault, player payments go through here. They must be in storage when they
        // complete, and a failed write must reach the caller so it can refund, so the fast path is off.
        return storage != null && fastVaultMutationsEnabled && plugin.getLockManager() == null
                && !plugin.getConfig().getBoolean("pay.use_vault", false);
    }

    private FileConfiguration getConfigSafely() {
        try {
            return plugin.getConfig();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private boolean isFastVaultMutationConfigEnabled(FileConfiguration config) {
        if (config == null) {
            return false;
        }
        if (!config.getBoolean("performance.fast-vault-mutations.enabled", true)) {
            return false;
        }
        if (!config.getBoolean("performance.balance-cache.enabled", true)) {
            return false;
        }
        String strategy = config.getString("caching-strategy", config.getString("locking-strategy", "LOCAL"));
        return strategy == null || "LOCAL".equalsIgnoreCase(strategy.trim());
    }

    /** The stored balance plus any Vault change that has not been written yet. */
    private double currentBalance(StorageProvider storage, UUID uuid, String currency) {
        String key = balanceKey(uuid, currency);
        synchronized (getFastBalanceLock(key)) {
            return balanceWithPending(storage, uuid, currency, pendingPlayerWrites.get(key)).doubleValue();
        }
    }

    private static BigDecimal balanceWithPending(StorageProvider storage, UUID uuid, String currency,
                                                 PendingPlayerBalanceWrite pending) {
        BigDecimal stored = BigDecimal.valueOf(storage.getBalance(uuid, currency));
        return pending == null ? stored : stored.add(pending.delta);
    }

    /**
     * Records a change to be written asynchronously. Only the change is kept, never a balance, so it
     * adds to whatever commands and other plugins have written to storage in the meantime.
     */
    /** Vault callers are other plugins; a negative or NaN amount would reverse or corrupt a balance. */
    private static boolean isValidAmount(double amount) {
        return amount >= 0 && !Double.isInfinite(amount);
    }

    private EconomyMutationResult mutateFastPlayerBalance(StorageProvider storage, UUID uuid, String currency, double amount, boolean withdraw) {
        String key = balanceKey(uuid, currency);
        synchronized (getFastBalanceLock(key)) {
            PendingPlayerBalanceWrite pending = pendingPlayerWrites.get(key);
            BigDecimal current = balanceWithPending(storage, uuid, currency, pending);
            BigDecimal change = BigDecimal.valueOf(amount);
            if (withdraw && current.compareTo(change) < 0) {
                return EconomyMutationResult.failure(current.doubleValue(), INSUFFICIENT_FUNDS);
            }
            if (withdraw) change = change.negate();
            if (pending == null) {
                pendingPlayerWrites.put(key, new PendingPlayerBalanceWrite(storage, uuid, currency, change));
                getFastMutationExecutor().execute(() -> flushPlayerBalanceWrite(key));
            } else {
                pending.delta = pending.delta.add(change);
            }
            return EconomyMutationResult.success(current.add(change).doubleValue());
        }
    }

    private Object getFastBalanceLock(String key) {
        return fastBalanceLocks.computeIfAbsent(key, ignored -> new Object());
    }

    private String balanceKey(UUID uuid, String currency) {
        return uuid.toString() + ':' + currency;
    }

    /**
     * Writes all pending Vault changes now. Called before EzEconomy code uses storage directly, so it
     * does not act on a balance that is still missing a Vault change.
     */
    public void flushPendingWrites() {
        for (String key : pendingPlayerWrites.keySet()) {
            flushPlayerBalanceWrite(key);
        }
    }

    private void flushPlayerBalanceWrite(String key) {
        // Held during the write, so a reader never sees the change twice or not at all.
        synchronized (getFastBalanceLock(key)) {
            // Removed only after the write, so flushPendingWrites() also waits for one in progress.
            PendingPlayerBalanceWrite write = pendingPlayerWrites.get(key);
            if (write == null) {
                return;
            }
            if (write.delta.signum() == 0) {
                pendingPlayerWrites.remove(key);
                return;
            }
            try {
                EconomyMutationResult result = write.delta.signum() > 0
                        ? write.storage.depositAndGetBalance(write.uuid, write.currency, write.delta.doubleValue())
                        : write.storage.withdrawAndGetBalance(write.uuid, write.currency, write.delta.negate().doubleValue());
                if (!result.isSuccess()) {
                    logFlushFailure(write, result.getFailureReason());
                }
            } catch (Throwable t) {
                logFlushFailure(write, t.getMessage());
            }
            pendingPlayerWrites.remove(key);
        }
    }

    private void logFlushFailure(PendingPlayerBalanceWrite write, String reason) {
        plugin.getLogger().severe("[EzEconomy] Fast Vault balance flush failed, change of " + write.delta.toPlainString()
                + " " + write.currency + " for " + write.uuid + " was not saved: " + reason);
    }

    private ExecutorService getFastMutationExecutor() {
        ExecutorService executor = fastMutationExecutor;
        if (executor != null) {
            return executor;
        }
        synchronized (fastMutationExecutorLock) {
            if (fastMutationExecutor == null) {
                fastMutationExecutor = Executors.newSingleThreadExecutor(new ThreadFactory() {
                    @Override
                    public Thread newThread(Runnable runnable) {
                        Thread thread = new Thread(runnable, "EzEconomy-Vault-FastMutations");
                        thread.setDaemon(true);
                        return thread;
                    }
                });
            }
            return fastMutationExecutor;
        }
    }

    public void shutdown() {
        ExecutorService executor;
        synchronized (fastMutationExecutorLock) {
            executor = fastMutationExecutor;
            fastMutationExecutor = null;
        }
        if (executor == null) {
            return;
        }
        executor.shutdown();
        try {
            if (!executor.awaitTermination(Math.max(1L, fastVaultMutationShutdownTimeoutMs), TimeUnit.MILLISECONDS)) {
                plugin.getLogger().warning("[EzEconomy] Timed out waiting for fast Vault balance flush; forcing shutdown.");
                executor.shutdownNow();
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            executor.shutdownNow();
        }
    }

    private static final class PendingPlayerBalanceWrite {
        private final StorageProvider storage;
        private final UUID uuid;
        private final String currency;
        private BigDecimal delta; // guarded by the balance lock of this account

        private PendingPlayerBalanceWrite(StorageProvider storage, UUID uuid, String currency, BigDecimal delta) {
            this.storage = storage;
            this.uuid = uuid;
            this.currency = currency;
            this.delta = delta;
        }
    }

    // --- Account creation (no-op) ---
    @Override public boolean createPlayerAccount(String playerName) { return true; }
    @Override public boolean createPlayerAccount(OfflinePlayer player) { return true; }
    @Override public boolean createPlayerAccount(String playerName, String worldName) { return true; }
    @Override public boolean createPlayerAccount(OfflinePlayer player, String worldName) { return true; }

    // --- World support (not implemented) ---
    @Override public double getBalance(String playerName, String world) { return getBalance(playerName); }
    @Override public double getBalance(OfflinePlayer player, String world) { return getBalance(player); }
    @Override public boolean has(String playerName, String worldName, double amount) { return has(playerName, amount); }
    @Override public boolean has(OfflinePlayer player, String worldName, double amount) { return has(player, amount); }
    @Override public EconomyResponse withdrawPlayer(String playerName, String worldName, double amount) { return withdrawPlayer(playerName, amount); }
    @Override public EconomyResponse withdrawPlayer(OfflinePlayer player, String worldName, double amount) { return withdrawPlayer(player, amount); }
    @Override public EconomyResponse depositPlayer(String playerName, String worldName, double amount) { return depositPlayer(playerName, amount); }
    @Override public EconomyResponse depositPlayer(OfflinePlayer player, String worldName, double amount) { return depositPlayer(player, amount); }

    // --- Multi-currency bank helpers exposed for commands ---
    public EconomyResponse bankBalance(String name, String currency) {
        StorageProvider storage = getStorageProvider();
        if (storage == null) {
            return notSupported();
        }
        if (!storage.bankExists(name)) {
            return failure(BANK_DOES_NOT_EXIST, 0, name);
        }
        double balance = storage.getBankBalance(name, currency);
        return new EconomyResponse(balance, balance, EconomyResponse.ResponseType.SUCCESS, null);
    }

    public EconomyResponse bankDeposit(String name, String currency, double amount) {
        if (!isValidAmount(amount)) {
            return failure("Invalid amount");
        }
        StorageProvider storage = getStorageProvider();
        if (storage == null) {
            return notSupported();
        }
        EconomyMutationResult result = storage.depositBankAndGetBalance(name, currency, amount);
        if (!result.isSuccess() && "Bank does not exist".equalsIgnoreCase(result.getFailureReason())) {
            return failure(BANK_DOES_NOT_EXIST, 0, name);
        }
        double balance = result.getBalance();
        if (!result.isSuccess()) {
            return failure("Deposit failed", balance);
        }
        return new EconomyResponse(amount, balance, EconomyResponse.ResponseType.SUCCESS, null);
    }

    public EconomyResponse bankWithdraw(String name, String currency, double amount) {
        if (!isValidAmount(amount)) {
            return failure("Invalid amount");
        }
        StorageProvider storage = getStorageProvider();
        if (storage == null) {
            return notSupported();
        }
        EconomyMutationResult result = storage.withdrawBankAndGetBalance(name, currency, amount);
        boolean success = result.isSuccess();
        double balance = result.getBalance();
        if (!success && "Bank does not exist".equalsIgnoreCase(result.getFailureReason())) {
            return failure(BANK_DOES_NOT_EXIST, 0, name);
        }
        return success
                ? new EconomyResponse(amount, balance, EconomyResponse.ResponseType.SUCCESS, null)
                : failure(INSUFFICIENT_FUNDS, balance);
    }
}
