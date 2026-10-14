package com.wsteam.wandscape.content.items.scepter;
import com.wsteam.wandscape.content.task.ecs.World;

import com.wsteam.wandscape.content.items.scepter.internal.ScepterService;
import com.wsteam.wandscape.api.NpcInteractHook;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

import java.util.List;

/**
 * 玩家权杖物品（和平/跟随/庇护/敌对），3D 模型 + 头部主题色染色，装备工坊 1 级配方产出。
 *
 * <p>右键行为经 {@link NpcInteractHook} 接口由 {@code WandscapeNpc.mobInteract} 转交本物品
 * （法师目标），或经 {@code ScepterInteractHandler}（EntityInteract，非法师生物目标）注入
 * {@link ScepterService}。物品本身不持任何数据——标记持久化于 {@code ScepterMarksSavedData}。
 */
public class ScepterItem extends Item implements NpcInteractHook {

    private final ScepterKind kind;

    public ScepterItem(Properties properties, ScepterKind kind) {
        super(properties);
        this.kind = kind;
    }

    /** 本权杖种类。 */
    public ScepterKind kind() {
        return kind;
    }

    @Override
    public void onInteractNpc(ServerPlayer player, Mob mage, InteractionHand hand) {
        ScepterService.onInteractNpc(player, mage, kind);
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context,
                                net.minecraft.world.item.component.TooltipDisplay display, java.util.function.Consumer<Component> tooltipComponents, TooltipFlag tooltipFlag) {
        tooltipComponents.accept(Component.translatable("item.wandscape." + kind.itemId() + ".tooltip"));
    }
}