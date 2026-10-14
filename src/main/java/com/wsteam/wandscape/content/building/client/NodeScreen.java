package com.wsteam.wandscape.content.building.client;

import com.wsteam.wandscape.content.building.network.NodeDataPacket;
import com.wsteam.wandscape.content.building.network.RequestGatherTaskPacket;
import com.wsteam.wandscape.content.building.network.TaskQueueDataPacket;
import com.wsteam.wandscape.content.building.network.TaskQueueModifyPacket;
import com.wsteam.wandscape.content.production.client.QuantityStepper;
import com.wsteam.wandscape.foundation.log.Log;
import com.wsteam.wandscape.foundation.log.LogCategory;
import com.wsteam.wandscape.foundation.networking.Net;
import com.wsteam.wandscape.foundation.ui.component.MedievalButton;
import com.wsteam.wandscape.foundation.ui.component.MedievalScreen;
import com.wsteam.wandscape.foundation.ui.component.TaskQueuePanel;
import com.wsteam.wandscape.foundation.ui.theme.MedievalColors;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Right-click panel for node (gather) buildings.
 * Lets the player publish a gather task (harvest count via slider) and
 * cancel queued gather tasks via the {@link TaskQueuePanel}.
 */
public class NodeScreen extends MedievalScreen {

    private static final String TAG = "NodeScreen";

    private static final int PW = 400;
    private static final int PH = 220;
    private static final int LEFT_PW = 240;
    private static final int QUEUE_PW = 152;
    private static final int MAX_HARVESTS = 999;
    private static final int INFO_ROWS = 4;
    private static final int INFO_ROW_H = 12;

    private BlockPos nodePos = BlockPos.ZERO;
    private String element = "";
    private int amountPerHarvest = 1;
    private int channelTicks = 0;

    private int contentX;
    private int controlY;
    private QuantityStepper stepper;
    private MedievalButton submitBtn;
    private TaskQueuePanel taskQueuePanel;

    public NodeScreen() {
        super(Component.literal("Node"), PW, PH);
        this.showCloseButton = true;
        this.showHelpButton = true;
        this.helpDocumentPath = "node_guide";
        this.isBuildingScreen = true;
    }

    public void updateData(NodeDataPacket packet) {
        this.nodePos = packet.nodePos();
        this.element = packet.element();
        this.amountPerHarvest = packet.amountPerHarvest();
        this.channelTicks = packet.channelTicks();
        setCreator(packet.creator());
        setBuildingContext(null, packet.nodePos());
        setTitleBar(com.wsteam.wandscape.foundation.ui.I18n.buildingName(
                packet.buildingTypeId(), packet.buildingTypeId()));
        if (stepper != null) {
            stepper.setTotalMax(MAX_HARVESTS);
        }
        requestQueueRefresh();
    }

    /** Called when a TaskQueueDataPacket arrives from the server. */
    public void updateQueueData(TaskQueueDataPacket packet) {
        if (packet.stationPos().equals(this.nodePos) && taskQueuePanel != null) {
            List<TaskQueuePanel.Entry> entries = new ArrayList<>();
            for (TaskQueueDataPacket.QueueEntry qe : packet.entries()) {
                entries.add(new TaskQueuePanel.Entry(
                        qe.index(), qe.category(), qe.itemOrRecipeId(), qe.quantity(),
                        qe.blueprintId(), qe.summary(), qe.insufficient(), qe.missingElements(),
                        qe.capacityBlocked(), qe.sourceType(), qe.sourceId(), qe.sourceName()));
            }
            taskQueuePanel.setEntries(entries);
            taskQueuePanel.setCurrents(toPanelCurrents(packet.currents()));
        }
    }

    /** Convert the packet's running-task records to the panel's CurrentInfo list. */
    private static List<TaskQueuePanel.CurrentInfo> toPanelCurrents(List<TaskQueueDataPacket.CurrentTask> cts) {
        List<TaskQueuePanel.CurrentInfo> result = new ArrayList<>();
        if (cts == null) return result;
        for (TaskQueueDataPacket.CurrentTask ct : cts) {
            if (ct == null) continue;
            TaskQueueDataPacket.QueueEntry e = ct.entry();
            result.add(new TaskQueuePanel.CurrentInfo(
                    new TaskQueuePanel.Entry(e.index(), e.category(), e.itemOrRecipeId(),
                            e.quantity(), e.blueprintId(), e.summary(), false, List.of(), false,
                            e.sourceType(), e.sourceId(), e.sourceName()),
                    ct.stepIndex(), ct.totalSteps(),
                    ct.channelRemainingTicks(), ct.channelTotalTicks(),
                    ct.pending()));
        }
        return result;
    }

    /** Send a REFRESH request to the server to get the current task queue. */
    private void requestQueueRefresh() {
        if (nodePos == null || nodePos.equals(BlockPos.ZERO)) return;
        Net.toServer(new TaskQueueModifyPacket(nodePos, "refresh", 0));
    }

    private int queueRefreshCounter;

    @Override
    public void tick() {
        super.tick();
        if (taskQueuePanel != null) {
            taskQueuePanel.tickProgress();
            if (++queueRefreshCounter >= 20) {
                queueRefreshCounter = 0;
                requestQueueRefresh();
            }
        }
    }

    @Override
    protected void init() {
        super.init();

        contentX = leftPos + 8;
        int contentY = topPos + headerHeight + 4;
        int contentW = LEFT_PW - 16;

        controlY = contentY + INFO_ROWS * INFO_ROW_H + 8;

        // Harvest-count quantity stepper + publish button
        stepper = new QuantityStepper(contentX, controlY);
        stepper.setTotalMax(MAX_HARVESTS);
        addRenderableWidget(stepper.slider());
        addRenderableWidget(stepper.minusBtn());
        addRenderableWidget(stepper.plusBtn());

        submitBtn = new MedievalButton(contentX + contentW - 70, controlY + 4, 70, 18,
                com.wsteam.wandscape.foundation.ui.I18n.name("gui.wandscape.node.publish_gather", "Publish Gather"),
                this::onSubmit);
        addRenderableWidget(submitBtn);

        // ── Right panel: Task Queue (cancel / reorder gather tasks) ──
        int queuePh = PH - headerHeight - 8 - 24;
        int queueX = leftPos + LEFT_PW + 4;
        int queueY = topPos + headerHeight + 4;
        taskQueuePanel = new TaskQueuePanel(queueX, queueY, QUEUE_PW, queuePh);
        taskQueuePanel.setOnDelete(this::onQueueDelete);
        taskQueuePanel.setOnMoveToTop(this::onQueueMoveToTop);
        taskQueuePanel.setOnMoveToBottom(this::onQueueMoveToBottom);
        taskQueuePanel.setOnCancelGroup(this::onQueueCancelGroup);
        addRenderableWidget(taskQueuePanel);

        if (nodePos != null && !nodePos.equals(BlockPos.ZERO)) {
            requestQueueRefresh();
        }
    }

    @Override
    protected void renderContent(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        int y = topPos + headerHeight + 8;
        drawInfoLine(g, y, i18n("gui.wandscape.node.element", "Element"),
                i18n("element.wandscape." + element, element));
        y += INFO_ROW_H + 4;
        drawInfoLine(g, y, i18n("gui.wandscape.node.per_harvest", "Per Harvest"), String.valueOf(amountPerHarvest));
        y += INFO_ROW_H + 4;
        drawInfoLine(g, y, i18n("gui.wandscape.node.channel", "Channel"),
                i18n("gui.wandscape.node.channel_ticks", "%s ticks", channelTicks));

        // Live totals below the stepper
        int n = stepper != null ? stepper.getValue() : 1;
        String totals = i18n("gui.wandscape.node.total_line", "Total %1$s",
                amountPerHarvest * n);
        g.text(Minecraft.getInstance().font, totals,
                contentX + 2, controlY + 28, MedievalColors.ACCENT_GOLD);
    }

    @Override
    protected void renderForeground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        if (taskQueuePanel != null) {
            taskQueuePanel.extractTooltip(g, mouseX, mouseY);
        }
    }

    private static String i18n(String key, String fallback, Object... args) {
        return com.wsteam.wandscape.foundation.ui.I18n.name(key, fallback, args).getString();
    }

    private void drawInfoLine(GuiGraphicsExtractor g, int y, String label, String value) {
        var font = Minecraft.getInstance().font;
        int cardW = LEFT_PW - 20;
        int cardH = 14;
        g.fill(contentX, y - 1, contentX + cardW, y - 1 + cardH, 0x1A141A28);
        g.fill(contentX, y - 1, contentX + 2, y - 1 + cardH, MedievalColors.BORDER_GOLD);
        g.text(font, label, contentX + 6, y + 2, MedievalColors.TEXT_WARM_WHITE);
        g.text(font, value, contentX + cardW - font.width(value) - 6, y + 2, MedievalColors.ACCENT_GOLD);
    }

    private void onSubmit() {
        int harvests = stepper != null ? stepper.getValue() : 1;
        if (nodePos == null || nodePos.equals(BlockPos.ZERO)) return;
        Log.debug(LogCategory.BUILDING, "ui", "publish gather x{} at {}", harvests, nodePos);
        Net.toServer(new RequestGatherTaskPacket(nodePos, harvests));
        requestQueueRefresh();
    }

    // ── Task queue callbacks ──

    private void onQueueDelete(int index) {
        if (nodePos == null || nodePos.equals(BlockPos.ZERO)) return;
        Log.debug(LogCategory.BUILDING, "ui", "queue delete index={} pos={}", index, nodePos);
        Net.toServer(new TaskQueueModifyPacket(nodePos, "delete", index));
    }

    private void onQueueMoveToTop(int index) {
        if (nodePos == null || nodePos.equals(BlockPos.ZERO)) return;
        Net.toServer(new TaskQueueModifyPacket(nodePos, "move_to_top", index));
    }

    private void onQueueMoveToBottom(int index) {
        if (nodePos == null || nodePos.equals(BlockPos.ZERO)) return;
        Net.toServer(new TaskQueueModifyPacket(nodePos, "move_to_bottom", index));
    }

    private void onQueueCancelGroup(String sourceType, String sourceId) {
        if (nodePos == null || nodePos.equals(BlockPos.ZERO)) return;
        String targetGroup = (sourceType != null ? sourceType : "") + (sourceId != null && !sourceId.isEmpty() ? ":" + sourceId : "");
        Net.toServer(new TaskQueueModifyPacket(nodePos, "cancel_group", 0, targetGroup));
    }
}
