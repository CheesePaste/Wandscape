package com.wsteam.wandscape.content.task;
import com.wsteam.wandscape.content.task.ecs.World;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import com.wsteam.wandscape.content.building.internal.BuildingSavedData;
import com.wsteam.wandscape.content.task.types.ResourceId;
import com.wsteam.wandscape.content.task.types.ResourceStack;
import com.wsteam.wandscape.foundation.log.Log;
import com.wsteam.wandscape.content.task.engine.pool.GlobalTask;
import com.wsteam.wandscape.content.task.engine.pool.GlobalTaskPool;
import com.wsteam.wandscape.content.task.engine.pool.TaskRequest;
import com.wsteam.wandscape.content.task.runtime.TaskState;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import javax.annotation.Nullable;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Persists the {@link GlobalTaskPool} across world sessions via Minecraft {@link SavedData}.
 *
 * <p>Only non-COMPLETED tasks with a non-null {@code blueprintId} are persisted.
 * On load, tasks are recompiled from their blueprint; stepIndex and state are
 * restored so partially-completed tasks resume where they left off.
 *
 * <p>Serialisation deliberately uses hand-rolled CompoundTag rather than NBT codecs:
 * every field stored is a primitive scalar (long/int/String/UUID or gzip'd Gson JSON),
 * so nothing needs a {@code HolderLookup.Provider} — and the {@code Factory} already
 * threads {@code registries} through, keeping the signature future-proof. A codec migration
 * would not shrink this code nor lift the 64KB-per-StringTag cap (large blueprint JSON must
 * stay gzip'd either way). Revisit with NBT codecs only if a field starts storing
 * registry-bound data (ResourceKey / registry entries) after a Minecraft upgrade.
 */
public final class TaskPoolSavedData extends SavedData {

    private static final String TAG = "TaskPoolSavedData";
    private static final String DATA_NAME = "wandscape_tasks";

    /**
     * JSON params above this UTF-8 byte size are gzip-compressed before NBT storage.
     * NBT StringTag writes via modified-UTF8 with a hard 64KB limit (UTFDataFormatException);
     * large building blueprints (pattern / block_mapping) routinely exceed it.
     */
    private static final int MAX_PARAM_JSON_BYTES = 60000;

    private final GlobalTaskPool pool;

    private TaskPoolSavedData(GlobalTaskPool pool) {
        this.pool = pool;
    }

    /** Get or create the saved-data instance for the given pool. */
    public static TaskPoolSavedData getOrCreate(
            net.minecraft.server.level.ServerLevel level, GlobalTaskPool pool) {
        return level.getDataStorage().computeIfAbsent(
                new SavedDataType<>(
                        net.minecraft.resources.Identifier.fromNamespaceAndPath("wandscape", DATA_NAME),
                        dataLevel -> new TaskPoolSavedData(pool),
                        dataLevel -> CompoundTag.CODEC.xmap(
                                tag -> load(pool, tag, level),
                                data -> data.save(new CompoundTag(), java.util.Objects.requireNonNull(dataLevel).registryAccess()))));
    }

    /** Signal that task state has changed and a save is needed. */
    public void markChanged() {
        setDirty();
    }

    // ================================================================
    // NBT save
    // ================================================================

    public CompoundTag save(CompoundTag tag, net.minecraft.core.HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        for (GlobalTask task : pool.getPersistableTasks()) {
            CompoundTag t = taskToNbt(task);
            if (t != null) {
                list.add(t);
            }
        }
        tag.put("tasks", list);
        tag.putLong("nextId", pool.getNextTaskId());
        Log.info(TAG, "[TaskPoolSavedData] saved {} tasks (nextId={})", list.size(), pool.getNextTaskId());
        return tag;
    }

    private static CompoundTag taskToNbt(GlobalTask task) {
        if (task.blueprintId == null) return null;
        CompoundTag tag = new CompoundTag();
        tag.putLong("id", task.id);
        tag.putString("bp", task.blueprintId);
        tag.putInt("step", task.stepIndex);
        tag.putString("state", task.state.name());
        tag.putInt("priority", task.priority);
        // Mid-channel crafting checkpoint (block_interact channel): lets a reload
        // resume the channel instead of restarting the craft from zero.
        if (task.channelRemainingTicks > 0) {
            tag.putInt("chan_rem", task.channelRemainingTicks);
        }

        // Building attribution: needed after restart so a restored head task knows
        // which building it belongs to (lease release / duplicate-construction guard).
        if (task.buildingId != null) {
            tag.store("bid", net.minecraft.core.UUIDUtil.CODEC, task.buildingId);
        }
        tag.putBoolean("head", task.isBuildingHead);

        // taskParams: store each JsonElement value as a string; oversized JSON is gzip-compressed
        // into a ByteArrayTag because NBT StringTag has a 64KB write limit.
        if (!task.taskParams.isEmpty()) {
            CompoundTag params = new CompoundTag();
            CompoundTag paramsCompressed = new CompoundTag();
            for (var entry : task.taskParams.entrySet()) {
                String json = entry.getValue().toString();
                if (json.getBytes(StandardCharsets.UTF_8).length > MAX_PARAM_JSON_BYTES) {
                    paramsCompressed.putByteArray(entry.getKey(), gzip(json));
                } else {
                    params.putString(entry.getKey(), json);
                }
            }
            if (!params.isEmpty()) tag.put("params", params);
            if (!paramsCompressed.isEmpty()) tag.put("params_c", paramsCompressed);
        }

        // awaitingResource (now a list, persisted as ListTag of CompoundTags)
        if (task.awaitingResource != null && !task.awaitingResource.isEmpty()) {
            ListTag awaitList = new ListTag();
            for (ResourceStack rs : task.awaitingResource) {
                CompoundTag res = new CompoundTag();
                res.putString("id", rs.resource().id());
                res.putInt("amt", rs.amount());
                awaitList.add(res);
            }
            tag.put("await", awaitList);
        }

        return tag;
    }

    // ================================================================
    // NBT load
    // ================================================================

    private static TaskPoolSavedData load(GlobalTaskPool pool, CompoundTag tag, @Nullable net.minecraft.server.level.ServerLevel level) {
        ListTag list = tag.getListOrEmpty("tasks");
        int loaded = 0;
        for (int i = 0; i < list.size(); i++) {
            CompoundTag t = list.getCompoundOrEmpty(i);
            long originalId = t.getLongOr("id", 0L);
            GlobalTask task = taskFromNbt(t, pool, originalId, level);
            if (task != null) {
                pool.addLoadedTask(task, originalId);
                loaded++;
            }
        }
        if (tag.contains("nextId")) {
            long savedNextId = tag.getLongOr("nextId", 0L);
            if (savedNextId > pool.getNextTaskId()) {
                pool.setNextTaskId(savedNextId);
            }
        }
        Log.info(TAG, "[TaskPoolSavedData] loaded {} tasks (nextId={})", loaded, pool.getNextTaskId());
        return new TaskPoolSavedData(pool);
    }

    @Nullable
    private static GlobalTask taskFromNbt(CompoundTag tag, GlobalTaskPool pool, long originalId,
                                          @Nullable net.minecraft.server.level.ServerLevel level) {
        String blueprintId = tag.getStringOr("bp", "");
        if (blueprintId.isEmpty()) return null;

        // Reconstruct taskParams. Compressed params first (gzip'd during save), then plain strings.
        Map<String, JsonElement> taskParams = new HashMap<>();
        if (tag.contains("params_c")) {
            CompoundTag compressed = tag.getCompoundOrEmpty("params_c");
            for (String key : compressed.keySet()) {
                byte[] data = compressed.getByteArray(key).orElseGet(() -> new byte[0]);
                try {
                    taskParams.put(key, tryParseJson(ungzip(data)));
                } catch (IOException e) {
                    // Fall back: bytes may be an uncompressed string if gzip failed during save.
                    taskParams.put(key, tryParseJson(new String(data, StandardCharsets.UTF_8)));
                }
            }
        }
        if (tag.contains("params")) {
            CompoundTag paramsTag = tag.getCompoundOrEmpty("params");
            for (String key : paramsTag.keySet()) {
                String raw = paramsTag.getStringOr(key, "");
                // Parse via Gson to preserve JSON structure
                taskParams.put(key, tryParseJson(raw));
            }
        }

        // Defense-in-depth: If this is a building task for a building that was deleted/undone, drop it
        if (level != null) {
            var buildingSd = BuildingSavedData.get(level);
            if (buildingSd != null) {
                java.util.UUID bid = null;
                if (tag.contains("bid")) {
                    bid = tag.read("bid", net.minecraft.core.UUIDUtil.CODEC).orElseThrow();
                } else if (taskParams.containsKey("building_id")) {
                    try {
                        bid = java.util.UUID.fromString(taskParams.get("building_id").getAsString());
                    } catch (Exception ignored) {}
                }
                if (bid != null && blueprintId.startsWith("build:") && buildingSd.getBuilding(bid) == null) {
                    Log.info(TAG, "[TaskPoolSavedData] Dropping orphaned task #{} ('{}') for removed building {}",
                            originalId, blueprintId, bid);
                    return null;
                }
            }
        }

        // Recompile from blueprint
        String stateName = tag.getStringOr("state", "");
        TaskState state;
        try {
            state = TaskState.valueOf(stateName);
        } catch (IllegalArgumentException e) {
            state = TaskState.PENDING_ASSIGN;
        }
        // IN_PROGRESS → PENDING_ASSIGN on load (NPC assignment is lost across sessions)
        if (state == TaskState.IN_PROGRESS) {
            state = TaskState.PENDING_ASSIGN;
        }
        // Old INTERRUPTED state (removed) — caught by catch block above, maps to PENDING_ASSIGN

        int stepIndex = tag.getIntOr("step", 0);
        int priority = tag.getIntOr("priority", 0);

        // Recompile the blueprint to get TaskSequence, requirements, triggers.
        // Use the ORIGINAL id so the task's id field always matches its pool key —
        // otherwise assignLight(task.id) / get(task.id) resolve to the wrong entry
        // after a reload, leaving a ghost task that re-assigns the same task to a
        // new NPC every heartbeat.
        // colonyId 传 null：恢复任务的 colony_id 已随 taskParams 持久化，池不覆盖。
        TaskRequest request = new TaskRequest(blueprintId, taskParams, priority, null);
        try {
            long newId = pool.addTaskWithId(request, originalId);
            GlobalTask task = pool.get(newId);
            if (task != null) {
                task.state = state;
                task.stepIndex = stepIndex;

                // Restore mid-channel crafting checkpoint so the craft resumes,
                // not restarts, after a reload.
                if (tag.contains("chan_rem")) {
                    task.channelRemainingTicks = tag.getIntOr("chan_rem", 0);
                }

                // Restore building attribution (see taskToNbt).
                if (tag.contains("bid")) {
                    task.buildingId = tag.read("bid", net.minecraft.core.UUIDUtil.CODEC).orElseThrow();
                    task.isBuildingHead = tag.getBooleanOr("head", false);
                }

                // Restore awaitingResource
                if (tag.contains("await")) {
                    List<ResourceStack> awaitList = new ArrayList<>();
                    Tag awaitTag = tag.get("await");
                    if (awaitTag instanceof ListTag listTag) {
                        for (int j = 0; j < listTag.size(); j++) {
                            CompoundTag entryTag = listTag.getCompoundOrEmpty(j);
                            String resId = entryTag.getStringOr("id", "");
                            int amt = entryTag.getIntOr("amt", 0);
                            if (!resId.isEmpty() && amt > 0) {
                                awaitList.add(new ResourceStack(new ResourceId(resId), amt));
                            }
                        }
                    }
                    task.awaitingResource = awaitList.isEmpty() ? null : awaitList;
                }

                return task;
            }
        } catch (Exception e) {
            Log.warn(TAG, "[TaskPoolSavedData] failed to recompile blueprint '{}': {}",
                    blueprintId, e.getMessage());
        }
        return null;
    }

    /** Try to parse a JSON string; fall back to JsonPrimitive on failure. */
    private static JsonElement tryParseJson(String raw) {
        try {
            return com.google.gson.JsonParser.parseString(raw);
        } catch (Exception e) {
            return new JsonPrimitive(raw);
        }
    }

    /** Gzip a JSON string so large params fit within NBT's 64KB per-string limit. */
    private static byte[] gzip(String s) {
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            try (GZIPOutputStream gz = new GZIPOutputStream(baos)) {
                gz.write(s.getBytes(StandardCharsets.UTF_8));
            }
            return baos.toByteArray();
        } catch (IOException e) {
            // Extremely unlikely (byte-array streams don't throw); store raw bytes as a fallback.
            Log.warn(TAG, "[TaskPoolSavedData] gzip failed, storing param raw: {}", e.getMessage());
            return s.getBytes(StandardCharsets.UTF_8);
        }
    }

    /** Inverse of {@link #gzip}; returns the original string. */
    private static String ungzip(byte[] data) throws IOException {
        try (GZIPInputStream gz = new GZIPInputStream(new ByteArrayInputStream(data));
             ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            gz.transferTo(baos);
            return baos.toString(StandardCharsets.UTF_8);
        }
    }
}
