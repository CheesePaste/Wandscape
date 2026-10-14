package com.wsteam.wandscape.foundation.ui.theme;

import com.wsteam.wandscape.Wandscape;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

/**
 * Wandscape RTS-style UI Theme primitives.
 * All rendering methods bypass bulky vanilla textures in favor of clean,
 * code-driven translucent boxes and slim borders.
 */
public final class WandscapeTheme {

    // ── Palette ──
    public static final int COLOR_BG_MAIN = 0xCC111214;       // 80% opacity dark grey-blue
    public static final int COLOR_BG_HOVER = 0xEE1A1C20;      // Lighter dark on hover
    public static final int COLOR_BORDER_NORMAL = 0xFF3A3E4A; // Dim grey border
    public static final int COLOR_BORDER_ACTIVE = 0xFFC8A040; // Gold accent (RTS style)

    public static final int COLOR_TEXT_NORMAL = 0xFFCCCCCC;   // Soft white (reduced from E0E0E0 for eye comfort)
    public static final int COLOR_TEXT_DIM = 0xFF888888;      // Grey
    public static final int COLOR_TEXT_ACTIVE = 0xFFC8A040;   // Gold text
    
    public static final int COLOR_COMFORT = 0xFF4CAF50;
    public static final int COLOR_MAGIC = 0xFF42A5F5;
    public static final int COLOR_WONDER = 0xFFC8A040;

    // ── Icons ──
    public static final Identifier ICON_TAB_BUILD = Identifier.fromNamespaceAndPath(Wandscape.MODID, "textures/gui/icons/tab_build.png");
    public static final Identifier ICON_TAB_ROAD = Identifier.fromNamespaceAndPath(Wandscape.MODID, "textures/gui/icons/tab_road.png");
    /** Sidebar tab: colony switcher (「我的小镇」列表与切换). */
    public static final Identifier ICON_TAB_COLONY = Identifier.fromNamespaceAndPath(Wandscape.MODID, "textures/gui/icons/tab_colony.png");
    public static final Identifier ICON_TAB_EDITOR = Identifier.fromNamespaceAndPath(Wandscape.MODID, "textures/gui/icons/tab_editor.png");
    public static final Identifier ICON_TAB_SETTINGS = Identifier.fromNamespaceAndPath(Wandscape.MODID, "textures/gui/icons/tab_settings.png");
    public static final Identifier ICON_TAB_STATS = Identifier.fromNamespaceAndPath(Wandscape.MODID, "textures/gui/icons/tab_stats.png");
    public static final Identifier ICON_COLONY = Identifier.fromNamespaceAndPath(Wandscape.MODID, "textures/gui/icons/icon_colony.png");
    public static final Identifier ICON_COMFORT = Identifier.fromNamespaceAndPath(Wandscape.MODID, "textures/gui/icons/icon_comfort.png");
    public static final Identifier ICON_MAGIC = Identifier.fromNamespaceAndPath(Wandscape.MODID, "textures/gui/icons/icon_magic.png");
    public static final Identifier ICON_WONDER = Identifier.fromNamespaceAndPath(Wandscape.MODID, "textures/gui/icons/icon_wonder.png");

    // Element icons (12x12)
    public static final Identifier ICON_ELEMENT_EARTH = Identifier.fromNamespaceAndPath(Wandscape.MODID, "textures/gui/icons/element_earth.png");
    public static final Identifier ICON_ELEMENT_WOOD = Identifier.fromNamespaceAndPath(Wandscape.MODID, "textures/gui/icons/element_wood.png");
    public static final Identifier ICON_ELEMENT_WATER = Identifier.fromNamespaceAndPath(Wandscape.MODID, "textures/gui/icons/element_water.png");
    public static final Identifier ICON_ELEMENT_FIRE = Identifier.fromNamespaceAndPath(Wandscape.MODID, "textures/gui/icons/element_fire.png");
    public static final Identifier ICON_ELEMENT_WIND = Identifier.fromNamespaceAndPath(Wandscape.MODID, "textures/gui/icons/element_wind.png");
    public static final Identifier ICON_ELEMENT_METAL = Identifier.fromNamespaceAndPath(Wandscape.MODID, "textures/gui/icons/element_metal.png");
    public static final Identifier ICON_ELEMENT_DARK = Identifier.fromNamespaceAndPath(Wandscape.MODID, "textures/gui/icons/element_dark.png");

    // UI icons (16x16)
    public static final Identifier ICON_TOURIST = Identifier.fromNamespaceAndPath(Wandscape.MODID, "textures/gui/icons/icon_tourist.png");
    public static final Identifier ICON_WARNING = Identifier.fromNamespaceAndPath(Wandscape.MODID, "textures/gui/icons/icon_warning.png");
    public static final Identifier ICON_LOCK = Identifier.fromNamespaceAndPath(Wandscape.MODID, "textures/gui/icons/icon_lock.png");

    private WandscapeTheme() {}

    /**
     * Map element type ID to its icon Identifier.
     */
    public static Identifier elementIcon(String elementId) {
        return switch (elementId) {
            case "earth" -> ICON_ELEMENT_EARTH;
            case "wood" -> ICON_ELEMENT_WOOD;
            case "water" -> ICON_ELEMENT_WATER;
            case "fire" -> ICON_ELEMENT_FIRE;
            case "wind" -> ICON_ELEMENT_WIND;
            case "metal" -> ICON_ELEMENT_METAL;
            case "dark" -> ICON_ELEMENT_DARK;
            default -> ICON_ELEMENT_EARTH;
        };
    }

    /**
     * Map element type ID to its display tint color (ARGB). Matches the
     * V-key panel top bar rendering. Icons are white-channel PNGs tinted at
     * draw time.
     */
    public static int elementColor(String elementId) {
        return switch (elementId) {
            case "earth" -> 0xFF8B6914;
            case "wood"  -> 0xFF2E8B57;
            case "water" -> 0xFF4A90D9;
            case "fire"  -> 0xFFB22222;
            case "metal" -> 0xFFA0A0A0;
            case "wind"  -> 0xFF87CEEB;
            case "dark"  -> 0xFF6B3FA0;
            default -> 0xFFCCCCCC;
        };
    }

    /**
     * Draws a crisp RTS-style box with a translucent background and 1px border.
     * Always uses NO_DEPTH_TEST (guiOverlay) to render on top of everything.
     */
    public static void drawRtsBox(GuiGraphicsExtractor g, int x, int y, int width, int height, boolean active, boolean hovered) {
        int bgColor = hovered ? COLOR_BG_HOVER : COLOR_BG_MAIN;
        int borderColor = active ? COLOR_BORDER_ACTIVE : COLOR_BORDER_NORMAL;

        // Background
        g.fill(x, y, x + width, y + height, bgColor);

        // Top border
        g.fill(x, y, x + width, y + 1, borderColor);
        // Bottom border
        g.fill(x, y + height - 1, x + width, y + height, borderColor);
        // Left border
        g.fill(x, y + 1, x + 1, y + height - 1, borderColor);
        // Right border
        g.fill(x + width - 1, y + 1, x + width, y + height - 1, borderColor);
    }

    /**
     * Draws an icon tinted with the given color.
     */
    public static void drawIcon(GuiGraphicsExtractor g, Identifier icon, int x, int y, int width, int height, int color) {
        float a = ((color >> 24) & 0xFF) / 255.0F;
        float r = ((color >> 16) & 0xFF) / 255.0F;
        float g_c = ((color >> 8) & 0xFF) / 255.0F;
        float b = (color & 0xFF) / 255.0F;
        // Draw the full icon scaled down to the requested size
        g.blit(net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED, icon, x, y, 0.0F, 0.0F, width, height, width, height);
    }
}
