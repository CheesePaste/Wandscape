package com.wsteam.wandscape.content.production;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.wsteam.wandscape.content.building.data.BuildingConfig;
import com.wsteam.wandscape.content.building.internal.BuildingConfigLoader;
import com.wsteam.wandscape.content.building.internal.NodeGatherTaskFactory;
import com.wsteam.wandscape.content.colony.ColonyActivation;
import com.wsteam.wandscape.content.colony.ColonyIncome;
import com.wsteam.wandscape.content.element.data.ElementType;
import com.wsteam.wandscape.content.element.internal.ElementMappingLoader;
import com.wsteam.wandscape.content.production.data.SynthesizeRecipe;
import com.wsteam.wandscape.content.task.ecs.World;
import com.wsteam.wandscape.content.task.engine.ChannelTiming;
import com.wsteam.wandscape.content.task.engine.dsl.BlueprintDefaults;
import com.wsteam.wandscape.content.task.engine.dsl.BlueprintRegistry;
import com.wsteam.wandscape.content.task.engine.pool.TaskRequest;
import com.wsteam.wandscape.content.task.op.api.AtomicOp;
import com.wsteam.wandscape.foundation.registry.dataconfig.internal.WandscapeDataLoader;
import com.wsteam.wandscape.foundation.util.BalanceValues;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Source parsers and request compiler plus independent integer/rational arithmetic oracles. */
class SourceProductionRulesTest {
    private static final String NODE = "data/wandscape/buildings/nodewood.json";
    private static final String OAK = "data/wandscape/element_mappings/minecraft_oak_log.json";

    private static byte[] resource(String path) throws Exception {
        try (var stream = SourceProductionRulesTest.class.getClassLoader().getResourceAsStream(path)) {
            assertNotNull(stream, path);
            return stream.readAllBytes();
        }
    }
    private static JsonObject json(String path) throws Exception {
        return JsonParser.parseString(new String(resource(path), StandardCharsets.UTF_8)).getAsJsonObject();
    }
    private static BuildingConfig node() throws Exception {
        var loader = BuildingConfigLoader.getInstance();
        loader.registerFromJson(json(NODE));
        return loader.get("default:nodewood");
    }
    private static SynthesizeRecipe oak() throws Exception {
        var data = new WandscapeDataLoader();
        var mappings = new ElementMappingLoader(data);
        var recipes = new ProductionRecipeLoader(data, mappings);
        data.applyCategoryFrom("element_mappings", Map.of("minecraft_oak_log", json(OAK)));
        return recipes.getSynthesizeRecipe("minecraft:oak_log");
    }

    @Test void contentHashesAndActualLoadersFixSourceInputs() throws Exception {
        var sources = json("source-chain/manifest.json").getAsJsonObject("resources");
        for (var source : sources.entrySet()) {
            String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(resource(source.getKey())));
            assertEquals(source.getValue().getAsString(), hash, source.getKey());
        }
        assertEquals("node:gather", node().nodeConfig().blueprint());
        assertEquals("wood", node().nodeConfig().element());
        assertEquals(60, node().nodeConfig().amountPerHarvest());
        assertEquals(1200, node().nodeConfig().channelTicks());
        assertEquals("minecraft:oak_log", oak().outputItem());
        assertEquals(Map.of(ElementType.WOOD, 8L), oak().cost());
    }

    @Test void realGatherRequestCompilesAmountAndUnscaledChannel() throws Exception {
        var registry = new BlueprintRegistry();
        BlueprintDefaults.register(registry);
        for (int harvests : new int[]{0, 1, 2, 5}) {
            var work = NodeGatherTaskFactory.buildWorkItem(new BlockPos(3, 64, 5), node().nodeConfig(), harvests);
            var request = new TaskRequest(work.blueprintId(), work.params(), work.priority(), UUID.randomUUID());
            var compiled = registry.compile(request, new World());
            var op = (AtomicOp.BlockInteractOp) compiled.sequence().get(0);
            assertEquals(1, compiled.sequence().size());
            assertEquals("gather", op.action().id());
            assertEquals(60 * Math.max(1, harvests), Integer.parseInt(op.params().get("amount")));
            assertEquals(1200, op.channelTicks());
        }
    }

    @Test void sourceCostsMatchIndependentRationalOracleAndPreserveRemainders() throws Exception {
        var unitCosts = oak().cost();
        long unit = unitCosts.get(ElementType.WOOD);
        // Denominator 8 makes these multipliers exactly representable as binary doubles.
        for (long numerator : new long[]{8, 9, 12, 16, 8000000}) {
            double multiplier = numerator / 8.0;
            for (int count = 1; count <= 64; ++count) {
                long expected = (unit * count * numerator + 7) / 8;
                var required = ProductionRules.requiredElements(unitCosts, count, multiplier);
                assertEquals(expected, required.get(ElementType.WOOD));
                for (long available : new long[]{0, expected - 1, expected, expected + 4}) {
                    var missing = ProductionRules.missingElements(required, Map.of(ElementType.WOOD, available));
                    assertEquals(available < expected, !missing.isEmpty());
                }
            }
        }
        assertEquals(2, ProductionRules.scaledCost(1, 1, 1.125));
        assertEquals(3, ProductionRules.scaledCost(1, 2, 1.125)); // ceil once for batch, not 2 + 2
    }

    @Test void missingElementsKeepRecipeOrderAndNeverChangeBalances() {
        var required = new LinkedHashMap<ElementType, Long>();
        required.put(ElementType.FIRE, 4L);
        required.put(ElementType.WOOD, 8L);
        required.put(ElementType.WATER, 2L);
        var balances = new LinkedHashMap<>(Map.of(ElementType.WOOD, 7L, ElementType.WATER, 2L));
        var before = Map.copyOf(balances);
        assertEquals(List.of(ElementType.FIRE, ElementType.WOOD), ProductionRules.missingElements(required, balances));
        assertEquals(ProductionRules.missingElements(required, balances), ProductionEligibility.missingElements(required, balances));
        assertEquals(List.copyOf(required.keySet()), ProductionRules.missingElements(required, null));
        assertTrue(ProductionRules.missingElements(Map.of(), balances).isEmpty());
        assertEquals(before, balances);
    }

    @Test void incomeRoundsWithOriginalCeilingIncludingZeroAndFractionalYield() {
        for (long value = 0; value <= 121; ++value) {
            for (int numerator = 0; numerator <= 4; ++numerator) {
                long expected = (value * numerator + 2) / 4;
                assertEquals(expected, ColonyIncome.scale(value, numerator / 4.0));
                assertEquals(expected, ColonyActivation.scaleIncome(value, numerator / 4.0));
            }
        }
        assertEquals(0, ColonyIncome.scale(-1, 1));
        assertEquals(0, ColonyIncome.scale(60, -1));
        assertEquals(60, ColonyIncome.scale(60, 2));
        assertEquals(1, ColonyIncome.scale(1, 0.5));
    }

    @Test void realRecipeDurationUsesEffectiveBalanceValue() throws Exception {
        var recipe = oak();
        int previous = BalanceValues.workstationCraftTicksPerUnit();
        try {
            for (int ticks : new int[]{0, 1, 2, 7}) {
                BalanceValues.setWorkstationCraftTicksPerUnit(ticks);
                for (int count : new int[]{0, 1, 7, 31})
                    assertEquals(ticks * count, recipe.calculateChannelTicks(count));
            }
            BalanceValues.setWorkstationCraftTicksPerUnit(2);
            assertEquals(2147483646, recipe.calculateChannelTicks(1073741823));
        } finally {
            BalanceValues.setWorkstationCraftTicksPerUnit(previous);
        }
    }

    @Test void workSpeedAndCheckpointRetainSourceRoundingRules() {
        for (int base : new int[]{1, 2, 14, 1199, 1200}) {
            for (float speed : new float[]{0f, 0.5f, 1f}) assertEquals(base, ChannelTiming.effective(base, speed));
            for (int numerator : new int[]{5, 8, 13, 40000}) {
                int expected = (base * 4 + numerator - 1) / numerator;
                int effective = ChannelTiming.effective(base, numerator / 4f);
                assertEquals(Math.max(1, expected), effective);
                for (int remaining : new int[]{-1, 0, 1, 7, 1201}) {
                    int resumed = remaining > 0 && remaining < effective ? remaining : effective;
                    assertEquals(resumed, ChannelTiming.resume(effective, remaining));
                }
            }
        }
    }

    @Test void sourceGatherThenSynthesizeHasExplicitSeedFreeResourceAccounting() throws Exception {
        var config = node().nodeConfig();
        var recipe = oak();
        long gathered = ColonyIncome.scale(config.amountPerHarvest(), 1);
        var required = ProductionRules.requiredElements(recipe.cost(), 7, 1);
        assertTrue(ProductionRules.missingElements(required, Map.of(ElementType.WOOD, gathered)).isEmpty());
        assertEquals(4, gathered - required.get(ElementType.WOOD));
        assertEquals(14, ProductionRules.channelTicks(7, 2));
        assertEquals(1200, ChannelTiming.effective(config.channelTicks(), 1));
        var eighth = ProductionRules.requiredElements(recipe.cost(), 8, 1);
        assertEquals(List.of(ElementType.WOOD), ProductionRules.missingElements(eighth, Map.of(ElementType.WOOD, gathered)));
        assertEquals(60, gathered); // No seeded 6000 units or inventory writes are part of this evaluation.
    }
}
