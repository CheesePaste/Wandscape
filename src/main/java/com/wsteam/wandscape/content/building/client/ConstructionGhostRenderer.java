package com.wsteam.wandscape.content.building.client;
import com.wsteam.wandscape.content.task.ecs.World;

import com.wsteam.wandscape.content.building.data.BuildingConfig;
import com.wsteam.wandscape.content.building.internal.BuildingConfigLoader;
import com.wsteam.wandscape.content.building.render.BuildingGhostRenderer;
import com.wsteam.wandscape.foundation.log.Log;
import com.wsteam.wandscape.foundation.log.LogCategory;
import com.wsteam.wandscape.content.building.network.BuildingAreaSyncPacket;
import com.wsteam.wandscape.foundation.ui.panel.WandscapePanelState;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import com.wsteam.wandscape.foundation.render.WorldGeometry;
import net.neoforged.neoforge.common.NeoForge;

/**
 * World-space renderer that shows a semi-transparent ghost footprint for every
 * building that is registered but not yet construction-complete.
 *
 * <p>Visible while the Wandscape panel is open, giving the player a clear
 * footprint to align the next building against. The ghost is drawn from a
 * pre-baked GPU VBO (same path as the projection placement preview,
 * {@link BuildingGhostRenderer#renderGhostVboSkipped}), skipping cells already
 * placed in the world.
 */
public final class ConstructionGhostRenderer {

    private static final String TAG = "ConstructionGhostRenderer";

    private static boolean registered = false;

    private ConstructionGhostRenderer() {}

    public static void register() {
        if (registered) return;
        registered = true;
        WorldGeometry.register("constructionghostrenderer", ConstructionGhostRenderer::onRenderLevelStage);
        Log.debug(LogCategory.BUILDING, "render", "ConstructionGhostRenderer Registered");
    }

    static void onRenderLevelStage(WorldGeometry.Frame event) {
        // Only show construction footprints while the panel is open (V mode / placement).
        if (!WandscapePanelState.isPanelOpen()) return;

        var buildings = BuildingAreaSyncPacket.getCached();
        if (buildings.isEmpty()) return;

        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;

        Vec3 camPos = event.getCamera().position();

        for (var entry : buildings) {
            if (entry.completed()) continue;
            BuildingConfig config = BuildingConfigLoader.getInstance().get(entry.buildingTypeId());
            if (config == null) continue;

            // Per-building frustum cull — boundary from the packet is pre-rotated.
            if (entry.hasBoundary()) {
                BlockPos anchor = entry.anchor();
                AABB aabb = new AABB(
                        anchor.getX() + entry.bMinX(),
                        anchor.getY() + entry.bMinY(),
                        anchor.getZ() + entry.bMinZ(),
                        anchor.getX() + entry.bMaxX() + 1,
                        anchor.getY() + entry.bMaxY() + 1,
                        anchor.getZ() + entry.bMaxZ() + 1);
                if (!event.getFrustum().isVisible(aabb)) continue;
            }

            BuildingGhostRenderer.extract(mc, event, camPos, entry.anchor(), config, entry.rotationSteps(), true);
        }
    }
}
