package com.wsteam.wandscape.content.npc.client;
import com.wsteam.wandscape.content.task.component.Position;
import com.wsteam.wandscape.content.task.ecs.World;
import com.wsteam.wandscape.content.task.types.RitualId;

import com.mojang.blaze3d.vertex.PoseStack;
import com.wsteam.wandscape.Wandscape;
import com.wsteam.wandscape.content.npc.entity.WandscapeNpc;
import com.wsteam.wandscape.foundation.ui.bubble.AmbientTextPools;
import com.wsteam.wandscape.foundation.ui.bubble.SpeechBubbleRenderer;
import com.wsteam.wandscape.foundation.ui.I18n;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import org.joml.Matrix4f;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
public class WandscapeNpcRenderer extends HumanoidMobRenderer<WandscapeNpc, WandscapeNpcRenderer.State, HumanoidModel<WandscapeNpcRenderer.State>> {

    public static final ModelLayerLocation WIZARD_HAT_LAYER =
            new ModelLayerLocation(Identifier.fromNamespaceAndPath("wandscape", "wandscape_npc"), "wizard_hat");

    private static final Identifier[] TEXTURES = detectTextures();

    private static Identifier[] detectTextures() {
        try {
            Path dir = ModList.get().getModFileById(Wandscape.MODID).getFile()
                    .getContents().getContentRoots().stream()
                    .map(root -> root.resolve("assets/wandscape/textures/entity/wizard"))
                    .filter(Files::isDirectory).findFirst().orElseThrow();
            try (Stream<Path> files = Files.list(dir)) {
                List<String> names = files
                        .map(p -> p.getFileName().toString())
                        .filter(n -> n.endsWith(".png"))
                        .sorted()
                        .toList();
                if (!names.isEmpty()) {
                    Identifier[] arr = new Identifier[names.size()];
                    for (int i = 0; i < names.size(); i++) {
                        arr[i] = Identifier.fromNamespaceAndPath("wandscape",
                                "textures/entity/wizard/" + names.get(i));
                    }
                    return arr;
                }
            }
        } catch (IOException | RuntimeException ignored) {}
        return new Identifier[] {
            Identifier.fromNamespaceAndPath("wandscape", "textures/entity/wizard/wizard01.png")
        };
    }
    private static final float[] DEFAULT_CAST_COLOR = {1.0f, 1.0f, 1.0f};
    private static final double RAY_RANGE = 5.0;
    private static final double RAY_STEP = 0.4;

    public WandscapeNpcRenderer(EntityRendererProvider.Context ctx) {
        super(ctx, new WandscapeNpcModel(ctx.bakeLayer(ModelLayers.PLAYER)), 0.5f);
        this.addLayer(new WizardHatLayer(this,
                new WizardHatModel(ctx.bakeLayer(WIZARD_HAT_LAYER))));
        // Speech bubble is extracted into State and submitted after the model.
    }

    @Override
    public Identifier getTextureLocation(State state) {
        int variant = state.skinVariant;
        if (variant < 0 || variant >= TEXTURES.length) {
            return TEXTURES[0];
        }
        return TEXTURES[variant];
    }

    private static final float NAME_SCALE = 0.025F;
    private static final float NAME_Y_OFFSET = 0.45F; // name right above the head
    private static final float STATUS_Y_OFFSET = 0.70F; // status above the name

    public static final class State extends HumanoidRenderState {
        public boolean casting;
        public String spellId = "";
        public int skinVariant;
        public int hatColor;
        public boolean guiDisplayMode;
        public Component npcName;
        public Component status;
        public int backgroundColor;
        public SpeechBubbleRenderer.BubbleRenderState bubble;
    }

    @Override
    public State createRenderState() { return new State(); }

    @Override
    public void extractRenderState(WandscapeNpc entity, State state, float partialTicks) {
        super.extractRenderState(entity, state, partialTicks);
        state.casting = entity.isCasting();
        state.spellId = entity.getCastSpellId();
        state.skinVariant = entity.getSkinVariant();
        state.hatColor = entity.getHatColor();
        state.guiDisplayMode = entity.guiDisplayMode;
        state.npcName = Component.literal(entity.getNpcName());
        String statusKey = entity.getStatusText();
        state.status = statusKey.isEmpty() ? null : I18n.name("npc.wandscape.state." + statusKey,
                WandscapeNpc.statusFallback(statusKey)).copy().withStyle(style -> style.withColor(0xAAAAAA));
        state.backgroundColor = (int) (Minecraft.getInstance().options.getBackgroundOpacity(0.25F) * 255.0F) << 24;
        state.bubble = !entity.guiDisplayMode && entity.showsSpeechBubbles()
                ? SpeechBubbleRenderer.extractBubble(entity, AmbientTextPools::getNpcText) : null;
        if (entity.isCasting()) {
            // Extraction can occur repeatedly in the same tick; emit particles once.
            if (entity.tickCount != entity.lastParticleTick) {
                entity.lastParticleTick = entity.tickCount;
                String kind = entity.getOpKind();
                if (kind != null && kind.startsWith("ritual:")) {
                    spawnRitualCircle(entity, kind.substring(7));
                } else if (entity.getDebugTarget().isPresent()) {
                    // Only spawn cast ray when there's a target — avoid particles
                    // during movement when the NPC is active but has no op target.
                    spawnCastRay(entity);
                }
            }
        }
    }

    @Override
    public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
        super.submit(state, poseStack, collector, camera);
        if (state.guiDisplayMode) return;
        SpeechBubbleRenderer.submitBubble(state.bubble, poseStack, collector, camera, state.lightCoords);
        if (state.distanceToCameraSq > 4096.0) return;
        if (state.status != null) submitNameLine(state, state.status, STATUS_Y_OFFSET, 0xFFAAAAAA, poseStack, collector, camera);
        submitNameLine(state, state.npcName, NAME_Y_OFFSET, 0xFFFFFFFF, poseStack, collector, camera);
    }

    @Override
    protected boolean shouldShowName(WandscapeNpc entity, double distanceToCameraSq) { return false; }

    private void submitNameLine(State state, Component text, float offset, int color,
                                PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
        poseStack.pushPose();
        poseStack.translate(0, state.boundingBoxHeight + offset, 0);
        poseStack.mulPose(camera.orientation);
        poseStack.scale(NAME_SCALE, -NAME_SCALE, NAME_SCALE);
        float x = -getFont().width(text) / 2f;
        collector.submitText(poseStack, x, 0, text.getVisualOrderText(), false,
                Font.DisplayMode.SEE_THROUGH, state.lightCoords, color, state.backgroundColor, 0);
        collector.submitText(poseStack, x, 0, text.getVisualOrderText(), false,
                Font.DisplayMode.NORMAL, state.lightCoords, 0xFFFFFFFF, 0, 0);
        poseStack.popPose();
    }

    // ── Magic circle (ritual ops) ──

    private static final int CIRCLE_PARTICLES = 16;
    private static final double CIRCLE_RADIUS = 0.8;

    /**
     * Spawn a rotating magic circle at the target position.
     * Different ritual types can have different visual styles.
     *
     * @param entity   the casting NPC
     * @param ritualId the ritual type (e.g. "self_teleport", "warding", "portal_gate")
     */
    private void spawnRitualCircle(WandscapeNpc entity, String ritualId) {
        if (!entity.level().isClientSide()) return;

        ClientLevel level = (ClientLevel) entity.level();
        Optional<BlockPos> target = entity.getDebugTarget();
        if (target.isEmpty()) return;

        BlockPos bp = target.get();
        double cx = bp.getX() + 0.5;
        double cz = bp.getZ() + 0.5;
        long time = System.currentTimeMillis();

        // Base rotation speed (varies slightly per ritual for visual variety)
        double speed = switch (ritualId) {
            case "portal_gate" -> 2.5;
            case "rain_call", "clear_weather" -> 1.0;
            default -> 1.8;
        };
        double baseAngle = (time % 4000) / 4000.0 * Math.PI * 2 * speed;

        for (int ring = 0; ring < 3; ring++) {
            double y = bp.getY() + 0.15 + ring * 0.35;
            double radius = CIRCLE_RADIUS + ring * 0.05;
            double offset = ring * 0.4; // stagger each ring

            for (int i = 0; i < CIRCLE_PARTICLES; i++) {
                double angle = baseAngle + offset + (i / (double) CIRCLE_PARTICLES) * Math.PI * 2;
                double px = cx + Math.cos(angle) * radius;
                double pz = cz + Math.sin(angle) * radius;
                level.addParticle(ParticleTypes.ENCHANT, px, y, pz, 0, 0.02, 0);
            }
        }
    }

    private float[] getWandColor(WandscapeNpc entity) {
        ItemStack mainHand = entity.getMainHandItem();
        if (!mainHand.isEmpty()) {
            CustomData data = mainHand.get(DataComponents.CUSTOM_DATA);
            if (data != null && data.contains("wand_color")) {
                String hex = data.copyTag().getStringOr("wand_color", "");
                if (hex.length() == 7 && hex.charAt(0) == '#') {
                    try {
                        int argb = 0xFF000000 | Integer.parseInt(hex.substring(1), 16);
                        return new float[] {
                                ((argb >> 16) & 0xFF) / 255f,
                                ((argb >> 8) & 0xFF) / 255f,
                                (argb & 0xFF) / 255f
                        };
                    } catch (NumberFormatException ignored) {}
                }
            }
        }
        return DEFAULT_CAST_COLOR;
    }

    private void spawnCastRay(WandscapeNpc entity) {
        if (!entity.level().isClientSide()) return;

        ClientLevel level = (ClientLevel) entity.level();
        float[] color = getWandColor(entity);

        // Hand position from shared geometry（与施法/光束同一来源，含手臂角度）
        Vec3 hand = entity.getStaffPosition();
        double ox = hand.x;
        double oy = hand.y;
        double oz = hand.z;

        // 朝向：有 debug target 则从右手指向目标，否则水平正前
        Optional<BlockPos> debugTarget = entity.getDebugTarget();
        Vec3 dir;
        double range;
        if (debugTarget.isPresent()) {
            BlockPos bp = debugTarget.get();
            Vec3 target = new Vec3(bp.getX() + 0.5, bp.getY() + 0.5, bp.getZ() + 0.5);
            dir = target.subtract(hand).normalize();
            range = target.distanceTo(hand);
        } else {
            dir = entity.getFacingDirection();
            range = RAY_RANGE;
        }

        for (double d = 0.8; d <= range; d += RAY_STEP) {
            CastBoltParticle.spawn(level,
                    ox + dir.x * d, oy + dir.y * d, oz + dir.z * d,
                    color[0], color[1], color[2]);
        }
    }
}
