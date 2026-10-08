package com.wsteam.wandscape.content.tourist.internal;
import com.wsteam.wandscape.content.task.component.Position;
import com.wsteam.wandscape.content.npc.data.MageResume;
import com.wsteam.wandscape.foundation.util.CharacterNames;

import com.wsteam.wandscape.content.tourist.data.Activity;
import com.wsteam.wandscape.content.tourist.data.Emotion;
import com.wsteam.wandscape.content.tourist.data.VisitMemory;
import com.wsteam.wandscape.foundation.registry.WandscapeConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import javax.annotation.Nullable;
import java.util.*;

/**
 * Data-side mirror of a {@code TouristEntity} that survives chunk unload.
 *
 * <p>Every tourist has exactly one shadow. While its position chunk is loaded
 * the physical entity is the live representation and the shadow mirrors it
 * (synced every sim step); while unloaded the {@link TouristSimSystem} advances
 * the shadow — constant-speed straight-line movement (no terrain, no pathfinding),
 * building interactions, cooldowns and departure — using the same SavedData-driven
 * economy code as the real AI.
 *
 * <p>Cooldowns are stored relative to {@link #simTick} (which mirrors the
 * entity's {@code tickCount} semantics), so they can be converted to entity ticks
 * on spawn and back on snapshot without absolute-clock portability issues.
 */
public final class TouristShadow implements TouristStateHost {

    // ── Identity / appearance ──
    private UUID touristId;
    private String touristName;
    private int skinVariant;
    private boolean mage;
    private float maxHp;
    private float moveSpeed;
    private float spellPower;
    private float workSpeed;
    private float spellSpeed;
    private float armorValue;
    private float maxMana;
    private boolean mageResumeStored;

    // ── Sim clock (mirrors entity tickCount for cooldown semantics) ──
    private int simTick;

    // ── Position (double for smooth constant-speed movement) ──
    private double posX;
    private double posY;
    private double posZ;

    // ── Movement state ──
    @Nullable
    private BlockPos commuteTarget;
    @Nullable
    private UUID targetBuildingId;
    @Nullable
    private String targetBuildingCategory;

    // ── Attributes ──
    private int energy;
    private int level;
    private int wallet;
    private int initialWallet;

    // ── 三条需求条（fill/need）＋ 画像 / 活动 / 停留 / 总旅费（Block 2）──
    private int comfortSat, magicSat, wonderSat;
    private int comfortNeed = 100, magicNeed = 100, wonderNeed = 100;
    @Nullable
    private Activity currentActivity;
    private int activityTicks;
    private int occupiedSpot = -1;
    /** sim 交互剩余时长（tick，>0 = 正在交互点做动作）。实体路径用 activityTicks，此为 sim 专用。 */
    private int interactTicksLeft;
    /** sim 排队中的 spot 下标（-1 = 未排队）。sim 专用。 */
    private int queueSpotIndex = -1;
    /** sim 排队已持续的 tick 数（超 TOURIST_QUEUE_WAIT_TOLERANCE_TICKS 放弃；setQueueSpotIndex 变更即清零）。 */
    private int queueTicks;
    private int nightsStayed;
    private long departureDeadline = Long.MAX_VALUE;
    private int travelFund;
    /** ATM 上次成功取现的 timeBase（simTick）时刻；0 = 从未取现。取现冷却起点。 */
    private int lastAtmWithdrawTime;

    @Nullable
    private UUID colonyId;

    // ── Hotel ──
    @Nullable
    private UUID checkedInBuildingId;
    private int hotelCheckinTime;
    /** Position to return to on morning wake-up (the pre-bed spot). */
    @Nullable
    private BlockPos wakeUpPos;

    // ── Visit state ──
    private final Set<UUID> visitedBuildings = new HashSet<>();
    private final List<VisitMemory> recentVisits = new ArrayList<>();
    private long arrivalTime;

    public TouristShadow() {
    }

    // ── Basic clock ──

    @Override
    public int timeBase() {
        return simTick;
    }

    /** Mirrors the entity's {@code tickCount}; used as the cooldown time base. */
    public int simTick() {
        return simTick;
    }

    public void advanceSimTick(int delta) {
        this.simTick += delta;
    }

    // ── Transient hydration flag (not persisted) ──
    // True while a live physical entity is driven by this shadow. Used to apply
    // shadow→entity once on the unloaded→loaded transition, then sync entity→shadow.

    private boolean hydrated;

    public boolean isHydrated() { return hydrated; }
    public void markHydrated() { this.hydrated = true; }
    public void markUnhydrated() { this.hydrated = false; }

    /** 每晨已醒标记的日历天（sim 晨起幂等：同一日历天只结算一次；-1 = 尚未醒过）。不持久化。 */
    private transient int wakeDay = -1;

    public int wakeDay() { return wakeDay; }
    public void setWakeDay(int d) { this.wakeDay = d; }

    // ── Transient night "no free hotel" latch (not persisted) ──
    // Mirrors the entity's TouristMoveGoal latch: once all hotels are full / a far
    // teleport fails one night, stop re-scanning every sim tick (SIM_INTERVAL=1) — no
    // checkouts at night, so a re-scan is wasted CPU. Cleared at day break by the sim.

    private final transient HotelRouteBackoff hotelRouteBackoff = new HotelRouteBackoff();

    public HotelRouteBackoff getHotelRouteBackoff() { return hotelRouteBackoff; }

    // ── Getters / setters ──

    public UUID getTouristId() { return touristId; }
    public void setTouristId(UUID id) { this.touristId = id; }

    /** Display name resolved to the current language (legacy literal names pass through). */
    public String getTouristName() {
        return com.wsteam.wandscape.foundation.util.CharacterNames.localizedString(touristName);
    }

    /** Raw name key (or legacy literal) — used when copying between entity and shadow. */
    public String getTouristNameKey() { return touristName; }

    public void setTouristName(String n) { this.touristName = n; }

    public int getSkinVariant() { return skinVariant; }
    public void setSkinVariant(int v) { this.skinVariant = v; }

    public boolean isMage() { return mage; }
    public void setMage(boolean m) { this.mage = m; }

    public float getMaxHp() { return maxHp; }
    public void setMaxHp(float v) { this.maxHp = v; }
    public float getMoveSpeed() { return moveSpeed; }
    public void setMoveSpeed(float v) { this.moveSpeed = v; }
    public float getSpellPower() { return spellPower; }
    public void setSpellPower(float v) { this.spellPower = v; }
    public float getWorkSpeed() { return workSpeed; }
    public void setWorkSpeed(float v) { this.workSpeed = v; }
    public float getSpellSpeed() { return spellSpeed; }
    public void setSpellSpeed(float v) { this.spellSpeed = v; }
    public float getArmor() { return armorValue; }
    public void setArmor(float v) { this.armorValue = v; }
    public float getMaxMana() { return maxMana; }
    public void setMaxMana(float v) { this.maxMana = v; }
    public boolean isMageResumeStored() { return mageResumeStored; }
    public void setMageResumeStored(boolean v) { this.mageResumeStored = v; }

    public double getPosX() { return posX; }
    public double getPosY() { return posY; }
    public double getPosZ() { return posZ; }
    public void setPosition(double x, double y, double z) { this.posX = x; this.posY = y; this.posZ = z; }

    @Nullable public BlockPos getCommuteTarget() { return commuteTarget; }
    public void setCommuteTarget(@Nullable BlockPos t) { this.commuteTarget = t; }

    @Nullable public UUID getTargetBuildingId() { return targetBuildingId; }
    public void setTargetBuildingId(@Nullable UUID id) { this.targetBuildingId = id; }

    @Nullable public String getTargetBuildingCategory() { return targetBuildingCategory; }
    public void setTargetBuildingCategory(@Nullable String c) { this.targetBuildingCategory = c; }

    public int getEnergy() { return energy; }
    public void setEnergy(int e) { this.energy = Math.clamp(e, 0, com.wsteam.wandscape.Config.TOURIST_MAX_ENERGY.get()); }

    // ── 三条需求条（fill/need）──

    @Override public int getComfortSat() { return comfortSat; }
    @Override public void setComfortSat(int v) { this.comfortSat = Math.clamp(v, 0, Math.max(0, comfortNeed)); }
    @Override public int getMagicSat() { return magicSat; }
    @Override public void setMagicSat(int v) { this.magicSat = Math.clamp(v, 0, Math.max(0, magicNeed)); }
    @Override public int getWonderSat() { return wonderSat; }
    @Override public void setWonderSat(int v) { this.wonderSat = Math.clamp(v, 0, Math.max(0, wonderNeed)); }
    @Override public int getComfortNeed() { return comfortNeed; }
    @Override public void setComfortNeed(int v) { this.comfortNeed = Math.max(1, v); }
    @Override public int getMagicNeed() { return magicNeed; }
    @Override public void setMagicNeed(int v) { this.magicNeed = Math.max(1, v); }
    @Override public int getWonderNeed() { return wonderNeed; }
    @Override public void setWonderNeed(int v) { this.wonderNeed = Math.max(1, v); }

    /** 满条 = 三条 ratio 全 1。 */
    @Override public boolean isFullySatisfied() {
        return comfortSat >= comfortNeed && magicSat >= magicNeed && wonderSat >= wonderNeed;
    }

    public int getLevel() { return level; }
    public void setLevel(int l) { this.level = Math.max(1, l); }
    public int getWallet() { return wallet; }
    public void setWallet(int w) { this.wallet = Math.max(0, w); }
    public int getInitialWallet() { return initialWallet; }
    public void setInitialWallet(int w) { this.initialWallet = Math.max(0, w); }

    /** Spend from the universal wallet; clamps at 0 if the amount exceeds the balance. */
    public void spendWallet(long amount) {
        this.wallet = (int) Math.max(0, (long) this.wallet - amount);
    }

    // ── 活动 / 停留 / 总旅费 ──

    @Nullable public Activity getCurrentActivity() { return currentActivity; }
    public void setCurrentActivity(@Nullable Activity a) { this.currentActivity = a; }
    public int getActivityTicks() { return activityTicks; }
    public void setActivityTicks(int t) { this.activityTicks = Math.max(0, t); }
    public int getOccupiedSpot() { return occupiedSpot; }
    public void setOccupiedSpot(int i) { this.occupiedSpot = i; }
    public int getInteractTicksLeft() { return interactTicksLeft; }
    public void setInteractTicksLeft(int t) { this.interactTicksLeft = Math.max(0, t); }
    public int getQueueSpotIndex() { return queueSpotIndex; }
    public void setQueueSpotIndex(int i) {
        this.queueSpotIndex = i;
        // 队改变（新排/离队）→ 排队计时清零，保证超时从本次入队重新起算
        this.queueTicks = 0;
    }
    public int getQueueTicks() { return queueTicks; }
    public void setQueueTicks(int t) { this.queueTicks = t; }
    public int getNightsStayed() { return nightsStayed; }
    public void setNightsStayed(int n) { this.nightsStayed = Math.max(0, n); }
    public long getDepartureDeadline() { return departureDeadline; }
    public void setDepartureDeadline(long t) { this.departureDeadline = t; }
    public int getTravelFund() { return travelFund; }
    public void setTravelFund(int v) { this.travelFund = Math.max(0, v); }

    public int getLastAtmWithdrawTime() { return lastAtmWithdrawTime; }
    public void setLastAtmWithdrawTime(int t) { this.lastAtmWithdrawTime = t; }

    /** 游客当前位置（视野过滤用；影子坐标）。 */
    @Override
    public BlockPos touristPos() { return new BlockPos((int) posX, (int) posY, (int) posZ); }

    @Nullable public UUID getColonyId() { return colonyId; }
    public void setColonyId(@Nullable UUID id) { this.colonyId = id; }

    @Nullable public UUID getCheckedInBuildingId() { return checkedInBuildingId; }
    public void setCheckedInBuildingId(@Nullable UUID id) { this.checkedInBuildingId = id; }
    public int getHotelCheckinTime() { return hotelCheckinTime; }
    public void setHotelCheckinTime(int t) { this.hotelCheckinTime = t; }
    @Nullable public BlockPos getWakeUpPos() { return wakeUpPos; }
    public void setWakeUpPos(@Nullable BlockPos pos) { this.wakeUpPos = pos; }

    public Set<UUID> getVisitedBuildings() { return visitedBuildings; }
    public boolean hasVisitedBuilding(UUID id) { return visitedBuildings.contains(id); }
    public void addVisitedBuilding(UUID id) { visitedBuildings.add(id); }

    public void addVisitMemory(VisitMemory memory) {
        if (recentVisits.size() >= 24) {
            recentVisits.remove(0);
        }
        recentVisits.add(memory);
    }

    public void clearRecentVisits() { recentVisits.clear(); }

    public List<VisitMemory> getRecentVisits() { return List.copyOf(recentVisits); }

    public long getArrivalTime() { return arrivalTime; }
    public void setArrivalTime(long t) { this.arrivalTime = t; }

    // ── NBT ──

    public CompoundTag save(CompoundTag tag) {
        tag.store("id", net.minecraft.core.UUIDUtil.CODEC, touristId);
        tag.putString("name", touristName);
        tag.putInt("skin", skinVariant);
        tag.putBoolean("mage", mage);
        tag.putFloat("maxHp", maxHp);
        tag.putFloat("moveSpeed", moveSpeed);
        tag.putFloat("spellPower", spellPower);
        tag.putFloat("workSpeed", workSpeed);
        tag.putFloat("spellSpeed", spellSpeed);
        tag.putFloat("armorValue", armorValue);
        tag.putFloat("maxMana", maxMana);
        tag.putBoolean("mageResume", mageResumeStored);
        tag.putInt("simTick", simTick);
        tag.putDouble("x", posX);
        tag.putDouble("y", posY);
        tag.putDouble("z", posZ);
        if (commuteTarget != null) tag.putLong("commute", commuteTarget.asLong());
        if (targetBuildingId != null) tag.store("target", net.minecraft.core.UUIDUtil.CODEC, targetBuildingId);
        if (targetBuildingCategory != null) tag.putString("targetCat", targetBuildingCategory);
        tag.putInt("energy", energy);
        tag.putInt("level", level);
        tag.putInt("wallet", wallet);
        tag.putInt("initialWallet", initialWallet);

        // ── 三条需求条 / 活动 / 停留 / 总旅费（Block 2）──
        tag.putInt("comfortSat", comfortSat);
        tag.putInt("magicSat", magicSat);
        tag.putInt("wonderSat", wonderSat);
        tag.putInt("comfortNeed", comfortNeed);
        tag.putInt("magicNeed", magicNeed);
        tag.putInt("wonderNeed", wonderNeed);
        if (currentActivity != null) tag.putString("currentActivity", currentActivity.name());
        tag.putInt("activityTicks", activityTicks);
        tag.putInt("occupiedSpot", occupiedSpot);
        tag.putInt("nightsStayed", nightsStayed);
        tag.putLong("departureDeadline", departureDeadline);
        tag.putInt("travelFund", travelFund);
        tag.putInt("lastAtmWithdrawTime", lastAtmWithdrawTime);

        if (colonyId != null) tag.store("colony", net.minecraft.core.UUIDUtil.CODEC, colonyId);
        if (checkedInBuildingId != null) tag.store("hotel", net.minecraft.core.UUIDUtil.CODEC, checkedInBuildingId);
        tag.putInt("hotelCheckin", hotelCheckinTime);
        if (wakeUpPos != null) tag.putLong("wakeUpPos", wakeUpPos.asLong());

        ListTag visited = new ListTag();
        for (UUID id : visitedBuildings) {
            CompoundTag e = new CompoundTag();
            e.store("id", net.minecraft.core.UUIDUtil.CODEC, id);
            visited.add(e);
        }
        tag.put("visited", visited);

        ListTag visits = new ListTag();
        for (VisitMemory v : recentVisits) {
            CompoundTag vt = new CompoundTag();
            vt.putString("buildingTypeId", v.buildingTypeId());
            vt.putString("buildingDisplayName", v.buildingDisplayName());
            vt.putString("category", v.category());
            vt.putLong("gameTime", v.gameTime());
            vt.putInt("comfortDelta", v.comfortDelta());
            vt.putInt("magicDelta", v.magicDelta());
            vt.putInt("wonderDelta", v.wonderDelta());
            vt.putInt("energyDelta", v.energyDelta());
            vt.putString("whatHappened", v.whatHappened());
            visits.add(vt);
        }
        tag.put("visits", visits);

        tag.putLong("arrival", arrivalTime);
        return tag;
    }

    public static TouristShadow load(CompoundTag tag) {
        TouristShadow s = new TouristShadow();
        s.touristId = tag.read("id", net.minecraft.core.UUIDUtil.CODEC).orElseThrow();
        s.touristName = tag.getStringOr("name", "");
        s.skinVariant = tag.getIntOr("skin", 0);
        s.mage = tag.getBooleanOr("mage", false);
        s.maxHp = tag.getFloatOr("maxHp", 0.0F);
        s.moveSpeed = tag.getFloatOr("moveSpeed", 0.0F);
        s.spellPower = tag.getFloatOr("spellPower", 0.0F);
        s.workSpeed = tag.getFloatOr("workSpeed", 0.0F);
        s.spellSpeed = tag.getFloatOr("spellSpeed", 0.0F);
        s.armorValue = tag.getFloatOr("armorValue", 0.0F);
        s.maxMana = tag.getFloatOr("maxMana", 0.0F);
        s.mageResumeStored = tag.getBooleanOr("mageResume", false);
        s.simTick = tag.getIntOr("simTick", 0);
        s.posX = tag.getDoubleOr("x", 0.0D);
        s.posY = tag.getDoubleOr("y", 0.0D);
        s.posZ = tag.getDoubleOr("z", 0.0D);
        s.commuteTarget = tag.contains("commute") ? BlockPos.of(tag.getLongOr("commute", 0L)) : null;
        s.targetBuildingId = tag.read("target", net.minecraft.core.UUIDUtil.CODEC).isPresent() ? tag.read("target", net.minecraft.core.UUIDUtil.CODEC).orElseThrow() : null;
        s.targetBuildingCategory = tag.contains("targetCat") ? tag.getStringOr("targetCat", "") : null;
        s.energy = Math.clamp(tag.getIntOr("energy", 0), 0, com.wsteam.wandscape.Config.TOURIST_MAX_ENERGY.get());
        s.level = Math.max(1, tag.getIntOr("level", 0));
        s.wallet = Math.max(0, tag.getIntOr("wallet", 0));
        s.initialWallet = Math.max(0, tag.getIntOr("initialWallet", 0));

        // ── 三条需求条 / 活动 / 停留 / 总旅费（Block 2；旧档无 key 走字段默认）──
        if (tag.contains("comfortNeed")) s.comfortNeed = Math.max(1, tag.getIntOr("comfortNeed", 0));
        if (tag.contains("magicNeed")) s.magicNeed = Math.max(1, tag.getIntOr("magicNeed", 0));
        if (tag.contains("wonderNeed")) s.wonderNeed = Math.max(1, tag.getIntOr("wonderNeed", 0));
        s.comfortSat = Math.clamp(tag.getIntOr("comfortSat", 0), 0, s.comfortNeed);
        s.magicSat = Math.clamp(tag.getIntOr("magicSat", 0), 0, s.magicNeed);
        s.wonderSat = Math.clamp(tag.getIntOr("wonderSat", 0), 0, s.wonderNeed);
        if (tag.contains("currentActivity")) {
            try { s.currentActivity = Activity.valueOf(tag.getStringOr("currentActivity", "")); }
            catch (IllegalArgumentException e) { s.currentActivity = null; }
        }
        s.activityTicks = Math.max(0, tag.getIntOr("activityTicks", 0));
        s.occupiedSpot = tag.getIntOr("occupiedSpot", 0);
        s.nightsStayed = Math.max(0, tag.getIntOr("nightsStayed", 0));
        if (tag.contains("departureDeadline")) s.departureDeadline = tag.getLongOr("departureDeadline", 0L);
        if (tag.contains("travelFund")) s.travelFund = Math.max(0, tag.getIntOr("travelFund", 0));
        if (tag.contains("lastAtmWithdrawTime")) s.lastAtmWithdrawTime = tag.getIntOr("lastAtmWithdrawTime", 0);

        s.colonyId = tag.read("colony", net.minecraft.core.UUIDUtil.CODEC).isPresent() ? tag.read("colony", net.minecraft.core.UUIDUtil.CODEC).orElseThrow() : null;
        s.checkedInBuildingId = tag.read("hotel", net.minecraft.core.UUIDUtil.CODEC).isPresent() ? tag.read("hotel", net.minecraft.core.UUIDUtil.CODEC).orElseThrow() : null;
        s.hotelCheckinTime = tag.getIntOr("hotelCheckin", 0);
        s.wakeUpPos = tag.contains("wakeUpPos") ? BlockPos.of(tag.getLongOr("wakeUpPos", 0L)) : null;

        if (tag.getList("visited").isPresent()) {
            ListTag visited = tag.getListOrEmpty("visited");
            for (int i = 0; i < visited.size(); i++) {
                CompoundTag e = visited.getCompoundOrEmpty(i);
                if (e.read("id", net.minecraft.core.UUIDUtil.CODEC).isPresent()) s.visitedBuildings.add(e.read("id", net.minecraft.core.UUIDUtil.CODEC).orElseThrow());
            }
        }

        if (tag.getList("visits").isPresent()) {
            ListTag visits = tag.getListOrEmpty("visits");
            for (int i = 0; i < visits.size(); i++) {
                CompoundTag vt = visits.getCompoundOrEmpty(i);
                int comfortDelta = vt.getIntOr("comfortDelta", 0);
                int magicDelta = vt.getIntOr("magicDelta", 0);
                int wonderDelta = vt.getIntOr("wonderDelta", 0);
                s.recentVisits.add(new VisitMemory(
                        vt.getStringOr("buildingTypeId", ""),
                        vt.getStringOr("buildingDisplayName", ""),
                        vt.getStringOr("category", ""),
                        vt.getLongOr("gameTime", 0L),
                        comfortDelta, magicDelta, wonderDelta,
                        vt.getIntOr("energyDelta", 0),
                        vt.getStringOr("whatHappened", ""),
                        Emotion.fromDelta(comfortDelta + magicDelta + wonderDelta)));
            }
        }

        s.arrivalTime = tag.getLongOr("arrival", 0L);
        return s;
    }
}
