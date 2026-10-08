package com.wsteam.wandscape.compat.curios;
import com.wsteam.wandscape.content.task.ecs.World;
import com.wsteam.wandscape.content.task.component.NpcInventory;

import net.minecraft.core.NonNullList;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandlerModifiable;
import net.neoforged.neoforge.items.SlotItemHandler;
import top.theillusivec4.curios.api.CuriosApi;
import top.theillusivec4.curios.api.CuriosSlotTypes;
import top.theillusivec4.curios.api.SlotContext;
import top.theillusivec4.curios.api.type.inventory.IDynamicStackHandler;

import javax.annotation.Nonnull;

/**
 * 法师饰品槽。绑定某个饰品类型的 {@link IItemHandlerModifiable} 栈（服务端为法师实体真实的
 * {@link IDynamicStackHandler}，客户端为接收广播的普通 handler）。
 *
 * <p>语义对齐 Curios 自己的 {@code CurioSlot}：空槽显示槽类型图标；可放置性由 handler 的
 * {@code isItemValid} 裁决（服务端走完整 Curios 校验：谓词 + {@code canEquip} + {@code CurioCanEquipEvent}）；
 * 放置变化触发 {@code onEquipFromUse}（装备音效）。槽上下文以法师为穿戴者。
 */
public class NpcCurioSlot extends SlotItemHandler {

    private final String identifier;
    private final SlotContext slotContext;

    public NpcCurioSlot(String identifier, LivingEntity owner, IItemHandlerModifiable handler,
                        int index, int x, int y, NonNullList<Boolean> renders) {
        super(handler, index, x, y);
        this.identifier = identifier;
        this.slotContext = new SlotContext(identifier, owner, index, false,
                renders.size() > index && renders.get(index));
        var slotType = CuriosSlotTypes.getSlotType(identifier, owner.level().isClientSide());
        if (slotType != null) this.setBackground(slotType.getIcon());
    }

    @Override
    public int getMaxStackSize() {
        return 1;
    }

    @Override
    public boolean mayPlace(@Nonnull ItemStack stack) {
        if (!super.mayPlace(stack)) return false;
        return CuriosApi.isStackValid(this.slotContext, stack);
    }

    /** 槽类型标识（如 {@code ring}），用于显示槽名称（{@code curios.identifier.<id>}）。 */
    public String getIdentifier() {
        return identifier;
    }

    @Override
    public void set(@Nonnull ItemStack stack) {
        ItemStack current = this.getItem();
        boolean emptyToEmpty = current.isEmpty() && stack.isEmpty();
        super.set(stack);
        if (!emptyToEmpty && !ItemStack.matches(current, stack) && !stack.isEmpty()) {
            CuriosApi.getCurio(stack).ifPresent(curio -> curio.onEquipFromUse(this.slotContext));
        }
    }
}