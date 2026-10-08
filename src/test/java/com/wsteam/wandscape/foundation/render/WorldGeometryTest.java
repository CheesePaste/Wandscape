package com.wsteam.wandscape.foundation.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.feature.CustomFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Uses the actual submit storage and feature traversal; no GPU context is required. */
class WorldGeometryTest {
    @Test void frozenGeometryKeepsAttributesAndAppliesCameraTranslationOnce() {
        RenderType type = WorldGeometry.xrayQuads("test_snapshot");
        WorldGeometry.Buffer source = new WorldGeometry.Buffer();
        PoseStack extraction = new PoseStack();
        extraction.translate(-100, -60, -200);
        VertexConsumer writer = source.getBuffer(type);
        writer.addVertex(extraction.last(), 103, 64, 205).setColor(0x88776655)
                .setUv(0.25f, 0.75f).setOverlay(12).setLight(34).setNormal(0, 1, 0);
        WorldGeometry.Mesh mesh = source.mesh();
        // The producer retains its old writer and pose; neither may alter the frozen frame.
        writer.setColor(0xff000000).addVertex(1000, 1000, 1000);
        extraction.translate(-100, -100, -100);

        RecordingBuffers output = render(mesh, new PoseStack());
        assertEquals(1, output.vertices.size());
        Vertex vertex = output.vertices.getFirst();
        assertArrayEquals(new float[]{3, 4, 5}, vertex.position, 0.0001f);
        assertEquals(0x88776655, vertex.color);
        assertEquals(0.25f, vertex.u);
        assertEquals(0.75f, vertex.v);
        assertEquals(12, vertex.overlay);
        assertEquals(34, vertex.light);
    }

    @Test void nextEmptyFrameHasNoPreviousGeometryAndFrozenFrameRejectsNewBuffers() {
        RenderType type = WorldGeometry.xrayQuads("test_empty");
        WorldGeometry.Buffer previous = new WorldGeometry.Buffer();
        previous.getBuffer(type).addVertex(1, 2, 3).setColor(-1);
        WorldGeometry.Mesh saved = previous.mesh();
        assertThrows(IllegalStateException.class, () -> previous.getBuffer(type));
        assertEquals(1, render(saved, new PoseStack()).vertices.size());
        assertTrue(render(new WorldGeometry.Buffer().mesh(), new PoseStack()).vertices.isEmpty());
    }

    @Test void linesUseSegmentDirectionAndRequestedWidthInTranslucentDepthFreePipeline() {
        RenderType type = WorldGeometry.xrayLines("test_lines", 2.5f);
        WorldGeometry.Buffer source = new WorldGeometry.Buffer();
        VertexConsumer writer = source.getBuffer(type);
        writer.addVertex(0, 0, 0).setColor(-1).setNormal(0, 1, 0);
        writer.addVertex(3, 0, 4).setColor(-1).setNormal(0, 1, 0);
        RecordingBuffers output = render(source.mesh(), new PoseStack());
        assertEquals(2, output.vertices.size());
        for (Vertex vertex : output.vertices) {
            assertArrayEquals(new float[]{0.6f, 0, 0.8f}, vertex.normal, 0.0001f);
            assertEquals(2.5f, vertex.width);
        }
        assertTrue(type.hasBlending());
        assertNull(type.pipeline().getDepthStencilState());
    }

    @Test void reusableCachedMeshKeepsIndependentTransformsAndRetainsEveryCell() {
        RenderType type = WorldGeometry.xrayQuads("test_cached");
        WorldGeometry.Buffer source = new WorldGeometry.Buffer();
        source.getBuffer(type).addVertex(1, 2, 3).setColor(-1);
        WorldGeometry.Mesh mesh = source.mesh();
        WorldGeometry.Mesh combined = WorldGeometry.Mesh.combine(List.of(mesh, mesh));
        SubmitNodeStorage storage = new SubmitNodeStorage();
        PoseStack transform = new PoseStack();
        transform.translate(10, 20, 30);
        combined.submit(transform, storage);
        transform.translate(100, 100, 100);
        RecordingBuffers output = render(storage);
        assertEquals(2, output.vertices.size());
        for (Vertex vertex : output.vertices) assertArrayEquals(new float[]{11, 22, 33}, vertex.position, 0.0001f);
        assertArrayEquals(new float[]{1, 2, 3}, render(mesh, new PoseStack()).vertices.getFirst().position, 0.0001f);
    }

    private static RecordingBuffers render(WorldGeometry.Mesh mesh, PoseStack pose) {
        SubmitNodeStorage storage = new SubmitNodeStorage();
        mesh.submit(pose, storage);
        return render(storage);
    }
    private static RecordingBuffers render(SubmitNodeStorage storage) {
        RecordingBuffers output = new RecordingBuffers();
        CustomFeatureRenderer renderer = new CustomFeatureRenderer();
        storage.getSubmitsPerOrder().values().forEach(collection -> {
            renderer.renderSolid(collection, output);
            renderer.renderTranslucent(collection, output);
        });
        return output;
    }
    private static final class RecordingBuffers extends MultiBufferSource.BufferSource {
        final List<Vertex> vertices = new ArrayList<>();
        RecordingBuffers() { super(null, new LinkedHashMap<>()); }
        @Override public VertexConsumer getBuffer(RenderType type) {
            return new VertexConsumer() {
                Vertex current;
                @Override public VertexConsumer addVertex(float x, float y, float z) {
                    current = new Vertex();current.position = new float[]{x,y,z};vertices.add(current);return this;
                }
                @Override public VertexConsumer setColor(int r,int g,int b,int a) {return setColor(a<<24|r<<16|g<<8|b);}
                @Override public VertexConsumer setColor(int color) {current.color=color;return this;}
                @Override public VertexConsumer setUv(float u,float v) {current.u=u;current.v=v;return this;}
                @Override public VertexConsumer setUv1(int u,int v) {current.overlay=u|v<<16;return this;}
                @Override public VertexConsumer setUv2(int u,int v) {current.light=u|v<<16;return this;}
                @Override public VertexConsumer setNormal(float x,float y,float z) {current.normal=new float[]{x,y,z};return this;}
                @Override public VertexConsumer setLineWidth(float width) {current.width=width;return this;}
            };
        }
    }
    private static final class Vertex {
        float[] position, normal;
        int color, overlay, light;
        float u, v, width;
    }
}
