package com.wsteam.wandscape.foundation.ui.component;

import com.wsteam.wandscape.foundation.ui.theme.MedievalColors;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.function.Consumer;
/**
 * Horizontal tab bar. Each tab is a label string; the selected tab
 * gets a gold underline and gold text color.
 *
 * <p>Tab widths are computed from text width + padding.
 */
public class TabBar extends AbstractWidget {

    private final List<String> tabs;
    private int selectedIndex;
    private final Consumer<Integer> onSelect;

    private static final int TAB_PADDING = 10;
    private static final int TAB_HEIGHT = 16;
    private static final int UNDERLINE_HEIGHT = 2;

    public TabBar(int x, int y, int width, List<String> tabs, int initialIndex,
                  Consumer<Integer> onSelect) {
        super(x, y, width, TAB_HEIGHT, Component.empty());
        this.tabs = tabs;
        this.selectedIndex = initialIndex;
        this.onSelect = onSelect;
    }

    public int getSelectedIndex() {
        return selectedIndex;
    }

    public void setSelectedIndex(int index) {
        if (index >= 0 && index < tabs.size()) {
            this.selectedIndex = index;
        }
    }

    @Override
    public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) {
        if (!visible || !active) return false;

        if (event.button() == 0 && isMouseOver(event.x(), event.y())) {
            float tabWidth = (float) width / tabs.size();
            int idx = (int) ((event.x() - getX()) / tabWidth);
            if (idx >= 0 && idx < tabs.size() && idx != selectedIndex) {
                selectedIndex = idx;
                if (onSelect != null) {
                    onSelect.accept(idx);
                }
                return true;
            }
        }
        return false;
    }

    @Override
    protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        if (!visible) return;

        var font = Minecraft.getInstance().font;
        float tabWidth = (float) width / tabs.size();
        int y = getY();

        // Tab separator line (full width, bottom)
        g.fill(getX(), y + TAB_HEIGHT - 1, getX() + width, y + TAB_HEIGHT,
                MedievalColors.BORDER_GOLD_DARK);

        for (int i = 0; i < tabs.size(); i++) {
            int tabX = getX() + (int) (i * tabWidth);
            int tabW = (int) tabWidth;
            boolean selected = i == selectedIndex;
            boolean hovered = isMouseOverTab(mouseX, mouseY, i, tabWidth);

            if (selected) {
                // Soft golden background glow
                g.fillGradient(tabX + 2, y + 1, tabX + tabW - 2, y + TAB_HEIGHT - 1,
                        0x33C8A040, 0x08C8A040);
            } else if (hovered) {
                g.fill(tabX + 2, y + 1, tabX + tabW - 2, y + TAB_HEIGHT - 1, 0x18FFFFFF);
            }

            int textColor;
            if (selected) {
                textColor = MedievalColors.ACCENT_GOLD;
            } else if (hovered) {
                textColor = MedievalColors.TEXT_WARM_WHITE;
            } else {
                textColor = MedievalColors.TEXT_MUTED;
            }

            // Text centered in tab area
            int textWidth = font.width(tabs.get(i));
            int textX = tabX + (tabW - textWidth) / 2;
            g.text(font, tabs.get(i), textX, y + 3, textColor);

            // Radiant gold underline for selected tab with soft glow
            if (selected) {
                int ulStart = tabX + TAB_PADDING;
                int ulEnd = tabX + tabW - TAB_PADDING;
                g.fill(ulStart, y + TAB_HEIGHT - UNDERLINE_HEIGHT,
                        ulEnd, y + TAB_HEIGHT,
                        MedievalColors.BORDER_GOLD_BRIGHT);
                g.fill(ulStart - 1, y + TAB_HEIGHT - 1,
                        ulEnd + 1, y + TAB_HEIGHT,
                        0x88C8A040);
            }
        }
    }

    private boolean isMouseOverTab(double mouseX, double mouseY, int index, float tabWidth) {
        int tabX = getX() + (int) (index * tabWidth);
        return mouseX >= tabX && mouseX < tabX + tabWidth
                && mouseY >= getY() && mouseY < getY() + TAB_HEIGHT;
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput output) {
        output.add(NarratedElementType.USAGE,
                Component.literal("Tab " + (selectedIndex + 1) + " of " + tabs.size()));
    }
}
