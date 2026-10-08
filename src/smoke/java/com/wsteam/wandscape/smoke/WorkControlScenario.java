package com.wsteam.wandscape.smoke;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import com.wsteam.wandscape.Config;
import com.wsteam.wandscape.Wandscape;
import com.wsteam.wandscape.content.building.data.WorkItem;
import com.wsteam.wandscape.content.building.internal.*;
import com.wsteam.wandscape.content.colony.ColonyApiImpl;
import com.wsteam.wandscape.content.element.data.ElementType;
import com.wsteam.wandscape.content.npc.attributes.NpcAttributes.AttributeType;
import com.wsteam.wandscape.content.npc.entity.WandscapeNpc;
import com.wsteam.wandscape.content.npc.internal.EntityComponentBridge;
import com.wsteam.wandscape.content.task.component.*;
import com.wsteam.wandscape.content.task.engine.pool.GlobalTask;
import com.wsteam.wandscape.content.task.event.TaskCompleted;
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
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.common.NeoForge;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Real building queue controls; bank funding, relocation and control calls are explicit fixtures. */
final class WorkControlScenario {
    private static final Gson JSON = new GsonBuilder().serializeNulls().create();
    private static final ItemKey OAK = ItemKey.of("minecraft:oak_log", null);
    private static final String[] PHASES = {"navigation_move", "follow_resume", "pattern_damage", "demolish"};
    private final Path evidence;
    private final GatherScenario.Verify verify;
    private final BlockPos stationAnchor = new BlockPos(16, -60, 0);
    private final List<Map<String, Object>> mutations = new ArrayList<>();
    private final List<Map<String, Object>> completions = new ArrayList<>();
    private final List<Map<String, Object>> phases = new ArrayList<>();
    private ServerLevel level;
    private UUID colony;
    private WandscapeNpc worker;
    private BuildingState station;
    private GlobalTask task;
    private int phase = -1, phaseStart, enqueued = -1, started = -1, controlled = -1, released = -1, resumed = -1, completed = -1;
    private int pausedRemaining = -1, currentTick;
    private long lastWorldTime;
    private int navigationSamples;
    private double startX, startZ;
    private String origin = "production";
    private RuntimeException observationFailure;

    WorkControlScenario(Path evidence, GatherScenario.Verify verify) {
        this.evidence = evidence;
        this.verify = verify;
        NeoForge.EVENT_BUS.addListener(this::elementChanged);
        NeoForge.EVENT_BUS.addListener(this::itemChanged);
    }

    boolean tick(MinecraftServer server, int tick, Map<String, Object> observed) throws IOException {
        currentTick = tick;
        level = server.overworld();
        lastWorldTime = level.getGameTime();
        if (observationFailure != null) throw observationFailure;
        var world = TaskRuntime.getActiveWorld();
        if (colony == null) {
            verify.check("runtime active", world != null && world.buildingTaskPool != null, String.valueOf(world));
            for (int x = -2; x <= 5; x++) level.setChunkForced(x, 0, true);
            colony = ColonyApiImpl.get().createColony(new BlockPos(3, -60, 3), null);
            verify.check("colony registered and active", world.entityOps.isColonyRegistered(colony) && world.entityOps.isColonyActive(colony), colony.toString());
            station = placeFixture("workstation1", stationAnchor);
            var warehouse = placeFixture("warehouse1", new BlockPos(32, -60, 0));
            verify.check("real warehouse capacity", ColonyItemBank.capacityFor(colony) == Config.WAREHOUSE_ITEM_CAPACITY.get() && ColonyItemBank.capacityFor(colony) >= 28, ColonyItemBank.capacityFor(colony));
            worker = Wandscape.WANDSCAPE_NPC.get().create(level, EntitySpawnReason.COMMAND);
            verify.check("worker exists", worker != null, String.valueOf(worker));
            worker.colonyId = colony;
            worker.setBaseAttributeValue(AttributeType.WORK_SPEED, 1F);
            worker.setPeaceMode(true);
            worker.setNoAi(false);
            worker.setAiWanderingEnabled(false);
            worker.setPos(2.5, -60, 0.5);
            verify.check("worker enters level", level.addFreshEntity(worker), worker.getUUID().toString());
            verify.check("real worker linked", EntityComponentBridge.INSTANCE.getWorker(worker.ecsEntityId) == worker, worker.ecsEntityId);
            verify.check("normal AI and work speed", !worker.isNoAi() && world.entityOps.getWorkSpeed(worker.ecsEntityId) == 1f, worker.isNoAi());
            world.eventBus.subscribe(TaskCompleted.class, event -> {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("tick", clockTick()); row.put("worldTime", level.getGameTime()); row.put("phase", phaseName());
                row.put("taskId", event.taskId()); row.put("npcId", event.completedByNpcId());
                completions.add(row); writeObserved("task-completed.jsonl", row);
            });
            var bank = ColonyItemBank.get(level);
            verify.check("initial fixture bank empty and unseeded", bank.countElement(colony, ElementType.WOOD) == 0 && !bank.isSeeded(colony), bank.getElementSnapshot(colony).toString());
            origin = "fixture_initial_funding";
            try { bank.addElement(colony, ElementType.WOOD, 224); }
            finally { origin = "production"; }
            observed.put("controlFixture", Map.of("colonyId", colony.toString(), "workerUuid", worker.getUUID().toString(), "workerEcsId", worker.ecsEntityId,
                    "stationId", station.getBuildingId().toString(), "warehouseId", warehouse.getBuildingId().toString(), "resourceOrigin", "explicit bank.addElement fixture: 224 wood; no gather or starter grant",
                    "entry", "BuildingApi.enqueueWork -> BuildingTaskSource -> BuildingTaskPool -> GlobalTaskPool -> Scheduler", "arrivalScope", "W source XZ threshold only; not a DreamLand legal-path proof"));
            observed.put("controlPhases", phases);
            beginPhase(0, tick);
        }
        if (enqueued < 0 && tick - phaseStart >= 20) enqueue(tick);
        if (task == null && enqueued >= 0) {
            Long head = world.buildingTaskPool.getHeadTaskId(station.getBuildingId());
            if (head != null) {
                var candidate = world.taskPool.get(head);
                if (candidate != null && candidate.state != TaskState.COMPLETED && "production:synthesize".equals(candidate.blueprintId)) {
                    task = candidate;
                    verify.check(phaseName() + " published actual building head", task.isBuildingHead && station.getBuildingId().equals(task.buildingId), head);
                }
            }
        }
        Map<String, Object> row = sample(tick);
        append("control-trace.jsonl", row);
        if (task == null) {
            if (tick - phaseStart > 200) throw new AssertionError("Building queue did not publish: " + row);
            return false;
        }
        var exec = world.get(worker.ecsEntityId, TaskExecutor.class);
        if (Boolean.TRUE.equals(row.get("pendingFutureIsNav"))) navigationSamples++;
        if (task.channelEpoch > 0 && started < 0) {
            started = tick;
            verify.check(phaseName() + " naturally bound real worker", task.assignedNpcId != null && task.assignedNpcId == worker.ecsEntityId && Objects.equals(exec.globalTaskId, task.id), row.toString());
            if (phase == 0) {
                double travel = Math.hypot(worker.getX() - startX, worker.getZ() - startZ);
                verify.check("normal navigation actually observed", navigationSamples > 0 && travel > 2 && !worker.isNoAi(), row.toString());
                verify.check("navigation stayed on flat platform", Math.abs(worker.getY() + 60) < 0.1, worker.getY());
                phases.get(phase).put("navigationSamples", navigationSamples);
                phases.get(phase).put("travelBeforeChannel", travel);
                phases.get(phase).put("arrival", new LinkedHashMap<>(row));
            }
            phases.get(phase).put("startedTick", tick);
            phases.get(phase).put("taskId", task.id);
        }
        if (controlled < 0 && task.channelRemainingTicks > 0 && task.channelRemainingTicks <= 7) {
            controlled = tick;
            phases.get(phase).put("controlBefore", new LinkedHashMap<>(row));
            switch (phase) {
                case 0 -> worker.setPos(-16.5, -60, 0.5);
                case 1 -> worker.setFollowMode(true);
                case 2 -> {
                    var config = BuildingConfigLoader.getInstance().get("workstation1");
                    var offset = config.pattern().stream().filter(o -> o.y() >= 0 && !config.blockMapping().get(o.toKey()).startsWith("minecraft:air")).findFirst().orElseThrow();
                    BlockPos broken = stationAnchor.offset(offset.x(), offset.y(), offset.z());
                    level.setBlockAndUpdate(broken, Blocks.AIR.defaultBlockState());
                    verify.check("actual pattern damage exists", !BuildCompleteListener.findDamagedBlocks(level, stationAnchor, config, 0).isEmpty(), broken.toShortString());
                    phases.get(phase).put("damagedPosition", broken.toShortString());
                }
                case 3 -> {
                    verify.check("last workstation has demolition protection", BuildingApiImpl.get().demolishBlockReason(station.getBuildingId()) != null, station.getBuildingId().toString());
                    var backup = placeFixture("workstation1", new BlockPos(64, -60, 0));
                    phases.get(phase).put("backupStationId", backup.getBuildingId().toString());
                    verify.check("second physical workstation permits demolition", BuildingApiImpl.get().demolishBlockReason(station.getBuildingId()) == null, backup.getBuildingId().toString());
                    BuildingApiImpl.get().demolishBuilding(station.getBuildingId());
                    verify.check("demolition immediately cancels old head", task.state == TaskState.COMPLETED && task.assignedNpcId == null && !Objects.equals(exec.globalTaskId, task.id), sample(tick).toString());
                    // Hold the worker only after actual cancellation. The subsequent demolition
                    // task may be published, but its salvage cannot contaminate the bank audit.
                    worker.setFollowMode(true);
                    phases.get(phase).put("postCancellationFixture", "follow=true holds later demolition work; old-head cancellation already observed");
                }
                default -> throw new AssertionError(phase);
            }
            append("control-events.jsonl", Map.of("tick", tick, "worldTime", level.getGameTime(), "phase", phaseName(), "timing", "Smoke ServerTickEvent.Post after natural runtime tick", "after", sample(tick)));
        }
        if (phase == 1 && controlled >= 0 && released < 0 && task.state == TaskState.PENDING_ASSIGN && task.assignedNpcId == null) {
            released = tick;
            pausedRemaining = task.channelRemainingTicks;
            verify.check("follow released task with positive checkpoint", pausedRemaining > 0 && exec.globalTaskId == null, row.toString());
            phases.get(phase).put("releasedTick", tick); phases.get(phase).put("pausedRemaining", pausedRemaining);
            saveSnapshot(server, "paused");
        }
        if (phase == 1 && released >= 0 && resumed < 0) {
            if (worker.isFollowMode()) {
                verify.check("follow hold keeps checkpoint and no production at " + tick, task.channelRemainingTicks == pausedRemaining && oak() == 7 && wood() == 168, row.toString());
                if (tick - released >= 40) {
                    worker.setFollowMode(false);
                    phases.get(phase).put("followOffTick", tick);
                    append("control-events.jsonl", Map.of("tick", tick, "worldTime", level.getGameTime(), "phase", phaseName(), "control", "follow=false", "after", sample(tick)));
                }
            }
            if (task.channelEpoch > 1) {
                resumed = tick;
                phases.get(phase).put("resumedTick", tick);
                phases.get(phase).put("resume", new LinkedHashMap<>(row));
            }
        }
        if (task.state == TaskState.COMPLETED && completed < 0) {
            completed = tick;
            phases.get(phase).put("completedTick", tick);
            phases.get(phase).put("completion", sample(tick));
            if (phase < 3) {
                verify.check(phaseName() + " has one real completed event", completions.stream().filter(e -> ((Long) e.get("taskId")) == task.id).count() == 1, completions.toString());
                verify.check(phaseName() + " unique production bank effect", wood() == 224 - 56L * (phase + 1) && oak() == 7L * (phase + 1), sample(tick).toString());
                if (phase == 0) verify.check("moved-away worker still completed source work", (Double) sample(tick).get("horizontalDistanceSquared") > 25, sample(tick).toString());
                if (phase == 1) {
                    verify.check("follow recovery resumes positive checkpoint", resumed >= 0 && tick - resumed == pausedRemaining, sample(tick).toString());
                    phases.get(phase).put("resumedDurationTicks", tick - resumed);
                }
                if (phase == 2) verify.check("damaged source building still completes", !BuildCompleteListener.findDamagedBlocks(level, stationAnchor, BuildingConfigLoader.getInstance().get("workstation1"), 0).isEmpty(), sample(tick).toString());
            }
        }
        if (completed >= 0) {
            if (phase == 3) {
                verify.check("cancelled synthesis emits no completion or output at " + tick, completions.stream().noneMatch(e -> ((Long) e.get("taskId")) == task.id) && wood() == 56 && oak() == 21, sample(tick).toString());
            }
            int stableTicks = phase == 3 ? 60 : 20;
            if (tick - completed >= stableTicks) {
                phases.get(phase).put("finalTick", tick);
                phases.get(phase).put("final", sample(tick));
                saveSnapshot(server, phaseName());
                if (phase < 3) beginPhase(phase + 1, tick);
                else {
                    verify.check("three productions and one explicit funding only", mutations.size() == 7, mutations.toString());
                    verify.check("three successful completion events", completions.size() == 3, completions.toString());
                    verify.check("fixture never used starter grant", !ColonyItemBank.get(level).isSeeded(colony), ColonyItemBank.get(level).isSeeded(colony));
                    observed.put("controlResult", Map.of("wood", wood(), "oakLogs", oak(), "mutationCount", mutations.size(), "completedEvents", completions.size(), "finalTick", tick,
                            "receiptBoundary", "source task events and bank NBT; no CompCore/DLC durable receipt", "reloadVerified", false));
                    return true;
                }
            }
        }
        if (tick - phaseStart > 800) throw new AssertionError("Control phase timeout: " + row);
        return false;
    }

    private void beginPhase(int next, int tick) {
        phase = next; phaseStart = tick; enqueued = started = controlled = released = resumed = completed = -1;
        pausedRemaining = -1; navigationSamples = 0; task = null;
        if (next > 0) {
            worker.setFollowMode(false); worker.setPos(14.5, -60, 0.5); worker.setAiWanderingEnabled(false);
        }
        startX = worker.getX(); startZ = worker.getZ();
        Map<String, Object> row = new LinkedHashMap<>(); row.put("phase", phaseName()); row.put("beginTick", tick);
        row.put("initialPositionFixture", worker.position().toString()); phases.add(row);
    }

    private void enqueue(int tick) {
        JsonArray anchor = new JsonArray(); anchor.add(stationAnchor.getX()); anchor.add(stationAnchor.getY()); anchor.add(stationAnchor.getZ());
        Map<String, JsonElement> params = new LinkedHashMap<>(); params.put("anchor", anchor);
        params.put("recipe_id", new JsonPrimitive("minecraft:oak_log")); params.put("output_item", new JsonPrimitive("minecraft:oak_log"));
        params.put("count", new JsonPrimitive(7)); params.put("channel_ticks", new JsonPrimitive(Wandscape.PRODUCTION_RECIPE_LOADER.computeSynthesizeChannelTicks("minecraft:oak_log", 7)));
        BuildingApiImpl.get().enqueueWork(station.getBuildingId(), new WorkItem("production:synthesize", params, WandscapeConstants.TASK_PRIORITY_PLAYER));
        enqueued = tick; phases.get(phase).put("enqueuedTick", tick);
        verify.check(phaseName() + " entered actual building queue", !BuildingApiImpl.get().getQueue(station.getBuildingId()).isEmpty(), BuildingApiImpl.get().getQueue(station.getBuildingId()).toString());
    }

    private Map<String, Object> sample(int tick) {
        var world = TaskRuntime.getActiveWorld(); var exec = world.get(worker.ecsEntityId, TaskExecutor.class);
        var nav = world.get(worker.ecsEntityId, NavigationState.class); var position = world.get(worker.ecsEntityId, Position.class);
        GridPos stance = task == null ? new GridPos(14, -59, 0) : TaskExecutionSystem.computeTaskStance(task.sequence);
        double dx = worker.getX() - (stance.x() + 0.5), dz = worker.getZ() - (stance.z() + 0.5);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("tick", tick); row.put("worldTime", level.getGameTime()); row.put("phase", phaseName());
        row.put("workerPosition", List.of(worker.getX(), worker.getY(), worker.getZ())); row.put("ecsPosition", position == null ? null : List.of(position.pos().x(), position.pos().y(), position.pos().z()));
        row.put("stance", List.of(stance.x(), stance.y(), stance.z())); row.put("horizontalDistanceSquared", dx * dx + dz * dz);
        row.put("normalAi", !worker.isNoAi()); row.put("following", worker.isFollowMode());
        row.put("taskId", task == null ? null : task.id); row.put("taskState", task == null ? null : task.state.name());
        row.put("taskStep", task == null ? null : task.stepIndex); row.put("buildingId", task == null || task.buildingId == null ? null : task.buildingId.toString()); row.put("isBuildingHead", task != null && task.isBuildingHead);
        row.put("assignedNpcId", task == null ? null : task.assignedNpcId); row.put("workerTaskId", exec.globalTaskId);
        row.put("epoch", task == null ? null : task.channelEpoch); row.put("remaining", task == null ? null : task.channelRemainingTicks);
        row.put("executorState", exec.state.name()); row.put("initialNavDone", exec.initialNavDone);
        row.put("pendingFuture", exec.pendingFuture != null); row.put("pendingFutureDone", exec.pendingFuture != null && exec.pendingFuture.isDone()); row.put("pendingFutureIsNav", exec.pendingFutureIsNav);
        row.put("navigationMode", nav == null ? null : nav.mode.name()); row.put("navigationTarget", nav == null || nav.target == null ? null : nav.target.toString());
        row.put("buildingExists", BuildingApiImpl.get().getBuilding(station.getBuildingId()) != null); row.put("buildingDemolishing", station.isDemolishing());
        row.put("buildingPoolHead", world.buildingTaskPool.getHeadTaskId(station.getBuildingId())); row.put("buildingQueueSize", BuildingApiImpl.get().getQueue(station.getBuildingId()).size());
        row.put("wood", wood()); row.put("oakLogs", oak());
        return row;
    }

    private BuildingState placeFixture(String type, BlockPos anchor) {
        var config = BuildingConfigLoader.getInstance().get(type); var world = TaskRuntime.getActiveWorld();
        for (int i = 0; i < config.pattern().size(); i++) {
            var o = config.pattern().get(i); GridPos p = new GridPos(anchor.getX() + o.x(), anchor.getY() + o.y(), anchor.getZ() + o.z());
            world.blockOps.setBlock(p, new BlockType(config.blockIdAt(i))); world.blockOps.setBlockEntityData(p, config.blockNbt().get(o.toKey()));
        }
        verify.check("physical fixture " + type + " at " + anchor, BuildCompleteListener.findDamagedBlocks(level, anchor, config, 0).isEmpty(), anchor.toShortString());
        BuildingState value = new BuildingState(UUID.randomUUID(), config.id(), config.category(), anchor, BuildingSavedData.computeWorldBox(anchor, config.boundary()), config.comfort(), config.magic(), config.wonder());
        value.setColonyId(colony); value.setStructureIntact(true); value.setHasEverCompleted(true); BuildingApiImpl.get().registerBuilding(value); return value;
    }

    private void saveSnapshot(MinecraftServer server, String name) throws IOException {
        server.saveEverything(true, true, true);
        Path root = server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize(); Path dest = evidence.resolve("saved").resolve(name);
        try (var files = Files.walk(root)) {
            for (Path p : files.filter(Files::isRegularFile).filter(p -> p.toString().endsWith(".dat") || p.toString().endsWith(".mca")).toList()) {
                Path target = dest.resolve(root.relativize(p)); Files.createDirectories(target.getParent()); Files.copy(p, target, StandardCopyOption.REPLACE_EXISTING);
            }
        }
        append("snapshots.jsonl", Map.of("tick", currentTick, "worldTime", level.getGameTime(), "name", name, "scope", "actual save copied; same JVM, reload not claimed"));
    }

    private long wood() { return ColonyItemBank.get(level).countElement(colony, ElementType.WOOD); }
    private long oak() { return ColonyItemBank.get(level).count(colony, OAK); }
    private String phaseName() { return phase < 0 ? "setup" : PHASES[phase]; }
    private long clockTick() { return currentTick + level.getGameTime() - lastWorldTime; }
    private void elementChanged(WarehouseElementChangedEvent event) {
        if (colony != null && colony.equals(event.getColonyId())) mutation("element", event.getElementType().name(), event.getDelta(), event.getNewAmount());
    }
    private void itemChanged(WarehouseItemChangedEvent event) {
        if (colony != null && colony.equals(event.getColonyId())) mutation("item", event.getItemKey().itemId(), event.getDelta(), event.getNewCount());
    }
    private void mutation(String kind, String resource, long delta, long balance) {
        Map<String, Object> row = new LinkedHashMap<>(); row.put("tick", clockTick()); row.put("worldTime", level.getGameTime()); row.put("phase", phaseName()); row.put("origin", origin);
        row.put("kind", kind); row.put("resource", resource); row.put("delta", delta); row.put("balance", balance); row.put("wood", wood()); row.put("oakLogs", oak());
        mutations.add(row); writeObserved("control-bank-events.jsonl", row);
    }
    private void writeObserved(String file, Map<String, Object> value) { try { append(file, value); } catch (IOException error) { observationFailure = new RuntimeException(error); } }
    private void append(String file, Map<String, Object> value) throws IOException { Files.createDirectories(evidence); Files.writeString(evidence.resolve(file), JSON.toJson(value) + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND); }
}
