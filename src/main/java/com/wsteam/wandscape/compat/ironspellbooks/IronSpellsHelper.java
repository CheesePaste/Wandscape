package com.wsteam.wandscape.compat.ironspellbooks;

import com.wsteam.wandscape.content.magic.data.MagicDef;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

/** Negative capability results for the unsupported integration; saved spell identities remain untouched. */
public final class IronSpellsHelper {
    private IronSpellsHelper() {}
    public static boolean isScroll(ItemStack stack) { return false; }
    public static String getSpellId(ItemStack stack) { return null; }
    public static int getSpellLevel(ItemStack stack) { return 0; }
    public static ItemStack createScroll(String spellId, int level) { return ItemStack.EMPTY; }
    public static boolean isValidSpell(String spellId) { return false; }
    public static MagicDef getSyntheticDef(String spellId, int level, String categoryName) { return null; }
    public static Component getSpellDisplayName(String spellId, int level) {
        return spellId == null ? Component.empty() : Component.literal(spellId);
    }
    public static int spellbookSlots(ItemStack stack) { return 0; }
    public static int equippedSpellbookSlots(LivingEntity entity) { return 0; }
    public static String inferCategory(String spellId) { return null; }
}
