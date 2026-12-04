package com.wsteam.wandscape.content.npc.entity;
import com.wsteam.wandscape.content.npc.component.EquippedMagicComponent;
import com.wsteam.wandscape.content.npc.component.CastStrategyComponent;
import com.wsteam.wandscape.content.npc.component.MagicState;
import com.wsteam.wandscape.content.task.component.TaskExecutor;
import com.wsteam.wandscape.content.task.component.ColonyMember;
import com.wsteam.wandscape.content.task.component.NavigationState;
import com.wsteam.wandscape.content.npc.attributes.NpcAttributes;

import com.wsteam.wandscape.Wandscape;
import com.wsteam.wandscape.Config;
import com.wsteam.wandscape.compat.ironspellbooks.IronSpellsCompat;
import com.wsteam.wandscape.content.warehouse.ColonyItemBank;
// core.component wildcard replaced
import com.wsteam.wandscape.content.task.ecs.World;
import com.wsteam.wandscape.content.npc.attributes.NpcAttributes.AttributeType;
import com.wsteam.wandscape.content.colony.roster.ColonyRole;
import com.wsteam.wandscape.content.npc.types.FollowAttackDecision;
import com.wsteam.wandscape.content.npc.types.FriendlyForce;
import com.wsteam.wandscape.content.npc.WandscapeAttributes;
import com.wsteam.wandscape.content.npc.worker.ColonyWorker;
import com.wsteam.wandscape.foundation.nav.WandscapeNavigation;
import com.wsteam.wandscape.content.magic.data.MagicDef;
import com.wsteam.wandscape.content.magic.internal.MagicCaster;
import com.wsteam.wandscape.content.magic.internal.MagicSpellExecutors;
import com.wsteam.wandscape.content.magic.internal.SpellbookLoader;
import com.wsteam.wandscape.content.items.magic.SpellItem;
import com.wsteam.wandscape.content.npc.NpcMenu;
import com.wsteam.wandscape.content.npc.internal.EntityComponentBridge;
import com.wsteam.wandscape.content.npc.network.NpcDataPacket;
import com.wsteam.wandscape.api.NpcInteractHook;
import com.wsteam.wandscape.content.tourist.entity.ColonyVisitor;
import com.wsteam.wandscape.content.tourist.entity.PlayerLike;
import com.wsteam.wandscape.foundation.log.Log;
import com.wsteam.wandscape.foundation.log.LogCategory;
import com.wsteam.wandscape.api.WandscapeApis;
import com.wsteam.wandscape.api.ColonyApi;
import com.wsteam.wandscape.api.FriendlyForceApi;
import com.wsteam.wandscape.content.task.boundary.WandscapeRitualOps;
import com.wsteam.wandscape.content.task.engine.pool.GlobalTask;
import com.wsteam.wandscape.content.task.runtime.ExecutorState;
import com.wsteam.wandscape.content.task.runtime.NpcTaskPackage;
import com.wsteam.wandscape.content.task.runtime.TaskRuntime;
import com.wsteam.wandscape.content.task.types.GridPos;
import com.wsteam.wandscape.content.task.types.RitualId;
import com.wsteam.wandscape.foundation.networking.Net;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.entity.animal.SnowGolem;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.OpenDoorGoal;
import net.minecraft.world.entity.ai.goal.RandomStrollGoal;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.entity.ai.util.DefaultRandomPos;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;

import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Stream;

/**
 * A colony NPC — the MC-layer shell for an ECS-driven task executor.
 *
 * <p>Architecture: the NPC entity provides appearance, pathfinding, and NBT
 * persistence. All logic (mana, scheduling, task execution) is driven by the
 * core engine via ECS components. An {@link EntityComponentBridge} maintains
 * the bidirectional mapping between this entity and its ECS counterpart.
 *
 * <p>Stage 2 (V1 minimal): basic idle AI, no task-driven movement.
 * Subsequent stages add stuck detection, death/grave, house binding, etc.
 */
public class WandscapeNpc extends PathfinderMob implements PlayerLike, ColonyWorker {

    private static final String TAG = "WandscapeNpc";

    /** Lateral sway direction random-check interval (ticks). */
    private static final int GUARD_SWAY_FLIP_TICKS = 20;

    // ============================================================
    // Engine bridge (public for same-module cross-package access)
    // ============================================================

    /** ECS World entity ID — assigned by EntityComponentBridge on join. */
    public long ecsEntityId = -1;

    /** Colony membership. Stage 2: placeholder UUID. Stage 4: real colony. */
    public UUID colonyId = EntityComponentBridge.PLACEHOLDER_COLONY;

    // ============================================================
    // Attributes (stored in vanilla AttributeMap)
    // ============================================================

    public float getBaseAttributeValue(AttributeType type) {
        Holder<Attribute> attr = WandscapeAttributes.toVanilla(type);
        if (attr == null) return 1.0f;
        var inst = getAttribute(attr);
        return inst != null ? (float) inst.getBaseValue() : 1.0f;
    }

    public void setBaseAttributeValue(AttributeType type, float value) {
        Holder<Attribute> attr = WandscapeAttributes.toVanilla(type);
        if (attr == null) return;
        var inst = getAttribute(attr);
        if (inst != null) {
            inst.setBaseValue(value);
            if (type == AttributeType.MAX_HP && getHealth() > value) {
                setHealth(value);
            }
        }
    }

    public float getEffectiveAttribute(AttributeType type) {
        Holder<Attribute> attr = WandscapeAttributes.toVanilla(type);
        if (attr == null) return 1.0f;
        var inst = getAttribute(attr);
        return inst != null ? (float) inst.getValue() : 1.0f;
    }

    public float getEffectiveArmorValue() {
        return (float) getAttributeValue(Attributes.ARMOR);
    }

    // ============================================================
    // ColonyWorker — ECS 任务链的实体解析缝（见 ColonyWorker javadoc）
    // 全部委托既有实现，行为与改造前完全一致。
    // ============================================================

    @Override
    public Mob entity() {
        return this;
    }

    @Override
    public UUID workerId() {
        return getUUID();
    }

    @Override
    public UUID colonyId() {
        return colonyId;
    }

    @Override
    public boolean isNavigationDone() {
        return getNavigation().isDone();
    }

    @Override
    public boolean moveTo(BlockPos target, double speed) {
        // 与改造前 NavigationSystem.startPathfinding / tickPathfinding 的调法逐字一致：
        // 方块中心 (x+0.5, y+1, z+0.5)。
        boolean ok = getNavigation().moveTo(
                target.getX() + 0.5, target.getY() + 1, target.getZ() + 0.5, speed);
        if (!ok) {
            // 诊断：moveTo 返回 false（createPath 未找到路径）。打失败瞬间状态定位根因。
            // 从 NavigationSystem 挪到这里——两边的移动机制不同，诊断字段也不同。
            var path = getNavigation().getPath();
            com.wsteam.wandscape.foundation.log.Log.debug(
                    com.wsteam.wandscape.foundation.log.LogCategory.NPC, "nav",
                    "NPC {} moveTo FAIL dest=({},{},{}) from=({},{},{}) "
                            + "onGround={} y={} stepH={} loaded={} pathNodes={}",
                    getUUID().toString().substring(0, 8),
                    target.getX(), target.getY(), target.getZ(),
                    getBlockX(), getBlockY(), getBlockZ(),
                    onGround(), getY(), maxUpStep(), level().isLoaded(target),
                    path != null ? path.getNodeCount() : -1);
        }
        return ok;
    }

    @Override
    public void stopNavigation() {
        getNavigation().stop();
    }

    @Override
    public boolean tryEscapeCast(String magicId, int baseCooldown, int manaCost, int lockTicks) {
        return tryCastSpell(magicId, baseCooldown, manaCost, lockTicks);
    }

    @Override
    public void markEscapeChanneling(long gameTime, int ticks) {
        markTeleportChanneling(gameTime, ticks);
    }

    /** 本模组法师恒可承担需要施法的任务（守卫 / 祭坛）。 */
    @Override
    public boolean canCastColonyMagic() {
        return true;
    }

    /** 任务面板标签：法师（第三方工作者用 ColonyWorker 的默认值 "worker"）。 */
    @Override
    public String panelKind() {
        return "npc";
    }

    // ============================================================
    // 魔力值 + 每魔法独立 CD + 施法互斥锁（纯逻辑在 core/component/MagicState）
    // 魔力上限 = 第 7 属性 MAX_MANA（vanilla 属性权威，getEffectiveAttribute 读取）
    // ============================================================

    public final MagicState magic = new MagicState();

    /** 已装备魔法容器（按分类 4 桶、每桶 ≤3，桶内=类内优先级）。决策层已知表来源。 */
    public final EquippedMagicComponent equippedMagic = new EquippedMagicComponent();

    /** 载荷是否从存档读出（区分「从未拥有载荷→种默认」与「有意清空载荷→保持空」）。 */
    private boolean spellbookLoaded;

    /** 施法策略（玩家可控：预设 + 自定义优先级）。GuardCombat 经 CastBrain.resolvePriority 消费。 */
    public final CastStrategyComponent castStrategy = new CastStrategyComponent();

    /** 当前魔力。 */
    public float getCurrentMana() {
        return magic.getMana();
    }

    /** 魔力上限（第 7 属性有效值）。 */
    public float getMaxMana() {
        return getEffectiveAttribute(AttributeType.MAX_MANA);
    }

    /**
     * 该法师是否天生固有某特殊魔法（{@link MagicDef#SPECIAL_SPELLS}：heal/teleport）。
     * 特殊魔法不进装备槽、不进 L1 决策表，只在特殊情形由系统触发（L0 紧急奶 / 脱战自奶 /
     * 导航回退传送）——故所有小镇 NPC 默认都会，与 {@code equippedMagic} 无关。
     */
    public boolean knowsSpecialSpell(String magicId) {
        return MagicDef.SPECIAL_SPELLS.contains(magicId);
    }

    /**
     * 原子施放门控：互斥锁 + 该魔法独立 CD + 固定魔力消耗，全满足才成功。
     * 成功后占用 {@code lockDurationTicks} 的施法互斥锁；CD 在锁占用期间冻结、锁释放后
     * 才开始倒计时（施法时间不计入 CD），CD 基础值按 SPELL_SPEED 缩短（向上取整）。
     */
    public boolean tryCastSpell(String magicId, int baseCooldown, int manaCost, int lockDurationTicks) {
        boolean ok = magic.tryCast(magicId, baseCooldown, manaCost, lockDurationTicks,
                getEffectiveAttribute(AttributeType.SPELL_SPEED));
        if (ok && lockDurationTicks > 0) {
            startManualCast(lockDurationTicks);
        }
        return ok;
    }

    /**
     * 祭坛施法门控：扣蓝 + 占互斥锁，不设置本 NPC 的每魔法 CD
     * （祭坛 CD 按建筑独立存放，见 {@code MagicState#tryAltarCast}）。
     */
    public boolean tryAltarCast(int manaCost, int lockDurationTicks) {
        return magic.tryAltarCast(manaCost, lockDurationTicks);
    }

    /**
     * 该生物当前是否应视为可**索敌**的敌对目标（NPC 目标选择唯一入口，仅用于锁定目标）：
     * 普通敌对生物（{@link Enemy} 且非中立）恒是；中立生物（{@link NeutralMob}——末影人/僵尸猪人
     * 等既属 Enemy 又属 NeutralMob）仅在**发怒且怒火指向玩家或小镇成员**（NPC/村民）时才算——
     * 平时和平状态绝不主动索敌；对其它怪物发怒（如被骷髅打伤）也不算小镇威胁。
     * 注意：这只是「索敌」判定。光束/法术伤害走 {@link #canBeamHurt}（非友军皆可结算），
     * 战斗中可能误伤到正好在束内/溅射范围内的和平中立生物——这是有意的。
     */
    public static boolean isHostileTarget(LivingEntity target, ServerLevel level) {
        if (!(target instanceof Enemy)) return false;
        if (!(target instanceof NeutralMob neutral) || !neutral.isAngry()) return true;
        if (neutral.isAngryAtAllPlayers(level)) return true;
        UUID angerAt = neutral.getPersistentAngerTarget();
        if (angerAt == null) return false;
        Entity e = level.getEntity(angerAt);
        return e instanceof Player || e instanceof WandscapeNpc || e instanceof Villager;
    }

    /**
     * 该法师的魔法光束能伤害的目标判定钩子——**友军名单管辖**：友军（与本镇互为友军的镇 NPC/
     * 其铁魔法随从/游客 + 花名册上该镇的玩家及其宠物·守护召唤·随从；PVP 关闭时玩家侧恒友军）以外的
     * 一切实体都能伤害，见 {@link #isFriendlyForce}。与
     * {@link #isHostileTarget}（主动索敌，仍仅 Enemy）分开：战斗中 NPC 不会主动锁定非敌对
     * 生物，但一旦交战（跟随玩家攻击的目标 / 受击反击 / 守卫对怪），光束/陨石溅射对束内
     * 非友军一律结算伤害。敌对法师等子类覆盖为「非友军 或 生存玩家」，用于实战测试。
     * 光束伤害（{@code MagicBeamEntity}）、SPELL_POWER 倍率（{@code NpcSpellPowerHandler}）
     * 与战斗快照敌数（{@code GuardCombat}）统一走此钩子，边界唯一。
     */
    public boolean canBeamHurt(LivingEntity target) {
        return !isFriendlyForce(target);
    }

    /**
     * 目标是否属于本 NPC 所在殖民地的友军名单（派生）：与本镇互为友军的镇 NPC/其铁魔法随从/游客 +
     * 花名册上该镇的玩家（OWNER/MANAGER/MEMBER/ALLY 四档一视同仁）及其宠物·守护召唤·随从
     * （PVP 关闭时玩家侧恒友军）。友军不记仇、不受本 NPC 任何攻击伤害——仇恨记录
     * （{@code SelfDefenseHandler}）与伤害判定（{@link #canBeamHurt} / {@code NpcSpellPowerHandler}
     * 伤害入口）统一走此方法，边界唯一。
     */
    public boolean isFriendlyForce(LivingEntity other) {
        return isFriendlyForce(other, colonyId);
    }

    /**
     * 目标是否属于指定殖民地的友军名单（静态重载，供自身实例委托与玩家权杖 PvP/误点校验用）。
     * 与实例版本同一套派生规则，只是殖民地显式传入——权限校验处（如敌对权杖拒绝标记盟友）无需
     * 依赖某个具体 NPC 实例。镇际关系按 {@link FriendlyForce#linked}（对称）；PVP 开启
     * （{@code Config.PVP}）时玩家侧实体（玩家/其宠物/其召唤物）仅当该玩家在**与本镇互为友军的镇**
     * 花名册上才算友军（四档一视同仁），殖民地外玩家（含无殖民地玩家）为非友军，可被还手/敌对标记。
     */
    public static boolean isFriendlyForce(LivingEntity other, UUID colonyId) {
        FriendlyForce.Classified c = classify(other);
        if (FriendlyForce.isAlly(FriendlyForce.singleColony(colonyId), c.colonies(), c.kind(),
                com.wsteam.wandscape.Config.PVP.get(), ROSTER_LOOKUP)) {
            return true;
        }
        // 庇护名单：被玩家用庇护权杖标记的生物视作盟友（按殖民地名下长期持久化）——
        // 法师不主动攻击、不误伤（守卫/光束/陨石/自防御/跟随攻击全部经本方法过滤）。未装配 API
        // 或客户端调用经 ScepterApi.isSheltered 内部返回 false。
        var scepterApi = WandscapeApis.getScepterApiSilently();
        if (scepterApi != null && scepterApi.isSheltered(colonyId, other.getUUID(), other.level())) {
            return true;
        }
        return false;
    }

    /**
     * 双向友军（vanilla 中立钩子，供第三方魔法模组的索敌/友伤判定用）：
     * 覆盖 {@link LivingEntity#isAlliedTo}，让 Goety 的 {@code MobUtil#areAllies} 与铁魔法的
     * {@code isFriendlyFireBetween} 在「源头上」就把本殖民地 NPC 视为友军，不必逐模组兼容。
     *
     * <p>与 {@link #isFriendlyForce} 刻意**不合并**，两者花名册化后的口径差异：
     * <ul>
     *   <li>{@code isAlliedTo}：**双向**、受 {@code npc.friendlyFireProtection} 开关约束；玩家分支只认
     *       **本镇**花名册上的直接成员，不追 {@link FriendlyForce#linked} 跨镇盟友。</li>
     *   <li>{@code isFriendlyForce}：**单向**（NPC 的防御姿态）、不受该开关约束；覆盖全部实体类别
     *       （NPC/召唤/宠物/游客/守护），且玩家侧按 {@code linked} 关系判定（含跨镇盟友）。</li>
     * </ul>
     *
     * <p>各档位是否豁免（两处结论一致，四档一视同仁——ALLY 的存在意义就是「仅友军白名单」）：
     * <ul>
     *   <li>OWNER：{@code isAlliedTo} 豁免、{@code isFriendlyForce} 豁免。</li>
     *   <li>MANAGER：两者皆豁免（改造前会被本镇法师当非友军打，本次修复）。</li>
     *   <li>MEMBER：两者皆豁免（同上）。</li>
     *   <li>ALLY：两者皆豁免。</li>
     *   <li>不在花名册（非成员）：两者皆不豁免，仍可被索敌/误伤（与 PvP 的「跨殖民地敌对」同向）。</li>
     * </ul>
     *
     * <p>非殖民地实体（敌对法师等 {@code isColonyNpc()==false}）不覆写 → 走父类原版判定，可被正常交战。
     */
    @Override
    public boolean isAlliedTo(Entity other) {
        if (!isColonyNpc()) return super.isAlliedTo(other);
        if (other instanceof LivingEntity le) {
            if (le instanceof Player player) {
                // 档位：OWNER/MANAGER/MEMBER/ALLY 均豁免；只认本镇花名册，不追跨镇盟友
                return Config.NPC_FRIENDLY_FIRE_PROTECTION.get() && isRosterMember(player.getUUID());
            }
            // 非玩家：沿用 PvP 感知的 isFriendlyForce（互为友军的镇 NPC/其随从/游客/玩家侧宠物·守护召唤/外部注册友军）。
            return isFriendlyForce(le);
        }
        return super.isAlliedTo(other);
    }

    /**
     * 该玩家是否在本镇花名册上（OWNER/MANAGER/MEMBER/ALLY 任一档位）。
     *
     * <p>降级：API 未装配 / 客户端（无 SavedData）→ false + {@code warnOnce}，即「不额外豁免」，
     * 与改造前同口径（改造前只认 founder，客户端同样恒 false）。绝不抛。
     */
    private boolean isRosterMember(UUID playerId) {
        if (colonyId == null) return false;
        ColonyApi api = WandscapeApis.getColonyApiSilently();
        if (api == null) {
            Log.warnOnce(LogCategory.NPC, "friendly-fire-api-missing",
                    "ColonyApi unavailable — friendly-fire protection falls back to no exemption");
            return false;
        }
        try {
            return api.getRole(colonyId, playerId) != null;
        } catch (RuntimeException ex) {
            Log.warnOnce(LogCategory.NPC, "friendly-fire-role-lookup",
                    "Colony role lookup failed for colony {} player {}: {}",
                    short8(colonyId), short8(playerId), ex.toString());
            return false;
        }
    }

    /** UUID 前 8 位（日志用）。 */
    private static String short8(@Nullable UUID id) {
        return id != null ? id.toString().substring(0, 8) : "null";
    }

    /**
     * 实体在友军名单中的类别（静态重载，供 {@link #isFriendlyForce} 与
     * {@link #isMutuallyFriendly} 共用，边界唯一）。返回的殖民地是**集合**：玩家侧实体取
     * 「该玩家在哪些镇的花名册上」（一人可同时在多座镇，四档一视同仁），殖民地侧实体为单元素集合，
     * 恒友军类别为空集。判定顺序：玩家 > 本模组 NPC > 守护召唤
     * （玩家创建的铁傀儡 / 雪傀儡）> 召唤者解析（铁魔法 / 诡厄 {@code IOwned}：召唤者为玩家 → 玩家侧召唤恒友军、
     * 本模组法师 → 其殖民地的召唤随从）> 玩家训养的宠物（{@code OwnableEntity} 有主）> 游客 >
     * 其它模组经 {@code FriendlyForceApi} 注册的友军（{@code EXTERNAL_ALLY}）> 其它（含村庄自然生成的铁傀儡）。
     *
     * <p>[注意] 宠物判定必须**先解析召唤者**再按「有主」认定：诡厄等第三方 {@code Owned} 召唤同样实现
     * 原版 {@code OwnableEntity}，但主人可能是敌对生物（如 Goety 使徒召唤的黑曜石巨柱，owner 即使徒）。
     * 若只凭「有主」就当玩家训养宠物（恒友军），敌方召唤会被误豁免——殖民地 NPC 不攻击/不误伤它，
     * 敌对权杖也无法把它标记为敌对。召唤者既非玩家也非本模组法师时按非友军落入下方判定；宠物兜底
     * 另排除 {@code Enemy}——敌对单位绝不可能是玩家训养宠物，防 owner 暂不可解析（换维度/离线）时
     * 敌对召唤再漏判为宠物。
     *
     * <p>铁魔法调用前置 {@code IronSpellsCompat#isLoaded} 守卫——模组未加载时 {@code IMagicSummon}
     * 不在类路径，直接 instanceof 会抛 {@code NoClassDefFoundError}。
     */
    static FriendlyForce.Classified classify(LivingEntity e) {
        if (e instanceof Player player) {
            return new FriendlyForce.Classified(FriendlyForce.AllyKind.PLAYER, playerColonies(player.getUUID()));
        }
        if (e instanceof WandscapeNpc npc) {
            return new FriendlyForce.Classified(FriendlyForce.AllyKind.WANDSCAPE_NPC,
                    FriendlyForce.singleColony(npc.colonyId));
        }
        if (e instanceof IronGolem golem && golem.isPlayerCreated()) {
            return new FriendlyForce.Classified(FriendlyForce.AllyKind.GOLEM, Set.of());
        }
        if (e instanceof SnowGolem) {
            return new FriendlyForce.Classified(FriendlyForce.AllyKind.GOLEM, Set.of());
        }
        Entity summoner = IronSpellsCompat.getSummoner(e);
        if (summoner == null && com.wsteam.wandscape.compat.goety.GoetyCompat.isLoaded()) {
            summoner = com.wsteam.wandscape.compat.goety.GoetyCompat.getMasterOwner(e);
        }
        if (summoner instanceof Player p) {
            return new FriendlyForce.Classified(FriendlyForce.AllyKind.PLAYER_SUMMON, playerColonies(p.getUUID()));
        }
        if (summoner instanceof WandscapeNpc ownerNpc) {
            return new FriendlyForce.Classified(FriendlyForce.AllyKind.MAGIC_SUMMON,
                    FriendlyForce.singleColony(ownerNpc.colonyId));
        }
        if (summoner == null && !(e instanceof Enemy) && e instanceof OwnableEntity o && o.getOwnerUUID() != null) {
            return new FriendlyForce.Classified(FriendlyForce.AllyKind.PET, playerColonies(o.getOwnerUUID()));
        }
        if (e instanceof ColonyVisitor visitor) {
            return new FriendlyForce.Classified(FriendlyForce.AllyKind.TOURIST,
                    FriendlyForce.singleColony(visitor.getColonyId()));
        }
        // 其它模组经 FriendlyForceApi 注册的友军（其召唤物/宠物等）：恒友军。谓词轻量（instanceof）。
        FriendlyForceApi allyApi = WandscapeApis.getFriendlyForceApiSilently();
        if (allyApi != null && allyApi.isExternalAlly(e)) {
            return new FriendlyForce.Classified(FriendlyForce.AllyKind.EXTERNAL_ALLY, Set.of());
        }
        return new FriendlyForce.Classified(FriendlyForce.AllyKind.OTHER, Set.of());
    }

    /**
     * 花名册查询缝的 MC 侧实现（{@link FriendlyForce} 保持零 MC 依赖，绝不自己查 ColonyApi）：
     * 给出某镇的「成员 → 档位」，供 {@link FriendlyForce#linked} 判镇际友军。
     *
     * <p>降级：API 未装配 / 查询异常 → {@code warnOnce} 后返回空 Map，使 linked 收敛为
     * 「只有自己那座镇」（等价改造前行为），绝不抛异常打崩战斗结算路径。
     */
    private static final FriendlyForce.ColonyRosterLookup ROSTER_LOOKUP = colonyId -> {
        ColonyApi api = WandscapeApis.getColonyApiSilently();
        if (api == null) {
            Log.warnOnce(LogCategory.NPC, "roster-api-missing",
                    "ColonyApi unavailable — friendly-force falls back to same-colony only");
            return Map.of();
        }
        try {
            Map<UUID, ColonyRole> roster = api.getRoster(colonyId);
            return roster != null ? roster : Map.of();
        } catch (RuntimeException ex) {
            Log.warnOnce(LogCategory.NPC, "roster-lookup-failed",
                    "Roster lookup failed for colony {}: {}", short8(colonyId), ex.toString());
            return Map.of();
        }
    };

    /**
     * 玩家侧实体的殖民地**集合**：该玩家在哪些镇的花名册上（OWNER/MANAGER/MEMBER/ALLY 四档一视同仁，
     * 只要在花名册上就是该镇友军）。一人可同时在多座镇，故是集合而非单值——取代旧的
     * 「创始人 1:1 反查」（{@code ColonyApi.getColonyByFounder}），这是本任务的核心修复。
     *
     * <p>PVP 关闭时返回空集：玩家侧恒友军（{@link FriendlyForce#isAlly} 的 pvp=false 分支），
     * 无需查花名册，顺带省掉热路径上的 SavedData 访问。
     *
     * <p>降级：API 未装配 / 查询异常 → 空集 + {@code warnOnce}，等价改造前「无殖民地 → null」。
     */
    private static Set<UUID> playerColonies(UUID playerUuid) {
        if (!com.wsteam.wandscape.Config.PVP.get()) return Set.of();
        ColonyApi api = WandscapeApis.getColonyApiSilently();
        if (api == null) {
            Log.warnOnce(LogCategory.NPC, "player-colonies-api-missing",
                    "ColonyApi unavailable — PvP player-side ally check falls back to no colony");
            return Set.of();
        }
        try {
            Map<UUID, ColonyRole> mine = api.getColoniesOf(playerUuid);
            if (mine == null || mine.isEmpty()) return Set.of();
            return Set.copyOf(mine.keySet());
        } catch (RuntimeException ex) {
            Log.warnOnce(LogCategory.NPC, "player-colonies-lookup-failed",
                    "getColoniesOf failed for player {}: {}", short8(playerUuid), ex.toString());
            return Set.of();
        }
    }

    /**
     * 实体是否属「真实殖民地侧」成员：殖民地 NPC（{@code isColonyNpc()}）、其铁魔法/Goety随从、
     * 持殖民地的游客。敌对生物（EvilMage 等 {@code isColonyNpc()==false}）与普通怪不算——
     * 它们与玩家的对抗是敌意而非误伤，互不侵犯判定刻意不覆盖，否则 EvilMage 抢不到生存玩家目标。
     */
    private static boolean isColonySide(LivingEntity e) {
        if (e instanceof WandscapeNpc npc) return npc.isColonyNpc();
        if (e instanceof ColonyVisitor visitor) return visitor.getColonyId() != null;
        Entity summoner = IronSpellsCompat.getSummoner(e);
        if (summoner == null && com.wsteam.wandscape.compat.goety.GoetyCompat.isLoaded()) {
            summoner = com.wsteam.wandscape.compat.goety.GoetyCompat.getMasterOwner(e);
        }
        return summoner instanceof WandscapeNpc owner && owner.isColonyNpc();
    }

    /**
     * 两个实体是否互为友军（**双向**互不侵犯，供「宠物/玩家随从不攻击 NPC、NPC 随从不攻击玩家」
     * 的目标过滤 {@code FriendlyTargetingHandler} 用）。仅当至少一侧为真实殖民地成员
     * （{@link #isColonySide}）时判定——敌对生物（EvilMage）、普通怪物、野外中立生物与玩家的
     * 对抗是敌意而非误伤，刻意排除。
     *
     * <p>判定：任一方恒友军（玩家侧实体在 PVP 关闭时 / 宠物 / 守护召唤 / 玩家随从 / 外部注册友军）
     * 取另一侧殖民地为参考（玩家侧无殖民地集合时必须以真实殖民地侧为参考）；两侧均殖民地侧须存在
     * 一对 {@link FriendlyForce#linked} 的镇。与单向 {@link #isFriendlyForce} 共用 {@link #classify}
     * 与同一套镇际规则，规则不散落。
     */
    public static boolean isMutuallyFriendly(LivingEntity a, LivingEntity b) {
        if (!isColonySide(a) && !isColonySide(b)) return false;
        FriendlyForce.Classified ca = classify(a);
        FriendlyForce.Classified cb = classify(b);
        return FriendlyForce.areMutuallyAlly(ca.colonies(), ca.kind(), cb.colonies(), cb.kind(),
                com.wsteam.wandscape.Config.PVP.get(), ROSTER_LOOKUP);
    }

    /**
     * 是否为任意殖民地 NPC 召唤的随从（守卫触发扫描用）：殖民地随从不构成对建筑的威胁，
     * 不触发守卫任务——否则发布后立即被守卫执行器过滤为空目标而 stand-down，反复发布空转。
     * 敌对施法者（{@code isColonyNpc() == false}，如 EvilMage）召唤的不在此列，仍是威胁。
     */
    public static boolean isColonyNpcSummon(Entity entity) {
        Entity summoner = IronSpellsCompat.getSummoner(entity);
        if (summoner == null && com.wsteam.wandscape.compat.goety.GoetyCompat.isLoaded()) {
            summoner = com.wsteam.wandscape.compat.goety.GoetyCompat.getMasterOwner(entity);
        }
        return summoner instanceof WandscapeNpc ownerNpc && ownerNpc.isColonyNpc();
    }

    /**
     * 受击反击目标判定：NPC 被该攻击者打伤时是否应当还手。
     * 与 {@link #isHostileTarget}（主动索敌，仅 Enemy）区分——反击不要求 Enemy：
     * 北极熊/铁傀儡/狼等中立生物主动攻击 NPC 时同样记仇还手。友军（与本镇互为友军的镇 NPC、花名册上
     * 该镇的玩家及其宠物/守护召唤/随从）不反击（友伤）；非友军（含未与本镇互为友军的镇 NPC）可按此反击。
     * PVP 开启时玩家侧仅「与本镇互为友军的镇花名册上的玩家」计友军，其他殖民地/无殖民地玩家攻击
     * 本 NPC 会触发反击。
     */
    public boolean isRetaliationTarget(LivingEntity attacker) {
        return !isFriendlyForce(attacker);
    }

    /** 头顶是否显示闲聊气泡（客户端渲染器用）。敌对法师等子类覆盖为 false。 */
    public boolean showsSpeechBubbles() {
        return true;
    }

    // ============================================================
    // 脱战生命恢复：受击后封伤 grace tick，之后每 interval tick 回 1 HP。
    // 剩余值 NBT 持久（tick 数可跨存档）。
    // ============================================================

    private int regenCooldown = 0;
    private int regenAccum = 0;

    /** 受击时调用（SelfDefenseHandler）：重置脱战封伤计时。 */
    public void markRecentlyDamaged() {
        regenCooldown = com.wsteam.wandscape.foundation.util.BalanceValues.npcRegenGraceTicks();
        regenAccum = 0;
    }

    /** 每 server tick：脱战封伤计时递减，封伤过后按 interval 累计回血。 */
    private void tickHealthRegen() {
        if (regenCooldown > 0) {
            regenCooldown--;
            return;
        }
        if (getHealth() < getMaxHealth()) {
            regenAccum++;
            if (regenAccum >= com.wsteam.wandscape.foundation.util.BalanceValues.npcRegenIntervalTicks()) {
                regenAccum = 0;
                heal(getEffectiveAttribute(AttributeType.HEALTH_REGEN));
            }
        } else {
            regenAccum = 0;
        }
    }

    /**
     * 非战斗自奶：脱离战斗且血量未满、会治疗 → 用治疗魔法把自己补满。
     * 与战斗内 L0 紧急奶（{@code GuardCombat.l0EmergencyHeal}，血比 &lt; 0.5 才强制奶）互补——
     * 战斗打完 NPC 常停在 50%~满血之间，L0 不触发、L1 治疗只认友方最低血，于是永远不补满，
     * 只靠慢速脱战回血。这里补上：不在战斗即视为非战斗，建造/采集等任务不打断（治疗以自身为
     * 圆心，与任务互不干扰）。施放门控（CD/蓝/互斥锁）由 {@code MagicState#tryCast} 原子复验，
     * 每 tick 尝试安全，实际频率受 heal 魔法 CD（300t）限制。敌对测试法师（EvilMage）除外，
     * 其施法由自身 goal 驱动，不给它加自奶。
     */
    private void tickIdleSelfHeal() {
        if (!isColonyNpc()) return;
        if (getHealth() >= getMaxHealth() - 0.5f) return; // 已满（留 0.5 容差避免浮点/贴满重复奶）
        if (!knowsSpecialSpell("heal")) return;
        if (!magic.canCast("heal")) return; // 冷却中 / 施法互斥锁占用
        if (inActiveCombat()) return;       // 战斗中交给战斗循环 L0/L1
        if (!(level() instanceof ServerLevel level)) return;
        MagicDef heal = SpellbookLoader.getSpec("heal");
        if (heal == null) return;
        if (magic.getMana() < heal.manaCost()) return;
        MagicSpellExecutors.dispatch(level, this, this, heal, MagicCaster.DEFAULT_CIRCLE, MagicCaster.DEFAULT_COLOR);
    }

    /** 是否正处战斗：当前任务包为 self_defense（自防御）或全局任务为 guard: 蓝图（建筑守卫）。
     *  战斗必然以任务形式占用 ECS 队列，故按此判定——空闲/建造/采集等非战斗任务不拦截自奶。 */
    private boolean inActiveCombat() {
        if (ecsEntityId < 0) return false;
        World world = com.wsteam.wandscape.content.task.ecs.World.getActive();
        if (world == null) return false;
        TaskExecutor exec = world.get(ecsEntityId, TaskExecutor.class);
        if (exec == null) return false;
        NpcTaskPackage current = exec.npcQueue.currentPackage();
        if (current != null && "self_defense".equals(current.source())) return true;
        if (exec.globalTaskId != null && world.taskPool != null) {
            GlobalTask t = world.taskPool.get(exec.globalTaskId);
            return t != null && t.blueprintId != null && t.blueprintId.startsWith("guard:");
        }
        return false;
    }

    // ============================================================
    // NpcInventory
    // ============================================================

    public final SimpleContainer inventory = new SimpleContainer(27);

    // ============================================================
    // Armor slots (4). Stored in vanilla equipment slots (HEAD/CHEST/LEGS/FEET)
    // so vanilla/other mods read the worn armor and vanilla applies the item
    // attribute modifiers + enchantment effects each tick. The wizard robe
    // appearance is preserved because WandscapeNpcRenderer adds no armor layer.
    // Iron Spells' custom resource attributes (MAX_MANA/MANA_REGEN) are
    // bridged into the NPC's vanilla AttributeMap by {@link #syncIronArmorAttributes};
    // its damage/cooldown attributes (spell_power/cooldown_reduction/cast_time_reduction)
    // are deliberately NOT bridged — see IronSpellsAttributes class Javadoc.
    // ============================================================

    public static final int ARMOR_SLOT_COUNT = 4;

    /** 盔甲槽索引 → 原版装备槽（读物品属性/判断装备槽/耐久结算用）。 */
    public static final net.minecraft.world.entity.EquipmentSlot[] ARMOR_VANILLA_SLOTS = {
            net.minecraft.world.entity.EquipmentSlot.HEAD,
            net.minecraft.world.entity.EquipmentSlot.CHEST,
            net.minecraft.world.entity.EquipmentSlot.LEGS,
            net.minecraft.world.entity.EquipmentSlot.FEET
    };

    /** 旧存档 armorInventory 迁移暂存：readAdditionalSaveData 捕获，onAddedToLevel 用 setItemSlot 落地。 */
    private final List<ItemStack> pendingArmorMigration = new ArrayList<>();

    @Override
    public void setItemSlot(net.minecraft.world.entity.EquipmentSlot slot, ItemStack stack) {
        super.setItemSlot(slot, stack);
        if (level().isClientSide) return;
        if (slot.getType() == net.minecraft.world.entity.EquipmentSlot.Type.HUMANOID_ARMOR) {
            syncIronArmorAttributes();
        }
        if (slot == net.minecraft.world.entity.EquipmentSlot.MAINHAND) {
            syncWandAttributes();
        }
    }

    /**
     * 法杖属性自动桥接：主手变化即刷新（{@link #setItemSlot} 主手分支），不复用
     * {@link #syncIronArmorAttributes}（那是 iron 盔甲专用、被 join/装备事件多处调用）。
     */

    /**
     * 把 4 个 vanilla 盔甲格中铁魔法装备的属性加成桥进实体属性表（transient 修饰符）。
     *
     * <p>2026-09-02 设计变更：**只桥资源类属性**——铁魔法的 spell_power/cooldown_reduction/
     * cast_time_reduction **不再**灌进 Wandscape 的 SPELL_POWER/SPELL_SPEED（否则铁魔法法伤被算两次、
     * 冷却/吟唱缩短泄漏）；铁魔法 max_mana/mana_regen 仍桥进 MAX_MANA/MANA_REGEN（装备加蓝/回蓝
     * 是玩家对 NPC 的合理投入）。清理循环覆盖全部 4 类，确保旧版桥残留的 spell_power/spell_speed
     * 放大被移除；添加动作因 {@code IronSpellsAttributes.mapType} 已豁免那三项，天然只落资源类。
     * 护甲值/韧性/击退/移速等原版属性由原版每 tick 装备结算自动应用（盔甲就在 vanilla 槽）。
     */
    public void syncIronArmorAttributes() {
        if (level().isClientSide) return;
        AttributeType[] bridgedTypes = {
                AttributeType.MAX_MANA,
                AttributeType.SPELL_POWER,
                AttributeType.SPELL_SPEED,
                AttributeType.MANA_REGEN
        };

        for (int i = 0; i < ARMOR_SLOT_COUNT; i++) {
            var vanillaSlot = ARMOR_VANILLA_SLOTS[i];
            for (AttributeType type : bridgedTypes) {
                var vanillaAttr = WandscapeAttributes.toVanilla(type);
                if (vanillaAttr == null) continue;
                var inst = getAttribute(vanillaAttr);
                if (inst != null) {
                    ResourceLocation modId = ResourceLocation.fromNamespaceAndPath(
                            Wandscape.MODID, "iron_armor_" + vanillaSlot.getName() + "_" + type.name().toLowerCase(Locale.ROOT));
                    inst.removeModifier(modId);
                }
            }

            ItemStack stack = getItemBySlot(vanillaSlot);
            if (!stack.isEmpty()) {
                List<com.wsteam.wandscape.content.npc.types.NpcAttributeModifier> mods =
                        com.wsteam.wandscape.compat.ironspellbooks.IronSpellsAttributes.modifiersFor(stack);
                for (var mod : mods) {
                    var vanillaAttr = WandscapeAttributes.toVanilla(mod.type());
                    if (vanillaAttr == null) continue;
                    var inst = getAttribute(vanillaAttr);
                    if (inst != null) {
                        ResourceLocation modId = ResourceLocation.fromNamespaceAndPath(
                                Wandscape.MODID, "iron_armor_" + vanillaSlot.getName() + "_" + mod.type().name().toLowerCase(Locale.ROOT));
                        var op = (mod.operation() == com.wsteam.wandscape.content.npc.types.ModifierOperation.MULTIPLY_BASE)
                                ? net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_MULTIPLIED_BASE
                                : net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_VALUE;
                        inst.addTransientModifier(new net.minecraft.world.entity.ai.attributes.AttributeModifier(
                                modId, mod.amount(), op));
                    }
                }
            }
        }
        // 同步饰品槽（含 Curios 魔法书槽）的铁魔法属性加成
        com.wsteam.wandscape.compat.curios.CuriosCompat.syncIronCurioAttributes(this);
    }

    /**
     * 把主手自定义法杖（{@code WandItem} preset，如 疾风/堡垒）的属性加成桥进实体属性表
     * （transient 修饰符）。玩家手持法杖不生效——法杖只在 NPC 装备时起作用。空槽、默认
     * 法杖或非 wand 物品自动移除旧修饰符；换法杖时先撤旧再桥新，避免残留。
     */
    public void syncWandAttributes() {
        if (level().isClientSide) return;
        for (WandMod wm : activeWandMods) {
            var inst = getAttribute(wm.attr());
            if (inst != null) inst.removeModifier(wm.id());
        }
        activeWandMods.clear();

        ItemStack stack = getItemInHand(InteractionHand.MAIN_HAND);
        if (stack.isEmpty()) return;
        com.wsteam.wandscape.api.WandApi api = WandscapeApis.getWandApiSilently();
        if (api == null) return;
        String presetId = api.getWandPresetId(stack);
        if (presetId == null) return;
        List<com.wsteam.wandscape.content.npc.types.NpcAttributeModifier> mods = api.getWandModifiers(presetId);
        if (mods == null) return;
        for (com.wsteam.wandscape.content.npc.types.NpcAttributeModifier mod : mods) {
            var vanillaAttr = WandscapeAttributes.toVanilla(mod.type());
            if (vanillaAttr == null) continue;
            var inst = getAttribute(vanillaAttr);
            if (inst == null) continue;
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath(
                    Wandscape.MODID, "wand_" + presetId + "_" + mod.type().name().toLowerCase(Locale.ROOT));
            inst.removeModifier(id);
            net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation op =
                    (mod.operation() == com.wsteam.wandscape.content.npc.types.ModifierOperation.MULTIPLY_BASE)
                            ? net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_MULTIPLIED_BASE
                            : net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_VALUE;
            inst.addTransientModifier(new net.minecraft.world.entity.ai.attributes.AttributeModifier(id, mod.amount(), op));
            activeWandMods.add(new WandMod(vanillaAttr, id));
        }
        // NBT 加载路径先恢复属性表再桥接，桥后 MAX_HP 提高但血量仍是旧值——钳制避免超上限。
        if (getHealth() > getMaxHealth()) {
            setHealth(getMaxHealth());
        }
    }

    /** 当前已桥接的法杖修饰符（属性 + 唯一 id），换法杖/卸下时据此撤销。 */
    private record WandMod(Holder<Attribute> attr, ResourceLocation id) {}

    private final List<WandMod> activeWandMods = new ArrayList<>();

    /**
     * 受击扣 4 个盔甲格耐久。盔甲存于 vanilla 装备槽，但原版 {@code LivingEntity.hurtArmor}
     * 对非玩家生物是空实现、{@code Mob} 不覆盖——原版耐久结算够不到槽内盔甲，故在此按原版
     * 语义手动结算：每件损耗 max(1, damage/4 取整)，走 {@link ItemStack#hurtAndBreak}
     * （吃耐久/经验修补附魔），破损 shrink 空槽并广播破坏事件。破损后原版 per-tick 装备结算
     * 自动撤销该件属性、铁魔法加成由 {@link #syncIronArmorAttributes} 撤销。
     * 仅在伤害不绕盔甲时被调用（{@code getDamageAfterArmorAbsorb} 保证），与数值减伤同边界。
     */
    @Override
    protected void hurtArmor(DamageSource source, float damageAmount) {
        if (damageAmount <= 0.0F) return;
        int dmg = Math.max(1, (int) (damageAmount / 4.0F));
        boolean anyBroke = false;
        for (int i = 0; i < ARMOR_SLOT_COUNT; i++) {
            ItemStack stack = getItemBySlot(ARMOR_VANILLA_SLOTS[i]);
            if (stack.isEmpty() || !stack.canBeHurtBy(source)) continue;
            stack.hurtAndBreak(dmg, this, ARMOR_VANILLA_SLOTS[i]);
            if (stack.isEmpty()) anyBroke = true;
        }
        if (anyBroke) syncIronArmorAttributes();
    }

    // ============================================================
    // Casting state (synced to client for animation + particles)
    // ============================================================

    public static final int SKIN_VARIANT_COUNT = detectSkinVariants();

    private static int detectSkinVariants() {
        try {
            Path dir = ModList.get().getModFileById(Wandscape.MODID).getFile()
                    .findResource("assets", "wandscape", "textures", "entity", "wizard");
            try (Stream<Path> files = Files.list(dir)) {
                int count = (int) files
                        .filter(p -> p.toString().endsWith(".png"))
                        .count();
                if (count > 0) return count;
            }
        } catch (IOException | RuntimeException ignored) {}
        return 1;
    }

    private static final EntityDataAccessor<Integer> DATA_SKIN_VARIANT =
            SynchedEntityData.defineId(WandscapeNpc.class, EntityDataSerializers.INT);

    private static final EntityDataAccessor<Integer> DATA_HAT_COLOR =
            SynchedEntityData.defineId(WandscapeNpc.class, EntityDataSerializers.INT);

    private static final EntityDataAccessor<Boolean> DATA_CASTING =
            SynchedEntityData.defineId(WandscapeNpc.class, EntityDataSerializers.BOOLEAN);

    private static final EntityDataAccessor<String> DATA_OP_KIND =
            SynchedEntityData.defineId(WandscapeNpc.class, EntityDataSerializers.STRING);

    /** Status text shown above the NPC's head (synced to client). */
    private static final EntityDataAccessor<String> DATA_STATUS_TEXT =
            SynchedEntityData.defineId(WandscapeNpc.class, EntityDataSerializers.STRING);

    /** 当前施法/蓄力中的魔法 ID（如 irons_spellbooks:black_hole，用于客户端模型动画匹配）。 */
    private static final EntityDataAccessor<String> DATA_CAST_SPELL_ID =
            SynchedEntityData.defineId(WandscapeNpc.class, EntityDataSerializers.STRING);

    public int getSkinVariant() {
        return this.entityData.get(DATA_SKIN_VARIANT);
    }

    public int getHatColor() {
        return this.entityData.get(DATA_HAT_COLOR);
    }

    /** 恢复外观（复活魔法用）。 */
    public void setSkinVariant(int variant) {
        this.entityData.set(DATA_SKIN_VARIANT, variant);
    }

    public void setHatColor(int color) {
        this.entityData.set(DATA_HAT_COLOR, color);
    }

    public boolean isCasting() {
        return this.entityData.get(DATA_CASTING);
    }

    public void setCasting(boolean casting) {
        this.entityData.set(DATA_CASTING, casting);
    }

    public String getCastSpellId() {
        return this.entityData.get(DATA_CAST_SPELL_ID);
    }

    public void setCastSpellId(@Nullable String spellId) {
        this.entityData.set(DATA_CAST_SPELL_ID, spellId != null ? spellId : "");
    }

    /** Visual effect kind for the current op. Synced to client for renderer dispatch. */
    public String getOpKind() {
        return this.entityData.get(DATA_OP_KIND);
    }

    public void setOpKind(@Nullable String kind) {
        this.entityData.set(DATA_OP_KIND, kind != null ? kind : "");
    }

    /** Status text shown above head. Synced to client. */
    public String getStatusText() {
        return this.entityData.get(DATA_STATUS_TEXT);
    }

    public void setStatusText(String text) {
        this.entityData.set(DATA_STATUS_TEXT, text != null ? text : "");
    }

    /**
     * When true, the NPC is holding the default spawned wand and the wand slot
     * in the mage screen should appear empty to prevent players from taking it.
     */
    private boolean hasDefaultWand = true;

    /**
     * When true, {@link RandomStrollGoal} is suppressed so
     * {@code NavigationSystem} can control navigation without AI interference.
     */
    private boolean suppressWandering = false;

    // ── Dirty guards: only sync entity data when values actually change ──
    private String lastSyncedOpKind = "";
    private BlockPos lastSyncedTarget = null;

    /**
     * 施法姿态/光束的**掉线余量**（tick）：多法师拆批后，批次之间只有 1 tick 空窗，
     * 这一 tick 若立刻把 isCasting 置 false，手臂会从施法姿态弹回站姿再弹回来——
     * 玩家看到的就是「动作一顿一顿」。掉线晚 CASTING_GRACE_TICKS 拍生效即可抹平。
     */
    private int castingGraceTicks = 0;
    private static final int CASTING_GRACE_TICKS = 5;

    // ── 手动施法（祭坛施法引导窗口）：窗口内强制 isCasting=true，与 ECS 驱动的施法互不干扰 ──
    private int manualCastTicks = 0;

    // ── 光束走位方向（±1，瞬态不持久化）：每新发一束在 castSelected 交替翻转，避免始终同一方向绕圈 ──
    public int strafeDir = 1;

    // ── 安全距离横向摆动（像原版骷髅的随机横移，非 ECS 导航、非固定周期钟摆）──
    // GuardCombat 在「安全距离 + LOS 可见」的施法间隙开启，tick() 每 tick 用 MoveControl.strafe
    // 施加侧向移动；导航（投掷物躲避/后撤/圆周走位）进行中由 getNavigation().isDone() 让位。
    // 侧移方向按概率随机翻转、幅度随机起伏（swayRoamTicks 计数 + nextFloat 判定），前后分量
    // 由 GuardCombat 按距离带设置（swayForward）微调走位带。瞬态不持久化。
    private boolean combatSway;
    private float combatSwayDir = 1.0f;      // 侧移方向 ±1（随机翻转）
    private float combatSwayForward = 0.0f;  // 距离带前后分量 ±1/0（GuardCombat 每轮按距离设置）
    private int swayRoamTicks;                // 随机翻转判定计数
    private float combatSwayMag = 0.85f;      // 侧移幅度（随机起伏，产生速度变化）

    /** 开启横向摆动（首次进入随机初始化方向/幅度；重复调用仅刷新前后分量，不重置随机态）。 */
    public void enterCombatSway(float forward) {
        if (!combatSway) {
            combatSway = true;
            combatSwayDir = getRandom().nextBoolean() ? 1.0f : -1.0f;
            combatSwayMag = 0.6f + getRandom().nextFloat() * 0.4f;
            swayRoamTicks = 0;
        }
        combatSwayForward = forward;
    }

    /** 关闭横向摆动。 */
    public void exitCombatSway() {
        combatSway = false;
    }

    /**
     * 触发一次手动施法：在 {@code ticks} 内保持举杖姿态（isCasting=true）。
     * 窗口结束由 tick() 自动恢复为 ECS 决定的状态。
     */
    public void startManualCast(int ticks) {
        startManualCast("", ticks);
    }

    /**
     * 触发带指定法术 ID 的施法动作（驱动客户端对应法术模型专属动作）。
     */
    public void startManualCast(@Nullable String spellId, int ticks) {
        manualCastTicks = Math.max(manualCastTicks, ticks);
        if (spellId != null && !spellId.isBlank()) {
            setCastSpellId(spellId);
        }
        setCasting(true);
    }

    /**
     * 立即结束手动施法姿态（战斗结束/打断时调用）：清除引导计数，下一 tick {@code tickCastingState}
     * 自动回落为 ECS 决定的 isCasting。
     */
    public void endManualCast() {
        manualCastTicks = 0;
    }

    // ── 自防御仇恨：被非玩家攻击者打伤后记仇，直到对方死亡/超出范围/过期 ──
    private UUID hatedAttackerUuid = null;
    private long hateExpiryTick = 0;

    /** 记录仇恨目标（非玩家攻击者）与其过期 tick。 */
    public void setHatedAttacker(UUID attackerUuid, long expiryTick) {
        this.hatedAttackerUuid = attackerUuid;
        this.hateExpiryTick = expiryTick;
    }

    /**
     * 当前有效仇恨目标：未过期且在所在 Level 中存活的生物；否则 null。
     * 由 {@code SelfDefenseExecutor} 每轮目标解析调用。
     */
    @Nullable
    public LivingEntity getHatedAttacker(ServerLevel level) {
        if (hatedAttackerUuid == null || level.getGameTime() > hateExpiryTick) return null;
        Entity e = level.getEntity(hatedAttackerUuid);
        return (e instanceof LivingEntity le && le.isAlive() && !le.isRemoved()) ? le : null;
    }

    /** 仇恨已过期或目标已死/不存在时清除，避免空转。 */
    public void clearHatedAttackerIfExpired(ServerLevel level) {
        if (hatedAttackerUuid != null && getHatedAttacker(level) == null) {
            hatedAttackerUuid = null;
            hateExpiryTick = 0;
        }
    }

    /** 无条件清除仇恨（和平模式开启时调用，避免解除和平后立刻寻仇）。 */
    public void clearHatedAttacker() {
        hatedAttackerUuid = null;
        hateExpiryTick = 0;
    }

    // ── 普通攻击（L2 兜底）冷却：无有效魔法时的近战物理攻击，2s 攻速，服务端瞬时态 ──
    private long nextMeleeAttackTick = 0;

    /** 普通攻击是否就绪（距上次攻击已过攻速间隔）。 */
    public boolean canMeleeAttack(long gameTime) {
        return gameTime >= nextMeleeAttackTick;
    }

    /** 记录一次普通攻击：下次可用 = now + cooldownTicks。 */
    public void markMeleeAttack(long gameTime, int cooldownTicks) {
        this.nextMeleeAttackTick = gameTime + cooldownTicks;
    }

    // ── 传送引导（瞬态，不写 NBT）：法阵展开期间定身 + 减伤 75%，落点扫描节流 ──
    private long teleportChannelUntilTick = 0;
    private long nextEscapeScanTick = 0;

    /** 传送引导是否进行中（引导期间定身 + 减伤 75%，见 SelfDefenseHandler）。 */
    public boolean isTeleportChanneling(long gameTime) {
        return gameTime < teleportChannelUntilTick;
    }

    /** 记录一次传送引导开始：在引导时长 + 少量余量内定身 + 减伤。 */
    public void markTeleportChanneling(long gameTime, int channelTicks) {
        this.teleportChannelUntilTick = gameTime + channelTicks + 1;
    }

    /** 逃生落点扫描节流（失败重扫时防每 tick 全扫）：放行时推进 40 tick。 */
    public boolean consumeEscapeScan(long gameTime) {
        if (gameTime < nextEscapeScanTick) return false;
        this.nextEscapeScanTick = gameTime + 40;
        return true;
    }

    // ============================================================
    // 和平 / 跟随 模式（玩家在 NPC 面板右下角切换，NBT 持久化）
    // ============================================================

    /** 和平模式：不攻击任何生物（自防御/守卫/光束伤害全部关闭）。 */
    private boolean peaceMode = false;

    /** 跟随模式：目标玩家距离超过 5 格时走向玩家。 */
    private boolean followMode = false;

    /** 跟随目标玩家（跟随模式开启时记录发起玩家）。 */
    private UUID followerUuid = null;

    public boolean isPeaceMode() {
        return peaceMode;
    }

    public void setPeaceMode(boolean value) {
        this.peaceMode = value;
    }

    public boolean isFollowMode() {
        return followMode;
    }

    public void setFollowMode(boolean value) {
        if (this.followMode != value) {
            this.followMode = value;
            clearFollowAttackTarget(); // 切换时清残留目标，防旧会话目标在重开跟随后复活
        }
    }

    public UUID getFollowerUuid() {
        return followerUuid;
    }

    public void setFollowerUuid(UUID uuid) {
        this.followerUuid = uuid;
    }

    @Nullable
    public Player getFollowerPlayer() {
        if (followerUuid == null) return null;
        if (!(level() instanceof ServerLevel serverLevel)) return null;
        Player p = serverLevel.getPlayerByUUID(followerUuid);
        if (p != null && p.isAlive() && !p.isRemoved()) return p;
        Entity e = serverLevel.getEntity(followerUuid);
        return (e instanceof Player p2 && p2.isAlive() && !p2.isRemoved()) ? p2 : null;
    }

    // ============================================================
    // 掉落物拾取模式（玩家在 NPC 面板右侧切换，NBT 持久化）
    // ============================================================

    /** 是否拾取周围掉落物（像玩家一样触摸拾取，范围与逻辑照搬玩家）。默认开启。 */
    private boolean pickupItems = true;

    /** 是否自动拾取周围掉落物（空闲且安全时自动走向掉落物拾取）。默认开启。 */
    private boolean autoPickupItems = true;

    public boolean isPickupItems() {
        return pickupItems;
    }

    public void setPickupItems(boolean value) {
        this.pickupItems = value;
    }

    public boolean isAutoPickupItems() {
        return autoPickupItems;
    }

    public void setAutoPickupItems(boolean value) {
        this.autoPickupItems = value;
    }

    /** 背包是否能容纳该掉落物（有空槽或有同类型可堆叠槽未满）。 */
    public boolean canPickupItem(ItemStack stack) {
        if (stack.isEmpty()) return false;
        return this.inventory.canAddItem(stack);
    }

    /**
     * 像玩家一样拾取周围掉落物：
     * 范围、延迟与堆叠逻辑完全照搬玩家，捡起后放入 NPC 背包并播放拾取音效与动画。
     */
    private void tickItemPickup() {
        if (!isAlive()) return;
        List<ItemEntity> items = level().getEntitiesOfClass(
                ItemEntity.class,
                getBoundingBox().inflate(1.0, 0.5, 1.0),
                EntitySelector.ENTITY_STILL_ALIVE
        );
        for (ItemEntity item : items) {
            if (item.isRemoved() || item.hasPickUpDelay()) continue;
            UUID target = item.getTarget();
            if (target != null && !target.equals(getUUID())) continue;

            ItemStack stack = item.getItem();
            if (stack.isEmpty() || !canPickupItem(stack)) continue;

            int originalCount = stack.getCount();
            ItemStack remainder = this.inventory.addItem(stack.copy());
            int taken = originalCount - remainder.getCount();
            if (taken > 0) {
                this.take(item, taken);
                level().playSound(null, getX(), getY(), getZ(),
                        net.minecraft.sounds.SoundEvents.ITEM_PICKUP,
                        net.minecraft.sounds.SoundSource.PLAYERS,
                        0.2F, (random.nextFloat() - random.nextFloat()) * 0.2F + 1.0F);
                if (remainder.isEmpty()) {
                    item.discard();
                } else {
                    item.setItem(remainder);
                }
            }
        }
    }

    /**
     * 当前是否有战斗威胁（强制敌对权杖、跟随攻击目标、被攻击仇恨目标、或自防御范围内的可见敌对生物）。
     * 优先级高于自动拾取，让 NPC 优先战斗，战后再考虑捡东西。
     */
    public boolean hasCombatThreat() {
        if (!(level() instanceof ServerLevel sl)) return false;
        if (isPeaceMode()) {
            return com.wsteam.wandscape.content.npc.guard.executor.SelfDefenseExecutor
                    .nearestVisibleEnemyAround(this, sl,
                            com.wsteam.wandscape.foundation.util.BalanceValues.guardFleeStartDist()) != null;
        }
        var scepterApi = WandscapeApis.getScepterApiSilently();
        if (scepterApi != null && scepterApi.forcedHostile(sl, colonyId) != null) {
            return true;
        }
        if (getFollowAttackTarget(sl) != null) return true;
        if (getHatedAttacker(sl) != null) return true;
        int defenseRange = com.wsteam.wandscape.foundation.util.BalanceValues.guardSelfDefenseRange();
        return com.wsteam.wandscape.content.npc.guard.executor.SelfDefenseExecutor
                .nearestVisibleEnemyAround(this, sl, defenseRange) != null;
    }

    // ============================================================
    // 跟随战斗目标：跟随者玩家攻击的生物 → 本 NPC 获得仇恨并攻击（原版狼 OwnerHurtTarget 行为）。
    // 瞬态不持久化（与 hatedAttacker 同类战斗态）；目标死亡/过期/出追击范围后自然失效，回落
    // 自防御扫描。由 FollowAttackHandler（LivingIncomingDamageEvent）标记、SelfDefenseExecutor
    // 目标解析优先消费。
    // ============================================================

    /** 跟随战斗目标 UUID（跟随者玩家攻击的生物）。 */
    private UUID followAttackUuid = null;
    /** 跟随战斗目标过期 tick（gameTime）——不可达目标的时间盒，玩家再攻击即刷新。 */
    private long followAttackExpiryTick = 0;

    /** 标记跟随战斗目标（FollowAttackHandler 调用）：记录目标 + 过期时间（每次玩家攻击刷新）。 */
    public void markFollowAttackTarget(LivingEntity target) {
        this.followAttackUuid = target.getUUID();
        this.followAttackExpiryTick = level().getGameTime()
                + com.wsteam.wandscape.foundation.util.BalanceValues.guardFollowAttackDurationTicks();
    }

    /** 当前跟随战斗目标：有效（跟随开、未过期、目标存活、在追击范围内、非友军）则返回，否则 null。 */
    @Nullable
    public LivingEntity getFollowAttackTarget(ServerLevel level) {
        if (followAttackUuid == null) return null;
        Entity e = level.getEntity(followAttackUuid);
        if (!(e instanceof LivingEntity target)) return null;
        double range = com.wsteam.wandscape.foundation.util.BalanceValues.guardHateRange();
        boolean active = FollowAttackDecision.isActive(level.getGameTime(), followAttackExpiryTick,
                followMode, target.isAlive() && !target.isRemoved(),
                target.distanceToSqr(this), range * range,
                canBeamHurt(target), isFriendlyForce(target));
        return active ? target : null;
    }

    /** 目标是否可标记为跟随战斗目标（FollowAttackHandler 标记时判定）：非友军——
     *  可伤害性已由放宽后的 {@link #canBeamHurt}（= 非友军）隐含，无需单独查。 */
    public boolean isValidFollowAttackTarget(LivingEntity target) {
        return !isFriendlyForce(target);
    }

    /** 清除跟随战斗目标（跟随开关切换、目标失效时）。 */
    public void clearFollowAttackTarget() {
        this.followAttackUuid = null;
        this.followAttackExpiryTick = 0;
    }

    // ── 法师等级与小屋归属（法师小屋入住用，NBT 持久化）──
    // level 默认 1；装备加成由 ECS EquipmentComponent 计算，不改此字段。

    private int level = 1;

    /** 法师当前等级（等级加成为每级线性，见 NpcAttributes）。 */
    public int getLevel() { return level; }

    /** 设置法师等级（最低 1）。 */
    public void setLevel(int level) { this.level = Math.max(1, level); }

    /** 法师所属法师小屋（可空；用于复活后重新挂回小屋）。 */
    @Nullable
    private UUID homeHutId = null;

    @Nullable public UUID getHomeHutId() { return homeHutId; }
    public void setHomeHutId(@Nullable UUID hutId) { this.homeHutId = hutId; }

    // ── Client-side: last tick particles were spawned (throttle to 1×/tick) ──
    public int lastParticleTick = -1;

    /**
     * 客户端 NPC 面板 3D 展示用的瞬态标记：渲染器据此跳过名牌与气泡。
     * 仅当该实体是 GUI 展示克隆（不在世界里）时为 true。
     */
    public boolean guiDisplayMode = false;

    /** Enable or disable idle wandering AI. Called by NavigationSystem. */
    public void setAiWanderingEnabled(boolean enabled) {
        this.suppressWandering = !enabled;
        if (!enabled) {
            getNavigation().stop();
        }
    }

    /** Debug ray target (synced to client). */
    private static final EntityDataAccessor<Optional<BlockPos>> DATA_DEBUG_TARGET =
            SynchedEntityData.defineId(WandscapeNpc.class, EntityDataSerializers.OPTIONAL_BLOCK_POS);

    public Optional<BlockPos> getDebugTarget() {
        return this.entityData.get(DATA_DEBUG_TARGET);
    }

    public void setDebugTarget(BlockPos pos) {
        this.entityData.set(DATA_DEBUG_TARGET, Optional.ofNullable(pos));
    }

    // ============================================================
    // Construction
    // ============================================================

    public WandscapeNpc(EntityType<? extends PathfinderMob> entityType, Level level) {
        super(entityType, level);
    }

    @Override
    protected PathNavigation createNavigation(Level level) {
        return new WandscapeNavigation(this, level);
    }

    // ============================================================
    // 死亡掉落：装备（盔甲 + 自定义法杖）。已装备魔法卷轴不掉落——
    // 死亡时由 NpcDeathHandler 记入死亡记录，复活时重新挂回复活后 NPC。
    // 佩戴守魂护符（Soulward Charm）时，全部随身装备与背包物资跳过掉落，由死亡记录封存并在复活时全额归还。
    // ============================================================

    private boolean dismissing = false;

    @Override
    public void die(DamageSource damageSource) {
        super.die(damageSource);
        // 守魂护符生效且实体确实已死亡：待 super.die 完成 LivingDeathEvent 与掉落事件判定后，
        // 清空死亡尸体上的装备、背包与饰品，杜绝 20 tick 死亡动画期间或第三方尸体/掉落模组二次读取造成刷装备。
        if (!level().isClientSide && this.dead && isColonyNpc()
                && com.wsteam.wandscape.content.items.charm.SoulwardCharmItem.isSoulwardActive(this)) {
            setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
            for (int i = 0; i < ARMOR_SLOT_COUNT; i++) {
                setItemSlot(ARMOR_VANILLA_SLOTS[i], ItemStack.EMPTY);
            }
            for (int i = 0; i < inventory.getContainerSize(); i++) {
                inventory.setItem(i, ItemStack.EMPTY);
            }
            com.wsteam.wandscape.compat.curios.CuriosCompat.clearCurios(this);
        }
    }

    @Override
    protected void dropCustomDeathLoot(ServerLevel level, net.minecraft.world.damagesource.DamageSource damageSource, boolean recentlyHit) {
        // 装备掉落全部由 dropEquipment() 精确托管（排除默认自带法杖，且受守魂护符门控）；
        // 不再调用 super.dropCustomDeathLoot，避免 Mob 原版按随机掉率额外掉出免费默认法杖或打损盔甲耐久。
    }

    @Override
    protected void dropEquipment() {
        if (!dismissing && com.wsteam.wandscape.content.items.charm.SoulwardCharmItem.isSoulwardActive(this)) {
            // 守魂护符生效：装备与背包已在 NpcDeathHandler 完整封存至死亡记录，跳过掉落与清空
            return;
        }
        super.dropEquipment();
        if (level().isClientSide) return;
        if (!isColonyNpc()) return;

        // 1. 掉落自定义法杖（非默认自带法杖）
        if (!hasDefaultWand) {
            ItemStack wand = getItemInHand(InteractionHand.MAIN_HAND);
            if (!wand.isEmpty()) {
                spawnAtLocation(wand.copy());
                setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            }
        }

        // 2. 掉落 4 件盔甲装备（vanilla 槽；super.dropEquipment 已按默认掉率掉过一部分，
        //    这里补足——被掉过的槽已空，不会重复）
        for (int i = 0; i < ARMOR_SLOT_COUNT; i++) {
            ItemStack armor = getItemBySlot(ARMOR_VANILLA_SLOTS[i]);
            if (!armor.isEmpty()) {
                spawnAtLocation(armor.copy());
                setItemSlot(ARMOR_VANILLA_SLOTS[i], ItemStack.EMPTY);
            }
        }

        // 3. 掉落背包物品（SimpleContainer）
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack item = inventory.getItem(i);
            if (!item.isEmpty()) {
                spawnAtLocation(item.copy());
                inventory.setItem(i, ItemStack.EMPTY);
            }
        }
    }

    /**
     * 解雇：掉落装备（盔甲 + 自定义法杖 + 已装备卷轴）后永久移除。
     * 解雇无死亡记录、NPC 永久移除，卷轴必须随掉落归还，否则永久丢失——
     * 因此这里在 {@link #dropEquipment()}（不含卷轴）基础上额外掉落已装备卷轴并清空。
     * 走 {@code discard()} 而非死亡——不触发 LivingDeathEvent、不写死亡记录，
     * 因此不会被复活魔法 / 全灭保底找回。ECS 清理由 {@code onRemovedFromLevel} 的
     * DISCARDED 分支自动完成（释放全局任务 / 取消运输 / 移除组件）。
     */
    public void dismissFromColony() {
        if (level().isClientSide) return;
        this.dismissing = true;
        try {
            dropEquipment();
        } finally {
            this.dismissing = false;
        }
        if (isColonyNpc()) {
            for (EquippedMagicComponent.SpellEntry entry : equippedMagic.flattenedEntries()) {
                if (entry == null || entry.id() == null || entry.id().isBlank()) continue;
                if (com.wsteam.wandscape.compat.ironspellbooks.IronSpellsCompat.isLoaded()
                        && com.wsteam.wandscape.compat.ironspellbooks.IronSpellsHelper.isValidSpell(entry.id())) {
                    spawnAtLocation(com.wsteam.wandscape.compat.ironspellbooks.IronSpellsHelper.createScroll(entry.id(), entry.level()));
                } else if (com.wsteam.wandscape.compat.goety.GoetyCompat.isLoaded()
                        && com.wsteam.wandscape.compat.goety.GoetyHelper.isValidSpell(entry.id())) {
                    spawnAtLocation(com.wsteam.wandscape.compat.goety.GoetyHelper.deserializeFocus(entry.id(), entry.customData()));
                } else {
                    ItemStack scroll = new ItemStack(Wandscape.SPELL_SCROLL.get());
                    SpellItem.setMagicId(scroll, entry.id());
                    spawnAtLocation(scroll);
                }
            }
            equippedMagic.clear();
        }
        discard();
    }

    // ============================================================
    // Attributes (must be registered via EntityAttributeCreationEvent)
    // ============================================================

    /**
     * Creates the attribute supplier for this NPC.
     * Register via {@code EntityAttributeCreationEvent} in common setup.
     */
    public static AttributeSupplier.Builder createAttributes() {
        return Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, NpcAttributes.defaultFor(AttributeType.MAX_HP))
                .add(Attributes.MOVEMENT_SPEED, NpcAttributes.defaultFor(AttributeType.MOVE_SPEED))
                .add(Attributes.ATTACK_DAMAGE, 1.0)
                .add(Attributes.FOLLOW_RANGE, 48.0)
                .add(Attributes.ARMOR, NpcAttributes.defaultFor(AttributeType.ARMOR_VALUE))
                .add(com.wsteam.wandscape.content.npc.WandscapeAttributes.SPELL_POWER, NpcAttributes.defaultFor(AttributeType.SPELL_POWER))
                .add(com.wsteam.wandscape.content.npc.WandscapeAttributes.WORK_SPEED, NpcAttributes.defaultFor(AttributeType.WORK_SPEED))
                .add(com.wsteam.wandscape.content.npc.WandscapeAttributes.SPELL_SPEED, NpcAttributes.defaultFor(AttributeType.SPELL_SPEED))
                .add(com.wsteam.wandscape.content.npc.WandscapeAttributes.MAX_MANA, NpcAttributes.defaultFor(AttributeType.MAX_MANA))
                .add(com.wsteam.wandscape.content.npc.WandscapeAttributes.HEALTH_REGEN, NpcAttributes.defaultFor(AttributeType.HEALTH_REGEN))
                .add(com.wsteam.wandscape.content.npc.WandscapeAttributes.MANA_REGEN, NpcAttributes.defaultFor(AttributeType.MANA_REGEN))
                // 水中移动效率 1.0：落水/渡水时以接近陆地的速度游动。原版陆地生物默认 0，
                // 水中速度被拖到约 0.6 格/秒，会让 NPC 在河里"卡死"并触发传送兜底。
                .add(Attributes.WATER_MOVEMENT_EFFICIENCY, 1.0);
    }

    // ============================================================
    // AI goals
    // ============================================================

    @Override
    protected void registerGoals() {
        // Priority 0: don't drown
        this.goalSelector.addGoal(0, new FloatGoal(this));
        // Priority 1: 开门（WandscapeNavigation 已设 canPassDoors/canOpenDoors，
        // DoorInteractGoal.canUse 据此放行；只有水平撞上门时才触发，避免误开）
        this.goalSelector.addGoal(1, new OpenDoorGoal(this, true));
        // Priority 2: 跟随模式——目标玩家距离 >5 格时走向玩家（被 ECS 任务/施法接管时让路）
        this.goalSelector.addGoal(2, new FollowPlayerGoal());
        // Priority 3: 自动拾取掉落物（空闲时走向掉落物拾取，优先级低于跟随和自防御）
        this.goalSelector.addGoal(3, new AutoPickupItemGoal());
        // Priority 5: wander around when idle (suppressed when MovementOps controls navigation
        // or the engine is busy / casting — casting no longer roots movement via tickCastingState;
        // tethered to colony/post within IDLE_WANDER_RADIUS so idle mages do not drift into unloaded chunks)
        this.goalSelector.addGoal(5, new RandomStrollGoal(this, 0.6) {
            @Override
            public boolean canUse() {
                return !suppressWandering && !noIdleWander() && super.canUse();
            }

            @Override
            public boolean canContinueToUse() {
                return !suppressWandering && !noIdleWander() && super.canContinueToUse();
            }

            @Override
            @Nullable
            protected Vec3 getPosition() {
                if (followMode) {
                    return super.getPosition();
                }
                BlockPos anchor = resolveWanderAnchor();
                if (anchor == null) {
                    return super.getPosition();
                }
                double maxSq = IDLE_WANDER_RADIUS * IDLE_WANDER_RADIUS;
                double dx = getX() - (anchor.getX() + 0.5);
                double dz = getZ() - (anchor.getZ() + 0.5);
                if (dx * dx + dz * dz > maxSq) {
                    return DefaultRandomPos.getPosTowards(
                            WandscapeNpc.this, 10, 7, Vec3.atBottomCenterOf(anchor), Math.PI / 2);
                }
                Vec3 candidate = super.getPosition();
                if (candidate == null) return null;
                double cdx = candidate.x - (anchor.getX() + 0.5);
                double cdz = candidate.z - (anchor.getZ() + 0.5);
                return (cdx * cdx + cdz * cdz <= maxSq) ? candidate : null;
            }

            @Override
            public void stop() {
                // 游荡路径只属于游荡自己：被引擎抢活 / 开始施法打断时必须把它清掉，否则法师会
                // 一边放方块一边把这条「闲逛目标」走完（实测观感就是「干几秒、跑一段、再干几秒」，
                // 而且乱跑容易被怪咬死）。MovementOps 接管的导航不能碰——那是 NavigationSystem
                // 正在驱动的工作走位，由它自己重寻路/到达后收尾。
                if (suppressWandering || engineDrivingNavigation()) {
                    return;
                }
                super.stop();
            }
        });
    }

    private static final double IDLE_WANDER_RADIUS = 48.0;

    /** 空闲游荡锚点：优先委派建筑 → 家小屋 → 小镇市政厅 / 首座建筑，防止闲逛漂出加载区。 */
    @Nullable
    private BlockPos resolveWanderAnchor() {
        if (!isColonyNpc() || colonyId == null || EntityComponentBridge.PLACEHOLDER_COLONY.equals(colonyId)) {
            return null;
        }
        var buildingApi = WandscapeApis.getBuildingApiSilently();
        if (buildingApi == null) return null;

        World world = World.getActive();
        if (world != null && world.entityOps != null && ecsEntityId >= 0) {
            UUID delegated = world.entityOps.delegatedBuildingOf(ecsEntityId);
            if (delegated != null) {
                var bd = buildingApi.getBuilding(delegated);
                if (bd != null && bd.getAnchor() != null) {
                    return bd.getAnchor();
                }
            }
        }
        if (homeHutId != null) {
            var hut = buildingApi.getBuilding(homeHutId);
            if (hut != null && hut.getAnchor() != null) {
                return hut.getAnchor();
            }
        }
        BlockPos townHall = com.wsteam.wandscape.content.colony.raid.RaidTownHall.findTownHall(colonyId);
        if (townHall != null) {
            return townHall;
        }
        for (var b : buildingApi.getColonyBuildings(colonyId)) {
            if (b != null && b.getAnchor() != null) {
                return b.getAnchor();
            }
        }
        return null;
    }

    /** NavigationSystem（MovementOps 的唯一驱动者）是否正在为这只 NPC 导航：NavigationState 非 IDLE。 */
    private boolean engineDrivingNavigation() {
        if (ecsEntityId < 0) return false;
        World world = World.getActive();
        if (world == null) return false;
        NavigationState nav = world.get(ecsEntityId, NavigationState.class);
        return nav != null && nav.mode != NavigationState.Mode.IDLE;
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(DATA_SKIN_VARIANT, -1);
        builder.define(DATA_HAT_COLOR, 0);
        builder.define(DATA_CASTING, false);
        builder.define(DATA_DEBUG_TARGET, Optional.empty());
        builder.define(DATA_OP_KIND, "");
        builder.define(DATA_STATUS_TEXT, "");
        builder.define(DATA_CAST_SPELL_ID, "");
    }

    // ============================================================
    // Lifecycle — ECS bridge
    // ============================================================

    @Override
    public void tick() {
        super.tick();
        if (level().isClientSide) return;

        // 像玩家一样拾取周围掉落物（范围与逻辑照搬玩家）
        if (pickupItems) {
            tickItemPickup();
        }

        // 传送引导：定身（法阵展开期间不跑不躲，靠 SelfDefenseHandler 的减伤 75% 硬吃）
        if (isTeleportChanneling(level().getGameTime())) {
            getNavigation().stop();
            setDeltaMovement(Vec3.ZERO);
        }

        // 脱战回血 + 魔力回复：idle NPC 也要执行，放在快路 return 之前
        tickHealthRegen();
        // 首 tick 满蓝填充（新 NPC / 旧存档迁移），此后每 10tick 结算回 1% 上限
        if (!magic.isManaSeeded()) {
            magic.setMana(getMaxMana());
            magic.markManaSeeded();
        }
        magic.tickRegen(getMaxMana(), com.wsteam.wandscape.foundation.util.BalanceValues.npcManaRegenTicks(),
                (float) com.wsteam.wandscape.foundation.util.BalanceValues.npcManaRegenFraction() * getEffectiveAttribute(AttributeType.MANA_REGEN));

        tickIdleSelfHeal();
        tickCastingState();
        tickCombatSway();
    }

    /** 安全距离横向摆动：每 tick 经 MoveControl.strafe 施加随机方向的侧移，让 NPC 在施法间隙不再站桩当
     *  固定炮台（像原版骷髅）。方向按概率随机翻转、幅度随机起伏——非固定周期钟摆。导航进行中
     *  （躲避/后撤/走位寻路）让位，不抢其轨迹。 */
    private void tickCombatSway() {
        if (!combatSway) return;
        if (!getNavigation().isDone()) return; // 有导航进行中，让位
        if (++swayRoamTicks >= GUARD_SWAY_FLIP_TICKS) {
            swayRoamTicks = 0;
            if (getRandom().nextFloat() < 0.35f) combatSwayDir = -combatSwayDir; // 随机换边
            combatSwayMag = 0.6f + getRandom().nextFloat() * 0.4f;               // 随机幅度起伏
        }
        // 前后分量（走位带微调，靠 distance band 而非随机）+ 侧向随机横移
        getMoveControl().strafe(combatSwayForward * 0.35f, combatSwayDir * combatSwayMag);
    }

    /**
     * ECS 驱动施法状态同步：casting/status/debug/op/faceTarget。
     * 子类可覆盖为完全接管（如敌对法师由自己的施法 goal 驱动 {@code isCasting}，
     * 而非 ECS 任务执行器）。
     */
    protected void tickCastingState() {
        boolean manual = manualCastTicks > 0;
        if (manual) manualCastTicks--;

        boolean working = false;
        boolean casting;
        World ecsWorld = com.wsteam.wandscape.content.task.ecs.World.getActive();
        if (ecsWorld != null && ecsEntityId > 0) {
            var exec = ecsWorld.get(ecsEntityId,
                    TaskExecutor.class);
            working = exec != null
                    && exec.state == ExecutorState.ACTIVE
                    && (exec.npcQueue.hasWork() || exec.globalTaskId != null);

            // 姿态与光束的掉线留余量：批次之间只有 1 tick 空窗，不该让手臂弹回站姿再弹回来。
            if (working) {
                castingGraceTicks = CASTING_GRACE_TICKS;
            } else if (castingGraceTicks > 0) {
                castingGraceTicks--;
            }
            casting = working || castingGraceTicks > 0;

            if (working && exec.currentOpTarget != null) {
                var t = exec.currentOpTarget;
                BlockPos target = new BlockPos(t.x(), t.y(), t.z());
                if (!target.equals(lastSyncedTarget)) {
                    setDebugTarget(target);
                    lastSyncedTarget = target;
                }
                String kind = exec.currentOpKind != null ? exec.currentOpKind : "";
                if (!kind.equals(lastSyncedOpKind)) {
                    setOpKind(exec.currentOpKind);
                    lastSyncedOpKind = kind;
                }
                faceTarget(target);
            } else if (working || !casting) {
                // 「在干活但这一拍没有 op 目标」（如正走路去工地）立刻清光束——渲染侧只认「有目标才拉光束」；
                // 余量期内（已停工、姿态还没掉）则保留上一帧目标，别在批次之间的空窗里闪一下。
                if (lastSyncedTarget != null) {
                    setDebugTarget(null);
                    lastSyncedTarget = null;
                }
                if (!lastSyncedOpKind.isEmpty()) {
                    setOpKind(null);
                    lastSyncedOpKind = "";
                }
            }

            // 状态串（头上那行）每 tick 现算，不许再为「空闲 NPC」省这一步：
            // 多法师拆批后批次之间只隔 1 tick，一旦节流（旧写法 20 tick），客户端会整整 1 秒
            // 看不到施法姿态 / 光束 / 朝向的更新——方块一直在放，法师动作却一顿一顿（实测就是这个）。
            String status = computeStatusText(ecsWorld);
            if (!status.equals(getStatusText())) {
                setStatusText(status);
            }
        } else {
            castingGraceTicks = 0;
            casting = false;
            if (!getStatusText().isEmpty()) {
                setStatusText("");
            }
        }

        if (manual) casting = true;
        if (casting != isCasting()) {
            setCasting(casting);
            if (!casting) {
                setCastSpellId("");
            }
        }
        // 施法不再硬钉移动（getNavigation().stop + 清零速度）：光束等长施法会让 isCasting 连续
        // 数百 tick 为 true，硬钉会把战斗走位（风筝/群殴/投掷物躲避，由 ECS 导航驱动）整个钉死——
        // 「释放光束不走位」的根因。现在 isCasting 期间也能走位；空闲乱走由游荡 goal 自己让路
        // （RandomStrollGoal 尊重 isEngineIdle/isCasting，见 registerGoals）。
    }

    // ============================================================
    // 施法几何（与客户端渲染器/模型同一套，保证法阵/光束落在持杖手上）
    // 右臂举杖姿态基准角统一在此，避免模型/渲染/服务端三处硬编码漂移。
    // 瞄准目标时 faceTarget() 设置 getXRot（俯仰角），手臂角度随之指向目标。
    // ============================================================

    /** 举杖姿态右臂 xRot 基准角（弧度）：模型 rightArm.xRot = 此值 + 俯仰角。 */
    public static final double CAST_ARM_ANGLE = -1.2;
    /** 手臂长度（方块）。 */
    public static final double CAST_ARM_LENGTH = 0.75;

    /** 当前右臂抬起角（弧度）= 基准角 + NPC 俯仰角。getXRot 由 faceTarget() 对准目标时设置。 */
    public double getCastArmAngle() {
        return CAST_ARM_ANGLE + Math.toRadians(getXRot());
    }

    /** 持法杖的右手世界位置。 */
    public Vec3 getStaffPosition() {
        double yawRad = Math.toRadians(yBodyRot);
        double cos = Math.cos(yawRad);
        double sin = Math.sin(yawRad);
        double armAngle = getCastArmAngle();
        double deltaY = -CAST_ARM_LENGTH * (Math.cos(armAngle) - Math.cos(CAST_ARM_ANGLE));
        double deltaFwd = -CAST_ARM_LENGTH * (Math.sin(armAngle) - Math.sin(CAST_ARM_ANGLE));
        double fwd = 0.6 + deltaFwd;
        double oy = getY() + 1.5 + deltaY;
        double ox = getX() - 0.65 * cos - fwd * sin;
        double oz = getZ() - 0.65 * sin + fwd * cos;
        return new Vec3(ox, oy, oz);
    }

    /** 水平正前方向（基于 yBodyRot，与 spawnCastRay 无目标 fallback 一致）。 */
    public Vec3 getFacingDirection() {
        double yawRad = Math.toRadians(yBodyRot);
        return new Vec3(-Math.sin(yawRad), 0, Math.cos(yawRad)).normalize();
    }

    /** Face the NPC toward a target block (yaw from horizontal, pitch from vertical angle). */
    public void faceTarget(BlockPos target) {
        faceTarget(Vec3.atCenterOf(target));
    }

    /** Face the NPC toward a 3D position vector (yaw from horizontal, pitch from vertical angle). */
    public void faceTarget(Vec3 target) {
        double dx = target.x - getX();
        double dz = target.z - getZ();
        float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90f;
        setYRot(yaw);
        yBodyRot = yaw;
        yHeadRot = yaw;
        double dy = target.y - getEyeY();
        double hDist = Math.sqrt(dx * dx + dz * dz);
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, hDist));
        setXRot(pitch);
    }

    // ============================================================
    // Status text (shown above NPC head)
    // ============================================================

    /**
     * Compute a short status string from ECS state for overhead display.
     */
    private String computeStatusText(World ecsWorld) {
        if (ecsWorld == null || ecsEntityId < 0) return "";

        var exec = ecsWorld.get(ecsEntityId, TaskExecutor.class);
        var nav = ecsWorld.get(ecsEntityId, NavigationState.class);

        // 1. Navigation states (visible even if idle task-wise)
        if (nav != null) {
            switch (nav.mode) {
                case TELEPORT_WAITING -> { return "waiting_magic"; }
                case TELEPORT_RITUAL   -> { return "waiting_teleport"; }
                case PATHFINDING       -> { return "moving"; }
            }
        }

        // 2. No task executor or no work → idle
        if (exec == null || !(exec.npcQueue.hasWork() || exec.globalTaskId != null) || exec.state == ExecutorState.IDLE) return "idle";

        // 3. Pending async future (navigation or channeled op)
        if (exec.pendingFuture != null && !exec.pendingFuture.isDone()) {
            if (exec.pendingFutureIsNav) return "moving";
            // Channeled op in progress
            String kind = exec.currentOpKind;
            if (kind != null) {
                if (kind.startsWith("block_interact:")) {
                    String action = kind.substring("block_interact:".length());
                    return actionKey(action);
                }
                if (kind.startsWith("ritual:")) {
                    String ritual = kind.substring("ritual:".length());
                    return ritualKey(ritual);
                }
                if (kind.equals("combat")) return "combat";
            }
            return "guiding";
        }

        // 4. Actively executing
        if (exec.state == ExecutorState.ACTIVE) {
            if (exec.currentSequence != null) {
                return "task:" + exec.currentSequence.label();
            }
            String kind = exec.currentOpKind;
            if (kind != null) {
                if (kind.startsWith("block_interact:")) {
                    return actionKey(kind.substring("block_interact:".length()));
                }
                if (kind.startsWith("ritual:")) {
                    return ritualKey(kind.substring("ritual:".length()));
                }
                if (kind.equals("transform")) return "transforming";
                if (kind.equals("combat")) return "combat";
            }
            return "executing";
        }

        if (exec.state == ExecutorState.WAITING) return "waiting";

        return "";
    }

    private static String actionKey(String action) {
        return switch (action) {
            case "gather" -> "gathering";
            case "place" -> "placing";
            case "break" -> "breaking";
            case "interact" -> "interacting";
            case "cast" -> "casting";
            default -> "op:" + action;
        };
    }

    private static String ritualKey(String ritual) {
        return switch (ritual) {
            case "self_teleport" -> "teleporting";
            case "lightning" -> "summon_lightning";
            case "portal_gate" -> "portal_gate";
            case "rain_call" -> "rain_call";
            case "clear_weather" -> "clear_weather";
            default -> "ritual:" + ritual;
        };
    }

    /**
     * Client-side fallback (zh) for a status key, shown only when the lang
     * entry is missing. Keys prefixed {@code op:}/{@code ritual:}/{@code task:}
     * carry dynamic payloads：整串当键查不中，由渲染层拆前缀查
     * {@code npc.wandscape.state.op|ritual|task} 并代入 payload，这里只管固定状态。
     */
    public static String statusFallback(String statusKey) {
        return switch (statusKey) {
            case "waiting_magic" -> "等待魔力";
            case "waiting_teleport" -> "等待传送";
            case "moving" -> "移动中";
            case "idle" -> "空闲";
            case "gathering" -> "采集中";
            case "placing" -> "放置中";
            case "breaking" -> "破坏中";
            case "interacting" -> "交互中";
            case "casting" -> "施法中";
            case "combat" -> "战斗中";
            case "guiding" -> "引导中";
            case "transforming" -> "建造中";
            case "executing" -> "执行中";
            case "waiting" -> "等待中";
            case "teleporting" -> "传送中";
            case "summon_lightning" -> "召唤雷电";
            case "portal_gate" -> "开启传送门";
            case "rain_call" -> "祈雨";
            case "clear_weather" -> "驱云";
            default -> statusKey;
        };
    }

    @Override
    public InteractionResult mobInteract(Player player, InteractionHand hand) {
        if (level().isClientSide) {
            return InteractionResult.SUCCESS;
        }
        // 潜行右键：若手持约定物品（如盟誓戒指），交由物品自身处理（存/放法师），不开信息菜单
        if (player.isShiftKeyDown() && player.getItemInHand(hand).getItem()
                instanceof com.wsteam.wandscape.api.NpcSneakInteractHook binder) {
            binder.onShiftClickNpc((ServerPlayer) player, this, hand);
            return InteractionResult.CONSUME;
        }
        // 非潜行右键：若手持玩家权杖（和平/跟随/庇护/敌对），交由物品处理（不开信息菜单）
        if (!player.isShiftKeyDown() && player.getItemInHand(hand).getItem()
                instanceof NpcInteractHook hook) {
            hook.onInteractNpc((ServerPlayer) player, this, hand);
            return InteractionResult.CONSUME;
        }
        // 档位：打开法师装备/信息菜单 = MANAGER（映射「法师装备」）；他人小镇法师一律拒止。
        if (colonyId != null
                && !com.wsteam.wandscape.content.npc.internal.EntityComponentBridge.PLACEHOLDER_COLONY.equals(colonyId)
                && player instanceof ServerPlayer sp
                && !com.wsteam.wandscape.content.colony.ownership.ColonyOwnership
                        .hasRole(sp, colonyId, ColonyRole.MANAGER)) {
            com.wsteam.wandscape.content.colony.ownership.ColonyOwnership.deny(sp, "mage", "法师");
            return InteractionResult.CONSUME;
        }
        // 打开 NPC 装备容器菜单（4 盔甲 + 1 法杖 + 玩家背包，全部真实 vanilla 槽）
        if (player instanceof ServerPlayer sp) {
            sp.openMenu(new net.minecraft.world.SimpleMenuProvider(
                    (id, inv, p) -> new NpcMenu(id, inv, this),
                    Component.literal("NPC Info")));
            // 下一 tick 补发数据（客户端屏幕就绪后刷新名字/属性等）
            sp.serverLevel().getServer().execute(() -> {
                if (!isRemoved() && sp.containerMenu instanceof NpcMenu) {
                    Net.toPlayer(sp, NpcDataPacket.from(WandscapeNpc.this));
                }
            });
        }
        return InteractionResult.CONSUME;
    }

    // ── Default wand tracking ──

    /** Whether the NPC still has the default spawned wand (prevent player from taking it). */
    public boolean hasDefaultWand() {
        return hasDefaultWand;
    }

    public void setHasDefaultWand(boolean value) {
        this.hasDefaultWand = value;
    }

    @Override
    public void onAddedToLevel() {
        super.onAddedToLevel();
        if (!level().isClientSide) {
            // Give the mage a name if it doesn't have one (spawn egg / colony spawns;
            // tavern-recruited and revived mages already carry a name). Assign once —
            // the custom name persists through save/load, so this is a no-op later.
            // The colony's naming rule applies when the mage spawns inside one.
            if (!hasCustomName()) {
                setCustomName(com.wsteam.wandscape.foundation.util.CharacterNames.displayComponent(
                        generateRandomNpcName(detectNamingStyle())));
                setCustomNameVisible(true);
            }
            // 默认装备 beam + meteor（初始殖民地法师 / 旧存档无字段迁移），此后玩家经策略页装备卷轴改。
            // 分类由 MagicDef 数据驱动（core 组件不依赖 magic，种子在实体层做）；
            // SPECIAL/ALTAR 魔法（heal/teleport/revive）为系统固有，不进装备槽。
            // 刷怪蛋生成的殖民地法师不自动装备起始战斗魔法——起始法术是殖民地创建的基建奖励，
            // 不是法师物种属性；敌对测试法师（EvilMage，isColonyNpc=false）保留默认装备作实战测试目标。
            if (EquippedMagicComponent.shouldSeedDefaults(spellbookLoaded, !equippedMagic.isEmpty(),
                    getSpawnType() == MobSpawnType.SPAWN_EGG, isColonyNpc())) {
                for (String defaultSpell : EquippedMagicComponent.DEFAULT_EQUIP) {
                    String cat = SpellbookLoader.equippableCategoryOf(defaultSpell);
                    if (cat != null) {
                        equippedMagic.equip(cat, defaultSpell);
                    }
                }
            }
            if (getSkinVariant() < 0) {
                this.entityData.set(DATA_SKIN_VARIANT, random.nextInt(SKIN_VARIANT_COUNT));
            }
            if (getHatColor() == 0) {
                this.entityData.set(DATA_HAT_COLOR, generateRandomHatColor());
            }
            // Equip wand on initial spawn so casting animation shows the item
            if (getItemInHand(InteractionHand.MAIN_HAND).isEmpty()) {
                setItemInHand(InteractionHand.MAIN_HAND,
                        new ItemStack(Wandscape.WAND.get()));
            }
            // 旧存档盔甲迁移落地（1.10.6 之前盔甲存自定义 armorInventory tag，现迁入 vanilla 槽；
            // 随后原版每 tick 装备结算接管属性）。必须在 ECS join 之前，让 syncIronArmorAttributes 读到迁移后的槽。
            if (!pendingArmorMigration.isEmpty()) {
                for (int i = 0; i < ARMOR_SLOT_COUNT && i < pendingArmorMigration.size(); i++) {
                    setItemSlot(ARMOR_VANILLA_SLOTS[i], pendingArmorMigration.get(i));
                }
                pendingArmorMigration.clear();
                Log.info(TAG, "Migrated legacy armorInventory to vanilla slots for {}",
                        getUUID().toString().substring(0, 8));
            }
            // Prevent vanilla despawn — NPC persistence is managed by the colony/engine
            this.setPersistenceRequired();

            // 属性桥接：实体从 NBT 加载（如区块加载/戒指放出）时不走 setItemSlot，在此主动同步法杖与铁魔法护甲
            syncWandAttributes();
            syncIronArmorAttributes();

            if (isColonyNpc()) {
                World world = com.wsteam.wandscape.content.task.ecs.World.getActive();
                if (world != null) {
                    EntityComponentBridge.INSTANCE.onNpcJoinWorld(this, world);
                } else {
                    // Engine not yet bootstrapped — entity loaded before ServerStartingEvent.
                    // Defer registration until the next tick.
                    Log.warn(TAG, "NPC {} onAddedToLevel but Engine World is null — deferring ECS registration",
                            getUUID().toString().substring(0, 8));
                    EntityComponentBridge.INSTANCE.deferJoin(this);
                }
            }
        }
    }

    /**
     * 是否作为小镇 NPC 注册进 ECS（加入任务调度/属性权威/死亡记录等）。
     * 敌对测试法师等独立实体覆盖为 false：保留外观/魔法表/法杖初始化，但不进 ECS，
     * 也因此在死亡记录与村民索敌增强中被排除（见 NpcDeathHandler / HostileTargetingHandler）。
     */
    public boolean isColonyNpc() {
        return true;
    }

    private int generateRandomHatColor() {
        float hue = random.nextFloat();
        float saturation = 0.5f + random.nextFloat() * 0.5f;
        float brightness = 0.3f + random.nextFloat() * 0.7f;
        int rgb = java.awt.Color.HSBtoRGB(hue, saturation, brightness);
        return 0xFF000000 | (rgb & 0x00FFFFFF);
    }

    @Override
    public void onRemovedFromLevel() {
        RemovalReason reason = getRemovalReason();
        if (!level().isClientSide && reason != null) {
            World world = com.wsteam.wandscape.content.task.ecs.World.getActive();

            // CHANGED_DIMENSION: entity is transitioning to another dimension,
            // not leaving the world. Skip all cleanup — ECS components stay.
            if (reason == RemovalReason.CHANGED_DIMENSION) {
                super.onRemovedFromLevel();
                return;
            }

            // KILLED / DISCARDED: entity is destroyed (died, /kill, despawn).
            // Release global task for reassignment (preserve stepIndex),
            // then destroy ECS components. Private queue is discarded.
            if (reason == RemovalReason.KILLED || reason == RemovalReason.DISCARDED) {
                if (world != null) {
                    // 释放全局任务供重派 / 取消资源预留 / 取消在途运输 / 移除 ECS 组件——
                    // 四件事全部集中在桥的 onWorkerLeaveWorld，第三方工作者
                    // 走同一份清理，不会漏项造出「幽灵工作者占着全局任务不干活」。
                    EntityComponentBridge.INSTANCE.onWorkerLeaveWorld(this, world);
                }
            }
            // UNLOADED_TO_CHUNK / UNLOADED_WITH_PLAYER:
            // Entity still exists, just unloaded. Keep ECS components alive
            // for reconnection when the chunk/player returns.
        }
        super.onRemovedFromLevel();
    }

    // ============================================================
    // NBT persistence
    // ============================================================

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putInt("SkinVariant", getSkinVariant());
        tag.putInt("HatColor", getHatColor());
        tag.putLong("EcsEntityId", ecsEntityId);
        tag.putFloat("currentMana", magic.getMana());
        tag.putInt("manaRegenAccum", magic.getManaRegenAccum());
        tag.putInt("spellLockTicks", magic.getLockTicks());
        tag.putBoolean("manaSeeded", magic.isManaSeeded());
        CompoundTag magicCds = new CompoundTag();
        for (Map.Entry<String, Integer> e : magic.getCooldowns().entrySet()) {
            magicCds.putInt(e.getKey(), e.getValue());
        }
        tag.put("magicCooldowns", magicCds);
        tag.putInt("regenCooldown", regenCooldown);
        tag.putInt("regenAccum", regenAccum);
        tag.putBoolean("hasDefaultWand", hasDefaultWand);
        tag.putBoolean("PeaceMode", peaceMode);
        tag.putBoolean("FollowMode", followMode);
        tag.putBoolean("PickupItems", pickupItems);
        tag.putBoolean("AutoPickupItems", autoPickupItems);
        if (followerUuid != null) {
            tag.putUUID("FollowerUuid", followerUuid);
        }
        // 盔甲格：由 super.addAdditionalSaveData 写 vanilla ArmorItems/HandItems，无需额外保存
        // 施法决策：已装备魔法（按分类 4 桶、桶内槽位序）+ 策略预设 + 自定义优先级（保留作覆盖）
        CompoundTag spellbookEquip = new CompoundTag();
        for (String cat : EquippedMagicComponent.CATEGORIES) {
            List<EquippedMagicComponent.SpellEntry> slot = equippedMagic.listEntries(cat);
            if (!slot.isEmpty()) {
                ListTag catList = new ListTag();
                for (EquippedMagicComponent.SpellEntry entry : slot) {
                    catList.add(StringTag.valueOf(entry.toFlatString()));
                }
                spellbookEquip.put(cat, catList);
            }
        }
        tag.put("spellbookEquip", spellbookEquip);
        tag.putString("castStrategyPreset", castStrategy.preset().name());
        ListTag customPriority = new ListTag();
        for (String id : castStrategy.customPriority()) {
            customPriority.add(StringTag.valueOf(id));
        }
        tag.put("castStrategyPriority", customPriority);
        tag.putBoolean("castStrategyConfigured", castStrategy.configured());
        if (colonyId != null) {
            tag.putUUID("colonyId", colonyId);
        }
        tag.putInt("npcLevel", level);
        if (homeHutId != null) {
            tag.putUUID("homeHutId", homeHutId);
        }
        tag.put("Inventory", this.inventory.createTag(registryAccess()));
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        if (tag.contains("SkinVariant")) {
            this.entityData.set(DATA_SKIN_VARIANT, tag.getInt("SkinVariant"));
        }
        if (tag.contains("HatColor")) {
            this.entityData.set(DATA_HAT_COLOR, tag.getInt("HatColor"));
        }
        ecsEntityId = tag.getLong("EcsEntityId");
        if (tag.contains("maxHp", Tag.TAG_ANY_NUMERIC)) {
            setBaseAttributeValue(AttributeType.MAX_HP, tag.getFloat("maxHp"));
        }
        if (tag.contains("moveSpeed", Tag.TAG_ANY_NUMERIC)) {
            setBaseAttributeValue(AttributeType.MOVE_SPEED, tag.getFloat("moveSpeed"));
        }
        if (tag.contains("spellPower", Tag.TAG_ANY_NUMERIC)) {
            setBaseAttributeValue(AttributeType.SPELL_POWER, tag.getFloat("spellPower"));
        }
        if (tag.contains("workSpeed", Tag.TAG_ANY_NUMERIC)) {
            setBaseAttributeValue(AttributeType.WORK_SPEED, tag.getFloat("workSpeed"));
        }
        if (tag.contains("spellSpeed", Tag.TAG_ANY_NUMERIC)) {
            setBaseAttributeValue(AttributeType.SPELL_SPEED, tag.getFloat("spellSpeed"));
        }
        if (tag.contains("armorValue", Tag.TAG_ANY_NUMERIC)) {
            setBaseAttributeValue(AttributeType.ARMOR_VALUE, tag.getFloat("armorValue"));
        }
        if (tag.contains("maxMana", Tag.TAG_ANY_NUMERIC)) {
            setBaseAttributeValue(AttributeType.MAX_MANA, tag.getFloat("maxMana"));
        }
        Map<String, Integer> cds = new HashMap<>();
        if (tag.contains("magicCooldowns")) {
            CompoundTag mc = tag.getCompound("magicCooldowns");
            for (String key : mc.getAllKeys()) {
                cds.put(key, mc.getInt(key));
            }
        }
        magic.load(tag.getFloat("currentMana"), tag.getInt("manaRegenAccum"),
                tag.getInt("spellLockTicks"), tag.getBoolean("manaSeeded"), cds);
        regenCooldown = tag.getInt("regenCooldown");
        regenAccum = tag.getInt("regenAccum");
        hasDefaultWand = tag.getBoolean("hasDefaultWand");
        peaceMode = tag.getBoolean("PeaceMode");
        followMode = tag.getBoolean("FollowMode");
        if (tag.contains("PickupItems")) {
            pickupItems = tag.getBoolean("PickupItems");
        }
        if (tag.contains("AutoPickupItems")) {
            autoPickupItems = tag.getBoolean("AutoPickupItems");
        }
        if (tag.hasUUID("FollowerUuid")) {
            followerUuid = tag.getUUID("FollowerUuid");
        } else {
            followerUuid = null;
        }
        // 旧存档迁移：1.10.6 之前盔甲存于自定义 armorInventory tag。vanilla 槽（ArmorItems）
        // 已由 super 读出；若 vanilla 槽全空且旧 tag 存在，暂存待 onAddedToLevel 用 setItemSlot
        // 写入（加载期不直接 setItemSlot，与 vanilla 加载顺序一致）。
        if (tag.contains("armorInventory", Tag.TAG_LIST)) {
            boolean vanillaSlotsEmpty = true;
            for (int i = 0; i < ARMOR_SLOT_COUNT; i++) {
                if (!getItemBySlot(ARMOR_VANILLA_SLOTS[i]).isEmpty()) {
                    vanillaSlotsEmpty = false;
                    break;
                }
            }
            if (vanillaSlotsEmpty) {
                ListTag armorList = tag.getList("armorInventory", Tag.TAG_COMPOUND);
                pendingArmorMigration.clear();
                for (int i = 0; i < ARMOR_SLOT_COUNT && i < armorList.size(); i++) {
                    pendingArmorMigration.add(
                            ItemStack.parseOptional(registryAccess(), armorList.getCompound(i)));
                }
            }
        }
        // 施法决策恢复：仅新存档（spellbookEquip）加载；旧存档丢弃 spellbookIds 与优先级
        // （B 阶段决策），组件留空 → onAddedToLevel 种默认 beam+meteor，策略回出厂 balanced/未配置。
        if (tag.contains("spellbookEquip")) {
            spellbookLoaded = true;
            CompoundTag equipTag = tag.getCompound("spellbookEquip");
            for (String cat : EquippedMagicComponent.CATEGORIES) {
                if (equipTag.contains(cat, Tag.TAG_LIST)) {
                    ListTag slot = equipTag.getList(cat, Tag.TAG_STRING);
                    for (int i = 0; i < slot.size(); i++) {
                        EquippedMagicComponent.SpellEntry entry = EquippedMagicComponent.SpellEntry.parse(slot.getString(i));
                        if (!entry.id().isBlank()) {
                            equippedMagic.equip(cat, entry);
                        }
                    }
                }
            }
            castStrategy.setPreset(tag.getString("castStrategyPreset"));
            if (tag.contains("castStrategyPriority")) {
                ListTag pl = tag.getList("castStrategyPriority", Tag.TAG_STRING);
                if (!pl.isEmpty()) {
                    List<String> pri = new ArrayList<>(pl.size());
                    for (int i = 0; i < pl.size(); i++) {
                        pri.add(pl.getString(i));
                    }
                    castStrategy.setCustomPriority(pri);
                }
            }
            if (tag.contains("castStrategyConfigured")) {
                castStrategy.setConfigured(tag.getBoolean("castStrategyConfigured"));
            } else {
                castStrategy.setConfigured("CUSTOM".equals(tag.getString("castStrategyPreset")));
            }
        }
        if (tag.hasUUID("colonyId")) {
            colonyId = tag.getUUID("colonyId");
        }
        if (tag.contains("npcLevel")) {
            level = Math.max(1, tag.getInt("npcLevel"));
        }
        if (tag.hasUUID("homeHutId")) {
            homeHutId = tag.getUUID("homeHutId");
        }
        if (tag.contains("Inventory", Tag.TAG_LIST)) {
            this.inventory.fromTag(tag.getList("Inventory", Tag.TAG_COMPOUND), registryAccess());
        }
    }

    // ============================================================
    // Helpers
    // ============================================================

    /** Whether the NPC is idle (no ECS work). Used by NpcApiImpl. */
    public boolean isEngineIdle() {
        if (ecsEntityId < 0) return true;
        World world = com.wsteam.wandscape.content.task.ecs.World.getActive();
        if (world == null) return true;
        var exec = world.get(ecsEntityId, TaskExecutor.class);
        return exec == null || !(exec.npcQueue.hasWork() || exec.globalTaskId != null);
    }

    /** 引擎有任务 / 施法中 / 手动引导时禁止空闲游荡（RandomStrollGoal 让路用）。
     *  施法不再由 tickCastingState 硬钉停移动（战斗走位需要 isCasting 期间能移动），
     *  空闲乱走改由游荡 goal 在此自行让路——与 FollowPlayerGoal.busy() 同语义。 */
    private boolean noIdleWander() {
        return !isEngineIdle() || isCasting() || manualCastTicks > 0;
    }

    @Nullable
    public UUID getCurrentTaskId() {
        if (ecsEntityId < 0) return null;
        World world = com.wsteam.wandscape.content.task.ecs.World.getActive();
        if (world == null) return null;
        var exec = world.get(ecsEntityId, TaskExecutor.class);
        return exec != null && exec.globalTaskId != null
                ? new UUID(0, exec.globalTaskId) : null;
    }

    /** In-game display name for the NPC (resolved to the current language). */
    public String getNpcName() {
        if (!hasCustomName()) return "Mage";
        return com.wsteam.wandscape.foundation.util.CharacterNames.localizedString(getCustomName().getString());
    }

    // ── Auto-generated mage names ──
    // Only used when a mage has no custom name (spawn egg / colony spawns).
    // Tavern-recruited and revived mages keep their own names. The naming rule
    // of the colony the mage spawns inside applies; outside any colony the
    // default style (FANTASY) is used.

    /** Roll a random name key for the given style. */
    public static String generateRandomNpcName(com.wsteam.wandscape.foundation.util.NameStyle style) {
        return com.wsteam.wandscape.foundation.util.CharacterNames.generateRandomNameKey(style);
    }

    /** The naming rule of the colony this mage is spawning inside, if any. */
    private com.wsteam.wandscape.foundation.util.NameStyle detectNamingStyle() {
        var colonyApi = com.wsteam.wandscape.api.WandscapeApis.getColonyApiSilently();
        if (colonyApi != null) {
            UUID detected = colonyApi.getColonyId(blockPosition());
            if (detected != null) {
                return colonyApi.getNamingStyle(detected);
            }
        }
        return com.wsteam.wandscape.foundation.util.NameStyle.FANTASY;
    }

    // ============================================================
    // Work animation (called from engine boundary on op completion)
    // ============================================================

    /**
     * Visual feedback for work completion: arm swing + particles at target.
     * Called from AsyncTransformExecutor when a block op finishes.
     */
    public void doWorkAnimation(BlockPos target) {
        // 与第三方工作者共用同一套表现，避免两处粒子参数各自漂移
        com.wsteam.wandscape.content.npc.worker.WorkerFx.playWorkAnimation(this, target);
    }

    // ============================================================
    // 跟随模式：目标玩家距离 > 5 格时走向玩家（独立于 ECS 导航，空闲时才生效）
    // ============================================================

    /** 跟随起步距离平方（5²）。 */
    private static final double FOLLOW_START_DIST_SQ = 5.0 * 5.0;
    /** 跟随停止距离平方（3²）：进入该范围后停下，避免在 5 格边界反复启停。 */
    private static final double FOLLOW_STOP_DIST_SQ = 3.0 * 3.0;
    /** 跟随移动速度系数（作用于基础移速）。 */
    private static final double FOLLOW_SPEED = 1.0;
    /** 跟随远距离直接传送阈值平方（24² = 576）：超出此距离直接启动传送仪式。 */
    private static final double FOLLOW_TELEPORT_FAR_DIST_SQ = 24.0 * 24.0;
    /** 跟随寻路失败/卡住时触发传送的最小距离平方（10² = 100）：防止贴脸卡住微移乱传。 */
    private static final double FOLLOW_TELEPORT_MIN_DIST_SQ = 10.0 * 10.0;
    /** 跟随卡住判定最大容忍 tick（60 tick = 3秒无明显位移且在寻路中）。 */
    private static final int FOLLOW_STUCK_LIMIT_TICKS = 60;
    /** 寻路连续失败判定传送最大重试次数（3 次寻路失败）。 */
    private static final int FOLLOW_MAX_FAILED_PATHS = 3;

    // ── 跟随玩家目标（跟随模式）：走原版寻路直走 player，独立于 ECS 导航 ──

    private class FollowPlayerGoal extends Goal {
        private int repathCooldown = 0;
        private int stuckTicks = 0;
        private int failedPathAttempts = 0;
        private Vec3 lastPos = Vec3.ZERO;

        FollowPlayerGoal() {
            setFlags(EnumSet.of(Goal.Flag.MOVE));
        }

        @Nullable
        private Player follower() {
            return getFollowerPlayer();
        }

        /** ECS 任务/施法/手动引导/传送接管时让路，跟随不抢导航。
         *  isEngineIdle 直读 ECS（无轮询延迟），任务一入队立即让路。 */
        private boolean busy() {
            return !isEngineIdle() || suppressWandering || isCasting() || manualCastTicks > 0
                    || isTeleportChanneling(level().getGameTime());
        }

        @Override
        public boolean canUse() {
            if (!followMode || busy()) return false;
            Player p = follower();
            return p != null && distanceToSqr(p) > FOLLOW_START_DIST_SQ;
        }

        @Override
        public boolean canContinueToUse() {
            if (!followMode || busy()) return false;
            Player p = follower();
            return p != null && distanceToSqr(p) > FOLLOW_STOP_DIST_SQ;
        }

        @Override
        public void start() {
            this.repathCooldown = 0;
            this.stuckTicks = 0;
            this.failedPathAttempts = 0;
            this.lastPos = position();
        }

        @Override
        public void tick() {
            Player p = follower();
            if (p == null) return;

            if (isTeleportChanneling(level().getGameTime())) {
                getNavigation().stop();
                return;
            }

            double distSq = distanceToSqr(p);

            // 1. 距离过远（>= 24 格）：超出正常地面跟随视野范围，直接启动自传送仪式
            if (distSq >= FOLLOW_TELEPORT_FAR_DIST_SQ) {
                if (tryTeleportToPlayer(p)) {
                    return;
                }
            }

            // 2. 采样当前坐标，检测是否在寻路移动中卡住
            if (position().distanceToSqr(lastPos) < 0.04) {
                stuckTicks++;
            } else {
                stuckTicks = 0;
                lastPos = position();
            }

            // 3. 卡住超时判定（>= 10 格且 60 tick 卡在障碍处无法前移）
            if (distSq >= FOLLOW_TELEPORT_MIN_DIST_SQ && stuckTicks >= FOLLOW_STUCK_LIMIT_TICKS) {
                if (tryTeleportToPlayer(p)) {
                    stuckTicks = 0;
                    return;
                }
            }

            // 4. 周期寻路推进与寻路失败判定
            if (getNavigation().isDone() || --repathCooldown <= 0) {
                repathCooldown = 10;
                boolean ok = getNavigation().moveTo(p, FOLLOW_SPEED);
                if (!ok || getNavigation().getPath() == null) {
                    failedPathAttempts++;
                    if (distSq >= FOLLOW_TELEPORT_MIN_DIST_SQ && failedPathAttempts >= FOLLOW_MAX_FAILED_PATHS) {
                        if (tryTeleportToPlayer(p)) {
                            failedPathAttempts = 0;
                            return;
                        }
                    }
                } else {
                    failedPathAttempts = 0;
                }
            }
        }

        @Override
        public void stop() {
            this.stuckTicks = 0;
            this.failedPathAttempts = 0;
            // 任务/施法接管时不清 navigation（NavigationSystem 自己会驱动/重寻路）；
            // 仅在空闲状态下取消（如玩家取消跟随）。
            if (!suppressWandering && !isCasting() && !isTeleportChanneling(level().getGameTime())) {
                getNavigation().stop();
            }
        }

        /** 尝试复用 self_teleport 自传送仪式传送至跟随玩家身旁。 */
        private boolean tryTeleportToPlayer(Player p) {
            // onGround 守卫为“不被击退悬空才传送”；水中游泳同样 onGround 恒 false 但非击退——
            // 不豁免的话，困在高岸水池里的跟随法师（玩家 >10 格外）会每 tick 尝试传送却永远失败。
            if (!onGround() && !isInWater()) return false;
            if (isTeleportChanneling(level().getGameTime())) return false;
            if (!(level() instanceof ServerLevel serverLevel)) return false;

            TaskRuntime runtime = TaskRuntime.getActive();
            World world = runtime != null ? runtime.getWorld() : null;
            if (world == null || world.ritualOps == null) return false;

            long casterId = ecsEntityId;
            if (casterId <= 0) {
                Long mapped = EntityComponentBridge.INSTANCE.getEcsId(getUUID());
                if (mapped != null && mapped > 0) {
                    casterId = mapped;
                    ecsEntityId = mapped;
                } else {
                    return false;
                }
            }

            double distSq = distanceToSqr(p);
            boolean emergency = distSq >= 48.0 * 48.0 || stuckTicks >= 200;

            MagicDef tp = SpellbookLoader.getSpec("teleport");
            int tpCd = tp != null ? tp.baseCooldown() : 150;
            int tpMana = tp != null ? tp.manaCost() : 30;
            int channelTicks = WandscapeRitualOps.channelTicks(RitualId.SELF_TELEPORT);

            boolean castSuccess = tryCastSpell("teleport", tpCd, tpMana, channelTicks);
            if (!castSuccess) {
                if (emergency) {
                    // 紧急情况（超出寻路范围或严重卡死）：即使魔力不足或 CD 中也强制执行兜底传送
                    magic.spendMana(magic.getMana());
                    startManualCast("teleport", channelTicks);
                } else {
                    return false;
                }
            } else {
                setCastSpellId("teleport");
            }

            markTeleportChanneling(serverLevel.getGameTime(), channelTicks);
            getNavigation().stop();
            setDeltaMovement(Vec3.ZERO);

            GridPos target = new GridPos(p.getBlockX(), p.getBlockY(), p.getBlockZ());
            world.ritualOps.beginRitual(RitualId.SELF_TELEPORT, target, world, casterId, Map.of());

            Log.debug(LogCategory.NPC, "follow",
                    "NPC {} follow-teleport ritual started → player {} at ({},{},{}), distSq={}",
                    casterId, p.getName().getString(), target.x(), target.y(), target.z(), String.format("%.1f", distSq));
            return true;
        }
    }

    // ============================================================
    // 自动拾取掉落物目标：
    // 当处于空闲状态且周围（默认 16 格）有可拾取掉落物时，走到掉落物位置拾取。
    // 优先级低于自防御（优先战斗，战斗完才捡东西）。
    // ============================================================

    public static final double AUTO_PICKUP_RANGE = 16.0;

    private class AutoPickupItemGoal extends Goal {
        private static final int SEARCH_INTERVAL_TICKS = 10;
        private static final int STUCK_LIMIT_TICKS = 100;

        @Nullable
        private ItemEntity targetItem = null;
        private int repathCooldown = 0;
        private int searchCooldown = 0;
        private int stuckTicks = 0;
        private Vec3 lastPos = Vec3.ZERO;
        private final Map<UUID, Long> unreachableCooldowns = new HashMap<>();

        AutoPickupItemGoal() {
            setFlags(EnumSet.of(Goal.Flag.MOVE));
        }

        private boolean isBusyOrThreatened() {
            return !isEngineIdle() || suppressWandering || isCasting() || manualCastTicks > 0
                    || hasCombatThreat();
        }

        @Override
        public boolean canUse() {
            if (!autoPickupItems || !pickupItems || isBusyOrThreatened()) {
                return false;
            }
            if (--searchCooldown > 0) return false;
            searchCooldown = SEARCH_INTERVAL_TICKS;

            if (followMode) {
                Player player = getFollowerPlayer();
                if (player != null && distanceToSqr(player) > FOLLOW_START_DIST_SQ) {
                    return false;
                }
            }

            cleanCooldowns();
            targetItem = findNearestValidItem();
            return targetItem != null;
        }

        @Override
        public boolean canContinueToUse() {
            if (!autoPickupItems || !pickupItems || isBusyOrThreatened()) {
                return false;
            }
            if (followMode) {
                Player player = getFollowerPlayer();
                if (player != null && distanceToSqr(player) > FOLLOW_START_DIST_SQ) {
                    return false;
                }
            }
            return targetItem != null && !targetItem.isRemoved() && targetItem.isAlive()
                    && canPickupItem(targetItem.getItem())
                    && distanceToSqr(targetItem) <= AUTO_PICKUP_RANGE * AUTO_PICKUP_RANGE;
        }

        @Override
        public void start() {
            repathCooldown = 0;
            stuckTicks = 0;
            lastPos = position();
            if (targetItem != null) {
                getNavigation().moveTo(targetItem, 1.0);
            }
        }

        @Override
        public void tick() {
            if (targetItem == null || targetItem.isRemoved() || !targetItem.isAlive()
                    || !canPickupItem(targetItem.getItem())) {
                targetItem = findNearestValidItem();
                stuckTicks = 0;
                if (targetItem == null) {
                    getNavigation().stop();
                    return;
                }
            }

            getLookControl().setLookAt(targetItem, 30.0f, 30.0f);

            if (getNavigation().isDone() || --repathCooldown <= 0) {
                getNavigation().moveTo(targetItem, 1.0);
                repathCooldown = 10;
            }

            if (position().distanceToSqr(lastPos) < 0.04) {
                if (++stuckTicks >= STUCK_LIMIT_TICKS) {
                    if (targetItem != null) {
                        unreachableCooldowns.put(targetItem.getUUID(), level().getGameTime() + 100);
                    }
                    targetItem = null;
                    stuckTicks = 0;
                    getNavigation().stop();
                }
            } else {
                stuckTicks = 0;
                lastPos = position();
            }
        }

        @Override
        public void stop() {
            targetItem = null;
            stuckTicks = 0;
            // 同 RandomStrollGoal.stop：被引擎抢活 / 施法打断时要把这条「去捡掉落物」的路径清掉，
            // 否则法师会一边施工一边走去捡东西（工地清场满仓掉物时尤其明显）。
            if (suppressWandering || isCasting() || engineDrivingNavigation()) {
                return;
            }
            getNavigation().stop();
        }

        @Nullable
        private ItemEntity findNearestValidItem() {
            if (!(level() instanceof ServerLevel sl)) return null;
            List<ItemEntity> items = sl.getEntitiesOfClass(
                    ItemEntity.class,
                    getBoundingBox().inflate(AUTO_PICKUP_RANGE, 8.0, AUTO_PICKUP_RANGE),
                    EntitySelector.ENTITY_STILL_ALIVE
            );
            long now = level().getGameTime();
            ItemEntity nearest = null;
            double nearestDistSq = Double.MAX_VALUE;

            for (ItemEntity item : items) {
                if (item.isRemoved() || item.hasPickUpDelay()) continue;
                if (item.isInLava() || item.isOnFire()) continue;
                UUID target = item.getTarget();
                if (target != null && !target.equals(getUUID())) continue;

                Long cd = unreachableCooldowns.get(item.getUUID());
                if (cd != null && now < cd) continue;

                if (!canPickupItem(item.getItem())) continue;

                double dSq = distanceToSqr(item);
                if (dSq <= AUTO_PICKUP_RANGE * AUTO_PICKUP_RANGE && dSq < nearestDistSq) {
                    var path = getNavigation().createPath(item, 0);
                    if (path == null || !path.canReach()) {
                        unreachableCooldowns.put(item.getUUID(), now + 100);
                        continue;
                    }
                    nearestDistSq = dSq;
                    nearest = item;
                }
            }
            return nearest;
        }

        private void cleanCooldowns() {
            long now = level().getGameTime();
            unreachableCooldowns.entrySet().removeIf(e -> e.getValue() < now);
        }
    }
}
