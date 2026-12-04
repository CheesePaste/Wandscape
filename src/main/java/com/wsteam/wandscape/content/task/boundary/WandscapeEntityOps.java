package com.wsteam.wandscape.content.task.boundary;

import com.wsteam.wandscape.content.task.types.EffectId;
import com.wsteam.wandscape.content.task.types.EntityId;
import com.wsteam.wandscape.content.task.types.GridPos;
import com.wsteam.wandscape.content.building.ChunkLoadManager;
import com.wsteam.wandscape.content.building.internal.BuildingSavedData;
import com.wsteam.wandscape.content.npc.worker.ColonyWorker;
import com.wsteam.wandscape.content.npc.internal.EntityComponentBridge;
import com.wsteam.wandscape.foundation.log.Log;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.BlockAttachedEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import javax.annotation.Nullable;
import java.io.ByteArrayInputStream;
import java.util.Base64;

/**
 * MC implementation of {@link EntityOps}.
 */
public class WandscapeEntityOps implements EntityOps {

    private static final String TAG = "WandscapeEntityOps";

    @Override
    public void applyEffect(EntityId target, EffectId effect, int strength, int duration) {
        // Stage 3+: look up target entity and apply MobEffect
    }

    @Override
    public GridPos getPosition(EntityId entity) {
        // Stage 3+: look up entity and return real position
        return GridPos.ORIGIN;
    }

    @Override
    public float getCurrentMana(long npcId) {
        ColonyWorker worker = EntityComponentBridge.INSTANCE.getWorker(npcId);
        return worker != null ? worker.getCurrentMana() : 0f;
    }

    @Override
    public float getWorkSpeed(long npcId) {
        ColonyWorker worker = EntityComponentBridge.INSTANCE.getWorker(npcId);
        return worker != null
                ? worker.getEffectiveAttribute(com.wsteam.wandscape.content.npc.attributes.NpcAttributes.AttributeType.WORK_SPEED)
                : 1f;
    }

    @Override
    public boolean isFollowing(long npcId) {
        ColonyWorker worker = EntityComponentBridge.INSTANCE.getWorker(npcId);
        return worker != null && worker.isFollowMode();
    }

    @Override
    public boolean canCastColonyMagic(long npcId) {
        ColonyWorker worker = EntityComponentBridge.INSTANCE.getWorker(npcId);
        return worker != null && worker.canCastColonyMagic();
    }

    @Override
    public boolean isColonyActive(java.util.UUID colonyId) {
        return com.wsteam.wandscape.content.colony.ColonyActivation.isColonyActive(colonyId);
    }

    @Override
    public boolean isColonyRegistered(java.util.UUID colonyId) {
        if (colonyId == null) return false;
        var api = com.wsteam.wandscape.api.WandscapeApis.getColonyApiSilently();
        if (api == null) return false;
        return api.getAllColonyIds().contains(colonyId);
    }

    @Override
    public boolean isNpcAlive(long npcId) {
        return EntityComponentBridge.isWorkerAlive(EntityComponentBridge.INSTANCE.getWorker(npcId));
    }

    @Override
    public boolean isNpcLoaded(long npcId) {
        ColonyWorker worker = EntityComponentBridge.INSTANCE.getWorker(npcId);
        return worker != null && !worker.entity().isRemoved();
    }

    @Override
    public void ensureWorkerChunkLoaded(long npcId, @Nullable GridPos target) {
        ColonyWorker worker = EntityComponentBridge.INSTANCE.getWorker(npcId);
        if (worker != null && !worker.entity().isRemoved()) {
            ChunkLoadManager.get().leaseWorkerChunk(npcId, worker.entity().chunkPosition());
        } else if (target != null) {
            ChunkLoadManager.get().leaseWorkerChunk(npcId, new ChunkPos(target.x() >> 4, target.z() >> 4));
        }
    }

    @Override
    public void releaseWorkerChunk(long npcId) {
        ChunkLoadManager.get().releaseWorkerChunk(npcId);
    }

    // ── 建筑委派读侧（真源在建筑存档 BuildingSavedData；主世界即权威层，与 BuildingApiImpl 一致）──

    @Override
    @Nullable
    public java.util.UUID delegatedBuildingOf(long npcId) {
        BuildingSavedData sd = buildingData();
        if (sd == null) return null;
        ColonyWorker worker = EntityComponentBridge.INSTANCE.getWorker(npcId);
        return worker != null ? sd.getDelegatedBuildingOfMage(worker.workerId()) : null;
    }

    @Override
    public long delegatedNpcOf(java.util.UUID buildingId) {
        BuildingSavedData sd = buildingData();
        if (sd == null || buildingId == null) return -1;
        java.util.UUID mage = sd.getDelegatedMage(buildingId);
        if (mage == null) return -1;
        // 反查索引与建筑字段必须指向同一对（一名法师只能服务一座建筑）。存档被手改/损坏出现
        // 两座建筑抢同一法师时，只有索引认下的那一座拿到它，另一座按未委派处理——宁可退回
        // 常规竞派，也不让一个法师同时接两座建筑的活。
        if (!buildingId.equals(sd.getDelegatedBuildingOfMage(mage))) return -1;
        Long ecsId = EntityComponentBridge.INSTANCE.getEcsId(mage);
        return ecsId != null ? ecsId : -1;
    }

    @Nullable
    private static BuildingSavedData buildingData() {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        return server != null ? BuildingSavedData.get(server.overworld()) : null;
    }

    @Override
    public void spawnDecoration(GridPos pos, String entityType, String facing,
                                @Nullable String nbtBase64) {
        if (nbtBase64 == null || nbtBase64.isEmpty()) return;
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) return;
        ServerLevel level = server.overworld();
        BlockPos bp = new BlockPos(pos.x(), pos.y(), pos.z());
        ChunkPos chunkPos = new ChunkPos(bp);
        ChunkLoadManager.get().acquireChunk(chunkPos);
        try {
            // Remove any hanging decoration already occupying the cell — a rebuilt
            // frame and a stale frame share the cell and mutually fail survives().
            for (Entity e : level.getEntities((Entity) null, new AABB(bp),
                    e2 -> e2 instanceof BlockAttachedEntity)) {
                e.discard();
            }

            byte[] data = Base64.getDecoder().decode(nbtBase64);
            CompoundTag tag = NbtIo.readCompressed(new ByteArrayInputStream(data),
                    NbtAccounter.create(0x200000L));
            tag.putString("id", entityType);
            tag.putInt("TileX", bp.getX());
            tag.putInt("TileY", bp.getY());
            tag.putInt("TileZ", bp.getZ());
            tag.put("Pos", doubleList(bp.getX() + 0.5, bp.getY() + 0.5, bp.getZ() + 0.5));

            // Override facing per type — vanilla uses "Facing" (3D value) for item
            // frames but lowercase "facing" (2D value) for paintings.
            Direction dir = Direction.byName(facing);
            if (dir != null && !facing.isEmpty()) {
                switch (entityType) {
                    case "minecraft:item_frame", "minecraft:glow_item_frame" ->
                            tag.putByte("Facing", (byte) dir.get3DDataValue());
                    case "minecraft:painting" ->
                            tag.putByte("facing", (byte) dir.get2DDataValue());
                    default -> { /* keep embedded facing (armor stand / display) */ }
                }
            }

            EntityType.create(tag, level).ifPresent(level::addFreshEntity);
        } catch (Exception e) {
            Log.warn(TAG, "spawnDecoration failed at {} ({}): {}", bp, entityType, e.toString());
        } finally {
            ChunkLoadManager.get().releaseChunk(chunkPos);
        }
    }

    private static ListTag doubleList(double x, double y, double z) {
        ListTag list = new ListTag();
        list.add(DoubleTag.valueOf(x));
        list.add(DoubleTag.valueOf(y));
        list.add(DoubleTag.valueOf(z));
        return list;
    }
}
