package com.wsteam.wandscape.content.magic.client;
import com.wsteam.wandscape.content.task.ecs.World;

import com.mojang.blaze3d.vertex.PoseStack;
import com.wsteam.wandscape.content.magic.entity.MagicBeamEntity;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.blockentity.BeaconRenderer;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * 信标光束渲染：复用原版 {@link BeaconRenderer#submitBeaconBeam}（原版 beam shader + 逐顶点染色）。
 * 把局部 +Y 轴旋转到「源点→目标」方向，再按原版参数画高度=距离的竖直束体，得到指向目标的彩色光束。
 * 不用自定义渲染，避免光影包下异常。
 *
 * <p>注意：{@code EntityRenderDispatcher.render} 已把姿态栈平移到实体位置（即源点），
 * 这里<b>不能再</b>按世界坐标 translate，否则光束会被推到远处。只需旋转 + 抵消
 * {@code submitBeaconBeam} 内部的 translate(0.5,0,0.5)。
 * 光束终点：有目标生物时为其身体中心（被方块挡住时截断），无目标时为固定 Vec3。
 */
public class MagicBeamEntityRenderer extends EntityRenderer<MagicBeamEntity, MagicBeamEntityRenderer.State> {

    public MagicBeamEntityRenderer(EntityRendererProvider.Context context) {
        super(context);
    }

    public static final class State extends EntityRenderState {
        Vec3 direction = Vec3.ZERO;
        int height;
        int color;
        float radius;
        float glowRadius;
        float animationTime;
    }

    @Override
    protected net.minecraft.world.phys.AABB getBoundingBoxForCulling(MagicBeamEntity entity) {
        return entity.getBoundingBoxForCulling();
    }

    @Override
    public State createRenderState() { return new State(); }

    @Override
    public void extractRenderState(MagicBeamEntity entity, State state, float partialTick) {
        super.extractRenderState(entity, state, partialTick);
        Vec3 target = entity.getTarget().orElse(null);
        Vec3 direction = target == null ? Vec3.ZERO : target.subtract(entity.getPosition(partialTick));
        double distance = direction.length();
        state.direction = distance < 0.1 ? Vec3.ZERO : direction.normalize();
        state.height = distance < 0.1 ? 0 : Math.max(1, (int) Math.round(distance));
        float width = entity.getWidthFactor(partialTick);
        state.radius = Math.max(0.01f, MagicBeamEntity.MAX_BEAM_RADIUS * width);
        state.glowRadius = MagicBeamEntity.MAX_GLOW_RADIUS * width;
        state.color = entity.getBeamColor();
        state.animationTime = Math.floorMod(entity.level().getGameTime(), 40) + partialTick;
    }

    @Override
    public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
        super.submit(state, poseStack, collector, camera);
        if (state.height == 0) return;
        poseStack.pushPose();
        poseStack.mulPose(rotationYTo(state.direction));
        poseStack.translate(-0.5, 0, -0.5);
        BeaconRenderer.submitBeaconBeam(poseStack, collector, BeaconRenderer.BEAM_LOCATION,
                1.0f, state.animationTime, 0, state.height, state.color, state.radius, state.glowRadius);
        poseStack.popPose();
    }

    /** 构造把 (0,1,0) 旋转到 dir 的四元数（最短弧），dir 平行 +Y/-Y 时特判。 */
    private static Quaternionf rotationYTo(Vec3 dir) {
        double d = Mth.clamp(dir.dot(new Vec3(0, 1, 0)), -1.0, 1.0);
        if (Math.abs(1.0 - d) < 1e-4) return new Quaternionf();
        if (Math.abs(-1.0 - d) < 1e-4) {
            return new Quaternionf().rotationAxis((float) Math.PI, new Vector3f(1, 0, 0));
        }
        Vec3 axis = new Vec3(0, 1, 0).cross(dir).normalize();
        double angle = Math.acos(d);
        return new Quaternionf().rotationAxis((float) angle,
                new Vector3f((float) axis.x, (float) axis.y, (float) axis.z));
    }

}
