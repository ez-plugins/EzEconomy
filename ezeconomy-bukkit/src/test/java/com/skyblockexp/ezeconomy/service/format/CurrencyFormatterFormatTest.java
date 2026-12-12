package com.skyblockexp.ezeconomy.service.format;

import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.core.MessageProvider;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class CurrencyFormatterFormatTest {

    @BeforeEach
    void setup() {
        try { MockBukkit.mock(); } catch (IllegalStateException e) { MockBukkit.unmock(); MockBukkit.mock(); }
    }

    @AfterEach
    void teardown() { try { MockBukkit.unmock(); } catch (Exception ignored) {} }

    @Test
    void format_respectsSymbolPrefixAndSuffix() {
        EzEconomyPlugin plugin = (EzEconomyPlugin) MockBukkit.load(com.skyblockexp.ezeconomy.core.EzEconomyPlugin.class);
        try {
            plugin.getConfig().set("currency.format.locale", "en_US");
            plugin.getConfig().set("multi-currency.currencies.test.symbol", "$" );
            plugin.getConfig().set("multi-currency.currencies.test.symbol_placement", "prefix");
            plugin.getConfig().set("multi-currency.currencies.test.decimals", 2);

            String out = plugin.getCurrencyFormatter().format(1234.5, "test");
            assertEquals("$ 1,234.50", out);

            plugin.getConfig().set("multi-currency.currencies.test.symbol", "USD");
            plugin.getConfig().set("multi-currency.currencies.test.symbol_placement", "suffix");
            out = plugin.getCurrencyFormatter().format(1234.5, "test");
            assertEquals("1,234.50 USD", out);
        } finally {
            try { plugin.getServer().getPluginManager().disablePlugin(plugin); } catch (Exception ignored) {}
        }
    }

    @Test
    void formatPriceForMessage_usesMessageProviderTemplate() throws Exception {
        EzEconomyPlugin plugin = (EzEconomyPlugin) MockBukkit.load(com.skyblockexp.ezeconomy.core.EzEconomyPlugin.class);
        try {
            YamlConfiguration selected = new YamlConfiguration();
            YamlConfiguration fallback = new YamlConfiguration();
            selected.set("price_message_format", "{symbol}{amount}");
            MessageProvider provider = new MessageProvider(selected, fallback, "en");
            plugin.setMessageProvider(provider);

            // configure symbol so provider can insert it
            plugin.getConfig().set("multi-currency.currencies.test.symbol", "$" );

            String out = plugin.getCurrencyFormatter().formatPriceForMessage(1500.0, "test");
            // formatShort for 1500 -> 1.5k
            assertEquals("$1.5k", out);
        } finally {
            try { plugin.getServer().getPluginManager().disablePlugin(plugin); } catch (Exception ignored) {}
        }
    }

    /** Issue #190: money-format.compact.suffixes must replace the hardcoded k/m/b suffixes. */
    @Test
    void formatShort_usesCustomCompactSuffixes() {
        EzEconomyPlugin plugin = (EzEconomyPlugin) MockBukkit.load(com.skyblockexp.ezeconomy.core.EzEconomyPlugin.class);
        try {
            plugin.getConfig().set("money-format.useCompact", true);
            plugin.getConfig().set("money-format.compact.suffixes.thousand", "千");
            plugin.getConfig().set("money-format.compact.suffixes.million", "百万");

            assertEquals("1.5千", plugin.getCurrencyFormatter().formatShort(1500.0, null));
            assertEquals("2.5百万", plugin.getCurrencyFormatter().formatShort(2500000.0, null));
        } finally {
            try { plugin.getServer().getPluginManager().disablePlugin(plugin); } catch (Exception ignored) {}
        }
    }

    /** Issue #190: money-format.pattern must apply when no multi-currency section exists. */
    @Test
    void format_appliesMoneyFormatPatternWhenMultiCurrencyDisabled() {
        EzEconomyPlugin plugin = (EzEconomyPlugin) MockBukkit.load(com.skyblockexp.ezeconomy.core.EzEconomyPlugin.class);
        try {
            plugin.getConfig().set("money-format.pattern", "#,##0.0");
            plugin.getConfig().set("money-format.locale", "en_US");

            assertEquals("1,234.6 $", plugin.getCurrencyFormatter().format(1234.56, "dollar"));
        } finally {
            try { plugin.getServer().getPluginManager().disablePlugin(plugin); } catch (Exception ignored) {}
        }
    }

    /** Issue #190 follow-up: roundingMode, showTrailingZeros and negativeFormat must be honoured. */
    @Test
    void format_honoursRoundingTrailingZerosAndNegativeFormat() {
        EzEconomyPlugin plugin = (EzEconomyPlugin) MockBukkit.load(com.skyblockexp.ezeconomy.core.EzEconomyPlugin.class);
        try {
            plugin.getConfig().set("money-format.locale", "en_US");
            plugin.getConfig().set("money-format.pattern", "#,##0.0");
            plugin.getConfig().set("money-format.roundingMode", "DOWN");
            assertEquals("1,234.5 $", plugin.getCurrencyFormatter().format(1234.59, "dollar"));

            plugin.getConfig().set("money-format.pattern", "#,##0.00");
            plugin.getConfig().set("money-format.roundingMode", "HALF_UP");
            plugin.getConfig().set("money-format.showTrailingZeros", false);
            assertEquals("1.5 $", plugin.getCurrencyFormatter().format(1.5, "dollar"));

            plugin.getConfig().set("money-format.showTrailingZeros", true);
            plugin.getConfig().set("money-format.negativeFormat", "(amount)");
            assertEquals("(2.50 $)", plugin.getCurrencyFormatter().format(-2.5, "dollar"));
        } finally {
            try { plugin.getServer().getPluginManager().disablePlugin(plugin); } catch (Exception ignored) {}
        }
    }

    /** Issue #190 follow-up: sign colors apply to chat prices only, never to placeholders. */
    @Test
    void formatPrice_appliesSignColorsToMessagesButNotPlaceholders() {
        EzEconomyPlugin plugin = (EzEconomyPlugin) MockBukkit.load(com.skyblockexp.ezeconomy.core.EzEconomyPlugin.class);
        try {
            plugin.getConfig().set("money-format.colors.useColors", true);
            plugin.getConfig().set("money-format.colors.positive", "&a");
            plugin.getConfig().set("money-format.colors.negative", "&c");

            CurrencyFormatter f = plugin.getCurrencyFormatter();
            String plain = f.formatPriceForPlaceholder(5.0, "dollar");
            assertEquals("&a" + plain + "&r", f.formatPriceForMessage(5.0, "dollar"));
            assertEquals("&c" + f.formatPriceForPlaceholder(-5.0, "dollar") + "&r", f.formatPriceForMessage(-5.0, "dollar"));
            assertEquals(false, plain.contains("&"));
        } finally {
            try { plugin.getServer().getPluginManager().disablePlugin(plugin); } catch (Exception ignored) {}
        }
    }

    /** Issue #190 follow-up: tiers above trillion must work with custom suffixes (up to decillion). */
    @Test
    void formatShort_supportsTiersAboveTrillion() {
        EzEconomyPlugin plugin = (EzEconomyPlugin) MockBukkit.load(com.skyblockexp.ezeconomy.core.EzEconomyPlugin.class);
        try {
            plugin.getConfig().set("money-format.useCompact", true);
            plugin.getConfig().set("money-format.compact.suffixes.quadrillion", "Qa");
            CurrencyFormatter f = plugin.getCurrencyFormatter();

            assertEquals("5Qa", f.formatShort(5e15, null));        // configured override
            assertEquals("2.5qi", f.formatShort(2.5e18, null));    // built-in suffix kept
            assertEquals("1dc", f.formatShort(1e33, null));
        } finally {
            try { plugin.getServer().getPluginManager().disablePlugin(plugin); } catch (Exception ignored) {}
        }
    }
}
