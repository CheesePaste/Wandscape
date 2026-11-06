package com.wsteam.wandscape.smoke;

import com.google.gson.GsonBuilder;
import com.wsteam.wandscape.Wandscape;
import com.wsteam.wandscape.content.colony.ColonySavedData;
import com.wsteam.wandscape.content.element.data.ElementType;
import com.wsteam.wandscape.content.warehouse.ColonyItemBank;
import com.wsteam.wandscape.foundation.util.ItemKey;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Dedicated-server counterpart; it never links a client-only class. */
@Mod(value = "wandscape_smoke", dist = Dist.DEDICATED_SERVER)
public final class SmokeServer {
    private final String runId = System.getProperty("wandscape.smoke.runId");
    private final String mode = System.getProperty("wandscape.smoke.mode");
    private final Path evidence = Path.of(System.getProperty("wandscape.smoke.evidence"));
    private final List<Map<String, Object>> assertions = new ArrayList<>();
    private final Map<String, Object> observed = new LinkedHashMap<>();
    private int ticks;
    private boolean done;
    private GatherScenario gather;
    private boolean gatheringComplete;
    private SynthesizeScenario synthesize;
    private WorkControlScenario controls;
    private RosterScenario roster;
    private RecipeUnlockScenario recipes;

    public SmokeServer() {
        if (runId == null || !List.of("negative", "create", "reload", "gather", "gather-synthesize", "gather-synthesize-shortage", "work-controls", "roster", "recipes").contains(mode)) throw new IllegalArgumentException("Explicit smoke mode and run ID required");
        NeoForge.EVENT_BUS.addListener(this::tick);
    }

    private void tick(ServerTickEvent.Post event) {
        if (done) return;
        if (++ticks == 1) event.getServer().overworld().setChunkForced(0, 0, true);
        if (ticks < 40) return;
        MinecraftServer server = event.getServer();
        Throwable failure = null;
        try {
            observed.put("serverThread", Thread.currentThread().getName());
            observed.put("worldGameTime", server.overworld().getGameTime());
            observed.put("port", server.getPort());
            observed.put("loadedMods", net.neoforged.fml.ModList.get().getMods().stream().map(mod -> mod.getModId() + "@" + mod.getVersion()).toList());
            if (mode.equals("negative")) check("intentional negative control", false, "Dedicated server completed 40 actual world ticks");
            if (mode.equals("work-controls")) {
                if (controls == null) controls = new WorkControlScenario(evidence, this::check);
                if (!controls.tick(server, ticks, observed)) return;
            } else if (mode.equals("roster")) {
                if (roster == null) roster = new RosterScenario(this::check);
                if (!roster.tick(server, ticks, observed)) return;
            } else if (mode.equals("recipes")) {
                if (recipes == null) recipes = new RecipeUnlockScenario(this::check);
                if (!recipes.tick(server, ticks, observed)) return;
            } else if (mode.equals("gather") || mode.startsWith("gather-synthesize")) {
                if (gather == null) gather = new GatherScenario(evidence, this::check);
                if (!gatheringComplete) gatheringComplete = gather.tick(server, ticks, observed);
                if (!gatheringComplete) return;
                if (mode.startsWith("gather-synthesize")) {
                    if (synthesize == null) synthesize = new SynthesizeScenario(evidence, gather.colonyId(), gather.worker(), this::check, mode.equals("gather-synthesize-shortage"));
                    if (!synthesize.tick(server, ticks, observed)) return;
                }
            } else {
                verify(server);
            }
        } catch (Throwable error) {
            failure = error;
        }
        done = true;
        try {
            server.saveEverything(true, true, true);
            Map<String, Object> report = new LinkedHashMap<>();
            report.put("schema", 1);
            report.put("runId", runId);
            report.put("mode", mode);
            report.put("sourceRevision", System.getProperty("wandscape.smoke.source"));
            report.put("completedAt", Instant.now().toString());
            report.put("status", failure == null ? "PASS" : "FAIL");
            report.put("scope", mode.equals("roster") ? "dedicated-server-roster-roundtrip-and-permission"
                    : mode.equals("recipes") ? "dedicated-server-recipe-unlock-gates"
                    : (mode.startsWith("gather") || mode.equals("work-controls")) ? "dedicated-server-bound-worker-" + mode : "dedicated-server-bank-persistence-and-entity");
            report.put("ticks", ticks);
            report.put("observed", observed);
            report.put("assertions", assertions);
            report.put("failure", failure == null ? "" : failure.toString());
            report.put("failureStack", failure == null ? List.of() : List.of(failure.getStackTrace()).stream().map(StackTraceElement::toString).toList());
            Files.createDirectories(evidence);
            Path temp = evidence.resolve("result.json.tmp");
            Files.writeString(temp, new GsonBuilder().setPrettyPrinting().create().toJson(report));
            Files.move(temp, evidence.resolve("result.json"), StandardCopyOption.REPLACE_EXISTING);
        } catch (Throwable reportingFailure) {
            reportingFailure.printStackTrace();
        } finally {
            server.halt(false);
        }
    }

    private void verify(MinecraftServer server) {
        var level = server.overworld();
        var marker = new BlockPos(3, -60, 3);
        UUID colony = UUID.nameUUIDFromBytes(runId.getBytes(StandardCharsets.UTF_8));
        UUID npcId = UUID.nameUUIDFromBytes((runId + "/npc").getBytes(StandardCharsets.UTF_8));
        level.getChunkAt(marker);
        var colonies = ColonySavedData.getOrCreate(level);
        var bank = ColonyItemBank.get(level);
        var log = ItemKey.of("minecraft:oak_log", null);
        observed.put("colonyId", colony.toString());
        if (mode.equals("create")) {
            check("fresh bank has no starter grant", bank.countElement(colony, ElementType.WOOD) == 0, bank.countElement(colony, ElementType.WOOD));
            colonies.addColony(colony, marker);
            colonies.setTouristSpawningEnabled(colony, false);
            bank.addElement(colony, ElementType.WOOD, 60);
            check("bank consumes 56 wood", bank.consumeElement(colony, ElementType.WOOD, 56), bank.countElement(colony, ElementType.WOOD));
            check("bank inserts 7 logs", bank.tryAdd(colony, log, 7), bank.count(colony, log));
            level.setBlockAndUpdate(marker, Wandscape.BUILDING_SCANNER.get().defaultBlockState());
            var npc = Wandscape.WANDSCAPE_NPC.get().create(level, EntitySpawnReason.COMMAND);
            check("NPC created", npc != null, String.valueOf(npc));
            npc.setUUID(npcId);
            npc.setNoAi(true);
            npc.setPos(0.5, -60, 3.5);
            check("NPC enters actual level", level.addFreshEntity(npc), npcId.toString());
        }
        check("colony origin readback", marker.equals(colonies.getOrigin(colony)), String.valueOf(colonies.getOrigin(colony)));
        check("bank wood readback", bank.countElement(colony, ElementType.WOOD) == 4, bank.countElement(colony, ElementType.WOOD));
        check("bank log readback", bank.count(colony, log) == 7, bank.count(colony, log));
        check("scanner block readback", level.getBlockState(marker).is(Wandscape.BUILDING_SCANNER.get()), level.getBlockState(marker).toString());
        check("scanner block entity readback", level.getBlockEntity(marker) != null, String.valueOf(level.getBlockEntity(marker)));
        check("NPC persisted in actual world", level.getEntity(npcId) != null, String.valueOf(level.getEntity(npcId)));
        check("tourist toggle readback", !colonies.isTouristSpawningEnabled(colony), colonies.isTouristSpawningEnabled(colony));
        check("elements do not consume item capacity", bank.usedItems(colony) == 7, bank.usedItems(colony));
        check("warehouse capacity remains sufficient", ColonyItemBank.capacityFor(colony) >= 7, ColonyItemBank.capacityFor(colony));
        for (String recipe : List.of("guide_book", "building_scanner")) {
            var id = ResourceKey.create(Registries.RECIPE, Identifier.fromNamespaceAndPath("wandscape", recipe));
            var actual = server.getRecipeManager().byKey(id);
            check("loaded recipe " + recipe, actual.isPresent(), actual.map(holder -> holder.id().identifier().toString()).orElse("missing"));
        }
        var advancement = server.getAdvancements().get(Identifier.fromNamespaceAndPath("wandscape", "full_house"));
        check("loaded advancement full_house with display", advancement != null && advancement.value().display().isPresent(), String.valueOf(advancement));
    }

    private void check(String name, boolean passed, Object actual) {
        // Map.of rejects null values; "off roster" and similar nulls are legitimate observables.
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", name);
        entry.put("passed", passed);
        entry.put("actual", actual == null ? "null" : actual);
        assertions.add(entry);
        if (!passed) throw new AssertionError(name + ": actual=" + actual);
    }
}
