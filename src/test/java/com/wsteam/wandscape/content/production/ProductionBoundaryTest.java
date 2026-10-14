package com.wsteam.wandscape.content.production;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.google.gson.JsonParser;
import com.wsteam.wandscape.Config;
import com.wsteam.wandscape.content.element.data.ElementType;
import com.wsteam.wandscape.content.element.internal.ElementMappingLoader;
import com.wsteam.wandscape.content.task.boundary.WandscapeBlockInteractExecutor;
import com.wsteam.wandscape.content.task.component.ColonyMember;
import com.wsteam.wandscape.content.task.component.TaskExecutor;
import com.wsteam.wandscape.content.task.ecs.HashMapComponentStore;
import com.wsteam.wandscape.content.task.ecs.World;
import com.wsteam.wandscape.content.task.engine.pool.GlobalTask;
import com.wsteam.wandscape.content.task.engine.pool.GlobalTaskPool;
import com.wsteam.wandscape.content.task.event.SimpleEventBus;
import com.wsteam.wandscape.content.task.op.api.AtomicOp;
import com.wsteam.wandscape.content.task.runtime.TaskSequence;
import com.wsteam.wandscape.content.task.types.GridPos;
import com.wsteam.wandscape.content.task.types.InteractAction;
import com.wsteam.wandscape.foundation.registry.dataconfig.internal.WandscapeDataLoader;
import net.neoforged.fml.config.IConfigSpec;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ProductionBoundaryTest {
    private static final GridPos TARGET = new GridPos(0, 64, 0);
    private static final class ChannelFixture {
        final World world = new World();
        final long worker = world.createEntity();
        final WandscapeBlockInteractExecutor executor = new WandscapeBlockInteractExecutor(null);
        final AtomicOp.BlockInteractOp gather = new AtomicOp.BlockInteractOp(TARGET, new InteractAction("gather"),
                Map.of("element", "wood", "amount", "60"), 3);
        ChannelFixture() {
            world.registerComponent(ColonyMember.class, new HashMapComponentStore<>());
            world.registerComponent(TaskExecutor.class, new HashMapComponentStore<>());
            world.addComponent(worker, new ColonyMember(UUID.randomUUID()));
            world.addComponent(worker, new TaskExecutor());
        }
        GlobalTask bindTask() {
            world.taskPool = new GlobalTaskPool(new SimpleEventBus(), null, null);
            long id = world.taskPool.addTask(GlobalTask.create(1, TaskSequence.of("gather", gather), 1, null, null));
            world.taskPool.assignLight(id, worker, world);
            world.get(worker, TaskExecutor.class).globalTaskId = id;
            return world.taskPool.get(id);
        }
    }

    @Test void costOverflowRejectsInsteadOfReturningFreeRecipe() {
        assertThrows(ProductionRules.InvalidAmountException.class,
                () -> ProductionRules.requiredElements(Map.of(ElementType.WOOD, Long.MAX_VALUE), 2, 1));
        assertThrows(ProductionRules.InvalidAmountException.class,
                () -> ProductionRules.scaledCost(Long.MAX_VALUE, 1, Math.nextUp(1.0)));
        assertThrows(ProductionRules.InvalidAmountException.class,
                () -> ProductionRules.scaledCost(2, 1, Double.MAX_VALUE));
        assertEquals(Long.MAX_VALUE, ProductionRules.scaledCost(Long.MAX_VALUE, 1, 1));
        assertEquals(Long.MAX_VALUE - 1, ProductionRules.scaledCost(Long.MAX_VALUE / 2, 2, 1));
        assertEquals(111, ProductionRules.scaledCost(100, 1, 1.1)); // preserve ordinary source double rounding
    }

    @Test void invalidNumericDomainIsExplicitAndZeroRemainsNoEffect() {
        for (double invalid : new double[]{-1, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY})
            assertThrows(ProductionRules.InvalidAmountException.class, () -> ProductionRules.scaledCost(1, 1, invalid));
        assertThrows(ProductionRules.InvalidAmountException.class, () -> ProductionRules.scaledCost(-1, 1, 1));
        assertThrows(ProductionRules.InvalidAmountException.class, () -> ProductionRules.scaledCost(1, -1, 1));
        assertEquals(Map.of(), ProductionRules.requiredElements(Map.of(ElementType.WOOD, 8L), 0, 1));
        assertEquals(0, ProductionRules.scaledCost(0, Integer.MAX_VALUE, 1000000));
    }

    @Test void durationRejectsOverflowAndKeepsRepresentableLimits() {
        assertThrows(ProductionRules.InvalidAmountException.class, () -> ProductionRules.channelTicks(Integer.MAX_VALUE, 2));
        assertThrows(ProductionRules.InvalidAmountException.class, () -> ProductionRules.channelTicks(-1, 2));
        assertThrows(ProductionRules.InvalidAmountException.class, () -> ProductionRules.channelTicks(1, -2));
        assertEquals(Integer.MAX_VALUE, ProductionRules.channelTicks(Integer.MAX_VALUE, 1));
        assertEquals(Integer.MAX_VALUE - 1, ProductionRules.channelTicks(Integer.MAX_VALUE / 2, 2));
        assertEquals(0, ProductionRules.channelTicks(Integer.MAX_VALUE, 0));
        int previous = com.wsteam.wandscape.foundation.util.BalanceValues.workstationCraftTicksPerUnit();
        try {
            com.wsteam.wandscape.foundation.util.BalanceValues.setWorkstationCraftTicksPerUnit(2);
            var recipe = new com.wsteam.wandscape.content.production.data.SynthesizeRecipe(
                    "probe", "probe", Map.of(ElementType.WOOD, 8L),
                    com.wsteam.wandscape.content.production.data.RecipeUnlockRequirement.NONE);
            assertThrows(ProductionRules.InvalidAmountException.class,
                    () -> recipe.calculateChannelTicks(Integer.MAX_VALUE));
            assertEquals(14, recipe.calculateChannelTicks(7));
        } finally {
            com.wsteam.wandscape.foundation.util.BalanceValues.setWorkstationCraftTicksPerUnit(previous);
        }
    }

    @Test void unboundAsyncEntryCountsDownAndCompletesWithoutGlobalCheckpoint() {
        var f = new ChannelFixture();
        var future = f.executor.execute(f.gather, f.world, f.worker);
        for (int remaining : new int[]{2, 1}) {
            assertDoesNotThrow(f.executor::tickAll);
            assertFalse(future.isDone());
            assertEquals(remaining, f.executor.getChannelProgress(TARGET)[0]);
        }
        assertDoesNotThrow(f.executor::tickAll);
        assertTrue(future.isDone());
        assertFalse(future.isCompletedExceptionally());
        assertFalse(f.executor.hasPendingOps());
        assertFalse(f.world.hasPendingAsyncOps());
        assertDoesNotThrow(f.executor::tickAll);
    }

    @Test void cancellingReturnedFutureCancelsUnderlyingUnboundWork() {
        var f = new ChannelFixture();
        var future = f.executor.execute(f.gather, f.world, f.worker);
        assertTrue(future.cancel(false));
        assertFalse(f.world.hasPendingAsyncOps());
        f.executor.tickAll();
        assertFalse(f.executor.hasPendingOps());
        assertTrue(future.isCancelled());
    }

    @Test void existingPersonalQueueCallerCanDriveUnboundChannel() {
        var f = new ChannelFixture();
        f.world.registerComponent(com.wsteam.wandscape.content.task.component.Position.class, new HashMapComponentStore<>());
        f.world.registerComponent(com.wsteam.wandscape.content.task.component.NpcInventory.class, new HashMapComponentStore<>());
        f.world.addComponent(f.worker, new com.wsteam.wandscape.content.task.component.Position(TARGET));
        f.world.addComponent(f.worker, new com.wsteam.wandscape.content.task.component.NpcInventory(16));
        f.world.opExecutors = new com.wsteam.wandscape.content.task.op.executor.OpExecutorRegistry();
        f.world.opExecutors.register(f.executor);
        var taskExecutor = f.world.get(f.worker, TaskExecutor.class);
        taskExecutor.npcQueue.startPackage(com.wsteam.wandscape.content.task.runtime.NpcTaskPackage.of(
                "personal:rule-test", TaskSequence.of("gather", f.gather), TARGET, 1));
        var system = new com.wsteam.wandscape.content.task.scheduler.TaskExecutionSystem(null, null);
        system.update(f.world, 1);
        assertNull(taskExecutor.globalTaskId);
        assertNotNull(taskExecutor.pendingFuture);
        for (int tick = 0; tick < 3; ++tick) {
            f.executor.tickAll();
            system.update(f.world, 1);
        }
        assertFalse(f.executor.hasPendingOps());
        assertNull(taskExecutor.pendingFuture);
        assertFalse(taskExecutor.npcQueue.hasWork());
    }

    @Test void boundEntryResumesCheckpointAndClearsItOnCompletion() {
        var f = new ChannelFixture();
        var task = f.bindTask();
        task.channelRemainingTicks = 2;
        var future = f.executor.execute(f.gather, f.world, f.worker);
        assertEquals(2, f.executor.getChannelProgress(TARGET)[0]);
        f.executor.tickAll();
        assertEquals(1, task.channelRemainingTicks);
        assertFalse(future.isDone());
        f.executor.tickAll();
        assertEquals(-1, task.channelRemainingTicks);
        assertTrue(future.isDone());
        assertFalse(f.executor.hasPendingOps());
    }

    @Test void staleBoundEpochCannotCompleteOrAlterNewCheckpoint() {
        var f = new ChannelFixture();
        var task = f.bindTask();
        var first = f.executor.execute(f.gather, f.world, f.worker);
        var second = f.executor.execute(f.gather, f.world, f.worker);
        assertEquals(2, task.channelEpoch);
        f.executor.tickAll();
        assertTrue(first.isDone());
        assertFalse(second.isDone());
        assertEquals(2, task.channelRemainingTicks);
        f.world.get(f.worker, TaskExecutor.class).releaseGlobalTask();
        f.executor.tickAll();
        assertTrue(second.isDone());
        assertEquals(2, task.channelRemainingTicks);
        assertFalse(f.executor.hasPendingOps());
    }

    @Test void realRecipeGuardRejectsBeforeChannelStartsOrBankAccess() throws Exception {
        var config = CommentedConfig.inMemory();
        Config.SPEC.correct(config);
        // FML's loaded-config interface is sealed. Use its actual in-memory
        // record rather than a mock implementation or a config-cache field write.
        var constructor = Class.forName("net.neoforged.fml.config.LoadedConfig")
                .getDeclaredConstructor(CommentedConfig.class, java.nio.file.Path.class,
                        net.neoforged.fml.config.ModConfig.class);
        constructor.setAccessible(true);
        Config.SPEC.acceptConfig((IConfigSpec.ILoadedConfig) constructor.newInstance(config, null, null));
        try {
            var data = new WandscapeDataLoader();
            var mappings = new ElementMappingLoader(data);
            var recipes = new ProductionRecipeLoader(data, mappings);
            data.applyCategoryFrom("element_mappings", Map.of("overflow", JsonParser.parseString(
                    "{\"item\":\"test:overflow\",\"build_cost\":{\"wood\":9223372036854775807}}")));
            ProductionEligibility.setProductionRecipeLoader(recipes);
            var f = new ChannelFixture();
            var op = new AtomicOp.BlockInteractOp(TARGET, new InteractAction("synthesize"),
                    Map.of("recipe_id", "test:overflow", "count", "2"), 2);
            var future = f.executor.execute(op, f.world, f.worker);
            assertTrue(future.isCompletedExceptionally());
            assertInstanceOf(ProductionRules.InvalidAmountException.class,
                    assertThrows(java.util.concurrent.CompletionException.class, future::join).getCause());
            assertFalse(f.executor.hasPendingOps());
            assertFalse(f.world.hasPendingAsyncOps());
        } finally {
            ProductionEligibility.setProductionRecipeLoader(null);
            Config.SPEC.acceptConfig(null);
        }
    }
}
