package com.skyblockexp.ezeconomy.storage;

import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import org.bukkit.configuration.InvalidConfigurationException;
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
    /**
     * Striped by file name; guards each read-modify-write of one file. Never hold two, and never
     * fire events while holding one.
     */
    private final Object[] fileLocks = new Object[64];
    private final Map<String, File> bankFiles = new ConcurrentHashMap<>();
    private final String namingScheme;
    private final EzEconomyPlugin plugin;
    private final YamlConfiguration dbConfig;

    public YMLStorageProvider(EzEconomyPlugin plugin, YamlConfiguration dbConfig) {
        this.plugin = plugin;
        this.dbConfig = dbConfig;
        for (int i = 0; i < fileLocks.length; i++) fileLocks[i] = new Object();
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
        return read(file);
    }

    private Object getPlayerLock(UUID uuid) {
        return lockFor(getPlayerFile(uuid).getName());
    }

    /** A bank lives in its owner's file, so it shares that file's lock. */
    private Object getBankLock(String name) {
        File file = findBankOwnerFile(name);
        return lockFor(file != null ? file.getName() : name);
    }

    private Object lockFor(String fileName) {
        return fileLocks[Math.floorMod(fileName.hashCode(), fileLocks.length)];
    }

    /** Needs no lock: {@link #write} replaces whole files. NIO reads don't block that on Windows. */
    private YamlConfiguration read(File file) {
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.loadFromString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
        } catch (NoSuchFileException missing) {
            return yaml;
        } catch (IOException | InvalidConfigurationException e) {
            plugin.getLogger().severe("Cannot load " + file + ": " + e.getMessage());
        }
        return yaml;
    }

    /** Writes beside the file and renames over it, so a crash never leaves half a file. Hold the file's lock. */
    private void write(File file, YamlConfiguration data) throws IOException {
        Path target = file.toPath();
        Path temp = target.resolveSibling(file.getName() + ".tmp");
        Files.write(temp, data.saveToString().getBytes(StandardCharsets.UTF_8));
        try {
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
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
            write(file, data);
        } catch (IOException ioex2) {
        }
    }

    @Override
    public boolean isConnected() {
        return true;
    }

    @Override
    public double getBalance(UUID uuid, String currency) {
        try {
            return loadPlayerData(uuid).getDouble("balances." + currency, 0.0);
        } catch (Exception e) {
            System.err.println("[EzEconomy] Failed to get balance for " + uuid + " (" + currency + "): " + e.getMessage());
            return 0.0;
        }
    }

    @Override
    public com.skyblockexp.ezeconomy.dto.EconomyPlayer getPlayer(UUID uuid) {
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

    @Override
    public boolean playerExists(UUID uuid) {
        if (getPlayerFile(uuid).exists()) return true;
        // If using username naming scheme the file may be named by username.
        // Fallback: scan files for a stored 'uuid' field (costly but correct).
        File[] files = dataFolder.listFiles((dir, name) -> name.endsWith(".yml"));
        if (files == null) return false;
        for (File f : files) {
            String stored = read(f).getString("uuid");
            if (stored != null && stored.equalsIgnoreCase(uuid.toString())) return true;
        }
        return false;
    }

    @Override
    public void setBalance(UUID uuid, String currency, double amount) {
        com.skyblockexp.ezeconomy.lock.LockManager lm = plugin.getLockManager();
        if (lm != null) {
            String token = null;
            try {
                token = lm.acquire(uuid, plugin.getConfig().getLong("redis.ttl-ms", 5000), plugin.getConfig().getLong("redis.retry-ms", 50), plugin.getConfig().getInt("redis.max-attempts", 100));
                if (token != null) {
                    synchronized (getPlayerLock(uuid)) {
                        YamlConfiguration pdata = loadPlayerData(uuid);
                        pdata.set("balances." + currency, amount);
                        savePlayerData(uuid, pdata);
                        return;
                    }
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
                    synchronized (getPlayerLock(uuid)) {
                        YamlConfiguration pdata = loadPlayerData(uuid);
                        double balance = pdata.getDouble("balances." + currency, 0.0);
                        if (!(balance >= amount)) {
                            return false;
                        }
                        pdata.set("balances." + currency, com.skyblockexp.ezeconomy.util.DecimalMath.subtract(balance, amount));
                        savePlayerData(uuid, pdata);
                        return true;
                    }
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
                pdata.set("balances." + currency, com.skyblockexp.ezeconomy.util.DecimalMath.subtract(balance, amount));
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
                    synchronized (getPlayerLock(uuid)) {
                        YamlConfiguration pdata = loadPlayerData(uuid);
                        double balance = pdata.getDouble("balances." + currency, 0.0);
                        pdata.set("balances." + currency, com.skyblockexp.ezeconomy.util.DecimalMath.add(balance, amount));
                        savePlayerData(uuid, pdata);
                        return;
                    }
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
                pdata.set("balances." + currency, com.skyblockexp.ezeconomy.util.DecimalMath.add(balance, amount));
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
                YamlConfiguration pdata = read(file);
                StorageProvider.collectKnownPlayer(out, pdata.getString("uuid"), pdata.getString("name"));
            } catch (Exception ignored) {
                // unreadable file: skip, it is only a suggestion source
            }
        }
        return out;
    }

    @Override
    public java.util.Map<UUID, Double> getAllBalances(String currency) {
        return readBalances(currency, false);
    }

    @Override
    public java.util.Map<UUID, Double> getStoredBalances(String currency) {
        return readBalances(currency, true);
    }

    /** False if this account has no file of its own: files are named by username and it has none. */
    public boolean canStore(UUID uuid) {
        return !"username".equals(namingScheme) || Bukkit.getOfflinePlayer(uuid).getName() != null;
    }

    private java.util.Map<UUID, Double> readBalances(String currency, boolean storedOnly) {
        java.util.Map<UUID, Double> map = new java.util.HashMap<>();
        File[] files = dataFolder.listFiles((dir, name) -> name.endsWith(".yml"));
        if (files == null) return map;
        for (File file : files) {
            try {
                YamlConfiguration pdata = read(file);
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
                            synchronized (lockFor(file.getName())) {
                                pdata = read(file);
                                pdata.set("uuid", uuid.toString());
                                try {
                                    write(file, pdata);
                                } catch (IOException ioEx) {
                                }
                            }
                        }
                    }
                }
                if (uuid == null) {
                    continue;
                }
                if (storedOnly && !pdata.contains("balances." + currency)) {
                    continue;
                }
                double bal = pdata.getDouble("balances." + currency, 0.0);
                map.put(uuid, bal);
            } catch (Exception ignored) {
            }
        }
        return map;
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
        File known = bankFiles.get(bankName);
        if (known != null && read(known).isConfigurationSection("banks." + bankName)) {
            return known;
        }
        File[] files = dataFolder.listFiles((dir, name) -> name.endsWith(".yml"));
        if (files == null) return null;
        for (File file : files) {
            if (read(file).isConfigurationSection("banks." + bankName)) {
                bankFiles.put(bankName, file);
                return file;
            }
        }
        bankFiles.remove(bankName);
        return null;
    }

    private YamlConfiguration loadBankData(String bankName) {
        File file = findBankOwnerFile(bankName);
        if (file == null) return null;
        return read(file);
    }

    private void saveBankData(String bankName, YamlConfiguration data) {
        File file = findBankOwnerFile(bankName);
        if (file != null) {
            try {
                write(file, data);
            } catch (IOException ignored) {
            }
        }
    }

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
                token = lm.acquire(bankId, plugin.getConfig().getLong("redis.ttl-ms", 5000), plugin.getConfig().getLong("redis.retry-ms", 50), plugin.getConfig().getInt("redis.max-attempts", 100));
                if (token != null) {
                    synchronized (getPlayerLock(owner)) {
                        YamlConfiguration pdata = loadPlayerData(owner);
                        if (pdata.isConfigurationSection("banks." + name)) return false;
                        pdata.set("banks." + name + ".balances.dollar", 0.0); // default currency
                        pdata.set("banks." + name + ".owners", java.util.List.of(owner.toString()));
                        pdata.set("banks." + name + ".members", new java.util.ArrayList<String>());
                        savePlayerData(owner, pdata);
                        return true;
                    }
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                if (token != null) lm.release(bankId, token);
            }
        }
        synchronized (getPlayerLock(owner)) {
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
                    synchronized (getBankLock(name)) {
                        File file = findBankOwnerFile(name);
                        if (file == null) return false;
                        YamlConfiguration pdata = read(file);
                        if (!pdata.isConfigurationSection("banks." + name)) return false;
                        pdata.set("banks." + name, null);
                        try {
                            write(file, pdata);
                        } catch (IOException ignored) {
                        }
                        return true;
                    }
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
            YamlConfiguration pdata = read(file);
            if (!pdata.isConfigurationSection("banks." + name)) return false;
            pdata.set("banks." + name, null);
            try {
                write(file, pdata);
            } catch (IOException ignored) {
            }
            return true;
        }
    }

    @Override
    public boolean bankExists(String name) {
        return findBankOwnerFile(name) != null;
    }

    @Override
    public double getBankBalance(String name, String currency) {
        YamlConfiguration pdata = loadBankData(name);
        return pdata == null ? 0.0 : pdata.getDouble("banks." + name + ".balances." + currency, 0.0);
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
                    synchronized (getBankLock(name)) {
                        YamlConfiguration pdata = loadBankData(name);
                        if (pdata == null) return;
                        pdata.set("banks." + name + ".balances." + currency, amount);
                        saveBankData(name, pdata);
                        return;
                    }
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
        return changeBankBalance(name, currency, amount, TransactionType.BANK_WITHDRAW);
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
        return changeBankBalance(name, currency, amount, TransactionType.BANK_DEPOSIT);
    }

    private boolean changeBankBalance(String name, String currency, double amount, TransactionType type) {
        if (!bankExists(name)) return false;
        BigDecimal value = BigDecimal.valueOf(amount);
        BankPreTransactionEvent pre = new BankPreTransactionEvent(name, null, value, type);
        EventDispatcher.fireSync(plugin, pre);
        if (pre.isCancelled()) return false;

        com.skyblockexp.ezeconomy.lock.LockManager lm = plugin.getLockManager();
        UUID bankId = UUID.nameUUIDFromBytes(name.getBytes());
        String token = null;
        double before;
        double after;
        try {
            if (lm != null) {
                token = lm.acquire(bankId, plugin.getConfig().getLong("redis.ttl-ms", 5000), plugin.getConfig().getLong("redis.retry-ms", 50), plugin.getConfig().getInt("redis.max-attempts", 100));
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
        try {
            synchronized (getBankLock(name)) {
                YamlConfiguration pdata = loadBankData(name);
                if (pdata == null) return false;
                before = pdata.getDouble("banks." + name + ".balances." + currency, 0.0);
                if (type == TransactionType.BANK_WITHDRAW && !(before >= amount)) return false;
                after = type == TransactionType.BANK_WITHDRAW ? com.skyblockexp.ezeconomy.util.DecimalMath.subtract(before, amount) : com.skyblockexp.ezeconomy.util.DecimalMath.add(before, amount);
                pdata.set("banks." + name + ".balances." + currency, after);
                saveBankData(name, pdata);
            }
        } finally {
            if (token != null) lm.release(bankId, token);
        }

        EventDispatcher.fireSync(plugin, new BankPostTransactionEvent(name, null, value, type, true,
                BigDecimal.valueOf(before), BigDecimal.valueOf(after)));
        return true;
    }

    @Override
    public java.util.Set<String> getBanks() {
        java.util.Set<String> banks = new java.util.HashSet<>();
        File[] files = dataFolder.listFiles((dir, name) -> name.endsWith(".yml"));
        if (files == null) return banks;
        for (File file : files) {
            YamlConfiguration pdata = read(file);
            if (pdata.isConfigurationSection("banks")) {
                banks.addAll(pdata.getConfigurationSection("banks").getKeys(false));
            }
        }
        return banks;
    }

    @Override
    public boolean isBankOwner(String name, UUID uuid) {
        YamlConfiguration pdata = loadBankData(name);
        return pdata != null && pdata.getStringList("banks." + name + ".owners").contains(uuid.toString());
    }

    @Override
    public boolean isBankMember(String name, UUID uuid) {
        YamlConfiguration pdata = loadBankData(name);
        return pdata != null && pdata.getStringList("banks." + name + ".members").contains(uuid.toString());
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
        java.util.Set<UUID> set = new java.util.HashSet<>();
        YamlConfiguration pdata = loadBankData(name);
        if (pdata == null) return set;
        for (String member : pdata.getStringList("banks." + name + ".members")) {
            try {
                set.add(UUID.fromString(member));
            } catch (IllegalArgumentException ignored) {
            }
        }
        return set;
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
    public com.skyblockexp.ezeconomy.api.ledger.LedgerStore ledgerStore(int maxEntriesPerAccount) {
        // Next to the balance files, so a YML server keeps everything in its own data folder.
        return new com.skyblockexp.ezeconomy.storage.ledger.FileLedgerStore(
                new File(dataFolder, "ledger").toPath(), maxEntriesPerAccount);
    }

    @Override
    public java.util.List<Transaction> getTransactions(java.util.UUID uuid, String currency) {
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

    /**
     * Removes balances for UUIDs that do not resolve to a known player.
     * @return Set of removed file names as strings
     */
    public java.util.Set<String> cleanupOrphanedPlayers() {
        java.util.Set<String> removed = new java.util.HashSet<>();
        for (String fileName : previewOrphanedPlayers()) {
            if (new File(dataFolder, fileName).delete()) {
                removed.add(fileName);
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
        synchronized (lockFor("pending_notifications.yml")) {
            try {
                YamlConfiguration cfg = read(notifFile);
                String key = targetUuid.toString();
                java.util.List<String> existing = cfg.getStringList(key);
                existing.add(message);
                cfg.set(key, existing);
                write(notifFile, cfg);
            } catch (Exception e) {
                plugin.getLogger().warning("YML insertPendingNotification failed: " + e.getMessage());
            }
        }
    }

    @Override
    public java.util.List<String> pollPendingNotifications(UUID targetUuid) {
        File notifFile = new File(dataFolder, "pending_notifications.yml");
        java.util.List<String> messages = new java.util.ArrayList<>();
        if (!notifFile.exists()) return messages;
        synchronized (lockFor("pending_notifications.yml")) {
            try {
                YamlConfiguration cfg = read(notifFile);
                String key = targetUuid.toString();
                if (cfg.contains(key)) {
                    messages.addAll(cfg.getStringList(key));
                    cfg.set(key, null);
                    write(notifFile, cfg);
                }
            } catch (Exception e) {
                plugin.getLogger().warning("YML pollPendingNotifications failed: " + e.getMessage());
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
                if (isOrphanedPlayerFile(file)) {
                    orphaned.add(file.getName());
                }
            }
        }
        return orphaned;
    }

    /**
     * A file is orphaned when it belongs to a UUID the server has no player for. Files that
     * cannot be tied to a UUID (shared files such as pending notifications) and files that
     * hold banks are always kept.
     */
    private boolean isOrphanedPlayerFile(File file) {
        YamlConfiguration data = read(file);
        org.bukkit.configuration.ConfigurationSection banks = data.getConfigurationSection("banks");
        if (banks != null && !banks.getKeys(false).isEmpty()) {
            return false;
        }
        String id = data.getString("uuid", file.getName().replace(".yml", ""));
        try {
            return Bukkit.getOfflinePlayer(UUID.fromString(id)).getName() == null;
        } catch (IllegalArgumentException notAPlayerFile) {
            return false;
        }
    }
}
