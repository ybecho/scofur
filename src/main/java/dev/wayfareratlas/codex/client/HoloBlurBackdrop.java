package dev.wayfareratlas.codex.client;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

/**
 * Wide-radius real-time GPU Gaussian blur backdrop for Holo-Pad secondary modals.
 *
 * <p>Uses {@code glCopyTexSubImage2D} + vanilla {@code PositionTexColorShader} with a
 * 3-ring 25-tap Gaussian kernel (zero custom GLSL compilation, compatible with Vanilla 1.20.1,
 * Sodium, Iris, and mobile GL4ES/Zalith). Disables depth testing during the pass so underlying
 * text never bleeds through.
 */
public final class HoloBlurBackdrop {
    private static int blurTexId = 0;
    private static int blurTexW = 0;
    private static int blurTexH = 0;
    private static boolean glCopyDisabled = false;

    // 25-tap 3-ring Gaussian kernel (dx, dy, weight) for wide, creamy optical frosting
    private static final float[][] KERNEL = {
        { 0.0f,  0.0f, 0.12f},
        // Ring 1 (r = 1.0)
        { 1.0f,  0.0f, 0.055f}, {-1.0f,  0.0f, 0.055f},
        { 0.0f,  1.0f, 0.055f}, { 0.0f, -1.0f, 0.055f},
        { 0.71f,  0.71f, 0.045f}, {-0.71f,  0.71f, 0.045f},
        { 0.71f, -0.71f, 0.045f}, {-0.71f, -0.71f, 0.045f},
        // Ring 2 (r = 2.2)
        { 2.2f,  0.0f, 0.036f}, {-2.2f,  0.0f, 0.036f},
        { 0.0f,  2.2f, 0.036f}, { 0.0f, -2.2f, 0.036f},
        { 1.56f,  1.56f, 0.032f}, {-1.56f,  1.56f, 0.032f},
        { 1.56f, -1.56f, 0.032f}, {-1.56f, -1.56f, 0.032f},
        // Ring 3 (r = 3.6)
        { 3.6f,  0.0f, 0.026f}, {-3.6f,  0.0f, 0.026f},
        { 0.0f,  3.6f, 0.026f}, { 0.0f, -3.6f, 0.026f},
        { 2.55f,  2.55f, 0.024f}, {-2.55f,  2.55f, 0.024f},
        { 2.55f, -2.55f, 0.024f}, {-2.55f, -2.55f, 0.024f}
    };

    private HoloBlurBackdrop() {}

    /**
     * Captures the currently rendered framebuffer (including the underlying Holo-Pad UI)
     * and redraws the specified GUI rectangle with wide-radius Gaussian blur + frosted scrim.
     */
    public static void renderBlurRegion(GuiGraphics ctx, int x, int y, int w, int h, float progress) {
        if (w <= 0 || h <= 0 || progress <= 0.01f) return;
        float p = Math.max(0.0f, Math.min(1.0f, progress));
        ctx.flush();

        boolean blurred = false;
        if (!glCopyDisabled) {
            try {
                blurred = drawGpuGaussianBlur(ctx, x, y, w, h, p);
            } catch (Throwable t) {
                glCopyDisabled = true;
            }
        }

        // Deep frosted-space scrim over blurred backdrop (stronger opacity if GPU copy unavailable)
        int scrimAlpha = Math.round((blurred ? 168.0f : 220.0f) * p);
        int scrimCol = (scrimAlpha << 24) | 0x040B16;
        ctx.fill(x, y, x + w, y + h, scrimCol);
    }

    private static boolean drawGpuGaussianBlur(GuiGraphics ctx, int x, int y, int w, int h, float progress) {
        Minecraft mc = Minecraft.getInstance();
        int fbW = mc.getWindow().getWidth();
        int fbH = mc.getWindow().getHeight();
        if (fbW <= 0 || fbH <= 0) return false;

        if (blurTexId == 0) {
            blurTexId = GL11.glGenTextures();
        }
        GlStateManager._activeTexture(org.lwjgl.opengl.GL13.GL_TEXTURE0);
        GlStateManager._bindTexture(blurTexId);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, blurTexId);
        if (blurTexW != fbW || blurTexH != fbH) {
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, fbW, fbH, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 0L);
            blurTexW = fbW;
            blurTexH = fbH;
        }

        // Snapshot currently rendered Holo-Pad UI from active framebuffer
        GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 0, 0, fbW, fbH);

        double scale = mc.getWindow().getGuiScale();
        float u0 = clamp01((float) ((x * scale) / fbW));
        float u1 = clamp01((float) (((x + w) * scale) / fbW));
        float vTop = clamp01((float) (1.0 - (y * scale) / fbH));
        float vBot = clamp01((float) (1.0 - ((y + h) * scale) / fbH));

        // Wide blur step (~4.8 * scale -> outer ring reaches ~17 * scale pixels!)
        float stepPx = (float) (4.8 * scale * progress);
        float du = stepPx / fbW;
        float dv = stepPx / fbH;

        Matrix4f mat = ctx.pose().last().pose();
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.setShaderTexture(0, blurTexId);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();

        float accumW = 0.0f;
        for (float[] tap : KERNEL) {
            float ox = tap[0] * du;
            float oy = tap[1] * dv;
            float weight = tap[2];
            accumW += weight;
            float alpha = Math.min(1.0f, weight / accumW);
            int a = Math.max(1, Math.min(255, Math.round(alpha * 255.0f)));

            float tu0 = clamp01(u0 + ox);
            float tu1 = clamp01(u1 + ox);
            float tvTop = clamp01(vTop + oy);
            float tvBot = clamp01(vBot + oy);

            BufferBuilder bb = Tesselator.getInstance().getBuilder();
            bb.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
            bb.vertex(mat, x, y + h, 0.0f).uv(tu0, tvBot).color(255, 255, 255, a).endVertex();
            bb.vertex(mat, x + w, y + h, 0.0f).uv(tu1, tvBot).color(255, 255, 255, a).endVertex();
            bb.vertex(mat, x + w, y, 0.0f).uv(tu1, tvTop).color(255, 255, 255, a).endVertex();
            bb.vertex(mat, x, y, 0.0f).uv(tu0, tvTop).color(255, 255, 255, a).endVertex();
            BufferUploader.drawWithShader(bb.end());
        }

        RenderSystem.disableBlend();
        RenderSystem.depthMask(true);
        RenderSystem.enableDepthTest();
        return true;
    }

    private static float clamp01(float v) {
        return v < 0.0f ? 0.0f : (v > 1.0f ? 1.0f : v);
    }
}
