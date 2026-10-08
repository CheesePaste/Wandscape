package com.wsteam.wandscape.compat.goety;

import com.wsteam.wandscape.api.NpcMainHandApi;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import com.wsteam.wandscape.foundation.log.Log;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;

/** Availability boundary while the upstream integration has no supported 26.1.2 artifact. */
public final class GoetyCompat {
    public static final String MOD_ID = "goety";
    public static final String UNSUPPORTED_REASON = "No verified Minecraft 26.1.2 integration is available in this Wandscape build";

    private GoetyCompat() {}

    /** Reports executable integration support, independently of installed mod presence. */
    public static boolean isLoaded() { return false; }
    public static boolean isSupported() { return false; }

    public static void registerAllowedMainHandItems(NpcMainHandApi api) {}
    public static final TagKey<Item> WANDS_TAG = TagKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath(MOD_ID, "wands"));
    public static boolean isHoldingGoetyWand(LivingEntity entity) { return false; }
    public static Entity getMasterOwner(Entity entity) { return null; }

    public static void init(IEventBus modEventBus) {
        if (ModList.get().isLoaded(MOD_ID)) {
            Log.warn("GoetyCompat", "{} is installed but its Wandscape integration is disabled: {}", MOD_ID, UNSUPPORTED_REASON);
        } else {
            Log.info("GoetyCompat", "{} integration unavailable on this target: {}", MOD_ID, UNSUPPORTED_REASON);
        }
    }
}
