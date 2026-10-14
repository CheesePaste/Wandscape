package com.wsteam.wandscape.content.building.source;

import com.wsteam.wandscape.content.production.ProductionRules;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import com.wsteam.wandscape.content.task.ecs.World;
import com.wsteam.wandscape.content.task.types.ResourceStack;
import com.wsteam.wandscape.content.production.ProductionEligibility;
import com.wsteam.wandscape.content.building.ChunkLoadManager;
import com.wsteam.wandscape.api.BuildingApi;
import com.wsteam.wandscape.content.element.data.ElementType;
import com.wsteam.wandscape.content.building.data.WorkItem;
import com.wsteam.wandscape.foundation.log.Log;
import com.wsteam.wandscape.foundation.log.LogCategory;
import com.wsteam.wandscape.content.task.engine.pool.BuildingTaskPool;
import com.wsteam.wandscape.content.task.engine.pool.GlobalTask;
import com.wsteam.wandscape.content.task.engine.pool.GlobalTaskPool;
import com.wsteam.wandscape.content.task.engine.pool.TaskRequest;
import com.wsteam.wandscape.content.task.event.TaskCompleted;
import com.wsteam.wandscape.content.task.runtime.TaskState;
import com.wsteam.wandscape.content.task.source.TaskSource;
import com.wsteam.wandscape.content.warehouse.ColonyItemBank;
import com.wsteam.wandscape.content.production.data.CraftRecipeView;
import com.wsteam.wandscape.foundation.util.ItemKey;
import com.wsteam.wandscape.Wandscape;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * {@link TaskSource} that polls building block entities and translates
 * queued {@link WorkItem}s into engine {@link TaskRequest}s.
 *
 * <p>Uses {@link BuildingTaskPool} to ensure only one head task per building
 * enters the {@link GlobalTaskPool} at a time. When the head completes, the
 * next pending WorkItem is promoted.
 *
 * <p>This is the ONLY bridge between building BEs and the engine task pool.
 */
public class BuildingTaskSource implements TaskSource {
    private static final String TAG = "BuildingTaskSource";

    // Poll every 1 second (20 ticks)
    private static final int POLL_INTERVAL_TICKS = 20;

    @Override
    public int pollIntervalTicks() {
        return POLL_INTERVAL_TICKS;
    }

    @Override
    public void poll(GlobalTaskPool pool, World world) {
        var api = com.wsteam.wandscape.content.building.internal.BuildingApiImpl.get();
        if (api == null) return;

        ensureSubscribed(world);

        BuildingTaskPool btp = world.buildingTaskPool;

        // ── 1. Cleanup: detect finished or resource-parked building head tasks ──
        if (btp != null) {
            for (var entry : btp.getAll().entrySet()) {
                UUID buildingId = entry.getKey();
                var queue = entry.getValue();

                if (queue.hasActiveBatches() || queue.hasPendingBatches() || queue.hasCompletionData()
                        || queue.hasBatchJob()
                        || (queue.hasParked() && queue.hasCompletionData())) {
                    for (long batchId : new ArrayList<>(queue.getActiveBatchIds())) {
                        GlobalTask task = pool.get(batchId);
                        if (task != null && task.state == TaskState.AWAITING_RESOURCES) {
                            btp.parkHead(buildingId, batchId);
                            api.clearCurrentTask(buildingId);
                            Log.debug(LogCategory.BUILDING, "source", "building {} batch #{} parked on resource shortage",
                                    buildingId.toString().substring(0, 8), batchId);
                        }
                    }
                    boolean finished = btp.checkBatchesProgress(buildingId, pool, world.eventBus);
                    if (finished) {
                        api.clearCurrentTask(buildingId);
                    }
                } else {
                    btp.pruneParked(buildingId, pool);
                    Long headId = queue.getHeadTaskId();
                    if (headId != null) {
                        GlobalTask head = pool.get(headId);
                        if (head == null || head.state == TaskState.COMPLETED) {
                            btp.onHeadCompleted(buildingId, resolveColony(api, buildingId), pool);
                            api.clearCurrentTask(buildingId);
                            Log.debug(LogCategory.BUILDING, "source", "cleanup building {} head #{} completed",
                                    buildingId.toString().substring(0, 8), headId);
                        } else if (head.state == TaskState.AWAITING_RESOURCES) {
                            if (head.buildingId != null && isProductionTask(head)
                                    && (isElementShortage(head) || isCapacityShortage(head))) {
                                // 生产任务中途缺元素/仓库满仓（发布后资源或容量被并发任务抢走）→ 回收回队列，
                                // 不 park 进不可见的 AWAITING_RESOURCES：任务留在面板可见，
                                // 下方发布区按「元素不足/仓库容量不足」跳过它，直到补齐/空出容量。
                                WorkItem recycled = new WorkItem(head.blueprintId, head.taskParams, head.priority);
                                api.enqueueWork(buildingId, recycled);
                                pool.cancelTask(headId, world);
                                btp.onHeadCompleted(buildingId, resolveColony(api, buildingId), pool);
                                api.clearCurrentTask(buildingId);
                                Log.debug(LogCategory.BUILDING, "source", "building {} head #{} recycled to queue on element/capacity shortage",
                                        buildingId.toString().substring(0, 8), headId);
                            } else {
                                // 非生产任务（建材运输等）或缺的是物品原料（如药水玻璃瓶）→ 维持 park，
                                // 等资源到账由唤醒路径继续。
                                btp.parkHead(buildingId, headId);
                                api.clearCurrentTask(buildingId);
                                Log.debug(LogCategory.BUILDING, "source", "building {} head #{} parked on resource shortage",
                                        buildingId.toString().substring(0, 8), headId);
                            }
                        }
                    }
                }

                // Release the footprint lease only when the building has no active head AND no
                // parked (resource-waiting) tasks that may still resume.
                if (!btp.hasHead(buildingId) && !btp.hasParked(buildingId)) {
                    ChunkLoadManager.get().releaseBuilding(buildingId);
                }
            }
        }

        // ── 2. Publish new work — only for buildings without a head task ──
        List<UUID> buildingIds = api.getBuildingsWithPendingWork(null);
        // Deterministic order so no building is starved by map order (id sort for fairness).
        buildingIds.sort(Comparator.comparing(UUID::toString));

        ChunkLoadManager chunkLoad = ChunkLoadManager.get();

        for (UUID buildingId : buildingIds) {
            // 创始人不在线且关闭离线运行 → 冻结小镇：不发布新任务
            //（建筑的排队工作与占地保留，上线后由下一次 poll 继续处理）
            com.wsteam.wandscape.content.building.data.BuildingData bd = api.getBuilding(buildingId);
            UUID colonyId = bd != null ? bd.getColonyId() : null;
            // 建筑尚无归属（建镇市政厅在命名/建镇前）→ 不发布任务：否则无主任务会变成「不限小镇」，
            // 让别的镇的法师（如邻镇的 A）跑过来建 B 的市政厅。命名建镇归属后由下一次 poll 发布，
            // 归属镇的法师才会来建。
            if (colonyId == null) {
                continue;
            }
            if (!com.wsteam.wandscape.content.colony.ColonyActivation.isColonyActive(colonyId)) {
                continue;
            }

            // Skip if building already has an active head (should already be leased)
            if (btp != null && btp.hasHead(buildingId)) continue;

            // 先判队列里有没有现在能跑的条目：元素不足或仓库满仓的合成/制作任务不会发布，
            // 因此不能为了「排队但跑不了」的队列强制加载区块（否则每 20 tick 一次
            // 强制加载/释放，造成区块抖动）。
            ColonyItemBank bank = bank();
            Map<ElementType, Long> elementSnapshot = elementSnapshot(colonyId);
            Long capacityRemaining = capacityRemaining(colonyId);
            if (!hasEligibleWork(api, buildingId, elementSnapshot, capacityRemaining, bank, colonyId)) {
                continue; // 元素/材料/容量不足 → 不发布 → 相关 NPC 自然空闲，等补齐/容量空出
            }

            // Force-load the footprint when a building is newly activated. No concurrency cap —
            // every building with pending work gets a lease (see docs/decisions.md).
            if (!chunkLoad.isLeased(buildingId) && !chunkLoad.leaseBuilding(buildingId)) {
                Log.warn(TAG, "[BuildingTaskSource] lease failed for building {}, deferring",
                        buildingId.toString().substring(0, 8));
                continue;
            }

            // 从上到下找第一个「元素够且容量放得下」的条目发布：元素不足/满仓的
            // 合成/制作任务留在队列原位被跳过（面板可见「缺元素/容量不足」），
            // 分解/建造/采集等非元素任务恒可发布。
            WorkItem item = api.dequeueWorkEligible(buildingId,
                    work -> isEligible(work, elementSnapshot, capacityRemaining, bank, colonyId));
            if (item == null) {
                // 预检通过到真正弹队列之间元素被并发任务消耗光的竞态 → 放弃本轮。
                chunkLoad.releaseBuilding(buildingId);
                continue;
            }

            try {
                long taskId;
                if (btp != null) {
                    taskId = btp.enqueue(buildingId, colonyId, item, pool);
                } else {
                    // Fallback: direct publish (no BuildingTaskPool)
                    TaskRequest request = new TaskRequest(
                            item.blueprintId(), item.params(), item.priority(), colonyId);
                    taskId = pool.addTask(request);
                }

                if (taskId >= 0) {
                    api.setCurrentTask(buildingId, toTaskUuid(taskId));
                }
            } catch (Exception e) {
                chunkLoad.releaseBuilding(buildingId);
                Log.warn(TAG, "[BuildingTaskSource] FAILED: blueprint={} building={} error={}",
                        item.blueprintId(), buildingId, e.getMessage());
            }
        }
    }

    /** 消耗元素的生产任务（分解不抛短缺，排除）。 */
    private static boolean isProductionTask(GlobalTask task) {
        return task.blueprintId != null && task.blueprintId.startsWith("production:")
                && !"production:decompose".equals(task.blueprintId);
    }

    /** 短缺是否基于元素（回收只对元素短缺有意义；药水原料等物品短缺维持 park 等待）。 */
    private static boolean isElementShortage(GlobalTask task) {
        if (task.awaitingResource == null) return false;
        for (ResourceStack need : task.awaitingResource) {
            try {
                ElementType.valueOf(need.resource().id().toUpperCase());
                return true;
            } catch (IllegalArgumentException e) {
                // 不是元素 id → 物品短缺，不回收
            }
        }
        return false;
    }

    /** 短缺是否为仓库满仓（伪资源 warehouse_capacity）：需回队列等容量空出再发布。 */
    private static boolean isCapacityShortage(GlobalTask task) {
        if (task.awaitingResource == null) return false;
        for (ResourceStack need : task.awaitingResource) {
            if (ColonyItemBank.CAPACITY_SHORTAGE_RESOURCE.equals(need.resource().id())) return true;
        }
        return false;
    }

    /** 补货驱动合成（WorkItem 参数 supply=restock）→ 满仓豁免，保货架不断供。 */
    private static boolean isRestockWork(WorkItem work) {
        JsonElement supply = work.params().get("supply");
        return supply != null && supply.isJsonPrimitive()
                && "restock".equalsIgnoreCase(supply.getAsString());
    }

    /** 合成/制作产物是否放得进殖民地仓库（补货驱动豁免）；银行不可用(remaining==null)按不足处理。 */
    private static boolean capacityOk(WorkItem work, @Nullable Long remaining) {
        if (!ProductionEligibility.isElementCosting(work.blueprintId())) return true;
        if (isRestockWork(work)) return true;
        if (remaining == null || remaining < 0) return false;
        return remaining >= jsonParamInt(work.params(), "count", 1);
    }

    /** 非元素工作恒可发布；消耗元素的生产配方需元素足够、原料物品足够且产物放得进仓库才可发布。 */
    private static boolean isEligible(WorkItem work, @Nullable Map<ElementType, Long> elementSnapshot,
                                      @Nullable Long capacityRemaining,
                                      @Nullable ColonyItemBank bank,
                                      @Nullable UUID colonyId) {
        if (!ProductionEligibility.isElementCosting(work.blueprintId())) return true;
        Map<ElementType, Long> required;
        try {
            required = ProductionEligibility.requiredElements(work.blueprintId(), work.params());
        } catch (ProductionRules.InvalidAmountException e) {
            Log.warn(TAG, "Production queue entry rejected: {}", e.getMessage());
            return false;
        }
        if (!ProductionEligibility.isAffordable(required, elementSnapshot)) return false;
        if (!materialsOk(work, bank, colonyId)) return false;
        return capacityOk(work, capacityRemaining);
    }

    /** 制作站配方的额外物品原料（如药水玻璃瓶）是否充足。 */
    private static boolean materialsOk(WorkItem work, @Nullable ColonyItemBank bank, @Nullable UUID colonyId) {
        if (bank == null || colonyId == null) return true;
        if (!"production:craft".equals(work.blueprintId())) return true;
        String recipeId = jsonParamStr(work.params(), "recipe_id");
        int count = jsonParamInt(work.params(), "count", 1);
        if (recipeId == null || count <= 0) return true;
        var loader = Wandscape.PRODUCTION_RECIPE_LOADER;
        CraftRecipeView recipe = CraftRecipeView.resolve(loader, recipeId);
        if (recipe == null || recipe.inputItems().isEmpty()) return true;
        for (String inputItemId : recipe.inputItems()) {
            ItemKey key = ItemKey.of(inputItemId, null);
            if (bank.available(colonyId, key) < count) {
                return false;
            }
        }
        return true;
    }

    /**
     * 队列里是否存在现在能发布的条目（读队列，不弹）。
     *
     * <p>读的是 {@code getClaimableWork}（共享组队列 ∪ 自有队列）而非 {@code getQueue}：后者
     * 「共享队列优先」，会把拆除/复原这类进自有队列的任务整体遮蔽，导致共享队列类别的建筑
     * 永远判为无活可发布。
     */
    private static boolean hasEligibleWork(com.wsteam.wandscape.content.building.internal.BuildingApiImpl api, UUID buildingId,
                                           @Nullable Map<ElementType, Long> elementSnapshot,
                                           @Nullable Long capacityRemaining,
                                           @Nullable ColonyItemBank bank,
                                           @Nullable UUID colonyId) {
        for (WorkItem item : api.getClaimableWork(buildingId)) {
            if (isEligible(item, elementSnapshot, capacityRemaining, bank, colonyId)) return true;
        }
        return false;
    }

    @Nullable
    private static ColonyItemBank bank() {
        var server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) return null;
        return ColonyItemBank.get(server.overworld());
    }

    @Nullable
    private static String jsonParamStr(Map<String, JsonElement> params, String key) {
        JsonElement el = params.get(key);
        return (el instanceof JsonPrimitive p && p.isString()) ? p.getAsString() : null;
    }

    /** 殖民地仓库当前剩余容量（上限 0 = 无限返回 MAX）；银行不可用返回 null。 */
    @Nullable
    private static Long capacityRemaining(@Nullable UUID colonyId) {
        if (colonyId == null) return null;
        var server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) return null;
        ColonyItemBank bank = ColonyItemBank.get(server.overworld());
        return bank != null ? bank.remainingCapacity(colonyId) : null;
    }

    private static int jsonParamInt(Map<String, JsonElement> params, String key, int fallback) {
        JsonElement el = params.get(key);
        return (el instanceof JsonPrimitive p && p.isNumber()) ? p.getAsInt() : fallback;
    }

    /** 殖民地当前元素存量快照；无殖民地或银行不可用返回 null（元素配方按不足处理）。 */
    @Nullable
    private static Map<ElementType, Long> elementSnapshot(@Nullable UUID colonyId) {
        if (colonyId == null) return null;
        var server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) return null;
        ColonyItemBank bank = ColonyItemBank.get(server.overworld());
        return bank != null ? bank.getElementSnapshot(colonyId) : null;
    }

    /** 建筑所属殖民地；建筑不存在/未归属返回 null（该任务视为无主，仍可派给真实殖民地 NPC）。 */
    @Nullable
    private static UUID resolveColony(com.wsteam.wandscape.content.building.internal.BuildingApiImpl api, UUID buildingId) {
        com.wsteam.wandscape.content.building.data.BuildingData bd = api.getBuilding(buildingId);
        return bd != null ? bd.getColonyId() : null;
    }

    /**
     * Immediately cancel a building's active engine tasks (the head task an NPC
     * is executing, plus any parked/pending) and drop its per-building task-pool
     * queue. This is the synchronous counterpart of {@link #poll}'s cleanup:
     * {@code poll} only reacts to a completed head on the next 20-tick cycle,
     * which is too slow when a building is undone — the NPC would keep placing
     * blocks. Stops the NPC mid-task, releases the footprint chunk lease, and
     * clears the {@link BuildingApi} current-task marker.
     *
     * <p>The material flow is stopped together with the task: an in-flight
     * {@code request_resource} transport is cancelled and its warehouse reservation released,
     * so a cancelled building is never charged for materials it will never use. Without that,
     * cancelling mid-flight refunds nothing (the charge ledger is still empty) and then the
     * transport lands and deducts anyway — the player silently loses a whole material set.
     * Whatever does get charged lands in the building's ledger, which is
     * {@code cancelBuilding}'s refund ceiling.
     *
     * <p>Idempotent: a building whose queue was already removed returns no task
     * ids and is a no-op (safe to call from both undo and demolish paths).
     */
    public static void cancelBuildingTasks(UUID buildingId) {
        World world = World.getActive();
        if (world == null || world.taskPool == null || world.buildingTaskPool == null) return;

        for (long taskId : world.buildingTaskPool.removeBuilding(buildingId)) {
            cancelInFlightResourceRequest(world.taskPool.cancelTask(taskId, world));
        }

        // Sweep any active tasks in the global pool explicitly tagged with this buildingId
        for (GlobalTask task : world.taskPool.all()) {
            if (buildingId.equals(task.buildingId) && task.state != TaskState.COMPLETED) {
                cancelInFlightResourceRequest(world.taskPool.cancelTask(task.id, world));
            }
        }

        ChunkLoadManager.get().releaseBuilding(buildingId);
        var api = com.wsteam.wandscape.content.building.internal.BuildingApiImpl.get();
        if (api != null) {
            api.clearCurrentTask(buildingId);
        }
    }

    /** Convert engine long task id to a UUID for BuildingApi tracking. */
    private static UUID toTaskUuid(long taskId) {
        return new UUID(taskId, 0);
    }

    /**
     * 撤销建筑任务时，把它那笔还在飞的建材请求一并撤掉：运输是纯视觉的，撤销只释放仓库预占，
     * 一分钱都不会扣。{@code npcId < 0}（任务还没派给谁）时无事可做。
     */
    private static void cancelInFlightResourceRequest(long npcId) {
        if (npcId < 0) return;
        var runtime = com.wsteam.wandscape.content.task.runtime.TaskRuntime.getActive();
        if (runtime == null) return;
        var exec = runtime.getResourceReqExec();
        if (exec != null) exec.cancelForNpc(npcId);
    }

    private boolean eventSubscribed = false;

    private void ensureSubscribed(World world) {
        if (eventSubscribed || world.eventBus == null) return;
        eventSubscribed = true;
        world.eventBus.subscribe(TaskCompleted.class, this::onTaskCompleted);
    }

    private void onTaskCompleted(TaskCompleted e) {
        World world = World.getActive();
        if (world == null || world.buildingTaskPool == null || world.taskPool == null) return;
        GlobalTask task = world.taskPool.get(e.taskId());
        if (task == null || task.buildingId == null) return;

        BuildingTaskPool btp = world.buildingTaskPool;
        UUID buildingId = task.buildingId;
        if (btp.isBatchBuilding(buildingId)) {
            boolean finished = btp.checkBatchesProgress(buildingId, world.taskPool, world.eventBus);
            if (finished) {
                var api = com.wsteam.wandscape.content.building.internal.BuildingApiImpl.get();
                if (api != null) {
                    api.clearCurrentTask(buildingId);
                }
                if (!btp.hasHead(buildingId) && !btp.hasParked(buildingId)) {
                    ChunkLoadManager.get().releaseBuilding(buildingId);
                }
            }
        }
    }
}
