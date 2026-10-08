package com.wsteam.wandscape.content.colony;

/** Pure colony income reduction; online/founder/config lookup stays at the caller. */
public final class ColonyIncome {
    private ColonyIncome() {}

    /** Round reduced income to the nearest unit, with a ceiling at the original amount. */
    public static long scale(long value, double multiplier) {
        if (value <= 0) return 0;
        if (multiplier <= 0.0) return 0;
        if (multiplier >= 1.0) return value;
        long scaled = Math.round(value * multiplier);
        return Math.min(value, scaled);
    }
}
