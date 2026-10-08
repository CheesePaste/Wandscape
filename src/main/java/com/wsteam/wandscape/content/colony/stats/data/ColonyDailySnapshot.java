package com.wsteam.wandscape.content.colony.stats.data;

import net.minecraft.nbt.CompoundTag;

/**
 * Immutable daily statistical snapshot for one colony at a settlement boundary.
 *
 * <p>Recorded during daily settlement. Captures tourist traffic from the
 * preceding day and colony evaluation values at the boundary.
 */
public record ColonyDailySnapshot(
        long day,
        int touristsArrived,
        int touristsDeparted,
        int touristComfortTotal,
        int touristMagicTotal,
        int touristWonderTotal,
        int comfort,
        int magic,
        int wonder
) {
    private static final String TAG_DAY = "day";
    private static final String TAG_TOURISTS_ARRIVED = "tourists_arrived";
    private static final String TAG_TOURISTS_DEPARTED = "tourists_departed";
    private static final String TAG_TOURIST_COMFORT_TOTAL = "tourist_comfort_total";
    private static final String TAG_TOURIST_MAGIC_TOTAL = "tourist_magic_total";
    private static final String TAG_TOURIST_WONDER_TOTAL = "tourist_wonder_total";
    private static final String TAG_COMFORT = "comfort";
    private static final String TAG_MAGIC = "magic";
    private static final String TAG_WONDER = "wonder";

    public CompoundTag toNbt() {
        CompoundTag tag = new CompoundTag();
        tag.putLong(TAG_DAY, day);
        tag.putInt(TAG_TOURISTS_ARRIVED, touristsArrived);
        tag.putInt(TAG_TOURISTS_DEPARTED, touristsDeparted);
        tag.putInt(TAG_TOURIST_COMFORT_TOTAL, touristComfortTotal);
        tag.putInt(TAG_TOURIST_MAGIC_TOTAL, touristMagicTotal);
        tag.putInt(TAG_TOURIST_WONDER_TOTAL, touristWonderTotal);
        tag.putInt(TAG_COMFORT, comfort);
        tag.putInt(TAG_MAGIC, magic);
        tag.putInt(TAG_WONDER, wonder);
        return tag;
    }

    public static ColonyDailySnapshot fromNbt(CompoundTag tag) {
        long day = tag.getLongOr(TAG_DAY, 0L);
        int touristsArrived = tag.getIntOr(TAG_TOURISTS_ARRIVED, 0);
        int touristsDeparted = tag.getIntOr(TAG_TOURISTS_DEPARTED, 0);
        int touristComfortTotal = tag.getIntOr(TAG_TOURIST_COMFORT_TOTAL, 0);
        int touristMagicTotal = tag.getIntOr(TAG_TOURIST_MAGIC_TOTAL, 0);
        int touristWonderTotal = tag.getIntOr(TAG_TOURIST_WONDER_TOTAL, 0);
        int comfort = tag.getIntOr(TAG_COMFORT, 0);
        int magic = tag.getIntOr(TAG_MAGIC, 0);
        int wonder = tag.getIntOr(TAG_WONDER, 0);
        return new ColonyDailySnapshot(
                day,
                touristsArrived, touristsDeparted,
                touristComfortTotal, touristMagicTotal, touristWonderTotal,
                comfort, magic, wonder);
    }
}
