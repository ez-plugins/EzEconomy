package com.skyblockexp.ezeconomy.util;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parses short durations such as {@code 30m}, {@code 2h}, {@code 1d12h} or {@code 1w}. */
public final class DurationParser {
    private static final Pattern WHOLE = Pattern.compile("(\\d+[smhdw])+");
    private static final Pattern PART = Pattern.compile("(\\d+)([smhdw])");

    private DurationParser() {}

    /** Returns the duration in milliseconds, or {@code -1} if the text is not a positive duration. */
    public static long parseMillis(String text) {
        if (text == null) return -1;
        String lower = text.trim().toLowerCase(Locale.ROOT);
        if (!WHOLE.matcher(lower).matches()) return -1;
        long total = 0;
        Matcher m = PART.matcher(lower);
        while (m.find()) {
            long value;
            try {
                value = Long.parseLong(m.group(1));
            } catch (NumberFormatException tooBig) {
                return -1;
            }
            long unit;
            switch (m.group(2)) {
                case "s": unit = 1000L; break;
                case "m": unit = 60_000L; break;
                case "h": unit = 3_600_000L; break;
                case "d": unit = 86_400_000L; break;
                default:  unit = 604_800_000L; break; // w
            }
            if (value > Long.MAX_VALUE / unit) return -1;
            total += value * unit;
            if (total < 0) return -1;
        }
        return total > 0 ? total : -1;
    }
}
