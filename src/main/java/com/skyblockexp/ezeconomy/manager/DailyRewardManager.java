package com.skyblockexp.ezeconomy.manager;

import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.storage.DailyRewardStorage;
import com.skyblockexp.ezeconomy.api.storage.StorageProvider;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.UUID;
import java.util.Map;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import com.skyblockexp.ezeconomy.util.MessageUtils;

public class DailyRewardManager {
    private final EzEconomyPlugin plugin;
    private final DailyRewardStorage storage;

    // THREAD SAFETY NOTE:
    // handleJoin() is called from the Bukkit event thread (main server thread),
    // so storage operations are not concurrent by default. However, if storage
    // providers are accessed from async tasks elsewhere, or if future changes
    // introduce async reward payout, all storage operations here must be thread-safe.
    //
    // If you plan to run handleJoin() asynchronously, ensure:
    // 1. All storageProvider methods (deposit, setLastReward, etc.) are thread-safe.
    // 2. Use synchronization or locks if the underlying storage is not thread-safe.
    // 3. Consider using Bukkit's scheduler to run only thread-safe code async, and all Bukkit API calls sync.

    public DailyRewardManager(EzEconomyPlugin plugin) {
        this.plugin = plugin;
        this.storage = new DailyRewardStorage(plugin);
    }

    public void handleJoin(Player player) {
        if (!isEnabled()) {
            return;
        }
        if (!player.hasPermission(getPermission())) {
            return;
        }
        StorageProvider storageProvider = plugin.getStorageOrWarn();
        if (storageProvider == null) {
            debug("Storage provider unavailable; skipping daily reward.");
            return;
        }
        Map<String, Double> rewards = resolveRewards();
        if (rewards.isEmpty()) {
            debug("No daily reward with an amount above 0; skipping reward.");
            return;
        }
        // Cooldown check uses System.currentTimeMillis to prevent rapid reconnect rewards.
        long cooldownMillis = getCooldownMillis();
        long now = System.currentTimeMillis();
        long lastReward = storage.getLastReward(player.getUniqueId());
        if (lastReward > 0 && now - lastReward < cooldownMillis) {
            debug("Cooldown active for " + player.getName() + ".");
            return;
        }
        if (lastReward > now) {
            debug("Last reward timestamp is in the future for " + player.getName() + ".");
            return;
        }
        // If storageProvider.deposit or storage.setLastReward is not thread-safe, synchronize here or in the provider.
        rewards.forEach((currency, amount) -> {
            storageProvider.deposit(player.getUniqueId(), currency, amount);
            sendMessage(player, amount, currency);
            debug("Rewarded " + player.getName() + " " + amount + " " + currency + ".");
        });
        storage.setLastReward(player.getUniqueId(), now);
        playSound(player);
    }

    /**
     * Currency to amount. {@code daily-reward.rewards} lists several currencies; without it the single
     * {@code daily-reward.amount} and {@code daily-reward.currency} apply.
     */
    private Map<String, Double> resolveRewards() {
        Map<String, Double> rewards = new LinkedHashMap<>();
        ConfigurationSection list = plugin.getConfig().getConfigurationSection("daily-reward.rewards");
        if (list == null || list.getKeys(false).isEmpty()) {
            double amount = plugin.getConfig().getDouble("daily-reward.amount", 0.0);
            if (amount > 0.0) {
                rewards.put(resolveCurrency(plugin.getConfig().getString("daily-reward.currency", "default")), amount);
            }
            return rewards;
        }
        for (String key : list.getKeys(false)) {
            double amount = list.getDouble(key, 0.0);
            if (!(amount > 0.0)) continue;
            String currency = resolveCurrency(key);
            // Unlike the single setting, an unusable entry is skipped: paying it in the default
            // currency would add it on top of that currency's own reward.
            if (!key.equalsIgnoreCase("default") && !currency.equalsIgnoreCase(key)) {
                plugin.getLogger().warning("daily-reward.rewards." + key + " is not an active currency; skipped.");
                continue;
            }
            rewards.merge(currency, amount, Double::sum);
        }
        return rewards;
    }

    public void resetReward(UUID uuid) {
        storage.reset(uuid);
    }

    private boolean isEnabled() {
        return plugin.getConfig().getBoolean("daily-reward.enabled", false);
    }

    private String getPermission() {
        return plugin.getConfig().getString("daily-reward.permission", "ezeconomy.daily");
    }

    private long getCooldownMillis() {
        long hours = plugin.getConfig().getLong("daily-reward.cooldown-hours", 24L);
        if (hours < 0) {
            hours = 0;
        }
        return hours * 60L * 60L * 1000L;
    }

    private String resolveCurrency(String configuredCurrency) {
        String fallback = plugin.getDefaultCurrency();
        if (configuredCurrency == null || configuredCurrency.trim().isEmpty()
                || configuredCurrency.equalsIgnoreCase("default")
                || configuredCurrency.trim().equalsIgnoreCase(fallback)) {
            return fallback;
        }
        boolean multiEnabled = plugin.getConfig().getBoolean("multi-currency.enabled", false);
        if (!multiEnabled) {
            debug("Multi-currency disabled; using default currency.");
            return fallback;
        }
        String trimmed = configuredCurrency.trim();
        if (currencyExists(trimmed)) {
            return trimmed;
        }
        String lowered = trimmed.toLowerCase(Locale.ROOT);
        if (currencyExists(lowered)) {
            return lowered;
        }
        debug("Configured currency '" + configuredCurrency + "' not found; using default.");
        return fallback;
    }

    private boolean currencyExists(String currency) {
        ConfigurationSection section = plugin.getConfig()
                .getConfigurationSection("multi-currency.currencies." + currency);
        return section != null;
    }

    private String resolveCurrencyDisplay(String currency) {
        boolean multiEnabled = plugin.getConfig().getBoolean("multi-currency.enabled", false);
        if (!multiEnabled) {
            return currency;
        }
        String display = plugin.getConfig()
                .getString("multi-currency.currencies." + currency + ".display");
        return (display == null || display.isEmpty()) ? currency : display;
    }

    private void sendMessage(Player player, double amount, String currency) {
        String messageKey = plugin.getConfig().getString("daily-reward.message-key", "daily_reward_success");
        String formattedAmount = plugin.getCurrencyFormatter().formatShort(amount, null);
        String displayCurrency = resolveCurrencyDisplay(currency);
        MessageUtils.send(player, plugin, messageKey, Map.of("amount", formattedAmount, "currency", displayCurrency));
    }

    private void playSound(Player player) {
        String soundName = plugin.getConfig().getString("daily-reward.sound", "");
        if (soundName == null || soundName.trim().isEmpty()) {
            return;
        }
        try {
            Sound sound = resolveConfiguredSound(soundName);
            if (sound == null) {
                debug("Invalid sound '" + soundName + "' configured for daily reward.");
                return;
            }
            player.playSound(player.getLocation(), sound, 1.0f, 1.0f);
        } catch (NoSuchFieldError e) {
            debug("Invalid sound '" + soundName + "' configured for daily reward.");
        }
    }

    private Sound resolveConfiguredSound(String soundName) {
        String trimmed = soundName.trim();
        String namespaced = trimmed.toLowerCase(Locale.ROOT);

        NamespacedKey key = NamespacedKey.fromString(namespaced);
        if (key != null) {
            Sound byKey = Registry.SOUNDS.get(key);
            if (byKey != null) {
                return byKey;
            }
            if (key.getNamespace().equals(NamespacedKey.MINECRAFT)) {
                Sound byMinecraftKey = Registry.SOUNDS.get(NamespacedKey.minecraft(key.getKey()));
                if (byMinecraftKey != null) {
                    return byMinecraftKey;
                }
            }
        }

        String enumName = trimmed.toUpperCase(Locale.ROOT);
        for (Sound candidate : Sound.values()) {
            if (candidate.name().equals(enumName)) {
                return candidate;
            }
        }

        return null;
    }

    private void debug(String message) {
        if (!plugin.isDebugEnabled()) {
            return;
        }
        plugin.getLogger().info("[DailyReward] " + message);
    }
}
