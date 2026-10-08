package com.wsteam.wandscape.compat.ironspellbooks;

import com.wsteam.wandscape.content.npc.entity.WandscapeNpc;
import com.wsteam.wandscape.foundation.log.Log;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;

/** Refuses execution until a verified target integration is restored. */
public final class IronSpellsCaster {
    private IronSpellsCaster() {}
    public static boolean cast(ServerLevel level, WandscapeNpc npc, LivingEntity target, String spellId, int spellLevel) {
        Log.warn("IronSpellsCaster", "{}", IronSpellsCompat.UNSUPPORTED_REASON);
        return false;
    }
    public static void tickAll() {}
}
