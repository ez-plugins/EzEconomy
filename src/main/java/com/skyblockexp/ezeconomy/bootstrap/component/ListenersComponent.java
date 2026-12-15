package com.skyblockexp.ezeconomy.bootstrap.component;

import com.skyblockexp.ezeconomy.bootstrap.BootstrapComponent;
import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.listener.PlayerJoinListener;
import com.skyblockexp.ezeconomy.gui.GuiListener;
import com.skyblockexp.ezeconomy.listener.PlayerLookupListener;
import org.bukkit.Bukkit;

public class ListenersComponent implements BootstrapComponent {
    private final EzEconomyPlugin plugin;

    public ListenersComponent(EzEconomyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public void start() {
        Bukkit.getPluginManager().registerEvents(new PlayerJoinListener(plugin, plugin.getDailyRewardManager()), plugin);
        // Keep PlayerLookup cache in sync with player activity
        Bukkit.getPluginManager().registerEvents(new PlayerLookupListener(), plugin);
        Bukkit.getPluginManager().registerEvents(new GuiListener(plugin), plugin);
        // Warm the name cache off the main thread so the first lookup/Tab press is cheap
        com.skyblockexp.ezeconomy.util.PlayerLookup.setKnownPlayerSource(() -> {
            com.skyblockexp.ezeconomy.api.storage.StorageProvider storage = plugin.getStorage();
            return storage == null ? java.util.Collections.<java.util.UUID, String>emptyMap() : storage.getKnownPlayers();
        });
        com.skyblockexp.ezeconomy.util.PlayerLookup.refreshCacheAsync();
    }

    @Override
    public void stop() {
        // Bukkit unregisters listeners on plugin disable; nothing generic here.
    }

    @Override
    public void reload() {
        // No-op
    }
}
