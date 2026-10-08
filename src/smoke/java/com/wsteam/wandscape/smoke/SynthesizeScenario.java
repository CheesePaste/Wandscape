package com.wsteam.wandscape.smoke;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import com.wsteam.wandscape.Config;
import com.wsteam.wandscape.Wandscape;
import com.wsteam.wandscape.content.building.internal.BuildCompleteListener;
import com.wsteam.wandscape.content.building.internal.BuildingApiImpl;
import com.wsteam.wandscape.content.building.internal.BuildingConfigLoader;
import com.wsteam.wandscape.content.building.internal.BuildingSavedData;
import com.wsteam.wandscape.content.building.internal.BuildingState;
import com.wsteam.wandscape.content.element.data.ElementType;
import com.wsteam.wandscape.content.npc.entity.WandscapeNpc;
import com.wsteam.wandscape.content.production.ProductionEligibility;
import com.wsteam.wandscape.content.production.internal.RecipeUnlockChecker;
import com.wsteam.wandscape.content.task.component.Position;
import com.wsteam.wandscape.content.task.component.TaskExecutor;
import com.wsteam.wandscape.content.task.engine.pool.GlobalTask;
import com.wsteam.wandscape.content.task.engine.pool.TaskRequest;
import com.wsteam.wandscape.content.task.runtime.TaskRuntime;
import com.wsteam.wandscape.content.task.runtime.TaskState;
import com.wsteam.wandscape.content.task.scheduler.TaskExecutionSystem;
import com.wsteam.wandscape.content.task.types.BlockType;
import com.wsteam.wandscape.content.task.types.GridPos;
import com.wsteam.wandscape.content.warehouse.ColonyItemBank;
import com.wsteam.wandscape.content.warehouse.event.WarehouseElementChangedEvent;
import com.wsteam.wandscape.content.warehouse.event.WarehouseItemChangedEvent;
import com.wsteam.wandscape.foundation.registry.WandscapeConstants;
import com.wsteam.wandscape.foundation.util.ItemKey;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.common.NeoForge;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Success path after a real gather; fixture preparation never mutates bank balances. */
final class SynthesizeScenario {
    private static final ItemKey OAK = ItemKey.of("minecraft:oak_log", null);
    private final Path evidence;
    private final UUID colony;
    private final WandscapeNpc worker;
    private final GatherScenario.Verify verify;
    private final BlockPos station = new BlockPos(16, -60, 0);
    private final List<Map<String, Object>> mutations = new ArrayList<>();
    private GlobalTask task;
    private ServerLevel level;
    private IOException observerFailure;
    private int preparedTick = -1;
    private int startedTick = -1;
    private int completedTick = -1;
    private int countdownSamples;
    private int lastRemaining = Integer.MAX_VALUE;
    private int channelTicks;
    private final boolean shortageProbe;
    private int currentTick;
    private long lastObservedWorldTime;
    private int removedTick = -1;
    private int waitingTick = -1;
    private int restoredTick = -1;
    private int restartedTick = -1;
    private int retryCountdownSamples;
    private String mutationOrigin = "production";

    SynthesizeScenario(Path evidence, UUID colony, WandscapeNpc worker, GatherScenario.Verify verify) {
        this(evidence, colony, worker, verify, false);
    }

    SynthesizeScenario(Path evidence, UUID colony, WandscapeNpc worker, GatherScenario.Verify verify, boolean shortageProbe) {
        this.evidence = evidence;
        this.colony = colony;
        this.worker = worker;
        this.verify = verify;
        this.shortageProbe = shortageProbe;
        NeoForge.EVENT_BUS.addListener(this::elementChanged);
        NeoForge.EVENT_BUS.addListener(this::itemChanged);
    }

    boolean tick(MinecraftServer server, int tick, Map<String, Object> observed) throws IOException {
        currentTick = tick;
        level = server.overworld();
        lastObservedWorldTime = level.getGameTime();
        var world = TaskRuntime.getActiveWorld();
        var bank = ColonyItemBank.get(level);
        if (observerFailure != null) throw observerFailure;
        if (preparedTick < 0) {
            preparedTick = tick;
            verifyLoadedBuildingReferences(observed);
            verify.check("synthesis receives only gathered wood", bank.countElement(colony, ElementType.WOOD) == 60 && bank.count(colony, OAK) == 0, bank.getElementSnapshot(colony).toString());
            verify.check("starter gift was never seeded", !bank.isSeeded(colony), bank.isSeeded(colony));
            level.setChunkForced(1, 0, true);
            level.setChunkForced(2, 0, true);
            var workstation = placeFixture("workstation1", station);
            var warehouse = placeFixture("warehouse1", new BlockPos(32, -60, 0));
            verify.check("fixture placement did not grant elements", bank.countElement(colony, ElementType.WOOD) == 60 && !bank.isSeeded(colony), bank.getElementSnapshot(colony).toString());
            long storageCount = BuildingApiImpl.get().getColonyBuildings(colony).stream().filter(b -> b.getCategory().equals("storage")).count();
            long capacity = ColonyItemBank.capacityFor(colony);
            verify.check("one actual storage building is registered", storageCount == 1, storageCount);
            verify.check("configured warehouse capacity applies", capacity == Config.WAREHOUSE_ITEM_CAPACITY.get() && capacity >= 7, capacity);
            verify.check("synthesis has seven free item slots", bank.hasCapacity(colony, 7) && bank.usedItems(colony) == 0, bank.remainingCapacity(colony));
            worker.setPos(14.5, -60, 0.5);
            observed.put("workstationFixture", Map.of("scope", "Data-defined blocks and NBT placed through BlockOps, registered after physical verification; construction task and network permission excluded", "workstationId", workstation.getBuildingId().toString(), "warehouseId", warehouse.getBuildingId().toString(), "stationAnchor", station.toShortString(), "storageCount", storageCount, "capacity", capacity, "starterGiftSeeded", bank.isSeeded(colony)));
            return false;
        }
        // Give normal chunk/entity and bridge ticks time to observe the fixture relocation.
        if (tick - preparedTick < 20) return false;
        if (task == null) {
            var recipe = Wandscape.PRODUCTION_RECIPE_LOADER.getSynthesizeRecipe("minecraft:oak_log");
            verify.check("actual oak recipe loaded", recipe != null, String.valueOf(recipe));
            verify.check("oak recipe unlocked", RecipeUnlockChecker.isUnlocked(colony, recipe.unlockRequirement()), recipe.unlockRequirement().toString());
            verify.check("actual cost multiplier is one", Config.ELEMENT_CRAFT_COST_MULTIPLIER.get() == 1D, Config.ELEMENT_CRAFT_COST_MULTIPLIER.get());
            channelTicks = Wandscape.PRODUCTION_RECIPE_LOADER.computeSynthesizeChannelTicks(recipe.id(), 7);
            Map<String, JsonElement> params = new LinkedHashMap<>();
            JsonArray anchor = new JsonArray(); anchor.add(station.getX()); anchor.add(station.getY()); anchor.add(station.getZ());
            params.put("anchor", anchor);
            params.put("recipe_id", new JsonPrimitive(recipe.id()));
            params.put("output_item", new JsonPrimitive(recipe.outputItem()));
            params.put("count", new JsonPrimitive(7));
            params.put("channel_ticks", new JsonPrimitive(channelTicks));
            var cost = ProductionEligibility.requiredElements("production:synthesize", params);
            verify.check("loaded seven-oak cost is 56 wood", cost.equals(Map.of(ElementType.WOOD, 56L)), cost.toString());
            verify.check("loaded seven-oak duration is 14 ticks", channelTicks == 14, channelTicks);
            verify.check("workstation fixture remains physically intact", BuildCompleteListener.findDamagedBlocks(level, station, BuildingConfigLoader.getInstance().get("workstation1"), 0).isEmpty(), station.toShortString());
            task = world.taskPool.get(world.taskPool.addTask(new TaskRequest("production:synthesize", params, WandscapeConstants.TASK_PRIORITY_PLAYER, colony)));
            verify.check("production request starts pending", task.state == TaskState.PENDING_ASSIGN && task.assignedNpcId == null, task.toString());
            var stance = TaskExecutionSystem.computeTaskStance(task.sequence);
            var position = world.get(worker.ecsEntityId, Position.class).pos();
            verify.check("production arrival fixture is already at stance horizontally", stance.x() == position.x() && stance.z() == position.z(), Map.of("worker", position.toString(), "stance", stance.toString()));
            observed.put("synthesisSource", Map.of("taskId", task.id, "recipeId", recipe.id(), "output", recipe.outputItem(), "quantity", 7, "requiredWood", 56, "channelTicks", channelTicks, "supplyRestock", false, "arrivalWorkerGrid", position.toString(), "arrivalTaskStance", stance.toString()));
        }
        var exec = world.get(worker.ecsEntityId, TaskExecutor.class);
        long wood = bank.countElement(colony, ElementType.WOOD), oak = bank.count(colony, OAK);
        Map<String, Object> sample = new LinkedHashMap<>();
        sample.put("tick", tick); sample.put("worldTime", level.getGameTime()); sample.put("taskId", task.id);
        sample.put("taskState", task.state.name()); sample.put("assignedNpcId", task.assignedNpcId);
        sample.put("workerGlobalTaskId", exec.globalTaskId); sample.put("channelEpoch", task.channelEpoch);
        sample.put("remainingTicks", task.channelRemainingTicks); sample.put("wood", wood); sample.put("oakLogs", oak);
        sample.put("taskStepIndex", task.stepIndex); sample.put("taskStepCount", task.sequence.size());
        sample.put("executorState", exec.state.name()); sample.put("executorStepIndex", exec.stepIndex);
        sample.put("pendingFuturePresent", exec.pendingFuture != null);
        sample.put("pendingFutureDone", exec.pendingFuture != null && exec.pendingFuture.isDone());
        sample.put("awaitingResource", task.awaitingResource == null ? null : task.awaitingResource.toString());
        sample.put("shortageProbe", shortageProbe);
        sample.put("usedItemCapacity", bank.usedItems(colony)); sample.put("remainingCapacity", bank.remainingCapacity(colony));
        Files.writeString(evidence.resolve("synthesize-trace.jsonl"), new GsonBuilder().serializeNulls().create().toJson(sample) + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        if (task.channelEpoch > 0 && startedTick < 0) {
            startedTick = tick;
            verify.check("production naturally bound same real worker", task.assignedNpcId != null && task.assignedNpcId == worker.ecsEntityId && exec.globalTaskId != null && exec.globalTaskId == task.id, sample.toString());
        }
        if (shortageProbe) return observeShortage(tick, observed, sample, bank, exec);
        if (task.channelRemainingTicks > 0) {
            if (task.channelRemainingTicks >= lastRemaining) throw new AssertionError("Synthesis countdown did not decrease: " + sample);
            lastRemaining = task.channelRemainingTicks; countdownSamples++;
        }
        if (task.state != TaskState.COMPLETED && (wood != 60 || oak != 0)) throw new AssertionError("Synthesis mutated bank before completion: " + sample);
        if (task.state == TaskState.COMPLETED) {
            if (completedTick < 0) {
                completedTick = tick;
                verify.check("production ran the complete real channel", startedTick >= 0 && tick - startedTick == channelTicks, tick - startedTick);
                verify.check("production countdown checkpoints are complete", countdownSamples == channelTicks - 1, countdownSamples);
                verify.check("actual production leaves 4 wood and 7 logs", wood == 4 && oak == 7, sample.toString());
                verify.check("seven logs consume seven capacity", bank.usedItems(colony) == 7, bank.usedItems(colony));
                verify.check("one debit then one output event", mutations.size() == 2 && mutations.get(0).get("kind").equals("element") && mutations.get(0).get("delta").equals(-56L) && mutations.get(1).get("kind").equals("item") && mutations.get(1).get("delta").equals(7L), mutations.toString());
                verify.check("debit and output occur on completion tick", mutations.stream().allMatch(m -> m.get("worldTime").equals(level.getGameTime())), mutations.toString());
                verify.check("successful production has no refund event", mutations.stream().noneMatch(m -> m.get("kind").equals("element") && (long) m.get("delta") > 0), mutations.toString());
            }
            if (wood != 4 || oak != 7) throw new AssertionError("Production mutated after completion: " + sample);
            if (tick - completedTick >= 20) {
                verify.check("production output remains stable", mutations.size() == 2, mutations.size());
                observed.put("synthesisResult", Map.of("startedTick", startedTick, "completedTick", completedTick, "finalTick", tick, "wood", wood, "oakLogs", oak, "events", mutations, "refundBranch", "Not triggered by this successful scenario; zero positive element deltas observed"));
                return true;
            }
        }
        if (tick - preparedTick > 240) throw new AssertionError("Synthesis timeout: " + sample);
        return false;
    }

    private boolean observeShortage(int tick, Map<String, Object> observed, Map<String, Object> sample,
                                    ColonyItemBank bank, TaskExecutor exec) throws IOException {
        long wood = bank.countElement(colony, ElementType.WOOD), oak = bank.count(colony, OAK);
        if (removedTick < 0 && task.channelRemainingTicks > 0 && task.channelRemainingTicks <= 7) {
            verify.check("external competition occurs inside first channel", startedTick >= 0 && task.channelEpoch == 1 && task.state == TaskState.IN_PROGRESS, sample.toString());
            mutationOrigin = "fixture_external_consumer";
            try { verify.check("external bank consumes 56 wood", bank.consumeElement(colony, ElementType.WOOD, 56), bank.countElement(colony, ElementType.WOOD)); }
            finally { mutationOrigin = "production"; }
            removedTick = tick;
            verify.check("competition leaves real shortage with no output", bank.countElement(colony, ElementType.WOOD) == 4 && bank.count(colony, OAK) == 0, bank.getElementSnapshot(colony).toString());
        }
        if (task.state == TaskState.AWAITING_RESOURCES && waitingTick < 0) {
            waitingTick = tick;
            verify.check("first channel reached its configured endpoint", tick - startedTick == channelTicks, tick - startedTick);
            verify.check("completion shortage releases both bindings", task.assignedNpcId == null && exec.globalTaskId == null, sample.toString());
            verify.check("shortage has no production debit or output", wood == 4 && oak == 0 && mutations.size() == 1, sample.toString());
            observed.put("completionShortage", new LinkedHashMap<>(sample));
        }
        if (waitingTick >= 0 && restoredTick < 0) {
            verify.check("waiting keeps bank unchanged at tick " + tick, wood == 4 && oak == 0 && mutations.size() == 1, sample.toString());
            if (tick - waitingTick >= 40) {
                mutationOrigin = "fixture_external_restock";
                try { bank.addElement(colony, ElementType.WOOD, 56); }
                finally { mutationOrigin = "production"; }
                restoredTick = tick;
                verify.check("real restock restores 60 without starter gift", bank.countElement(colony, ElementType.WOOD) == 60 && !bank.isSeeded(colony), bank.getElementSnapshot(colony).toString());
                observed.put("restock", Map.of("tick", tick, "worldTime", level.getGameTime(), "amount", 56, "method", "ColonyItemBank.addElement; scheduler wakeup remains natural"));
            }
        }
        if (restoredTick >= 0 && task.channelEpoch > 1 && restartedTick < 0) {
            restartedTick = tick;
            verify.check("recovery naturally binds the same real worker", task.assignedNpcId != null && task.assignedNpcId == worker.ecsEntityId && exec.globalTaskId != null && exec.globalTaskId == task.id, sample.toString());
            observed.put("restartedChannel", new LinkedHashMap<>(sample));
        }
        if (restartedTick >= 0 && task.channelRemainingTicks > 0) retryCountdownSamples++;
        if (task.state == TaskState.COMPLETED) {
            if (completedTick < 0) {
                completedTick = tick;
                verify.check("shortage and replenishment were observed", removedTick >= 0 && waitingTick >= 0 && restoredTick >= 0, sample.toString());
                verify.check("recovered production leaves 4 wood and 7 logs", wood == 4 && oak == 7 && bank.usedItems(colony) == 7, sample.toString());
                var production = mutations.stream().filter(m -> m.get("origin").equals("production")).toList();
                verify.check("one production debit then one output after recovery", production.size() == 2 && production.get(0).get("kind").equals("element") && production.get(0).get("delta").equals(-56L) && production.get(1).get("kind").equals("item") && production.get(1).get("delta").equals(7L), production.toString());
                verify.check("production mutations belong only to recovered completion tick", production.stream().allMatch(m -> m.get("worldTime").equals(level.getGameTime())), production.toString());
                verify.check("exactly two fixture changes and two production changes", mutations.size() == 4, mutations.toString());
                observed.put("recoveryCompletion", new LinkedHashMap<>(sample));
            }
            verify.check("recovered result remains stable at tick " + tick, wood == 4 && oak == 7 && mutations.size() == 4, sample.toString());
            if (tick - completedTick >= 20) {
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("firstStartedTick", startedTick); result.put("externalConsumptionTick", removedTick);
                result.put("shortageTick", waitingTick); result.put("restockTick", restoredTick);
                result.put("restartedTick", restartedTick); result.put("completedTick", completedTick); result.put("finalTick", tick);
                result.put("firstChannelElapsedTicks", waitingTick - startedTick);
                result.put("retryChannelElapsedTicks", restartedTick < 0 ? null : completedTick - restartedTick);
                result.put("retryCountdownSamples", retryCountdownSamples); result.put("channelEpoch", task.channelEpoch);
                result.put("wood", wood); result.put("oakLogs", oak); result.put("events", mutations);
                result.put("durableReceipt", "This Wandscape path emits bank events and marks the GlobalTask completed; it creates no CompCore/DLC durable command receipt.");
                result.put("controlBoundary", "Bank -56/+56 are explicit external competition/restock fixtures; task state, countdown, binding and all production effects are natural.");
                observed.put("shortageRecoveryResult", result);
                return true;
            }
        }
        if (tick - preparedTick > 400) throw new AssertionError("Shortage recovery probe timeout: " + sample);
        return false;
    }

    private void verifyLoadedBuildingReferences(Map<String, Object> observed) {
        var configs = BuildingConfigLoader.getInstance().getAll();
        var specifications = new java.util.TreeSet<String>();
        var missing = new ArrayList<String>();
        var invalidProperties = new ArrayList<String>();
        for (var config : configs.values()) specifications.addAll(config.blockMapping().values());
        for (String spec : specifications) {
            int bracket = spec.indexOf('[');
            String blockId = bracket < 0 ? spec : spec.substring(0, bracket);
            var id = Identifier.tryParse(blockId);
            var block = id == null ? null : BuiltInRegistries.BLOCK.getOptional(id).orElse(null);
            if (block == null) { missing.add(spec); continue; }
            if (bracket >= 0 && spec.endsWith("]")) {
                for (String entry : spec.substring(bracket + 1, spec.length() - 1).split(",")) {
                    String[] pair = entry.split("=", 2);
                    var property = pair.length == 2 ? block.getStateDefinition().getProperty(pair[0].trim()) : null;
                    if (property == null || property.getValue(pair[1].trim()).isEmpty()) invalidProperties.add(spec + ": " + entry);
                }
            }
        }
        observed.put("buildingRegistryAudit", Map.of("loadedBuildingCount", configs.size(), "uniqueSpecifications", specifications.size(), "missingBlockIds", missing, "invalidProperties", invalidProperties));
        verify.check("actual building registry audit has inputs", !configs.isEmpty() && !specifications.isEmpty(), configs.size());
        verify.check("all loaded building block IDs exist", missing.isEmpty(), missing);
        verify.check("all loaded building state properties exist", invalidProperties.isEmpty(), invalidProperties);
    }

    private BuildingState placeFixture(String type, BlockPos anchor) {
        var config = BuildingConfigLoader.getInstance().get(type);
        verify.check("fixture config loaded " + type, config != null, type);
        var world = TaskRuntime.getActiveWorld();
        for (int i = 0; i < config.pattern().size(); i++) {
            var offset = config.pattern().get(i);
            GridPos position = new GridPos(anchor.getX() + offset.x(), anchor.getY() + offset.y(), anchor.getZ() + offset.z());
            world.blockOps.setBlock(position, new BlockType(config.blockIdAt(i)));
            world.blockOps.setBlockEntityData(position, config.blockNbt().get(offset.toKey()));
        }
        var damaged = BuildCompleteListener.findDamagedBlocks(level, anchor, config, 0);
        var differences = damaged.stream().map(offset -> Map.of(
                "offset", offset.toString(),
                "expected", config.blockMapping().get(offset.toKey()),
                "actual", level.getBlockState(anchor.offset(offset.x(), offset.y(), offset.z())).toString())).toList();
        verify.check("physical fixture matches " + type, damaged.isEmpty(), differences);
        BuildingState state = new BuildingState(UUID.randomUUID(), config.id(), config.category(), anchor,
                BuildingSavedData.computeWorldBox(anchor, config.boundary()), config.comfort(), config.magic(), config.wonder());
        state.setColonyId(colony);
        state.setStructureIntact(true);
        state.setHasEverCompleted(true);
        BuildingApiImpl.get().registerBuilding(state);
        verify.check("physical fixture registered " + type, BuildingApiImpl.get().getBuilding(state.getBuildingId()) != null, state.getBuildingId().toString());
        return state;
    }

    private void elementChanged(WarehouseElementChangedEvent event) {
        if (colony.equals(event.getColonyId()) && event.getElementType() == ElementType.WOOD) recordMutation("element", "wood", event.getDelta(), event.getNewAmount());
    }

    private void itemChanged(WarehouseItemChangedEvent event) {
        if (colony.equals(event.getColonyId()) && event.getItemKey().equals(OAK)) recordMutation("item", OAK.itemId(), event.getDelta(), event.getNewCount());
    }

    private void recordMutation(String kind, String resource, long delta, long amount) {
        Map<String, Object> mutation = new LinkedHashMap<>();
        mutation.put("order", mutations.size()); mutation.put("worldTime", level.getGameTime());
        mutation.put("tick", currentTick + level.getGameTime() - lastObservedWorldTime); mutation.put("origin", mutationOrigin);
        mutation.put("kind", kind); mutation.put("resource", resource); mutation.put("delta", delta); mutation.put("newAmount", amount);
        mutation.put("woodReadback", ColonyItemBank.get(level).countElement(colony, ElementType.WOOD));
        mutation.put("oakReadback", ColonyItemBank.get(level).count(colony, OAK));
        mutations.add(mutation);
        try {
            Files.writeString(evidence.resolve("warehouse-mutations.jsonl"), new Gson().toJson(mutation) + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException error) {
            // A failing observer must not throw into the production mutation it is measuring.
            observerFailure = error;
        }
    }
}
