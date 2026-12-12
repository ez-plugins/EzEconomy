package com.skyblockexp.ezeconomy.util;

import com.skyblockexp.ezeconomy.core.Money;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

/** Covers the qa..dc suffixes added in PR 193 for parseMoney and formatShort. */
class NumberUtilLargeSuffixTest {

    @Test
    void parseMoney_largeSuffixes_useExpectedPowersOfTen() {
        String[] suffixes = {"qa", "qi", "sx", "sp", "oc", "no", "dc"};
        int[] exponents = {15, 18, 21, 24, 27, 30, 33};
        for (int i = 0; i < suffixes.length; i++) {
            Money m = NumberUtil.parseMoney("2" + suffixes[i], "dollar");
            assertNotNull(m, suffixes[i]);
            BigDecimal expected = BigDecimal.TEN.pow(exponents[i]).multiply(BigDecimal.valueOf(2));
            assertEquals(0, expected.compareTo(m.getAmount()), suffixes[i]);
        }
    }

    @Test
    void parseMoney_multiLetterSuffixWithoutNumber_returnsNull() {
        assertNull(NumberUtil.parseMoney("dc", "dollar"));
        assertNull(NumberUtil.parseMoney("abcno", "dollar"));
    }

    @Test
    void formatShort_largeTiers_useMatchingSuffix() {
        assertEquals("1.5qa", NumberUtil.formatShort(new BigDecimal("1500000000000000"), 1));
        assertEquals("2dc", NumberUtil.formatShort(new BigDecimal("2000000000000000000000000000000000"), 0));
    }
}
