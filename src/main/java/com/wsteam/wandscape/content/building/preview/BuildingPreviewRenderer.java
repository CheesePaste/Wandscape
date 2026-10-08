package com.wsteam.wandscape.content.building.preview;

import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.vertex.PoseStack;
import com.wsteam.wandscape.content.building.data.BlockOffset;
import com.wsteam.wandscape.content.building.data.BuildingConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.pip.PictureInPictureRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.block.BlockModelRenderState;
import net.minecraft.client.renderer.block.model.BlockDisplayContext;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.state.gui.pip.PictureInPictureRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import org.joml.Matrix3x2f;
import org.joml.Quaternionf;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Standalone 3D building preview renderer.
 * Renders a miniature 3D isometric view of any {@link BuildingConfig} into a GUI rectangle.
 *
 * <p>Not coupled to any specific UI — call {@link #renderPreview} from any
 * overlay or screen with a {@link GuiGraphicsExtractor} context.
 *
 * <p>Extracts block models into a picture-in-picture state. The registered renderer
 * submits that snapshot into a dedicated depth-tested texture before GUI composition.
 */
public final class BuildingPreviewRenderer {

    private static final int FULL_BRIGHT = 0xF000F0;

    // Fixed isometric tilt angle (standard 30 degrees)
    private static final float TILT_RAD = (float) Math.toRadians(30);

    /**
     * Cached pattern→BlockState resolution and preview metadata per config.
     * BuildingConfig is immutable and held strongly by the loader, so a weak key is safe and never leaks.
     */
    private static final Map<BuildingConfig, ConfigPreviewMeta> META_CACHE =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    public record BlockEntry(BlockOffset offset, BlockState state) {}

    public static final class ConfigPreviewMeta {
        public final Map<BlockOffset, BlockState> resolvedMap;
        public final List<BlockEntry> fullEntries;
        public final List<BlockEntry> iconEntries;
        public final float cx, cy, cz;
        public final float maxExtent;

        public ConfigPreviewMeta(BuildingConfig config) {
            this.resolvedMap = buildBlockStates(config);
            List<BlockEntry> entries = new ArrayList<>(resolvedMap.size());
            for (var entry : resolvedMap.entrySet()) {
                entries.add(new BlockEntry(entry.getKey(), entry.getValue()));
            }
            this.fullEntries = java.util.Collections.unmodifiableList(entries);

            if (config.pattern().isEmpty()) {
                this.cx = this.cy = this.cz = 0f;
                this.maxExtent = 1f;
                this.iconEntries = fullEntries;
            } else {
                int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
                int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
                for (BlockOffset off : config.pattern()) {
                    if (off.x() < minX) minX = off.x(); if (off.x() > maxX) maxX = off.x();
                    if (off.y() < minY) minY = off.y(); if (off.y() > maxY) maxY = off.y();
                    if (off.z() < minZ) minZ = off.z(); if (off.z() > maxZ) maxZ = off.z();
                }
                this.cx = (minX + maxX) / 2f;
                this.cy = (minY + maxY) / 2f;
                this.cz = (minZ + maxZ) / 2f;
                float extentX = maxX - minX + 1;
                float extentY = maxY - minY + 1;
                float extentZ = maxZ - minZ + 1;
                this.maxExtent = Math.max(extentX, Math.max(extentY, extentZ));

                // Render 100% complete block entries for crisp micro-icons without missing or floating blocks
                this.iconEntries = fullEntries;
            }
        }
    }

    public static ConfigPreviewMeta getPreviewMeta(BuildingConfig config) {
        if (config.pattern().isEmpty()) {
            return new ConfigPreviewMeta(config);
        }
        return META_CACHE.computeIfAbsent(config, ConfigPreviewMeta::new);
    }

    /**
     * Resolve a config's pattern offsets to BlockStates, cached per config so the
     * per-frame renderers don't re-parse every blockstate string every frame.
     */
    public static Map<BlockOffset, BlockState> resolveBlockStates(BuildingConfig config) {
        return getPreviewMeta(config).resolvedMap;
    }

    private static Map<BlockOffset, BlockState> buildBlockStates(BuildingConfig config) {
        Map<BlockOffset, BlockState> result = new HashMap<>();
        for (int i = 0; i < config.pattern().size(); i++) {
            BlockState state = resolveBlockState(config.blockIdAt(i));
            if (state != null) {
                result.put(config.pattern().get(i), state);
            }
        }
        return java.util.Collections.unmodifiableMap(result);
    }

    private BuildingPreviewRenderer() {}

    private static final BlockDisplayContext DISPLAY_CONTEXT = BlockDisplayContext.create();
    private static final Map<BlockState, BlockModelRenderState> MODEL_CACHE = new HashMap<>();

    public record ModelEntry(BlockOffset offset, BlockModelRenderState model) {}

    /** Resolve model data during extraction, independent of the later render submission. */
    static List<ModelEntry> extractModels(List<BlockEntry> entries) {
        Minecraft minecraft = Minecraft.getInstance();
        List<ModelEntry> models = new ArrayList<>(entries.size());
        for (BlockEntry entry : entries) {
            BlockModelRenderState model = MODEL_CACHE.computeIfAbsent(entry.state(), state -> {
                BlockModelRenderState extracted = new BlockModelRenderState();
                minecraft.getBlockModelResolver().update(extracted, state, DISPLAY_CONTEXT);
                return extracted;
            });
            if (!model.isEmpty()) models.add(new ModelEntry(entry.offset(), model));
        }
        return List.copyOf(models);
    }

    static void clearCaches() {
        META_CACHE.clear();
        MODEL_CACHE.clear();
    }

    public record PreviewState(List<ModelEntry> entries, float cx, float cy, float cz, float rotation,
                               int x0, int y0, int x1, int y1, float scale,
                               Matrix3x2f pose, ScreenRectangle scissorArea,
                               ScreenRectangle bounds) implements PictureInPictureRenderState {}

    /** Extract a complete rotating building without touching the active GPU target. */
    public static void renderPreviewBlocks(GuiGraphicsExtractor g, BuildingConfig config,
                                           int x, int y, int w, int h) {
        ConfigPreviewMeta meta = getPreviewMeta(config);
        if (w <= 0 || h <= 0 || meta.resolvedMap.isEmpty()) return;
        List<ModelEntry> entries = extractModels(meta.fullEntries);
        if (entries.isEmpty()) return;
        float scale = Math.min(w, h) / meta.maxExtent * 0.55F;
        float rotation = (System.currentTimeMillis() % 8000) / 8000F * (float) (Math.PI * 2);
        Matrix3x2f pose = new Matrix3x2f(g.pose());
        ScreenRectangle scissor = g.peekScissorStack();
        ScreenRectangle bounds = new ScreenRectangle(x, y, w, h).transformMaxBounds(pose);
        if (scissor != null) bounds = bounds.intersection(scissor);
        g.submitPictureInPictureRenderState(new PreviewState(entries, meta.cx, meta.cy, meta.cz,
                rotation, x, y, x + w, y + h, scale, pose, scissor, bounds));
    }

    public static void renderPreview(GuiGraphicsExtractor g, BuildingConfig config,
                                      int x, int y, int w, int h) {
        renderPreviewBlocks(g, config, x, y, w, h);
    }

    /** Own submission storage keeps previews from consuming the world's pending geometry. */
    static final class SceneRenderer implements AutoCloseable {
        private final SubmitNodeStorage nodes = new SubmitNodeStorage();
        private final FeatureRenderDispatcher features;
        private final MultiBufferSource.BufferSource buffers;

        SceneRenderer(MultiBufferSource.BufferSource buffers) {
            Minecraft minecraft = Minecraft.getInstance();
            this.buffers = buffers;
            this.features = new FeatureRenderDispatcher(nodes, minecraft.getModelManager(), buffers,
                    minecraft.getAtlasManager(), minecraft.renderBuffers().outlineBufferSource(), buffers,
                    minecraft.font, minecraft.gameRenderer.getGameRenderState());
        }

        void render(List<ModelEntry> entries, PoseStack pose) {
            try {
                for (ModelEntry entry : entries) {
                    pose.pushPose();
                    pose.translate(entry.offset().x(), entry.offset().y(), entry.offset().z());
                    entry.model().submitMultiLayer(pose, nodes, FULL_BRIGHT, OverlayTexture.NO_OVERLAY, 0);
                    pose.popPose();
                }
                features.renderAllFeatures();
                buffers.endBatch();
            } finally {
                nodes.clear();
                nodes.endFrame();
                features.endFrame();
            }
        }

        @Override
        public void close() { features.close(); }
    }

    public static final class PreviewPipRenderer extends PictureInPictureRenderer<PreviewState> {
        private final SceneRenderer scene;

        public PreviewPipRenderer(MultiBufferSource.BufferSource buffers) {
            super(buffers);
            scene = new SceneRenderer(buffers);
        }

        @Override
        public Class<PreviewState> getRenderStateClass() { return PreviewState.class; }

        @Override
        protected void renderToTexture(PreviewState state, PoseStack pose) {
            Minecraft.getInstance().gameRenderer.getLighting().setupFor(Lighting.Entry.ITEMS_3D);
            pose.scale(1F, -1F, -1F);
            pose.mulPose(new Quaternionf().rotateX(TILT_RAD).rotateY(state.rotation()));
            pose.translate(-state.cx() - 0.5F, -state.cy() - 0.5F, -state.cz() - 0.5F);
            scene.render(state.entries(), pose);
        }

        @Override
        protected float getTranslateY(int height, int guiScale) { return height / 2F; }

        @Override
        protected String getTextureLabel() { return "wandscape building"; }

        @Override
        public void close() {
            scene.close();
            super.close();
        }
    }

    /**
     * Parse a block ID string that may include state properties.
     * E.g. {@code "minecraft:oak_log[axis=z]"} → oak_log block with AXIS=z.
     * Returns null if the block is not found or the ID is malformed.
     */
    public static BlockState resolveBlockState(String rawId) {
        String baseId;
        String propsStr = null;
        int bracketIdx = rawId.indexOf('[');
        if (bracketIdx >= 0 && rawId.endsWith("]")) {
            baseId = rawId.substring(0, bracketIdx);
            propsStr = rawId.substring(bracketIdx + 1, rawId.length() - 1);
        } else {
            baseId = rawId;
        }

        Identifier rl;
        try {
            rl = Identifier.parse(baseId);
        } catch (Exception e) {
            return null;
        }

        Block block = BuiltInRegistries.BLOCK.getValue(rl);
        if (block == null) {
            return null;
        }

        BlockState state = block.defaultBlockState();
        if (propsStr != null && !propsStr.isEmpty()) {
            for (String part : propsStr.split(",")) {
                String[] kv = part.split("=", 2);
                if (kv.length != 2) continue;
                Property<?> property = block.getStateDefinition().getProperty(kv[0]);
                if (property != null) {
                    state = setPropertyValue(state, property, kv[1]);
                }
            }
        }
        return state;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static <T extends Comparable<T>> BlockState setPropertyValue(
            BlockState state, Property<T> property, String valueStr) {
        return property.getValue(valueStr)
                .map(v -> state.setValue(property, v))
                .orElse(state);
    }
}
