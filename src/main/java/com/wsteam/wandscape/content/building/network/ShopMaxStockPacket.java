package com.wsteam.wandscape.content.building.network;

import com.wsteam.wandscape.content.colony.roster.ColonyRole;

import com.wsteam.wandscape.content.building.internal.ShopStockManager;
import com.wsteam.wandscape.content.building.internal.BuildingConfigLoader;
import com.wsteam.wandscape.content.building.internal.BuildingSavedData;
import com.wsteam.wandscape.foundation.networking.Net;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

import java.util.Map;
import java.util.UUID;

import static com.wsteam.wandscape.Wandscape.MODID;
/**
 * Client→server packet: adjusts max stock for one good in a shop.
 * Server responds with a refreshed {@link ShopOpenPacket} so the GUI stays in sync.
 */
public record ShopMaxStockPacket(UUID buildingId, BlockPos buildingPos,
                                  UUID colonyId, String itemId, int newMax)
        implements CustomPacketPayload {

    public static final Type<ShopMaxStockPacket> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(MODID, "shop_max_stock"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ShopMaxStockPacket> STREAM_CODEC =
            StreamCodec.of(ShopMaxStockPacket::write, ShopMaxStockPacket::read);

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }

    public static void handleServer(ShopMaxStockPacket packet, ServerPlayer player) {
        ShopStockManager manager = ShopStockManager.getActive();
        if (manager == null) return;
        // 档位：改商店最大库存是经营配置（MANAGER）；开商店面板本身只要 MEMBER。
        if (packet.colonyId() != null
                && !com.wsteam.wandscape.content.colony.ownership.ColonyOwnership
                        .hasRole(player, packet.colonyId(), ColonyRole.MANAGER)) {
            com.wsteam.wandscape.content.colony.ownership.ColonyOwnership.deny(player, "shop", "商店");
            return;
        }

        manager.setMaxStock(packet.buildingId, packet.itemId, packet.newMax);

        // Send refreshed shop data back to player
        Map<String, Integer> stock = manager.getStock(packet.buildingId);
        Map<String, Integer> maxStocks = manager.getAllMaxStocks(packet.buildingId);
        String creator = resolveCreator(packet.buildingPos, player.level());
        var refresh = ShopOpenPacket.of(packet.buildingPos, packet.colonyId,
                packet.buildingId, creator, stock, maxStocks);
        Net.toPlayer(player, refresh);
    }

    /** Resolve the shop building's config creator (for the bottom-left label). */
    private static String resolveCreator(BlockPos pos, net.minecraft.server.level.ServerLevel level) {
        var sd = BuildingSavedData.get(level);
        if (sd == null) return "";
        var state = sd.getBuildingAt(pos);
        if (state == null) return "";
        var config = BuildingConfigLoader.getInstance()
                .get(state.getBuildingTypeId());
        return config != null ? config.creator() : "";
    }

    // ── StreamCodec helpers ──

    static void write(RegistryFriendlyByteBuf buf, ShopMaxStockPacket pkt) {
        CompoundTag tag = new CompoundTag();
        tag.store("building", net.minecraft.core.UUIDUtil.CODEC, pkt.buildingId);
        tag.putLong("pos", pkt.buildingPos.asLong());
        tag.store("colony", net.minecraft.core.UUIDUtil.CODEC, pkt.colonyId);
        tag.putString("item", pkt.itemId);
        tag.putInt("max", pkt.newMax);
        buf.writeNbt(tag);
    }

    static ShopMaxStockPacket read(RegistryFriendlyByteBuf buf) {
        CompoundTag tag = buf.readNbt();
        if (tag == null) {
            return new ShopMaxStockPacket(new UUID(0, 0), BlockPos.ZERO,
                    new UUID(0, 0), "", 0);
        }
        return new ShopMaxStockPacket(
                tag.read("building", net.minecraft.core.UUIDUtil.CODEC).orElseThrow(),
                BlockPos.of(tag.getLongOr("pos", 0L)),
                tag.read("colony", net.minecraft.core.UUIDUtil.CODEC).orElseThrow(),
                tag.getStringOr("item", ""),
                tag.getIntOr("max", 0));
    }
}
