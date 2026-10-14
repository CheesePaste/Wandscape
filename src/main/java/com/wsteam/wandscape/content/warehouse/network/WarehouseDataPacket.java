package com.wsteam.wandscape.content.warehouse.network;
import com.wsteam.wandscape.content.task.component.Position;

import com.wsteam.wandscape.content.element.data.ElementType;
import com.wsteam.wandscape.foundation.networking.ClientPayloadDispatcher;
import com.wsteam.wandscape.foundation.util.ItemKey;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.*;

import static com.wsteam.wandscape.Wandscape.MODID;
/**
 * Server→client packet carrying warehouse item and element data for GUI display,
 * plus the colony warehouse capacity readout (used/total).
 * Sent once when the player opens the warehouse screen and on every refresh
 * (so the Overview/Exchange capacity line stays live after each deposit).
 */
public record WarehouseDataPacket(BlockPos buildingPos, UUID colonyId,
                                   ListTag items, ListTag elements, String creator,
                                   long usedCapacity, long capacity,
                                   @javax.annotation.Nullable UUID buildingId)
        implements CustomPacketPayload {

    public static final Type<WarehouseDataPacket> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(MODID, "warehouse_data"));

    public static final StreamCodec<RegistryFriendlyByteBuf, WarehouseDataPacket> STREAM_CODEC =
            StreamCodec.of(WarehouseDataPacket::write, WarehouseDataPacket::read);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    /** Build packet from position, colony, and item/element snapshots (refresh sends use blank creator). */
    public static WarehouseDataPacket from(BlockPos buildingPos, UUID colonyId,
                                            Map<ItemKey, Long> itemSnapshot,
                                            Map<ElementType, Long> elementSnapshot) {
        return from(buildingPos, colonyId, itemSnapshot, elementSnapshot, "", null);
    }

    /**
     * Build packet from position, colony, and item/element snapshots, plus the building creator.
     *
     * @param buildingId 这仓库对应的建筑；从仓库建筑进入时带上（面板显示状态徽标与复原/拆除），
     *                   便携终端与市政厅代开传 {@code null}
     */
    public static WarehouseDataPacket from(BlockPos buildingPos, UUID colonyId,
                                            Map<ItemKey, Long> itemSnapshot,
                                            Map<ElementType, Long> elementSnapshot,
                                            String creator,
                                            @javax.annotation.Nullable UUID buildingId) {
        ListTag itemList = new ListTag();
        long used = 0;
        for (var entry : itemSnapshot.entrySet()) {
            CompoundTag tag = new CompoundTag();
            tag.putString("key", entry.getKey().itemId());
            if (entry.getKey().nbt() != null) {
                tag.put("nbt", entry.getKey().nbt());
            }
            tag.putLong("count", entry.getValue());
            itemList.add(tag);
            used += entry.getValue();
        }

        ListTag elemList = new ListTag();
        for (var entry : elementSnapshot.entrySet()) {
            CompoundTag tag = new CompoundTag();
            tag.putString("type", entry.getKey().name());
            tag.putLong("amount", entry.getValue());
            elemList.add(tag);
        }

        return new WarehouseDataPacket(buildingPos, colonyId, itemList, elemList, creator,
                used, com.wsteam.wandscape.content.warehouse.ColonyItemBank.capacityFor(colonyId),
                buildingId);
    }

    /** Decode item list for client rendering. */
    public List<ItemEntry> itemEntries() {
        List<ItemEntry> result = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            CompoundTag tag = items.getCompoundOrEmpty(i);
            String key = tag.getStringOr("key", "");
            CompoundTag nbt = tag.contains("nbt") ? tag.getCompoundOrEmpty("nbt") : null;
            long count = tag.getLongOr("count", 0L);
            if (!key.isEmpty() && count > 0) {
                result.add(new ItemEntry(key, nbt, count));
            }
        }
        return result;
    }

    /** Decode element map for client rendering. */
    public Map<ElementType, Long> elementMap() {
        Map<ElementType, Long> result = new LinkedHashMap<>();
        for (ElementType type : ElementType.values()) {
            result.put(type, 0L);
        }
        for (int i = 0; i < elements.size(); i++) {
            CompoundTag tag = elements.getCompoundOrEmpty(i);
            try {
                ElementType type = ElementType.valueOf(tag.getStringOr("type", ""));
                long amount = tag.getLongOr("amount", 0L);
                if (amount > 0) result.put(type, amount);
            } catch (IllegalArgumentException ignored) {
            }
        }
        return result;
    }

    /** A single item entry for client rendering. */
    public record ItemEntry(String itemId, @javax.annotation.Nullable CompoundTag nbt, long count) {}



    /** Handle on client: dispatched via injected Consumer from WandscapeClient. */
    public static void handleClient(WarehouseDataPacket packet) {
        ClientPayloadDispatcher.dispatch(packet);
    }

    // ── StreamCodec helpers ──

    static void write(RegistryFriendlyByteBuf buf, WarehouseDataPacket pkt) {
        CompoundTag wrapper = new CompoundTag();
        wrapper.putLong("pos", pkt.buildingPos.asLong());
        wrapper.store("colony", net.minecraft.core.UUIDUtil.CODEC, pkt.colonyId);
        wrapper.put("itms", pkt.items);
        wrapper.put("elems", pkt.elements);
        wrapper.putString("creator", pkt.creator != null ? pkt.creator : "");
        wrapper.putLong("used", pkt.usedCapacity);
        wrapper.putLong("cap", pkt.capacity);
        if (pkt.buildingId != null) {
            wrapper.store("bld", net.minecraft.core.UUIDUtil.CODEC, pkt.buildingId);
        }
        buf.writeNbt(wrapper);
    }

    static WarehouseDataPacket read(RegistryFriendlyByteBuf buf) {
        CompoundTag wrapper = buf.readNbt();
        if (wrapper == null) {
            return new WarehouseDataPacket(BlockPos.ZERO, new UUID(0, 0),
                    new ListTag(), new ListTag(), "", 0, 0, null);
        }
        BlockPos buildingPos = BlockPos.of(wrapper.getLongOr("pos", 0L));
        UUID colonyId = wrapper.contains("colony") ? wrapper.read("colony", net.minecraft.core.UUIDUtil.CODEC).orElseThrow() : new UUID(0, 0);
        ListTag items = wrapper.getListOrEmpty("itms");
        ListTag elems = wrapper.getListOrEmpty("elems");
        String creator = wrapper.getStringOr("creator", "");
        long used = wrapper.contains("used") ? wrapper.getLongOr("used", 0L) : 0;
        long cap = wrapper.contains("cap") ? wrapper.getLongOr("cap", 0L) : 0;
        UUID buildingId = wrapper.contains("bld") ? wrapper.read("bld", net.minecraft.core.UUIDUtil.CODEC).orElseThrow() : null;
        return new WarehouseDataPacket(buildingPos, colonyId, items, elems, creator, used, cap, buildingId);
    }
}
