package com.wsteam.wandscape.content.items.element;

import com.wsteam.wandscape.foundation.sound.SoundService;
import com.wsteam.wandscape.foundation.registry.WandscapeSounds;
import com.wsteam.wandscape.api.ColonyApi;
import com.wsteam.wandscape.api.WarehouseApi;
import com.wsteam.wandscape.content.element.data.ElementType;
import com.wsteam.wandscape.foundation.log.Log;
import com.wsteam.wandscape.api.WandscapeApis;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

import java.util.List;
import java.util.UUID;

/**
 * 元素代币：一种元素的物品形态（供 JEI/配方展示）。
 *
 * <p>进入玩家背包后立即转化为所在小镇仓库的对应元素，物品本身消失。
 * 不在任何小镇范围内时保留物品，等玩家进入小镇后再转化。
 */
public class ElementItem extends Item {

    private static final String TAG = "ElementItem";

    private final ElementType elementType;

    public ElementItem(Properties properties, ElementType elementType) {
        super(properties.overrideDescription("element.wandscape." + elementType.getId()));
        this.elementType = elementType;
    }

    public ElementType elementType() {
        return elementType;
    }

    @Override
    public void inventoryTick(ItemStack stack, net.minecraft.server.level.ServerLevel level, Entity entity, net.minecraft.world.entity.EquipmentSlot slot) {
        if (level.isClientSide()) return;
        if (!(entity instanceof ServerPlayer player)) return;
        convertToWarehouse(stack, player);
    }

    private void convertToWarehouse(ItemStack stack, ServerPlayer player) {
        ColonyApi colonyApi = WandscapeApis.getColonyApiSilently();
        WarehouseApi warehouseApi = WandscapeApis.getWarehouseApiSilently();
        if (colonyApi == null || warehouseApi == null) return;
        UUID ownColonyId = com.wsteam.wandscape.content.colony.ownership.ColonyOwnership.ownColony(player);
        if (ownColonyId == null) return; // 未拥有小镇，保留代币物品
        UUID posColonyId = colonyApi.getColonyId(player.blockPosition());
        if (!ownColonyId.equals(posColonyId)) return; // 必须在自己的小镇范围内才转化，防止误入或在别人物品泄露
        int count = stack.getCount();
        if (count <= 0) return;
        warehouseApi.addElement(ownColonyId, elementType, count);
        stack.shrink(count);
        SoundService.playAt(player.level(), player.blockPosition(),
                WandscapeSounds.WAREHOUSE, SoundSource.PLAYERS, 0.6f, 1.0f);
        Log.info(TAG, "{} x{} -> warehouse {}", elementType.getId(), count,
                ownColonyId.toString().substring(0, 8));
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context,
                                net.minecraft.world.item.component.TooltipDisplay display, java.util.function.Consumer<Component> tooltipComponents, TooltipFlag tooltipFlag) {
        tooltipComponents.accept(Component.translatable("item.wandscape.element.tooltip"));
    }
}
