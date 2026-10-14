package com.wsteam.wandscape.content.colony;
import com.wsteam.wandscape.content.task.ecs.World;

import com.wsteam.wandscape.content.colony.roster.ColonyRole;
import com.wsteam.wandscape.foundation.util.NameStyle;
import com.wsteam.wandscape.foundation.log.Log;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Standalone persistence for colonies — does not depend on buildings.
 *
 * <p>Each colony is stored as (colonyId → origin). On server restart,
 * {@code ColonyApiImpl.rebuildFromSavedData()} reads from this store directly
 * instead of scanning {@code BuildingSavedData} for government buildings.
 */
public class ColonySavedData extends SavedData {
    private static final String TAG = "ColonySavedData";
    private static final String DATA_NAME = "wandscape_colonies";

    private static final String KEY_COLONIES = "colonies";
    private static final String KEY_ID = "id";
    private static final String KEY_X = "x";
    private static final String KEY_Y = "y";
    private static final String KEY_Z = "z";
    private static final String KEY_FOUNDER = "founder";
    private static final String KEY_NAMING_STYLE = "namingStyle";
    private static final String KEY_REVIVE_COOLDOWN_UNTIL = "reviveCooldownUntil";
    private static final String KEY_TOURIST_SPAWN_DISABLED = "touristSpawnDisabled";

    // ── 花名册（v2 起）／当前镇（v3 起）──
    private static final String KEY_VERSION = "version";
    private static final String KEY_ROSTER = "roster";
    private static final String KEY_PLAYER = "player";
    private static final String KEY_ROLE = "role";
    private static final String KEY_ACTIVE = "activeColony";
    private static final String KEY_COLONY = "colony";

    /**
     * 存档版本。v1 = 无 version 字段的旧档（只有 founder，无花名册）；
     * v2 = 带 {@code colonyId → (playerUuid → ColonyRole)} 花名册；
     * v3 = 再带 {@code playerUuid → colonyId} 的「当前操作的小镇」（跨重连持久化）。
     * 改数据格式必须走 {@link #migrate} 的显式迁移链，不许留「缺 key 补默认」的兼容分支。
     */
    private static final int CURRENT_VERSION = 3;

    private final Map<UUID, BlockPos> colonies = new ConcurrentHashMap<>();
    /**
     * colonyId → founding player UUID（「每座镇恒有一个 Owner」的落点）。
     *
     * <p>[注意] 只允许按 colonyId 正向查（{@link #getFounder}）。**不要按玩家反查**：
     * 一人可拥有多座镇，反向查询必然歧义 —— 所以 getColonyByFounder 已从 ColonyApi 移除。
     */
    private final Map<UUID, UUID> founders = new ConcurrentHashMap<>();
    /** colonyId → (playerUuid → 档位)。一人可在多座镇各有档位，故为两层映射。 */
    private final Map<UUID, Map<UUID, ColonyRole>> rosters = new ConcurrentHashMap<>();
    /** playerUuid → 当前操作的小镇（v3）。跨重连保留，避免每次登录都跳回默认镇。 */
    private final Map<UUID, UUID> activeColonies = new ConcurrentHashMap<>();
    /** colonyId → character naming rule (defaults to FANTASY when absent). */
    private final Map<UUID, NameStyle> namingStyles = new ConcurrentHashMap<>();
    /** Colony IDs whose town hall 「生成游客」 toggle is OFF (absent = enabled). */
    private final Set<UUID> touristSpawnDisabled = ConcurrentHashMap.newKeySet();
    /** colonyId → game time until which the town hall 「复活法师」 bootstrap revive stays on cooldown (absent = ready). */
    private final Map<UUID, Long> reviveCooldownUntil = new ConcurrentHashMap<>();

    private static final SavedDataType<ColonySavedData> FACTORY = new SavedDataType<>(
            net.minecraft.resources.Identifier.fromNamespaceAndPath("wandscape", DATA_NAME),
            level -> new ColonySavedData(),
            level -> CompoundTag.CODEC.xmap(
                    tag -> load(tag, java.util.Objects.requireNonNull(level).registryAccess()),
                    data -> data.save(new CompoundTag(), java.util.Objects.requireNonNull(level).registryAccess())));

    public static ColonySavedData getOrCreate(Level level) {
        return level.getServer().overworld()
                .getDataStorage()
                .computeIfAbsent(FACTORY);
    }

    // ── Accessors ──

    public void addColony(UUID colonyId, BlockPos origin) {
        addColony(colonyId, origin, null);
    }

    public void addColony(UUID colonyId, BlockPos origin, @Nullable UUID founder) {
        colonies.put(colonyId, origin.immutable());
        if (founder != null) {
            founders.put(colonyId, founder);
            // 建镇者即花名册第一人（唯一 OWNER）。花名册是权限与友军判定的唯一真源。
            rosterOf(colonyId).put(founder, ColonyRole.OWNER);
        }
        setDirty();
        Log.info(TAG, "[Colony] Persisted colony {} at {}", colonyId.toString().substring(0, 8), origin);
    }

    public void removeColony(UUID colonyId) {
        BlockPos removed = colonies.remove(colonyId);
        founders.remove(colonyId);
        namingStyles.remove(colonyId);
        touristSpawnDisabled.remove(colonyId);
        rosters.remove(colonyId);
        // 小镇没了，任何把它当「当前镇」的记录也要一并清掉（否则玩家会指着一个不存在的镇）
        activeColonies.values().removeIf(colonyId::equals);
        if (removed != null) {
            setDirty();
            Log.info(TAG, "[Colony] Removed colony {} from persistence", colonyId.toString().substring(0, 8));
        }
    }

    @Nullable
    public BlockPos getOrigin(UUID colonyId) {
        return colonies.get(colonyId);
    }

    @Nullable
    public UUID getFounder(UUID colonyId) {
        return founders.get(colonyId);
    }

    // [已移除] getColonyByFounder —— 「按玩家反查他创始的那座镇」。一人可拥有多座镇之后
    // 它必然歧义（首次匹配的线性扫描），且会把「作为成员参与别人的镇」误判成「没有镇」。
    // 需要反向查询时用 ColonyApi.getColoniesOf(playerUuid)（配 ColonyRole.OWNER）或当前镇。

    // ══════════════════════════════════════════════════════════════
    //  花名册（玩家 → 档位）
    // ══════════════════════════════════════════════════════════════

    /** 该镇花名册的可变视图（不存在则建）。调用方改动后必须自行 {@link #setDirty()}。 */
    private Map<UUID, ColonyRole> rosterOf(UUID colonyId) {
        return rosters.computeIfAbsent(colonyId, k -> new ConcurrentHashMap<>());
    }

    /** 玩家在该镇的档位；不在花名册返回 null（= 非成员，无任何权限）。 */
    @Nullable
    public ColonyRole getRole(UUID colonyId, UUID playerId) {
        Map<UUID, ColonyRole> roster = rosters.get(colonyId);
        return roster != null ? roster.get(playerId) : null;
    }

    /** 该镇花名册（只读快照）。 */
    public Map<UUID, ColonyRole> getRoster(UUID colonyId) {
        Map<UUID, ColonyRole> roster = rosters.get(colonyId);
        return roster != null ? Collections.unmodifiableMap(roster) : Collections.<UUID, ColonyRole>emptyMap();
    }

    /**
     * 玩家参与的所有小镇（colonyId → 档位）。一人可在多座镇各有档位，故返回多值。
     *
     * <p>反向查询靠遍历各镇花名册得出（镇数量级很小）。若将来镇数显著变大，再补反向索引。
     */
    public Map<UUID, ColonyRole> getColoniesOf(UUID playerId) {
        Map<UUID, ColonyRole> out = new LinkedHashMap<>();
        for (var entry : rosters.entrySet()) {
            ColonyRole role = entry.getValue().get(playerId);
            if (role != null) out.put(entry.getKey(), role);
        }
        return out;
    }

    /**
     * 设置档位（新增成员或改档）。**不接受 OWNER** —— 所有权变更走 {@link #transferOwner}，
     * 以免绕过「一座镇恒有且仅有一个 OWNER」这个不变量（它同时是友军白名单的归属锚点）。
     *
     * @return 是否实际发生变更
     */
    public boolean setRole(UUID colonyId, UUID playerId, ColonyRole role) {
        if (role == null || role == ColonyRole.OWNER) {
            Log.warn(TAG, "[Colony] setRole rejected for {}: use transferOwner for OWNER", role);
            return false;
        }
        Map<UUID, ColonyRole> roster = rosterOf(colonyId);
        if (roster.get(playerId) == role) return false;
        roster.put(playerId, role);
        setDirty();
        Log.info(TAG, "[Colony] Roster {}: {} → {}", short8(colonyId), short8(playerId), role);
        return true;
    }

    /** 移出花名册。OWNER 不可被移出（要换人请走 {@link #transferOwner}）。 */
    public boolean removeMember(UUID colonyId, UUID playerId) {
        Map<UUID, ColonyRole> roster = rosters.get(colonyId);
        if (roster == null) return false;
        if (roster.get(playerId) == ColonyRole.OWNER) {
            Log.warn(TAG, "[Colony] Refused to remove the OWNER of colony {}", short8(colonyId));
            return false;
        }
        if (roster.remove(playerId) == null) return false;
        setDirty();
        Log.info(TAG, "[Colony] Roster {}: removed {}", short8(colonyId), short8(playerId));
        return true;
    }

    /**
     * 转让所有权：新人置 OWNER，前任降为 MANAGER（交接不断管理权），并同步 founder 反查。
     * 新人不存在、或已经是本镇 OWNER 时视为无操作。
     *
     * <p>前任**按花名册里的 OWNER 找**，而不是按 {@link #founders}：权限的唯一真源是花名册，
     * founders 可能只是半迁移/旧档残留（v1 档只写过 founder）。旧实现只降 founders 那一位，
     * 于是「花名册 OWNER ≠ founders」的档转让后会同时留下两个 OWNER——不变量当场破。
     * 这里把花名册里除新人以外的 OWNER 一律降为 MANAGER，顺带把坏档纠正回来。
     */
    public boolean transferOwner(UUID colonyId, UUID newOwnerId) {
        if (newOwnerId == null || !colonies.containsKey(colonyId)) return false;
        UUID prev = founders.get(colonyId);
        Map<UUID, ColonyRole> roster = rosterOf(colonyId);
        if (roster.get(newOwnerId) == ColonyRole.OWNER) return false;

        for (UUID memberId : Set.copyOf(roster.keySet())) {
            if (!memberId.equals(newOwnerId) && roster.get(memberId) == ColonyRole.OWNER) {
                roster.put(memberId, ColonyRole.MANAGER);
            }
        }
        roster.put(newOwnerId, ColonyRole.OWNER);
        founders.put(colonyId, newOwnerId);
        setDirty();
        Log.info(TAG, "[Colony] Colony {} ownership transferred {} → {}",
                short8(colonyId), prev != null ? short8(prev) : "none", short8(newOwnerId));
        return true;
    }

    // ── 当前操作的小镇（v3，跨重连持久化）────────────────────────────

    /**
     * 玩家上次选择的小镇；没选过返回 null。
     *
     * <p>只做存储读写。**可切换性与默认解析在 {@code ActiveColonyTracker}**（唯一真源）——
     * 「档位 ≥ MEMBER 才可切」的校验在那里，这里不判权限。
     */
    @Nullable
    public UUID getActiveColony(UUID playerId) {
        return activeColonies.get(playerId);
    }

    /** 记录/清除玩家的当前镇（{@code colonyId == null} 表示清除）。 */
    public void setActiveColony(UUID playerId, @Nullable UUID colonyId) {
        if (colonyId == null) {
            if (activeColonies.remove(playerId) == null) return;
        } else {
            UUID prev = activeColonies.put(playerId, colonyId);
            if (colonyId.equals(prev)) return;
        }
        setDirty();
        Log.info(TAG, "[Colony] Active colony of {} → {}", short8(playerId),
                colonyId != null ? short8(colonyId) : "none");
    }

    private static String short8(UUID id) {
        return id.toString().substring(0, 8);
    }

    /** Naming rule for future tourist/NPC names; defaults to FANTASY. */
    public NameStyle getNamingStyle(UUID colonyId) {
        return namingStyles.getOrDefault(colonyId, NameStyle.FANTASY);
    }

    public void setNamingStyle(UUID colonyId, NameStyle style) {
        if (style == getNamingStyle(colonyId)) return;
        namingStyles.put(colonyId, style);
        setDirty();
        Log.info(TAG, "[Colony] Naming style for colony {} → {}",
                colonyId.toString().substring(0, 8), style);
    }

    /** True when the colony's town hall has 「生成游客」 enabled (default true). */
    public boolean isTouristSpawningEnabled(UUID colonyId) {
        return !touristSpawnDisabled.contains(colonyId);
    }

    public void setTouristSpawningEnabled(UUID colonyId, boolean enabled) {
        boolean changed = enabled ? touristSpawnDisabled.remove(colonyId)
                : touristSpawnDisabled.add(colonyId);
        if (!changed) return;
        setDirty();
        Log.info(TAG, "[Colony] Tourist spawning for colony {} → {}",
                colonyId.toString().substring(0, 8), enabled ? "enabled" : "disabled");
    }

    /** Game time until which the town hall 「复活法师」 bootstrap revive is on cooldown; 0 = ready. */
    public long getReviveCooldownUntil(UUID colonyId) {
        return reviveCooldownUntil.getOrDefault(colonyId, 0L);
    }

    public void setReviveCooldownUntil(UUID colonyId, long gameTime) {
        if (reviveCooldownUntil.getOrDefault(colonyId, 0L) == gameTime) return;
        if (gameTime <= 0) {
            reviveCooldownUntil.remove(colonyId);
        } else {
            reviveCooldownUntil.put(colonyId, gameTime);
        }
        setDirty();
    }

    public Map<UUID, BlockPos> getAllColonies() {
        return Collections.unmodifiableMap(colonies);
    }

    public int size() {
        return colonies.size();
    }

    /**
     * Write the current colony state synchronously after previously queued SavedData IO.
     * The target is the same namespaced dimension path used by normal loading.
     * Failure keeps the state dirty for a later save. This is an ordinary game save,
     * not a power-loss guarantee or a DreamLand handoff acknowledgement.
     *
     * @param level      the overworld (used to locate the data folder)
     * @param registries the server registry access
     */
    public void saveNow(Level level, HolderLookup.Provider registries) {
        // Explicit force-save also retries values whose earlier async write cleared
        // dirty before an IOException. Keep retry eligibility until this write succeeds.
        setDirty();
        var storage = level.getServer().overworld().getDataStorage();
        // scheduleSave()/saveAndJoin() return a fresh completed future when no tags
        // are dirty. Join the actual predecessor chain so an older snapshot cannot
        // overwrite this explicit write after it returns.
        storage.pendingWriteFuture.join();
        CompoundTag root = new CompoundTag();
        root.put("data", this.save(new CompoundTag(), registries));
        NbtUtils.addCurrentDataVersion(root);
        CompoundTag copied = root.copy();

        Path filePath = storage.getDataFile(FACTORY.id());

        try {
            java.nio.file.Files.createDirectories(filePath.getParent());
            net.neoforged.neoforge.common.IOUtilities.writeNbtCompressed(
                    copied, filePath);
        } catch (IOException e) {
            Log.error(TAG, "Failed to force-save colony data to {}", filePath);
            return;
        }

        setDirty(false);
        Log.info(TAG, "[Colony] Force-saved {} colonies to disk", colonies.size());
    }

    // ── NBT persistence ──

    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        for (var entry : colonies.entrySet()) {
            CompoundTag entryTag = new CompoundTag();
            entryTag.store(KEY_ID, net.minecraft.core.UUIDUtil.CODEC, entry.getKey());
            BlockPos pos = entry.getValue();
            entryTag.putInt(KEY_X, pos.getX());
            entryTag.putInt(KEY_Y, pos.getY());
            entryTag.putInt(KEY_Z, pos.getZ());
            UUID founder = founders.get(entry.getKey());
            if (founder != null) {
                entryTag.store(KEY_FOUNDER, net.minecraft.core.UUIDUtil.CODEC, founder);
            }
            NameStyle style = namingStyles.get(entry.getKey());
            if (style != null) {
                entryTag.putString(KEY_NAMING_STYLE, style.name());
            }
            Long cooldownUntil = reviveCooldownUntil.get(entry.getKey());
            if (cooldownUntil != null && cooldownUntil > 0) {
                entryTag.putLong(KEY_REVIVE_COOLDOWN_UNTIL, cooldownUntil);
            }
            Map<UUID, ColonyRole> roster = rosters.get(entry.getKey());
            if (roster != null && !roster.isEmpty()) {
                ListTag rosterList = new ListTag();
                for (var member : roster.entrySet()) {
                    CompoundTag memberTag = new CompoundTag();
                    memberTag.store(KEY_PLAYER, net.minecraft.core.UUIDUtil.CODEC, member.getKey());
                    memberTag.putString(KEY_ROLE, member.getValue().name());
                    rosterList.add(memberTag);
                }
                entryTag.put(KEY_ROSTER, rosterList);
            }
            list.add(entryTag);
        }
        tag.putInt(KEY_VERSION, CURRENT_VERSION);
        tag.put(KEY_COLONIES, list);

        if (!touristSpawnDisabled.isEmpty()) {
            ListTag disabled = new ListTag();
            for (UUID id : touristSpawnDisabled) {
                disabled.add(net.minecraft.nbt.StringTag.valueOf(id.toString()));
            }
            tag.put(KEY_TOURIST_SPAWN_DISABLED, disabled);
        }

        // v3：玩家的「当前操作的小镇」（跨重连保留）
        if (!activeColonies.isEmpty()) {
            ListTag active = new ListTag();
            for (var entry : activeColonies.entrySet()) {
                CompoundTag activeTag = new CompoundTag();
                activeTag.store(KEY_PLAYER, net.minecraft.core.UUIDUtil.CODEC, entry.getKey());
                activeTag.store(KEY_COLONY, net.minecraft.core.UUIDUtil.CODEC, entry.getValue());
                active.add(activeTag);
            }
            tag.put(KEY_ACTIVE, active);
        }
        return tag;
    }

    private static ColonySavedData load(CompoundTag tag, HolderLookup.Provider registries) {
        ColonySavedData data = new ColonySavedData();
        ListTag list = tag.getListOrEmpty(KEY_COLONIES);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag entry = list.getCompoundOrEmpty(i);
            UUID id = entry.read(KEY_ID, net.minecraft.core.UUIDUtil.CODEC).orElseThrow();
            int x = entry.getIntOr(KEY_X, 0);
            int y = entry.getIntOr(KEY_Y, 0);
            int z = entry.getIntOr(KEY_Z, 0);
            data.colonies.put(id, new BlockPos(x, y, z));
            if (entry.contains(KEY_FOUNDER)) {
                data.founders.put(id, entry.read(KEY_FOUNDER, net.minecraft.core.UUIDUtil.CODEC).orElseThrow());
            }
            if (entry.contains(KEY_ROSTER)) {
                ListTag rosterList = entry.getListOrEmpty(KEY_ROSTER);
                Map<UUID, ColonyRole> roster = new ConcurrentHashMap<>();
                for (int j = 0; j < rosterList.size(); j++) {
                    CompoundTag memberTag = rosterList.getCompoundOrEmpty(j);
                    ColonyRole role = ColonyRole.byName(memberTag.getStringOr(KEY_ROLE, ""));
                    if (role == null) {
                        Log.warn(TAG, "[Colony] Unknown roster role '{}' for colony {}, entry skipped",
                                memberTag.getString(KEY_ROLE), id);
                        continue;
                    }
                    roster.put(memberTag.read(KEY_PLAYER, net.minecraft.core.UUIDUtil.CODEC).orElseThrow(), role);
                }
                if (!roster.isEmpty()) {
                    data.rosters.put(id, roster);
                }
            }
            if (entry.contains(KEY_NAMING_STYLE)) {
                try {
                    data.namingStyles.put(id, NameStyle.valueOf(entry.getStringOr(KEY_NAMING_STYLE, "")));
                } catch (IllegalArgumentException e) {
                    Log.warn(TAG, "[Colony] Unknown naming style '{}' for colony {}, using FANTASY",
                            entry.getStringOr(KEY_NAMING_STYLE, ""), id);
                }
            }
            if (entry.contains(KEY_REVIVE_COOLDOWN_UNTIL)) {
                data.reviveCooldownUntil.put(id, entry.getLongOr(KEY_REVIVE_COOLDOWN_UNTIL, 0L));
            }
        }
        Log.info(TAG, "Loaded {} colonies from saved data", data.colonies.size());

        int version = tag.contains(KEY_VERSION) ? tag.getIntOr(KEY_VERSION, 0) : 1;
        migrate(data, version);

        if (tag.contains(KEY_TOURIST_SPAWN_DISABLED)) {
            ListTag disabled = tag.getListOrEmpty(KEY_TOURIST_SPAWN_DISABLED);
            for (int i = 0; i < disabled.size(); i++) {
                try {
                    data.touristSpawnDisabled.add(UUID.fromString(disabled.getStringOr(i, "")));
                } catch (IllegalArgumentException e) {
                    Log.warn(TAG, "[Colony] Bad tourist-spawn-disabled UUID '{}', skipped",
                            disabled.getStringOr(i, ""));
                }
            }
        }
        // v3：玩家的「当前操作的小镇」
        if (tag.contains(KEY_ACTIVE)) {
            ListTag active = tag.getListOrEmpty(KEY_ACTIVE);
            for (int i = 0; i < active.size(); i++) {
                CompoundTag activeTag = active.getCompoundOrEmpty(i);
                data.activeColonies.put(activeTag.read(KEY_PLAYER, net.minecraft.core.UUIDUtil.CODEC).orElseThrow(), activeTag.read(KEY_COLONY, net.minecraft.core.UUIDUtil.CODEC).orElseThrow());
            }
        }
        return data;
    }

    /**
     * 显式迁移链。改数据格式必须在这里补一段，不留「缺 key 补默认」的兼容分支。
     *
     * <p>v1 → v2：旧档没有花名册，按「founder = 唯一 OWNER」补齐。
     * v2 → v3：新增「当前镇」表；无需搬运数据（空表即「没选过」，由 ActiveColonyTracker 按默认规则解析），
     * 只做一次指向已不存在小镇的脏记录清理。
     */
    private static void migrate(ColonySavedData data, int fromVersion) {
        if (fromVersion < 2) {
            for (var entry : data.founders.entrySet()) {
                data.rosterOf(entry.getKey()).put(entry.getValue(), ColonyRole.OWNER);
            }
            Log.info(TAG, "[Colony] Migrated colony roster v{} → v{} (founder promoted to OWNER)",
                    fromVersion, CURRENT_VERSION);
        }
        if (fromVersion < 3) {
            Log.info(TAG, "[Colony] Migrated colony store v{} → v{} (active-colony table added)",
                    fromVersion, CURRENT_VERSION);
        }
        // 不变量：有 founder 的镇必须有且仅有一个 OWNER。半迁移或异常档在此纠正并留痕。
        for (var entry : data.founders.entrySet()) {
            UUID colonyId = entry.getKey();
            Map<UUID, ColonyRole> roster = data.rosterOf(colonyId);
            if (!roster.containsValue(ColonyRole.OWNER)) {
                roster.put(entry.getValue(), ColonyRole.OWNER);
                Log.warn(TAG, "[Colony] Colony {} had no OWNER in its roster; founder reinstated",
                        colonyId.toString().substring(0, 8));
            }
        }
        // 不变量：当前镇必须仍然存在。小镇被删后遗留的记录在这里清掉。
        data.activeColonies.values().removeIf(id -> !data.colonies.containsKey(id));
    }
}
