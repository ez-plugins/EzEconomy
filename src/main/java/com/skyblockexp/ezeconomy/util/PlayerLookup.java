package com.skyblockexp.ezeconomy.util;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Helper utility to perform name -> {@link OfflinePlayer} lookups without
 * repeatedly looping over the full {@link Bukkit#getOfflinePlayers()} array
 * across code paths. It keeps a simple cached mapping of lower-cased player
 * names to {@link OfflinePlayer} instances and falls back to online exact
 * matches first to avoid any blocking or expensive lookups.
 */
public final class PlayerLookup {
    private static final Map<String, OfflinePlayer> CACHE = new ConcurrentHashMap<>();
    private static volatile long LAST_REFRESH_MS = 0L;
    private static final long REFRESH_INTERVAL_MS = 60_000L;

    private static final java.util.concurrent.atomic.AtomicBoolean REFRESHING = new java.util.concurrent.atomic.AtomicBoolean(false);

    /** lower-cased name -> name as stored/typed; OfflinePlayer#getName can be null for storage-sourced UUIDs. */
    private static final Map<String, String> DISPLAY = new ConcurrentHashMap<>();
    private static volatile java.util.function.Supplier<Map<java.util.UUID, String>> KNOWN_PLAYER_SOURCE;

    private PlayerLookup() {}

    /**
     * Find an {@link OfflinePlayer} by name.
     * - Checks online exact match first (cheap).
     * - Consults an internal cache built from {@link Bukkit#getOfflinePlayers()}.
     * - If not found returns empty to avoid triggering Mojang lookups.
     */
    public static Optional<OfflinePlayer> findByName(String name) {
        if (name == null) return Optional.empty();
        // Prefer direct online exact match
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) return Optional.of(online);

        String key = name.toLowerCase(Locale.ROOT);
        // Try cache first
        OfflinePlayer cached = CACHE.get(key);
        if (cached != null) return Optional.of(cached);

        // Build cache lazily if empty; this avoids rebuilding on every call.
        if (CACHE.isEmpty()) {
            for (OfflinePlayer op : Bukkit.getOfflinePlayers()) {
                if (op.getName() != null) {
                    CACHE.put(op.getName().toLowerCase(Locale.ROOT), op);
                }
            }
            cached = CACHE.get(key);
            if (cached != null) return Optional.of(cached);
        }

        // Not found in cache; do not call Bukkit#getOfflinePlayer(name) here to
        // avoid implementations that may do network lookups.
        return Optional.empty();
    }

    /**
     * Force-refresh the internal cache from {@link Bukkit#getOfflinePlayers()}.
     * Call this after migration/restore operations if callers need up-to-date
     * information. This runs on the calling thread and should be used sparingly.
     */
    public static void refreshCache() {
        CACHE.clear();
        DISPLAY.clear();
        for (OfflinePlayer op : Bukkit.getOfflinePlayers()) {
            if (op.getName() != null) {
                CACHE.put(op.getName().toLowerCase(Locale.ROOT), op);
                DISPLAY.put(op.getName().toLowerCase(Locale.ROOT), op.getName());
            }
        }
        LAST_REFRESH_MS = System.currentTimeMillis();
    }

    /**
     * Sets where the background refresh should read known players (UUID to name) from,
     * typically the storage backend. Pass {@code null} to always use the Bukkit list.
     */
    public static void setKnownPlayerSource(java.util.function.Supplier<Map<java.util.UUID, String>> source) {
        KNOWN_PLAYER_SOURCE = source;
    }

    private static Map<String, OfflinePlayer> loadFromStorage(Map<String, String> names) {
        Map<String, OfflinePlayer> out = new java.util.HashMap<>();
        java.util.function.Supplier<Map<java.util.UUID, String>> source = KNOWN_PLAYER_SOURCE;
        if (source == null) return out;
        try {
            Map<java.util.UUID, String> known = source.get();
            if (known == null) return out;
            for (Map.Entry<java.util.UUID, String> e : known.entrySet()) {
                if (e.getKey() == null || e.getValue() == null) continue;
                // Lookup by UUID is local (no Mojang call) and avoids reading playerdata files.
                String key = e.getValue().toLowerCase(Locale.ROOT);
                out.put(key, Bukkit.getOfflinePlayer(e.getKey()));
                names.put(key, e.getValue());
            }
        } catch (Throwable ignored) {
            // storage unavailable: caller falls back to the Bukkit list
            out.clear();
            names.clear();
        }
        return out;
    }

    /**
     * Refresh the cache on a background thread. Calls while a refresh is already
     * running are ignored. Existing entries stay readable during the refresh.
     */
    public static void refreshCacheAsync() {
        if (!REFRESHING.compareAndSet(false, true)) return;
        // Stamp now so a failing or slow scan is not retried on every Tab press.
        LAST_REFRESH_MS = System.currentTimeMillis();
        Thread t = new Thread(() -> {
            try {
                Map<String, String> freshNames = new java.util.HashMap<>();
                Map<String, OfflinePlayer> fresh = loadFromStorage(freshNames);
                if (fresh.isEmpty()) {
                    // Storage has no names (or the backend does not provide them): use the server's list.
                    for (OfflinePlayer op : Bukkit.getOfflinePlayers()) {
                        if (op.getName() != null) {
                            fresh.put(op.getName().toLowerCase(Locale.ROOT), op);
                            freshNames.put(op.getName().toLowerCase(Locale.ROOT), op.getName());
                        }
                    }
                }
                CACHE.putAll(fresh);
                DISPLAY.putAll(freshNames);
                // Drop stale entries, but keep anyone currently online (added by the join listener).
                CACHE.entrySet().removeIf(e -> {
                    boolean stale = !fresh.containsKey(e.getKey()) && !(e.getValue() instanceof Player);
                    if (stale) DISPLAY.remove(e.getKey());
                    return stale;
                });
                LAST_REFRESH_MS = System.currentTimeMillis();
            } catch (Throwable ignored) {
                // keep the previous cache contents
            } finally {
                REFRESHING.set(false);
            }
        }, "EzEconomy-PlayerLookup-Refresh");
        t.setDaemon(true);
        t.start();
    }

    /**
     * Add or update a single {@link OfflinePlayer} entry in the cache.
     * Safe to call from any thread; uses a concurrent map.
     */
    public static void addToCache(OfflinePlayer op) {
        if (op == null) return;
        String name = op.getName();
        if (name == null) return;
        CACHE.put(name.toLowerCase(Locale.ROOT), op);
        DISPLAY.put(name.toLowerCase(Locale.ROOT), name);
    }

    /**
     * Remove a player from the cache by their OfflinePlayer reference.
     */
    public static void removeFromCache(OfflinePlayer op) {
        if (op == null) return;
        String name = op.getName();
        if (name == null) return;
        CACHE.remove(name.toLowerCase(Locale.ROOT));
        DISPLAY.remove(name.toLowerCase(Locale.ROOT));
    }

    /**
     * Return cached player names that start with the provided prefix (case-insensitive).
     * Builds the cache lazily if needed.
     */
    public static java.util.List<String> namesStartingWith(String prefix) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (prefix == null) return out;
        String p = prefix.toLowerCase(Locale.ROOT);
        // Never scan on the calling (usually main) thread: refresh in the background
        // and answer from whatever is cached right now.
        long now = System.currentTimeMillis();
        if (CACHE.isEmpty() || (now - LAST_REFRESH_MS) > REFRESH_INTERVAL_MS) refreshCacheAsync();
        for (Map.Entry<String, OfflinePlayer> e : CACHE.entrySet()) {
            if (!e.getKey().startsWith(p)) continue;
            String n = DISPLAY.get(e.getKey());
            if (n == null) n = e.getValue().getName();
            if (n != null) out.add(n);
        }
        return out;
    }

    /**
     * Return up to {@code limit} cached names that start with the given prefix.
     * Uses insertion-order de-duplication and case-insensitive sorting for stable suggestions.
     */
    public static java.util.List<String> namesStartingWith(String prefix, int limit) {
        if (limit <= 0) return java.util.Collections.emptyList();
        java.util.List<String> base = namesStartingWith(prefix);
        if (base.isEmpty()) return java.util.Collections.emptyList();
        java.util.LinkedHashSet<String> dedup = new java.util.LinkedHashSet<>(base);
        java.util.List<String> sorted = new java.util.ArrayList<>(dedup);
        sorted.sort(String.CASE_INSENSITIVE_ORDER);
        if (sorted.size() <= limit) return sorted;
        return new java.util.ArrayList<>(sorted.subList(0, limit));
    }
}
