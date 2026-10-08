package com.wsteam.wandscape.compat.tlm;

import com.wsteam.wandscape.foundation.log.Log;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;

/** Availability boundary while the upstream integration has no supported 26.1.2 artifact. */
public final class TlmCompat {
    public static final String MOD_ID = "touhou_little_maid";
    public static final String UNSUPPORTED_REASON = "No verified Minecraft 26.1.2 integration is available in this Wandscape build";

    private TlmCompat() {}

    /** Reports executable integration support, independently of installed mod presence. */
    public static boolean isLoaded() { return false; }
    public static boolean isSupported() { return false; }


    public static void init(IEventBus modEventBus) {
        if (ModList.get().isLoaded(MOD_ID)) {
            Log.warn("TlmCompat", "{} is installed but its Wandscape integration is disabled: {}", MOD_ID, UNSUPPORTED_REASON);
        } else {
            Log.info("TlmCompat", "{} integration unavailable on this target: {}", MOD_ID, UNSUPPORTED_REASON);
        }
    }
}
