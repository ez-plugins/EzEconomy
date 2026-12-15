package com.skyblockexp.ezeconomy.tabcomplete;

import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.util.PlayerLookup;
import org.bukkit.Bukkit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Regression: tab completion must not suggest/scan offline players unless enabled (TPS drop report, issue #190 era). */
class PlayerNameSuggesterTest {
    private EzEconomyPlugin plugin;

    @BeforeEach
    void setup() {
        MockBukkit.mock();
        plugin = MockBukkit.load(EzEconomyPlugin.class);
        PlayerLookup.refreshCache();
        PlayerLookup.addToCache(Bukkit.getOfflinePlayer("zoeOffline"));
    }

    @AfterEach
    void teardown() {
        MockBukkit.unmock();
    }

    @Test
    void suggest_defaultConfig_returnsOnlyOnlinePlayers() throws Exception {
        Bukkit.getServer().getClass().getMethod("addPlayer", String.class).invoke(Bukkit.getServer(), "ZoeOnline");

        List<String> out = PlayerNameSuggester.suggest(plugin, "zoe");

        assertEquals(List.of("ZoeOnline"), out);
    }

    @Test
    void suggest_offlineEnabled_belowMinChars_returnsNoOfflineNames() {
        plugin.getConfig().set("tab-complete.include-offline", true);

        List<String> out = PlayerNameSuggester.suggest(plugin, "zo");

        assertFalse(out.contains("zoeOffline"));
    }

    @Test
    void suggest_offlineEnabled_atMinChars_includesOfflineNames() {
        plugin.getConfig().set("tab-complete.include-offline", true);

        List<String> out = PlayerNameSuggester.suggest(plugin, "zoe");

        assertTrue(out.contains("zoeOffline"));
    }
}
