package com.skyblockexp.ezeconomy.tabcomplete;

import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.util.PlayerLookup;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/**
 * Builds player-name suggestions for tab completion.
 *
 * <p>Online players are always suggested (cheap). Offline names are only added when
 * {@code tab-complete.include-offline} is enabled and the typed prefix has at least
 * {@code tab-complete.min-offline-chars} characters. Offline names are read from the
 * in-memory {@link PlayerLookup} cache, which is refreshed off the main thread, so
 * tab completion never scans the server's playerdata.</p>
 */
public final class PlayerNameSuggester {
    static final int MAX_SUGGESTIONS = 50;
    static final int DEFAULT_MIN_OFFLINE_CHARS = 3;

    private PlayerNameSuggester() {}

    public static List<String> suggest(EzEconomyPlugin plugin, String partial) {
        String p = partial == null ? "" : partial.toLowerCase(Locale.ROOT);
        LinkedHashSet<String> names = new LinkedHashSet<>();
        for (Player online : Bukkit.getOnlinePlayers()) {
            String name = online.getName();
            if (name != null && name.toLowerCase(Locale.ROOT).startsWith(p)) {
                names.add(name);
                if (names.size() >= MAX_SUGGESTIONS) return new ArrayList<>(names);
            }
        }

        boolean includeOffline = plugin.getConfig().getBoolean("tab-complete.include-offline", false);
        int minChars = Math.max(0, plugin.getConfig().getInt("tab-complete.min-offline-chars", DEFAULT_MIN_OFFLINE_CHARS));
        if (includeOffline && p.length() >= minChars) {
            for (String name : PlayerLookup.namesStartingWith(p, MAX_SUGGESTIONS)) {
                names.add(name);
                if (names.size() >= MAX_SUGGESTIONS) break;
            }
        }
        return new ArrayList<>(names);
    }
}
