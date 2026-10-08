package com.wsteam.wandscape.content.tourist.client;

import com.wsteam.wandscape.content.tourist.data.Activity;
import com.wsteam.wandscape.content.tourist.entity.TouristEntity;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;

/**
 * 游客模型：按提取的 Activity 应用姿态（浏览/用餐/泡澡/看展/冥想/取现）。
 *
 * <p>{@link ActivityVisuals} 定义每个活动的骨骼目标角度（相对原版基础姿态的偏移）；
 * 模型只消费当前渲染状态；相同状态重复提交保持相同姿态。
 * 未知动作由 ActivityVisuals 兜底 BROWSE，渲染不崩。
 */
public class TouristHumanoidModel extends HumanoidModel<TouristRenderer.State> {

    public TouristHumanoidModel(ModelPart root) {
        super(root);
    }

    @Override
    public void setupAnim(TouristRenderer.State state) {
        super.setupAnim(state);
        float ageInTicks = state.ageInTicks;
        Activity activity = state.activity;
        if (activity == null) return;
        // The previous code immediately selected 0 or 1 on every activity change.
        // Keep that visible pose while making repeated setupAnim calls state-only.
        float t = 1f;
        ActivityVisuals.Visuals v = ActivityVisuals.safeFor(activity);
        head.xRot += v.headXRot() * t;
        head.yRot += v.headYRot() * t;
        body.xRot += v.bodyXRot() * t;
        // EAT 等 rightArmOnly：只抬右手（主手持物到嘴边），左手保持自然
        if (v.rightArmOnly()) {
            rightArm.xRot += v.armXRot() * t;
            rightArm.zRot += v.armZRot() * t;
        } else {
            rightArm.xRot += v.armXRot() * t;
            leftArm.xRot += v.armXRot() * t;
            rightArm.zRot += v.armZRot() * t;
            leftArm.zRot += -v.armZRot() * t;
        }
        rightLeg.xRot += v.legXRot() * t;
        leftLeg.xRot += v.legXRot() * t;

        // 循环动画（周期摆动，与 Blender/GeckoLib 无关的原版正弦关键帧）
        if (v.armSwing() > 0f) {
            float swing = Mth.sin(ageInTicks * 0.3f) * v.armSwing();
            rightArm.xRot += swing;
            if (!v.rightArmOnly()) {
                leftArm.xRot += swing;
            }
        }
        if (activity == Activity.VIEW) {
            // 看展：缓慢转身扫视
            head.yRot += Mth.sin(ageInTicks * 0.1f) * 0.3f * t;
        } else if (activity == Activity.BROWSE) {
            // 浏览：小幅左右打量
            head.yRot += Mth.sin(ageInTicks * 0.15f) * 0.2f * t;
        }

        // super.setupAnim 里 hat.loadPose(head.storePose()) 在我们改 head 之前就执行了；
        // 重新拷贝一次让外层头发层随头部扫视/打量一起转。
        this.hat.loadPose(this.head.storePose());
    }
}
