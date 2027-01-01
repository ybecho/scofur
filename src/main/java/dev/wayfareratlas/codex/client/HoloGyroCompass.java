package dev.wayfareratlas.codex.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.wayfareratlas.WayfarerAtlasClientMod;
import dev.wayfareratlas.config.MapThemeStyle;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * Floating Holographic Gyroscope Compass (HUD) + Clean 3D Target Beacon (World).
 *
 * <ul>
 *   <li><b>Auto-appear / auto-hide</b>: stays completely hidden when idle; smoothly fades in
 *       whenever a manual right-click navigation target OR Lore Radar signal is active.</li>
 *   <li><b>Gyroscope 3D Arrow (no clunky height text)</b>: rotates smoothly by relative yaw and
 *       tilts/shifts its inner gimbal ring by vertical pitch, morphing cleanly into an up/down
 *       gyro-pointer when standing directly beneath/above the target.</li>
 *   <li><b>GL4ES mobile-safe</b>: 100% pure {@code QUADS} with {@code RenderSystem.disableCull()}.</li>
 * </ul>
 */
public final class HoloGyroCompass {
    private static float smoothAlpha = 0.0f;
    private static long lastFrameNs = 0L;
    private static String lastLabel = "";
    private static boolean lastIsNav = true;
    private static String lastDistText = "";
    private static float smoothYaw = 0.0f;
    private static float smoothPitch = 0.0f;
    private static boolean smoothVertical = false;
    private static boolean hasInitAngles = false;

    private HoloGyroCompass() {}

    /** Renders the floating top-center Holographic Gyroscope Compass when a target or radar signal is active. */
    public static void renderHud(GuiGraphics ctx, Minecraft mc) {
        if (mc == null || mc.player == null || mc.level == null || mc.options.hideGui) {
            return;
        }
        long nowNs = System.nanoTime();
        float dt = (lastFrameNs == 0L) ? 0.016f : Mth.clamp((nowNs - lastFrameNs) / 1_000_000_000.0f, 0.001f, 0.1f);
        lastFrameNs = nowNs;

        boolean navActive = WayfarerAtlasClientMod.isNavActive();
        boolean radarActive = WayfarerAtlasClientMod.isRadarVisible();
        boolean wantVisible = navActive || radarActive;

        float targetAlpha = wantVisible ? 1.0f : 0.0f;
        float speed = wantVisible ? 5.5f : 3.8f;
        smoothAlpha = Mth.clamp(smoothAlpha + (targetAlpha - smoothAlpha) * Math.min(1.0f, dt * speed), 0.0f, 1.0f);
        if (smoothAlpha < 0.015f) {
            hasInitAngles = false;
            return;
        }

        double dirX = 0.0, dirY = 0.0, dirZ = 0.0;
        boolean crossDim = false;
        if (navActive) {
            lastIsNav = true;
            lastLabel = WayfarerAtlasClientMod.getNavLabel();
            String curDim = mc.level.dimension().location().toString();
            String navDim = WayfarerAtlasClientMod.getNavDimension();
            if (navDim != null && !navDim.isBlank() && !navDim.equals(curDim)) {
                crossDim = true;
                lastDistText = "其他维度";
            } else {
                double dx = (WayfarerAtlasClientMod.getNavX() + 0.5) - mc.player.getX();
                double dy = (WayfarerAtlasClientMod.getNavY() + 0.5) - (mc.player.getY() + 1.2);
                double dz = (WayfarerAtlasClientMod.getNavZ() + 0.5) - mc.player.getZ();
                double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
                lastDistText = Math.max(1, (int) Math.round(dist)) + "m";
                if (dist > 1e-4) {
                    dirX = dx / dist;
                    dirY = dy / dist;
                    dirZ = dz / dist;
                }
            }
        } else if (radarActive) {
            lastIsNav = false;
            lastLabel = WayfarerAtlasClientMod.getRadarLabel();
            lastDistText = Math.max(1, (int) Math.round(WayfarerAtlasClientMod.getRadarDist())) + "m";
            dirX = WayfarerAtlasClientMod.getRadarDirX();
            dirY = WayfarerAtlasClientMod.getRadarDirY();
            dirZ = WayfarerAtlasClientMod.getRadarDirZ();
        }

        // Compute relative yaw (0 = straight ahead, +PI/2 = right, -PI/2 = left) and vertical pitch
        double horizLen = Math.hypot(dirX, dirZ);
        float targetPitch = (float) Math.atan2(dirY, Math.max(1e-4, horizLen));
        // Minecraft yaw: 0 = +Z (South), 90 = -X (West), 180 = -Z (North), -90 = +X (East)
        // Forward vector = (-sin(yaw), cos(yaw)), Right vector = (-cos(yaw), -sin(yaw))
        double yawRad = Math.toRadians(mc.player.getYRot());
        double fwdX = -Math.sin(yawRad);
        double fwdZ = Math.cos(yawRad);
        double rightX = -Math.cos(yawRad);
        double rightZ = -Math.sin(yawRad);
        double relFwd = dirX * fwdX + dirZ * fwdZ;
        double relRight = dirX * rightX + dirZ * rightZ;
        float targetRelYaw = (float) Math.atan2(relRight, relFwd);

        boolean verticalNow = !crossDim && horizLen < 0.22 && Math.abs(dirY) > 0.55;
        smoothVertical = verticalNow;
        if (!hasInitAngles) {
            smoothYaw = targetRelYaw;
            smoothPitch = targetPitch;
            hasInitAngles = true;
        } else {
            float dYaw = targetRelYaw - smoothYaw;
            while (dYaw > (float) Math.PI) dYaw -= (float) (Math.PI * 2.0);
            while (dYaw < -(float) Math.PI) dYaw += (float) (Math.PI * 2.0);
            float k = Math.min(1.0f, dt * 12.0f);
            smoothYaw += dYaw * k;
            smoothPitch += (targetPitch - smoothPitch) * k;
        }

        Font font = mc.font;
        int screenW = mc.getWindow().getGuiScaledWidth();
        MapThemeStyle theme = MapThemeStyle.current();
        int accentRgb = lastIsNav ? (theme.accentRgb & 0xFFFFFF) : 0x56F2C4;
        int secRgb = lastIsNav ? 0xF5CD5F : 0x76ECFF;

        String tag = lastIsNav ? "GYRO NAV // 目标导航" : "SIGNAL // 感应雷达";
        String mainLine = (lastLabel == null || lastLabel.isBlank() ? "目标" : lastLabel) + "  ·  " + lastDistText;
        int tagW = Math.round(font.width(tag) * 0.72f);
        int mainW = Math.round(font.width(mainLine) * 0.94f);
        int textW = Math.max(tagW, mainW);

        int dialSize = 24;
        int pillW = Math.max(138, Math.min(256, dialSize + 18 + textW + 10));
        int pillH = 28;
        int px = (screenW - pillW) / 2;
        int py = 8 - Math.round((1.0f - smoothAlpha) * 10.0f);

        int bgAlpha = Math.round(0xB8 * smoothAlpha);
        int rimAlpha = Math.round(0xD8 * smoothAlpha);
        int textAlpha = Math.round(0xFF * smoothAlpha);
        if (textAlpha < 8) return;

        // Translucent rounded holographic shell
        UiStyle.fillRoundedRect(ctx, px, py, pillW, pillH, 6, (bgAlpha << 24) | (theme.shellBg & 0xFFFFFF));
        UiStyle.outlineRoundedRect(ctx, px, py, pillW, pillH, 6, (rimAlpha << 24) | accentRgb);

        // Left Gyroscope Dial (GPU batched single drawcall)
        float cx = px + 16.0f;
        float cy = py + pillH * 0.5f;
        double timeSec = nowNs * 1.0e-9;
        drawGyroDial(ctx, cx, cy, smoothYaw, smoothPitch, smoothVertical, crossDim, accentRgb, secRgb, smoothAlpha, timeSec);

        // Right Telemetry Text
        int tx = px + 34;
        int tagCol = (Math.round(0xDD * smoothAlpha) << 24) | accentRgb;
        int mainCol = (textAlpha << 24) | 0xF4FCFF;
        UiStyle.drawScaledString(ctx, font, tag, tx, py + 4.5f, 0.72f, tagCol);
        String clipped = trimToWidth(font, mainLine, pillW - 42, 0.94f);
        UiStyle.drawScaledString(ctx, font, clipped, tx, py + 14.0f, 0.94f, mainCol);
    }

    private static void drawGyroDial(GuiGraphics ctx, float cx, float cy,
                                     float relYaw, float pitch, boolean verticalOnly, boolean crossDim,
                                     int accentRgb, int secRgb, float alpha, double timeSec) {
        UiStyle.StarBatch b = new UiStyle.StarBatch(ctx);
        int outerRingCol = (Math.round(0x88 * alpha) << 24) | accentRgb;
        int innerRingCol = (Math.round(0x55 * alpha) << 24) | accentRgb;

        // Outer gyro ring + 4 cardinal micro-ticks
        float outerR = 10.2f;
        b.ring(cx, cy, outerR, 20, 1.1f, outerRingCol);
        for (int i = 0; i < 4; i++) {
            double ang = i * (Math.PI * 0.5) + timeSec * 0.35;
            float x0 = cx + (float) (Math.cos(ang) * (outerR - 1.5f));
            float y0 = cy + (float) (Math.sin(ang) * (outerR - 1.5f));
            float x1 = cx + (float) (Math.cos(ang) * (outerR + 1.4f));
            float y1 = cy + (float) (Math.sin(ang) * (outerR + 1.4f));
            b.line(x0, y0, x1, y1, 1.0f, outerRingCol);
        }

        if (crossDim) {
            // Subtle pulsing center diamond for cross-dimension target
            float pulse = 3.2f + 1.0f * (float) Math.sin(timeSec * 4.0);
            int c = (Math.round(0xEE * alpha) << 24) | secRgb;
            b.quad(cx, cy - pulse, cx + pulse, cy, cx, cy + pulse, cx - pulse, cy, c);
            b.flush();
            return;
        }

        // Pitch-tilted inner gimbal ring (shifts smoothly up when target is above, down when below)
        float sinP = (float) Math.sin(pitch);
        float cosP = Math.max(0.35f, (float) Math.cos(pitch));
        float gimbalY = cy - sinP * 3.8f;
        b.ring(cx, gimbalY, 6.2f * (0.72f + 0.28f * cosP), 16, 0.9f, innerRingCol);

        // Elevation arc glow on top (above) or bottom (below) when pitch is noticeable
        if (Math.abs(sinP) > 0.24f) {
            int elevRgb = sinP > 0 ? 0xF8D868 : 0x56E8FF;
            int elevCol = (Math.round(0xCC * Math.min(1.0f, Math.abs(sinP)) * alpha) << 24) | elevRgb;
            float arcY = sinP > 0 ? (cy - outerR - 1.4f) : (cy + outerR + 1.4f);
            b.line(cx - 4.0f, arcY, cx + 4.0f, arcY, 1.6f, elevCol);
        }

        int arrowFill = (Math.round(0xF0 * alpha) << 24) | (Math.abs(sinP) > 0.45f ? secRgb : accentRgb);
        int arrowCore = (Math.round(0xFF * alpha) << 24) | 0xFFFFFF;

        if (verticalOnly) {
            // Target is nearly directly above/below: clean vertical 3D gyro-chevron (up or down)
            float s = sinP >= 0 ? -1.0f : 1.0f;
            float pulse = (float) Math.sin(timeSec * 6.0) * 1.2f;
            float ay = cy + s * pulse;
            b.quad(cx, ay + s * 6.2f, cx + 5.2f, ay - s * 2.2f, cx, ay - s * 0.2f, cx - 5.2f, ay - s * 2.2f, arrowFill);
            b.line(cx - 3.4f, ay - s * 4.4f, cx, ay - s * 1.6f, 1.3f, arrowCore);
            b.line(cx + 3.4f, ay - s * 4.4f, cx, ay - s * 1.6f, 1.3f, arrowCore);
        } else {
            // Rotating 3D gyroscope chevron arrow pointing in exact relative yaw,
            // naturally foreshortened & vertically shifted by pitch!
            float sinY = (float) Math.sin(relYaw);
            float cosY = (float) Math.cos(relYaw);
            // Screen coordinates: forward (relYaw=0) is UP (0, -1), right (+PI/2) is (+1, 0)
            float fx = sinY;
            float fy = -cosY;
            float rx = cosY;
            float ry = sinY;

            float tipLen = 7.4f * (0.68f + 0.32f * cosP);
            float tailLen = 4.6f * (0.68f + 0.32f * cosP);
            float wingW = 4.5f;

            float tipX = cx + fx * tipLen;
            float tipY = gimbalY + fy * tipLen;
            float leftX = cx - fx * tailLen - rx * wingW;
            float leftY = gimbalY - fy * tailLen - ry * wingW;
            float rightX = cx - fx * tailLen + rx * wingW;
            float rightY = gimbalY - fy * tailLen + ry * wingW;
            float notchX = cx - fx * (tailLen * 0.32f);
            float notchY = gimbalY - fy * (tailLen * 0.32f);

            // Crisp twin-wing holographic chevron quad
            b.quad(tipX, tipY, rightX, rightY, notchX, notchY, leftX, leftY, arrowFill);
            // Bright nose highlight
            b.line(notchX, notchY, tipX, tipY, 1.25f, arrowCore);
        }
        b.flush();
    }

    /**
     * Renders a clean, translucent 3D holographic target diamond + soft vertical alignment shaft
     * right at the active manual navigation target (within 64 blocks) so the exact 3D spot is
     * unmistakable when arriving at the horizontal coordinates — zero ugly particles!
     */
    public static void renderWorld(WorldRenderContext context) {
        if (context == null || !WayfarerAtlasClientMod.isNavActive()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.level == null) {
            return;
        }
        String curDim = mc.level.dimension().location().toString();
        String navDim = WayfarerAtlasClientMod.getNavDimension();
        if (navDim != null && !navDim.isBlank() && !navDim.equals(curDim)) {
            return;
        }

        double tx = WayfarerAtlasClientMod.getNavX() + 0.5;
        double ty = WayfarerAtlasClientMod.getNavY() + 1.0;
        double tz = WayfarerAtlasClientMod.getNavZ() + 0.5;
        double distSq = mc.player.distanceToSqr(tx, ty, tz);
        if (distSq > 64.0 * 64.0 || distSq < 1.5 * 1.5) {
            return;
        }

        Camera cam = context.camera();
        Vec3 camPos = cam.getPosition();
        PoseStack pose = context.matrixStack();
        double timeSec = System.nanoTime() * 1.0e-9;
        float bob = (float) Math.sin(timeSec * 3.0) * 0.18f;
        float rotDeg = (float) ((timeSec * 52.0) % 360.0);

        MapThemeStyle theme = MapThemeStyle.current();
        int rgb = theme.accentRgb & 0xFFFFFF;
        float cr = ((rgb >> 16) & 0xFF) / 255.0f;
        float cg = ((rgb >> 8) & 0xFF) / 255.0f;
        float cb = (rgb & 0xFF) / 255.0f;

        pose.pushPose();
        pose.translate(tx - camPos.x, (ty + bob) - camPos.y, tz - camPos.z);

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.depthMask(false);
        RenderSystem.setShader(GameRenderer::getPositionColorShader);

        BufferBuilder buf = Tesselator.getInstance().getBuilder();
        buf.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);

        // 1. Subtle vertical alignment hair-shaft (±12 blocks around target Y so above/below is obvious)
        Matrix4f mBase = pose.last().pose();
        float beamW = 0.08f;
        float beamHalfH = 12.0f;
        addBeamQuad(buf, mBase, -beamW, 0, beamW, 0, -beamHalfH, beamHalfH, cr, cg, cb, 0.28f);
        addBeamQuad(buf, mBase, 0, -beamW, 0, beamW, -beamHalfH, beamHalfH, cr, cg, cb, 0.28f);

        // 2. Rotating holographic octahedron-diamond crystal at exact target center
        pose.mulPose(com.mojang.math.Axis.YP.rotationDegrees(rotDeg));
        Matrix4f mRot = pose.last().pose();
        float r = 0.42f;
        float h = 0.65f;
        float[][] ring = {{r, 0}, {0, r}, {-r, 0}, {0, -r}};
        for (int i = 0; i < 4; i++) {
            float[] a = ring[i];
            float[] b = ring[(i + 1) % 4];
            // Upper facet (degenerate quad -> GL4ES safe)
            buf.vertex(mRot, 0, h, 0).color(1f, 1f, 1f, 0.85f).endVertex();
            buf.vertex(mRot, a[0], 0, a[1]).color(cr, cg, cb, 0.55f).endVertex();
            buf.vertex(mRot, b[0], 0, b[1]).color(cr, cg, cb, 0.55f).endVertex();
            buf.vertex(mRot, 0, h, 0).color(1f, 1f, 1f, 0.85f).endVertex();
            // Lower facet
            buf.vertex(mRot, 0, -h, 0).color(cr, cg, cb, 0.80f).endVertex();
            buf.vertex(mRot, b[0], 0, b[1]).color(cr, cg, cb, 0.50f).endVertex();
            buf.vertex(mRot, a[0], 0, a[1]).color(cr, cg, cb, 0.50f).endVertex();
            buf.vertex(mRot, 0, -h, 0).color(cr, cg, cb, 0.80f).endVertex();
        }

        BufferUploader.drawWithShader(buf.end());
        RenderSystem.depthMask(true);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
        pose.popPose();
    }

    private static void addBeamQuad(BufferBuilder buf, Matrix4f m,
                                    float x0, float z0, float x1, float z1,
                                    float y0, float y1,
                                    float r, float g, float b, float midAlpha) {
        // Bottom half fading 0 -> midAlpha
        buf.vertex(m, x0, y0, z0).color(r, g, b, 0.0f).endVertex();
        buf.vertex(m, x1, y0, z1).color(r, g, b, 0.0f).endVertex();
        buf.vertex(m, x1, 0f, z1).color(r, g, b, midAlpha).endVertex();
        buf.vertex(m, x0, 0f, z0).color(r, g, b, midAlpha).endVertex();
        // Top half fading midAlpha -> 0
        buf.vertex(m, x0, 0f, z0).color(r, g, b, midAlpha).endVertex();
        buf.vertex(m, x1, 0f, z1).color(r, g, b, midAlpha).endVertex();
        buf.vertex(m, x1, y1, z1).color(r, g, b, 0.0f).endVertex();
        buf.vertex(m, x0, y1, z0).color(r, g, b, 0.0f).endVertex();
    }

    private static String trimToWidth(Font font, String text, int maxW, float scale) {
        if (text == null) return "";
        int scaledMax = Math.max(20, Math.round(maxW / scale));
        if (font.width(text) <= scaledMax) return text;
        String s = text;
        while (s.length() > 1 && font.width(s + "…") > scaledMax) {
            s = s.substring(0, s.length() - 1);
        }
        return s + "…";
    }
}
