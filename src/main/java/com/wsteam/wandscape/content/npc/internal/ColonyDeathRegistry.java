package com.wsteam.wandscape.content.npc.internal;
import com.wsteam.wandscape.content.task.ecs.World;
import com.wsteam.wandscape.content.task.component.NpcInventory;

import com.wsteam.wandscape.content.task.types.ResourceId;
import com.wsteam.wandscape.content.task.types.ResourceStack;
import com.wsteam.wandscape.content.npc.data.DeathRecord;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 每世界一份的死亡留存注册表（SavedData）：NPC 战死快照在此增删查，永久留存直至复活成功。
 * 复活成功后 {@link #remove}；不做时间过期清理。
 */
public class ColonyDeathRegistry extends SavedData {

    private static final String TAG = "ColonyDeathRegistry";
    private static final String DATA_NAME = "wandscape_npc_deaths";
    private static final String TAG_RECORDS = "records";

    private static final int CURRENT_VERSION = 1;

    private final List<DeathRecord> records = new ArrayList<>();

    public static final SavedDataType<ColonyDeathRegistry> FACTORY = new SavedDataType<>(
        net.minecraft.resources.Identifier.fromNamespaceAndPath("wandscape", DATA_NAME),
        level -> new ColonyDeathRegistry(),
        level -> CompoundTag.CODEC.xmap(
                tag -> load(tag, java.util.Objects.requireNonNull(level).registryAccess()),
                data -> data.save(new CompoundTag(), java.util.Objects.requireNonNull(level).registryAccess())));

    public static ColonyDeathRegistry get(Level level) {
        return level.getServer().overworld()
                .getDataStorage()
                .computeIfAbsent(FACTORY);
    }

    private ColonyDeathRegistry() {}

    // ── 查询 ──

    public void add(DeathRecord record) {
        records.add(record);
        setDirty();
    }

    /** 移除一条记录（复活成功后调用）。 */
    public void remove(DeathRecord record) {
        records.remove(record);
        setDirty();
    }

    /** 范围内最近的死亡记录（3D 距离，含 Y）；无则 null。 */
    @Nullable
    public DeathRecord nearest(BlockPos pos, double range) {
        return DeathRecord.nearest(records, pos.getX(), pos.getY(), pos.getZ(), range);
    }

    /** 某小镇最近死去的死亡记录（按 deathTime 最新，不限位置）；{@code colonyId} 为 null 或无记录时返回 null。祭坛复活用。 */
    @Nullable
    public DeathRecord latestInColony(@Nullable UUID colonyId) {
        return DeathRecord.latestInColony(records, colonyId);
    }

    /** 某小镇待复活的所有死亡记录。colonyId 为 null 时返回空表。 */
    public List<DeathRecord> getRecordsInColony(@Nullable UUID colonyId) {
        if (colonyId == null) return List.of();
        List<DeathRecord> list = new ArrayList<>();
        for (DeathRecord r : records) {
            if (colonyId.equals(r.colonyId())) list.add(r);
        }
        return list;
    }

    /** 某小镇待复活的死亡记录条数（不等同于人口——被解雇者不留记录）。colonyId 为 null 时返回 0。 */
    public int countInColony(@Nullable UUID colonyId) {
        if (colonyId == null) return 0;
        int n = 0;
        for (DeathRecord r : records) {
            if (colonyId.equals(r.colonyId())) n++;
        }
        return n;
    }

    /** 按 npcId 查找该法师的待复活死亡记录（每个 NPC 同一时刻至多一条）；无则 null。NpcApi 复活用。 */
    @Nullable
    public DeathRecord getByNpcId(UUID npcId) {
        for (DeathRecord r : records) {
            if (npcId.equals(r.npcId())) return r;
        }
        return null;
    }

    // ── NBT ──

    /** SavedDataType 的 xmap 回调；26.1 的 SavedData 无 save 覆盖点。 */
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putInt("version", CURRENT_VERSION);
        ListTag list = new ListTag();
        for (DeathRecord r : records) {
            list.add(toNbt(r, registries));
        }
        tag.put(TAG_RECORDS, list);
        return tag;
    }

    private static ColonyDeathRegistry load(CompoundTag tag, HolderLookup.Provider registries) {
        ColonyDeathRegistry reg = new ColonyDeathRegistry();
        ListTag list = tag.getListOrEmpty(TAG_RECORDS);
        for (int i = 0; i < list.size(); i++) {
            DeathRecord r = fromNbt(list.getCompoundOrEmpty(i), registries);
            if (r != null) reg.records.add(r);
        }
        return reg;
    }

    private static CompoundTag toNbt(DeathRecord r, HolderLookup.Provider registries) {
        CompoundTag t = new CompoundTag();
        t.store("npcId", net.minecraft.core.UUIDUtil.CODEC, r.npcId());
        t.putString("name", r.name());
        t.putString("dimension", r.dimension());
        t.putInt("x", r.x());
        t.putInt("y", r.y());
        t.putInt("z", r.z());
        t.putLong("deathTime", r.deathTime());
        t.store("colonyId", net.minecraft.core.UUIDUtil.CODEC, r.colonyId());
        t.putInt("skinVariant", r.skinVariant());
        t.putInt("hatColor", r.hatColor());
        t.putBoolean("hasDefaultWand", r.hasDefaultWand());
        t.putFloat("maxHp", r.maxHp());
        t.putFloat("moveSpeed", r.moveSpeed());
        t.putFloat("spellPower", r.spellPower());
        t.putFloat("workSpeed", r.workSpeed());
        t.putFloat("spellSpeed", r.spellSpeed());
        t.putFloat("armorValue", r.armorValue());
        t.putFloat("maxMana", r.maxMana());
        if (!r.inventory().isEmpty()) {
            ListTag inv = new ListTag();
            for (ResourceStack s : r.inventory()) {
                CompoundTag item = new CompoundTag();
                item.putString("id", s.resource().id());
                item.putInt("amount", s.amount());
                inv.add(item);
            }
            t.put("inventory", inv);
        }
        if (!r.equippedMagic().isEmpty()) {
            ListTag magics = new ListTag();
            for (String id : r.equippedMagic()) {
                magics.add(StringTag.valueOf(id));
            }
            t.put("equippedMagic", magics);
        }
        if (r.preservedInventory() != null) {
            t.put("preservedInventory", r.preservedInventory().toNbt(registries));
        }
        t.putString("deathCause", r.deathCause());
        return t;
    }

    @Nullable
    private static DeathRecord fromNbt(CompoundTag t, HolderLookup.Provider registries) {
        if (!t.read("npcId", net.minecraft.core.UUIDUtil.CODEC).isPresent()) return null;
        List<ResourceStack> inv = new ArrayList<>();
        if (t.contains("inventory")) {
            ListTag list = t.getListOrEmpty("inventory");
            for (int i = 0; i < list.size(); i++) {
                CompoundTag item = list.getCompoundOrEmpty(i);
                String id = item.getStringOr("id", "");
                int amount = item.getIntOr("amount", 0);
                if (id.isEmpty() || amount <= 0) continue;
                inv.add(new ResourceStack(new ResourceId(id), amount));
            }
        }
        // 已装备魔法卷轴：旧存档无此字段 → 空（复活不恢复卷轴，行为同旧版）。默认空保证 NBT 兼容。
        List<String> equippedMagic = new ArrayList<>();
        if (t.contains("equippedMagic")) {
            ListTag list = t.getListOrEmpty("equippedMagic");
            for (int i = 0; i < list.size(); i++) {
                String id = list.getStringOr(i, "");
                if (!id.isEmpty()) equippedMagic.add(id);
            }
        }
        com.wsteam.wandscape.content.npc.data.PreservedInventory preservedInventory = null;
        if (t.contains("preservedInventory")) {
            preservedInventory = com.wsteam.wandscape.content.npc.data.PreservedInventory.fromNbt(
                    t.getCompoundOrEmpty("preservedInventory"), registries);
        }
        String deathCause = t.getStringOr("deathCause", "");
        return new DeathRecord(
                t.read("npcId", net.minecraft.core.UUIDUtil.CODEC).orElseThrow(),
                t.getStringOr("name", ""),
                t.getStringOr("dimension", ""),
                t.getIntOr("x", 0), t.getIntOr("y", 0), t.getIntOr("z", 0),
                t.getLongOr("deathTime", 0L),
                t.read("colonyId", net.minecraft.core.UUIDUtil.CODEC).orElseThrow(),
                t.getIntOr("skinVariant", 0),
                t.getIntOr("hatColor", 0),
                t.getBooleanOr("hasDefaultWand", false),
                t.getFloatOr("maxHp", 0.0f), t.getFloatOr("moveSpeed", 0.0f), t.getFloatOr("spellPower", 0.0f),
                t.getFloatOr("workSpeed", 0.0f), t.getFloatOr("spellSpeed", 0.0f), t.getFloatOr("armorValue", 0.0f),
                t.getFloatOr("maxMana", 0.0f),
                inv,
                equippedMagic,
                preservedInventory,
                deathCause);
    }
}
