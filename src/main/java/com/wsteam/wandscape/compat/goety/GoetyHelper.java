package com.wsteam.wandscape.compat.goety;

import com.wsteam.wandscape.content.magic.data.MagicDef;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/** Negative capability results for the unsupported integration; saved focus data remains untouched. */
public final class GoetyHelper {
    private GoetyHelper() {}
    public static boolean isFocus(ItemStack stack) { return false; }
    public static String getFocusId(ItemStack stack) { return null; }
    public static boolean isValidSpell(String focusId) { return false; }
    public static String serializeFocus(ItemStack stack) { return ""; }
    public static ItemStack deserializeFocus(String focusId, String customData) { return ItemStack.EMPTY; }
    public static Component getSpellDisplayName(String focusId, String customData) {
        return focusId == null ? Component.empty() : Component.literal(focusId);
    }
    public static MagicDef getSyntheticDef(String focusId, String categoryName, String customData) { return null; }
}
