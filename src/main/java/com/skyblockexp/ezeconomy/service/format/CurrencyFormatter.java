package com.skyblockexp.ezeconomy.service.format;

import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;

public class CurrencyFormatter {
    private final EzEconomyPlugin plugin;

    public CurrencyFormatter(EzEconomyPlugin plugin) {
        this.plugin = plugin;
    }

    public String format(double amount) {
        return format(amount, plugin.getDefaultCurrency());
    }

    public String format(double amount, String currency) {
        if (amount < 0 && useParenthesesForNegative()) {
            return "(" + format(-amount, currency) + ")";
        }
        if (currency == null) {
            return formatAmountOnly(amount, null);
        }
        var cfg = plugin.getConfig();
        if (cfg.getConfigurationSection("multi-currency.currencies") == null) {
            // No per-currency config: honour money-format (pattern, locale, symbol)
            return formatAmountOnly(amount, currency);
        }
        String key = configKey(currency);
        String symbol = cfg.getString("multi-currency.currencies." + key + ".symbol", "");
        int decimals = cfg.getInt("multi-currency.currencies." + key + ".decimals", 2);

        // Locale configuration: server-wide override optional. Prefer `currency.format.locale`,
        // but fall back to legacy `money-format.locale` if present.
        String localeCfg = cfg.getString("currency.format.locale", "");
        if ((localeCfg == null || localeCfg.isBlank())) {
            localeCfg = cfg.getString("money-format.locale", "");
        }
        java.util.Locale locale = java.util.Locale.getDefault();
        if (localeCfg != null && !localeCfg.isBlank()) {
            String[] parts = localeCfg.split("[_-]");
            if (parts.length == 1) locale = new java.util.Locale(parts[0]);
            else locale = new java.util.Locale(parts[0], parts[1]);
        }

        // When multi-currency is disabled, money-format.pattern controls the number format.
        // With multi-currency enabled, per-currency decimals take precedence.
        String pattern = cfg.getString("money-format.pattern", "");
        boolean usePattern = pattern != null && !pattern.isBlank() && !cfg.getBoolean("multi-currency.enabled", false);
        String formatted = formatNumber(amount, locale, usePattern ? pattern : null, decimals);

        // Symbol placement: optional per-currency setting (prefix/suffix)
        String placement = cfg.getString("multi-currency.currencies." + key + ".symbol_placement", "suffix").toLowerCase();
        boolean prefix = placement.equals("prefix") || placement.equals("before");
        if (symbol == null || symbol.isEmpty()) {
            return formatted;
        }
        return prefix ? (symbol + " " + formatted) : (formatted + " " + symbol);
    }

    public String formatAmountOnly(double amount, String currency) {
        if (amount < 0 && useParenthesesForNegative()) {
            return "(" + formatAmountOnly(-amount, currency) + ")";
        }
        var cfg = plugin.getConfig();
        // Determine locale (prefer currency.format.locale, fall back to money-format.locale)
        String localeCfg = cfg.getString("currency.format.locale", "");
        if ((localeCfg == null || localeCfg.isBlank())) {
            localeCfg = cfg.getString("money-format.locale", "");
        }
        java.util.Locale locale = java.util.Locale.getDefault();
        if (localeCfg != null && !localeCfg.isBlank()) {
            String[] parts = localeCfg.split("[_-]");
            if (parts.length == 1) locale = new java.util.Locale(parts[0]);
            else locale = new java.util.Locale(parts[0], parts[1]);
        }

        // If a specific pattern is provided via money-format.pattern, use DecimalFormat with that pattern
        String pattern = cfg.getString("money-format.pattern", "");
        String formatted = formatNumber(amount, locale, (pattern != null && !pattern.isBlank()) ? pattern : null, 2);

        // If money-format.currencySymbol is set, apply it (prefix/suffix per money-format.symbolPlacement)
        String symbol = cfg.getString("money-format.currencySymbol", "");
        String placement = cfg.getString("money-format.symbolPlacement", "prefix");
        boolean prefix = placement != null && (placement.equalsIgnoreCase("prefix") || placement.equalsIgnoreCase("before"));
        if (symbol != null && !symbol.isBlank()) {
            return prefix ? (symbol + " " + formatted) : (formatted + " " + symbol);
        }

        return formatted;
    }

    public String formatShort(double amount, String currency) {
        if (amount < 0 && useParenthesesForNegative()) {
            return "(" + formatShort(-amount, currency) + ")";
        }
        var cfg = plugin.getConfig();
        // Determine whether short-formatting is enabled and the numeric threshold.
        boolean enabled = cfg.getBoolean("currency.format.short.enabled", true);
        double threshold = cfg.getDouble("currency.format.short.threshold", 1000.0);

        // Fallback to legacy `money-format` settings when currency.format.* keys are not present
        if (!cfg.contains("currency.format.short.enabled") && cfg.contains("money-format.useCompact")) {
            enabled = cfg.getBoolean("money-format.useCompact", enabled);
        }
        if (!cfg.contains("currency.format.short.threshold")) {
            // Use money-format.compact.thresholds.thousand as the default threshold
            if (cfg.contains("money-format.compact.thresholds.thousand")) {
                threshold = cfg.getDouble("money-format.compact.thresholds.thousand", threshold);
            } else if (cfg.contains("money-format.compact.thresholds.million")) {
                threshold = cfg.getDouble("money-format.compact.thresholds.million", threshold);
            }
        }

        // Allow per-currency overrides for enabled/threshold
        if (currency != null && cfg.getConfigurationSection("multi-currency.currencies") != null) {
            String enabledKey = "multi-currency.currencies." + configKey(currency) + ".short.enabled";
            String thresholdKey = "multi-currency.currencies." + configKey(currency) + ".short.threshold";
            if (cfg.contains(enabledKey)) {
                enabled = cfg.getBoolean(enabledKey, enabled);
            }
            if (cfg.contains(thresholdKey)) {
                threshold = cfg.getDouble(thresholdKey, threshold);
            }
        }

        // If short-format is disabled or amount below threshold, fall back to full format
        if (!enabled || Math.abs(amount) < threshold) {
            return format(amount, currency);
        }

        // global default decimals (allow per-currency override below)
        int decimals = cfg.getInt("currency.format.short.decimals", 1);
        // fallback to money-format.compact.precision if present and not overridden by currency.format
        if (!cfg.contains("currency.format.short.decimals") && cfg.contains("money-format.compact.precision")) {
            decimals = cfg.getInt("money-format.compact.precision", decimals);
        }
        if (currency != null && cfg.getConfigurationSection("multi-currency.currencies") != null) {
            String perKey = "multi-currency.currencies." + configKey(currency) + ".short.decimals";
            if (cfg.contains(perKey)) {
                decimals = cfg.getInt(perKey, decimals);
            }
        }

        String numeric = formatCompactConfigured(amount, decimals);
        if (numeric == null) {
            numeric = com.skyblockexp.ezeconomy.util.NumberUtil.formatShort(java.math.BigDecimal.valueOf(amount), decimals);
        }
        if (currency == null) return numeric;
        if (cfg.getConfigurationSection("multi-currency.currencies") == null) {
            return numeric;
        }
        String key = configKey(currency);
        String symbol = cfg.getString("multi-currency.currencies." + key + ".symbol", "");
        String placement = cfg.getString("multi-currency.currencies." + key + ".symbol_placement", "suffix").toLowerCase();
        boolean prefix = placement.equals("prefix") || placement.equals("before");
        if (symbol == null || symbol.isEmpty()) {
            return numeric;
        }
        return prefix ? (symbol + " " + numeric) : (numeric + " " + symbol);
    }

    private static final String[] COMPACT_TIERS = {"thousand", "million", "billion", "trillion",
            "quadrillion", "quintillion", "sextillion", "septillion", "octillion", "nonillion", "decillion"};
    private static final String[] COMPACT_DEFAULT_SUFFIXES = {"k", "m", "b", "t", "qa", "qi", "sx", "sp", "oc", "no", "dc"};

    /**
     * Compacts an amount using {@code money-format.compact.suffixes}. Tiers are thousand (10^3) up to
     * decillion (10^33), matching the built-in k/m/b/t/qa/qi/sx/sp/oc/no/dc suffixes. A tier without a
     * configured suffix keeps its built-in suffix; {@code compact.thresholds.<tier>} can raise the
     * point at which a tier starts to apply. Returns null when no suffixes are configured or the
     * amount is below every tier, so the caller falls back to the built-in formatting.
     */
    private String formatCompactConfigured(double amount, int decimals) {
        var cfg = plugin.getConfig();
        if (cfg.getConfigurationSection("money-format.compact.suffixes") == null) return null;
        java.math.BigDecimal value = java.math.BigDecimal.valueOf(amount);
        java.math.BigDecimal abs = value.abs();
        for (int i = COMPACT_TIERS.length - 1; i >= 0; i--) {
            java.math.BigDecimal unit = java.math.BigDecimal.TEN.pow(3 * (i + 1));
            double configured = cfg.getDouble("money-format.compact.thresholds." + COMPACT_TIERS[i], 0d);
            java.math.BigDecimal threshold = configured > 0 ? java.math.BigDecimal.valueOf(configured).max(unit) : unit;
            if (abs.compareTo(threshold) < 0) continue;
            String suffix = cfg.getString("money-format.compact.suffixes." + COMPACT_TIERS[i], COMPACT_DEFAULT_SUFFIXES[i]);
            return value.divide(unit, decimals, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() + suffix;
        }
        return null;
    }

    /** The configured spelling of a currency id, so ids like {@code HeadHunterXp} find their settings. */
    private String configKey(String currency) {
        var section = plugin.getConfig().getConfigurationSection("multi-currency.currencies");
        if (section != null) {
            for (String key : section.getKeys(false)) {
                if (key.equalsIgnoreCase(currency)) return key;
            }
        }
        return currency.toLowerCase();
    }

    public String getCurrencySymbol(String currency) {
        if (currency == null) return "";
        var cfg = plugin.getConfig();
        String key = configKey(currency);
        return cfg.getString("multi-currency.currencies." + key + ".symbol", "");
    }

    /**
     * Formats a price for chat messages. Applies the sign colors from
     * {@code money-format.colors} (legacy {@code &} codes, translated by the message sender).
     * Use {@link #formatPriceForPlaceholder} for placeholders and other plain-text consumers.
     */
    public String formatPriceForMessage(double amount, String currency) {
        return colorize(formatPriceForPlaceholder(amount, currency), amount);
    }

    /** Same as {@link #formatPriceForMessage} but never adds color codes. */
    public String formatPriceForPlaceholder(double amount, String currency) {
        if (plugin.getMessageProvider() != null) {
            return plugin.getMessageProvider().formatPrice(plugin, amount, currency);
        }
        return format(amount, currency);
    }

    private String colorize(String text, double amount) {
        var cfg = plugin.getConfig();
        if (!cfg.getBoolean("money-format.colors.useColors", false)) return text;
        String color = cfg.getString(amount < 0 ? "money-format.colors.negative" : "money-format.colors.positive", "");
        if (color == null || color.isEmpty()) return text;
        return color + text + "&r";
    }

    private boolean useParenthesesForNegative() {
        String fmt = plugin.getConfig().getString("money-format.negativeFormat", "-amount");
        return fmt != null && fmt.trim().startsWith("(");
    }

    /** Formats the numeric part honouring money-format.roundingMode and showTrailingZeros. */
    private String formatNumber(double amount, java.util.Locale locale, String pattern, int decimals) {
        var cfg = plugin.getConfig();
        java.math.RoundingMode mode = java.math.RoundingMode.HALF_UP;
        String modeCfg = cfg.getString("money-format.roundingMode", "HALF_UP");
        try {
            if (modeCfg != null && !modeCfg.isBlank()) mode = java.math.RoundingMode.valueOf(modeCfg.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            // invalid value: keep HALF_UP
        }
        boolean trailingZeros = cfg.getBoolean("money-format.showTrailingZeros", true);
        java.text.NumberFormat nf;
        if (pattern != null) {
            nf = new java.text.DecimalFormat(pattern, java.text.DecimalFormatSymbols.getInstance(locale));
        } else {
            nf = java.text.NumberFormat.getNumberInstance(locale);
            nf.setMinimumFractionDigits(decimals);
            nf.setMaximumFractionDigits(decimals);
        }
        nf.setGroupingUsed(true);
        nf.setRoundingMode(mode);
        if (!trailingZeros) nf.setMinimumFractionDigits(0);
        return nf.format(java.math.BigDecimal.valueOf(amount));
    }
}
