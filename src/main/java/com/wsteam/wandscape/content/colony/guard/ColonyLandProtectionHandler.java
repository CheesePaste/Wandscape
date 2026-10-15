package com.wsteam.wandscape.content.colony.guard;

import com.wsteam.wandscape.content.colony.roster.ColonyRole;

import com.wsteam.wandscape.content.building.internal.BuildingSavedData;
import com.wsteam.wandscape.content.building.internal.BuildingState;
import com.wsteam.wandscape.content.colony.ownership.ColonyOwnership;
import com.wsteam.wandscape.foundation.log.Log;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * 领地方块保护（完全平行隔离的原版方块层）。
 *
 * <p>规则：某方块若属于某座「殖民地建筑」（位于其 pattern/交互区内），则只有在该殖民地档位
 * ≥ MANAGER 的玩家可破坏/放置/开启；档位不足一律取消事件并反馈。爆炸过滤掉所有殖民地建筑的受影响方块，
 * 防止 TNT/苦力怕/袭击炸毁小镇。
 *
 * <p>只保护「属于建筑」的方块，而不是整个 256 工作圈——不干扰野外地形，避免过度限制。
 */
public final class ColonyLandProtectionHandler {

    private static final String TAG = "ColonyLandProtectionHandler";

    private ColonyLandProtectionHandler() {}

    /** 该方块所属建筑对应的殖民地（无建筑/unowned 返回 null）。 */
    @Nullable
    private static UUID buildingColony(Level level, BlockPos pos) {
        BuildingSavedData sd = BuildingSavedData.get(level);
        if (sd == null) return null;
        UUID bid = sd.getBuildingIdAt(pos);
        if (bid == null) bid = sd.getBuildingIdInInteractionZone(pos);
        if (bid == null) return null;
        BuildingState st = sd.getBuilding(bid);
        return st != null ? st.getColonyId() : null;
    }

    private static boolean isClaimed(Level level, BlockPos pos) {
        return buildingColony(level, pos) != null;
    }

    /**
     * 该位置是否属于「某座建筑的领地」。给**由世界直接改地形**的效果用（世界应答的移山填海）：
     * 口径与事件门一致（建筑占地与交互区都算），但**不看玩家权限**——世界让路不该拆掉任何人
     * （包括施法者自己）的房子，直接一刀切不碰最省事也最不容易出错。
     */
    public static boolean isProtected(Level level, BlockPos pos) {
        return level != null && pos != null && isClaimed(level, pos);
    }

    private static boolean protect(ServerLevel level, BlockPos pos, ServerPlayer player,
                                   String whatKey, String whatFallback) {
        UUID colonyId = buildingColony(level, pos);
        if (colonyId != null && !ColonyOwnership.hasRole(player, colonyId, ColonyRole.MANAGER)) {
            ColonyOwnership.deny(player, whatKey, whatFallback);
            Log.warn(TAG, "Blocked player {} {} at {} in colony {}",
                    player.getGameProfile().name(), whatKey, pos,
                    colonyId.toString().substring(0, 8));
            return true;
        }
        return false;
    }

    @SubscribeEvent
    public static void onBlockBreak(net.neoforged.neoforge.event.level.block.BreakBlockEvent event) {
        if (event.getPlayer() instanceof ServerPlayer player
                && protect((ServerLevel) event.getLevel(), event.getPos(), player, "block", "方块")) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onBlockPlace(BlockEvent.EntityPlaceEvent event) {
        if (event.getEntity() instanceof ServerPlayer player
                && protect((ServerLevel) event.getLevel(), event.getPos(), player, "block", "方块")) {
            event.setCanceled(true);
        }
    }

    /**
     * 保护领地内的原版容器方块（箱子/熔炉/漏斗等）防翻箱。
     * Wandscape 自建建筑的右键交互由 {@link com.wsteam.wandscape.content.building.internal.BuildingInteractHandler}
     * 面板门控处理，这里只管「属于殖民地建筑、但仍是 vanilla 容器」的方块。
     */
    @SubscribeEvent
    public static void onInteractBlock(PlayerInteractEvent.RightClickBlock event) {
        if (event.getLevel().isClientSide()) return;
        if (!(event.getEntity() instanceof ServerPlayer player)) return;

        BlockPos pos = event.getPos();
        BlockState state = event.getLevel().getBlockState(pos);
        if (state.isAir()) return;
        if (!(event.getLevel().getBlockEntity(pos) instanceof Container)) return;

        if (protect((ServerLevel) event.getLevel(), pos, player, "container", "容器")) {
            event.setCanceled(true);
        }
    }

    /** 爆炸：只移除「属于殖民地建筑」的方块，保护小镇结构不被炸毁。 */
    @SubscribeEvent
    public static void onExplosion(ExplosionEvent.Detonate event) {
        var level = event.getLevel();
        event.getAffectedBlocks().removeIf(pos -> isClaimed(level, pos));
    }
}
