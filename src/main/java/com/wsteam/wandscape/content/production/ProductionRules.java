package com.wsteam.wandscape.content.production;

import com.wsteam.wandscape.content.element.data.ElementType;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Pure production arithmetic. Callers supply the resolved recipe and effective configuration. */
public final class ProductionRules {
    private ProductionRules() {}

    /** A recipe/quantity cannot be represented by the source inventory or tick counters. */
    public static final class InvalidAmountException extends IllegalArgumentException {
        public InvalidAmountException(String message) { super(message); }
    }

    private static void nonNegative(long value, String name) {
        if (value < 0) throw new InvalidAmountException(name + " must be nonnegative: " + value);
    }

    /** Round the whole batch once per element, preserving the source game's arithmetic order. */
    public static long scaledCost(long unitCost, int count, double multiplier) {
        nonNegative(unitCost, "unitCost");
        nonNegative(count, "count");
        if (!Double.isFinite(multiplier) || multiplier < 0)
            throw new InvalidAmountException("cost multiplier must be finite and nonnegative");
        try {
            long base = Math.multiplyExact(unitCost, count);
            double rounded = Math.ceil(base * multiplier);
            if (rounded >= 0x1p63 || !Double.isFinite(rounded)) {
                // A double cannot distinguish Long.MAX_VALUE from 2^63. Check
                // the exact binary multiplier only at that upper boundary.
                return BigDecimal.valueOf(base).multiply(new BigDecimal(multiplier))
                        .setScale(0, RoundingMode.CEILING).longValueExact();
            }
            return (long) rounded;
        } catch (ArithmeticException e) {
            throw new InvalidAmountException("production element cost exceeds signed 64-bit range");
        }
    }

    /** Required element amounts in recipe order; this result performs no inventory mutation. */
    public static Map<ElementType, Long> requiredElements(Map<ElementType, Long> unitCost,
                                                          int count, double multiplier) {
        nonNegative(count, "count");
        Map<ElementType, Long> required = new LinkedHashMap<>();
        for (var entry : unitCost.entrySet()) {
            long scaled = scaledCost(entry.getValue(), count, multiplier);
            if (scaled > 0) required.put(entry.getKey(), scaled);
        }
        return required;
    }

    /** Elements with insufficient balances, in required-key order; absent balances count as zero. */
    public static List<ElementType> missingElements(Map<ElementType, Long> required,
                                                    Map<ElementType, Long> available) {
        List<ElementType> missing = new ArrayList<>();
        if (required == null || required.isEmpty()) return missing;
        for (var entry : required.entrySet()) {
            long balance = available != null ? available.getOrDefault(entry.getKey(), 0L) : 0L;
            if (balance < entry.getValue()) missing.add(entry.getKey());
        }
        return missing;
    }

    /** Source duration before worker speed and interrupted-task checkpoint adjustment. */
    public static int channelTicks(int quantity, int ticksPerUnit) {
        nonNegative(quantity, "quantity");
        nonNegative(ticksPerUnit, "ticksPerUnit");
        try {
            return Math.multiplyExact(ticksPerUnit, quantity);
        } catch (ArithmeticException e) {
            throw new InvalidAmountException("production channel exceeds signed 32-bit tick range");
        }
    }
}
