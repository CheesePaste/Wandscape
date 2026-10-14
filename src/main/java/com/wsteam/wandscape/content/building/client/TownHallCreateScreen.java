package com.wsteam.wandscape.content.building.client;
import com.wsteam.wandscape.foundation.networking.Net;
import com.wsteam.wandscape.foundation.ui.panel.WandscapePanelState;
import com.wsteam.wandscape.foundation.ui.util.CursorGrab;

import com.wsteam.wandscape.content.colony.network.ColonyCreateRequestPacket;
import com.wsteam.wandscape.foundation.ui.I18n;
import com.wsteam.wandscape.foundation.ui.component.MedievalScreen;
import com.wsteam.wandscape.foundation.ui.theme.MedievalColors;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

/**
 * "Name your colony" screen shown when an intact town hall is right-clicked
 * but no colony exists yet. Entering a name and confirming sends a
 * {@link ColonyCreateRequestPacket} to the server, which creates the colony
 * (reusing the {@code /wandscape colony create} logic) and links the town hall.
 */
public class TownHallCreateScreen extends MedievalScreen {

    private static final int PW = 300;
    private static final int PH = 150;

    private final BlockPos townHallAnchor;

    private EditBox nameBox;
    private String pendingName = "";
    private boolean confirmed = false;

    public TownHallCreateScreen(BlockPos townHallAnchor, String creator) {
        super(Component.literal("Create Town"), PW, PH);
        setTitleBar(I18n.name("gui.wandscape.townhall_create.title", "创建魔法小镇"));
        this.showCloseButton = true;
        this.townHallAnchor = townHallAnchor;
        setCreator(creator);
    }

    @Override
    protected void init() {
        super.init();
        int cx = leftPos + PW / 2;
        int ebY = topPos + headerHeight + 26;

        nameBox = new EditBox(font, cx - 90, ebY, 180, font.lineHeight + 4,
                I18n.name("gui.wandscape.townhall_create.name_label", "魔法小镇名称"));
        nameBox.setMaxLength(30);
        nameBox.setBordered(false);
        nameBox.setTextColor(MedievalColors.TEXT_WARM_WHITE);
        nameBox.setTextColorUneditable(MedievalColors.TEXT_MUTED);
        nameBox.setCanLoseFocus(false);

        String defaultName = I18n.name("gui.wandscape.townhall_create.default_name", "魔法小镇").getString();
        nameBox.setValue(defaultName);
        nameBox.setHighlightPos(0);
        pendingName = defaultName;

        addRenderableWidget(nameBox);
        setFocused(nameBox);
    }

    private void confirm() {
        if (confirmed) return;
        String name = pendingName != null ? pendingName.trim() : "";
        if (name.isEmpty()) {
            name = I18n.name("gui.wandscape.townhall_create.default_name", "魔法小镇").getString();
        }
        confirmed = true;
        Net.toServer(new ColonyCreateRequestPacket(townHallAnchor, name));
        this.onClose();
    }

    @Override
    public void onClose() {
        if (!confirmed) {
            String name = pendingName != null ? pendingName.trim() : "";
            if (name.isEmpty()) {
                name = I18n.name("gui.wandscape.townhall_create.default_name", "魔法小镇").getString();
            }
            confirmed = true;
            Net.toServer(new ColonyCreateRequestPacket(townHallAnchor, name));
        }
        super.onClose();
        // 确保清理建造栏和子模式，防止关闭弹窗后因光标抬起与建造栏开启导致 WASD / 视角冻结
        com.wsteam.wandscape.foundation.ui.panel.WandscapePanelState.closeBuildingBar();
        com.wsteam.wandscape.foundation.ui.panel.WandscapePanelState.exitCurrentSubMode();
        if (com.wsteam.wandscape.foundation.ui.panel.WandscapePanelState.isPanelOpen()) {
            com.wsteam.wandscape.foundation.ui.panel.WandscapePanelState.setSubMode(
                    com.wsteam.wandscape.foundation.ui.panel.WandscapePanelState.SubMode.NONE);
        }
        com.wsteam.wandscape.foundation.ui.panel.WandscapePanelState.syncCursorToState();
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.mouseHandler != null && !com.wsteam.wandscape.foundation.ui.panel.WandscapePanelState.isCursorLifted()) {
            CursorGrab.grab(mc);
        }
    }

    @Override
    public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        if (event.key() == org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER
                || event.key() == org.lwjgl.glfw.GLFW.GLFW_KEY_KP_ENTER
                || event.key() == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE) {
            confirm();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == 0 && isConfirmHit(event.x(), event.y())) {
            confirm();
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    private boolean isConfirmHit(double mx, double my) {
        int cx = leftPos + PW / 2;
        int bw = 120, bh = 24;
        int bx = cx - bw / 2;
        int by = topPos + headerHeight + 74;
        return isInRect(mx, my, bx, by, bw, bh);
    }

    @Override
    protected void renderContent(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        int cx = leftPos + PW / 2;

        // Title / instruction
        String title = I18n.name("gui.wandscape.townhall_create.prompt",
                "你的市政厅已建成，但还没有魔法小镇").getString();
        g.text(font, title, cx - font.width(title) / 2,
                topPos + headerHeight + 10, MedievalColors.TEXT_WARM_WHITE);

        // Name input field (inset)
        int ebX = cx - 92;
        int ebY = topPos + headerHeight + 24;
        int ebW = 184;
        int ebH = font.lineHeight + 6;
        drawInsetField(g, ebX, ebY, ebW, ebH);
        if (nameBox != null && nameBox.isFocused()) {
            g.fill(ebX, ebY, ebX + ebW, ebY + 1, MedievalColors.BORDER_GOLD_BRIGHT);
            g.fill(ebX, ebY + ebH - 1, ebX + ebW, ebY + ebH, MedievalColors.BORDER_GOLD_BRIGHT);
            g.fill(ebX, ebY, ebX + 1, ebY + ebH, MedievalColors.BORDER_GOLD_BRIGHT);
            g.fill(ebX + ebW - 1, ebY, ebX + ebW, ebY + ebH, MedievalColors.BORDER_GOLD_BRIGHT);
        }

        // Hint
        String hint = I18n.name("gui.wandscape.townhall_create.name_hint", "输入魔法小镇名称").getString();
        g.text(font, hint, cx - font.width(hint) / 2, ebY + font.lineHeight + 14,
                MedievalColors.TEXT_MUTED);

        // Confirm button
        int bw = 120, bh = 24;
        int bx = cx - bw / 2;
        int by = topPos + headerHeight + 72;
        boolean hover = isInRect(mouseX, mouseY, bx, by, bw, bh);
        drawMinimalBox(g, bx, by, bw, bh, !pendingName.trim().isEmpty() && hover, hover);
        String label = I18n.name("gui.wandscape.townhall_create.create", "创建").getString();
        g.text(font, label, cx - font.width(label) / 2,
                by + (bh - font.lineHeight) / 2, hover ? MedievalColors.ACCENT_GOLD : MedievalColors.TEXT_WARM_WHITE);
    }

    @Override
    public void tick() {
        super.tick();
        if (nameBox != null) {
            String current = nameBox.getValue();
            if (!current.equals(pendingName)) {
                pendingName = current;
            }
        }
    }
}
