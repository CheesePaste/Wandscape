package com.wsteam.wandscape.content.production;

import com.wsteam.wandscape.content.element.data.ElementType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Pure production arithmetic. Callers supply the resolved recipe and effective configuration. */
public final class ProductionRules {
    private ProductionRules() {}

    /** Round the whole batch once per element, preserving the source game's arithmetic order. */
    public static long scaledCost(long unitCost, int count, double multiplier) {
        return (long) Math.ceil(unitCost * count * multiplier);
    }

    /** Required element amounts in recipe order; this result performs no inventory mutation. */
    public static Map<ElementType, Long> requiredElements(Map<ElementType, Long> unitCost,
                                                          int count, double multiplier) {
        if (unitCost.isEmpty() || count <= 0) return unitCost;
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
        return ticksPerUnit * quantity;
    }
}
