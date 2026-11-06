package com.wsteam.wandscape.smoke;

import com.google.gson.GsonBuilder;
import com.mojang.blaze3d.platform.NativeImage;
import com.wsteam.wandscape.Wandscape;
import com.wsteam.wandscape.content.building.data.BuildingConfig;
import com.wsteam.wandscape.content.building.internal.BuildingConfigLoader;
import com.wsteam.wandscape.content.building.preview.BuildingPreviewGifCache;
import com.wsteam.wandscape.content.building.preview.BuildingPreviewRenderer;
import com.wsteam.wandscape.content.colony.ColonySavedData;
import com.wsteam.wandscape.content.element.data.ElementType;
import com.wsteam.wandscape.content.warehouse.ColonyItemBank;
import com.wsteam.wandscape.foundation.util.ItemKey;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;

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
import java.util.concurrent.CompletableFuture;

/** An opt-in client mod. Results contain observed state, not a success-shaped log line. */
@Mod(value = "wandscape_smoke", dist = Dist.CLIENT)
public final class SmokeClient {
    private final String runId = System.getProperty("wandscape.smoke.runId");
    private final String mode = System.getProperty("wandscape.smoke.mode");
    private final Path evidence = Path.of(System.getProperty("wandscape.smoke.evidence"));
    private final UUID colony = UUID.nameUUIDFromBytes(runId.getBytes(StandardCharsets.UTF_8));
    private final BlockPos marker = new BlockPos(3, -60, 3);
    private final long start = System.nanoTime();
    private final List<Map<String, Object>> assertions = new ArrayList<>();
    private final Map<String, Object> observed = new LinkedHashMap<>();
    private String state = "title";
    private int ticks;
    private int phaseTicks;
    private CompletableFuture<Void> worldWork;
    private BuildingConfig building;
    private String capture;
    private boolean done;

    public SmokeClient() {
        if (runId == null || !List.of("negative", "create", "reload").contains(mode)) {
            throw new IllegalArgumentException("Explicit smoke run ID and mode required");
        }
        NeoForge.EVENT_BUS.addListener(this::tick);
        NeoForge.EVENT_BUS.addListener(this::frame);
    }

    private void tick(ClientTickEvent.Post event) {
        if (done) return;
        try {
            Minecraft mc = Minecraft.getInstance();
            ticks++;
            phaseTicks++;
            if (System.nanoTime() - start > 240_000_000_000L) throw new AssertionError("Client state timeout: " + state);
            if (state.equals("title") && ticks > 10 && mc.screen instanceof TitleScreen && mc.getOverlay() == null) {
                observed.put("titleScreen", mc.screen.getClass().getName());
                observed.put("gpu", com.mojang.blaze3d.systems.RenderSystem.getDevice().getRenderer());
                if (mode.equals("negative")) {
                    state = "capturing";
                    capture = "negative-title";
                } else {
                    state = "world-loading";
                    if (mode.equals("reload")) {
                        mc.createWorldOpenFlows().openWorld("fixture", () -> finish(new AssertionError("World open canceled")));
                    } else {
                        mc.createWorldOpenFlows().createFreshLevel("fixture",
                                new LevelSettings("Wandscape smoke " + runId, GameType.CREATIVE,
                                        new LevelSettings.DifficultySettings(Difficulty.PEACEFUL, false, false),
                                        true, WorldDataConfiguration.DEFAULT),
                                new WorldOptions(2612L, false, false), WorldPresets::createFlatWorldDimensions, mc.screen);
                    }
                }
            } else if (state.equals("world-loading") && mc.level != null && mc.player != null && mc.getSingleplayerServer() != null) {
                state = "world-check";
                worldWork = CompletableFuture.runAsync(this::checkWorld, mc.getSingleplayerServer()::execute);
            } else if (state.equals("world-check") && worldWork.isDone()) {
                worldWork.join();
                state = "world-render";
                phaseTicks = 0;
            } else if (state.equals("world-render") && phaseTicks > 60) {
                check("client scanner synchronization", mc.level.getBlockState(marker).is(Wandscape.BUILDING_SCANNER.get()), mc.level.getBlockState(marker).toString());
                state = "capturing";
                capture = "world";
            } else if (state.equals("preview") && phaseTicks > 60 && BuildingPreviewGifCache.getFrameLocation(building) != null) {
                state = "capturing";
                capture = "preview";
            }
        } catch (Throwable failure) {
            finish(failure);
        }
    }

    private void checkWorld() {
        var server = Minecraft.getInstance().getSingleplayerServer();
        ServerLevel level = server.overworld();
        var colonies = ColonySavedData.getOrCreate(level);
        var bank = ColonyItemBank.get(level);
        var log = ItemKey.of("minecraft:oak_log", null);
        var player = server.getPlayerList().getPlayers().getFirst();
        observed.put("serverThread", Thread.currentThread().getName());
        observed.put("worldGameTime", level.getGameTime());
        observed.put("colonyId", colony.toString());
        if (mode.equals("create")) {
            check("fresh bank has no starter grant", bank.countElement(colony, ElementType.WOOD) == 0, bank.countElement(colony, ElementType.WOOD));
            colonies.addColony(colony, marker, player.getUUID());
            colonies.setTouristSpawningEnabled(colony, false);
            bank.addElement(colony, ElementType.WOOD, 60);
            check("bank consumes 56 wood", bank.consumeElement(colony, ElementType.WOOD, 56), bank.countElement(colony, ElementType.WOOD));
            check("bank inserts 7 logs", bank.tryAdd(colony, log, 7), bank.count(colony, log));
            level.setBlockAndUpdate(marker, Wandscape.BUILDING_SCANNER.get().defaultBlockState());
            var npc = Wandscape.WANDSCAPE_NPC.get().create(level, EntitySpawnReason.COMMAND);
            check("NPC created", npc != null, String.valueOf(npc));
            npc.setNoAi(true);
            npc.setPos(0.5, -60, 3.5);
            check("NPC enters actual level", level.addFreshEntity(npc), npc.getUUID().toString());
            player.teleportTo(level, 0.5, -60, 8.5, java.util.Set.of(), 180, 5, false);
        }
        check("colony origin readback", marker.equals(colonies.getOrigin(colony)), String.valueOf(colonies.getOrigin(colony)));
        check("bank wood readback", bank.countElement(colony, ElementType.WOOD) == 4, bank.countElement(colony, ElementType.WOOD));
        check("bank log readback", bank.count(colony, log) == 7, bank.count(colony, log));
        check("scanner block entity readback", level.getBlockEntity(marker) != null, String.valueOf(level.getBlockEntity(marker)));
        observed.put("itemCapacity", ColonyItemBank.capacityFor(colony));
        observed.put("usedItemCapacity", bank.usedItems(colony));
        check("elements do not consume item capacity", bank.usedItems(colony) == 7, bank.usedItems(colony));
        server.saveEverything(true, true, true);
    }

    private void frame(RenderFrameEvent.Post event) {
        if (done || capture == null) return;
        String name = capture;
        capture = null;
        try {
            Screenshot.takeScreenshot(Minecraft.getInstance().getMainRenderTarget(), image -> {
                try (image) {
                    Files.createDirectories(evidence);
                    image.writeToFile(evidence.resolve(name + ".png"));
                    observed.put(name + "Pixels", Map.of("width", image.getWidth(), "height", image.getHeight()));
                    if (name.equals("negative-title")) {
                        check("intentional negative control", false, "The client reached a rendered title screen");
                    } else if (name.equals("world")) {
                        check("world framebuffer has color variation", distinctPixels(image) > 32, distinctPixels(image));
                        building = BuildingConfigLoader.getInstance().get("warehouse1");
                        if (building == null) building = BuildingConfigLoader.getInstance().getAll().values().stream().filter(c -> !c.pattern().isEmpty()).findFirst().orElseThrow();
                        observed.put("previewBuilding", building.id());
                        BuildingPreviewGifCache.configure(128, 3);
                        BuildingPreviewGifCache.request(building);
                        Minecraft.getInstance().setScreen(new PreviewScreen());
                        state = "preview";
                        phaseTicks = 0;
                    } else {
                        var mc = Minecraft.getInstance();
                        double sx = image.getWidth() / (double) mc.getWindow().getGuiScaledWidth();
                        double sy = image.getHeight() / (double) mc.getWindow().getGuiScaledHeight();
                        int size = Math.min(160, mc.getWindow().getGuiScaledWidth() / 2 - 30);
                        PixelStats pip = previewPixels(image, 20, 60, size, sx, sy);
                        PixelStats gif = previewPixels(image, mc.getWindow().getGuiScaledWidth() / 2 + 10, 60, size, sx, sy);
                        check("PIP preview contains textured pixels", pip.changed > 100 && pip.colors > 16, pip.toString());
                        check("cached preview contains textured pixels", gif.changed > 100 && gif.colors > 16, gif.toString());
                        observed.put("previewFrame", BuildingPreviewGifCache.getFrameLocation(building).toString());
                        finish(null);
                    }
                } catch (Throwable failure) {
                    finish(failure);
                }
            });
        } catch (Throwable failure) {
            finish(failure);
        }
    }

    private static int distinctPixels(NativeImage image) {
        java.util.HashSet<Integer> colors = new java.util.HashSet<>();
        for (int y = 0; y < image.getHeight(); y += 8) for (int x = 0; x < image.getWidth(); x += 8) colors.add(image.getPixel(x, y));
        return colors.size();
    }

    private record PixelStats(int changed, int colors) {}

    private static PixelStats previewPixels(NativeImage image, int x, int y, int size, double sx, double sy) {
        int changed = 0;
        int background = image.getPixel(4, 4) & 0xffffff;
        java.util.HashSet<Integer> colors = new java.util.HashSet<>();
        for (int py = (int) (y * sy); py < (int) ((y + size) * sy); py++) {
            for (int px = (int) (x * sx); px < (int) ((x + size) * sx); px++) {
                int color = image.getPixel(px, py) & 0xffffff;
                if (color != background) changed++;
                colors.add(color);
            }
        }
        return new PixelStats(changed, colors.size());
    }

    private void check(String name, boolean passed, Object actual) {
        assertions.add(Map.of("name", name, "passed", passed, "actual", actual));
        if (!passed) throw new AssertionError(name + ": actual=" + actual);
    }

    private void finish(Throwable failure) {
        if (done) return;
        done = true;
        Minecraft mc = Minecraft.getInstance();
        // 不在此处 mc.disconnect()：26.1 的 disconnect 会自旋 renderFrame 等待内置服退出，
        // 而截图回调本身运行在 renderFrame→executePendingTasks 内，重入导致缓冲二次映射报
        // GL 1282（证据 20261028T151338Z）。世界拆除交给 mc.stop() 后主循环退出的 destroy()
        // ——其内部 level.disconnect + disconnectWithProgressScreen 在正常上下文执行。
        try {
            Map<String, Object> report = new LinkedHashMap<>();
            report.put("schema", 1);
            report.put("runId", runId);
            report.put("mode", mode);
            report.put("sourceRevision", System.getProperty("wandscape.smoke.source"));
            report.put("completedAt", Instant.now().toString());
            report.put("status", failure == null ? "PASS" : "FAIL");
            report.put("scope", mode.equals("negative") ? "rendered-title-negative-control" : "integrated-world-bank-persistence-and-preview-gpu");
            report.put("state", state);
            report.put("ticks", ticks);
            report.put("observed", observed);
            report.put("assertions", assertions);
            report.put("failure", failure == null ? "" : failure.toString());
            Files.createDirectories(evidence);
            Path temp = evidence.resolve("result.json.tmp");
            Files.writeString(temp, new GsonBuilder().setPrettyPrinting().create().toJson(report));
            Files.move(temp, evidence.resolve("result.json"), StandardCopyOption.REPLACE_EXISTING);
        } catch (Throwable reportingFailure) {
            reportingFailure.printStackTrace();
        } finally {
            mc.stop();
        }
    }

    private final class PreviewScreen extends Screen {
        PreviewScreen() { super(Component.literal("Wandscape GPU verification")); }
        @Override public boolean isPauseScreen() { return false; }
        @Override public void extractBackground(GuiGraphicsExtractor g, int x, int y, float delta) {}
        @Override public void extractRenderState(GuiGraphicsExtractor g, int x, int y, float delta) {
            g.fill(0, 0, width, height, 0xff18242c);
            g.text(font, "PIP block models", 20, 40, 0xffffffff);
            g.text(font, "GPU baked preview", width / 2 + 10, 40, 0xffffffff);
            int size = Math.min(160, width / 2 - 30);
            BuildingPreviewRenderer.renderPreviewBlocks(g, building, 20, 60, size, size);
            BuildingPreviewGifCache.drawFrame(g, building, width / 2 + 10, 60, size, size);
            List<ItemStack> items = List.of(new ItemStack(Wandscape.WAND.get()), new ItemStack(Wandscape.OMNI_SCEPTER.get()),
                    new ItemStack(Wandscape.MAGIC_COMPASS.get()), new ItemStack(Wandscape.BUILDING_SCANNER_ITEM.get()));
            for (int i = 0; i < items.size(); i++) g.item(items.get(i), 20 + i * 28, size + 80);
            g.text(font, "Run " + runId + " / " + mode, 20, height - 20, 0xffffffff);
        }
    }
}
