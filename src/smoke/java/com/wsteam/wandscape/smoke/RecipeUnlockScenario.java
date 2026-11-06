package com.wsteam.wandscape.smoke;

import com.wsteam.wandscape.Config;
import com.wsteam.wandscape.Wandscape;
import com.wsteam.wandscape.api.ColonyApi;
import com.wsteam.wandscape.api.WandscapeApis;
import com.wsteam.wandscape.content.building.internal.BuildCompleteListener;
import com.wsteam.wandscape.content.building.internal.BuildingApiImpl;
import com.wsteam.wandscape.content.building.internal.BuildingConfigLoader;
import com.wsteam.wandscape.content.building.internal.BuildingSavedData;
import com.wsteam.wandscape.content.building.internal.BuildingState;
import com.wsteam.wandscape.content.colony.roster.ColonyRole;
import com.wsteam.wandscape.content.production.ProductionRecipeManager;
import com.wsteam.wandscape.content.production.internal.VanillaRecipeTree;
import com.wsteam.wandscape.content.production.data.RecipeUnlockRequirement;
import com.wsteam.wandscape.content.production.data.SynthesizeRecipe;
import com.wsteam.wandscape.content.production.network.RequestProductionTaskPacket;
import com.wsteam.wandscape.content.task.runtime.TaskRuntime;
import com.wsteam.wandscape.content.task.types.BlockType;
import com.wsteam.wandscape.content.task.types.GridPos;
import com.wsteam.wandscape.content.warehouse.ColonyItemBank;
import com.wsteam.wandscape.foundation.util.ItemKey;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.common.util.FakePlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * B7 配方解锁场景：未解锁拒单 / 入库解锁 / 递归触达 / lockEnabled 全开全锁。
 *
 * <ul>
 *   <li>拒单走真实 {@link RequestProductionTaskPacket#handleServer}（服务端权威解锁核查），
 *       观测点 = 工坊建筑任务队列长度（拒单不产生任务）；解锁后同一包重放作为正向对照。</li>
 *   <li>入库解锁走真实 {@link ColonyItemBank#tryAdd}（其内部钩子
 *       {@code checkAndUnlockOnWarehouseAdd}）。</li>
 *   <li>递归触达走真实 {@link ProductionRecipeManager#unlockSynthesize}（沿原版合成树推导下游），
 *       种子在夹具期用同一棵树确定性挑选（解锁后至少带出 1 条下游）。</li>
 *   <li>lockEnabled：{@code lockAllSynthesize} 全锁后逐条复核；配置切 false 时门全开、恢复后回锁。</li>
 * </ul>
 */
public final class RecipeUnlockScenario {

    /** Records one assertion; implemented by SmokeServer.check. */
    public interface AssertionSink {
        void check(String name, boolean passed, Object actual);
    }

    private final AssertionSink sink;

    private UUID colonyId;
    private ServerPlayer member;
    private BuildingState workstation;
    private ServerLevel level;
    private MinecraftServer server;
    private SynthesizeRecipe lockedRecipe;
    private int step = -1;

    public RecipeUnlockScenario(AssertionSink sink) {
        this.sink = sink;
    }

    private void check(String name, boolean passed, Object actual) {
        sink.check(name, passed, actual);
    }

    /** @return true when the scenario has finished. */
    public boolean tick(MinecraftServer server, int ticks, Map<String, Object> observed) {
        if (step < 0) setup(server, observed);
        switch (step) {
            case 0 -> { assertRejected(); depositUnlock(); fireOrder(1); }
            case 1 -> { assertEnqueued(); assertRecursion(); assertLockToggles(); return true; }
            default -> { return true; }
        }
        step++;
        return false;
    }

    // ── 夹具 ─────────────────────────────────────────────────────────────

    private void setup(MinecraftServer server, Map<String, Object> observed) {
        step = 0;
        this.server = server;
        ServerLevel level = server.overworld();
        this.level = level;
        BlockPos station = new BlockPos(16, -60, 0);
        level.getChunkAt(station);
        ColonyApi api = WandscapeApis.getColonyApi();
        UUID uuidOwner = UUID.nameUUIDFromBytes(("recipes/" + server.getPort() + "/owner").getBytes());
        UUID uuidMember = UUID.nameUUIDFromBytes(("recipes/" + server.getPort() + "/member").getBytes());
        colonyId = api.createColony(new BlockPos(3, -60, 3), uuidOwner);
        check("colony created with founder OWNER", api.getRole(colonyId, uuidOwner) == ColonyRole.OWNER, String.valueOf(api.getRole(colonyId, uuidOwner)));
        check("order placer granted MEMBER", api.setRole(colonyId, uuidMember, ColonyRole.MEMBER) && api.getRole(colonyId, uuidMember) == ColonyRole.MEMBER, String.valueOf(api.getRole(colonyId, uuidMember)));
        member = new FakePlayer(level, new GameProfile(uuidMember, "SmokePlacer"));

        workstation = placeFixture(server, "workstation1", station);
        placeFixture(server, "warehouse1", new BlockPos(32, -60, 0));

        check("default recipe (oak_log) unlocked from start", ProductionRecipeManager.isSynthesizeUnlocked(colonyId, "minecraft:oak_log"), "minecraft:oak_log");

        pickLockedRecipe(server);
        observed.put("lockedRecipe", lockedRecipe.id());

        fireOrder(0);
    }

    /** 挑实验配方 L：起始锁定、非默认清单、非基线、等级门 NONE。 */
    private void pickLockedRecipe(MinecraftServer server) {
        VanillaRecipeTree.buildIfNeeded(server);
        for (SynthesizeRecipe r : Wandscape.PRODUCTION_RECIPE_LOADER.getAllSynthesizeRecipes()) {
            String id = r.id();
            if (Wandscape.DEFAULT_RECIPE_UNLOCKS.contains(id)) continue;
            if (VanillaRecipeTree.isBaseline(id)) continue;
            if (r.unlockRequirement() != null && r.unlockRequirement() != RecipeUnlockRequirement.NONE) continue;
            if (ProductionRecipeManager.isSynthesizeUnlocked(colonyId, id)) continue;
            lockedRecipe = r;
            break;
        }
        check("locked non-baseline recipe found and starts locked", lockedRecipe != null
                && !ProductionRecipeManager.isSynthesizeUnlocked(colonyId, lockedRecipe.id()), lockedRecipe == null ? "none" : lockedRecipe.id());
    }

    private BuildingState placeFixture(MinecraftServer server, String type, BlockPos anchor) {
        ServerLevel level = server.overworld();
        var config = BuildingConfigLoader.getInstance().get(type);
        check("fixture config loaded " + type, config != null, type);
        var world = TaskRuntime.getActiveWorld();
        for (int i = 0; i < config.pattern().size(); i++) {
            var offset = config.pattern().get(i);
            GridPos position = new GridPos(anchor.getX() + offset.x(), anchor.getY() + offset.y(), anchor.getZ() + offset.z());
            world.blockOps.setBlock(position, new BlockType(config.blockIdAt(i)));
            world.blockOps.setBlockEntityData(position, config.blockNbt().get(offset.toKey()));
        }
        check("physical fixture matches " + type, BuildCompleteListener.findDamagedBlocks(level, anchor, config, 0).isEmpty(), type);
        BuildingState state = new BuildingState(UUID.randomUUID(), config.id(), config.category(), anchor,
                BuildingSavedData.computeWorldBox(anchor, config.boundary()), config.comfort(), config.magic(), config.wonder());
        state.setColonyId(colonyId);
        state.setStructureIntact(true);
        state.setHasEverCompleted(true);
        BuildingApiImpl.get().registerBuilding(state);
        check("physical fixture registered " + type, BuildingApiImpl.get().getBuilding(state.getBuildingId()) != null, state.getBuildingId().toString());
        return state;
    }

    // ── B7 四点 ──────────────────────────────────────────────────────────

    private void fireOrder(int expectedQueueAfter) {
        RequestProductionTaskPacket.handleServer(new RequestProductionTaskPacket(
                workstation.getAnchor(), "synthesize", lockedRecipe.id(), 1), member);
    }

    /** 生产任务在共享组队列（工坊族）或建筑自身队列任一处可见，拒单判据 = 两处皆空。 */
    private int orderQueueSize() {
        var sd = BuildingSavedData.get(level);
        int own = workstation.getTaskQueue().size();
        int shared = sd.sharedQueue(colonyId, BuildingSavedData.groupKeyFor(workstation)).size();
        return own + shared;
    }

    private void assertRejected() {
        int queue = orderQueueSize();
        check("locked synthesize order rejected (queue empty)", queue == 0, queue);
        check("locked recipe still locked after rejection", !ProductionRecipeManager.isSynthesizeUnlocked(colonyId, lockedRecipe.id()), lockedRecipe.id());
    }

    private void depositUnlock() {
        var bank = ColonyItemBank.get(level);
        boolean added = bank.tryAdd(colonyId, ItemKey.of(lockedRecipe.outputItem(), null), 1);
        check("warehouse deposit accepted", added, added);
        check("deposit unlocks recipe", ProductionRecipeManager.isSynthesizeUnlocked(colonyId, lockedRecipe.id()), lockedRecipe.id());
        check("unlocked set contains recipe", ProductionRecipeManager.getUnlockedRecipes(colonyId).contains(lockedRecipe.id()), lockedRecipe.id());
    }

    private BlockPos workstationAnchor() {
        return workstation.getAnchor();
    }

    private void assertEnqueued() {
        int queue = orderQueueSize();
        check("unlocked order enqueued (positive control)", queue >= 1, queue);
    }

    private void assertRecursion() {
        // 种子在此时点挑选：入库解锁的传播可能已顺带解锁更早的候选（染料→陶瓦等下游链）。
        SynthesizeRecipe seed = null;
        List<String> derivedBySeed = List.of();
        for (SynthesizeRecipe r : Wandscape.PRODUCTION_RECIPE_LOADER.getAllSynthesizeRecipes()) {
            String id = r.id();
            if (Wandscape.DEFAULT_RECIPE_UNLOCKS.contains(id) || VanillaRecipeTree.isBaseline(id)) continue;
            if (r.unlockRequirement() != null && r.unlockRequirement() != RecipeUnlockRequirement.NONE) continue;
            if (ProductionRecipeManager.isSynthesizeUnlocked(colonyId, id)) continue;
            List<String> derived = VanillaRecipeTree.deriveFrom(List.of(id),
                    known -> ProductionRecipeManager.isSynthesizeUnlocked(colonyId, known));
            if (!derived.isEmpty()) { seed = r; derivedBySeed = derived; break; }
        }
        check("still-locked seed with downstream exists", seed != null, seed == null ? "none" : seed.id());

        int before = ProductionRecipeManager.getUnlockedRecipes(colonyId).size();
        boolean unlocked = ProductionRecipeManager.unlockSynthesize(colonyId, seed.id(), "manual");
        int after = ProductionRecipeManager.getUnlockedRecipes(colonyId).size();
        check("seed unlock recorded", unlocked && ProductionRecipeManager.isSynthesizeUnlocked(colonyId, seed.id()), seed.id());
        check("recipe tree derived downstream (seed + derived >= 2)", after - before >= 2, "seed=" + seed.id() + " derivedPreview=" + derivedBySeed.size() + " before=" + before + " after=" + after);
    }

    private void assertLockToggles() {
        int locked = ProductionRecipeManager.lockAllSynthesize(colonyId);
        check("lockAllSynthesize relocks everything", locked >= 1 && !ProductionRecipeManager.isSynthesizeUnlocked(colonyId, lockedRecipe.id()), locked);

        Config.RECIPE_LOCK_ENABLED.set(false);
        check("lockEnabled=false opens every recipe", ProductionRecipeManager.isSynthesizeUnlocked(colonyId, lockedRecipe.id()), lockedRecipe.id());

        Config.RECIPE_LOCK_ENABLED.set(true);
        check("lockEnabled=true restores locks", !ProductionRecipeManager.isSynthesizeUnlocked(colonyId, lockedRecipe.id()), lockedRecipe.id());
    }
}
