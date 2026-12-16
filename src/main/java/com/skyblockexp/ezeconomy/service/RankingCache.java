package com.skyblockexp.ezeconomy.service;

import com.skyblockexp.ezeconomy.api.storage.StorageProvider;
import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * Short-lived copy of the balance ranking. Building it reads every balance, so leaderboard
 * commands and placeholders share one result for {@code baltop.cache-seconds}.
 */
public final class RankingCache {

    private static final class Snapshot {
        private final StorageProvider storage;
        private final long takenAt;
        private final List<Map.Entry<UUID, Double>> ranking;

        private Snapshot(StorageProvider storage, long takenAt, List<Map.Entry<UUID, Double>> ranking) {
            this.storage = storage;
            this.takenAt = takenAt;
            this.ranking = ranking;
        }
    }

    private final EzEconomyPlugin plugin;
    private final Map<String, Snapshot> snapshots = new ConcurrentHashMap<>();

    public RankingCache(EzEconomyPlugin plugin) {
        this.plugin = plugin;
    }

    /** Balances in one currency, richest first. */
    public List<Map.Entry<UUID, Double>> ranking(StorageProvider storage, String currency) {
        long maxAge = TimeUnit.SECONDS.toNanos(plugin.getConfig().getLong("baltop.cache-seconds", 10L));
        long now = System.nanoTime();
        Snapshot snapshot = snapshots.get(currency);
        if (snapshot == null || snapshot.storage != storage || now - snapshot.takenAt >= maxAge) {
            List<Map.Entry<UUID, Double>> ranking = storage.getAllBalances(currency).entrySet().stream()
                    .sorted(Map.Entry.<UUID, Double>comparingByValue().reversed())
                    .collect(Collectors.toList());
            snapshot = new Snapshot(storage, now, ranking);
            snapshots.put(currency, snapshot);
        }
        return snapshot.ranking;
    }
}
