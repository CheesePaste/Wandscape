package com.wsteam.wandscape.content.building.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.wsteam.wandscape.content.building.data.BlockOffset;
import com.wsteam.wandscape.content.building.data.BuildingConfig;
import com.wsteam.wandscape.content.building.preview.BuildingPreviewRenderer;
import com.wsteam.wandscape.content.building.projection.BuildingRotation;
import com.wsteam.wandscape.foundation.render.WorldGeometry;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Cached static ghost geometry; 26.1 owns GPU uploads through the submit pipeline. */
public final class BuildingGhostVboCache {
    private static final Map<BuildingConfig, Cached[]> CACHE = new HashMap<>();
    private record Cell(BlockOffset offset, Block block, WorldGeometry.Mesh mesh) {}
    private record Cached(List<Cell> cells, WorldGeometry.Mesh full) {}
    private BuildingGhostVboCache() {}

    public static void extract(Minecraft mc, WorldGeometry.Frame frame, Vec3 camera, BlockPos anchor,
                               BuildingConfig config, int rotationSteps, boolean skipBuilt) {
        int steps=rotationSteps & 3;
        Cached cached;
        synchronized (CACHE) {
            Cached[] rotations=CACHE.computeIfAbsent(config, ignored -> new Cached[4]);
            cached=rotations[steps];
            if (cached == null) rotations[steps]=cached=bake(mc, config, steps);
        }
        WorldGeometry.Mesh visible=cached.full;
        if (skipBuilt && mc.level != null) {
            var meshes=new ArrayList<WorldGeometry.Mesh>();
            for (Cell cell : cached.cells) {
                var offset=cell.offset;
                if (mc.level.getBlockState(anchor.offset(offset.x(),offset.y(),offset.z())).getBlock() != cell.block)
                    meshes.add(cell.mesh);
            }
            visible=WorldGeometry.Mesh.combine(meshes);
        }
        var transform=new PoseStack();
        transform.translate(anchor.getX()-camera.x,anchor.getY()-camera.y,anchor.getZ()-camera.z);
        WorldGeometry.Mesh geometry=visible;
        frame.submit(collector -> geometry.submit(transform,collector));
    }

    private static Cached bake(Minecraft mc, BuildingConfig config, int steps) {
        var cells=new ArrayList<Cell>();
        for (int i=0;i<config.pattern().size();i++) {
            var state=BuildingPreviewRenderer.resolveBlockState(BuildingRotation.rotateBlockStateString(config.blockIdAt(i),steps));
            if (state == null || state.getRenderShape() != RenderShape.MODEL) continue;
            var offset=BuildingRotation.rotateOffset(config.pattern().get(i),steps);
            var pose=new PoseStack();pose.translate(offset.x(),offset.y(),offset.z());
            var buffer=new WorldGeometry.Buffer();
            WorldGeometry.bakeBlock(mc,state,pose,buffer,0.55f);
            cells.add(new Cell(offset,state.getBlock(),buffer.mesh()));
        }
        List<Cell> immutable=List.copyOf(cells);
        return new Cached(immutable,WorldGeometry.Mesh.combine(immutable.stream().map(Cell::mesh).toList()));
    }
    /** Called on resource/config reload so cached atlas UVs and models cannot survive a reload. */
    public static void closeAll() { synchronized (CACHE) { CACHE.clear(); } }
}
