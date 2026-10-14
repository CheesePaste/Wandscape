package com.wsteam.wandscape.content.production.network;

import com.wsteam.wandscape.Wandscape;
import com.wsteam.wandscape.api.WandscapeApis;
import com.wsteam.wandscape.content.element.data.ElementType;
import com.wsteam.wandscape.content.production.ProductionRecipeManager;
import com.wsteam.wandscape.content.production.data.SynthesizeRecipe;
import com.wsteam.wandscape.content.warehouse.ColonyItemBank;
import com.wsteam.wandscape.foundation.networking.ClientPayloadDispatcher;
import com.wsteam.wandscape.foundation.networking.Net;
import com.wsteam.wandscape.foundation.util.ItemKey;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.*;

import static com.wsteam.wandscape.Wandscape.MODID;

/**
 * Server->Client packet carrying recipe book screen data:
 * available blueprint count + all synthesize recipes and their unlocked status.
 */
public record RecipeBookDataPacket(UUID colonyId, int blueprintCount, ListTag recipes, String creator)
        implements CustomPacketPayload {

    public static final Type<RecipeBookDataPacket> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(MODID, "recipe_book_data"));

    public static final StreamCodec<RegistryFriendlyByteBuf, RecipeBookDataPacket> STREAM_CODEC =
            StreamCodec.of(RecipeBookDataPacket::write, RecipeBookDataPacket::read);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleClient(RecipeBookDataPacket packet) {
        ClientPayloadDispatcher.dispatch(packet);
    }

    public record RecipeBookEntry(
            String id,
            String outputItem,
            Map<ElementType, Long> cost,
            boolean unlocked
    ) {}

    public List<RecipeBookEntry> recipeEntries() {
        List<RecipeBookEntry> result = new ArrayList<>();
        for (int i = 0; i < recipes.size(); i++) {
            CompoundTag tag = recipes.getCompoundOrEmpty(i);
            String id = tag.getStringOr("id", "");
            String output = tag.getStringOr("output", "");
            boolean unlocked = tag.getBooleanOr("unlocked", false);
            Map<ElementType, Long> cost = new LinkedHashMap<>();
            if (tag.contains("cost")) {
                CompoundTag costTag = tag.getCompoundOrEmpty("cost");
                for (String key : costTag.keySet()) {
                    try {
                        ElementType type = ElementType.valueOf(key.toUpperCase());
                        cost.put(type, costTag.getLongOr(key, 0L));
                    } catch (IllegalArgumentException ignored) {}
                }
            }
            result.add(new RecipeBookEntry(id, output, cost, unlocked));
        }
        return result;
    }

    public static void sendTo(ServerPlayer player, UUID colonyId) {
        if (player == null || colonyId == null) return;
        var loader = Wandscape.PRODUCTION_RECIPE_LOADER;
        if (loader == null) return;

        int blueprintCount = countAvailableBlueprints(player, colonyId);

        ListTag recipeList = new ListTag();
        for (SynthesizeRecipe r : loader.getAllSynthesizeRecipes()) {
            boolean unlocked = ProductionRecipeManager.isSynthesizeUnlocked(colonyId, r.id());
            CompoundTag tag = new CompoundTag();
            tag.putString("id", r.id());
            tag.putString("output", r.outputItem());
            tag.putBoolean("unlocked", unlocked);

            CompoundTag costTag = new CompoundTag();
            for (var e : r.cost().entrySet()) {
                costTag.putLong(e.getKey().name().toLowerCase(), e.getValue());
            }
            tag.put("cost", costTag);
            recipeList.add(tag);
        }

        String creator = "";
        var colonyApi = WandscapeApis.getColonyApiSilently();
        if (colonyApi != null) {
            String name = colonyApi.getColonyName(colonyId);
            if (name != null) creator = name;
        }

        Net.toPlayer(player, new RecipeBookDataPacket(colonyId, blueprintCount, recipeList, creator));
    }

    public static int countAvailableBlueprints(ServerPlayer player, UUID colonyId) {
        int count = 0;
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (stack.is(Wandscape.ITEM_BLUEPRINT.get())) {
                count += stack.getCount();
            }
        }
        ColonyItemBank bank = ColonyItemBank.get(player.level());
        if (bank != null && colonyId != null) {
            count += (int) Math.min(Integer.MAX_VALUE,
                    bank.count(colonyId, ItemKey.of("wandscape:item_blueprint", null)));
        }
        return count;
    }

    static void write(RegistryFriendlyByteBuf buf, RecipeBookDataPacket pkt) {
        CompoundTag wrapper = new CompoundTag();
        net.minecraft.core.UUIDUtil.STREAM_CODEC.encode(buf, pkt.colonyId != null ? pkt.colonyId : new UUID(0, 0));
        wrapper.putInt("blueprints", pkt.blueprintCount);
        wrapper.put("recipes", pkt.recipes);
        wrapper.putString("creator", pkt.creator != null ? pkt.creator : "");
        buf.writeNbt(wrapper);
    }

    static RecipeBookDataPacket read(RegistryFriendlyByteBuf buf) {
        CompoundTag wrapper = buf.readNbt();
        if (wrapper == null) return new RecipeBookDataPacket(new UUID(0, 0), 0, new ListTag(), "");
        UUID colonyId = wrapper.contains("colony") ? wrapper.read("colony", net.minecraft.core.UUIDUtil.CODEC).orElseThrow() : new UUID(0, 0);
        int blueprints = wrapper.getIntOr("blueprints", 0);
        ListTag recipes = wrapper.getListOrEmpty("recipes");
        String creator = wrapper.getStringOr("creator", "");
        return new RecipeBookDataPacket(colonyId, blueprints, recipes, creator);
    }
}
