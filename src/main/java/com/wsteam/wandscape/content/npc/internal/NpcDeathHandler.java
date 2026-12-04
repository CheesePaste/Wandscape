package com.wsteam.wandscape.content.npc.internal;
import com.wsteam.wandscape.Config;
import com.wsteam.wandscape.api.WandscapeApis;
import com.wsteam.wandscape.content.npc.attributes.NpcAttributes.AttributeType;

import com.wsteam.wandscape.content.task.component.NpcInventory;
import com.wsteam.wandscape.content.task.ecs.World;
import com.wsteam.wandscape.content.task.types.ResourceStack;
import com.wsteam.wandscape.content.npc.data.DeathRecord;
import com.wsteam.wandscape.content.npc.entity.WandscapeNpc;
import com.wsteam.wandscape.foundation.log.Log;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameRules;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;

import java.util.List;
import java.util.UUID;

/**
 * NPC 死亡留存钩子：WandscapeNpc 战死瞬间抓快照写入 {@link ColonyDeathRegistry}。
 * 必须在实体清理（ECS remove）前抓——LivingDeathEvent 时实体尚在、ECS 组件未删。
 * 任何死因都记录（战死/摔死/环境）；复活魔法据此恢复。
 */
public final class NpcDeathHandler {

    private static final String TAG = "NpcDeath";

    private NpcDeathHandler() {}

    @SubscribeEvent(priority = net.neoforged.bus.api.EventPriority.LOWEST)
    public static void onLivingDeath(LivingDeathEvent event) {
        if (event.isCanceled()) return;
        if (event.getEntity().level().isClientSide) return;
        if (!(event.getEntity() instanceof WandscapeNpc npc)) return;
        if (npc.isRemoved()) return;
        // 敌对测试法师等非小镇 NPC 不留死亡记录（不被复活魔法找回）
        if (!npc.isColonyNpc()) return;
        if (!(npc.level() instanceof ServerLevel level)) return;
        if (ColonyDeathRegistry.get(level).getByNpcId(npc.getUUID()) != null) return;

        List<ResourceStack> inv = List.of();
        World world = com.wsteam.wandscape.content.task.ecs.World.getActive();
        if (world != null && npc.ecsEntityId > 0) {
            NpcInventory ecsInv = world.get(npc.ecsEntityId, NpcInventory.class);
            if (ecsInv != null) {
                inv = List.copyOf(ecsInv.items());
            }
        }

        com.wsteam.wandscape.content.npc.data.PreservedInventory pres = null;
        if (com.wsteam.wandscape.content.items.charm.SoulwardCharmItem.isSoulwardActive(npc)) {
            net.minecraft.world.item.ItemStack wand = npc.hasDefaultWand()
                    ? net.minecraft.world.item.ItemStack.EMPTY
                    : npc.getItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND).copy();

            List<net.minecraft.world.item.ItemStack> armor = new java.util.ArrayList<>(WandscapeNpc.ARMOR_SLOT_COUNT);
            for (var slot : WandscapeNpc.ARMOR_VANILLA_SLOTS) {
                armor.add(npc.getItemBySlot(slot).copy());
            }

            List<net.minecraft.world.item.ItemStack> backpack = new java.util.ArrayList<>(npc.inventory.getContainerSize());
            for (int i = 0; i < npc.inventory.getContainerSize(); i++) {
                backpack.add(npc.inventory.getItem(i).copy());
            }

            net.minecraft.nbt.CompoundTag curiosTag = com.wsteam.wandscape.compat.curios.CuriosCompat
                    .saveCurios(npc, level.registryAccess());

            pres = new com.wsteam.wandscape.content.npc.data.PreservedInventory(wand, armor, backpack, curiosTag);
            Log.info(TAG, "NPC {} ({}) 守魂护符生效 —— 随身装备、背包与饰品已完整封存入死亡快照",
                    npc.getUUID().toString().substring(0, 8), npc.getNpcName());
        }

        Component deathMessage = npc.getCombatTracker().getDeathMessage();
        String deathCauseJson = "";
        try {
            deathCauseJson = Component.Serializer.toJson(deathMessage, level.registryAccess());
        } catch (Exception ignored) {
            deathCauseJson = deathMessage.getString();
        }

        // 归属直接读实体权威字段（NBT 持久化），不经 EntityComponentBridge 静态桥往返：
        // 桥映射在区块卸载/重连/启动早期会短暂缺失，那一刻取到 null 会被静默写成占位殖民地，
        // 而祭坛按建筑的真实 colonyId 查 —— 玩家看到的就是「没有死亡记录」。
        UUID colony = npc.colonyId;
        if (colony == null || EntityComponentBridge.PLACEHOLDER_COLONY.equals(colony)) {
            Log.warn(TAG, "NPC {} ({}) 无归属殖民地（colonyId={}）——记录将挂占位殖民地，"
                            + "本镇祭坛按真实 colonyId 查不到它",
                    npc.getUUID().toString().substring(0, 8), npc.getNpcName(), colony);
            colony = EntityComponentBridge.PLACEHOLDER_COLONY;
        }
        DeathRecord rec = new DeathRecord(
                npc.getUUID(),
                npc.getNpcName(),
                level.dimension().location().toString(),
                npc.getBlockX(), npc.getBlockY(), npc.getBlockZ(),
                level.getGameTime(),
                colony,
                npc.getSkinVariant(), npc.getHatColor(),
                npc.hasDefaultWand(),
                npc.getBaseAttributeValue(com.wsteam.wandscape.content.npc.attributes.NpcAttributes.AttributeType.MAX_HP),
                npc.getBaseAttributeValue(com.wsteam.wandscape.content.npc.attributes.NpcAttributes.AttributeType.MOVE_SPEED),
                npc.getBaseAttributeValue(com.wsteam.wandscape.content.npc.attributes.NpcAttributes.AttributeType.SPELL_POWER),
                npc.getBaseAttributeValue(com.wsteam.wandscape.content.npc.attributes.NpcAttributes.AttributeType.WORK_SPEED),
                npc.getBaseAttributeValue(com.wsteam.wandscape.content.npc.attributes.NpcAttributes.AttributeType.SPELL_SPEED),
                npc.getBaseAttributeValue(com.wsteam.wandscape.content.npc.attributes.NpcAttributes.AttributeType.ARMOR_VALUE),
                npc.getBaseAttributeValue(com.wsteam.wandscape.content.npc.attributes.NpcAttributes.AttributeType.MAX_MANA),
                inv,
                npc.equippedMagic.flattenedQualified(),
                pres,
                deathCauseJson);
        ColonyDeathRegistry.get(level).add(rec);
        com.wsteam.wandscape.content.task.network.TaskPanelSyncTracker.markDirty();
        Log.info(TAG, "NPC {} ({}) died at {},{},{} — death record saved, inventory {} stacks, soulward={}",
                rec.npcId().toString().substring(0, 8), rec.name(),
                rec.x(), rec.y(), rec.z(), inv.size(), pres != null);

        // 像玩家/驯养宠物一样把阵亡消息送上聊天区（文案用原版战斗记录，受众受 Config 控制）
        broadcastDeathMessage(level, npc, colony, deathMessage);

        // 复活只走祭坛（或全灭时玩家按市政厅的保底按钮），阵亡本身不触发任何自动复活。
        // 阵亡会改变小镇人口，推送最新状态让已打开的市政厅面板刷新保底按钮可用性。
        com.wsteam.wandscape.content.building.network.TownHallReviveStatePacket
                .broadcast(level, colony);
    }

    /**
     * 法师阵亡消息上聊天区：文案复用原版战斗记录 {@code CombatTracker#getDeathMessage}
     * （含死因与凶手，随各客户端语言本地化，含摔死/溺亡/自定义 magic/mob 伤害源兜底）。
     * 必须在本事件（die() 开头）内抓取——随后的 {@code recheckStatus()} 会清空战斗记录。
     * 受众受 {@link Config#NPC_DEATH_MESSAGE_GLOBAL} 控制：开启 → 全服广播（同玩家死亡）；
     * 关闭 → 仅发所属小镇创建者（同驯养宠物死亡只通知主人）。受 showDeathMessages 游戏规则门控。
     */
    private static void broadcastDeathMessage(ServerLevel level, WandscapeNpc npc, UUID colonyId, Component message) {
        if (!level.getGameRules().getBoolean(GameRules.RULE_SHOWDEATHMESSAGES)) return;
        if (Config.NPC_DEATH_MESSAGE_GLOBAL.get()) {
            level.getServer().getPlayerList().broadcastSystemMessage(message, false);
            return;
        }
        // 仅 owner：所属小镇创建者在线才发；无创建者或不在线则不打扰
        ServerPlayer owner = resolveOnlineFounder(level, colonyId);
        if (owner != null) {
            owner.sendSystemMessage(message);
        }
    }

    /** 当前在线的小镇创建者玩家；无创建者/不在线/占位殖民地返回 null。 */
    @javax.annotation.Nullable
    private static ServerPlayer resolveOnlineFounder(ServerLevel level, UUID colonyId) {
        if (colonyId == null || colonyId.equals(EntityComponentBridge.PLACEHOLDER_COLONY)) return null;
        var api = WandscapeApis.getColonyApiSilently();
        UUID founder = api != null ? api.getFounder(colonyId) : null;
        if (founder == null) return null;
        for (ServerPlayer player : level.getServer().getPlayerList().getPlayers()) {
            if (founder.equals(player.getUUID())) return player;
        }
        return null;
    }
}
