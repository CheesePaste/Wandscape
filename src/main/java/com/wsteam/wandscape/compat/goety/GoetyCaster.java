package com.wsteam.wandscape.compat.goety;

import com.wsteam.wandscape.content.npc.entity.WandscapeNpc;
import com.wsteam.wandscape.foundation.log.Log;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;

/** Refuses execution until a verified target integration is restored. */
public final class GoetyCaster {
    private GoetyCaster() {}
    public static boolean cast(ServerLevel level, WandscapeNpc npc, LivingEntity target, String focusId, String customData) {
        Log.warn("GoetyCaster", "{}", GoetyCompat.UNSUPPORTED_REASON);
        return false;
    }
    public static void tickAll() {}
    public static boolean isActive(WandscapeNpc npc) { return false; }
    public static String activeFocusId(WandscapeNpc npc) { return null; }
    public static void interrupt(WandscapeNpc npc) {}
}
