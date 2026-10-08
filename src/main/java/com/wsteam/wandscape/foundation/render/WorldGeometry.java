package com.wsteam.wandscape.foundation.render;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;
import net.minecraft.util.context.ContextKey;
import net.neoforged.neoforge.client.event.ExtractLevelRenderStateEvent;
import net.neoforged.neoforge.client.event.SubmitCustomGeometryEvent;
import net.neoforged.neoforge.common.NeoForge;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

/** World overlays extract camera-relative geometry once; submission only reads the frozen frame. */
public final class WorldGeometry {
    private static final Map<RenderType, Float> LINE_WIDTHS = new IdentityHashMap<>();
    private WorldGeometry() {}

    public static void register(String name, Consumer<Frame> extractor) {
        ContextKey<List<Consumer<SubmitNodeCollector>>> key = new ContextKey<>(Identifier.fromNamespaceAndPath("wandscape", name));
        NeoForge.EVENT_BUS.addListener(ExtractLevelRenderStateEvent.class, event -> {
            Frame frame = new Frame(event);
            extractor.accept(frame);
            // A fresh value, including an empty value, is installed for every frame.
            frame.submissions.addAll(frame.buffer.freeze());
            event.getRenderState().setRenderData(key, List.copyOf(frame.submissions));
        });
        NeoForge.EVENT_BUS.addListener(SubmitCustomGeometryEvent.class, event -> {
            var batches = event.getLevelRenderState().getRenderData(key);
            if (batches != null) batches.forEach(batch -> batch.accept(event.getSubmitNodeCollector()));
        });
    }

    public static RenderType xrayQuads(String name) {
        return RenderType.create(name, RenderSetup.builder(RenderPipeline.builder(RenderPipelines.DEBUG_FILLED_SNIPPET)
                .withLocation(Identifier.fromNamespaceAndPath("wandscape", "pipeline/" + name))
                .withDepthStencilState(Optional.empty()).withCull(false).build()).createRenderSetup());
    }

    public static RenderType xrayLines(String name, float width) {
        RenderType type = RenderType.create(name, RenderSetup.builder(RenderPipeline.builder(RenderPipelines.LINES_SNIPPET)
                .withLocation(Identifier.fromNamespaceAndPath("wandscape", "pipeline/" + name))
                .withDepthStencilState(Optional.empty()).withCull(false).build()).createRenderSetup());
        LINE_WIDTHS.put(type, width);
        return type;
    }

    /** Extract resolved block models, including special models, through their real 26.1 submission API. */
    public static void bakeBlock(net.minecraft.client.Minecraft minecraft,
                                 net.minecraft.world.level.block.state.BlockState block,
                                 PoseStack pose, MultiBufferSource output, float alpha) {
        var state = new net.minecraft.client.renderer.block.BlockModelRenderState();
        minecraft.getBlockModelResolver().update(state, block,
                net.minecraft.client.renderer.block.model.BlockDisplayContext.create());
        state.submit(pose, new ModelCapture(output, alpha), 0xF000F0,
                net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY, 0);
    }

    private static final class ModelCapture extends net.minecraft.client.renderer.SubmitNodeStorage {
        private final MultiBufferSource output;
        private final float alpha;
        ModelCapture(MultiBufferSource output, float alpha) { this.output=output;this.alpha=alpha; }
        private int color(int color) { return ((int)((color >>> 24) * alpha) << 24) | (color & 0xffffff); }
        private VertexConsumer modelBuffer(RenderType type, net.minecraft.client.renderer.texture.TextureAtlasSprite sprite) {
            if (sprite != null) {
                var translucent = net.minecraft.client.renderer.rendertype.RenderTypes.entityTranslucent(sprite.atlasLocation());
                return sprite.wrap(output.getBuffer(alpha < 1 ? translucent : type));
            }
            return output.getBuffer(type);
        }
        @Override public <S> void submitModel(net.minecraft.client.model.Model<? super S> model, S state,
                PoseStack pose, RenderType type, int light, int overlay, int color,
                net.minecraft.client.renderer.texture.TextureAtlasSprite sprite, int outline,
                net.minecraft.client.renderer.feature.ModelFeatureRenderer.CrumblingOverlay crumbling) {
            model.setupAnim(state);
            model.renderToBuffer(pose, modelBuffer(type, sprite), light, overlay, color(color));
        }
        @Override public void submitModelPart(net.minecraft.client.model.geom.ModelPart model, PoseStack pose,
                RenderType type, int light, int overlay, net.minecraft.client.renderer.texture.TextureAtlasSprite sprite,
                boolean sheeted, boolean foil, int color,
                net.minecraft.client.renderer.feature.ModelFeatureRenderer.CrumblingOverlay crumbling, int outline) {
            model.render(pose, modelBuffer(type, sprite), light, overlay, color(color));
        }
        @Override public void submitBlockModel(PoseStack pose, RenderType type,
                List<net.minecraft.client.renderer.block.dispatch.BlockStateModelPart> parts,
                int[] tints, int light, int overlay, int outline) {
            VertexConsumer consumer = output.getBuffer(alpha < 1
                    ? net.minecraft.client.renderer.Sheets.translucentBlockSheet() : type);
            var instance = new com.mojang.blaze3d.vertex.QuadInstance();
            instance.setLightCoords(light); instance.setOverlayCoords(overlay);
            for (var part : parts) {
                for (var direction : net.minecraft.core.Direction.values()) emit(part.getQuads(direction), pose, consumer, instance, tints);
                emit(part.getQuads(null), pose, consumer, instance, tints);
            }
        }
        private void emit(List<net.minecraft.client.resources.model.geometry.BakedQuad> quads, PoseStack pose,
                          VertexConsumer consumer, com.mojang.blaze3d.vertex.QuadInstance instance, int[] tints) {
            for (var quad : quads) {
                int tint=quad.materialInfo().tintIndex();
                instance.setColor(color(tint >= 0 && tint < tints.length ? tints[tint] : -1));
                consumer.putBakedQuad(pose.last(), quad, instance);
            }
        }
        @Override public void submitCustomGeometry(PoseStack pose, RenderType type, SubmitNodeCollector.CustomGeometryRenderer renderer) {
            renderer.render(pose.last(), output.getBuffer(type));
        }
    }

    public static final class Frame {
        private final ExtractLevelRenderStateEvent event;
        private final PoseStack pose = new PoseStack();
        private final Buffer buffer = new Buffer();
        private final List<Consumer<SubmitNodeCollector>> submissions = new ArrayList<>();
        private Frame(ExtractLevelRenderStateEvent event) { this.event = event; }
        public Camera getCamera() { return event.getCamera(); }
        public Frustum getFrustum() { return event.getFrustum(); }
        public PoseStack getPoseStack() { return pose; }
        public Buffer buffer() { return buffer; }
        public void submit(Consumer<SubmitNodeCollector> submission) { submissions.add(submission); }
    }

    public static final class Buffer implements MultiBufferSource {
        private final Map<RenderType, Capture> active = new LinkedHashMap<>();
        private final List<Batch> batches = new ArrayList<>();
        private boolean frozen;
        @Override public VertexConsumer getBuffer(RenderType type) {
            if (frozen) throw new IllegalStateException("Geometry frame already extracted");
            return active.computeIfAbsent(type, ignored -> new Capture(LINE_WIDTHS.getOrDefault(type, 1f)));
        }
        public void endBatch(RenderType type) {
            Capture capture = active.remove(type);
            if (capture == null) return;
            List<Vertex> vertices = capture.freeze(type.mode() == VertexFormat.Mode.LINES);
            if (!vertices.isEmpty()) batches.add(new Batch(type, vertices));
        }
        public void endBatch() { for (RenderType type : List.copyOf(active.keySet())) endBatch(type); }
        public Mesh mesh() {
            endBatch(); frozen = true; return new Mesh(List.copyOf(batches));
        }
        public List<Consumer<SubmitNodeCollector>> freeze() {
            Mesh mesh=mesh();
            return List.of(collector -> mesh.submit(new PoseStack(), collector));
        }
    }

    private record Batch(RenderType type, List<Vertex> vertices) {}
    /** Immutable cached model geometry. Transforms are copied by the submit collector. */
    public static final class Mesh {
        private final List<Batch> batches;
        private Mesh(List<Batch> batches) { this.batches=batches; }
        public void submit(PoseStack transform, SubmitNodeCollector collector) {
            for (Batch batch : batches) collector.submitCustomGeometry(transform, batch.type,
                    (pose, consumer) -> batch.vertices.forEach(vertex -> vertex.emit(pose, consumer)));
        }
        public static Mesh combine(List<Mesh> meshes) {
            return new Mesh(meshes.stream().flatMap(mesh -> mesh.batches.stream()).toList());
        }
    }

    private record Vertex(float x, float y, float z, int color, float u, float v, int overlay, int light,
                          float nx, float ny, float nz, float width) {
        void emit(PoseStack.Pose pose, VertexConsumer consumer) {
            consumer.addVertex(pose, x, y, z).setColor(color).setUv(u, v).setOverlay(overlay).setLight(light)
                    .setNormal(pose, nx, ny, nz).setLineWidth(width);
        }
        Vertex normal(float x, float y, float z) {
            return new Vertex(this.x, this.y, this.z, color, u, v, overlay, light, x, y, z, width);
        }
    }

    private static final class Capture implements VertexConsumer {
        private final List<Vertex> vertices = new ArrayList<>();
        private final float defaultWidth;
        private float x, y, z, u, v, nx, ny, nz, width;
        private int color, overlay, light;
        private boolean pending;
        Capture(float width) { defaultWidth = width; }
        private void finish() {
            if (pending) vertices.add(new Vertex(x,y,z,color,u,v,overlay,light,nx,ny,nz,width));
            pending = false;
        }
        List<Vertex> freeze(boolean lines) {
            finish();
            if (lines) for (int i = 0; i + 1 < vertices.size(); i += 2) {
                Vertex a = vertices.get(i), b = vertices.get(i+1);
                float dx=b.x-a.x, dy=b.y-a.y, dz=b.z-a.z;
                float length=(float)Math.sqrt(dx*dx+dy*dy+dz*dz);
                if (length > 0) { dx/=length; dy/=length; dz/=length; }
                else { dx=1; }
                // The line shader consumes a segment direction, not a surface normal.
                // Older overlay helpers often supplied a constant upward normal.
                vertices.set(i,a.normal(dx,dy,dz));
                vertices.set(i+1,b.normal(dx,dy,dz));
            }
            return List.copyOf(vertices);
        }
        @Override public VertexConsumer addVertex(float x,float y,float z) {
            finish(); this.x=x;this.y=y;this.z=z;color=-1;u=v=nx=ny=nz=0;overlay=light=0;width=defaultWidth;pending=true;return this;
        }
        @Override public VertexConsumer setColor(int r,int g,int b,int a) { return setColor((a<<24)|(r<<16)|(g<<8)|b); }
        @Override public VertexConsumer setColor(int color) {this.color=color;return this;}
        @Override public VertexConsumer setUv(float u,float v) {this.u=u;this.v=v;return this;}
        @Override public VertexConsumer setUv1(int u,int v) {overlay=u|(v<<16);return this;}
        @Override public VertexConsumer setUv2(int u,int v) {light=u|(v<<16);return this;}
        @Override public VertexConsumer setNormal(float x,float y,float z) {nx=x;ny=y;nz=z;return this;}
        @Override public VertexConsumer setLineWidth(float width) {this.width=width;return this;}
    }
}
