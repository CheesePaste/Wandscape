package com.wsteam.wandscape.smoke;

import com.google.gson.Gson;
import com.wsteam.wandscape.Wandscape;
import com.wsteam.wandscape.content.building.internal.BuildingConfigLoader;
import com.wsteam.wandscape.content.building.internal.NodeGatherTaskFactory;
import com.wsteam.wandscape.content.colony.ColonyApiImpl;
import com.wsteam.wandscape.content.colony.ColonyActivation;
import com.wsteam.wandscape.content.element.data.ElementType;
import com.wsteam.wandscape.content.npc.attributes.NpcAttributes.AttributeType;
import com.wsteam.wandscape.content.npc.entity.WandscapeNpc;
import com.wsteam.wandscape.content.npc.internal.EntityComponentBridge;
import com.wsteam.wandscape.content.task.component.ColonyMember;
import com.wsteam.wandscape.content.task.component.Position;
import com.wsteam.wandscape.content.task.component.TaskExecutor;
import com.wsteam.wandscape.content.task.engine.pool.GlobalTask;
import com.wsteam.wandscape.content.task.engine.pool.TaskRequest;
import com.wsteam.wandscape.content.task.runtime.ExecutorState;
import com.wsteam.wandscape.content.task.runtime.TaskRuntime;
import com.wsteam.wandscape.content.task.runtime.TaskState;
import com.wsteam.wandscape.content.task.scheduler.TaskExecutionSystem;
import com.wsteam.wandscape.content.warehouse.ColonyItemBank;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EntitySpawnReason;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** TaskRequest enters the production scheduler; the fixture only observes execution afterward. */
final class GatherScenario {
    @FunctionalInterface interface Verify { void check(String name, boolean passed, Object actual); }
    private final Path evidence;
    private final Verify verify;
    private UUID colony;
    private WandscapeNpc worker;
    private GlobalTask task;
    private int channelTicks;
    private long expectedAmount;
    private int firstChannelTick = -1;
    private int completedTick = -1;
    private int countdownSamples;
    private int lastRemaining = Integer.MAX_VALUE;
    private boolean bindingSeen;

    GatherScenario(Path evidence, Verify verify) {
        this.evidence = evidence;
        this.verify = verify;
    }

    UUID colonyId() { return colony; }
    WandscapeNpc worker() { return worker; }

    boolean tick(MinecraftServer server, int tick, Map<String, Object> observed) throws IOException {
        var level = server.overworld();
        var world = TaskRuntime.getActiveWorld();
        if (task == null) {
            verify.check("task runtime is active", world != null, String.valueOf(world));
            BlockPos anchor = new BlockPos(3, -60, 3);
            colony = ColonyApiImpl.get().createColony(anchor, null);
            verify.check("colony registered with scheduler", world.entityOps.isColonyRegistered(colony), colony.toString());
            verify.check("colony active", world.entityOps.isColonyActive(colony), colony.toString());
            verify.check("founderless colony income multiplier is one", ColonyActivation.getIncomeMultiplier(colony) == 1D, ColonyActivation.getIncomeMultiplier(colony));
            verify.check("gather bank initially empty", ColonyItemBank.get(level).countElement(colony, ElementType.WOOD) == 0, ColonyItemBank.get(level).getElementSnapshot(colony).toString());

            worker = Wandscape.WANDSCAPE_NPC.get().create(level, EntitySpawnReason.COMMAND);
            verify.check("real worker created", worker != null, String.valueOf(worker));
            worker.colonyId = colony;
            worker.setBaseAttributeValue(AttributeType.WORK_SPEED, 1F);
            worker.setNoAi(true);
            worker.setPos(1.5, -60, 3.5);
            verify.check("real worker added", level.addFreshEntity(worker), worker.getUUID().toString());
            Long ecs = EntityComponentBridge.INSTANCE.getEcsId(worker.getUUID());
            verify.check("worker UUID mapped to ECS", ecs != null && ecs == worker.ecsEntityId, String.valueOf(ecs));
            verify.check("ECS maps back to exact worker", EntityComponentBridge.INSTANCE.getWorker(ecs) == worker, ecs);
            verify.check("worker colony component matches", world.get(ecs, ColonyMember.class).colonyId().equals(colony), world.get(ecs, ColonyMember.class).toString());
            TaskExecutor eligibility = world.get(ecs, TaskExecutor.class);
            verify.check("real worker is eligible", world.entityOps.isNpcAlive(ecs) && !world.entityOps.isFollowing(ecs)
                    && eligibility != null && eligibility.state == ExecutorState.IDLE
                    && eligibility.npcQueue.isIdle() && eligibility.globalTaskId == null, worker.getUUID().toString());
            verify.check("effective work speed is one", world.entityOps.getWorkSpeed(ecs) == 1F, world.entityOps.getWorkSpeed(ecs));

            var config = BuildingConfigLoader.getInstance().get("nodewood");
            verify.check("nodewood config loaded", config != null && config.nodeConfig() != null, String.valueOf(config == null ? null : config.id()));
            var work = NodeGatherTaskFactory.buildWorkItem(anchor, config.nodeConfig(), 1);
            channelTicks = config.nodeConfig().channelTicks();
            expectedAmount = config.nodeConfig().amountPerHarvest();
            verify.check("unchanged source gather duration", channelTicks == 1200, channelTicks);
            verify.check("unchanged source gather output", expectedAmount == 60, expectedAmount);
            long id = world.taskPool.addTask(new TaskRequest(work.blueprintId(), work.params(), work.priority(), colony));
            task = world.taskPool.get(id);
            verify.check("request published pending assignment", task != null && task.state == TaskState.PENDING_ASSIGN && task.assignedNpcId == null, String.valueOf(task));
            var stance = TaskExecutionSystem.computeTaskStance(task.sequence);
            var position = world.get(ecs, Position.class).pos();
            long dx = position.x() - stance.x(), dz = position.z() - stance.z();
            verify.check("arrival fixture starts at task stance horizontally", dx * dx + dz * dz == 0, Map.of("workerGrid", position.toString(), "taskStance", stance.toString()));
            observed.put("arrivalFixture", Map.of("scope", "Prepositioned real worker; navigation-to-target excluded", "workerGrid", position.toString(), "workerPosition", worker.position().toString(), "taskStance", stance.toString(), "horizontalDistanceSquared", dx * dx + dz * dz, "vanillaAiDisabled", worker.isNoAi(), "incomeMultiplier", ColonyActivation.getIncomeMultiplier(colony)));
            observed.put("gatherSource", Map.of("config", config.id(), "amount", expectedAmount, "channelTicks", channelTicks, "taskId", id, "workerUuid", worker.getUUID().toString(), "ecsId", ecs, "colonyId", colony.toString(), "entry", "NodeGatherTaskFactory -> TaskRequest -> GlobalTaskPool.addTask"));
        }

        TaskExecutor exec = world.get(worker.ecsEntityId, TaskExecutor.class);
        long balance = ColonyItemBank.get(level).countElement(colony, ElementType.WOOD);
        Map<String, Object> sample = new LinkedHashMap<>();
        sample.put("tick", tick);
        sample.put("worldTime", level.getGameTime());
        sample.put("taskId", task.id);
        sample.put("taskState", task.state.name());
        sample.put("assignedNpcId", task.assignedNpcId);
        sample.put("workerGlobalTaskId", exec.globalTaskId);
        sample.put("channelEpoch", task.channelEpoch);
        sample.put("channelRemainingTicks", task.channelRemainingTicks);
        sample.put("wood", balance);
        Files.createDirectories(evidence);
        Files.writeString(evidence.resolve("gather-trace.jsonl"), new Gson().toJson(sample) + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);

        if (task.channelEpoch > 0 && firstChannelTick < 0) {
            firstChannelTick = tick;
            verify.check("scheduler bound the real worker", task.assignedNpcId != null && task.assignedNpcId == worker.ecsEntityId && exec.globalTaskId != null && exec.globalTaskId == task.id, sample.toString());
            bindingSeen = true;
        }
        if (task.channelRemainingTicks > 0) {
            if (task.channelRemainingTicks >= lastRemaining) throw new AssertionError("Countdown failed to decrease: " + sample);
            lastRemaining = task.channelRemainingTicks;
            countdownSamples++;
        }
        if (task.state != TaskState.COMPLETED && balance != 0) throw new AssertionError("Gather credited before completion: " + sample);
        if (task.state == TaskState.COMPLETED) {
            if (completedTick < 0) {
                completedTick = tick;
                verify.check("bound channel was observed", bindingSeen, firstChannelTick);
                verify.check("real channel duration matches nodewood", tick - firstChannelTick == channelTicks, tick - firstChannelTick);
                verify.check("countdown checkpoints observed", countdownSamples == channelTicks - 1, countdownSamples);
                verify.check("gather credited exactly configured wood", balance == expectedAmount, balance);
                verify.check("completed task released worker", task.assignedNpcId == null && exec.globalTaskId == null, sample.toString());
            }
            if (balance != expectedAmount) throw new AssertionError("Gather credited more than once: " + sample);
            if (tick - completedTick >= 20) {
                verify.check("gather balance stable after completion", balance == expectedAmount, balance);
                observed.put("gatherResult", Map.of("firstChannelTick", firstChannelTick, "completedTick", completedTick, "finalTick", tick, "countdownSamples", countdownSamples, "wood", balance, "epoch", task.channelEpoch));
                return true;
            }
        }
        if (tick > channelTicks + 240) throw new AssertionError("Bound gather timeout: " + sample);
        return false;
    }
}
