package com.skyblockexp.ezeconomy.util;

import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import org.bukkit.configuration.ConfigurationSection;

import java.util.LinkedHashSet;
import java.util.Set;

/** The currencies the server currently uses. */
public final class Currencies {
    private Currencies() {}

    /** The default currency, plus every configured one when multi-currency is enabled. */
    public static Set<String> active(EzEconomyPlugin plugin) {
        Set<String> out = new LinkedHashSet<>();
        out.add(plugin.getDefaultCurrency());
        ConfigurationSection section = plugin.getConfig().getConfigurationSection("multi-currency.currencies");
        if (section != null && plugin.getConfig().getBoolean("multi-currency.enabled", false)) {
            out.addAll(section.getKeys(false));
        }
        return out;
    }
}
