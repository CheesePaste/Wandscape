package com.wsteam.wandscape.content.building.network;

import com.wsteam.wandscape.content.colony.roster.ColonyRole;

import com.wsteam.wandscape.content.building.internal.AltarCastHandler;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

import java.util.UUID;

import static com.wsteam.wandscape.Wandscape.MODID;
/**
 * Client→server packet: player selects an altar-only spell in the Altar GUI.
 * Server validates (altarOnly + per-altar cooldown + colony mage mana) then
 * enqueues the altar-cast task.
 */
public record AltarCastRequestPacket(UUID buildingId, String magicId)
        implements CustomPacketPayload {

    public static final Type<AltarCastRequestPacket> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(MODID, "altar_cast_request"));

    public static final StreamCodec<RegistryFriendlyByteBuf, AltarCastRequestPacket> STREAM_CODEC =
            StreamCodec.of(AltarCastRequestPacket::write, AltarCastRequestPacket::read);

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }

    public static void handleServer(AltarCastRequestPacket packet, ServerPlayer player) {
        // 档位：祭坛施法是建筑操作（消耗该镇元素/魔力），归 MANAGER。
        var sd = com.wsteam.wandscape.content.building.internal.BuildingSavedData.get(player.level());
        var st = sd != null ? sd.getBuilding(packet.buildingId()) : null;
        if (st != null && st.getColonyId() != null
                && !com.wsteam.wandscape.content.colony.ownership.ColonyOwnership
                        .hasRole(player, st.getColonyId(), ColonyRole.MANAGER)) {
            com.wsteam.wandscape.content.colony.ownership.ColonyOwnership.deny(player, "altar", "祭坛");
            return;
        }
        AltarCastHandler.onCastRequest(player, packet.buildingId, packet.magicId());
    }

    // ── StreamCodec helpers ──

    static void write(RegistryFriendlyByteBuf buf, AltarCastRequestPacket pkt) {
        CompoundTag tag = new CompoundTag();
        tag.store("building", net.minecraft.core.UUIDUtil.CODEC, pkt.buildingId);
        tag.putString("magic", pkt.magicId);
        buf.writeNbt(tag);
    }

    static AltarCastRequestPacket read(RegistryFriendlyByteBuf buf) {
        CompoundTag tag = buf.readNbt();
        if (tag == null) {
            return new AltarCastRequestPacket(new UUID(0, 0), "");
        }
        return new AltarCastRequestPacket(tag.read("building", net.minecraft.core.UUIDUtil.CODEC).orElseThrow(), tag.getStringOr("magic", ""));
    }
}
