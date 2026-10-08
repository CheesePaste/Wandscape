package com.wsteam.wandscape.content.building.render;
import com.wsteam.wandscape.content.task.ecs.World;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.wsteam.wandscape.content.building.data.BlockOffset;
import com.wsteam.wandscape.content.building.data.BuildingConfig;
import com.wsteam.wandscape.content.building.projection.BuildingRotation;
import com.wsteam.wandscape.content.building.preview.BuildingPreviewRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import org.joml.Matrix4f;

import java.util.Map;

/** Building ghosts use cached static models plus extracted special-model geometry. */
public final class BuildingGhostRenderer {
    private BuildingGhostRenderer() {}
    public static void extract(Minecraft mc, com.wsteam.wandscape.foundation.render.WorldGeometry.Frame frame,
                               Vec3 camera, BlockPos anchor, BuildingConfig config, int steps, boolean skipBuilt) {
        BuildingGhostVboCache.extract(mc,frame,camera,anchor,config,steps,skipBuilt);
        // 26.1 BlockModelResolver includes special models in the same model graph.
        // The cache captures their atlas and model geometry as well as ordinary block quads.
    }
}
