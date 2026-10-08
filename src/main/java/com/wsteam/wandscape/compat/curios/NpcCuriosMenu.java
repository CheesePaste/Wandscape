package com.wsteam.wandscape.compat.curios;
import com.wsteam.wandscape.content.task.ecs.World;
import com.wsteam.wandscape.content.task.types.EntityId;

import com.wsteam.wandscape.Wandscape;
import com.wsteam.wandscape.content.npc.entity.WandscapeNpc;
import com.wsteam.wandscape.foundation.ui.vanilla.VanillaPlayerInventory;
import net.minecraft.core.NonNullList;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandlerModifiable;
import net.neoforged.neoforge.items.ItemStackHandler;
import top.theillusivec4.curios.api.type.capability.ICuriosItemHandler;
import top.theillusivec4.curios.api.type.inventory.ICurioStacksHandler;
import top.theillusivec4.curios.api.type.inventory.IDynamicStackHandler;

import javax.annotation.Nullable;
import java.util.List;
import java.util.ArrayList;

/**
 * 法师饰品容器菜单：法师全部饰品槽（按槽类型自然序排列，8 列网格）+ 原版玩家背包槽。槽位是真实
 * vanilla 槽——拾取/放置/Shift/拖拽全部生效，服务端写 {@link IDynamicStackHandler} 走 Curios 完整结算
 * （槽校验、装备/卸下事件、属性、同步、NBT 持久化）。
 *
 * <p>客户端从打开菜单包中的服务器槽位快照构建：类型次序和实例槽位数来自同一个 handler，
 * 包含命令及装备修改器；槽内容仍由 vanilla 容器广播同步。
 *
 * <p>服务端工厂持有法师实体与 {@link ICuriosItemHandler}，槽位绑法师真实饰品栈。
 */
public class NpcCuriosMenu extends AbstractContainerMenu {

    public static final int PANEL_W = 176;
    public static final int SLOT = 18;
    public static final int COLUMNS = 8;
    public static final int CURIO_X = 8;
    public static final int CURIO_Y = 40;
    /** 饰品区与玩家背包之间的间距。 */
    public static final int PLAYER_GAP = 12;

    @Nullable
    private final WandscapeNpc npc;
    private final int entityId;
    private final int curioSlotCount;

    /** Client-side factory (extended MenuType): 附件数据携带法师 entityId；内容经容器广播同步。 */
    public NpcCuriosMenu(int containerId, Inventory playerInventory, RegistryFriendlyByteBuf extraData) {
        this(containerId, playerInventory, null, null, extraData.readInt(), readLayout(extraData));
    }

    /** Server-side factory (MenuProvider). */
    public NpcCuriosMenu(int containerId, Inventory playerInventory,
                         @Nullable ICuriosItemHandler handler, @Nullable WandscapeNpc npc) {
        this(containerId, playerInventory, handler, npc, npc != null ? npc.getId() : -1,
                handler != null ? snapshotLayout(handler) : List.of());
    }

    private NpcCuriosMenu(int containerId, Inventory playerInventory,
                          @Nullable ICuriosItemHandler handler, @Nullable WandscapeNpc npc, int entityId,
                          List<SlotGroup> layout) {
        super(CuriosCompatImpl.NPC_CURIOS_MENU.get(), containerId);
        this.npc = npc;
        this.entityId = entityId;
        int count = 0;
        if (handler != null) {
            LivingEntity wearer = handler.getWearer();
            for (SlotGroup group : layout) {
                ICurioStacksHandler stacks = handler.getCurios().get(group.identifier());
                IDynamicStackHandler stackHandler = stacks.getStacks();
                NonNullList<Boolean> renders = stacks.getRenders();
                for (int i = 0; i < group.size(); i++) {
                    addSlot(new NpcCurioSlot(stacks.getIdentifier(), wearer, stackHandler, i,
                            CURIO_X + (count % COLUMNS) * SLOT, CURIO_Y + (count / COLUMNS) * SLOT,
                            renders));
                    count++;
                }
            }
        } else {
            // ISSUE: 旧客户端只读类型默认槽数，命令改变实例槽数后两端槽索引错位。
            // 26.1 改为服务端实例快照；实际联机菜单和保存重载仍待运行验证。
            var clientEntity = playerInventory.player.level().getEntity(entityId);
            LivingEntity localWearer = clientEntity instanceof LivingEntity living
                    ? living : playerInventory.player;
            for (SlotGroup group : layout) {
                int size = group.size();
                IItemHandlerModifiable clientHandler = new ItemStackHandler(size);
                NonNullList<Boolean> renders = NonNullList.withSize(Math.max(size, 0), true);
                for (int i = 0; i < size; i++) {
                    addSlot(new NpcCurioSlot(group.identifier(), localWearer, clientHandler, i,
                            CURIO_X + (count % COLUMNS) * SLOT, CURIO_Y + (count / COLUMNS) * SLOT,
                            renders));
                    count++;
                }
            }
        }
        this.curioSlotCount = count;

        VanillaPlayerInventory.addTo(this::addSlot, playerInventory,
                playerInvTop(curioSlotCount), hotbarTop(curioSlotCount));
    }

    private record SlotGroup(String identifier, int size) {}

    private static List<SlotGroup> snapshotLayout(ICuriosItemHandler handler) {
        return handler.getCurios().values().stream()
                .map(stacks -> new SlotGroup(stacks.getIdentifier(), stacks.getSlots())).toList();
    }

    /** 与服务器菜单相同的类型顺序与实例槽数；取代客户端对数据包默认值的推算。 */
    static void writeLayout(RegistryFriendlyByteBuf buf, ICuriosItemHandler handler) {
        List<SlotGroup> layout = snapshotLayout(handler);
        buf.writeVarInt(layout.size());
        for (SlotGroup group : layout) {
            buf.writeUtf(group.identifier());
            buf.writeVarInt(group.size());
        }
    }

    private static List<SlotGroup> readLayout(RegistryFriendlyByteBuf buf) {
        int count = buf.readVarInt();
        if (count < 0 || count > buf.readableBytes()) {
            throw new IllegalArgumentException("Invalid curio slot type count: " + count);
        }
        List<SlotGroup> layout = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            String identifier = buf.readUtf();
            int size = buf.readVarInt();
            if (size < 0) throw new IllegalArgumentException("Negative curio slot count: " + size);
            layout.add(new SlotGroup(identifier, size));
        }
        return List.copyOf(layout);
    }

    public int getCurioSlotCount() {
        return curioSlotCount;
    }

    public int getEntityId() {
        return entityId;
    }

    // ── 布局辅助（菜单与服务端屏幕共用） ──

    public static int curioRows(int slotCount) {
        return (slotCount + COLUMNS - 1) / COLUMNS;
    }

    public static int playerInvTop(int slotCount) {
        return CURIO_Y + curioRows(slotCount) * SLOT + PLAYER_GAP;
    }

    public static int hotbarTop(int slotCount) {
        return playerInvTop(slotCount) + 3 * SLOT + 6;
    }

    public static int panelHeight(int slotCount) {
        return hotbarTop(slotCount) + SLOT + 9;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        Slot slot = this.slots.get(index);
        if (slot == null || !slot.hasItem()) return ItemStack.EMPTY;
        ItemStack result = slot.getItem().copy();
        if (index >= curioSlotCount) {
            // 玩家背包 → 饰品槽（NpcCurioSlot.mayPlace 走 Curios 校验）
            if (!moveItemStackTo(slot.getItem(), 0, curioSlotCount, false)) {
                return ItemStack.EMPTY;
            }
        } else {
            // 饰品槽 → 玩家背包
            if (!moveItemStackTo(slot.getItem(), curioSlotCount, this.slots.size(), true)) {
                return ItemStack.EMPTY;
            }
        }
        return result;
    }

    @Override
    public boolean stillValid(Player player) {
        if (npc == null) return true;
        // 与 NpcMenu.stillValid 一致：只看法师存活，不要求玩家靠近（法师小屋远程管理站语义）
        return !npc.isRemoved() && npc.isAlive();
    }
}