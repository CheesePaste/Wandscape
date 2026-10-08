package com.wsteam.wandscape.content.building.network;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

import static com.wsteam.wandscape.Wandscape.MODID;
/**
 * Server→client packet: opens the generic info panel for tourist-building
 * categories without a dedicated screen — service (non-hotel), relax,
 * decoration, atm. Carries the static config fields the panel displays.
 */
public record BuildingInfoPacket(BlockPos pos, String buildingTypeId, String category,
                                 Map<String, Integer> elementOutput,
                                 int energyPerUse, int energyRestore, int interactionDurationTicks,
                                 String creator)
        implements CustomPacketPayload {

    public static final Type<BuildingInfoPacket> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(MODID, "building_info"));

    public static final StreamCodec<RegistryFriendlyByteBuf, BuildingInfoPacket> STREAM_CODEC =
            StreamCodec.of(BuildingInfoPacket::write, BuildingInfoPacket::read);

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }

    // Client handler
    private static Consumer<BuildingInfoPacket> clientHandler;

    public static void setClientHandler(Consumer<BuildingInfoPacket> handler) { clientHandler = handler; }

    public static void handleClient(BuildingInfoPacket packet) {
        if (clientHandler != null) clientHandler.accept(packet);
    }

    static void write(RegistryFriendlyByteBuf buf, BuildingInfoPacket pkt) {
        CompoundTag tag = new CompoundTag();
        tag.putLong("pos", pkt.pos.asLong());
        tag.putString("type", pkt.buildingTypeId);
        tag.putString("category", pkt.category);
        tag.putInt("energyPerUse", pkt.energyPerUse);
        tag.putInt("energyRestore", pkt.energyRestore);
        tag.putInt("durationTicks", pkt.interactionDurationTicks);
        tag.putString("creator", pkt.creator);
        CompoundTag elem = new CompoundTag();
        for (var e : pkt.elementOutput.entrySet()) {
            elem.putInt(e.getKey(), e.getValue());
        }
        tag.put("elementOutput", elem);
        buf.writeNbt(tag);
    }

    static BuildingInfoPacket read(RegistryFriendlyByteBuf buf) {
        CompoundTag tag = buf.readNbt();
        if (tag == null) {
            return new BuildingInfoPacket(BlockPos.ZERO, "", "", Map.of(), 0, 0, 0, "");
        }
        Map<String, Integer> elem = new HashMap<>();
        CompoundTag elemTag = tag.getCompoundOrEmpty("elementOutput");
        for (String key : elemTag.keySet()) {
            elem.put(key, elemTag.getIntOr(key, 0));
        }
        return new BuildingInfoPacket(
                BlockPos.of(tag.getLongOr("pos", 0L)),
                tag.getStringOr("type", ""),
                tag.getStringOr("category", ""),
                elem,
                tag.getIntOr("energyPerUse", 0),
                tag.getIntOr("energyRestore", 0),
                tag.getIntOr("durationTicks", 0),
                tag.getStringOr("creator", ""));
    }
}
