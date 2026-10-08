package com.wsteam.wandscape.content.building.projection.client;
import com.wsteam.wandscape.content.task.ecs.World;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.wsteam.wandscape.content.building.data.BlockOffset;
import com.wsteam.wandscape.content.building.data.BuildingConfig;
import com.wsteam.wandscape.content.building.internal.BuildingConfigLoader;
import com.wsteam.wandscape.content.building.projection.BuildingRotation;
import com.wsteam.wandscape.content.building.projection.data.BuildingSlot;
import com.wsteam.wandscape.content.building.render.BuildingGhostRenderer;
import com.wsteam.wandscape.foundation.log.Log;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import com.wsteam.wandscape.foundation.render.WorldGeometry;

import java.util.List;

/**
 * World-space rendering for soul projection mode.
 */
public final class ProjectionRenderer {

    private static final String TAG = "ProjectionRenderer";
    private static boolean registered = false;

    private ProjectionRenderer() {}

    public static void register() {
        if (registered) return;
        registered = true;
        WorldGeometry.register("projectionrenderer", ProjectionRenderer::onRenderLevelStage);
        Log.info(TAG, "[Projection] Renderer registered");
    }

    static void onRenderLevelStage(WorldGeometry.Frame event) {
        if (!ProjectionClientState.isProjecting()) return;

        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;

        BlockPos ghostPos = ProjectionClientState.getGhostPos();
        if (ghostPos == null) return;

        BuildingSlot slot = getSelectedSlot();
        BuildingConfig config = (slot != null) ? BuildingConfigLoader.getInstance().get(slot.id()) : null;
        if (config == null) return;

        Vec3 camPos = event.getCamera().position();
        int rotationSteps = ProjectionClientState.getRotationSteps();

        // 1. Extract cached ghost geometry with a camera-relative transform.
        BuildingGhostRenderer.extract(mc, event, camPos, ghostPos, config, rotationSteps, false);

        // 2. Render Boundary Wireframe (red only when the ghost shares a voxel with an
        // existing building — boundary boxes may now overlap freely)
        if (config.boundary() != null) {
            boolean conflict = ProjectionClientState.isOverlapDetected();
            boolean pinned = ProjectionClientState.isPinned();

            BuildingConfig.BoundaryBox boundary =
                    BuildingRotation.rotateBoundary(config.boundary(), rotationSteps);

            PoseStack poseStack = event.getPoseStack();
            WorldGeometry.Buffer bufferSource = event.buffer();

            poseStack.pushPose();
            poseStack.translate(-camPos.x, -camPos.y, -camPos.z);

            if (pinned && !conflict) {
                VertexConsumer lineVc = bufferSource.getBuffer(RenderTypes.lines());
                drawAABBOutline(lineVc, poseStack.last(), ghostPos,
                        boundary.min(), boundary.max(), 255, 255, 255);
                bufferSource.endBatch(RenderTypes.lines());
            } else if (conflict) {
                VertexConsumer lineVc = bufferSource.getBuffer(RenderTypes.lines());
                drawAABBOutline(lineVc, poseStack.last(), ghostPos,
                        boundary.min(), boundary.max(), 255, 40, 40);
                bufferSource.endBatch(RenderTypes.lines());
            }

            poseStack.popPose();
        }
    }

    private static BuildingSlot getSelectedSlot() {
        List<BuildingSlot> slots = ProjectionClientState.getBuildingSlots();
        int index = ProjectionClientState.getSelectedSlotIndex();
        if (slots.isEmpty() || index < 0 || index >= slots.size()) return null;
        return slots.get(index);
    }

    private static void drawAABBOutline(VertexConsumer vc, PoseStack.Pose poseEntry,
                                         BlockPos anchor, BlockOffset min, BlockOffset max,
                                         int r, int g, int b) {
        float x0 = anchor.getX() + min.x() + 0.5f;
        float y0 = anchor.getY() + min.y() + 0.5f;
        float z0 = anchor.getZ() + min.z() + 0.5f;
        float x1 = anchor.getX() + max.x() + 0.5f;
        float y1 = anchor.getY() + max.y() + 0.5f;
        float z1 = anchor.getZ() + max.z() + 0.5f;

        seg(vc, poseEntry, x0, y0, z0, x1, y0, z0, r, g, b);
        seg(vc, poseEntry, x1, y0, z0, x1, y0, z1, r, g, b);
        seg(vc, poseEntry, x1, y0, z1, x0, y0, z1, r, g, b);
        seg(vc, poseEntry, x0, y0, z1, x0, y0, z0, r, g, b);
        seg(vc, poseEntry, x0, y1, z0, x1, y1, z0, r, g, b);
        seg(vc, poseEntry, x1, y1, z0, x1, y1, z1, r, g, b);
        seg(vc, poseEntry, x1, y1, z1, x0, y1, z1, r, g, b);
        seg(vc, poseEntry, x0, y1, z1, x0, y1, z0, r, g, b);
        seg(vc, poseEntry, x0, y0, z0, x0, y1, z0, r, g, b);
        seg(vc, poseEntry, x1, y0, z0, x1, y1, z0, r, g, b);
        seg(vc, poseEntry, x1, y0, z1, x1, y1, z1, r, g, b);
        seg(vc, poseEntry, x0, y0, z1, x0, y1, z1, r, g, b);
    }

    private static void seg(VertexConsumer vc, PoseStack.Pose poseEntry,
                            float x1, float y1, float z1, float x2, float y2, float z2,
                            int r, int g, int b) {
        vc.addVertex(poseEntry, x1, y1, z1).setColor(r, g, b, 255).setNormal(poseEntry, 0, 1, 0);
        vc.addVertex(poseEntry, x2, y2, z2).setColor(r, g, b, 255).setNormal(poseEntry, 0, 1, 0);
    }
}
