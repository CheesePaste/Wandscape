package com.wsteam.wandscape.foundation.ui.bubble;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.wsteam.wandscape.ClientConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;

import javax.annotation.Nullable;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class SpeechBubbleRenderer {

    private static final int FADE_DURATION = 60;        // 3 s at 20 tps
    private static final int VISIBLE_DURATION = 120;     // 6 s = fade_in + fade_out

    private static final float SCALE          = 0.04F;
    private static final float Y_OFFSET       = 1.2F;
    private static final float BUBBLE_PADDING = 8.0F;
    private static final float TRIANGLE_SIZE  = 4.0F;
    private static final int   MAX_DIST_SQ    = 4096;
    private static final int   ELLIPSE_SEGMENTS = 20;
    private static final float TEXT_Z_OFFSET   = 0.05F;

    private static final Map<UUID, BubbleState> STATES = new ConcurrentHashMap<>();

    private SpeechBubbleRenderer() {}

    /** Immutable per-frame input; submission never reads the live entity. */
    public record BubbleRenderState(Component text, @Nullable ItemStackRenderState icon,
                                    float height, float alpha, float textWidth, float textHeight) {}

    public static @Nullable BubbleRenderState extractBubble(LivingEntity entity, IBubbleTextProvider textProvider) {
        if (entity.isInvisible()) return null;
        Minecraft minecraft = Minecraft.getInstance();
        if (entity.distanceToSqr(minecraft.gameRenderer.getMainCamera().position()) > MAX_DIST_SQ) return null;

        TransientBubbleStore.Event event = TransientBubbleStore.get(entity.getUUID(), entity.tickCount);
        if (event != null) {
            float alpha = TransientBubbleStore.alpha(Math.max(0, entity.tickCount - event.startTick()));
            Identifier itemId = event.iconId() == null ? null : Identifier.tryParse(event.iconId());
            if (alpha <= 0.005F || itemId == null) return null;
            ItemStack stack = new ItemStack(BuiltInRegistries.ITEM.getValue(itemId));
            ItemStackRenderState icon = new ItemStackRenderState();
            minecraft.getItemModelResolver().updateForLiving(icon, stack, ItemDisplayContext.GUI, entity);
            Component text = Component.literal("×" + event.count());
            return new BubbleRenderState(text, icon, entity.getBbHeight(), alpha,
                    minecraft.font.width(text), minecraft.font.lineHeight);
        }

        // Ambient chatter is client-configurable；事件气泡在其上方已提前返回，不受此开关影响
        if (!ClientConfig.SHOW_SPEECH_BUBBLES.get()) return null;

        UUID uuid = entity.getUUID();
        BubbleState state = STATES.computeIfAbsent(uuid, k -> new BubbleState(entity));

        int effectiveTick = entity.tickCount + state.offset;
        int cycleLen = state.getCycleLength();
        int timer = effectiveTick % cycleLen;
        int cycle = effectiveTick / cycleLen;
        int fadeInStart = cycleLen - VISIBLE_DURATION;

        if (cycle != state.lastCycle) {
            state.lastCycle = cycle;
            state.currentText = textProvider.getText(entity);
        }
        if (!state.initialized) {
            state.initialized = true;
            if (state.currentText == null) {
                state.currentText = textProvider.getText(entity);
            }
        }

        if (timer < fadeInStart) return null;

        Component textComp = state.currentText;
        if (textComp == null) return null;

        float alpha = getAlpha(timer, fadeInStart);
        if (alpha <= 0.005F) return null;

        return new BubbleRenderState(textComp.copy(), null, entity.getBbHeight(), alpha,
                minecraft.font.width(textComp), minecraft.font.lineHeight);
    }

    public static void submitBubble(@Nullable BubbleRenderState state, PoseStack poseStack,
                                    SubmitNodeCollector collector, CameraRenderState camera, int packedLight) {
        if (state == null) return;
        float iconSize = state.icon() == null ? 0F : 16F;
        float gap = state.icon() == null ? 0F : 4F;
        float contentWidth = state.textWidth() + iconSize + gap;
        float contentHeight = Math.max(state.textHeight(), iconSize);
        float bubbleWidth = contentWidth + BUBBLE_PADDING * 2;
        float bubbleHeight = contentHeight + BUBBLE_PADDING * 2;
        float by = -bubbleHeight - TRIANGLE_SIZE;
        float centerY = by + bubbleHeight / 2F;

        poseStack.pushPose();
        poseStack.translate(0, state.height() + Y_OFFSET, 0);
        poseStack.mulPose(camera.orientation);
        poseStack.scale(SCALE, -SCALE, SCALE);
        collector.submitCustomGeometry(poseStack, RenderTypes.debugQuads(), (pose, vertices) ->
                drawEllipseBody(vertices, pose.pose(), bubbleWidth, bubbleHeight, by, state.alpha()));

        if (state.icon() != null) {
            poseStack.pushPose();
            poseStack.translate(-contentWidth / 2F + iconSize / 2F, centerY, 0.5F);
            poseStack.scale(16F, -16F, 16F);
            state.icon().submit(poseStack, collector, packedLight, OverlayTexture.NO_OVERLAY, 0);
            poseStack.popPose();
        }
        poseStack.translate(0, 0, TEXT_Z_OFFSET);
        collector.submitText(poseStack, -contentWidth / 2F + iconSize + gap,
                centerY - state.textHeight() / 2F, state.text().getVisualOrderText(), false,
                Font.DisplayMode.POLYGON_OFFSET, packedLight, 0xFF000000, 0, 0);
        poseStack.popPose();
    }

    /** Ellipse bubble body + downward pointer. */
    private static void drawEllipseBody(VertexConsumer vc, Matrix4f matrix,
                                        float bubbleW, float bubbleH, float by, float alpha) {
        float ex = 0F;
        float ey = by + bubbleH / 2F;
        float rx = bubbleW / 2F;
        float ry = bubbleH / 2F;
        for (int i = 0; i < ELLIPSE_SEGMENTS; i++) {
            double a1 = 2 * Math.PI * i / ELLIPSE_SEGMENTS;
            double a2 = 2 * Math.PI * (i + 1) / ELLIPSE_SEGMENTS;
            float px1 = (float) (ex + rx * Math.cos(a1));
            float py1 = (float) (ey + ry * Math.sin(a1));
            float px2 = (float) (ex + rx * Math.cos(a2));
            float py2 = (float) (ey + ry * Math.sin(a2));
            vc.addVertex(matrix, ex, ey, 0).setColor(1F, 1F, 1F, alpha);
            vc.addVertex(matrix, px1, py1, 0).setColor(1F, 1F, 1F, alpha);
            vc.addVertex(matrix, px2, py2, 0).setColor(1F, 1F, 1F, alpha);
            vc.addVertex(matrix, px2, py2, 0).setColor(1F, 1F, 1F, alpha);
        }
        float triBase = by + bubbleH;
        vc.addVertex(matrix, -TRIANGLE_SIZE, triBase, 0).setColor(1F, 1F, 1F, alpha);
        vc.addVertex(matrix, TRIANGLE_SIZE, triBase, 0).setColor(1F, 1F, 1F, alpha);
        vc.addVertex(matrix, 0F, triBase + TRIANGLE_SIZE, 0).setColor(1F, 1F, 1F, alpha);
        vc.addVertex(matrix, 0F, triBase + TRIANGLE_SIZE, 0).setColor(1F, 1F, 1F, alpha);
    }

    private static float getAlpha(int timer, int fadeInStart) {
        int local = timer - fadeInStart;
        if (local < 0) return 0F;
        if (local < FADE_DURATION) {
            return (float) local / FADE_DURATION;
        }
        int fadeOutStart = VISIBLE_DURATION - FADE_DURATION;
        if (local < fadeOutStart) return 1F;
        if (local < VISIBLE_DURATION) {
            return 1F - (float) (local - fadeOutStart) / FADE_DURATION;
        }
        return 0F;
    }

    private static class BubbleState {
        int lastCycle = -1;
        int offset;
        int hiddenDuration;  // random 320-640 ticks (16-32 s)
        @Nullable
        Component currentText;
        boolean initialized;

        BubbleState(LivingEntity entity) {
            this.offset = entity.getRandom().nextInt(600);
            this.hiddenDuration = 320 + entity.getRandom().nextInt(321); // 320..640
        }

        int getCycleLength() {
            return hiddenDuration + VISIBLE_DURATION;
        }
    }
}
