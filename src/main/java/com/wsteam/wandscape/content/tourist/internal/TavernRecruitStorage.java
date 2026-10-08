package com.wsteam.wandscape.content.tourist.internal;
import com.wsteam.wandscape.content.task.ecs.World;

import com.wsteam.wandscape.content.npc.data.MageResume;
import com.wsteam.wandscape.foundation.log.Log;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Persists mage tourist resumes whose three bars were full.
 * Max 5 entries per colony, oldest evicted on overflow.
 *
 * <p>Stored as world SavedData under "wandscape_tavern_recruits".
 */
public class TavernRecruitStorage extends SavedData {
    private static final String TAG = "TavernRecruitStorage";
    private static final String DATA_NAME = "wandscape_tavern_recruits";
    private static final int MAX_PER_COLONY = 5;

    private final Map<UUID, List<MageResume>> colonyResumes = new ConcurrentHashMap<>();
    /** colonyId → 酒馆「招募 NPC」累计成功次数（首次免费，之后每次扣元素）。 */
    private final Map<UUID, Integer> recruitCounts = new ConcurrentHashMap<>();

    private TavernRecruitStorage() {}

    public static TavernRecruitStorage getOrCreate(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(
                new SavedDataType<>(
                        net.minecraft.resources.Identifier.fromNamespaceAndPath("wandscape", DATA_NAME),
                        dataLevel -> new TavernRecruitStorage(),
                        dataLevel -> CompoundTag.CODEC.xmap(
                                tag -> load(tag, java.util.Objects.requireNonNull(dataLevel).registryAccess()),
                                data -> data.save(new CompoundTag(), java.util.Objects.requireNonNull(dataLevel).registryAccess()))));
    }

    /** Add a mage resume to the colony's recruitment list. Evicts oldest if over capacity. */
    public void addResume(UUID colonyId, MageResume resume) {
        List<MageResume> list = colonyResumes.computeIfAbsent(colonyId, k -> new ArrayList<>());
        // Deduplicate: if a resume for the same tourist name is already present, update it rather than duplicating
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).touristName().equals(resume.touristName())) {
                list.set(i, resume);
                setDirty();
                Log.info(TAG, "[Tourist] Updated existing mage resume for colony {}: {} (Lv.{})",
                        shortId(colonyId), resume.touristName(), resume.level());
                return;
            }
        }
        list.add(resume);
        while (list.size() > MAX_PER_COLONY) {
            MageResume removed = list.remove(0);
        }
        setDirty();
        Log.info(TAG, "[Tourist] Mage resume stored for colony {}: {} (Lv.{})",
                shortId(colonyId), resume.touristName(), resume.level());
    }

    /** Returns the list of mage resumes for a colony (newest last). */
    public List<MageResume> getResumes(UUID colonyId) {
        List<MageResume> list = colonyResumes.get(colonyId);
        return list != null ? List.copyOf(list) : List.of();
    }

    /** Remove a resume by index. Returns true if removed. */
    public boolean removeResume(UUID colonyId, int index) {
        List<MageResume> list = colonyResumes.get(colonyId);
        if (list == null || index < 0 || index >= list.size()) return false;
        list.remove(index);
        if (list.isEmpty()) colonyResumes.remove(colonyId);
        setDirty();
        return true;
    }

    /** Remove and return the resume at the given index, or null. */
    @Nullable
    public MageResume takeResume(UUID colonyId, int index) {
        List<MageResume> list = colonyResumes.get(colonyId);
        if (list == null || index < 0 || index >= list.size()) return null;
        MageResume resume = list.remove(index);
        if (list.isEmpty()) colonyResumes.remove(colonyId);
        setDirty();
        return resume;
    }

    // ── 招募计数（每小镇「招募 NPC」次数，首次免费） ──

    /** 小镇累计成功招募 NPC 的次数。 */
    public int getRecruitCount(UUID colonyId) {
        return recruitCounts.getOrDefault(colonyId, 0);
    }

    /** 记录一次成功招募。 */
    public void incrementRecruitCount(UUID colonyId) {
        recruitCounts.merge(colonyId, 1, Integer::sum);
        setDirty();
    }

    // ── SavedData serialization ──

    private static final String TAG_COLONIES = "colonies";
    private static final String TAG_COLONY_ID = "colonyId";
    private static final String TAG_RESUMES = "resumes";
    private static final String TAG_NAME = "name";
    private static final String TAG_LEVEL = "level";
    private static final String TAG_MAX_HP = "maxHp";
    private static final String TAG_MOVE_SPEED = "moveSpeed";
    private static final String TAG_SPELL_POWER = "spellPower";
    private static final String TAG_WORK_SPEED = "workSpeed";
    private static final String TAG_SPELL_SPEED = "spellSpeed";
    private static final String TAG_ARMOR_VALUE = "armorValue";
    private static final String TAG_MAX_MANA = "maxMana";
    private static final String TAG_SKIN_VARIANT = "skinVariant";
    private static final String TAG_TIMESTAMP = "timestamp";
    private static final String TAG_RECRUIT_COUNTS = "recruitCounts";
    private static final String TAG_RECRUIT_COUNT = "count";

    static TavernRecruitStorage load(CompoundTag tag, HolderLookup.Provider provider) {
        TavernRecruitStorage storage = new TavernRecruitStorage();
        ListTag colonies = tag.getListOrEmpty(TAG_COLONIES);
        for (int i = 0; i < colonies.size(); i++) {
            CompoundTag colonyTag = colonies.getCompoundOrEmpty(i);
            UUID colonyId = colonyTag.read(TAG_COLONY_ID, net.minecraft.core.UUIDUtil.CODEC).orElseThrow();
            ListTag resumesTag = colonyTag.getListOrEmpty(TAG_RESUMES);
            List<MageResume> resumes = new ArrayList<>();
            for (int j = 0; j < resumesTag.size(); j++) {
                CompoundTag rt = resumesTag.getCompoundOrEmpty(j);
                resumes.add(new MageResume(
                        rt.getStringOr(TAG_NAME, ""),
                        rt.getIntOr(TAG_LEVEL, 0),
                        rt.getFloatOr(TAG_MAX_HP, 0.0F),
                        rt.getFloatOr(TAG_MOVE_SPEED, 0.0F),
                        rt.getFloatOr(TAG_SPELL_POWER, 0.0F),
                        rt.getFloatOr(TAG_WORK_SPEED, 0.0F),
                        rt.getFloatOr(TAG_SPELL_SPEED, 0.0F),
                        rt.getFloatOr(TAG_ARMOR_VALUE, 0.0F),
                        rt.getFloatOr(TAG_MAX_MANA, 0.0F),
                        rt.getIntOr(TAG_SKIN_VARIANT, 0),
                        rt.getLongOr(TAG_TIMESTAMP, 0L)));
            }
            storage.colonyResumes.put(colonyId, resumes);
        }
        ListTag counts = tag.getListOrEmpty(TAG_RECRUIT_COUNTS);
        for (int i = 0; i < counts.size(); i++) {
            CompoundTag ct = counts.getCompoundOrEmpty(i);
            storage.recruitCounts.put(ct.read(TAG_COLONY_ID, net.minecraft.core.UUIDUtil.CODEC).orElseThrow(), ct.getIntOr(TAG_RECRUIT_COUNT, 0));
        }
        return storage;
    }

    public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        ListTag colonies = new ListTag();
        for (var entry : colonyResumes.entrySet()) {
            CompoundTag colonyTag = new CompoundTag();
            colonyTag.store(TAG_COLONY_ID, net.minecraft.core.UUIDUtil.CODEC, entry.getKey());
            ListTag resumesTag = new ListTag();
            for (MageResume r : entry.getValue()) {
                CompoundTag rt = new CompoundTag();
                rt.putString(TAG_NAME, r.touristName());
                rt.putInt(TAG_LEVEL, r.level());
                rt.putFloat(TAG_MAX_HP, r.maxHp());
                rt.putFloat(TAG_MOVE_SPEED, r.moveSpeed());
                rt.putFloat(TAG_SPELL_POWER, r.spellPower());
                rt.putFloat(TAG_WORK_SPEED, r.workSpeed());
                rt.putFloat(TAG_SPELL_SPEED, r.spellSpeed());
                rt.putFloat(TAG_ARMOR_VALUE, r.armorValue());
                rt.putFloat(TAG_MAX_MANA, r.maxMana());
                rt.putInt(TAG_SKIN_VARIANT, r.skinVariant());
                rt.putLong(TAG_TIMESTAMP, r.timestamp());
                resumesTag.add(rt);
            }
            colonyTag.put(TAG_RESUMES, resumesTag);
            colonies.add(colonyTag);
        }
        tag.put(TAG_COLONIES, colonies);
        ListTag counts = new ListTag();
        for (var entry : recruitCounts.entrySet()) {
            CompoundTag ct = new CompoundTag();
            ct.store(TAG_COLONY_ID, net.minecraft.core.UUIDUtil.CODEC, entry.getKey());
            ct.putInt(TAG_RECRUIT_COUNT, entry.getValue());
            counts.add(ct);
        }
        tag.put(TAG_RECRUIT_COUNTS, counts);
        return tag;
    }

    private static String shortId(UUID id) {
        return id.toString().substring(0, 8);
    }
}
