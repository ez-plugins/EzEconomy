package com.skyblockexp.ezeconomy.util;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Decimal arithmetic for balances that are stored as {@code double}, so that 0.3 - 0.1 leaves
 * exactly 0.2. SQL statements round to the same {@link #SCALE}.
 */
public final class DecimalMath {

    public static final int SCALE = 10;

    private DecimalMath() {
    }

    public static double add(double left, double right) {
        if (!Double.isFinite(left) || !Double.isFinite(right)) return left + right;
        return round(BigDecimal.valueOf(left).add(BigDecimal.valueOf(right)));
    }

    public static double subtract(double left, double right) {
        if (!Double.isFinite(left) || !Double.isFinite(right)) return left - right;
        return round(BigDecimal.valueOf(left).subtract(BigDecimal.valueOf(right)));
    }

    private static double round(BigDecimal value) {
        return value.scale() > SCALE ? value.setScale(SCALE, RoundingMode.HALF_UP).doubleValue() : value.doubleValue();
    }
}
