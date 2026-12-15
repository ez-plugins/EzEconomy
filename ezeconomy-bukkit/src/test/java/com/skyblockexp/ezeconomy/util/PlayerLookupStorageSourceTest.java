package com.skyblockexp.ezeconomy.util;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

/** The name cache is filled from storage on a background thread when the backend provides names. */
class PlayerLookupStorageSourceTest {
    private Object server;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        MockBukkit.load(com.skyblockexp.ezeconomy.core.EzEconomyPlugin.class);
        PlayerLookup.setKnownPlayerSource(null);
        PlayerLookup.refreshCache();
    }

    @AfterEach
    void tearDown() {
        PlayerLookup.setKnownPlayerSource(null);
        MockBukkit.unmock();
    }

    @Test
    void refreshCacheAsync_withStorageSource_suggestsStoredNamesWithOriginalCase() {
        Map<UUID, String> known = new HashMap<>();
        known.put(UUID.randomUUID(), "StoredSteve");
        PlayerLookup.setKnownPlayerSource(() -> known);

        PlayerLookup.refreshCacheAsync();

        awaitTrue(() -> PlayerLookup.namesStartingWith("storeds").contains("StoredSteve"));
    }

    @Test
    void refreshCacheAsync_emptyStorage_fallsBackToServerOfflinePlayers() throws Exception {
        addPlayer("FallbackFred");
        PlayerLookup.setKnownPlayerSource(java.util.Collections::emptyMap);

        PlayerLookup.refreshCacheAsync();

        awaitTrue(() -> PlayerLookup.namesStartingWith("fallbackf").contains("FallbackFred"));
    }

    @Test
    void refreshCacheAsync_failingStorage_keepsServingBukkitNames() throws Exception {
        addPlayer("SafeSam");
        PlayerLookup.setKnownPlayerSource(() -> { throw new IllegalStateException("db down"); });

        PlayerLookup.refreshCacheAsync();

        awaitTrue(() -> PlayerLookup.namesStartingWith("safes").contains("SafeSam"));
    }

    @Test
    void namesStartingWith_neverBlocksOnStaleCache_returnsCachedNamesImmediately() throws Exception {
        addPlayer("InstantIvy");
        PlayerLookup.refreshCache();

        List<String> out = PlayerLookup.namesStartingWith("instant");

        assertTrue(out.contains("InstantIvy"));
    }

    private void addPlayer(String name) throws Exception {
        server.getClass().getMethod("addPlayer", String.class).invoke(server, name);
    }

    private static void awaitTrue(BooleanSupplier cond) {
        long end = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < end) {
            if (cond.getAsBoolean()) return;
            try { Thread.sleep(20); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
        }
        assertTrue(cond.getAsBoolean(), "condition not met within 5s");
    }
}
