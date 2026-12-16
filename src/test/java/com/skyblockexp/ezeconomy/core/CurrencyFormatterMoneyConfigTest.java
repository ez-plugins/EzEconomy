package com.skyblockexp.ezeconomy.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class CurrencyFormatterMoneyConfigTest {

    private EzEconomyPlugin plugin;

    @org.junit.jupiter.api.BeforeEach
    void setup() {
        org.mockbukkit.mockbukkit.MockBukkit.mock();
        plugin = org.mockbukkit.mockbukkit.MockBukkit.load(EzEconomyPlugin.class);
    }

    @org.junit.jupiter.api.AfterEach
    void teardown() {
        org.mockbukkit.mockbukkit.MockBukkit.unmock();
    }

    @Test
    public void moneyFormat_useCompact_enabled_and_precision() {
        // configure legacy money-format keys
        plugin.getConfig().set("money-format.useCompact", true);
        plugin.getConfig().set("money-format.compact.precision", 2);

        // 1234 should be compacted with 2 decimals -> 1.23k
        assertEquals("1.23k", plugin.getCurrencyFormatter().formatShort(1234.0, null));
    }

    @Test
    public void moneyFormat_threshold_respected() {
        // enable compact but raise threshold to 2000
        plugin.getConfig().set("money-format.useCompact", true);
        plugin.getConfig().set("money-format.compact.thresholds.thousand", 2000);

        // 1500 is below threshold -> full format (defaults to 2 decimals)
        String full = plugin.getCurrencyFormatter().format(1500.0, null);
        assertEquals(full, plugin.getCurrencyFormatter().formatShort(1500.0, null));
    }

    @Test
    public void moneyFormat_disable_compact() {
        plugin.getConfig().set("money-format.useCompact", false);
        // even for large values, short format should fall back to full
        String full = plugin.getCurrencyFormatter().format(2500.0, null);
        assertEquals(full, plugin.getCurrencyFormatter().formatShort(2500.0, null));
    }
}
