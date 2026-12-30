package dev.wayfareratlas.cinematic;

import dev.wayfareratlas.config.CinematicThemeConfig;
import dev.wayfareratlas.region.ExploredChunkStore;
import dev.wayfareratlas.region.RegionGridIndex;
import dev.wayfareratlas.region.RegionRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;

/**
 * Renders the world-phase unlock cinematic HUD overlay:
 * <ol>
 *   <li><b>Oscilloscope Filter</b>: subtle translucent scanlines, corner telemetry ticks, live
 *       azimuth indicator, and a dual-channel animated cyan-gold harmonic waveform that reacts
 *       to beam energy and distant tower resonances.</li>
 *   <li><b>Distant Unlocked Tower World Beacons</b>: projects all other unlocked towers in the
 *       current dimension onto the 3D horizon (even thousands of blocks beyond render distance!)
 *       with a glowing spire hairline, diamond marker, name, and distance; whenever the 360°
 *       bird's-eye camera directly faces a distant tower, that beacon pulses brightly and chimes!</li>
 * </ol>
 */
public final class CinematicHudRenderer {
    private CinematicHudRenderer() {}

    public static void renderWorldCinematicOverlay(Minecraft mc, GuiGraphics g, float partialTick) {
        if (mc == null || !UnlockCinematicController.isWorldPhaseActive()) {
            return;
        }
        int w = mc.getWindow().getGuiScaledWidth();
        int h = mc.getWindow().getGuiScaledHeight();
        Font font = mc.font;
        float intensity = UnlockCinematicController.letterboxIntensity();
        float t = UnlockCinematicController.phaseElapsedSeconds();
        float worldDur = CinematicThemeConfig.get().worldDurationSeconds;
        double[] camPose = UnlockCinematicController.computeWorldCameraPose();

        // 1. Soft atmospheric vignette
        int vigAlpha = Math.round(intensity * 92.0F);
        if (vigAlpha > 2) {
            int vigCol = (vigAlpha << 24) | 0x040914;
            int band = Math.max(22, h / 5);
            g.fillGradient(0, 0, w, band, vigCol, 0x00040914);
            g.fillGradient(0, h - band, w, h, 0x00040914, vigCol);
        }

        // 2. Distant unlocked tower world beacons + 360° alignment resonance flash!
        renderDistantUnlockedTowers(mc, g, font, w, h, camPose, t, intensity);

        // 3. Oscilloscope filter: subtle CRT scanlines + calibration ticks + dual harmonic wave
        renderOscilloscopeFilter(g, font, w, h, camPose, t, intensity);

        // 4. Cinema letterbox bars
        int barH = Math.round(Math.max(16.0F, h * 0.075F) * intensity);
        if (barH > 0) {
            g.fill(0, 0, w, barH, 0xEB050912);
            g.fill(0, h - barH, w, h, 0xEB050912);
            int gold = (Math.round(intensity * 135.0F) << 24) | (CinematicThemeConfig.get().goldAccentRgb() & 0x00FFFFFF);
            g.fill(0, barH, w, barH + 1, gold);
            g.fill(0, h - barH - 1, w, h - barH, gold);
        }

        // 5. Region caption in bottom bar
        RegionGridIndex.CompiledRegion region = UnlockCinematicController.activeRegion();
        if (region != null && t > 0.65F && t < worldDur - 0.45F && barH > 10) {
            String caption = "✦ " + region.definition().name + " ✦";
            int tw = font.width(caption);
            int textAlpha = Math.round(intensity * 235.0F);
            int textCol = (Math.max(8, textAlpha) << 24) | (CinematicThemeConfig.get().goldAccentRgb() & 0x00FFFFFF);
            g.drawString(font, caption, (w - tw) / 2, h - barH + Math.max(3, (barH - 8) / 2), textCol, true);
        }

        // 6. Luminous white-gold transition flash into fullscreen map cloud-retreat
        if (t > worldDur - 0.55F) {
            float flashP = Mth.clamp((t - (worldDur - 0.55F)) / 0.55F, 0.0F, 1.0F);
            int fa = Math.round(flashP * flashP * 165.0F);
            g.fill(0, 0, w, h, (fa << 24) | 0xFFF6DF);
        }
    }

    private static void renderDistantUnlockedTowers(
        Minecraft mc,
        GuiGraphics g,
        Font font,
        int w,
        int h,
        double[] camPose,
        float t,
        float intensity
    ) {
        if (mc.level == null || intensity <= 0.05F) {
            return;
        }
        ExploredChunkStore store = ExploredChunkStore.active();
        if (store == null) {
            return;
        }
        String dim = mc.level.dimension().location().toString();
        RegionGridIndex index = RegionRegistry.indexFor(dim);
        if (index.isEmpty()) {
            return;
        }
        RegionGridIndex.CompiledRegion active = UnlockCinematicController.activeRegion();
        String activeId = active != null ? active.definition().id : "";

        double camX = camPose[0];
        double camY = camPose[1];
        double camZ = camPose[2];
        double yawRad = Math.toRadians(camPose[3]);
        double pitchRad = Math.toRadians(camPose[4]);

        // Minecraft camera basis vectors
        double fwdX = -Math.sin(yawRad) * Math.cos(pitchRad);
        double fwdY = -Math.sin(pitchRad);
        double fwdZ = Math.cos(yawRad) * Math.cos(pitchRad);

        double rightX = -Math.cos(yawRad);
        double rightY = 0.0;
        double rightZ = -Math.sin(yawRad);

        double upX = rightY * fwdZ - rightZ * fwdY;
        double upY = rightZ * fwdX - rightX * fwdZ;
        double upZ = rightX * fwdY - rightY * fwdX;

        double baseFovDeg = mc.options != null ? mc.options.fov().get() : 70.0;
        double vFovRad = Math.toRadians(Mth.clamp(baseFovDeg * UnlockCinematicController.computeFovMultiplier(), 45.0, 115.0));
        double tanHalfV = Math.tan(vFovRad * 0.5);
        double aspect = (double) w / Math.max(1.0, h);
        double tanHalfH = tanHalfV * aspect;

        boolean inOrbitSweep = t >= UnlockCinematicController.PULLBACK_END_SEC - 0.15F;

        for (RegionGridIndex.CompiledRegion reg : index.regions()) {
            String rid = reg.definition().id;
            if (rid.equals(activeId) || !store.isRegionUnlocked(rid)) {
                continue;
            }
            BlockPos anchor = reg.effectiveAnchor();
            double dx = (anchor.getX() + 0.5) - camX;
            double dy = (anchor.getY() + 34.0) - camY;
            double dz = (anchor.getZ() + 0.5) - camZ;
            double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (dist < 24.0) {
                continue;
            }

            double vx = dx / dist;
            double vy = dy / dist;
            double vz = dz / dist;
            double zCam = vx * fwdX + vy * fwdY + vz * fwdZ;
            if (zCam <= 0.12) {
                continue; // Behind camera
            }

            double xCam = vx * rightX + vy * rightY + vz * rightZ;
            double yCam = vx * upX + vy * upY + vz * upZ;
            double ndcX = (xCam / zCam) / tanHalfH;
            double ndcY = (yCam / zCam) / tanHalfV;
            if (Math.abs(ndcX) > 1.05 || Math.abs(ndcY) > 1.05) {
                continue;
            }

            int sx = (int) Math.round(w * 0.5 + ndcX * (w * 0.5));
            int sy = (int) Math.round(h * 0.5 - ndcY * (h * 0.5));
            sy = Mth.clamp(sy, 26, h - 38);

            // Check horizontal azimuth alignment for "directly facing a distant tower -> light up!"
            float towerYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
            float yawDelta = Math.abs(Mth.wrapDegrees(towerYaw - (float) camPose[3]));
            boolean aligned = inOrbitSweep && yawDelta <= 10.5F;
            float pulse = UnlockCinematicController.queryOrTriggerTowerResonance(rid, aligned);

            int themeRgb = reg.definition().themeColorRgb;
            float alpha = intensity * (0.58F + 0.42F * pulse);
            int spireH = Math.round(26.0F + pulse * 48.0F);
            int spireAlpha = Math.round(alpha * (110.0F + pulse * 130.0F));
            int spireCol = (spireAlpha << 24) | (pulse > 0.25F ? 0xFFF4D0 : themeRgb);

            // Vertical world-style beacon hairline rising into the sky
            g.fillGradient(sx, Math.max(20, sy - spireH), sx + 1, sy, 0x00FFFFFF, spireCol);
            if (pulse > 0.15F) {
                int glowA = Math.round(pulse * 95.0F) << 24;
                g.fillGradient(sx - 1, Math.max(20, sy - spireH), sx + 2, sy, 0x00FFFFFF, glowA | themeRgb);
            }

            // Diamond tower reticle (expands & flashes bright gold when directly faced!)
            int r = Math.round(3.5F + pulse * 3.5F);
            int coreCol = (Math.round(alpha * 255.0F) << 24) | (pulse > 0.2F ? 0xFFFFF4D2 : themeRgb);
            g.fill(sx - r, sy - 1, sx + r + 1, sy + 2, coreCol);
            g.fill(sx - 1, sy - r, sx + 2, sy + r + 1, coreCol);

            // Resonance expanding ring reticle
            if (pulse > 0.05F) {
                int rr = Math.round(6.0F + (1.0F - pulse) * 18.0F);
                int ringCol = (Math.round(pulse * 220.0F) << 24) | 0xA8F5FF;
                g.fill(sx - rr, sy - rr, sx + rr, sy - rr + 1, ringCol);
                g.fill(sx - rr, sy + rr, sx + rr, sy + rr + 1, ringCol);
                g.fill(sx - rr, sy - rr, sx - rr + 1, sy + rr, ringCol);
                g.fill(sx + rr, sy - rr, sx + rr + 1, sy + rr + 1, ringCol);
            }

            // Compact tower name + distance label when near center or resonating
            if (Math.abs(ndcX) < 0.55 || pulse > 0.1F) {
                String label = reg.definition().name + " · " + Math.round(dist) + "m";
                int lw = font.width(label);
                int lx = Mth.clamp(sx - lw / 2, 8, w - lw - 8);
                int ly = sy + r + 4;
                int bgA = Math.round(alpha * (105.0F + pulse * 75.0F)) << 24;
                g.fill(lx - 3, ly - 1, lx + lw + 3, ly + 9, bgA | 0x0A1220);
                int txtCol = (Math.round(alpha * 245.0F) << 24) | (pulse > 0.2F ? 0xFFFFF0B8 : 0xD8ECF8);
                g.drawString(font, label, lx, ly, txtCol, false);
            }
        }
    }

    private static void renderOscilloscopeFilter(
        GuiGraphics g,
        Font font,
        int w,
        int h,
        double[] camPose,
        float t,
        float intensity
    ) {
        if (intensity <= 0.05F) {
            return;
        }
        int barH = Math.round(Math.max(16.0F, h * 0.075F) * intensity);

        // 1. Subtle CRT / oscilloscope horizontal scanlines (ultra-light so scenery stays vivid)
        int scanA = Math.round(intensity * 18.0F);
        if (scanA > 0) {
            int scanCol = (scanA << 24) | 0x7CE8FF;
            for (int y = barH + 2; y < h - barH - 2; y += 4) {
                g.fill(0, y, w, y + 1, scanCol);
            }
        }

        // 2. Corner oscilloscope framing ticks & live azimuth telemetry
        int tickA = Math.round(intensity * 125.0F);
        int cyanTick = (tickA << 24) | 0x62E6D8;
        int m = 12;
        int top = barH + 8;
        int bot = h - barH - 8;
        // Top-left & top-right corner brackets
        g.fill(m, top, m + 16, top + 1, cyanTick);
        g.fill(m, top, m + 1, top + 12, cyanTick);
        g.fill(w - m - 16, top, w - m, top + 1, cyanTick);
        g.fill(w - m - 1, top, w - m, top + 12, cyanTick);

        // Live azimuth degree readout at top-left
        int azm = Math.floorMod(Math.round((float) camPose[3]), 360);
        String hudTag = String.format("OSC // AZM %03d°", azm);
        g.drawString(font, hudTag, m + 5, top + 4, (Math.round(intensity * 165.0F) << 24) | 0x7CEEE0, false);

        // 3. Dual-channel live animated harmonic oscilloscope waveform above bottom bar
        int waveW = Math.min(260, w - 48);
        int waveX0 = (w - waveW) / 2;
        int waveBaseY = bot - 10;
        float boost = UnlockCinematicController.oscilloscopeBoost();
        float beamPower = Mth.clamp(UnlockCinematicController.beamHeight() / 120.0F, 0.25F, 1.0F);
        float amp = (4.5F + beamPower * 5.0F + boost * 8.5F) * intensity;

        // Baseline hairline
        g.fill(waveX0, waveBaseY, waveX0 + waveW, waveBaseY + 1, (Math.round(intensity * 55.0F) << 24) | 0x62E6D8);

        int colPrimary = (Math.round(intensity * 210.0F) << 24) | 0x68F5E4;
        int colHarmonic = (Math.round(intensity * 135.0F) << 24) | 0xFFE28A;
        int prevY1 = waveBaseY;
        int prevY2 = waveBaseY;

        int step = 2;
        for (int dx = 0; dx <= waveW; dx += step) {
            float norm = (float) dx / waveW;
            // Hanning window so wave tapers gracefully to zero at both ends
            float env = (float) Math.sin(norm * Math.PI);
            env *= env;

            double phase1 = norm * 18.0 - t * (9.5 + boost * 6.0);
            double phase2 = norm * 31.0 + t * 14.0;
            float s1 = (float) (Math.sin(phase1) * 0.65 + Math.sin(phase1 * 2.3 + t * 4.0) * 0.35);
            float s2 = (float) (Math.cos(phase2) * 0.60 + Math.sin(norm * 11.0 - t * 6.0) * 0.40);

            int y1 = waveBaseY + Math.round(s1 * amp * env);
            int y2 = waveBaseY + Math.round(s2 * amp * 0.62F * env);

            if (dx > 0) {
                int x = waveX0 + dx;
                g.fill(x - step, Math.min(prevY2, y2), x, Math.max(prevY2, y2) + 1, colHarmonic);
                g.fill(x - step, Math.min(prevY1, y1), x, Math.max(prevY1, y1) + 1, colPrimary);
            }
            prevY1 = y1;
            prevY2 = y2;
        }
    }
}
