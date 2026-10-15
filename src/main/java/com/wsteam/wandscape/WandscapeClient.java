package com.wsteam.wandscape;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import com.wsteam.wandscape.content.warehouse.transport.TransportItemEntityRenderer;

import com.mojang.blaze3d.platform.InputConstants;
import com.wsteam.wandscape.content.building.client.*;
import com.wsteam.wandscape.content.building.network.*;
import com.wsteam.wandscape.foundation.networking.ClientPayloadDispatcher;
import com.wsteam.wandscape.foundation.networking.Net;
import com.wsteam.wandscape.foundation.registry.dataconfig.internal.DatapackDataSyncChunkPacket;
import com.wsteam.wandscape.foundation.registry.dataconfig.internal.DatapackDataSyncReceiver;
import com.wsteam.wandscape.content.building.scanner.client.ScannerRenderer;
import com.wsteam.wandscape.content.building.projection.client.*;
import com.wsteam.wandscape.content.building.projection.network.BuildingDebugResponsePacket;
import com.wsteam.wandscape.content.building.projection.network.ProjectionEnterResponsePacket;
import com.wsteam.wandscape.content.building.scanner.client.gizmo.ScannerGizmoController;
import com.wsteam.wandscape.content.building.scanner.client.gizmo.ScannerGizmoOverlay;
import com.wsteam.wandscape.content.building.scanner.client.gizmo.ScannerGizmoRenderer;
import com.wsteam.wandscape.content.items.compass.client.CompassTargetClientCache;
import com.wsteam.wandscape.content.items.guidebook.network.GuideBookOpenPacket;
import com.wsteam.wandscape.content.items.magic.wand.item.WandItem;
import com.wsteam.wandscape.content.items.scepter.OmniScepterItem;
import com.wsteam.wandscape.content.road.client.SplineEditorController;
import com.wsteam.wandscape.content.road.client.SplineEditorRenderer;
import com.wsteam.wandscape.content.road.client.studio.RoadStudioOverlay;
import com.wsteam.wandscape.content.tourist.network.TouristBubblePacket;
import com.wsteam.wandscape.content.colony.sound.ColonyAmbientSystem;
import com.wsteam.wandscape.content.magic.client.MagicBeamEntityRenderer;
import com.wsteam.wandscape.content.magic.client.MagicCircleDotParticle;
import com.wsteam.wandscape.content.magic.client.MagicCircleEmitter;
import com.wsteam.wandscape.content.magic.client.WorldResponseScreen;
import com.wsteam.wandscape.content.magic.network.WorldResponseOpenPacket;
import com.wsteam.wandscape.content.npc.client.*;
import com.wsteam.wandscape.content.npc.network.NpcDataPacket;
import com.wsteam.wandscape.content.colony.overview.client.OverviewFlightController;
import com.wsteam.wandscape.content.colony.overview.client.OverviewRenderer;
import com.wsteam.wandscape.content.production.client.CraftingStationScreen;
import com.wsteam.wandscape.content.production.client.MagicStationScreen;
import com.wsteam.wandscape.content.production.client.RecipeBookScreen;
import com.wsteam.wandscape.content.production.client.WorkstationScreen;
import com.wsteam.wandscape.content.production.network.CraftingStationPacket;
import com.wsteam.wandscape.content.production.network.MagicStationPacket;
import com.wsteam.wandscape.content.production.network.RecipeBookDataPacket;
import com.wsteam.wandscape.content.production.network.WorkstationDataPacket;
import com.wsteam.wandscape.content.building.projection.client.ProjectionFlightController;
import com.wsteam.wandscape.content.road.client.RoadConstructionGhost;
import com.wsteam.wandscape.content.road.client.RoadPlacementController;
import com.wsteam.wandscape.content.road.client.RoadPlacementRenderer;
import com.wsteam.wandscape.content.building.render.BuildingGhostRenderer;
import com.wsteam.wandscape.content.building.render.BuildingGhostVboCache;
import com.wsteam.wandscape.content.building.preview.BuildingPreviewRenderer;
import com.wsteam.wandscape.foundation.log.Log;
import com.wsteam.wandscape.content.building.network.BuildingAreaSyncPacket;
import com.wsteam.wandscape.foundation.ui.panel.WandscapePanelController;
import com.wsteam.wandscape.foundation.ui.panel.WandscapePanelOverlay;
import com.wsteam.wandscape.foundation.ui.panel.WandscapePanelState;
import com.wsteam.wandscape.content.building.preview.BuildingPreviewGifCache;
import com.wsteam.wandscape.content.tourist.client.TouristDebugRenderer;
import com.wsteam.wandscape.content.tourist.client.TouristRenderer;
import com.wsteam.wandscape.content.tourist.client.TouristScreen;
import com.wsteam.wandscape.content.tourist.network.TouristDataPacket;
import com.wsteam.wandscape.content.colony.exploration.client.ExplorationHudOverlay;
import com.wsteam.wandscape.content.colony.exploration.network.ExplorationRewardPacket;
import com.wsteam.wandscape.content.warehouse.client.WarehouseScreen;
import com.wsteam.wandscape.content.warehouse.network.WarehouseDataPacket;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import com.mojang.serialization.MapCodec;
import net.minecraft.client.color.item.ItemTintSource;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.item.properties.numeric.CompassAngle;
import net.minecraft.client.renderer.item.properties.numeric.CompassAngleState;
import net.minecraft.client.renderer.item.properties.numeric.RangeSelectItemModelProperty;
import net.minecraft.world.entity.ItemOwner;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.LodestoneTracker;
import com.wsteam.wandscape.content.items.scepter.ScepterItem;
import net.minecraft.core.component.DataComponents;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.PreparableReloadListener;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.*;
import net.neoforged.neoforge.common.NeoForge;
import org.lwjgl.glfw.GLFW;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

public class WandscapeClient {

    private static final KeyMapping.Category KEY_CATEGORY = new KeyMapping.Category(
            Identifier.fromNamespaceAndPath(Wandscape.MODID, "wandscape"));

    public static final KeyMapping PROJECTION_TOGGLE = new KeyMapping(
            "key.wandscape.projection",
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_V,
            KEY_CATEGORY
    );


    public static final KeyMapping TUTORIAL_FOLD_TOGGLE = new KeyMapping(
            "key.wandscape.guide_fold",
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_TAB,
            KEY_CATEGORY
    );


    public static final KeyMapping RAISE_CURSOR = new KeyMapping(
            "key.wandscape.raise_cursor",
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_C,
            KEY_CATEGORY
    );


    public static final KeyMapping GUIDEBOOK_TOGGLE = new KeyMapping(
            "key.wandscape.guide",
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_H,
            KEY_CATEGORY
    );

    public static final KeyMapping PANEL_AREAS_TOGGLE = new KeyMapping(
            "key.wandscape.building_areas",
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_B,
            KEY_CATEGORY
    );

    public static final KeyMapping PANEL_HIDE_TOGGLE = new KeyMapping(
            "key.wandscape.panel_hide",
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_F4,
            KEY_CATEGORY
    );

    public static final KeyMapping WAREHOUSE_TERMINAL_KEY = new KeyMapping(
            "key.wandscape.warehouse_terminal",
            InputConstants.Type.KEYSYM,
            InputConstants.UNKNOWN.getValue(),
            KEY_CATEGORY
    );

    public static void init(net.neoforged.bus.api.IEventBus modEventBus) {
        modEventBus.register(WandscapeClient.class);
        // 不注册 IConfigScreenFactory：模组列表的自动配置屏入口已裁掉。
        // 配置只有两个落点——config/*.toml，或游戏内设置中心（V 面板 → 设置）。
        NeoForge.EVENT_BUS.addListener(ClientTickEvent.Post.class, WandscapeClient::onClientTick);
        NeoForge.EVENT_BUS.addListener(ClientPlayerNetworkEvent.LoggingIn.class, WandscapeClient::onPlayerLoggingIn);
        NeoForge.EVENT_BUS.addListener(ClientPlayerNetworkEvent.LoggingOut.class, WandscapeClient::onPlayerLoggingOut);
        NeoForge.EVENT_BUS.addListener(ClientTickEvent.Post.class, e -> MagicCircleEmitter.tick());
        RoadPlacementController.register();
        RoadPlacementRenderer.register();
        RoadConstructionGhost.register();
        ProjectionRenderer.register();
        ProjectionFlightController.register();
        BuildingDebugController.register();
        TouristDebugRenderer.register();
        BuildingAreaRenderer.register();
        ConstructionGhostRenderer.register();

        // Wandscape Panel
        WandscapePanelController.register();
        // Register the preview bake pump BEFORE the panel overlay so blits see fresh frames
        com.wsteam.wandscape.content.building.preview.BuildingPreviewGifCache.register();
        WandscapePanelOverlay.register();
        com.wsteam.wandscape.foundation.ui.util.WandscapeHighlightRenderer.register();

        // Replay mod compat: don't open UI screens during ReplayMod/ReforgedPlay playback
        com.wsteam.wandscape.foundation.ui.ReplayScreenGuard.register();

        // NPC UI navigation: prevent cursor centering and screen flicker on menu transitions
        com.wsteam.wandscape.content.npc.client.NpcScreenNavigator.register();

        // Overview mode
        OverviewFlightController.register();
        OverviewRenderer.register();

        // Spline Road Editor (Native visual editor + world interaction)
        SplineEditorController.register();
        SplineEditorRenderer.register();
        RoadStudioOverlay.register();

        // Building Scanner 3D Gizmo Visual Adjuster
        ScannerGizmoController.register();
        ScannerGizmoRenderer.register();
        ScannerGizmoOverlay.register();

        // Exploration chest reward HUD overlay
        ExplorationHudOverlay.register();

        // Patchouli guidebook image preview lightbox
        com.wsteam.wandscape.compat.patchouli.PatchouliCompat.initClient();
    }

    @SubscribeEvent
    static void onRegisterMenuScreens(RegisterMenuScreensEvent event) {
        event.register(Wandscape.WAREHOUSE_MENU.get(), WarehouseScreen::new);
        event.register(Wandscape.NPC_MENU.get(), NpcScreen::new);
        event.register(Wandscape.NPC_STRATEGY_MENU.get(), NpcStrategyScreen::new);
        event.register(Wandscape.NPC_INVENTORY_MENU.get(), NpcInventoryScreen::new);
        // Curios 兼容：法师饰品栏（仅 Curios 加载时在实现类内注册，避免无 Curios 时缺类崩溃）
        com.wsteam.wandscape.compat.curios.CuriosCompat.registerNpcMenuScreens(event);
    }

    @SubscribeEvent
    static void onClientSetup(FMLClientSetupEvent event) {
        // Building preview bake resolution from config (one static 3/4-view image per building)
        int res = ClientConfig.SPEC.isLoaded() ? ClientConfig.PREVIEW_RESOLUTION.get() : 256;
        BuildingPreviewGifCache.configure(res, ClientConfig.SPEC.isLoaded() ? ClientConfig.PREVIEW_FPS.get() : 12);
        // Wire server→client packet handlers — open MedievalScreen directly.
        ClientPayloadDispatcher.bind(ExplorationRewardPacket.TYPE, ExplorationHudOverlay::showReward);
        // 《世界应答》回应轮盘：服务端决定何时开、列出当下允许的回应；客户端只负责画与选
        ClientPayloadDispatcher.bind(WorldResponseOpenPacket.TYPE, packet ->
                Minecraft.getInstance().execute(() -> WorldResponseScreen.open(packet.responseIds())));
        ClientPayloadDispatcher.bind(WarehouseDataPacket.TYPE, packet -> {
            // The warehouse screen opens through the vanilla menu flow (openMenu +
            // RegisterMenuScreensEvent); the data packet only refreshes an open screen.
            if (Minecraft.getInstance().screen instanceof WarehouseScreen ws) {
                ws.updateItems(packet);
            }
        });
        ClientPayloadDispatcher.bind(WorkstationDataPacket.TYPE, packet -> {
            var screen = Minecraft.getInstance().screen;
            if (screen instanceof WorkstationScreen ws) {
                ws.updateData(packet);
            } else {
                var ws = new WorkstationScreen();
                ws.updateData(packet);
                Minecraft.getInstance().setScreen(ws);
            }
        });
        ClientPayloadDispatcher.bind(RecipeBookDataPacket.TYPE, packet -> {
            var screen = Minecraft.getInstance().screen;
            if (screen instanceof RecipeBookScreen rbs && rbs.isMatchingColony(packet.colonyId())) {
                rbs.updateData(packet);
            } else {
                Minecraft.getInstance().setScreen(new RecipeBookScreen(packet));
            }
        });
        ClientPayloadDispatcher.bind(NodeDataPacket.TYPE, packet -> {
            var screen = Minecraft.getInstance().screen;
            if (screen instanceof NodeScreen ns) {
                ns.updateData(packet);
            } else {
                var ns = new NodeScreen();
                ns.updateData(packet);
                Minecraft.getInstance().setScreen(ns);
            }
        });
        ClientPayloadDispatcher.bind(ConstructionSiteDataPacket.TYPE, packet -> {
            var screen = Minecraft.getInstance().screen;
            if (screen instanceof ConstructionSiteScreen cs && cs.matches(packet.buildingId())) {
                cs.updateData(packet);
            } else {
                Minecraft.getInstance().setScreen(new ConstructionSiteScreen(packet));
            }
        });
        ClientPayloadDispatcher.bind(TaskQueueDataPacket.TYPE, packet -> {
            var screen = Minecraft.getInstance().screen;
            if (screen instanceof WorkstationScreen ws) {
                ws.updateQueueData(packet);
            } else if (screen instanceof CraftingStationScreen cs) {
                cs.updateQueueData(packet);
            } else if (screen instanceof MagicStationScreen ms) {
                ms.updateQueueData(packet);
            } else if (screen instanceof NodeScreen ns) {
                ns.updateQueueData(packet);
            }
        });
        ClientPayloadDispatcher.bind(CraftingStationPacket.TYPE, packet -> {
            var screen = Minecraft.getInstance().screen;
            if (screen instanceof CraftingStationScreen cs) {
                cs.updateData(packet);
            } else {
                var cs = new CraftingStationScreen();
                cs.updateData(packet);
                Minecraft.getInstance().setScreen(cs);
            }
        });
        ClientPayloadDispatcher.bind(MagicStationPacket.TYPE, packet -> {
            var screen = Minecraft.getInstance().screen;
            if (screen instanceof MagicStationScreen ms) {
                ms.updateData(packet);
            } else {
                var ms = new MagicStationScreen();
                ms.updateData(packet);
                Minecraft.getInstance().setScreen(ms);
            }
        });
        ClientPayloadDispatcher.bind(TavernOpenPacket.TYPE, packet -> {
            var mc = Minecraft.getInstance();
            if (mc.screen instanceof TavernScreen existing) {
                existing.updateData(packet.recruitCount(), packet.mageResumes());
            } else {
                mc.setScreen(new TavernScreen(packet.buildingPos(), packet.colonyId(),
                        packet.recruitCount(), packet.mageResumes(), packet.creator()));
            }
        });
        ClientPayloadDispatcher.bind(MageHutDataPacket.TYPE, packet -> {
            var mc = Minecraft.getInstance();
            if (mc.screen instanceof MageHutScreen existing) {
                existing.apply(packet);
            } else {
                mc.setScreen(new MageHutScreen(packet));
            }
        });
        ClientPayloadDispatcher.bind(HotelOpenPacket.TYPE, packet -> {
            Minecraft.getInstance().setScreen(new HotelScreen(
                    packet.buildingPos(), packet.colonyId(), packet.buildingId(), packet.creator(),
                    packet.maxOccupancy(), packet.currentOccupancy(),
                    packet.guestNames()));
        });
        ClientPayloadDispatcher.bind(AltarOpenPacket.TYPE, packet -> {
            Minecraft.getInstance().setScreen(new AltarScreen(
                    packet.buildingPos(), packet.colonyId(), packet.buildingId(), packet.creator(),
                    packet.spells()));
        });
        ClientPayloadDispatcher.bind(BuildingInfoPacket.TYPE, packet ->
                Minecraft.getInstance().setScreen(new BuildingInfoScreen(packet)));
        ClientPayloadDispatcher.bind(NpcDataPacket.TYPE, packet -> {
            var mc = Minecraft.getInstance();
            // 装备/策略屏通过 openMenu 打开（RegisterMenuScreensEvent）；数据包仅刷新已开屏幕。
            if (mc.screen instanceof NpcStrategyScreen strategyScreen) {
                strategyScreen.apply(packet);
            } else if (mc.screen instanceof NpcScreen existing) {
                existing.apply(packet);
            }
        });
        ClientPayloadDispatcher.bind(TouristDataPacket.TYPE, packet -> {
            var mc = Minecraft.getInstance();
            if (mc.screen instanceof TouristScreen existing) {
                existing.apply(packet);
            } else {
                mc.setScreen(new TouristScreen(packet));
            }
        });
        ClientPayloadDispatcher.bind(com.wsteam.wandscape.content.colony.network.ColonyAmbientPacket.TYPE, packet ->
                ColonyAmbientSystem.setState(packet.playing(), packet.day()));
        ClientPayloadDispatcher.bind(ShopOpenPacket.TYPE, packet -> {
            var mc = Minecraft.getInstance();
            if (mc.screen instanceof ShopScreen existing) {
                existing.updateFrom(packet.stock(), packet.maxStocks(), packet.lockedGoods());
            } else if (mc.screen == null) {
                mc.setScreen(new ShopScreen(packet.buildingPos(), packet.colonyId(),
                        packet.buildingId(), packet.creator(), packet.stock(), packet.maxStocks(),
                        packet.lockedGoods()));
            }
        });

        // Town hall screen
        ClientPayloadDispatcher.bind(TownHallOpenPacket.TYPE, packet -> {
            net.minecraft.client.Minecraft.getInstance().setScreen(
                    new TownHallScreen(
                            packet.buildingPos(), packet.colonyId(),
                            packet.colonyName(), packet.level(), packet.experience(),
                            packet.expToNext(), packet.founderName(), packet.canUseWarehouse(),
                            packet.creator(),
                            packet.aliveNpcCount(), packet.deadNpcCount(),
                            packet.reviveCooldownSeconds()));
        });

        // Bootstrap-revive state push: refresh the already-open town hall panel's button.
        // Ignored unless the matching colony's panel is currently on screen.
        ClientPayloadDispatcher.bind(com.wsteam.wandscape.content.building.network.TownHallReviveStatePacket.TYPE, packet -> {
            if (Minecraft.getInstance().screen
                    instanceof com.wsteam.wandscape.content.building.client.TownHallScreen townHall
                    && packet.colonyId().equals(townHall.colonyId())) {
                townHall.applyReviveState(packet.aliveNpcCount(), packet.deadNpcCount(),
                        packet.cooldownSeconds());
            }
        });

        // Colony create prompt: town hall right-clicked but no colony exists
        ClientPayloadDispatcher.bind(com.wsteam.wandscape.content.colony.network.ColonyCreatePromptPacket.TYPE, packet -> {
            net.minecraft.client.Minecraft.getInstance().setScreen(
                    new TownHallCreateScreen(packet.townHallAnchor(), packet.creator()));
        });

        // Guide book: right-click opens the manual landing page (Patchouli if present, else the reader)
        ClientPayloadDispatcher.bind(GuideBookOpenPacket.TYPE, packet -> {
            com.wsteam.wandscape.foundation.ui.guidebook.GuideFacade.open(packet.docPath());
        });

        // Guide progress seed — apply saved tutorial step/dismissal on panel open
        ClientPayloadDispatcher.bind(com.wsteam.wandscape.content.tutorial.network.TutorialProgressSyncPacket.TYPE, packet ->
                com.wsteam.wandscape.foundation.ui.tutorial.TutorialSession.applySync(
                        packet.stepIndex(), packet.dismissed()));

        ClientPayloadDispatcher.bind(com.wsteam.wandscape.content.warehouse.transport.TransportStartPacket.TYPE, packet -> {
            var mc = Minecraft.getInstance();
            var level = mc.level;
            if (level == null) return;
            if (com.wsteam.wandscape.content.warehouse.transport.TransportItemEntity.getActiveCount() >= com.wsteam.wandscape.content.warehouse.transport.TransportItemEntity.MAX_ACTIVE_VISUALS) {
                return;
            }
            var player = mc.player;
            if (player != null && player.distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(packet.from())) > 9216.0) {
                return;
            }
            var stack = packet.itemKey().toStack(packet.count(), level.registryAccess());
            if (stack.isEmpty()) return;
            var center = net.minecraft.world.phys.Vec3.atCenterOf(packet.from());
            var entity = new com.wsteam.wandscape.content.warehouse.transport.TransportItemEntity(level, center.x, center.y + 0.5, center.z, stack);
            entity.setRoute(packet.route());
            entity.setId(com.wsteam.wandscape.content.warehouse.transport.TransportItemEntity.nextClientEntityId());
            entity.markCounted();
            level.addEntity(entity);
        });

        ClientPayloadDispatcher.bind(BuildingDebugResponsePacket.TYPE, packet -> {
            Minecraft.getInstance().execute(() -> {
                BuildingDebugClientState.setCachedData(packet);
                if (Minecraft.getInstance().screen instanceof com.wsteam.wandscape.foundation.ui.component.MedievalScreen ms) {
                    ms.setBuildingData(packet);
                } else if (Minecraft.getInstance().screen
                        instanceof com.wsteam.wandscape.content.warehouse.client.WarehouseScreen ws) {
                    // 仓库屏是容器屏，不继承 MedievalScreen，单独收这份建筑状态（仅从仓库
                    // 建筑本体打开时它才有 buildingId，其余入口会在 setBuildingData 里被忽略）。
                    ws.setBuildingData(packet);
                }
            });
        });

        // 建筑委派：服务端回执的候选法师列表 → 交给当前建筑屏（基类统一处理，任何可委派建筑复用）
        ClientPayloadDispatcher.bind(
                com.wsteam.wandscape.content.building.network.BuildingDelegateDataPacket.TYPE, packet -> {
                    Minecraft.getInstance().execute(() -> {
                        if (Minecraft.getInstance().screen
                                instanceof com.wsteam.wandscape.foundation.ui.component.MedievalScreen ms) {
                            ms.applyDelegateData(packet);
                        }
                    });
                });

        ClientPayloadDispatcher.bind(ProjectionEnterResponsePacket.TYPE, packet -> {
            var mc = Minecraft.getInstance();
            if (mc.player == null) return;
            if (packet.granted()) {
                ProjectionClientState.enterProjection(packet.bodyAnchor(), packet.buildingSlots(), packet.packages());
                com.wsteam.wandscape.foundation.ui.panel.WandscapePanelState.openBuildingBar();
            } else {
                ProjectionClientState.exitProjection();
                com.wsteam.wandscape.foundation.ui.panel.WandscapePanelState.closeBuildingBar();
                if (com.wsteam.wandscape.foundation.ui.panel.WandscapePanelState.isPanelOpen()) {
                    com.wsteam.wandscape.foundation.ui.panel.WandscapePanelState.setSubMode(com.wsteam.wandscape.foundation.ui.panel.WandscapePanelState.SubMode.NONE);
                    com.wsteam.wandscape.foundation.ui.panel.WandscapePanelState.closeBuildingBar();
                }
                mc.player.sendSystemMessage(Component.translatable("message.wandscape.projection.rejected"));
            }
        });

        ClientPayloadDispatcher.bind(com.wsteam.wandscape.content.magic.network.MagicCircleCastPacket.TYPE, packet -> {
            var mc = Minecraft.getInstance();
            if (mc.level instanceof net.minecraft.client.multiplayer.ClientLevel cl) {
                MagicCircleEmitter.add(cl, packet.effectId(), packet.pos(), packet.axis(), packet.circleId(), packet.casterUuid());
            }
        });

        ClientPayloadDispatcher.bind(com.wsteam.wandscape.foundation.networking.ParticleBurstPacket.TYPE, packet -> {
            var mc = Minecraft.getInstance();
            if (!(mc.level instanceof net.minecraft.client.multiplayer.ClientLevel cl)) return;
            var rand = cl.getRandom();
            for (int i = 0; i < packet.count(); i++) {
                double ox, oy, oz, vx, vy, vz;
                if (packet.vertical()) {
                    ox = (rand.nextDouble() - 0.5) * 0.6;
                    oy = rand.nextDouble() * 3.5;
                    oz = (rand.nextDouble() - 0.5) * 0.6;
                    vx = 0;
                    vy = 0.03 + rand.nextDouble() * 0.05;
                    vz = 0;
                } else {
                    double theta = rand.nextDouble() * Math.PI * 2;
                    double phi = Math.acos(2 * rand.nextDouble() - 1);
                    double sp = 0.1 + rand.nextDouble() * 0.3;
                    ox = (rand.nextDouble() - 0.5) * 0.4;
                    oy = (rand.nextDouble() - 0.5) * 0.4;
                    oz = (rand.nextDouble() - 0.5) * 0.4;
                    vx = Math.sin(phi) * Math.cos(theta) * sp;
                    vy = Math.cos(phi) * sp * 0.5 + 0.03;
                    vz = Math.sin(phi) * Math.sin(theta) * sp;
                }
                MagicCircleDotParticle.spawnMoving(cl, packet.pos().x + ox, packet.pos().y + oy, packet.pos().z + oz,
                        vx, vy, vz, packet.r(), packet.g(), packet.b(),
                        packet.size(), 0.9f, packet.lifetime());
            }
        });

        ClientPayloadDispatcher.bind(TouristBubblePacket.TYPE, packet -> {
            var mc = Minecraft.getInstance();
            if (mc.level == null) return;
            var e = mc.level.getEntity(packet.entityId());
            if (e == null) return;
            com.wsteam.wandscape.foundation.ui.bubble.TransientBubbleStore.trigger(
                    e.getUUID(), packet.iconId(), packet.count(), e.tickCount);
        });

        ClientPayloadDispatcher.bind(BuildingConfigSyncChunkPacket.TYPE, 
                BuildingConfigSyncReceiver::onChunk);

        ClientPayloadDispatcher.bind(DatapackDataSyncChunkPacket.TYPE, 
                DatapackDataSyncReceiver::onChunk);

        // Transient feedback: show on the open feedback-capable screen (MedievalScreen /
        // WarehouseScreen), else the action bar.
        ClientPayloadDispatcher.bind(com.wsteam.wandscape.foundation.networking.ScreenFeedbackPacket.TYPE, packet -> {
            var mc = Minecraft.getInstance();
            if (mc.screen instanceof com.wsteam.wandscape.foundation.ui.component.ScreenFeedbackHost host) {
                host.showFeedback(packet.message(),
                        packet.isError()
                                ? com.wsteam.wandscape.foundation.ui.theme.MedievalColors.DANGER_RED
                                : com.wsteam.wandscape.foundation.ui.theme.MedievalColors.ACCENT_GOLD);
            } else if (mc.player != null) {
                mc.player.sendOverlayMessage(packet.message());
            }
        });

        // 帕秋莉手册客户端初始化（原生代码绘制等）
        com.wsteam.wandscape.compat.patchouli.PatchouliCompat.initClient();

        Log.info("Wandscape", "Wandscape client setup complete");
    }

    @SubscribeEvent
    static void onRegisterKeyMappings(RegisterKeyMappingsEvent event) {
        event.registerCategory(KEY_CATEGORY);
        event.register(PROJECTION_TOGGLE);
        event.register(TUTORIAL_FOLD_TOGGLE);
        event.register(RAISE_CURSOR);
        event.register(GUIDEBOOK_TOGGLE);
        event.register(PANEL_AREAS_TOGGLE);
        event.register(PANEL_HIDE_TOGGLE);
        event.register(WAREHOUSE_TERMINAL_KEY);
    }

    private static void onClientTick(ClientTickEvent.Post event) {
        ColonyAmbientSystem.tick();

        Minecraft mc = Minecraft.getInstance();
        // 保险：管理面板仅支持主世界。若面板在主世界打开后进入下界/末地等维度，
        // 立即回收面板，避免俯瞰相机等 UI 状态在非主世界继续运行。
        if (WandscapePanelState.isPanelOpen() && !WandscapePanelState.isInSupportedWorld()) {
            WandscapePanelState.closePanel();
        }

        // F4: 专用「隐藏/显示面板」键——切换面板可见性。可见→隐藏；隐藏（含被 F1 隐藏）→显示。
        // 隐藏后面板不渲染、输入穿透；F1 隐藏全部 GUI 时面板同样隐藏（见 isPanelHidden）。
        while (PANEL_HIDE_TOGGLE.consumeClick()) {
            if (WandscapePanelState.isPanelOpen()) {
                WandscapePanelState.setPanelHidden(!WandscapePanelState.isPanelHidden());
            }
        }

        // When the building search box is focused, letter keys must type into it,
        // not trigger panel hotkeys — so swallow V/C/H clicks while it's focused.
        boolean searchFocused = WandscapePanelState.isBuildingBarSearchFocused();
        while (PROJECTION_TOGGLE.consumeClick()) {
            // V key: toggle Wandscape panel open/close
            if (searchFocused) continue;
            if (WandscapePanelState.isPanelOpen()) {
                // 面板开着但被隐藏 → V 恢复显示（保留子模式状态），而非关闭
                if (WandscapePanelState.isPanelHidden()) {
                    WandscapePanelState.setPanelHidden(false);
                } else {
                    WandscapePanelState.closePanel();
                }
            } else {
                // 非主世界维度拒绝打开管理面板（打开会触发俯瞰相机等 UI 状态，导致面板/UI 异常）
                if (!WandscapePanelState.isInSupportedWorld()) {
                    if (mc.player != null) {
                        mc.player.sendSystemMessage(
                                Component.translatable("message.wandscape.panel.overworld_only"));
                    }
                    continue;
                }
                WandscapePanelState.openPanel();
            }
        }
        while (GUIDEBOOK_TOGGLE.consumeClick()) {
            // H key: open guide — panel has its own handler; this covers non-panel contexts
            if (searchFocused) continue;
            if (!WandscapePanelState.isPanelOpen()) {
                openGuideIndex();
            }
        }
        while (WAREHOUSE_TERMINAL_KEY.consumeClick()) {
            if (searchFocused) continue;
            if (mc != null && mc.screen == null) {
                Net.toServer(new com.wsteam.wandscape.content.warehouse.network.WarehouseTerminalKeyPacket());
            }
        }
    }

    /** Opens the guide landing page (callable from anywhere). */
    public static void openGuideIndex() {
        com.wsteam.wandscape.foundation.ui.guidebook.GuideFacade.open("");
    }

    /** Welcome message on world join — points new players at the V-key building panel and the guidebook. */
    private static void onPlayerLoggingIn(ClientPlayerNetworkEvent.LoggingIn event) {
        var player = event.getPlayer();
        if (player != null) {
            player.sendSystemMessage(Component.translatable("message.wandscape.town.welcome"));
            // 手册的阅读体验由装没装帕秋莉决定，所以这条提示看的是本机的模组列表
            if (!com.wsteam.wandscape.compat.patchouli.PatchouliCompat.isLoaded()) {
                player.sendSystemMessage(
                        Component.translatable("message.wandscape.town.patchouli_hint"));
            }
        }
        // Pre-warm building previews in the background so the panel is ready early
        BuildingPreviewGifCache.warmAll();
    }

    /** Reset client panel/UI state on disconnect so it doesn't leak into the next world. */
    private static void onPlayerLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        WandscapePanelState.reset();
        // 虚影 VBO 是纯客户端常驻显存（大楼一栋几十 MB，顶点/索引在 GPU 上），离开世界就整个
        // 还回去。之前只有「关掉虚影开关」和 datapack 重载两个释放点，跨世界会一直堆着。
        BuildingGhostVboCache.closeAll();
        CompassTargetClientCache.clear(); // 跨世界/存档不残留上一市政厅目标
        // 建筑区域缓存在服务器重新同步前不清空，会带着上一世界（存档）的建筑边界框进入
        // 下一世界，导致新存档首次建建筑时误报“与旧存档建筑重叠”。
        BuildingAreaSyncPacket.clear();
        com.wsteam.wandscape.content.warehouse.transport.TransportItemEntity.resetActiveCount();
    }

    @SubscribeEvent
    static void onEntityRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(Wandscape.WANDSCAPE_NPC.get(), WandscapeNpcRenderer::new);
        // 敌对测试法师复用同款渲染器（模型/纹理/帽子/名牌），外观与 NPC 法师一致
        event.registerEntityRenderer(Wandscape.EVIL_MAGE.get(), WandscapeNpcRenderer::new);
        event.registerEntityRenderer(Wandscape.TOURIST.get(), TouristRenderer::new);
        event.registerEntityRenderer(Wandscape.TRANSPORT_ITEM.get(), TransportItemEntityRenderer::new);
        event.registerEntityRenderer(Wandscape.MAGIC_BEAM.get(), MagicBeamEntityRenderer::new);
        event.registerBlockEntityRenderer(Wandscape.CREATIVE_BUILDING_SCANNER_BE.get(), ScannerRenderer::new);
        event.registerBlockEntityRenderer(Wandscape.BUILDING_SCANNER_BE.get(), ScannerRenderer::new);
    }

    @SubscribeEvent
    static void onRegisterLayerDefinitions(EntityRenderersEvent.RegisterLayerDefinitions event) {
        event.registerLayerDefinition(WandscapeNpcRenderer.WIZARD_HAT_LAYER, WizardHatModel::createLayer);
    }

    @SubscribeEvent
    static void onPictureInPictureRenderers(RegisterPictureInPictureRenderersEvent event) {
        event.register(com.wsteam.wandscape.content.building.preview.BuildingPreviewRenderer.PreviewState.class,
                com.wsteam.wandscape.content.building.preview.BuildingPreviewRenderer.PreviewPipRenderer::new);
    }

    @SubscribeEvent
    static void onRenderPipelines(RegisterRenderPipelinesEvent event) {
        event.registerPipeline(com.wsteam.wandscape.foundation.ui.skin.SkinRender.ARROW_HIGHLIGHT_PIPELINE);
    }

    @SubscribeEvent
    static void onItemColors(RegisterColorHandlersEvent.ItemTintSources event) {
        event.register(Identifier.fromNamespaceAndPath(Wandscape.MODID, "wand_color"), WandColor.MAP_CODEC);
        event.register(Identifier.fromNamespaceAndPath(Wandscape.MODID, "scepter_color"), ScepterColor.MAP_CODEC);
    }

    @SubscribeEvent
    static void onRangeProperties(RegisterRangeSelectItemModelPropertyEvent event) {
        event.register(Identifier.fromNamespaceAndPath(Wandscape.MODID, "colony_compass"), ColonyCompass.MAP_CODEC);
    }

    private record WandColor() implements ItemTintSource {
        private static final MapCodec<WandColor> MAP_CODEC = MapCodec.unit(new WandColor());

        @Override
        public int calculate(ItemStack stack, ClientLevel level, LivingEntity owner) {
            // 法杖头：存过指挥模式的堆叠按模式变色，其余仍是预设染色（headColorArgb 里分界）。
            Integer modeHead = com.wsteam.wandscape.content.items.magic.wand.item.WandItem.headColorArgb(stack);
            if (modeHead != null) {
                return modeHead;
            }
            CustomData data = stack.get(DataComponents.CUSTOM_DATA);
            if (data != null) {
                String color = data.copyTag().getStringOr("wand_color", "");
                if (color.length() == 7 && color.charAt(0) == '#') {
                    try {
                        return 0xFF000000 | Integer.parseInt(color.substring(1), 16);
                    } catch (NumberFormatException ignored) {
                        // Keep the existing neutral tint for an invalid custom color.
                    }
                }
            }
            return 0xFFFFFFFF;
        }

        @Override
        public MapCodec<WandColor> type() { return MAP_CODEC; }
    }

    private record ScepterColor() implements ItemTintSource {
        private static final MapCodec<ScepterColor> MAP_CODEC = MapCodec.unit(new ScepterColor());

        @Override
        public int calculate(ItemStack stack, ClientLevel level, LivingEntity owner) {
            if (stack.getItem() instanceof ScepterItem item) return item.kind().themeColor();
            if (stack.getItem() instanceof OmniScepterItem) return OmniScepterItem.getMode(stack).themeColor();
            return 0xFFFFFFFF;
        }

        @Override
        public MapCodec<ScepterColor> type() { return MAP_CODEC; }
    }

    /** Reuse vanilla compass smoothing against a detached stack with the colony target. */
    private static final class ColonyCompass implements RangeSelectItemModelProperty {
        private static final MapCodec<ColonyCompass> MAP_CODEC = MapCodec.unit(ColonyCompass::new);
        private final CompassAngle angle = new CompassAngle(true, CompassAngleState.CompassTarget.LODESTONE);

        @Override
        public float get(ItemStack stack, ClientLevel level, ItemOwner owner, int seed) {
            ItemStack displayStack = stack.copy();
            displayStack.set(DataComponents.LODESTONE_TRACKER,
                    new LodestoneTracker(java.util.Optional.ofNullable(CompassTargetClientCache.get()), false));
            return angle.get(displayStack, level, owner, seed);
        }

        @Override
        public MapCodec<ColonyCompass> type() { return MAP_CODEC; }
    }

    @SubscribeEvent
    static void onBlockColors(RegisterColorHandlersEvent.BlockTintSources event) {
        // 移山填海的「水面替身」要跟真水一个颜色：水的颜色来自生物群系，而方块模型不吃液体渲染器
        // 那套取色，所以这里接同一个解析器（BiomeColors.WATER_COLOR_RESOLVER 的公开入口）。
        // 26.1 的方块染色从「回调注册」改成 BlockTintSource 值：colorInWorld 按生物群系取水色，
        // 缺世界的兜底（粒子/预览路径）给原版默认水色。
        // 岩浆替身不注册——原版岩浆贴图本身就是彩色的，染色反而错。
        event.register(java.util.List.of(new net.minecraft.client.color.block.BlockTintSource() {
            @Override
            public int color(net.minecraft.world.level.block.state.BlockState state) {
                return 0x3F76E4;
            }

            @Override
            public int colorInWorld(net.minecraft.world.level.block.state.BlockState state,
                                    net.minecraft.client.renderer.block.BlockAndTintGetter level,
                                    net.minecraft.core.BlockPos pos) {
                return net.minecraft.client.renderer.BiomeColors.getAverageWaterColor(level, pos);
            }
        }), Wandscape.WORLD_RESPONSE_WATER.get());
    }

    @SubscribeEvent
    static void onRegisterParticleProviders(RegisterParticleProvidersEvent event) {
        event.registerSpriteSet(Wandscape.CAST_BOLT.get(), CastBoltParticle.Provider::new);
        event.registerSpriteSet(Wandscape.MAGIC_GLOW.get(), MagicCircleDotParticle.Provider::new);
    }

    @SubscribeEvent
    static void onRegisterClientReloadListeners(AddClientReloadListenersEvent event) {
        // 数据 loader 一律不挂客户端总线。客户端 ResourceManager 是 CLIENT_RESOURCES，
        // PathPackResources 按 packType.getDirectory() 取根目录，只解析得到 assets/，
        // 扫 data/ 得到 0 条；而 WandscapeDataLoader#apply 第一件事是无差别 clear()，
        // 清完无从补回。单人存档下客户端与集成服务端共用同一个 static 实例，于是任何
        // 客户端资源重载（原版 F3+T、选项里换资源包、模组调 Minecraft#reloadResourcePacks）
        // 都会把服务端的建筑配置和 balance 数值一起清空，且服务端不会因此重新 apply，
        // 要等 /reload 或重进世界才恢复。客户端的数据本就由 OnDatapackSyncEvent 的
        // applyCategoryFrom 下发，不走 reload listener。
        //
        // A datapack reload recreates every BuildingConfig instance, so the GPU
        // buffers keyed by the old instances are stale — close them so they get
        // re-baked (not leaked).
        event.addListener(Identifier.fromNamespaceAndPath(Wandscape.MODID, "building_previews"), new PreparableReloadListener() {
            @Override
            public CompletableFuture<Void> reload(SharedState currentReload, Executor backgroundExecutor,
                                                  PreparationBarrier barrier, Executor gameExecutor) {
                return barrier.wait(null).thenRunAsync(() -> {
                    BuildingGhostVboCache.closeAll();
                    BuildingPreviewGifCache.closeAll();
                    BuildingPreviewGifCache.warmAll();
                }, gameExecutor);
            }
        });
    }
}
