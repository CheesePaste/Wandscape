package com.wsteam.wandscape.content.building.internal;
import com.wsteam.wandscape.content.colony.network.ColonyStatsSyncPacket;

import com.wsteam.wandscape.content.building.data.BuildingConfig;
import com.wsteam.wandscape.foundation.ui.I18n;
import com.wsteam.wandscape.foundation.ui.panel.WandscapePanelState;
import net.minecraft.network.chat.Component;
import net.neoforged.fml.loading.FMLEnvironment;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * Utility for checking whether a building type is unlocked for a given colony.
 *
 * <p>A building is unlocked when the colony's level meets or exceeds the minimum
 * specified in {@link BuildingConfig.UnlockRequirement}.
 * If no requirement is present ({@code NONE}) or no colony exists yet ({@code colonyId == null}),
 * starter buildings (category {@code government}, {@code first_free}, or level 1) are unlocked.
 */
public final class BuildingUnlockChecker {
    private BuildingUnlockChecker() {}

    /**
     * Returns {@code true} if the colony satisfies the building's unlock requirement.
     *
     * @param colonyId the colony to check; if {@code null}, treated as starter colony level 1
     */
    public static boolean isUnlocked(@Nullable UUID colonyId, BuildingConfig config) {
        if (config == null) return false;

        boolean isGovernment = "government".equals(config.category());
        if (isGovernment) return true;
        if (colonyId == null) return false;

        return isUnlockedAtLevel(resolveLevel(colonyId), config);
    }

    /**
     * Pure level-threshold decision, independent of where the level comes from.
     * Separated from level resolution so the rule itself is unit-testable.
     *
     * <p>{@code government} and {@code NONE} (min level 1) are always unlocked.
     */
    static boolean isUnlockedAtLevel(int currentLevel, BuildingConfig config) {
        if (config == null) return false;
        if ("government".equals(config.category())) return true;
        BuildingConfig.UnlockRequirement req = config.unlockRequirement();
        if (req == BuildingConfig.UnlockRequirement.NONE) return true;
        return currentLevel >= req.minColonyLevel();
    }

    /**
     * Resolve the colony's current level.
     *
     * <p>Server side: {@link com.wsteam.wandscape.content.colony.ColonyApiImpl} has the
     * spatial colony index populated (via {@code rebuildFromSavedData()} and
     * {@code createColony()}), so {@code colonyApi.getColonyLevel(colonyId)} is exact.
     * Client side: that {@code colonyToOrigin} index is empty (server-only), so the same
     * call returns 0 for every colony — use the level already synced via
     * {@code ColonyStatsSyncPacket} into {@link WandscapePanelState} instead, otherwise
     * every level-gated building reads level 0 and stays locked even at max colony level.
     */
    private static int resolveLevel(@Nullable UUID colonyId) {
        // Client first: the client's ColonyApiImpl has no level manager and no spatial
        // index, so getColonyLevel() always returns 0 → everything locked.
        if (FMLEnvironment.getDist().isClient()) {
            return WandscapePanelState.getColonyLevel();
        }
        var colonyApi = com.wsteam.wandscape.api.WandscapeApis.getColonyApiSilently();
        if (colonyApi != null) return colonyApi.getColonyLevel(colonyId);
        return 1;
    }

    @Nullable
    public static Component getLockReason(@Nullable UUID colonyId, BuildingConfig config) {
        if (config == null) return Component.literal("Invalid building config");

        boolean isGovernment = "government".equals(config.category());
        if (colonyId == null) {
            if (isGovernment) return null;
            return I18n.name("message.wandscape.unlock.need_townhall", "需要先建造市政厅建立小镇");
        }

        if (isGovernment) return null;
        BuildingConfig.UnlockRequirement req = config.unlockRequirement();
        if (req == BuildingConfig.UnlockRequirement.NONE) return null;

        int currentLevel = resolveLevel(colonyId);
        int required = req.minColonyLevel();
        if (currentLevel < required) {
            return I18n.name("message.wandscape.unlock.need_level",
                    "需要小镇等级 %d (当前: %d)", required, currentLevel);
        }
        return null;
    }
}
