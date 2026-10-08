package com.wsteam.wandscape.content.task.engine;

/** Pure countdown rules shared by task boundaries and snapshot-based rule evaluation. */
public final class ChannelTiming {
    private ChannelTiming() {}

    /** Source workers at speed <= 1 retain base time; faster workers round up to at least one tick. */
    public static int effective(int baseTicks, float workSpeed) {
        if (workSpeed <= 1f) return baseTicks;
        return Math.max(1, (int) Math.ceil(baseTicks / workSpeed));
    }

    /** A positive saved checkpoint resumes at the smaller remaining/full duration. */
    public static int resume(int effectiveTicks, int remainingTicks) {
        return remainingTicks > 0 ? Math.min(remainingTicks, effectiveTicks) : effectiveTicks;
    }
}
