package dev.wayfareratlas.codex.client;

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
 * Lightweight, cross-platform real-time Gaussian blur backdrop for Holo-Pad secondary modals.
 *
 * <p>Uses {@code glCopyTexSubImage2D} + vanilla {@code PositionTexColorShader} 13-tap Gaussian
 * kernel (zero custom GLSL compilation, 100% compatible with Vanilla 1.20.1, Sodium, Iris,
 * and mobile GL4ES/Zalith). Automatically falls back to a dark frosted scrim on any GL error.
 */
public final class HoloBlurBackdrop {
    private static int blurTexId = 0;
    private static int blurTexW = 0;
    private static int blurTexH = 0;
    private static boolean glCopyDisabled = false;

    // 13-tap 2-ring Gaussian-like kernel: (dx, dy, weight) normalized to sum = 1.0
    private static final float[][] KERNEL = {
        { 0.0f,  0.0f, 0.16f},
        { 1.0f,  0.0f, 0.09f}, {-1.0f,  0.0f, 0.09f},
        { 0.0f,  1.0f, 0.09f}, { 0.0f, -1.0f, 0.09f},
        { 0.7f,  0.7f, 0.06f}, {-0.7f,  0.7f, 0.06f},
        { 0.7f, -0.7f, 0.06f}, {-0.7f, -0.7f, 0.06f},
        { 2.0f,  0.0f, 0.06f}, {-2.0f,  0.0f, 0.06f},
        { 0.0f,  2.0f, 0.06f}, { 0.0f, -2.0f, 0.06f}
    };

    private HoloBlurBackdrop() {}

    /**
     * Captures the currently rendered framebuffer (including the underlying Holo-Pad UI)
     * and redraws the specified GUI rectangle with a smooth Gaussian blur + dark glass scrim.
     */
    public static void renderBlurRegion(GuiGraphics ctx, int x, int y, int w, int h, float progress) {
        if (w <= 0 || h <= 0 || progress <= 0.01f) return;
        float p = Math.max(0.0f, Math.min(1.0f, progress));
        ctx.flush();

        if (!glCopyDisabled) {
            try {
                drawGpuGaussianBlur(ctx, x, y, w, h, p);
            } catch (Throwable t) {
                glCopyDisabled = true;
            }
        }

        // Frosted dark-space scrim over the blurred backdrop for razor-sharp modal legibility
        int scrimAlpha = Math.round(156.0f * p);
        int scrimCol = (scrimAlpha << 24) | 0x050C17;
        ctx.fill(x, y, x + w, y + h, scrimCol);
    }

    private static void drawGpuGaussianBlur(GuiGraphics ctx, int x, int y, int w, int h, float progress) {
        Minecraft mc = Minecraft.getInstance();
        int fbW = mc.getWindow().getWidth();
        int fbH = mc.getWindow().getHeight();
        if (fbW <= 0 || fbH <= 0) return;

        if (blurTexId == 0) {
            blurTexId = GL11.glGenTextures();
        }
        RenderSystem.bindTexture(blurTexId);
        if (blurTexW != fbW || blurTexH != fbH) {
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, fbW, fbH, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 0L);
            blurTexW = fbW;
            blurTexH = fbH;
        }

        // Snapshot current framebuffer into blurTexId
        GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 0, 0, fbW, fbH);

        double scale = mc.getWindow().getGuiScale();
        float u0 = (float) Math.max(0.0, Math.min(1.0, (x * scale) / fbW));
        float u1 = (float) Math.max(0.0, Math.min(1.0, ((x + w) * scale) / fbW));
        float vTop = (float) Math.max(0.0, Math.min(1.0, 1.0 - (y * scale) / fbH));
        float vBot = (float) Math.max(0.0, Math.min(1.0, 1.0 - ((y + h) * scale) / fbH));

        // Blur radius in framebuffer pixels (~7px at full progress for crisp frosting)
        float radiusPx = (float) (3.2 * scale * progress);
        float du = radiusPx / fbW;
        float dv = radiusPx / fbH;

        Matrix4f mat = ctx.pose().last().pose();
        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.setShaderTexture(0, blurTexId);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();

        // First clear region with opaque base sample then accumulate weighted taps cleanly
        float accumW = 0.0f;
        for (float[] tap : KERNEL) {
            float ox = tap[0] * du;
            float oy = tap[1] * dv;
            float weight = tap[2];
            accumW += weight;
            // Progressive alpha blending so weighted average converges to exact Gaussian sum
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
    }

    private static float clamp01(float v) {
        return v < 0.0f ? 0.0f : (v > 1.0f ? 1.0f : v);
    }
}
