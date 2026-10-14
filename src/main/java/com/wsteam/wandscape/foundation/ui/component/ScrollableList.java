package com.wsteam.wandscape.foundation.ui.component;

import com.wsteam.wandscape.foundation.ui.theme.MedievalColors;
import com.wsteam.wandscape.foundation.ui.util.RenderUtil;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import java.util.List;

public abstract class ScrollableList<T> extends AbstractWidget {

    protected final int rowHeight;
    protected final int scrollbarWidth = 6;
    protected int scrollOffset;
    protected int selectedIndex = -1;
    /** Index of the row currently under the mouse, set during render; -1 when none. */
    private int hoveredIndex = -1;
    protected List<T> items = List.of();

    public ScrollableList(int x, int y, int width, int height, int rowHeight) {
        super(x, y, width, height, Component.empty());
        this.rowHeight = rowHeight;
    }

    public void setItems(List<T> items) {
        this.items = items;
        this.scrollOffset = 0;
        this.selectedIndex = -1;
    }

    /** Convenience: fires {@code onSelect} whenever the selected row changes. */
    public void setOnSelect(java.util.function.Consumer<Integer> onSelect) {
        this.onSelect = onSelect;
    }

    /** Returns the currently selected item, or null if nothing selected. */
    public T getSelected() {
        return (selectedIndex >= 0 && selectedIndex < items.size()) ? items.get(selectedIndex) : null;
    }

    private java.util.function.Consumer<Integer> onSelect;

    // ── Scrollbar drag state ──

    private boolean scrollbarDragging;
    private double dragStartMouseY;
    private int dragStartScrollOffset;

    // ── Row click callback ──

    @FunctionalInterface
    public interface RowClickHandler<T> {
        void onRowClick(T item, int index, int button);
    }

    private RowClickHandler<T> rowClickHandler;

    public void setOnRowClick(RowClickHandler<T> handler) {
        this.rowClickHandler = handler;
    }

    // ── Hover tooltip (standard item tooltip, like an inventory slot) ──

    /** Maps a hovered row to the ItemStack whose standard tooltip is shown at the cursor. */
    @FunctionalInterface
    public interface TooltipProvider<T> {
        @javax.annotation.Nullable
        ItemStack tooltipStack(T item, int index);
    }

    private TooltipProvider<T> tooltipProvider;

    /**
     * Set a provider for the hovered row's item tooltip. The screen renders the stack's
     * standard tooltip (via {@code hoveredTooltipStack()}) on top of all widgets, matching
     * vanilla inventory behaviour where aiming at an item shows its details.
     */
    public void setTooltipProvider(TooltipProvider<T> tooltipProvider) {
        this.tooltipProvider = tooltipProvider;
    }

    /**
     * The item whose tooltip to show for the row currently under the mouse, or null when
     * nothing is hovered or the provider has no item for it. Valid after {@code renderWidget}.
     */
    @javax.annotation.Nullable
    public ItemStack hoveredTooltipStack() {
        if (tooltipProvider == null || hoveredIndex < 0 || hoveredIndex >= items.size()) return null;
        ItemStack stack = tooltipProvider.tooltipStack(items.get(hoveredIndex), hoveredIndex);
        return (stack == null || stack.isEmpty()) ? null : stack;
    }

    // ── Mouse events ──

    @Override
    public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) {
        double mouseX = event.x();
        double mouseY = event.y();
        int button = event.button();
        if (!visible || !active) return false;

        int sbX = getX() + width - scrollbarWidth;
        int totalHeight = items.size() * rowHeight;

        // Scrollbar thumb: start drag
        if (totalHeight > height && mouseX >= sbX && mouseX < getX() + width) {
            int thumbHeight = Math.max(8, height * height / totalHeight);
            int maxScroll = totalHeight - height;
            int thumbY = getY() + (maxScroll == 0 ? 0 : scrollOffset * (height - thumbHeight) / maxScroll);
            if (mouseY >= thumbY && mouseY < thumbY + thumbHeight) {
                scrollbarDragging = true;
                dragStartMouseY = mouseY;
                dragStartScrollOffset = scrollOffset;
                return true;
            }
        }

        // Content area: row selection
        int contentRight = getX() + width - scrollbarWidth;
        if (mouseX < getX() || mouseX >= contentRight) return false;

        int relY = (int) mouseY - getY();
        if (relY < 0 || relY >= height) return false;
        int row = (relY + scrollOffset) / rowHeight;
        if (row >= 0 && row < items.size()) {
            int prevSelected = selectedIndex;
            selectedIndex = row;
            if (rowClickHandler != null) {
                rowClickHandler.onRowClick(items.get(row), row, button);
            }
            if (onSelect != null && prevSelected != selectedIndex) {
                onSelect.accept(selectedIndex);
            }
            return true;
        }
        return false;
    }

    @Override
    protected void onDrag(net.minecraft.client.input.MouseButtonEvent event, double dragX, double dragY) {
        double mouseX = event.x();
        double mouseY = event.y();
        if (!scrollbarDragging) return;
        int totalHeight = items.size() * rowHeight;
        int maxScroll = Math.max(0, totalHeight - height);
        int thumbHeight = Math.max(8, height * height / totalHeight);
        int trackHeight = height - thumbHeight;
        if (trackHeight <= 0) return;
        double deltaY = mouseY - dragStartMouseY;
        scrollOffset = (int) Math.clamp(
                dragStartScrollOffset + deltaY * maxScroll / trackHeight,
                0, maxScroll);
    }

    @Override
    public boolean mouseReleased(net.minecraft.client.input.MouseButtonEvent event) {
        double mouseX = event.x();
        double mouseY = event.y();
        int button = event.button();
        if (scrollbarDragging) {
            scrollbarDragging = false;
        }
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (!visible || !active) return false;
        int totalRows = items.size();
        int maxScroll = Math.max(0, totalRows * rowHeight - height);

        scrollOffset = (int) Math.clamp(
                scrollOffset - scrollY * rowHeight * 2,
                0, maxScroll);
        return true;
    }

    // ── Rendering ──

    @Override
    protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        if (!visible) return;

        int contentRight = getX() + width - scrollbarWidth;
        g.enableScissor(getX(), getY(), contentRight, getY() + height);

        int totalRows = items.size();
        int startRow = scrollOffset / rowHeight;
        int visibleRows = (height / rowHeight) + 1;

        this.hoveredIndex = -1;
        for (int i = startRow; i < Math.min(totalRows, startRow + visibleRows); i++) {
            int rowY = getY() + i * rowHeight - scrollOffset;
            boolean selected = i == selectedIndex;
            boolean hovered = mouseX >= getX() && mouseX < contentRight
                    && mouseY >= rowY && mouseY < rowY + rowHeight;
            if (hovered) this.hoveredIndex = i;

            if (selected) {
                g.fill(getX(), rowY, contentRight, rowY + rowHeight, 0x66283550);
                g.fill(getX(), rowY + 1, getX() + 2, rowY + rowHeight - 1, MedievalColors.ACCENT_GOLD);
            } else if (hovered) {
                g.fill(getX(), rowY, contentRight, rowY + rowHeight, 0x33364560);
            }

            renderRow(g, items.get(i), getX() + 2, rowY, i, selected, hovered);
        }

        g.disableScissor();

        RenderUtil.drawScrollbar(g, getX() + width - scrollbarWidth, getY(),
                scrollbarWidth, height, totalRows * rowHeight, scrollOffset);
    }

    /** Render a single row. Override in subclass for custom row layouts. */
    protected abstract void renderRow(GuiGraphicsExtractor g, T item,
                                       int x, int y, int index,
                                       boolean selected, boolean hovered);

    @Override
    protected void updateWidgetNarration(NarrationElementOutput output) {
        output.add(NarratedElementType.USAGE,
                Component.literal("List with " + items.size() + " items"));
    }
}
