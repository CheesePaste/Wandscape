package com.wsteam.wandscape.compat.ironspellbooks;

import com.wsteam.wandscape.api.NpcMainHandApi;
import net.minecraft.world.entity.Entity;
import com.wsteam.wandscape.foundation.log.Log;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;

/** Availability boundary while the upstream integration has no supported 26.1.2 artifact. */
public final class IronSpellsCompat {
    public static final String MOD_ID = "irons_spellbooks";
    public static final String UNSUPPORTED_REASON = "No verified Minecraft 26.1.2 integration is available in this Wandscape build";

    private IronSpellsCompat() {}

    /** Reports executable integration support, independently of installed mod presence. */
    public static boolean isLoaded() { return false; }
    public static boolean isSupported() { return false; }

    public static void registerAllowedMainHandItems(NpcMainHandApi api) {}
    public static Entity getSummoner(Entity entity) { return null; }

    public static void init(IEventBus modEventBus) {
        if (ModList.get().isLoaded(MOD_ID)) {
            Log.warn("IronSpellsCompat", "{} is installed but its Wandscape integration is disabled: {}", MOD_ID, UNSUPPORTED_REASON);
        } else {
            Log.info("IronSpellsCompat", "{} integration unavailable on this target: {}", MOD_ID, UNSUPPORTED_REASON);
        }
    }
}
