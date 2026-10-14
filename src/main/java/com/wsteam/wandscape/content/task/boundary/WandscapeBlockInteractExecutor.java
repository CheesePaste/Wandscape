package com.wsteam.wandscape.content.task.boundary;
import com.wsteam.wandscape.content.production.ProductionEligibility;
import com.wsteam.wandscape.impl.EngineBootstrap;
import com.wsteam.wandscape.content.task.boundary.EntityOps;
import com.wsteam.wandscape.content.task.component.Position;

import com.wsteam.wandscape.Config;
import com.wsteam.wandscape.content.task.boundary.BlockOps;
import com.wsteam.wandscape.content.task.boundary.ColonyResourceAccess;
import com.wsteam.wandscape.content.task.component.ColonyMember;
import com.wsteam.wandscape.content.task.component.TaskExecutor;
import com.wsteam.wandscape.content.task.ecs.World;
import com.wsteam.wandscape.content.task.types.GridPos;
import com.wsteam.wandscape.content.task.types.ResourceId;
import com.wsteam.wandscape.content.task.types.ResourceStack;
import com.wsteam.wandscape.content.element.internal.ElementMappingLoader;
import com.wsteam.wandscape.content.warehouse.transport.ItemTransportManager;
import com.wsteam.wandscape.content.npc.worker.ColonyWorker;
import com.wsteam.wandscape.content.npc.internal.EntityComponentBridge;
import com.wsteam.wandscape.content.task.op.api.AtomicOp;
import com.wsteam.wandscape.content.task.op.executor.OpExecutor;
import com.wsteam.wandscape.content.task.op.executor.ResourceShortageException;
import com.wsteam.wandscape.content.production.ProductionRecipeLoader;
import com.wsteam.wandscape.content.production.ProductionRules;
import com.wsteam.wandscape.content.task.engine.ChannelTiming;
import com.wsteam.wandscape.content.production.data.CraftRecipeView;
import com.wsteam.wandscape.content.production.data.SynthesizeRecipe;
import com.wsteam.wandscape.api.BuildingApi;
import com.wsteam.wandscape.content.building.data.BuildingData;
import com.wsteam.wandscape.content.element.data.ElementType;
import com.wsteam.wandscape.foundation.util.ItemKey;
import com.wsteam.wandscape.foundation.log.Log;
import com.wsteam.wandscape.foundation.log.LogCategory;
import com.wsteam.wandscape.api.WandscapeApis;
import com.wsteam.wandscape.content.task.engine.pool.GlobalTask;
import com.wsteam.wandscape.content.task.runtime.TaskState;
import com.wsteam.wandscape.content.task.scheduler.TaskExecutionSystem;
import com.wsteam.wandscape.content.colony.ColonyActivation;
import com.wsteam.wandscape.content.warehouse.ColonyItemBank;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.Level;

import javax.annotation.Nullable;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/**
 * MC implementation of {@link OpExecutor} for {@link AtomicOp.BlockInteractOp}.
 *
 * <p>Sync actions (toggle/activate/open_gui) execute immediately via {@link BlockOps}.
 *
 * <p>Async actions (gather/decompose/synthesize) use a countdown + thenRun callback.
 * Mana is consumed by {@link TaskExecutionSystem}
 * BEFORE execution — this executor only handles the timing and side effects.
 *
 * <p>Registered in {@code EngineBootstrap} and ticked via {@link #tickAll()} from
 * the server tick loop.
 */
public class WandscapeBlockInteractExecutor implements OpExecutor<AtomicOp.BlockInteractOp> {

    private static final String TAG = "WandscapeBlockInteractExecutor";

    @Nullable
    private static ElementMappingLoader elementMappingLoader;

    @Nullable
    private static ProductionRecipeLoader productionRecipeLoader;

    private final ItemTransportManager transporter;

    public static void setElementMappingLoader(ElementMappingLoader loader) {
        elementMappingLoader = loader;
    }

    public static void setProductionRecipeLoader(ProductionRecipeLoader loader) {
        productionRecipeLoader = loader;
    }

    public WandscapeBlockInteractExecutor(ItemTransportManager transporter) {
        this.transporter = transporter;
    }

    static final class Pending {
        final CompletableFuture<Void> future;
        final AtomicOp.BlockInteractOp op;
        final World world;
        final long npcId;
        /** Owning global task id, or -1 when the channel isn't bound to a task. */
        final long taskId;
        /** {@link GlobalTask#channelEpoch} at channel start — stale channels are cancelled. */
        final int epoch;
        final int totalTicks;
        int remainingTicks;
        boolean cancelled;

        Pending(CompletableFuture<Void> future, AtomicOp.BlockInteractOp op, World world,
                long npcId, long taskId, int epoch, int totalTicks, int remainingTicks) {
            this.future = future;
            this.op = op;
            this.world = world;
            this.npcId = npcId;
            this.taskId = taskId;
            this.epoch = epoch;
            this.totalTicks = totalTicks;
            this.remainingTicks = remainingTicks;
        }
    }

    private final List<Pending> pending = new ArrayList<>();

    @Override
    public Class<AtomicOp.BlockInteractOp> opType() {
        return AtomicOp.BlockInteractOp.class;
    }

    @Override
    public CompletableFuture<Void> execute(AtomicOp.BlockInteractOp op, World world, long npcId) {
        String action = op.action().id();

        // ── Sync actions ──
        if ("toggle".equals(action) || "activate".equals(action) || "open_gui".equals(action)) {
            BlockOps blockOps = world.blockOps;
            if (blockOps != null) {
                switch (action) {
                    case "toggle"   -> blockOps.toggle(op.target());
                    case "activate" -> blockOps.activate(op.target());
                    case "open_gui" -> blockOps.openGui(op.target());
                }
            }
            return CompletableFuture.completedFuture(null);
        }

        // ── Preconditions check for async production actions ──
        try {
            checkPreconditions(op, world, npcId);
        } catch (ResourceShortageException e) {
            return CompletableFuture.failedFuture(e);
        } catch (ProductionRules.InvalidAmountException e) {
            Log.warn(TAG, "{} rejected: {}", action, e.getMessage());
            return CompletableFuture.failedFuture(e);
        }

        // ── Async actions ──
        if (op.channelTicks() <= 0) {
            // Zero ticks → execute immediately
            try {
                executeAsyncAction(op, world, npcId);
                return CompletableFuture.completedFuture(null);
            } catch (ResourceShortageException e) {
                return CompletableFuture.failedFuture(e);
            } catch (ProductionRules.InvalidAmountException e) {
                Log.warn(TAG, "{} rejected: {}", action, e.getMessage());
                return CompletableFuture.failedFuture(e);
            }
        }

        CompletableFuture<Void> future = world.startAsyncOp(
                "block_interact_" + action + "_" + op.target());

        // Channel duration: resume from the task's persisted checkpoint when a previous
        // channel was interrupted (task released / world reloaded), else run the full channel.
        // The checkpoint is NOT cleared here — the first tickAll of this channel overwrites
        // it, and completing the channel resets it to -1. Clearing it eagerly would lose
        // progress if this channel is interrupted again before it has ticked once.
        long taskId = -1;
        int epoch = 0;
        int total = effectiveChannel(world, npcId, op.channelTicks());
        int remaining = total;
        TaskExecutor exec = world.get(npcId, TaskExecutor.class);
        if (exec != null && exec.globalTaskId != null && world.taskPool != null) {
            GlobalTask task = world.taskPool.get(exec.globalTaskId);
            if (task != null) {
                taskId = task.id;
                remaining = ChannelTiming.resume(total, task.channelRemainingTicks);
                epoch = ++task.channelEpoch; // invalidate any stale channel from an earlier execution
            }
        }
        Pending p = new Pending(future, op, world, npcId, taskId, epoch, total, remaining);
        pending.add(p);

        future.thenRun(() -> {
            if (p.cancelled) return; // orphaned channel from a released task — don't produce output
            try {
                executeAsyncAction(op, world, npcId);
            } catch (ResourceShortageException e) {
                var e2 = world.get(npcId, TaskExecutor.class);
                if (e2 != null && e2.globalTaskId != null) {
                    world.taskPool.markAwaitingResources(
                            e2.globalTaskId, npcId, e.requestedItems(), world);
                    e2.releaseGlobalTask();
                    // 清掉队列里失败的全局任务包，否则下一 tick 会重复引导同一 op
                    // （第二次短路时 globalTaskId 已为 null，catch 空操作，白白多引导一趟）。
                    e2.npcQueue.clearCurrentWithoutResume();
                }
            } catch (ProductionRules.InvalidAmountException e) {
                Log.warn(TAG, "{} rejected at completion: {}", action, e.getMessage());
                throw e;
            } catch (Throwable t) {
                Log.warn(TAG, "executeAsyncAction threw unexpected error: {}", t.getMessage());
            }
        });

        return future;
    }

    /** Effective channel duration for this NPC: base channelTicks divided by WORK_SPEED. */
    private static int effectiveChannel(World world, long npcId, int baseTicks) {
        float work = (world.entityOps != null) ? world.entityOps.getWorkSpeed(npcId) : 1f;
        return ChannelTiming.effective(baseTicks, work);
    }

    /** Called every MC tick. Decrements countdowns, checkpoints progress, completes futures. */
    public void tickAll() {
        if (pending.isEmpty()) return;

        Iterator<Pending> it = pending.iterator();
        while (it.hasNext()) {
            Pending p = it.next();
            if (p.cancelled || p.future.isCancelled()) {
                it.remove();
                continue;
            }

            // Validity: the owning task must still be bound to this NPC and still in
            // progress under the same epoch. If the task was released / re-assigned /
            // parked, the channel is orphaned — cancel it so the stale countdown doesn't
            // complete and produce output a second time after a resume.
            GlobalTask task = p.taskId >= 0 ? owningTask(p) : null;
            boolean valid = p.taskId < 0 || (task != null && task.state == TaskState.IN_PROGRESS
                    && task.assignedNpcId != null && p.npcId == task.assignedNpcId
                    && task.channelEpoch == p.epoch);
            if (!valid) {
                p.cancelled = true;
                it.remove();
                p.future.complete(null); // resolves startAsyncOp bookkeeping; thenRun no-ops
                continue;
            }

            int remaining = p.remainingTicks - 1;
            if (remaining <= 0) {
                if (task != null) task.channelRemainingTicks = -1; // completed — no checkpoint to resume
                it.remove();
                p.future.complete(null); // → thenRun → executeAsyncAction
            } else {
                p.remainingTicks = remaining;
                if (task != null && task.channelRemainingTicks != remaining) {
                    task.channelRemainingTicks = remaining;
                    markTaskPoolDirty();
                }
            }
        }
    }

    /** The global task this channel belongs to, or null if the NPC no longer holds it. */
    @Nullable
    private GlobalTask owningTask(Pending p) {
        TaskExecutor exec = p.world.get(p.npcId, TaskExecutor.class);
        if (exec == null || exec.globalTaskId == null || exec.globalTaskId != p.taskId) return null;
        if (p.world.taskPool == null) return null;
        return p.world.taskPool.get(p.taskId);
    }

    /** Mark the persisted task pool dirty so the latest channel checkpoint is saved. */
    private static void markTaskPoolDirty() {
        var world = com.wsteam.wandscape.content.task.ecs.World.getActive();
        if (world != null && world.taskPool != null && world.taskPool.onChanged != null) {
            world.taskPool.onChanged.run();
        }
    }

    public boolean hasPendingOps() {
        return !pending.isEmpty();
    }

    /**
     * Channel progress for the async op targeting {@code target}.
     * @return {remainingTicks, totalTicks}, or {-1, -1} if no channel is running there.
     */
    public int[] getChannelProgress(GridPos target) {
        for (Pending p : pending) {
            if (p.cancelled) continue;
            GridPos t = p.op.target();
            if (t != null && t.equals(target)) {
                return new int[]{p.remainingTicks, p.totalTicks};
            }
        }
        return new int[]{-1, -1};
    }

    // ── Precondition check implementations ──

    private void checkPreconditions(AtomicOp.BlockInteractOp op, World world, long npcId) {
        String action = op.action().id();
        Map<String, String> params = op.params();
        UUID colonyId = resolveColonyId(world, npcId, op.target());
        switch (action) {
            case "synthesize" -> checkSynthesizePreconditions(params, npcId, colonyId);
            case "decompose" -> checkDecomposePreconditions(params, npcId, colonyId);
            case "craft", "craft_spell" -> checkCraftPreconditions(params, npcId, action, colonyId);
            default -> {}
        }
    }

    private void checkSynthesizePreconditions(Map<String, String> params, long npcId, @Nullable UUID colonyId) {
        checkElements("production:synthesize", params, npcId, colonyId);
        checkCapacity("production:synthesize", params, npcId, colonyId);
    }

    private void checkDecomposePreconditions(Map<String, String> params, long npcId, @Nullable UUID colonyId) {
        // Decompose recycles surplus warehouse items into elements.
        // It must NEVER throw ResourceShortageException, which would cause the engine
        // to auto-synthesize materials just to decompose them in an infinite loop.
    }

    /** 制作站统一 craft/craft_spell 预检：元素 + 可选额外物品原料（药水等）是否足够。 */
    private void checkCraftPreconditions(Map<String, String> params, long npcId, String action, @Nullable UUID colonyId) {
        checkElements("production:" + action, params, npcId, colonyId);
        String recipeId = params.get("recipe_id");
        int count = parseCount(params);
        if (recipeId == null || count <= 0) return;
        CraftRecipeView recipe = "craft_spell".equals(action)
                ? CraftRecipeView.resolveSpell(productionRecipeLoader, recipeId)
                : CraftRecipeView.resolve(productionRecipeLoader, recipeId);
        if (recipe == null || recipe.inputItems().isEmpty()) return;
        Level level = getNpcLevel(npcId);
        if (level == null || colonyId == null) return;
        ColonyItemBank bank = ColonyItemBank.get(level);
        if (bank == null) return;
        for (String inputItemId : recipe.inputItems()) {
            ItemKey key = ItemKey.of(inputItemId, null);
            if (bank.available(colonyId, key) < count) {
                int colonIdx = inputItemId.lastIndexOf(':');
                String shortId = colonIdx >= 0 ? inputItemId.substring(colonIdx + 1) : inputItemId;
                Log.debug(LogCategory.PRODUCTION, "shortage", "{}: insufficient input item {} (need={})", action, inputItemId, count);
                throw new ResourceShortageException(
                        List.of(new ResourceStack(new ResourceId(shortId), count)));
            }
        }
        checkCapacity("production:" + action, params, npcId, colonyId);
    }

    /** Element shortage check shared by every element-costing production blueprint. */
    private void checkElements(String blueprintId, Map<String, String> params, long npcId, @Nullable UUID colonyId) {
        Map<ElementType, Long> required = ProductionEligibility.requiredElementsFromStrings(blueprintId, params);
        if (required.isEmpty()) return;
        Level level = getNpcLevel(npcId);
        if (level == null || colonyId == null) return;
        ColonyItemBank bank = ColonyItemBank.get(level);
        if (bank == null) return;
        for (var e : required.entrySet()) {
            if (bank.countElement(colonyId, e.getKey()) < e.getValue()) {
                String elementId = e.getKey().name().toLowerCase();
                Log.debug(LogCategory.PRODUCTION, "shortage", "{}: insufficient {} (need={})", blueprintId, e.getKey(), e.getValue());
                throw new ResourceShortageException(
                        List.of(new ResourceStack(new ResourceId(elementId), e.getValue().intValue())));
            }
        }
    }

    // ── Action implementations ──

    private void executeAsyncAction(AtomicOp.BlockInteractOp op, World world, long npcId) {
        String action = op.action().id();
        Map<String, String> params = op.params();
        GridPos target = op.target();

        switch (action) {
            case "gather" -> executeGather(target, params, world, npcId);
            case "decompose" -> executeDecompose(params, world, npcId, target);
            case "synthesize" -> executeSynthesize(params, world, npcId, target);
            case "craft", "craft_spell" -> executeCraft(params, world, npcId, action, target);
            default -> Log.warn(TAG, "Unknown async block_interact action: {}", action);
        }
    }

    private void executeGather(GridPos anchor, Map<String, String> params, World world, long npcId) {
        String element = params.getOrDefault("element", "wood");
        int amount = parseAmount(params);

        ElementType elem;
        try {
            elem = ElementType.valueOf(element.toUpperCase());
        } catch (IllegalArgumentException e) {
            Log.warn(TAG, "block_interact gather: unknown element {}", element);
            return;
        }

        Level level = getNpcLevel(npcId);
        if (level == null) return;

        ColonyItemBank bank = ColonyItemBank.get(level);
        if (bank == null) {
            Log.warn(TAG, "block_interact gather: ColonyItemBank not available, cannot inject {}", element);
            return;
        }

        UUID colonyId = resolveColonyId(world, npcId, anchor);
        if (colonyId == null) {
            Log.warn(TAG, "block_interact gather: could not resolve colonyId for npc {}", npcId);
            return;
        }

        // 创始人离线时采集元素节点产出也按 offlineIncomeMultiplier 折减（与商店/服务设施同口径）。
        int scaled = (int) ColonyActivation.scaleIncome(amount,
                ColonyActivation.getIncomeMultiplier(colonyId));
        bank.addElement(colonyId, elem, scaled);

        // Notify listener to wake any AWAITING_RESOURCES tasks
        world.taskPool.onResourceAdded(new ResourceId(element), scaled);

        // ── Transport visualization: elements fly NPC → warehouse ──
        launchElementTransport(element, scaled, world, npcId, colonyId);

        spawnCompletionParticles(npcId);

        Log.debug(LogCategory.TASK, "interact", "block_interact gather complete: {} x{} → colony {} warehouse ({} total)",
                element, scaled, colonyId.toString().substring(0, 8), bank.countElement(colonyId, elem));
    }

    // ── Production action implementations ──

    private void executeDecompose(Map<String, String> params, World world, long npcId, @Nullable GridPos anchor) {
        String itemId = params.get("item_id");
        int count = parseCount(params);
        if (itemId == null || count <= 0) {
            Log.warn(LogCategory.PRODUCTION, "decompose", "decompose: invalid params item_id={} count={}", itemId, count);
            return;
        }

        ElementMappingLoader mappings = elementMappingLoader;
        if (mappings == null) {
            Log.warn(LogCategory.PRODUCTION, "decompose", "decompose: ElementMappingLoader not set");
            return;
        }

        Level level = getNpcLevel(npcId);
        if (level == null) return;

        ColonyItemBank bank = ColonyItemBank.get(level);
        if (bank == null) return;

        UUID colonyId = resolveColonyId(world, npcId, anchor);
        if (colonyId == null) {
            Log.warn(LogCategory.PRODUCTION, "decompose", "decompose: could not resolve colonyId for npc {}", npcId);
            return;
        }
        ItemKey key = ItemKey.of(itemId, null);

        long available = bank.count(colonyId, key);
        if (available <= 0) {
            Log.debug(LogCategory.PRODUCTION, "decompose", "decompose: no items available in warehouse for item={}", itemId);
            return;
        }

        int actualCount = (int) Math.min(count, available);

        // Decompose returns 1/N of the item's element value (anti item-duplication):
        // source is build_cost — same lookup as shop sale profit.
        Map<ElementType, Long> yield = mappings.getItemElementValue(itemId);

        if (yield.isEmpty()) {
            Log.warn(TAG, "decompose: no element value for {}", itemId);
            return;
        }

        long totalValue = 0;
        for (var v : yield.values()) totalValue += v;

        double divisor = Config.ELEMENT_DECOMPOSE_DIVISOR.get();

        // Refuse up front when actualCount × total value < divisor: the batch would
        // burn items and yield 0 elements (floor division truncates to zero).
        if (actualCount * totalValue < divisor) {
            Log.warn(TAG, "decompose: refuse {} x{} — total value {} < {}", itemId, actualCount,
                    actualCount * totalValue, divisor);
            return;
        }

        bank.consume(colonyId, key, actualCount);

        ColonyResourceAccess resources = world.colonyResources;
        if (resources == null) {
            Log.warn(TAG, "decompose: colonyResources is null");
            bank.add(colonyId, key, actualCount);
            return;
        }

        for (var entry : yield.entrySet()) {
            long total = (long) ((entry.getValue() * actualCount) / divisor);
            if (total <= 0) continue;
            resources.addResource(colonyId, new ResourceId(entry.getKey().name().toLowerCase()), (int) total);
            Log.debug(LogCategory.PRODUCTION, "decompose", "decompose: {} x{} → {} x{} (1/{} of value)", itemId, actualCount,
                    entry.getKey().name().toLowerCase(), total, divisor);
        }

        spawnCompletionParticles(npcId);
    }

    /** Element cost to craft/synthesize: base × config multiplier, rounded up so we never underpay. */
    private static long scaledCraftCost(long unitCost, int count) {
        double multiplier = Config.ELEMENT_CRAFT_COST_MULTIPLIER.get();
        return ProductionRules.scaledCost(unitCost, count, multiplier);
    }

    private void executeSynthesize(Map<String, String> params, World world, long npcId, @Nullable GridPos anchor) {
        String recipeId = params.get("recipe_id");
        int count = parseCount(params);
        if (recipeId == null || count <= 0) {
            Log.warn(TAG, "synthesize: invalid params recipe_id={} count={}", recipeId, count);
            return;
        }

        ProductionRecipeLoader recipes = productionRecipeLoader;
        if (recipes == null) {
            Log.warn(TAG, "synthesize: ProductionRecipeLoader not set");
            return;
        }

        SynthesizeRecipe recipe = recipes.getSynthesizeRecipe(recipeId);
        if (recipe == null) {
            Log.warn(TAG, "synthesize: recipe not found: {}", recipeId);
            return;
        }

        Level level = getNpcLevel(npcId);
        if (level == null) return;

        ColonyItemBank bank = ColonyItemBank.get(level);
        if (bank == null) return;

        UUID colonyId = resolveColonyId(world, npcId, anchor);
        if (colonyId == null) {
            Log.warn(TAG, "synthesize: could not resolve colonyId for npc {}", npcId);
            return;
        }

        // 容量守卫（与预检同口径）：产物入仓需剩余容量；补货驱动豁免。
        checkCapacity("production:synthesize", params, npcId, colonyId);

        for (var entry : recipe.cost().entrySet()) {
            long needed = scaledCraftCost(entry.getValue(), count);
            if (bank.countElement(colonyId, entry.getKey()) < needed) {
                String elementId = entry.getKey().name().toLowerCase();
                Log.debug(LogCategory.PRODUCTION, "shortage", "synthesize: insufficient {} (need={})", entry.getKey(), needed);
                throw new ResourceShortageException(
                        List.of(new ResourceStack(new ResourceId(elementId), (int) needed)));
            }
        }

        for (var entry : recipe.cost().entrySet()) {
            bank.consumeElement(colonyId, entry.getKey(), scaledCraftCost(entry.getValue(), count));
        }

        ItemKey outputKey = ItemKey.of(recipe.outputItem(), null);
        if (!depositOutput(bank, colonyId, params, outputKey, count)) {
            // 罕见竞态：通道期内容量被占满 → 回滚已扣元素，任务按容量短缺回收等待。
            for (var entry : recipe.cost().entrySet()) {
                bank.addElement(colonyId, entry.getKey(), scaledCraftCost(entry.getValue(), count));
            }
            Log.warn(TAG, "synthesize: warehouse full at commit, rolled back {} x{}",
                    recipe.outputItem(), count);
            throw new ResourceShortageException(
                    List.of(new ResourceStack(new ResourceId(ColonyItemBank.CAPACITY_SHORTAGE_RESOURCE), 1)));
        }

        // ── Transport visualization: crafted item flies NPC → warehouse ──
        launchItemTransport(outputKey, count, world, npcId, colonyId);

        Log.debug(LogCategory.PRODUCTION, "synthesize", "synthesize: {} x{} → warehouse", recipe.outputItem(), count);
        spawnCompletionParticles(npcId);
    }

    /**
     * 制作站统一 craft/craft_spell 动作：法杖/权杖/药水按 recipe_id 解析（{@link CraftRecipeView}），
     * 扣元素 + 可选额外物品原料，产物带 NBT 入殖民地仓库；卷轴（craft_spell）经
     * {@link CraftRecipeView#resolveSpell} 解析为同一视图，输出 NBT 为 {@code magic_id}。
     */
    private void executeCraft(Map<String, String> params, World world, long npcId, String action, @Nullable GridPos anchor) {
        String recipeId = params.get("recipe_id");
        int count = parseCount(params);
        if (recipeId == null || count <= 0) {
            Log.warn(TAG, "{}: invalid params recipe_id={} count={}", action, recipeId, count);
            return;
        }

        CraftRecipeView recipe = "craft_spell".equals(action)
                ? CraftRecipeView.resolveSpell(productionRecipeLoader, recipeId)
                : CraftRecipeView.resolve(productionRecipeLoader, recipeId);
        if (recipe == null) {
            Log.warn(TAG, "{}: recipe not found: {}", action, recipeId);
            return;
        }

        Level level = getNpcLevel(npcId);
        if (level == null) return;

        ColonyItemBank bank = ColonyItemBank.get(level);
        if (bank == null) return;

        UUID colonyId = resolveColonyId(world, npcId, anchor);
        if (colonyId == null) {
            Log.warn(TAG, "{}: could not resolve colonyId for npc {}", action, npcId);
            return;
        }

        // 容量守卫（与预检同口径）：产物入仓需剩余容量。
        checkCapacity("production:" + action, params, npcId, colonyId);

        for (var entry : recipe.cost().entrySet()) {
            long needed = scaledCraftCost(entry.getValue(), count);
            if (bank.countElement(colonyId, entry.getKey()) < needed) {
                String elementId = entry.getKey().name().toLowerCase();
                Log.debug(LogCategory.PRODUCTION, "shortage", "{}: insufficient {} (need={})", action, entry.getKey(), needed);
                throw new ResourceShortageException(
                        List.of(new ResourceStack(new ResourceId(elementId), (int) needed)));
            }
        }
        for (String inputItemId : recipe.inputItems()) {
            ItemKey key = ItemKey.of(inputItemId, null);
            if (bank.available(colonyId, key) < count) {
                int colonIdx = inputItemId.lastIndexOf(':');
                String shortId = colonIdx >= 0 ? inputItemId.substring(colonIdx + 1) : inputItemId;
                Log.debug(LogCategory.PRODUCTION, "shortage", "{}: insufficient input item {} (need={})", action, inputItemId, count);
                throw new ResourceShortageException(
                        List.of(new ResourceStack(new ResourceId(shortId), count)));
            }
        }

        for (var entry : recipe.cost().entrySet()) {
            bank.consumeElement(colonyId, entry.getKey(), scaledCraftCost(entry.getValue(), count));
        }
        List<ItemKey> consumedInputs = new ArrayList<>();
        for (String inputItemId : recipe.inputItems()) {
            ItemKey key = ItemKey.of(inputItemId, null);
            bank.consume(colonyId, key, count);
            consumedInputs.add(key);
        }

        CompoundTag outputNbt = recipe.outputNbt() != null ? recipe.outputNbt().copy() : null;
        if (outputNbt != null) {
            substitutePlaceholders(outputNbt, colonyId);
        }
        ItemKey outputKey = ItemKey.fromLegacy(recipe.outputItem(), outputNbt, level.registryAccess());
        if (!depositOutput(bank, colonyId, params, outputKey, count)) {
            // 罕见竞态：通道期内容量被占满 → 回滚已扣元素与物品原料，任务按容量短缺回收等待。
            for (var entry : recipe.cost().entrySet()) {
                bank.addElement(colonyId, entry.getKey(), scaledCraftCost(entry.getValue(), count));
            }
            for (ItemKey inputKey : consumedInputs) {
                bank.add(colonyId, inputKey, count);
            }
            Log.warn(TAG, "{}: warehouse full at commit, rolled back {} x{}",
                    action, recipe.outputItem(), count);
            throw new ResourceShortageException(
                    List.of(new ResourceStack(new ResourceId(ColonyItemBank.CAPACITY_SHORTAGE_RESOURCE), 1)));
        }

        // ── Transport visualization: crafted item flies NPC → warehouse ──
        launchItemTransport(outputKey, count, world, npcId, colonyId);

        Log.debug(LogCategory.PRODUCTION, "craft", "{}: {} x{} → warehouse", action, recipe.outputItem(), count);
        spawnCompletionParticles(npcId);
    }

    private static void substitutePlaceholders(CompoundTag tag, UUID colonyId) {
        if (tag == null || colonyId == null) return;
        String colonyIdStr = colonyId.toString();
        for (String key : tag.keySet()) {
            if (tag.get(key) instanceof net.minecraft.nbt.StringTag) {
                String val = tag.getStringOr(key, "");
                if (val.contains("$colony_id")) {
                    tag.putString(key, val.replace("$colony_id", colonyIdStr));
                }
            } else if (tag.get(key) instanceof net.minecraft.nbt.CompoundTag) {
                substitutePlaceholders(tag.getCompoundOrEmpty(key), colonyId);
            }
        }
    }

    // ── Transport helpers ──────────────────────────────────────────────────

    /**
     * Launch transport animation for gathered elements.
     * Elements are abstract — map to a representative block for the visual ItemEntity.
     */
    private void launchElementTransport(String elementName, int amount, World world, long npcId, @Nullable UUID colonyId) {
        ColonyWorker worker = EntityComponentBridge.INSTANCE.getWorker(npcId);
        if (worker == null || worker.entity().isRemoved()) return;

        String itemId = resolveElementItem(elementName);
        if (itemId == null) {
            return;
        }

        UUID cid = colonyId != null ? colonyId : resolveColonyId(world, npcId, null);
        BlockPos storagePos = cid != null ? findNearestStorage(cid, worker.entity().blockPosition()) : null;
        BlockPos to = storagePos != null ? storagePos : worker.entity().blockPosition().offset(0, 2, 0);
        BlockPos from = worker.entity().blockPosition();

        ItemKey key = ItemKey.of(itemId, null);
        transporter.send(key, amount, from, to, worker.entity().level(), npcId);
    }

    /** Launch transport animation for produced items (synthesize/craft/craft_spell). */
    private void launchItemTransport(ItemKey outputKey, int count, World world, long npcId, @Nullable UUID colonyId) {
        ColonyWorker worker = EntityComponentBridge.INSTANCE.getWorker(npcId);
        if (worker == null || worker.entity().isRemoved()) return;

        UUID cid = colonyId != null ? colonyId : resolveColonyId(world, npcId, null);
        BlockPos storagePos = cid != null ? findNearestStorage(cid, worker.entity().blockPosition()) : null;
        BlockPos to = storagePos != null ? storagePos : worker.entity().blockPosition().offset(0, 2, 0);
        BlockPos from = worker.entity().blockPosition();

        transporter.send(outputKey, count, from, to, worker.entity().level(), npcId);
    }

    /** Map an element name to a representative MC block ID for visual transport. */
    @Nullable
    private static String resolveElementItem(String elementName) {
        ElementType type;
        try {
            type = ElementType.valueOf(elementName.toUpperCase());
        } catch (IllegalArgumentException e) {
            return null;
        }
        ElementMappingLoader mappings = elementMappingLoader;
        if (mappings == null) return null;
        return mappings.getRepresentativeBlock(type);
    }

    // ── Helpers ──

    private static int parseCount(Map<String, String> params) {
        if (params == null) return 1;
        try {
            String raw = params.get("count");
            return raw != null ? Integer.parseInt(raw) : 1;
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    private static int parseAmount(Map<String, String> params) {
        if (params == null) return 10;
        try {
            String raw = params.get("amount");
            return raw != null ? Integer.parseInt(raw) : 10;
        } catch (NumberFormatException e) {
            return 10;
        }
    }

    @Nullable
    private static Level getNpcLevel(long npcId) {
        ColonyWorker worker = EntityComponentBridge.INSTANCE.getWorker(npcId);
        return worker != null ? worker.entity().level() : null;
    }

    /** Brief sparkle particles on action completion. Transport handles the main visual. */
    private void spawnCompletionParticles(long npcId) {
        ColonyWorker worker = EntityComponentBridge.INSTANCE.getWorker(npcId);
        if (worker != null && !worker.entity().isRemoved()) {
            var e = worker.entity();
            for (int i = 0; i < 5; i++) {
                double ox = (e.getRandom().nextDouble() - 0.5);
                double oy = e.getRandom().nextDouble() * 2.0;
                double oz = (e.getRandom().nextDouble() - 0.5);
                e.level().addParticle(ParticleTypes.HAPPY_VILLAGER,
                        e.getX() + ox, e.getY() + oy, e.getZ() + oz,
                        0, 0, 0);
            }
        }
    }

    /** 补货驱动合成（WorkItem 参数 supply=restock）→ 满仓豁免，保货架不断供。 */
    private static boolean isRestockSupply(Map<String, String> params) {
        return params != null && "restock".equalsIgnoreCase(params.get("supply"));
    }

    /**
     * 仓库容量预检：合成/制作产物会入账 {@code count} 件；殖民地仓库剩余容量不足即抛
     * 容量短缺（补货驱动豁免）。镜像 {@link #checkElements}：满仓任务被回收、面板标
     * "仓库容量不足"，容量空出后由 BuildingTaskSource 重新发布。
     */
    private void checkCapacity(String blueprintId, Map<String, String> params, long npcId, @Nullable UUID colonyId) {
        if (isRestockSupply(params)) return;
        int count = parseCount(params);
        if (count <= 0) return;
        Level level = getNpcLevel(npcId);
        if (level == null || colonyId == null) return;
        ColonyItemBank bank = ColonyItemBank.get(level);
        if (bank == null) return;
        if (bank.hasCapacity(colonyId, count)) return;
        Log.debug(LogCategory.PRODUCTION, "shortage", "{}: warehouse capacity full (need {} items, free={})", blueprintId,
                count, bank.remainingCapacity(colonyId));
        throw new ResourceShortageException(
                List.of(new ResourceStack(new ResourceId(ColonyItemBank.CAPACITY_SHORTAGE_RESOURCE), 1)));
    }

    /** 产物入仓：补货驱动（supply=restock）豁免容量直接入账，否则容量校验入账。 */
    private static boolean depositOutput(ColonyItemBank bank, UUID colonyId, Map<String, String> params,
                                         ItemKey outputKey, int count) {
        if (isRestockSupply(params)) {
            bank.add(colonyId, outputKey, count);
            return true;
        }
        return bank.tryAdd(colonyId, outputKey, count);
    }

    @Nullable
    private static UUID resolveColonyId(World world, long npcId, @Nullable GridPos anchor) {
        ColonyMember member = world.get(npcId, ColonyMember.class);
        if (member != null && member.colonyId() != null) {
            return member.colonyId();
        }
        ColonyWorker worker = EntityComponentBridge.INSTANCE.getWorker(npcId);
        if (worker != null && worker.colonyId() != null) {
            return worker.colonyId();
        }
        if (anchor != null) {
            BuildingApi api = WandscapeApis.getBuildingApi();
            if (api != null) {
                BuildingData bd = api.getBuildingAt(new BlockPos(anchor.x(), anchor.y(), anchor.z()));
                if (bd != null && bd.getColonyId() != null) {
                    return bd.getColonyId();
                }
            }
        }
        return null;
    }

    @Nullable
    private static BlockPos findNearestStorage(UUID colonyId, BlockPos npcPos) {
        BuildingApi api = WandscapeApis.getBuildingApi();
        if (api == null) return null;
        var ids = api.getBuildingsByCategory(colonyId, "storage");
        if (ids != null && !ids.isEmpty()) {
            BlockPos nearest = null;
            double best = Double.MAX_VALUE;
            for (UUID id : ids) {
                BuildingData bd = api.getBuilding(id);
                if (bd == null) continue;
                BlockPos p = bd.getPosition();
                double d = p.distSqr(npcPos);
                if (d < best) { best = d; nearest = p; }
            }
            if (nearest != null) return nearest;
        }
        // Fallback to town hall
        var govIds = api.getBuildingsByCategory(colonyId, "government");
        if (govIds == null || govIds.isEmpty()) return null;
        BlockPos nearest = null;
        double best = Double.MAX_VALUE;
        for (UUID id : govIds) {
            BuildingData bd = api.getBuilding(id);
            if (bd == null) continue;
            BlockPos p = bd.getPosition();
            double d = p.distSqr(npcPos);
            if (d < best) { best = d; nearest = p; }
        }
        return nearest;
    }
}
