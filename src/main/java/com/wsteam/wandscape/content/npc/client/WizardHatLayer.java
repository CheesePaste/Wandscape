package com.wsteam.wandscape.content.npc.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.wsteam.wandscape.content.npc.entity.WandscapeNpc;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.resources.Identifier;
public class WizardHatLayer extends RenderLayer<WandscapeNpcRenderer.State, HumanoidModel<WandscapeNpcRenderer.State>> {

    private static final Identifier HAT_TEXTURE =
            Identifier.fromNamespaceAndPath("wandscape", "textures/entity/wizard_hat.png");

    private final ModelPart hatBrimEdge;
    private final ModelPart hatBrimInner;
    private final ModelPart hatBody;

    public WizardHatLayer(RenderLayerParent<WandscapeNpcRenderer.State, HumanoidModel<WandscapeNpcRenderer.State>> parent,
                          WizardHatModel hatModel) {
        super(parent);
        this.hatBrimEdge = hatModel.getHatBrimEdge();
        this.hatBrimInner = hatModel.getHatBrimInner();
        this.hatBody = hatModel.getHatBody();
    }

    @Override
    public void submit(PoseStack poseStack, SubmitNodeCollector collector, int packedLight,
                       WandscapeNpcRenderer.State state, float netHeadYaw, float headPitch) {
        if (state.isInvisible) return;
        int overlay = LivingEntityRenderer.getOverlayCoords(state, 0.0f);
        RenderType renderType = RenderTypes.entityCutout(HAT_TEXTURE);
        poseStack.pushPose();
        getParentModel().head.translateAndRotate(poseStack);
        int color = state.hatColor == 0 ? 0xFF5030A0 : state.hatColor;
        collector.submitModelPart(hatBrimEdge, poseStack, renderType, packedLight, overlay, null, 0xFFFFFFFF, null);
        collector.submitModelPart(hatBrimInner, poseStack, renderType, packedLight, overlay, null, color, null);
        collector.submitModelPart(hatBody, poseStack, renderType, packedLight, overlay, null, color, null);
        poseStack.popPose();
    }
}
