package com.skyblockexp.ezeconomy.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class DurationParserTest {
    @Test
    void singleUnits() {
        assertEquals(30_000L, DurationParser.parseMillis("30s"));
        assertEquals(1_800_000L, DurationParser.parseMillis("30m"));
        assertEquals(7_200_000L, DurationParser.parseMillis("2h"));
        assertEquals(86_400_000L, DurationParser.parseMillis("1d"));
        assertEquals(604_800_000L, DurationParser.parseMillis("1w"));
    }

    @Test
    void combinedUnitsAddUp_andCaseIsIgnored() {
        assertEquals(90 * 60_000L, DurationParser.parseMillis("1H30m"));
        assertEquals(86_400_000L + 12 * 3_600_000L, DurationParser.parseMillis("1d12h"));
    }

    @Test
    void invalidInput_returnsMinusOne() {
        assertEquals(-1, DurationParser.parseMillis(null));
        assertEquals(-1, DurationParser.parseMillis(""));
        assertEquals(-1, DurationParser.parseMillis("abc"));
        assertEquals(-1, DurationParser.parseMillis("10"));
        assertEquals(-1, DurationParser.parseMillis("0m"));
        assertEquals(-1, DurationParser.parseMillis("-5m"));
        assertEquals(-1, DurationParser.parseMillis("99999999999999999999d"));
    }
}
