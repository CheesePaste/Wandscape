package com.wsteam.wandscape.foundation.ui.guidebook;
import com.wsteam.wandscape.foundation.ui.panel.WandscapePanelState;

import com.wsteam.wandscape.foundation.log.Log;
import com.wsteam.wandscape.foundation.ui.I18n;
import com.wsteam.wandscape.foundation.ui.component.MedievalButton;
import com.wsteam.wandscape.foundation.ui.component.MedievalScreen;
import com.wsteam.wandscape.foundation.ui.markdown.navigation.DocumentHistoryStack;
import com.wsteam.wandscape.foundation.ui.markdown.widget.MarkdownRenderWidget;
import net.minecraft.util.Util;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.net.URI;
import java.net.URISyntaxException;

/**
 * Interactive Markdown Guide Screen supporting inter-document navigation,
 * browser-like back/forward history stack, and ESC key press interception.
 */
public class GuidebookScreen extends MedievalScreen {

    private final Screen parentScreen;
    private final DocumentHistoryStack historyStack;
    private MarkdownRenderWidget markdownWidget;

    private MedievalButton btnBack;
    private MedievalButton btnForward;

    /**
     * @param initialDocPath 页名（条目 id / 别名 / 分类页 / 空串＝着陆页）；由 {@link GuidePages}
     *                       解析，构造时不做 IO——正文在 {@link #init()} 里按页 id 现取。
     */
    public GuidebookScreen(Screen parentScreen, String initialDocPath) {
        super(I18n.name("gui.wandscape.guidebook.title", "Wandscape 指南书"), 320, 230);
        this.parentScreen = parentScreen;
        this.historyStack = new DocumentHistoryStack(GuidePages.canonical(initialDocPath));
        this.showCloseButton = true;
        this.titleXOffset = 52;
        setTitleBar(I18n.name("gui.wandscape.guidebook.titlebar", "Wandscape 指南书"));
    }

    @Override
    protected void init() {
        super.init();

        int navY = topPos + (headerHeight - 14) / 2;

        // Navigation Back button ◄ (positioned top left inside header)
        btnBack = new MedievalButton(leftPos + 6, navY, 20, 14, Component.literal("◄"), this::handleGoBack);
        addRenderableWidget(btnBack);

        // Navigation Forward button ►
        btnForward = new MedievalButton(leftPos + 28, navY, 20, 14, Component.literal("►"), this::handleGoForward);
        addRenderableWidget(btnForward);

        int contentX = leftPos + 6;
        int contentY = topPos + headerHeight + 4;
        int contentW = panelWidth - 12;
        int contentH = panelHeight - headerHeight - 10;

        String content = GuidePages.load(historyStack.getCurrentDocument());

        markdownWidget = new MarkdownRenderWidget(contentX, contentY, contentW, contentH, content);
        markdownWidget.setActionClickListener(this::handleLinkAction);

        addRenderableWidget(markdownWidget);

        applyDocumentTitle(content);
        updateNavigationState();
    }

    private void handleGoBack() {
        if (historyStack.canGoBack()) {
            String prevDoc = historyStack.goBack();
            loadDocument(prevDoc);
        }
    }

    private void handleGoForward() {
        if (historyStack.canGoForward()) {
            String nextDoc = historyStack.goForward();
            loadDocument(nextDoc);
        }
    }

    private void handleLinkAction(String action) {
        if (action == null || action.isBlank()) {
            return;
        }

        String target = action.trim();

        // 1. Game action link (action:...)
        if (target.startsWith("action:")) {
            handleGameAction(target);
            return;
        }

        // 2. External URL — open in the OS browser through the vanilla confirmation screen
        if (isExternalUrl(target)) {
            try {
                URI uri = Util.parseAndValidateUntrustedUri(target);
                ConfirmLinkScreen.confirmLinkNow(this, uri, false);
            } catch (URISyntaxException e) {
                Log.warn("Guide", "Ignore invalid external link: {}", target);
            }
            return;
        }

        // 3. In-page anchor (#xxx) — not supported, gracefully ignored
        if (target.startsWith("#")) {
            return;
        }

        // 4. Document reference (doc_id.md / bare doc_id / legacy guide:doc_id / category:<id>）。
        //    归一化后再进历史栈：`x.md`、`x` 与全路径归一后是同一页，否则会变成三条历史。
        navigateTo(target);
    }

    /** 打开一页：归一化页名 → 取正文 → 建历史 → 刷新标题与翻页按钮。 */
    private void navigateTo(String rawPage) {
        String canonical = GuidePages.canonical(rawPage);
        historyStack.navigateTo(canonical);
        loadDocument(canonical);
    }

    private void handleGameAction(String action) {
        if ("action:wandscape:overview_mode".equals(action)) {
            this.onClose();
            com.wsteam.wandscape.foundation.ui.panel.WandscapePanelState.openPanel();
            com.wsteam.wandscape.foundation.ui.panel.WandscapePanelState.enterSubMode(
                    com.wsteam.wandscape.foundation.ui.panel.WandscapePanelState.SubMode.OVERVIEW);
        } else {
            Log.info("Guide", "Received game action link: {}", action);
        }
    }

    /** Whether a link target is an external URL with a known scheme (http/https/mailto/ftp/file). */
    private static boolean isExternalUrl(String target) {
        int colon = target.indexOf(':');
        if (colon <= 0) {
            return false; // no scheme prefix → not a URL
        }
        String scheme = target.substring(0, colon).toLowerCase();
        return scheme.equals("http") || scheme.equals("https")
                || scheme.equals("mailto") || scheme.equals("ftp")
                || scheme.equals("file");
    }

    private void loadDocument(String docPath) {
        String mdContent = GuidePages.load(docPath);
        if (markdownWidget != null) {
            markdownWidget.setMarkdown(mdContent);
        }
        applyDocumentTitle(mdContent);
        updateNavigationState();
    }

    /** 标题栏跟着页面走（着陆页是书名、分类页是分类名、条目页是条目名），放不下就截断。 */
    private void applyDocumentTitle(String markdown) {
        String pageTitle = GuidePages.title(markdown);
        Component title = pageTitle != null && !pageTitle.isBlank()
                ? Component.literal(pageTitle)
                : I18n.name("gui.wandscape.guidebook.titlebar", "Wandscape 指南书");
        int maxWidth = Math.max(40, panelWidth - titleXOffset - closeBtnW - 12);
        setTitleBar(Component.literal(font.plainSubstrByWidth(title.getString(), maxWidth)));
    }

    private void updateNavigationState() {
        if (btnBack != null) {
            btnBack.active = historyStack.canGoBack();
        }
        if (btnForward != null) {
            btnForward.active = historyStack.canGoForward();
        }
    }

    /**
     * Whether this guide is currently showing the given document path.
     * Used by the spline editor to detect its own guide (for H-toggle/ESC close).
     */
    public boolean isShowingDocument(String docPath) {
        if (historyStack == null || docPath == null) {
            return false;
        }
        // 两边都归一化：调用方写 `road_spline`、这里存的是它解析出的条目 id，直接比字符串会永远不相等
        return GuidePages.canonical(docPath).equals(historyStack.getCurrentDocument());
    }

    @Override
    public void onClose() {
        if (parentScreen != null && minecraft != null) {
            minecraft.setScreen(parentScreen);
        } else {
            super.onClose();
        }
    }

    @Override
    public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        int keyCode = event.key();
        int scanCode = event.scancode();
        int modifiers = event.modifiers();
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE) {
            this.onClose();
            return true; // Intercept ESC key press event, prevent event pass-through to parent screen
        }
        return super.keyPressed(event);
    }
}
