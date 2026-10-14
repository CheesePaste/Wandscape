package com.wsteam.wandscape.content.building.client;

import com.wsteam.wandscape.content.building.network.BuildingInfoPacket;
import com.wsteam.wandscape.content.element.data.ElementType;
import com.wsteam.wandscape.foundation.log.Log;
import com.wsteam.wandscape.foundation.ui.I18n;
import com.wsteam.wandscape.foundation.ui.component.MedievalButton;
import com.wsteam.wandscape.foundation.ui.component.MedievalScreen;
import com.wsteam.wandscape.foundation.ui.theme.MedievalColors;
import com.wsteam.wandscape.foundation.ui.theme.WandscapeTheme;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.List;
import java.util.Map;
/**
 * Generic right-click info panel for tourist-building categories without a
 * dedicated screen (service non-hotel / relax / decoration / atm). Panel size
 * matches the town-hall UI (300×230).
 */
public class BuildingInfoScreen extends MedievalScreen {

    private static final String TAG = "BuildingInfoScreen";
    private static final int PW = 300;
    private static final int PH = 230;
    private static final int ICON_SIZE = 16;
    private static final int ROW_H = 18;

    private final String buildingTypeId;
    private final String category;
    private final Map<String, Integer> elementOutput;
    private final int energyPerUse;
    private final int energyRestore;
    private final int interactionDurationTicks;

    public BuildingInfoScreen(BuildingInfoPacket packet) {
        super(Component.literal("Info"), PW, PH);
        setTitleBar(I18n.buildingName(packet.buildingTypeId(), packet.buildingTypeId()));
        this.showCloseButton = true;
        this.buildingTypeId = packet.buildingTypeId();
        this.category = packet.category();
        this.elementOutput = packet.elementOutput();
        this.energyPerUse = packet.energyPerUse();
        this.energyRestore = packet.energyRestore();
        this.interactionDurationTicks = packet.interactionDurationTicks();
        setCreator(packet.creator());
        setBuildingContext(null, packet.pos());
    }

    @Override
    protected void init() {
        super.init();
        addRenderableWidget(new MedievalButton(
                leftPos + PW - 54, topPos + PH - 22, 46, 16,
                I18n.name("gui.wandscape.common.close", "Close"), this::onClose));
    }

    @Override
    protected void renderContent(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        var font = Minecraft.getInstance().font;
        int x = leftPos + 16;
        int y = topPos + headerHeight + 12;

        switch (category) {
            case "service" -> renderService(g, font, x, y);
            case "relax" -> renderRelax(g, font, x, y);
            case "decoration" -> renderIntro(g, font, x, y, "gui.wandscape.info.decoration_intro");
            case "atm" -> renderIntro(g, font, x, y, "gui.wandscape.info.atm_intro");
            default -> Log.warn(TAG, "Unexpected category '{}' for building {}", category, buildingTypeId);
        }
    }

    private void renderService(GuiGraphicsExtractor g, Font font, int x, int y) {
        g.text(font, i18n("gui.wandscape.info.element_output", "Element Output"),
                x, y, MedievalColors.ACCENT_GOLD);
        y += 14;

        for (ElementType type : ElementType.values()) {
            Integer amount = elementOutput.get(type.getId());
            if (amount == null || amount <= 0) continue;

            int rowCardX = leftPos + 14;
            int rowCardW = PW - 28;
            g.fill(rowCardX, y, rowCardX + rowCardW, y + ROW_H - 2, 0x22121724);
            g.fill(rowCardX, y, rowCardX + 2, y + ROW_H - 2, WandscapeTheme.elementColor(type.getId()));

            // Same element icon texture + tint as the warehouse panel
            WandscapeTheme.drawIcon(g, WandscapeTheme.elementIcon(type.getId()),
                    x + 2, y + 1, ICON_SIZE, ICON_SIZE, WandscapeTheme.elementColor(type.getId()));

            Component name = I18n.name("element.wandscape." + type.getId(), capitalize(type.getId()));
            g.text(font, name, x + ICON_SIZE + 6, y + 4, MedievalColors.TEXT_WARM_WHITE);

            String amountStr = "+" + amount;
            int amountWidth = font.width(amountStr);
            g.text(font, amountStr, leftPos + PW - 22 - amountWidth, y + 4,
                    MedievalColors.ACCENT_GOLD);

            y += ROW_H;
            if (y > topPos + PH - 58) break; // keep room for the two stat lines + creator
        }

        y += 6;
        drawInfoLine(g, font, x, y, i18n("gui.wandscape.info.energy_cost", "Energy Cost"),
                String.valueOf(energyPerUse));
        y += 20;
        drawInfoLine(g, font, x, y, i18n("gui.wandscape.info.duration", "Duration"),
                formatDuration(interactionDurationTicks));
    }

    private void renderRelax(GuiGraphicsExtractor g, Font font, int x, int y) {
        drawInfoLine(g, font, x, y, i18n("gui.wandscape.info.energy_restore", "Energy Restore"),
                String.valueOf(energyRestore));
        y += 20;
        drawInfoLine(g, font, x, y, i18n("gui.wandscape.info.duration", "Duration"),
                formatDuration(interactionDurationTicks));
    }

    private void renderIntro(GuiGraphicsExtractor g, Font font, int x, int y, String key) {
        String text = I18n.name(key, "").getString();
        List<FormattedCharSequence> lines = font.split(Component.literal(text), PW - 32);
        for (FormattedCharSequence line : lines) {
            g.text(font, line, x, y, MedievalColors.TEXT_WARM_WHITE);
            y += 12;
            if (y > topPos + PH - 40) break;
        }
    }

    private void drawInfoLine(GuiGraphicsExtractor g, Font font, int x, int y, String label, String value) {
        int cardX = leftPos + 14;
        int cardW = PW - 28;
        int cardH = 16;
        g.fill(cardX, y - 2, cardX + cardW, y - 2 + cardH, 0x1A141A28);
        g.fill(cardX, y - 2, cardX + 2, y - 2 + cardH, MedievalColors.BORDER_GOLD);
        g.text(font, label, cardX + 8, y + 2, MedievalColors.TEXT_WARM_WHITE);
        g.text(font, value, cardX + cardW - font.width(value) - 8, y + 2, MedievalColors.ACCENT_GOLD);
    }

    private static String i18n(String key, String fallback, Object... args) {
        return I18n.name(key, fallback, args).getString();
    }

    private static String capitalize(String s) {
        if (s.isEmpty()) return s;
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static String formatDuration(int ticks) {
        if (ticks <= 0) return "—";
        return String.format("%.1fs", ticks / 20.0);
    }
}
