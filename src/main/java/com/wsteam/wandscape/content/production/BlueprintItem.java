package com.wsteam.wandscape.content.production;

import com.wsteam.wandscape.content.colony.roster.ColonyRole;

import com.wsteam.wandscape.content.colony.ownership.ColonyOwnership;
import com.wsteam.wandscape.content.production.network.RecipeBookDataPacket;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

import java.util.List;
import java.util.UUID;

/**
 * 物品图纸：记录着失落炼金图式。
 * 右键使用时直接打开配方图鉴面板；在面板中消耗 1 张图纸可自选解锁任意一个合成配方。
 */
public class BlueprintItem extends Item {

    public BlueprintItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (!level.isClientSide() && player instanceof ServerPlayer sp) {
            UUID colonyId = ColonyOwnership.activeColony(sp);
            if (colonyId == null) {
                sp.sendSystemMessage(
                        Component.translatable("message.wandscape.blueprint.no_colony"));
                return InteractionResult.FAIL;
            }
            // 档位：配方图鉴/解锁 = MANAGER（映射「配方管理」类操作）。
            if (!ColonyOwnership.hasRole(sp, colonyId, ColonyRole.MANAGER)) {
                ColonyOwnership.deny(sp, "recipe_book", "配方");
                return InteractionResult.FAIL;
            }
            RecipeBookDataPacket.sendTo(sp, colonyId);
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context,
                                net.minecraft.world.item.component.TooltipDisplay display,
                                java.util.function.Consumer<Component> tooltipComponents, TooltipFlag tooltipFlag) {
        tooltipComponents.accept(Component.translatable("item.wandscape.item_blueprint.tooltip"));
    }
}
