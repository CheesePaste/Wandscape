package com.wsteam.wandscape.content.items.oathring.internal;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 盟誓戒指玩家共享空间的全局持久化（存档于 overworld SavedData）。
 *
 * <p>同一玩家的所有盟誓戒指共享同一份固定槽存储（{@link OathRingStorage}），
 * 按存取玩家的 UUID 键控，与戒指物品本身是否在背包中无关。
 */
public class OathRingSavedData extends SavedData {
    private static final String DATA_NAME = "wandscape_oath_rings";

    // NBT keys
    private static final String TAG_PLAYERS = "players";
    private static final String TAG_PLAYER_ID = "player_id";
    private static final String TAG_STORAGE = "storage";

    // player UUID → fixed-slot storage
    private final Map<UUID, OathRingStorage> storageByPlayer = new ConcurrentHashMap<>();

    // ── Factory ──

    public static final SavedDataType<OathRingSavedData> FACTORY = new SavedDataType<>(
            net.minecraft.resources.Identifier.fromNamespaceAndPath("wandscape", DATA_NAME),
            level -> new OathRingSavedData(),
            level -> CompoundTag.CODEC.xmap(
                    tag -> load(tag, java.util.Objects.requireNonNull(level).registryAccess()),
                    data -> data.save(new CompoundTag(), java.util.Objects.requireNonNull(level).registryAccess())));

    public static OathRingSavedData get(MinecraftServer server) {
        return server.overworld()
                .getDataStorage()
                .computeIfAbsent(FACTORY);
    }

    // ── Access ──

    /** 取玩家的共享存储（不存在则新建并登记）。 */
    public OathRingStorage storageFor(UUID playerId) {
        return storageByPlayer.computeIfAbsent(playerId, k -> new OathRingStorage());
    }

    /** 玩家当前已占槽掩码（不新建条目），登录/变更后同步客户端用。 */
    public byte maskFor(UUID playerId) {
        OathRingStorage storage = storageByPlayer.get(playerId);
        return storage != null ? storage.toMask() : 0;
    }

    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag playersTag = new ListTag();
        for (var entry : storageByPlayer.entrySet()) {
            CompoundTag playerTag = new CompoundTag();
            playerTag.store(TAG_PLAYER_ID, net.minecraft.core.UUIDUtil.CODEC, entry.getKey());
            playerTag.put(TAG_STORAGE, entry.getValue().toNbt());
            playersTag.add(playerTag);
        }
        tag.put(TAG_PLAYERS, playersTag);
        return tag;
    }

    private static OathRingSavedData load(CompoundTag tag, HolderLookup.Provider registries) {
        OathRingSavedData data = new OathRingSavedData();
        if (tag.getList(TAG_PLAYERS).isPresent()) {
            ListTag playersTag = tag.getListOrEmpty(TAG_PLAYERS);
            for (int i = 0; i < playersTag.size(); i++) {
                CompoundTag playerTag = playersTag.getCompoundOrEmpty(i);
                UUID playerId = playerTag.read(TAG_PLAYER_ID, net.minecraft.core.UUIDUtil.CODEC).orElseThrow();
                if (playerTag.getCompound(TAG_STORAGE).isPresent()) {
                    data.storageByPlayer.put(playerId,
                            OathRingStorage.fromNbt(playerTag.getCompoundOrEmpty(TAG_STORAGE)));
                }
            }
        }
        return data;
    }
}