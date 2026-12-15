package com.skyblockexp.ezeconomy.storage;

import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.math.BigDecimal;
import com.skyblockexp.ezeconomy.api.events.BankPreTransactionEvent;
import com.skyblockexp.ezeconomy.api.events.BankPostTransactionEvent;
import com.skyblockexp.ezeconomy.api.events.TransactionType;
import com.skyblockexp.ezeconomy.util.EventDispatcher;

import com.skyblockexp.ezeconomy.api.storage.StorageProvider;
import com.skyblockexp.ezeconomy.api.storage.models.Transaction;

public class YMLStorageProvider implements StorageProvider {
    private final File dataFolder;
    private final String namingScheme;
    private final EzEconomyPlugin plugin;
    private final YamlConfiguration dbConfig;
    private final Map<UUID, Object> playerLocks = new ConcurrentHashMap<>();
    private final Map<String, Object> bankLocks = new ConcurrentHashMap<>();

    public YMLStorageProvider(EzEconomyPlugin plugin, YamlConfiguration dbConfig) {
        this.plugin = plugin;
        this.dbConfig = dbConfig;
        if (dbConfig == null) throw new IllegalArgumentException("YML config is missing!");
        String folderName = dbConfig.getString("yml.data-folder", "data");
        this.dataFolder = new File(plugin.getDataFolder(), folderName);
        if (!dataFolder.exists()) {
            dataFolder.mkdirs();
        }
        this.namingScheme = dbConfig.getString("yml.per-player-file-naming", "uuid");
    }

    @Override
    public void init() throws com.skyblockexp.ezeconomy.api.storage.exceptions.StorageInitException {
        // Data folder is already created in constructor
    }

    @Override
    public void load() throws com.skyblockexp.ezeconomy.api.storage.exceptions.StorageLoadException {
        // No in-memory cache, so nothing to load
    }

    @Override
    public void save() throws com.skyblockexp.ezeconomy.api.storage.exceptions.StorageSaveException {
        // No in-memory cache, so nothing to save
    }

    private File getPlayerFile(UUID uuid) {
        OfflinePlayer player = Bukkit.getOfflinePlayer(uuid);
        String username = player.getName() != null ? player.getName() : "unknown";
        String fileName;
        switch (namingScheme) {
            case "uuid":
            default:
                fileName = uuid.toString() + ".yml";
                break;
            case "username":
                fileName = username + ".yml";
                break;
        }
        return new File(dataFolder, fileName);
    }

    private YamlConfiguration loadPlayerData(UUID uuid) {
        File file = getPlayerFile(uuid);
        if (!file.exists()) {
            try {
                file.createNewFile();
            } catch (IOException ioex) {
            }
        }
        return YamlConfiguration.loadConfiguration(file);
    }

    private Object getPlayerLock(UUID uuid) {
        return playerLocks.computeIfAbsent(uuid, key -> new Object());
    }

    private Object getBankLock(String name) {
        return bankLocks.computeIfAbsent(name, key -> new Object());
    }

    private void savePlayerData(UUID uuid, YamlConfiguration data) {
        File file = getPlayerFile(uuid);
        try {
            if (!data.isString("uuid")) {
                data.set("uuid", uuid.toString());
            }
            // Persist latest known username and displayName for faster lookups
            org.bukkit.OfflinePlayer of = org.bukkit.Bukkit.getOfflinePlayer(uuid);
            String username = of != null && of.getName() != null ? of.getName() : uuid.toString();
            data.set("name", username);
            if (of instanceof org.bukkit.entity.Player) {
                data.set("displayName", ((org.bukkit.entity.Player) of).getDisplayName());
            } else {
                data.set("displayName", username);
            }
            data.save(file);
        } catch (IOException ioex2) {
        }
    }

    @Override
    public boolean isConnected() {
        return true;
    }

    @Override
    public double getBalance(UUID uuid, String currency) {
        com.skyblockexp.ezeconomy.lock.LockManager lm = plugin.getLockManager();
        if (lm != null) {
            String token = null;
            try {
                token = lm.acquire(uuid, plugin.getConfig().getLong("redis.ttl-ms", 5000), plugin.getConfig().getLong("redis.retry-ms", 50), plugin.getConfig().getInt("redis.max-attempts", 100));
                if (token != null) {
                    YamlConfiguration pdata = loadPlayerData(uuid);
                    return pdata.getDouble("balances." + currency, 0.0);
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                if (token != null) lm.release(uuid, token);
            }
        }
        synchronized (getPlayerLock(uuid)) {
            try {
                YamlConfiguration pdata = loadPlayerData(uuid);
                return pdata.getDouble("balances." + currency, 0.0);
            } catch (Exception e) {
                System.err.println("[EzEconomy] Failed to get balance for " + uuid + " (" + currency + "): " + e.getMessage());
                return 0.0;
            }
        }
    }

    @Override
    public com.skyblockexp.ezeconomy.dto.EconomyPlayer getPlayer(UUID uuid) {
        com.skyblockexp.ezeconomy.lock.LockManager lm = plugin.getLockManager();
        if (lm != null) {
            String token = null;
            try {
                token = lm.acquire(uuid, plugin.getConfig().getLong("redis.ttl-ms", 5000), plugin.getConfig().getLong("redis.retry-ms", 50), plugin.getConfig().getInt("redis.max-attempts", 100));
                if (token != null) {
                    YamlConfiguration pdata = loadPlayerData(uuid);
                    String name = pdata.getString("name", null);
                    String display = pdata.getString("displayName", null);
                    if (name == null) {
                        org.bukkit.OfflinePlayer of = org.bukkit.Bukkit.getOfflinePlayer(uuid);
                        name = of != null && of.getName() != null ? of.getName() : uuid.toString();
                    }
                    if (display == null) display = name;
                    return new com.skyblockexp.ezeconomy.dto.EconomyPlayer(uuid, name, display);
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                if (token != null) lm.release(uuid, token);
            }
        }

        synchronized (getPlayerLock(uuid)) {
            try {
                YamlConfiguration pdata = loadPlayerData(uuid);
                String name = pdata.getString("name", null);
                String display = pdata.getString("displayName", null);
                if (name == null) {
                    org.bukkit.OfflinePlayer of = org.bukkit.Bukkit.getOfflinePlayer(uuid);
                    name = of != null && of.getName() != null ? of.getName() : uuid.toString();
                }
                if (display == null) display = name;
                return new com.skyblockexp.ezeconomy.dto.EconomyPlayer(uuid, name, display);
            } catch (Exception e) {
                return new com.skyblockexp.ezeconomy.dto.EconomyPlayer(uuid, uuid.toString(), uuid.toString());
            }
        }
    }

    @Override
    public boolean playerExists(UUID uuid) {
        com.skyblockexp.ezeconomy.lock.LockManager lm = plugin.getLockManager();
        if (lm != null) {
            String token = null;
            try {
                token = lm.acquire(uuid, plugin.getConfig().getLong("redis.ttl-ms", 5000), plugin.getConfig().getLong("redis.retry-ms", 50), plugin.getConfig().getInt("redis.max-attempts", 100));
                if (token != null) {
                    File file = getPlayerFile(uuid);
                    if (file.exists()) return true;
                    File[] files = dataFolder.listFiles((dir, name) -> name.endsWith(".yml"));
                    if (files == null) return false;
                    for (File f : files) {
                        try {
                            YamlConfiguration pdata = YamlConfiguration.loadConfiguration(f);
                            String stored = pdata.getString("uuid");
                            if (stored != null && stored.equalsIgnoreCase(uuid.toString())) return true;
                        } catch (Exception ignored) {}
                    }
                    return false;
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                if (token != null) lm.release(uuid, token);
            }
        }

        synchronized (getPlayerLock(uuid)) {
            File file = getPlayerFile(uuid);
            if (file.exists()) return true;
            // If using username naming scheme the file may be named by username.
            // Fallback: scan files for a stored 'uuid' field (costly but correct).
            File[] files = dataFolder.listFiles((dir, name) -> name.endsWith(".yml"));
            if (files == null) return false;
            for (File f : files) {
                try {
                    YamlConfiguration pdata = YamlConfiguration.loadConfiguration(f);
                    String stored = pdata.getString("uuid");
                    if (stored != null && stored.equalsIgnoreCase(uuid.toString())) return true;
                } catch (Exception ignored) {}
            }
            return false;
        }
    }

    @Override
    public void setBalance(UUID uuid, String currency, double amount) {
        com.skyblockexp.ezeconomy.lock.LockManager lm = plugin.getLockManager();
        if (lm != null) {
            String token = null;
            try {
                token = lm.acquire(uuid, plugin.getConfig().getLong("redis.ttl-ms", 5000), plugin.getConfig().getLong("redis.retry-ms", 50), plugin.getConfig().getInt("redis.max-attempts", 100));
                if (token != null) {
                    YamlConfiguration pdata = loadPlayerData(uuid);
                    pdata.set("balances." + currency, amount);
                    savePlayerData(uuid, pdata);
                    return;
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                if (token != null) lm.release(uuid, token);
            }
        }
        // write immediately to avoid races during tests and to keep behaviour
        // consistent with other storage providers
        synchronized (getPlayerLock(uuid)) {
            try {
                YamlConfiguration pdata = loadPlayerData(uuid);
                pdata.set("balances." + currency, amount);
                savePlayerData(uuid, pdata);
            } catch (Exception e) {
                System.err.println("[EzEconomy] Failed to save balance for " + uuid + " (" + currency + "): " + e.getMessage());
            }
        }
    }

    @Override
    public boolean tryWithdraw(UUID uuid, String currency, double amount) {
        com.skyblockexp.ezeconomy.lock.LockManager lm = plugin.getLockManager();
        if (lm != null) {
            String token = null;
            try {
                token = lm.acquire(uuid, plugin.getConfig().getLong("redis.ttl-ms", 5000), plugin.getConfig().getLong("redis.retry-ms", 50), plugin.getConfig().getInt("redis.max-attempts", 100));
                if (token != null) {
                    YamlConfiguration pdata = loadPlayerData(uuid);
                    double balance = pdata.getDouble("balances." + currency, 0.0);
                    if (!(balance >= amount)) {
                        return false;
                    }
                    pdata.set("balances." + currency, balance - amount);
                    savePlayerData(uuid, pdata);
                    return true;
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                if (token != null) lm.release(uuid, token);
            }
        }
        synchronized (getPlayerLock(uuid)) {
            try {
                YamlConfiguration pdata = loadPlayerData(uuid);
                double balance = pdata.getDouble("balances." + currency, 0.0);
                if (!(balance >= amount)) {
                    return false;
                }
                pdata.set("balances." + currency, balance - amount);
                savePlayerData(uuid, pdata);
                return true;
            } catch (Exception e) {
                System.err.println("[EzEconomy] Failed to withdraw balance for " + uuid + " (" + currency + "): " + e.getMessage());
                return false;
            }
        }
    }

    @Override
    public void deposit(UUID uuid, String currency, double amount) {
        com.skyblockexp.ezeconomy.lock.LockManager lm = plugin.getLockManager();
        if (lm != null) {
            String token = null;
            try {
                token = lm.acquire(uuid, plugin.getConfig().getLong("redis.ttl-ms", 5000), plugin.getConfig().getLong("redis.retry-ms", 50), plugin.getConfig().getInt("redis.max-attempts", 100));
                if (token != null) {
                    YamlConfiguration pdata = loadPlayerData(uuid);
                    double balance = pdata.getDouble("balances." + currency, 0.0);
                    pdata.set("balances." + currency, balance + amount);
                    savePlayerData(uuid, pdata);
                    return;
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                if (token != null) lm.release(uuid, token);
            }
        }
        synchronized (getPlayerLock(uuid)) {
            try {
                YamlConfiguration pdata = loadPlayerData(uuid);
                double balance = pdata.getDouble("balances." + currency, 0.0);
                pdata.set("balances." + currency, balance + amount);
                savePlayerData(uuid, pdata);
            } catch (Exception e) {
                System.err.println("[EzEconomy] Failed to deposit balance for " + uuid + " (" + currency + "): " + e.getMessage());
            }
        }
    }

    @Override
    public void shutdown() {
        // No global data to save; per-player files are saved on each setBalance
    }

    @Override
    public java.util.Map<UUID, String> getKnownPlayers() {
        java.util.Map<UUID, String> out = new java.util.HashMap<>();
        File[] files = dataFolder.listFiles((dir, name) -> name.endsWith(".yml"));
        if (files == null) return out;
        for (File file : files) {
            try {
                YamlConfiguration pdata = YamlConfiguration.loadConfiguration(file);
                StorageProvider.collectKnownPlayer(out, pdata.getString("uuid"), pdata.getString("name"));
            } catch (Exception ignored) {
                // unreadable file: skip, it is only a suggestion source
            }
        }
        return out;
    }

    @Override
    public java.util.Map<UUID, Double> getAllBalances(String currency) {
        synchronized (getBankLock("all-balances")) {
            java.util.Map<UUID, Double> map = new java.util.HashMap<>();
            File[] files = dataFolder.listFiles((dir, name) -> name.endsWith(".yml"));
            if (files == null) return map;
            for (File file : files) {
                try {
                    YamlConfiguration pdata = YamlConfiguration.loadConfiguration(file);
                    UUID uuid = null;
                    String storedUuid = pdata.getString("uuid");
                    if (storedUuid != null && !storedUuid.isBlank()) {
                        try {
                            uuid = UUID.fromString(storedUuid);
                        } catch (IllegalArgumentException ignored) {
                        }
                    }
                    if (uuid == null) {
                        String fname = file.getName();
                        String namePart = fname.replace(".yml", "");
                        try {
                            uuid = UUID.fromString(namePart);
                        } catch (IllegalArgumentException illegalArgumentEx) {
                            OfflinePlayer player = Bukkit.getOfflinePlayer(namePart);
                            if (player != null) {
                                uuid = player.getUniqueId();
                            }
                            if (uuid != null) {
                                pdata.set("uuid", uuid.toString());
                                try {
                                    pdata.save(file);
                                } catch (IOException ioEx) {
                                }
                            }
                        }
                    }
                    if (uuid == null) {
                        continue;
                    }
                    double bal = pdata.getDouble("balances." + currency, 0.0);
                    map.put(uuid, bal);
                } catch (Exception ignored) {
                }
            }
            return map;
        }
    }

    @Override
    public com.skyblockexp.ezeconomy.storage.TransferResult transfer(UUID fromUuid, UUID toUuid, String currency, double debitAmount, double creditAmount) {
        double fromBefore = getBalance(fromUuid, currency);
        double toBefore = getBalance(toUuid, currency);

        com.skyblockexp.ezeconomy.api.events.PreTransactionEvent pre = new com.skyblockexp.ezeconomy.api.events.PreTransactionEvent(fromUuid, toUuid, java.math.BigDecimal.valueOf(debitAmount), com.skyblockexp.ezeconomy.api.events.TransactionType.TRANSFER);
        EventDispatcher.fireSync(plugin, pre);
        if (pre.isCancelled()) {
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

    // --- Bank support: all data in owner's YML file ---
    // Helper: find the owner file for a bank (by scanning all YMLs)
    private File findBankOwnerFile(String bankName) {
        File[] files = dataFolder.listFiles((dir, name) -> name.endsWith(".yml"));
        if (files == null) return null;
        for (File file : files) {
            YamlConfiguration pdata = YamlConfiguration.loadConfiguration(file);
            if (pdata.isConfigurationSection("banks." + bankName)) {
                return file;
            }
        }
        return null;
    }

    private YamlConfiguration loadBankData(String bankName) {
        File file = findBankOwnerFile(bankName);
        if (file == null) return null;
        return YamlConfiguration.loadConfiguration(file);
    }

    private void saveBankData(String bankName, YamlConfiguration data) {
        File file = findBankOwnerFile(bankName);
        if (file != null) {
            try {
                data.save(file);
            } catch (IOException ignored) {
            }
        }
    }

    @Override
    public boolean createBank(String name, UUID owner) {
        com.skyblockexp.ezeconomy.lock.LockManager lm = plugin.getLockManager();
        UUID bankId = UUID.nameUUIDFromBytes(name.getBytes());
        if (lm != null) {
            String token = null;
            try {
                token = lm.acquire(bankId, plugin.getConfig().getLong("redis.ttl-ms", 5000), plugin.getConfig().getLong("redis.retry-ms", 50), plugin.getConfig().getInt("redis.max-attempts", 100));
                if (token != null) {
                    YamlConfiguration pdata = loadPlayerData(owner);
                    if (pdata.isConfigurationSection("banks." + name)) return false;
                    pdata.set("banks." + name + ".balances.dollar", 0.0); // default currency
                    pdata.set("banks." + name + ".owners", java.util.List.of(owner.toString()));
                    pdata.set("banks." + name + ".members", new java.util.ArrayList<String>());
                    savePlayerData(owner, pdata);
                    return true;
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                if (token != null) lm.release(bankId, token);
            }
        }
        synchronized (getBankLock(name)) {
            YamlConfiguration pdata = loadPlayerData(owner);
            if (pdata.isConfigurationSection("banks." + name)) return false;
            pdata.set("banks." + name + ".balances.dollar", 0.0); // default currency
            pdata.set("banks." + name + ".owners", java.util.List.of(owner.toString()));
            pdata.set("banks." + name + ".members", new java.util.ArrayList<String>());
            savePlayerData(owner, pdata);
            return true;
        }
    }

    @Override
    public boolean deleteBank(String name) {
        com.skyblockexp.ezeconomy.lock.LockManager lm = plugin.getLockManager();
        UUID bankId = UUID.nameUUIDFromBytes(name.getBytes());
        if (lm != null) {
            String token = null;
            try {
                token = lm.acquire(bankId, plugin.getConfig().getLong("redis.ttl-ms", 5000), plugin.getConfig().getLong("redis.retry-ms", 50), plugin.getConfig().getInt("redis.max-attempts", 100));
                if (token != null) {
                    File file = findBankOwnerFile(name);
                    if (file == null) return false;
                    YamlConfiguration pdata = YamlConfiguration.loadConfiguration(file);
                    if (!pdata.isConfigurationSection("banks." + name)) return false;
                    pdata.set("banks." + name, null);
                    try {
                        pdata.save(file);
                    } catch (IOException ignored) {
                    }
                    return true;
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                if (token != null) lm.release(bankId, token);
            }
        }
        synchronized (getBankLock(name)) {
            File file = findBankOwnerFile(name);
            if (file == null) return false;
            YamlConfiguration pdata = YamlConfiguration.loadConfiguration(file);
            if (!pdata.isConfigurationSection("banks." + name)) return false;
            pdata.set("banks." + name, null);
            try {
                pdata.save(file);
            } catch (IOException ignored) {
            }
            return true;
        }
    }

    @Override
    public boolean bankExists(String name) {
        com.skyblockexp.ezeconomy.lock.LockManager lm = plugin.getLockManager();
        UUID bankId = UUID.nameUUIDFromBytes(name.getBytes());
        if (lm != null) {
            String token = null;
            try {
                token = lm.acquire(bankId, plugin.getConfig().getLong("redis.ttl-ms", 5000), plugin.getConfig().getLong("redis.retry-ms", 50), plugin.getConfig().getInt("redis.max-attempts", 100));
                if (token != null) {
                    return findBankOwnerFile(name) != null;
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                if (token != null) lm.release(bankId, token);
            }
        }
        synchronized (getBankLock(name)) {
            return findBankOwnerFile(name) != null;
        }
    }

    @Override
    public double getBankBalance(String name, String currency) {
        com.skyblockexp.ezeconomy.lock.LockManager lm = plugin.getLockManager();
        UUID bankId = UUID.nameUUIDFromBytes(name.getBytes());
        if (lm != null) {
            String token = null;
            try {
                token = lm.acquire(bankId, plugin.getConfig().getLong("redis.ttl-ms", 5000), plugin.getConfig().getLong("redis.retry-ms", 50), plugin.getConfig().getInt("redis.max-attempts", 100));
                if (token != null) {
                    YamlConfiguration pdata = loadBankData(name);
                    if (pdata == null) return 0.0;
                    return pdata.getDouble("banks." + name + ".balances." + currency, 0.0);
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                if (token != null) lm.release(bankId, token);
            }
        }
        synchronized (getBankLock(name)) {
            YamlConfiguration pdata = loadBankData(name);
            if (pdata == null) return 0.0;
            return pdata.getDouble("banks." + name + ".balances." + currency, 0.0);
        }
    }

    @Override
    public void setBankBalance(String name, String currency, double amount) {
        com.skyblockexp.ezeconomy.lock.LockManager lm = plugin.getLockManager();
        UUID bankId = UUID.nameUUIDFromBytes(name.getBytes());
        if (lm != null) {
            String token = null;
            try {
                token = lm.acquire(bankId, plugin.getConfig().getLong("redis.ttl-ms", 5000), plugin.getConfig().getLong("redis.retry-ms", 50), plugin.getConfig().getInt("redis.max-attempts", 100));
                if (token != null) {
                    YamlConfiguration pdata = loadBankData(name);
                    if (pdata == null) return;
                    pdata.set("banks." + name + ".balances." + currency, amount);
                    saveBankData(name, pdata);
                    return;
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                if (token != null) lm.release(bankId, token);
            }
        }
        synchronized (getBankLock(name)) {
            YamlConfiguration pdata = loadBankData(name);
            if (pdata == null) return;
            pdata.set("banks." + name + ".balances." + currency, amount);
            saveBankData(name, pdata);
        }
    }

    @Override
    public boolean tryWithdrawBank(String name, String currency, double amount) {
        com.skyblockexp.ezeconomy.lock.LockManager lm = plugin.getLockManager();
        UUID bankId = UUID.nameUUIDFromBytes(name.getBytes());
        if (lm != null) {
            String token = null;
            try {
                token = lm.acquire(bankId, plugin.getConfig().getLong("redis.ttl-ms", 5000), plugin.getConfig().getLong("redis.retry-ms", 50), plugin.getConfig().getInt("redis.max-attempts", 100));
                if (token != null) {
                    YamlConfiguration pdata = loadBankData(name);
                    if (pdata == null) return false;
                    double balance = pdata.getDouble("banks." + name + ".balances." + currency, 0.0);

                    BankPreTransactionEvent pre = new BankPreTransactionEvent(name, null, BigDecimal.valueOf(amount), TransactionType.BANK_WITHDRAW);
                    EventDispatcher.fireSync(plugin, pre);
                    if (pre.isCancelled()) return false;

                    if (!(balance >= amount)) return false;
                    pdata.set("banks." + name + ".balances." + currency, balance - amount);
                    saveBankData(name, pdata);

                    BankPostTransactionEvent post = new BankPostTransactionEvent(name, null, BigDecimal.valueOf(amount), TransactionType.BANK_WITHDRAW, true, BigDecimal.valueOf(balance), BigDecimal.valueOf(balance - amount));
                    EventDispatcher.fireSync(plugin, post);
                    return true;
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                if (token != null) lm.release(bankId, token);
            }
        }
        synchronized (getBankLock(name)) {
            YamlConfiguration pdata = loadBankData(name);
            if (pdata == null) return false;
            double balance = pdata.getDouble("banks." + name + ".balances." + currency, 0.0);

            boolean bankingEnabled = plugin.getConfig().getBoolean("banking.enabled", true);
            if (bankingEnabled) {
                BankPreTransactionEvent pre = new BankPreTransactionEvent(name, null, BigDecimal.valueOf(amount), TransactionType.BANK_WITHDRAW);
                EventDispatcher.fireSync(plugin, pre);
                if (pre.isCancelled()) return false;
            }

            if (!(balance >= amount)) return false;
            pdata.set("banks." + name + ".balances." + currency, balance - amount);
            saveBankData(name, pdata);

            if (bankingEnabled) {
                BankPostTransactionEvent post = new BankPostTransactionEvent(name, null, BigDecimal.valueOf(amount), TransactionType.BANK_WITHDRAW, true, BigDecimal.valueOf(balance), BigDecimal.valueOf(balance - amount));
                EventDispatcher.fireSync(plugin, post);
            }
            return true;
        }
    }

    @Override
    public void depositBank(String name, String currency, double amount) {
        applyBankDeposit(name, currency, amount);
    }

    /** Reports a refused or impossible deposit, so the caller can give the money back. */
    @Override
    public com.skyblockexp.ezeconomy.api.storage.EconomyMutationResult depositBankAndGetBalance(String name, String currency, double amount) {
        if (!bankExists(name)) {
            return com.skyblockexp.ezeconomy.api.storage.EconomyMutationResult.failure(0.0, "Bank does not exist");
        }
        boolean applied = applyBankDeposit(name, currency, amount);
        double balance = getBankBalance(name, currency);
        return applied
                ? com.skyblockexp.ezeconomy.api.storage.EconomyMutationResult.success(balance)
                : com.skyblockexp.ezeconomy.api.storage.EconomyMutationResult.failure(balance, "Deposit refused");
    }

    private boolean applyBankDeposit(String name, String currency, double amount) {
        com.skyblockexp.ezeconomy.lock.LockManager lm = plugin.getLockManager();
        UUID bankId = UUID.nameUUIDFromBytes(name.getBytes());
        if (lm != null) {
            String token = null;
            try {
                token = lm.acquire(bankId, plugin.getConfig().getLong("redis.ttl-ms", 5000), plugin.getConfig().getLong("redis.retry-ms", 50), plugin.getConfig().getInt("redis.max-attempts", 100));
                if (token != null) {
                    YamlConfiguration pdata = loadBankData(name);
                    if (pdata == null) return false;
                    double balance = pdata.getDouble("banks." + name + ".balances." + currency, 0.0);

                    BankPreTransactionEvent pre = new BankPreTransactionEvent(name, null, BigDecimal.valueOf(amount), TransactionType.BANK_DEPOSIT);
                    EventDispatcher.fireSync(plugin, pre);
                    if (pre.isCancelled()) return false;

                    pdata.set("banks." + name + ".balances." + currency, balance + amount);
                    saveBankData(name, pdata);

                    BankPostTransactionEvent post = new BankPostTransactionEvent(name, null, BigDecimal.valueOf(amount), TransactionType.BANK_DEPOSIT, true, BigDecimal.valueOf(balance), BigDecimal.valueOf(balance + amount));
                    EventDispatcher.fireSync(plugin, post);
                    return true;
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                if (token != null) lm.release(bankId, token);
            }
        }
        synchronized (getBankLock(name)) {
            YamlConfiguration pdata = loadBankData(name);
            if (pdata == null) return false;
            double balance = pdata.getDouble("banks." + name + ".balances." + currency, 0.0);
            boolean bankingEnabled = plugin.getConfig().getBoolean("banking.enabled", true);
            if (bankingEnabled) {
                BankPreTransactionEvent pre = new BankPreTransactionEvent(name, null, BigDecimal.valueOf(amount), TransactionType.BANK_DEPOSIT);
                EventDispatcher.fireSync(plugin, pre);
                if (pre.isCancelled()) return false;
            }

            pdata.set("banks." + name + ".balances." + currency, balance + amount);
            saveBankData(name, pdata);

            if (bankingEnabled) {
                BankPostTransactionEvent post = new BankPostTransactionEvent(name, null, BigDecimal.valueOf(amount), TransactionType.BANK_DEPOSIT, true, BigDecimal.valueOf(balance), BigDecimal.valueOf(balance + amount));
                EventDispatcher.fireSync(plugin, post);
            }
        }
        return true;
    }

    @Override
    public java.util.Set<String> getBanks() {
        synchronized (getBankLock("all-banks")) {
            java.util.Set<String> banks = new java.util.HashSet<>();
            File[] files = dataFolder.listFiles((dir, name) -> name.endsWith(".yml"));
            if (files == null) return banks;
            for (File file : files) {
                YamlConfiguration pdata = YamlConfiguration.loadConfiguration(file);
                if (pdata.isConfigurationSection("banks")) {
                    banks.addAll(pdata.getConfigurationSection("banks").getKeys(false));
                }
            }
            return banks;
        }
    }

    @Override
    public boolean isBankOwner(String name, UUID uuid) {
        com.skyblockexp.ezeconomy.lock.LockManager lm = plugin.getLockManager();
        UUID bankId = UUID.nameUUIDFromBytes(name.getBytes());
        if (lm != null) {
            String token = null;
            try {
                token = lm.acquire(bankId, plugin.getConfig().getLong("redis.ttl-ms", 5000), plugin.getConfig().getLong("redis.retry-ms", 50), plugin.getConfig().getInt("redis.max-attempts", 100));
                if (token != null) {
                    YamlConfiguration pdata = loadBankData(name);
                    if (pdata == null) return false;
                    java.util.List<String> owners = pdata.getStringList("banks." + name + ".owners");
                    return owners.contains(uuid.toString());
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                if (token != null) lm.release(bankId, token);
            }
        }
        synchronized (getBankLock(name)) {
            YamlConfiguration pdata = loadBankData(name);
            if (pdata == null) return false;
            java.util.List<String> owners = pdata.getStringList("banks." + name + ".owners");
            return owners.contains(uuid.toString());
        }
    }

    @Override
    public boolean isBankMember(String name, UUID uuid) {
        com.skyblockexp.ezeconomy.lock.LockManager lm = plugin.getLockManager();
        UUID bankId = UUID.nameUUIDFromBytes(name.getBytes());
        if (lm != null) {
            String token = null;
            try {
                token = lm.acquire(bankId, plugin.getConfig().getLong("redis.ttl-ms", 5000), plugin.getConfig().getLong("redis.retry-ms", 50), plugin.getConfig().getInt("redis.max-attempts", 100));
                if (token != null) {
                    YamlConfiguration pdata = loadBankData(name);
                    if (pdata == null) return false;
                    java.util.List<String> members = pdata.getStringList("banks." + name + ".members");
                    return members.contains(uuid.toString());
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                if (token != null) lm.release(bankId, token);
            }
        }
        synchronized (getBankLock(name)) {
            YamlConfiguration pdata = loadBankData(name);
            if (pdata == null) return false;
            java.util.List<String> members = pdata.getStringList("banks." + name + ".members");
            return members.contains(uuid.toString());
        }
    }

    @Override
    public boolean addBankMember(String name, UUID uuid) {
        com.skyblockexp.ezeconomy.lock.LockManager lm = plugin.getLockManager();
        UUID bankId = UUID.nameUUIDFromBytes(name.getBytes());
        if (lm != null) {
            String token = null;
            try {
                token = lm.acquire(bankId, plugin.getConfig().getLong("redis.ttl-ms", 5000), plugin.getConfig().getLong("redis.retry-ms", 50), plugin.getConfig().getInt("redis.max-attempts", 100));
                if (token != null) {
                    YamlConfiguration pdata = loadBankData(name);
                    if (pdata == null) return false;
                    java.util.List<String> members = pdata.getStringList("banks." + name + ".members");
                    if (members.contains(uuid.toString())) return false;
                    members.add(uuid.toString());
                    pdata.set("banks." + name + ".members", members);
                    saveBankData(name, pdata);
                    return true;
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                if (token != null) lm.release(bankId, token);
            }
        }
        synchronized (getBankLock(name)) {
            YamlConfiguration pdata = loadBankData(name);
            if (pdata == null) return false;
            java.util.List<String> members = pdata.getStringList("banks." + name + ".members");
            if (members.contains(uuid.toString())) return false;
            members.add(uuid.toString());
            pdata.set("banks." + name + ".members", members);
            saveBankData(name, pdata);
            return true;
        }
    }

    @Override
    public boolean removeBankMember(String name, UUID uuid) {
        com.skyblockexp.ezeconomy.lock.LockManager lm = plugin.getLockManager();
        UUID bankId = UUID.nameUUIDFromBytes(name.getBytes());
        if (lm != null) {
            String token = null;
            try {
                token = lm.acquire(bankId, plugin.getConfig().getLong("redis.ttl-ms", 5000), plugin.getConfig().getLong("redis.retry-ms", 50), plugin.getConfig().getInt("redis.max-attempts", 100));
                if (token != null) {
                    YamlConfiguration pdata = loadBankData(name);
                    if (pdata == null) return false;
                    java.util.List<String> members = pdata.getStringList("banks." + name + ".members");
                    if (!members.contains(uuid.toString())) return false;
                    members.remove(uuid.toString());
                    pdata.set("banks." + name + ".members", members);
                    saveBankData(name, pdata);
                    return true;
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                if (token != null) lm.release(bankId, token);
            }
        }
        synchronized (getBankLock(name)) {
            YamlConfiguration pdata = loadBankData(name);
            if (pdata == null) return false;
            java.util.List<String> members = pdata.getStringList("banks." + name + ".members");
            if (!members.contains(uuid.toString())) return false;
            members.remove(uuid.toString());
            pdata.set("banks." + name + ".members", members);
            saveBankData(name, pdata);
            return true;
        }
    }

    @Override
    public java.util.Set<UUID> getBankMembers(String name) {
        com.skyblockexp.ezeconomy.lock.LockManager lm = plugin.getLockManager();
        UUID bankId = UUID.nameUUIDFromBytes(name.getBytes());
        if (lm != null) {
            String token = null;
            try {
                token = lm.acquire(bankId, plugin.getConfig().getLong("redis.ttl-ms", 5000), plugin.getConfig().getLong("redis.retry-ms", 50), plugin.getConfig().getInt("redis.max-attempts", 100));
                if (token != null) {
                    YamlConfiguration pdata = loadBankData(name);
                    java.util.Set<UUID> set = new java.util.HashSet<>();
                    if (pdata == null) return set;
                    java.util.List<String> members = pdata.getStringList("banks." + name + ".members");
                    for (String s : members) {
                        try {
                            set.add(UUID.fromString(s));
                        } catch (IllegalArgumentException ignored) {
                        }
                    }
                    return set;
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                if (token != null) lm.release(bankId, token);
            }
        }
        synchronized (getBankLock(name)) {
            YamlConfiguration pdata = loadBankData(name);
            java.util.Set<UUID> set = new java.util.HashSet<>();
            if (pdata == null) return set;
            java.util.List<String> members = pdata.getStringList("banks." + name + ".members");
            for (String s : members) {
                try {
                    set.add(UUID.fromString(s));
                } catch (IllegalArgumentException ignored) {
                }
            }
            return set;
        }
    }

    @Override
    public void logTransaction(com.skyblockexp.ezeconomy.api.storage.models.Transaction transaction) {
        UUID uuid = transaction.getUuid();
        String currency = transaction.getCurrency();
        synchronized (getPlayerLock(uuid)) {
            try {
                YamlConfiguration pdata = loadPlayerData(uuid);
                java.util.List<java.util.Map<String, Object>> txList = (java.util.List<java.util.Map<String, Object>>) pdata.getList("transactions." + currency);
                if (txList == null) txList = new java.util.ArrayList<>();
                java.util.Map<String, Object> txMap = new java.util.HashMap<>();
                txMap.put("uuid", transaction.getUuid().toString());
                txMap.put("currency", transaction.getCurrency());
                txMap.put("amount", transaction.getAmount());
                txMap.put("timestamp", transaction.getTimestamp());
                txList.add(txMap);
                pdata.set("transactions." + currency, txList);
                savePlayerData(uuid, pdata);
            } catch (Exception e) {
                System.err.println("[EzEconomy] Failed to log transaction for " + uuid + " (" + currency + "): " + e.getMessage());
            }
        }
    }

    @Override
    public java.util.List<Transaction> getTransactions(java.util.UUID uuid, String currency) {
        synchronized (getPlayerLock(uuid)) {
            java.util.List<Transaction> result = new java.util.ArrayList<>();
            try {
                YamlConfiguration pdata = loadPlayerData(uuid);
                java.util.List<?> txList = pdata.getList("transactions." + currency);
                if (txList != null) {
                    for (Object obj : txList) {
                        if (obj instanceof java.util.Map) {
                            java.util.Map<?, ?> txMap = (java.util.Map<?, ?>) obj;
                            try {
                                UUID txUuid = UUID.fromString(String.valueOf(txMap.get("uuid")));
                                String txCurrency = String.valueOf(txMap.get("currency"));
                                double txAmount = Double.parseDouble(String.valueOf(txMap.get("amount")));
                                long txTimestamp = Long.parseLong(String.valueOf(txMap.get("timestamp")));
                                result.add(new Transaction(txUuid, txCurrency, txAmount, txTimestamp));
                            } catch (Exception ignored) {}
                        }
                    }
                }
            } catch (Exception e) {
                System.err.println("[EzEconomy] Failed to get transactions for " + uuid + " (" + currency + "): " + e.getMessage());
            }
            return result;
        }
    }

    /**
     * Removes balances for UUIDs that do not resolve to a known player.
     * @return Set of removed file names as strings
     */
    public java.util.Set<String> cleanupOrphanedPlayers() {
        java.util.Set<String> removed = new java.util.HashSet<>();
        File[] files = dataFolder.listFiles((dir, name) -> name.endsWith(".yml"));
        if (files != null) {
            for (File file : files) {
                String fname = file.getName();
                String namePart = fname.replace(".yml", "");
                boolean isOrphaned = false;
                try {
                    java.util.UUID.fromString(namePart);
                    // If it's a UUID, check if player exists
                    OfflinePlayer player = Bukkit.getOfflinePlayer(java.util.UUID.fromString(namePart));
                    if (player == null || player.getName() == null) {
                        isOrphaned = true;
                    }
                } catch (IllegalArgumentException ex) {
                    // If not UUID, assume username
                    @SuppressWarnings("deprecation")
                    OfflinePlayer player = Bukkit.getOfflinePlayer(namePart);
                    if (player == null || player.getName() == null) {
                        isOrphaned = true;
                    }
                }
                if (isOrphaned) {
                    if (file.delete()) {
                        removed.add(fname);
                    }
                }
            }
        }
        return removed;
    }

    /**
     * Returns the set of orphaned player file names that would be deleted by cleanup.
     */
    @Override
    public void insertPendingNotification(UUID targetUuid, String message) {
        File notifFile = new File(dataFolder, "pending_notifications.yml");
        synchronized (playerLocks.computeIfAbsent(targetUuid, k -> new Object())) {
            try {
                YamlConfiguration cfg = notifFile.exists() ? YamlConfiguration.loadConfiguration(notifFile) : new YamlConfiguration();
                String key = targetUuid.toString();
                java.util.List<String> existing = cfg.getStringList(key);
                existing.add(message);
                cfg.set(key, existing);
                cfg.save(notifFile);
            } catch (Exception e) {
                plugin.getLogger().warning("[EzEconomy] YML insertPendingNotification failed: " + e.getMessage());
            }
        }
    }

    @Override
    public java.util.List<String> pollPendingNotifications(UUID targetUuid) {
        File notifFile = new File(dataFolder, "pending_notifications.yml");
        java.util.List<String> messages = new java.util.ArrayList<>();
        if (!notifFile.exists()) return messages;
        synchronized (playerLocks.computeIfAbsent(targetUuid, k -> new Object())) {
            try {
                YamlConfiguration cfg = YamlConfiguration.loadConfiguration(notifFile);
                String key = targetUuid.toString();
                if (cfg.contains(key)) {
                    messages.addAll(cfg.getStringList(key));
                    cfg.set(key, null);
                    cfg.save(notifFile);
                }
            } catch (Exception e) {
                plugin.getLogger().warning("[EzEconomy] YML pollPendingNotifications failed: " + e.getMessage());
            }
        }
        return messages;
    }

    @Override
    public void cleanupOldNotifications(long olderThanMs) {
        // YML file-based notifications do not store timestamps; no-op.
    }

    public java.util.Set<String> previewOrphanedPlayers() {
        Set<String> orphaned = new HashSet<>();
        File[] files = dataFolder.listFiles((dir, name) -> name.endsWith(".yml"));
        if (files != null) {
            for (File file : files) {
                String fname = file.getName();
                String namePart = fname.replace(".yml", "");
                try {
                    java.util.UUID.fromString(namePart);
                } catch (IllegalArgumentException ex) {
                    @SuppressWarnings("deprecation")
                    OfflinePlayer player = Bukkit.getOfflinePlayer(namePart);
                    if (player == null || player.getName() == null) {
                        orphaned.add(fname);
                    }
                }
            }
        }
        return orphaned;
    }
}
