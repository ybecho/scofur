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
 * Tetra-inspired Holographic Sonar Waveform Compass (HUD) + Clean 3D Target Crystal Beacon (World).
 *
 * <ul>
 *   <li><b>Auto-unfold / auto-hide</b>: completely hidden when idle; smoothly expands from center
 *       whenever a manual right-click navigation target OR Lore Radar signal is active.</li>
 *   <li><b>Lively Organic Waveform</b>: 37 thin holographic bars dancing with multi-frequency
 *       harmonic rhythm, peaking smoothly at the exact target bearing.</li>
 *   <li><b>Integrated Close-Range Gyroscope (&le; 24m)</b>: seamlessly fuses a mini tilted gimbal
 *       ring and twin elevation chevrons right inside the wave crest, with continuous color blending
 *       (gold above &harr; pure cyan level &harr; emerald-teal below).</li>
 *   <li><b>Soft Connected Backdrop</b>: borderless translucent gradient plate linking the waveform
 *       directly into the target label &amp; distance line.</li>
 * </ul>
 */
public final class HoloGyroCompass {
    private static final double GYRO_TRIGGER_DIST = 24.0;

    private static float smoothUnfold = 0.0f;
    private static float smoothCloseBlend = 0.0f;
    private static long lastFrameNs = 0L;
    private static String lastLabel = "";
    private static String lastTrackedKey = "";
    private static boolean lastIsNav = true;
    private static double lastDist = 0.0;
    private static String lastDistText = "";
    private static float smoothYaw = 0.0f;
    private static float smoothSinPitch = 0.0f;
    private static boolean hasInitAngles = false;

    private HoloGyroCompass() {}

    /** Renders the floating top-center Tetra-style Holographic Waveform Compass. */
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

        float targetUnfold = wantVisible ? 1.0f : 0.0f;
        float speed = wantVisible ? 5.2f : 4.0f;
        smoothUnfold = Mth.clamp(smoothUnfold + (targetUnfold - smoothUnfold) * Math.min(1.0f, dt * speed), 0.0f, 1.0f);
        if (smoothUnfold < 0.015f) {
            hasInitAngles = false;
            smoothCloseBlend = 0.0f;
            return;
        }
        float easeU = 1.0f - (1.0f - smoothUnfold) * (1.0f - smoothUnfold) * (1.0f - smoothUnfold);

        double dirX = 0.0, dirY = 0.0, dirZ = 0.0;
        boolean crossDim = false;
        String activeKey = "";
        if (navActive) {
            lastIsNav = true;
            lastLabel = WayfarerAtlasClientMod.getNavLabel();
            activeKey = "nav:" + WayfarerAtlasClientMod.getNavTargetId()
                + ":" + WayfarerAtlasClientMod.getNavX() + "," + WayfarerAtlasClientMod.getNavZ();
            String curDim = mc.level.dimension().location().toString();
            String navDim = WayfarerAtlasClientMod.getNavDimension();
            if (navDim != null && !navDim.isBlank() && !navDim.equals(curDim)) {
                crossDim = true;
                lastDist = 999.0;
                lastDistText = "其他维度";
            } else {
                double dx = (WayfarerAtlasClientMod.getNavX() + 0.5) - mc.player.getX();
                double dy = (WayfarerAtlasClientMod.getNavY() + 0.5) - (mc.player.getY() + 1.2);
                double dz = (WayfarerAtlasClientMod.getNavZ() + 0.5) - mc.player.getZ();
                double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
                lastDist = dist;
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
            if (WayfarerAtlasClientMod.hasRadarTargetPos()) {
                // Live 60-FPS client distance & vector computation (0 extra server/network cost!)
                int rx = WayfarerAtlasClientMod.getRadarTargetX();
                int ry = WayfarerAtlasClientMod.getRadarTargetY();
                int rz = WayfarerAtlasClientMod.getRadarTargetZ();
                activeKey = "radar:" + rx + "," + ry + "," + rz;
                double dx = (rx + 0.5) - mc.player.getX();
                double dy = (ry + 0.5) - (mc.player.getY() + 1.2);
                double dz = (rz + 0.5) - mc.player.getZ();
                double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
                lastDist = dist;
                lastDistText = Math.max(1, (int) Math.round(dist)) + "m";
                if (dist > 1e-4) {
                    dirX = dx / dist;
                    dirY = dy / dist;
                    dirZ = dz / dist;
                }
            } else {
                activeKey = "radar:" + lastLabel;
                lastDist = WayfarerAtlasClientMod.getRadarDist();
                lastDistText = Math.max(1, (int) Math.round(lastDist)) + "m";
                dirX = WayfarerAtlasClientMod.getRadarDirX();
                dirY = WayfarerAtlasClientMod.getRadarDirY();
                dirZ = WayfarerAtlasClientMod.getRadarDirZ();
            }
        }

        // Reset angle interpolation cleanly when switching between targets
        if (!activeKey.isEmpty() && !activeKey.equals(lastTrackedKey)) {
            lastTrackedKey = activeKey;
            hasInitAngles = false;
        }

        // Relative yaw (0 = straight ahead, +PI/2 = right, -PI/2 = left) & vertical sin(pitch)
        double yawRad = Math.toRadians(mc.player.getYRot());
        double fwdX = -Math.sin(yawRad);
        double fwdZ = Math.cos(yawRad);
        double rightX = -Math.cos(yawRad);
        double rightZ = -Math.sin(yawRad);
        double relFwd = dirX * fwdX + dirZ * fwdZ;
        double relRight = dirX * rightX + dirZ * rightZ;
        float targetRelYaw = crossDim ? 0.0f : (float) Math.atan2(relRight, relFwd);
        float targetSinPitch = crossDim ? 0.0f : Mth.clamp((float) dirY, -1.0f, 1.0f);

        float targetClose = (!crossDim && lastDist <= GYRO_TRIGGER_DIST) ? 1.0f : 0.0f;
        smoothCloseBlend = Mth.clamp(smoothCloseBlend + (targetClose - smoothCloseBlend) * Math.min(1.0f, dt * 6.0f), 0.0f, 1.0f);

        if (!hasInitAngles) {
            smoothYaw = targetRelYaw;
            smoothSinPitch = targetSinPitch;
            hasInitAngles = true;
        } else {
            float dYaw = targetRelYaw - smoothYaw;
            while (dYaw > (float) Math.PI) dYaw -= (float) (Math.PI * 2.0);
            while (dYaw < -(float) Math.PI) dYaw += (float) (Math.PI * 2.0);
            float k = Math.min(1.0f, dt * 13.0f);
            smoothYaw += dYaw * k;
            // Wrap smoothYaw back into [-PI, PI] so turning 360° or switching targets NEVER pins it!
            while (smoothYaw > (float) Math.PI) smoothYaw -= (float) (Math.PI * 2.0);
            while (smoothYaw < -(float) Math.PI) smoothYaw += (float) (Math.PI * 2.0);
            smoothSinPitch += (targetSinPitch - smoothSinPitch) * k;
        }

        Font font = mc.font;
        int screenW = mc.getWindow().getGuiScaledWidth();
        float cx = screenW * 0.5f;
        float baseY = 23.0f;

        // Compact mobile & desktop friendly 37-bar Tetra waveform
        int numBars = 37;
        float barW = 2.0f;
        float stepX = 4.5f;
        float totalW = (numBars - 1) * stepX; // ~162px wide
        float startX = cx - totalW * 0.5f;

        float targetNorm = Mth.clamp(smoothYaw / 1.15f, -0.92f, 0.92f);
        float targetX = cx + targetNorm * (totalW * 0.5f);

        // Continuous elevation color blending: level = pure cyan, above = warm gold, below = emerald-teal
        int baseRgb = lastIsNav ? (MapThemeStyle.current().accentRgb & 0xFFFFFF) : 0x56E8D8;
        int cyanRgb = 0x5CEAFF;
        int goldRgb = 0xFFD660;
        int tealRgb = 0x4EF8C6;
        float elevStrength = Mth.clamp((Math.abs(smoothSinPitch) - 0.06f) / 0.72f, 0.0f, 1.0f) * smoothCloseBlend;
        int peakRgb = lerpRgb(cyanRgb, smoothSinPitch >= 0.0f ? goldRgb : tealRgb, elevStrength);

        String titleStr = (lastLabel == null || lastLabel.isBlank()) ? "目标" : lastLabel;
        String infoText = titleStr + "  ·  " + lastDistText;
        float infoScale = 0.86f;
        int infoW = Math.round(font.width(infoText) * infoScale);

        // ===== 1. SOFT CONNECTED BORDERLESS BACKDROP (links waveform & info text seamlessly!) =====
        int plateHalfW = Math.max(Math.round((totalW * 0.5f + 10.0f) * easeU), Math.round((infoW * 0.5f + 14.0f) * easeU));
        int plateTop = Math.round(baseY - 17.0f);
        int plateBot = Math.round(baseY + 25.0f);
        int plateAlpha = Math.round(0x78 * easeU);
        if (plateHalfW > 6 && plateAlpha > 4) {
            int bgRgb = MapThemeStyle.current().shellBg & 0xFFFFFF;
            // Soft horizontally tapered translucent backdrop (no hard border box!)
            UiStyle.fillRoundedRect(ctx, Math.round(cx - plateHalfW), plateTop, plateHalfW * 2, plateBot - plateTop, 6, (plateAlpha << 24) | bgRgb);
            int coreHalfW = Math.max(4, Math.round(plateHalfW * 0.72f));
            UiStyle.fillRoundedRect(ctx, Math.round(cx - coreHalfW), plateTop + 2, coreHalfW * 2, plateBot - plateTop - 4, 5, (Math.round(0x30 * easeU) << 24) | bgRgb);
        }

        // ===== 2. TETRA HOLOGRAPHIC SOUND-WAVE ARRAY + INTEGRATED GYROSCOPE ARROW (1 GPU DRAWCALL) =====
        UiStyle.StarBatch b = new UiStyle.StarBatch(ctx);
        double timeS = nowNs * 1.0e-9 * 3.0;

        // Faint Tetra zero-axis hairline
        float halfLine = (totalW * 0.5f + 8.0f) * easeU;
        int axisCol = (Math.round(0x48 * easeU) << 24) | baseRgb;
        b.line(cx - halfLine, baseY, cx + halfLine, baseY, 0.9f, axisCol);

        float prox = crossDim ? 0.25f : Mth.clamp(1.0f - (float) (lastDist / 130.0), 0.0f, 1.0f);
        float sigma = 0.25f - 0.08f * prox;
        float invTwoSigmaSq = 1.0f / (2.0f * sigma * sigma);

        for (int i = 0; i < numBars; i++) {
            float bx = startX + i * stepX;
            float barNorm = (bx - cx) / (totalW * 0.5f);
            if (Math.abs(barNorm) > easeU + 0.05f) {
                continue;
            }
            float edgeMask = Mth.clamp(1.0f - (float) Math.pow(Math.abs(barNorm), 2.4), 0.0f, 1.0f);
            float distToPeak = Math.abs(barNorm - targetNorm);
            float gauss = crossDim ? 0.35f : (float) Math.exp(-(distToPeak * distToPeak) * invTwoSigmaSq);

            // Multi-frequency organic harmonic rhythm so every bar dances smoothly even while turning
            double h1 = Math.sin(timeS * 2.3 + i * 0.67 + Math.sin(i * 1.91));
            double h2 = Math.sin(timeS * 3.9 - i * 1.13 + Math.cos(i * 2.47));
            double h3 = Math.cos(timeS * 1.4 + i * 0.31 - smoothYaw * 4.5);
            float organic = Mth.clamp((float) ((0.45 * h1 + 0.35 * h2 + 0.20 * h3) * 0.5 + 0.5), 0.0f, 1.0f);
            float pulseWave = 0.5f + 0.5f * (float) Math.sin(timeS * 3.2 - distToPeak * 13.0);

            float ambientH = (1.6f + 4.8f * organic) * edgeMask;
            float peakH = (9.5f + 6.0f * prox) * gauss * (0.68f + 0.32f * pulseWave) * (0.82f + 0.18f * organic);

            // Smooth pocket right at targetX proportional to elevStrength so gyro arrow fits cleanly inside crest
            float pocket = 1.0f;
            if (elevStrength > 0.05f && Math.abs(bx - targetX) < 8.5f) {
                pocket = 1.0f - elevStrength * 0.68f;
            }

            float barH = (ambientH + peakH) * easeU * pocket;
            if (barH < 0.9f) {
                continue;
            }

            float mix = Math.min(1.0f, gauss * 1.15f);
            int rgb = lerpRgb(baseRgb, peakRgb, mix);
            int a = Math.round((72 + 178 * Math.max(mix, organic * 0.45f)) * edgeMask * easeU);

            // Continuous asymmetric vertical bias with elevation (0 when level -> symmetric!)
            float upRatio = 0.5f + 0.28f * (smoothSinPitch >= 0.0f ? 1.0f : -1.0f) * elevStrength;
            float hUp = barH * upRatio;
            float hDn = barH * (1.0f - upRatio);

            // Rounded capsule waveform bar (body + smoothly tapered top/bottom pill caps)
            drawRoundedBar(b, bx, baseY - hUp, baseY + hDn, barW * 0.5f, (a << 24) | rgb);
            if (gauss > 0.55f && pocket > 0.5f) {
                float tipY = smoothSinPitch >= 0.0f ? (baseY - hUp) : (baseY + hDn);
                int tipCol = (Math.round(230 * easeU) << 24) | 0xF8FDFF;
                float capR = barW * 0.45f;
                b.quad(bx, tipY - capR, bx + capR, tipY, bx, tipY + capR, bx - capR, tipY, tipCol);
            }
        }

        // ===== 3. INTEGRATED WAVE-CREST MARKER & CONTINUOUS GYROSCOPE ARROW =====
        float tx = targetX;
        int diaAlpha = Math.round(235 * (1.0f - elevStrength * 0.85f) * easeU);
        if (diaAlpha > 10) {
            float rd = 3.2f;
            int diaCol = (diaAlpha << 24) | 0xECFCFF;
            b.quad(tx, baseY - rd, tx + rd, baseY, tx, baseY + rd, tx - rd, baseY, diaCol);
        }

        if (elevStrength > 0.06f) {
            float ga = elevStrength * easeU;
            // Mini tilted holographic gimbal ellipse right inside the wave crest
            float gr = 5.5f + 3.0f * elevStrength;
            float gRy = Math.max(1.8f, gr * (0.24f + 0.45f * Math.abs(smoothSinPitch)));
            int ringCol = (Math.round(180 * ga) << 24) | peakRgb;
            drawEllipse(b, tx, baseY, gr, gRy, 16, 1.0f, ringCol);

            // Twin pulsing holographic elevation chevrons fused right inside the crest
            float s = smoothSinPitch >= 0.0f ? -1.0f : 1.0f; // -1 = UP, +1 = DOWN
            float bob = (float) Math.sin(timeS * 2.8) * 1.3f * s;
            float ay = baseY + s * (1.5f + elevStrength * 2.6f) + bob;
            int colHi = (Math.round(250 * ga) << 24) | peakRgb;
            int colLo = (Math.round(135 * ga) << 24) | peakRgb;

            drawChevron(b, tx, ay, s, 4.8f, 4.6f, 1.5f, colHi);
            drawChevron(b, tx, ay - s * 3.8f, s, 3.3f, 3.3f, 1.15f, colLo);
        }

        b.flush();

        // ===== 4. BORDERLESS FLOATING TARGET LABEL & DISTANCE (CONNECTED DIRECTLY BELOW WAVEFORM) =====
        int textAlpha = Math.round(235 * easeU);
        if (textAlpha > 10) {
            int textCol = (textAlpha << 24) | 0xE6F6FF;
            UiStyle.drawScaledCenteredString(ctx, font, infoText, cx, baseY + 14.5f, infoScale, textCol);
        }
    }

    private static void drawEllipse(UiStyle.StarBatch b, float cx, float cy, float rx, float ry,
                                    int segs, float thickness, int argb) {
        double step = (Math.PI * 2.0) / segs;
        float px = cx + rx;
        float py = cy;
        for (int i = 1; i <= segs; i++) {
            double ang = i * step;
            float nx = cx + (float) (Math.cos(ang) * rx);
            float ny = cy + (float) (Math.sin(ang) * ry);
            b.line(px, py, nx, ny, thickness, argb);
            px = nx;
            py = ny;
        }
    }

    /** Draws a sleek rounded-capsule vertical bar (middle body + tapered pill caps) in 1 batch. */
    private static void drawRoundedBar(UiStyle.StarBatch b, float cx, float yTop, float yBot, float halfW, int argb) {
        float h = yBot - yTop;
        if (h <= 0.4f) return;
        float cap = Math.min(halfW * 1.15f, h * 0.42f);
        float innerW = halfW * 0.45f;
        // Center body
        if (h > cap * 2.0f) {
            b.rect(cx - halfW, yTop + cap, cx + halfW, yBot - cap, argb);
        }
        // Top rounded cap (tapered trapezoid)
        b.quad(cx - innerW, yTop, cx + innerW, yTop, cx + halfW, yTop + cap, cx - halfW, yTop + cap, argb);
        // Bottom rounded cap (tapered trapezoid)
        b.quad(cx - halfW, yBot - cap, cx + halfW, yBot - cap, cx + innerW, yBot, cx - innerW, yBot, argb);
    }

    /** Draws a needle-sharp pointed holographic chevron using 2 tapered wing quads (zero blunt corners!). */
    private static void drawChevron(UiStyle.StarBatch b, float cx, float cy, float dirSign,
                                    float halfW, float tipH, float thickness, int argb) {
        float tipY = cy + dirSign * tipH;
        float notchY = cy + dirSign * (tipH - thickness * 1.85f);
        float wingOuterY = cy - dirSign * (tipH * 0.35f);
        float wingInnerY = wingOuterY + dirSign * (thickness * 0.15f);
        float innerWingX = Math.max(0.4f, halfW - thickness * 1.15f);
        // Left tapered wing meeting at exact sharp tip (cx, tipY)
        b.quad(cx, tipY, cx, notchY, cx - innerWingX, wingInnerY, cx - halfW, wingOuterY, argb);
        // Right tapered wing meeting at exact sharp tip (cx, tipY)
        b.quad(cx, tipY, cx + halfW, wingOuterY, cx + innerWingX, wingInnerY, cx, notchY, argb);
    }

    private static int lerpRgb(int c1, int c2, float t) {
        float k = Mth.clamp(t, 0.0f, 1.0f);
        int r1 = (c1 >> 16) & 0xFF, g1 = (c1 >> 8) & 0xFF, b1 = c1 & 0xFF;
        int r2 = (c2 >> 16) & 0xFF, g2 = (c2 >> 8) & 0xFF, b2 = c2 & 0xFF;
        int r = Math.round(r1 + (r2 - r1) * k);
        int g = Math.round(g1 + (g2 - g1) * k);
        int b = Math.round(b1 + (b2 - b1) * k);
        return (r << 16) | (g << 8) | b;
    }

    /**
     * Renders a clean, translucent 3D holographic target diamond + soft vertical alignment shaft
     * right at the active manual navigation target (within 64 blocks) — zero ugly particles!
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

        Matrix4f mBase = pose.last().pose();
        float beamW = 0.08f;
        float beamHalfH = 12.0f;
        addBeamQuad(buf, mBase, -beamW, 0, beamW, 0, -beamHalfH, beamHalfH, cr, cg, cb, 0.28f);
        addBeamQuad(buf, mBase, 0, -beamW, 0, beamW, -beamHalfH, beamHalfH, cr, cg, cb, 0.28f);

        pose.mulPose(com.mojang.math.Axis.YP.rotationDegrees(rotDeg));
        Matrix4f mRot = pose.last().pose();
        float r = 0.42f;
        float h = 0.65f;
        float[][] ring = {{r, 0}, {0, r}, {-r, 0}, {0, -r}};
        for (int i = 0; i < 4; i++) {
            float[] a = ring[i];
            float[] b = ring[(i + 1) % 4];
            buf.vertex(mRot, 0, h, 0).color(1f, 1f, 1f, 0.85f).endVertex();
            buf.vertex(mRot, a[0], 0, a[1]).color(cr, cg, cb, 0.55f).endVertex();
            buf.vertex(mRot, b[0], 0, b[1]).color(cr, cg, cb, 0.55f).endVertex();
            buf.vertex(mRot, 0, h, 0).color(1f, 1f, 1f, 0.85f).endVertex();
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
        buf.vertex(m, x0, y0, z0).color(r, g, b, 0.0f).endVertex();
        buf.vertex(m, x1, y0, z1).color(r, g, b, 0.0f).endVertex();
        buf.vertex(m, x1, 0f, z1).color(r, g, b, midAlpha).endVertex();
        buf.vertex(m, x0, 0f, z0).color(r, g, b, midAlpha).endVertex();
        buf.vertex(m, x0, 0f, z0).color(r, g, b, midAlpha).endVertex();
        buf.vertex(m, x1, 0f, z1).color(r, g, b, midAlpha).endVertex();
        buf.vertex(m, x1, y1, z1).color(r, g, b, 0.0f).endVertex();
        buf.vertex(m, x0, y1, z0).color(r, g, b, 0.0f).endVertex();
    }
}
