package com.wsteam.wandscape.content.tutorial.data;
import com.wsteam.wandscape.content.task.ecs.World;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Per-player tutorial progress (highest reached step + dismissal), stored in
 * the overworld so it survives restarts. Keyed by player UUID.
 */
public class TutorialProgressSavedData extends SavedData {

    public static final String DATA_NAME = "wandscape_tutorial_progress";

    private static final String TAG_PLAYERS = "players";
    private static final String TAG_UUID = "uuid";
    private static final String TAG_STEP = "step";
    private static final String TAG_DISMISSED = "dismissed";

    /** stepIndex = number of completed steps (0 = none); dismissed = guide closed. */
    public record TutorialProgress(int stepIndex, boolean dismissed) {}

    private final Map<UUID, TutorialProgress> progress = new HashMap<>();

    public static final SavedDataType<TutorialProgressSavedData> FACTORY = new SavedDataType<>(
            net.minecraft.resources.Identifier.fromNamespaceAndPath("wandscape", DATA_NAME),
            level -> new TutorialProgressSavedData(),
            level -> CompoundTag.CODEC.xmap(
                    tag -> load(tag, java.util.Objects.requireNonNull(level).registryAccess()),
                    data -> data.save(new CompoundTag(), java.util.Objects.requireNonNull(level).registryAccess())));

    public static TutorialProgressSavedData get(Level level) {
        return level.getServer().overworld()
                .getDataStorage()
                .computeIfAbsent(FACTORY);
    }

    /** Saved progress for a player, or {@code (0, false)} if none recorded. */
    public TutorialProgress get(UUID playerId) {
        return progress.getOrDefault(playerId, new TutorialProgress(0, false));
    }

    public void set(UUID playerId, int stepIndex, boolean dismissed) {
        progress.put(playerId, new TutorialProgress(Math.max(0, stepIndex), dismissed));
        setDirty();
    }

    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        for (var e : progress.entrySet()) {
            CompoundTag entry = new CompoundTag();
            entry.store(TAG_UUID, net.minecraft.core.UUIDUtil.CODEC, e.getKey());
            entry.putInt(TAG_STEP, e.getValue().stepIndex());
            entry.putBoolean(TAG_DISMISSED, e.getValue().dismissed());
            list.add(entry);
        }
        tag.put(TAG_PLAYERS, list);
        return tag;
    }

    private static TutorialProgressSavedData load(CompoundTag tag, HolderLookup.Provider registries) {
        TutorialProgressSavedData data = new TutorialProgressSavedData();
        ListTag list = tag.getListOrEmpty(TAG_PLAYERS);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag entry = list.getCompoundOrEmpty(i);
            if (!entry.read(TAG_UUID, net.minecraft.core.UUIDUtil.CODEC).isPresent()) continue;
            data.progress.put(entry.read(TAG_UUID, net.minecraft.core.UUIDUtil.CODEC).orElseThrow(),
                    new TutorialProgress(entry.getIntOr(TAG_STEP, 0), entry.getBooleanOr(TAG_DISMISSED, false)));
        }
        return data;
    }
}
