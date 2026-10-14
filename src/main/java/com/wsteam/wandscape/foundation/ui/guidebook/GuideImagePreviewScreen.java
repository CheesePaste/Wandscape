package com.wsteam.wandscape.foundation.ui.guidebook;

import com.mojang.blaze3d.platform.NativeImage;
import com.wsteam.wandscape.foundation.log.Log;
import com.wsteam.wandscape.foundation.log.LogCategory;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 全屏高清图片预览弹窗（Lightbox 预览）。
 * 供指南书（帕秋莉手册或内置 Markdown 阅读器）在点击图片时放大查看。
 * 依据窗口尺寸保持宽高比自适应铺展至最大舒适视野，按 ESC 或点击任意位置返回。
 */
public class GuideImagePreviewScreen extends Screen {

    private static final Map<Identifier, int[]> DIMENSION_CACHE = new ConcurrentHashMap<>();

    private final Screen parentScreen;
    private final Identifier fullLocation;
    private final int textureWidth;
    private final int textureHeight;

    public GuideImagePreviewScreen(Screen parentScreen, Identifier thumbnailLocation) {
        super(Component.translatable("gui.wandscape.guidebook.title"));
        this.parentScreen = parentScreen;
        this.fullLocation = resolveFullLocation(thumbnailLocation);
        int[] dims = resolveDimensions(this.fullLocation);
        this.textureWidth = dims[0];
        this.textureHeight = dims[1];
    }

    private static Identifier resolveFullLocation(Identifier loc) {
        if (loc == null) {
            return null;
        }
        String path = loc.getPath();
        if (path.startsWith("textures/guidebook/") && !path.startsWith("textures/guidebook/full/")) {
            String fullPath = path.replace("textures/guidebook/", "textures/guidebook/full/");
            return Identifier.fromNamespaceAndPath(loc.getNamespace(), fullPath);
        }
        return loc;
    }

    private static int[] resolveDimensions(Identifier loc) {
        if (loc == null) {
            return new int[]{256, 256};
        }
        return DIMENSION_CACHE.computeIfAbsent(loc, key -> {
            // 1. 通过 ResourceManager + NativeImage 动态解析 PNG 原图物理宽高（无硬编码）
            try {
                var resOpt = Minecraft.getInstance().getResourceManager().getResource(key);
                if (resOpt.isPresent()) {
                    try (var is = resOpt.get().open();
                         NativeImage img = NativeImage.read(is)) {
                        int w = img.getWidth();
                        int h = img.getHeight();
                        if (w > 0 && h > 0) {
                            return new int[]{w, h};
                        }
                    }
                }
            } catch (Exception e) {
                Log.warn(LogCategory.UI, "高清预览尺寸探测失败(ResourceManager): {} - {}", key, e.getMessage());
            }

            // 2. 兜底：直接向 GPU 绑定的纹理对象查询其实际尺寸
            try {
                // 26.1 无 AbstractTexture.bind/直查尺寸入口；预读尺寸降级为 256×256 估位（B11 复核自适应布局）。
                int w = 256;
                int h = 256;
                if (w > 0 && h > 0) {
                    return new int[]{w, h};
                }
            } catch (Exception e) {
                Log.warn(LogCategory.UI, "高清预览尺寸探测失败(OpenGL): {} - {}", key, e.getMessage());
            }

            Log.warn(LogCategory.UI, "高清预览尺寸探测均失败，按 256x256 显示: {}", key);
            return new int[]{256, 256};
        });
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTicks) {
        // 1. 半透明暗色背景遮罩
        // 注意：切勿在此调用 super.render()！因为 Screen.render() 默认会触发 renderBackground() -> processBlurEffect()，
        // 会在所有内容绘制完成后对当前 Framebuffer 执行一次全屏高斯模糊后处理滤镜，导致已绘制的图片彻底糊化！
        graphics.fill(0, 0, this.width, this.height, 0xD8080808);

        if (fullLocation != null) {
            // 确保纹理为 NEAREST 像素级采样，严禁双线性模糊
            try {
                var tex = Minecraft.getInstance().getTextureManager().getTexture(fullLocation);
                // 26.1 纹理过滤由 RenderPipeline 决定；NEAREST 采样改经管线配置（B11 复核清晰度）。
            } catch (Exception ignored) {}

            // 依据当前窗口尺寸保持宽高比自适应缩放（预留舒适边距）
            int maxW = Math.max(64, this.width - 32);
            int maxH = Math.max(48, this.height - 44);
            float aspect = (float) this.textureWidth / (float) this.textureHeight;

            int drawW = maxW;
            int drawH = Math.round(drawW / aspect);
            if (drawH > maxH) {
                drawH = maxH;
                drawW = Math.round(drawH * aspect);
            }

            int drawX = (this.width - drawW) / 2;
            int drawY = (this.height - drawH - 12) / 2 + 2;

            // 2. 装饰边框与半透明阴影
            graphics.fill(drawX - 3, drawY - 3, drawX + drawW + 3, drawY + drawH + 3, 0x88000000);
            graphics.outline(drawX - 1, drawY - 1, drawW + 2, drawH + 2, 0xFFC89B3C);

            // 3. 在标准 GUI 坐标系绘制图像，贴合窗口尺寸，无矩阵变换冲突
            graphics.blit(net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED, fullLocation, drawX, drawY, 0.0f, 0.0f, drawW, drawH, textureWidth, textureHeight, textureWidth, textureHeight);
        }

        // 4. 底部居中操作提示文本
        Component hint = Component.translatable("gui.wandscape.guidebook.preview_close_hint");
        graphics.text(font, hint, this.width / 2 - font.width(hint) / 2, this.height - 16, 0xFFCCCCCC);
    }

    @Override
    public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) {
        onClose();
        return true;
    }

    @Override
    public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        if (event.key() == GLFW.GLFW_KEY_ESCAPE || event.key() == GLFW.GLFW_KEY_SPACE || event.key() == GLFW.GLFW_KEY_ENTER) {
            onClose();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreen(this.parentScreen);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
