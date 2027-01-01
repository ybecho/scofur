package dev.wayfareratlas.codex.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.wayfareratlas.config.MapThemeStyle;
import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix4f;

/**
 * Shared Holo-Pad vector UI rendering system &amp; GPU-batched {@link StarBatch} helpers.
 */
public final class UiStyle {
    private UiStyle() {}

    /** Recessed dark-slate content panel with bronze hairline border (used by VillagerRerollPanel). */
    public static void drawInsetPanel(GuiGraphics ctx, int x, int y, int w, int h, int bgColor) {
        ctx.fill(x, y, x + w, y + h, bgColor);
        ctx.renderOutline(x, y, w, h, 0xFF6B5434);
        ctx.renderOutline(x + 1, y + 1, w - 2, h - 2, 0xFF0E121A);
    }

    /** Sleek bronze-and-slate button (used by VillagerRerollPanel). */
    public static void drawMiniButton(GuiGraphics ctx, int x, int y, int w, int h, boolean active, boolean hovered, boolean danger) {
        int topCol, botCol, border;
        if (danger) {
            topCol = hovered ? 0xFF8C2D2D : 0xFF6E2222;
            botCol = hovered ? 0xFF5C1B1B : 0xFF471515;
            border = hovered ? 0xFFFF8888 : 0xFFAA4444;
        } else if (active) {
            topCol = hovered ? 0xFF285670 : 0xFF1E445A;
            botCol = hovered ? 0xFF173547 : 0xFF122938;
            border = 0xFFE2BC6C;
        } else {
            topCol = hovered ? 0xFF333D4E : 0xFF262D3B;
            botCol = hovered ? 0xFF222936 : 0xFF1A1F29;
            border = hovered ? 0xFFC29B52 : 0xFF5A4E3C;
        }
        ctx.fillGradient(x, y, x + w, y + h, topCol, botCol);
        ctx.renderOutline(x, y, w, h, border);
    }

    /**
     * Draws a 16x16 themed emblem for each of the 4 Atlas regions:
     *   west    = Mountain peaks (山)
     *   central = Ancient Tree (树)
     *   east    = Castle Citadel (城堡)
     *   outer   = Arcane Celestial Rune (神秘符号)
     */
    public static void drawRegionIcon(GuiGraphics ctx, String regionId, int x, int y, boolean visited) {
        String id = regionId == null ? "" : regionId.toLowerCase(java.util.Locale.ROOT);
        int dimBody = 0xFF3E4B60;
        int dimHi   = 0xFF5A6880;
        int dimDark = 0xFF283244;

        switch (id) {
            case "west" -> {
                // Mountain (山): twin jagged peaks with snow caps
                int rock   = visited ? 0xFFA66E5E : dimBody;
                int shade  = visited ? 0xFF70453A : dimDark;
                int snow   = visited ? 0xFFF2ECE4 : dimHi;
                // Left taller peak
                ctx.fill(x + 5, y + 3, x + 7, y + 5, snow);
                ctx.fill(x + 4, y + 5, x + 8, y + 7, snow);
                ctx.fill(x + 3, y + 7, x + 9, y + 10, rock);
                ctx.fill(x + 2, y + 10, x + 10, y + 14, rock);
                ctx.fill(x + 6, y + 7, x + 9, y + 14, shade);
                // Right secondary peak
                ctx.fill(x + 10, y + 6, x + 12, y + 8, snow);
                ctx.fill(x + 9, y + 8, x + 13, y + 10, rock);
                ctx.fill(x + 8, y + 10, x + 14, y + 14, rock);
                ctx.fill(x + 11, y + 8, x + 14, y + 14, shade);
                // Base ridge line
                ctx.fill(x + 1, y + 13, x + 15, y + 14, shade);
            }
            case "central" -> {
                // Ancient Tree (树): layered emerald canopy + sturdy oak trunk
                int leafHi   = visited ? 0xFF78D688 : dimHi;
                int leafMid  = visited ? 0xFF42A85C : dimBody;
                int leafDark = visited ? 0xFF28733D : dimDark;
                int trunk    = visited ? 0xFF8C6239 : dimBody;
                int trunkDk  = visited ? 0xFF5E3E22 : dimDark;
                // Canopy
                ctx.fill(x + 5, y + 2, x + 11, y + 4, leafHi);
                ctx.fill(x + 3, y + 4, x + 13, y + 7, leafMid);
                ctx.fill(x + 2, y + 6, x + 14, y + 10, leafMid);
                ctx.fill(x + 4, y + 4, x + 8, y + 6, leafHi);
                ctx.fill(x + 3, y + 9, x + 13, y + 10, leafDark);
                // Trunk & roots
                ctx.fill(x + 7, y + 10, x + 9, y + 14, trunk);
                ctx.fill(x + 8, y + 10, x + 9, y + 14, trunkDk);
                ctx.fill(x + 6, y + 13, x + 10, y + 14, trunkDk);
            }
            case "east" -> {
                // Castle (城堡): twin crenelated towers + stone keep + arched gate
                int stone   = visited ? 0xFF8CB4DC : dimBody;
                int stoneHi = visited ? 0xFFC2DCF5 : dimHi;
                int stoneDk = visited ? 0xFF4E6E91 : dimDark;
                int gate    = visited ? 0xFF141D2E : 0xFF151B26;
                // Left & right battlements
                ctx.fill(x + 2, y + 2, x + 4, y + 4, stoneHi);
                ctx.fill(x + 5, y + 2, x + 6, y + 4, stoneHi);
                ctx.fill(x + 10, y + 2, x + 11, y + 4, stoneHi);
                ctx.fill(x + 12, y + 2, x + 14, y + 4, stoneHi);
                // Towers
                ctx.fill(x + 2, y + 4, x + 6, y + 14, stone);
                ctx.fill(x + 10, y + 4, x + 14, y + 14, stone);
                ctx.fill(x + 5, y + 4, x + 6, y + 14, stoneDk);
                ctx.fill(x + 13, y + 4, x + 14, y + 14, stoneDk);
                // Center keep & battlements
                ctx.fill(x + 6, y + 6, x + 10, y + 14, stone);
                ctx.fill(x + 7, y + 5, x + 9, y + 6, stoneHi);
                // Gate arch
                ctx.fill(x + 7, y + 10, x + 9, y + 14, gate);
                ctx.fill(x + 3, y + 6, x + 4, y + 8, gate);
                ctx.fill(x + 12, y + 6, x + 13, y + 8, gate);
            }
            default -> {
                // Outer / Mysterious Arcane Symbol (神秘符号): celestial eye + diamond rune + orbiting dots
                int gold   = visited ? 0xFFE8C468 : dimHi;
                int cyan   = visited ? 0xFF6EE2FF : dimBody;
                int core   = visited ? 0xFFE0FAFF : dimHi;
                // Outer diamond rune
                ctx.fill(x + 7, y + 2, x + 9, y + 3, gold);
                ctx.fill(x + 5, y + 3, x + 7, y + 4, gold);
                ctx.fill(x + 9, y + 3, x + 11, y + 4, gold);
                ctx.fill(x + 3, y + 5, x + 5, y + 6, gold);
                ctx.fill(x + 11, y + 5, x + 13, y + 6, gold);
                ctx.fill(x + 2, y + 7, x + 3, y + 9, gold);
                ctx.fill(x + 13, y + 7, x + 14, y + 9, gold);
                ctx.fill(x + 3, y + 10, x + 5, y + 11, gold);
                ctx.fill(x + 11, y + 10, x + 13, y + 11, gold);
                ctx.fill(x + 5, y + 12, x + 7, y + 13, gold);
                ctx.fill(x + 9, y + 12, x + 11, y + 13, gold);
                ctx.fill(x + 7, y + 13, x + 9, y + 14, gold);
                // Glowing cyan inner eye & vertical slit
                ctx.fill(x + 5, y + 6, x + 11, y + 10, cyan);
                ctx.fill(x + 7, y + 5, x + 9, y + 11, core);
                ctx.fill(x + 7, y + 7, x + 9, y + 9, 0xFF0E1B2E);
                // 4 corner arcane sparks
                ctx.fill(x + 2, y + 2, x + 3, y + 3, cyan);
                ctx.fill(x + 13, y + 2, x + 14, y + 3, cyan);
                ctx.fill(x + 2, y + 13, x + 3, y + 14, cyan);
                ctx.fill(x + 13, y + 13, x + 14, y + 14, cyan);
            }
        }
    }

    /**
     * Bronze-and-slate themed vertical scrollbar for dark inset panels (Lore Library catalog, Collectibles grid).
     * Always renders a recessed track; renders a sculpted bronze thumb when scrollable (maxScroll > 0) or a subtle full-bar indicator.
     */
    public static void drawBronzeScrollbar(GuiGraphics ctx, int x, int y, int w, int h,
                                           int scrollPos, int maxScroll, int visibleCount, int totalCount,
                                           boolean hovered, boolean dragging) {
        drawBronzeScrollbar(ctx, x, y, w, h, (double) scrollPos, (double) maxScroll, (double) visibleCount, (double) totalCount, hovered, dragging);
    }

    public static void drawBronzeScrollbar(GuiGraphics ctx, int x, int y, int w, int h,
                                           double scrollPos, double maxScroll, double visibleCount, double totalCount,
                                           boolean hovered, boolean dragging) {
        if (h < 10 || w < 4) return;
        // Recessed slate groove with bronze hairline border
        ctx.fill(x, y, x + w, y + h, 0xFF090E17);
        ctx.renderOutline(x, y, w, h, 0xFF5A4830);

        int innerX = x + 1;
        int innerW = w - 2;
        int trackTop = y + 1;
        int trackH = h - 2;
        if (trackH <= 2) return;

        if (maxScroll <= 0.5 || totalCount <= visibleCount) {
            // Subtle dim bronze fill showing full view
            ctx.fill(innerX, trackTop, innerX + innerW, trackTop + trackH, 0x446B5434);
            return;
        }

        int thumbH = Math.max(12, (int) Math.round(trackH * (visibleCount / Math.max(1.0, totalCount))));
        thumbH = Math.min(trackH, thumbH);
        int travel = Math.max(1, trackH - thumbH);
        double ratio = Math.max(0.0, Math.min(1.0, scrollPos / maxScroll));
        int thumbY = trackTop + (int) Math.round(travel * ratio);

        int topCol = dragging ? 0xFFF5D88E : (hovered ? 0xFFE2BC6C : 0xFFB8924C);
        int botCol = dragging ? 0xFFC29B52 : (hovered ? 0xFF9C7938 : 0xFF745828);
        int borderCol = dragging ? 0xFF7BE8FF : (hovered ? 0xFFFCE8A6 : 0xFF423219);
        ctx.fillGradient(innerX, thumbY, innerX + innerW, thumbY + thumbH, topCol, botCol);
        ctx.renderOutline(innerX, thumbY, innerW, thumbH, borderCol);
        // Tiny center grip tick
        if (thumbH >= 14 && innerW >= 3) {
            int mid = thumbY + thumbH / 2;
            ctx.fill(innerX + 1, mid, innerX + innerW - 1, mid + 1, 0x88FFF6DC);
        }
    }

    // ==================== HOLO-PAD v1.6.0 DESIGN SYSTEM ====================

    /** Renders crisp scaled text for clear typographic hierarchy (L1 titles, L2 body, L3 micro-labels). */
    public static void drawScaledString(GuiGraphics ctx, Font font, String text, float x, float y, float scale, int color) {
        if (text == null || text.isEmpty()) return;
        ctx.pose().pushPose();
        ctx.pose().translate(x, y, 0.0f);
        ctx.pose().scale(scale, scale, 1.0f);
        ctx.drawString(font, text, 0, 0, color, false);
        ctx.pose().popPose();
    }

    /** Renders crisp centered scaled text. */
    public static void drawScaledCenteredString(GuiGraphics ctx, Font font, String text, float cx, float y, float scale, int color) {
        if (text == null || text.isEmpty()) return;
        float w = font.width(text) * scale;
        drawScaledString(ctx, font, text, cx - w * 0.5f, y, scale, color);
    }

    /** Smooth GPU-batched rounded rectangle fill (single drawcall). */
    public static void fillRoundedRect(GuiGraphics ctx, int x, int y, int w, int h, int radius, int argb) {
        if (w <= 0 || h <= 0 || ((argb >>> 24) & 0xFF) == 0) return;
        float r = Math.max(0f, Math.min(radius, Math.min(w, h) * 0.45f));
        if (r < 1.5f) {
            ctx.fill(x, y, x + w, y + h, argb);
            return;
        }
        StarBatch b = new StarBatch(ctx);
        // Center & side rectangles
        b.rect(x + r, y, x + w - r, y + h, argb);
        b.rect(x, y + r, x + r, y + h - r, argb);
        b.rect(x + w - r, y + r, x + w, y + h - r, argb);
        // 4 smooth quarter-circle corner fans (6 segments each)
        int segs = 6;
        float[][] corners = {
            {x + r, y + r, 180f, 270f},
            {x + w - r, y + r, 270f, 360f},
            {x + w - r, y + h - r, 0f, 90f},
            {x + r, y + h - r, 90f, 180f}
        };
        for (float[] c : corners) {
            float cx = c[0], cy = c[1];
            float aStart = c[2], aStep = (c[3] - c[2]) / segs;
            for (int i = 0; i < segs; i++) {
                double a0 = Math.toRadians(aStart + i * aStep);
                double a1 = Math.toRadians(aStart + (i + 1) * aStep);
                float x0 = cx + (float) (Math.cos(a0) * r);
                float y0 = cy + (float) (Math.sin(a0) * r);
                float x1 = cx + (float) (Math.cos(a1) * r);
                float y1 = cy + (float) (Math.sin(a1) * r);
                b.quad(cx, cy, x0, y0, x1, y1, cx, cy, argb);
            }
        }
        b.flush();
    }

    /** Smooth GPU-batched rounded rectangle outline (single drawcall). */
    public static void outlineRoundedRect(GuiGraphics ctx, int x, int y, int w, int h, int radius, int argb) {
        if (w <= 0 || h <= 0 || ((argb >>> 24) & 0xFF) == 0) return;
        float r = Math.max(0f, Math.min(radius, Math.min(w, h) * 0.45f));
        if (r < 1.5f) {
            ctx.renderOutline(x, y, w, h, argb);
            return;
        }
        StarBatch b = new StarBatch(ctx);
        float t = 1.15f;
        // 4 straight edges
        b.line(x + r, y + 0.5f, x + w - r, y + 0.5f, t, argb);
        b.line(x + r, y + h - 0.5f, x + w - r, y + h - 0.5f, t, argb);
        b.line(x + 0.5f, y + r, x + 0.5f, y + h - r, t, argb);
        b.line(x + w - 0.5f, y + r, x + w - 0.5f, y + h - r, t, argb);
        // 4 smooth corner arcs
        int segs = 6;
        float[][] corners = {
            {x + r, y + r, 180f, 270f},
            {x + w - r, y + r, 270f, 360f},
            {x + w - r, y + h - r, 0f, 90f},
            {x + r, y + h - r, 90f, 180f}
        };
        for (float[] c : corners) {
            float cx = c[0], cy = c[1];
            float aStart = c[2], aStep = (c[3] - c[2]) / segs;
            float px = cx + (float) (Math.cos(Math.toRadians(aStart)) * (r - 0.5f));
            float py = cy + (float) (Math.sin(Math.toRadians(aStart)) * (r - 0.5f));
            for (int i = 1; i <= segs; i++) {
                double ang = Math.toRadians(aStart + i * aStep);
                float nx = cx + (float) (Math.cos(ang) * (r - 0.5f));
                float ny = cy + (float) (Math.sin(ang) * (r - 0.5f));
                b.line(px, py, nx, ny, t, argb);
                px = nx;
                py = ny;
            }
        }
        b.flush();
    }

    /** Rounded translucent glass tablet shell dynamically tinted by {@link MapThemeStyle#current()}. */
    public static void drawHoloShell(GuiGraphics ctx, int x, int y, int w, int h) {
        MapThemeStyle theme = MapThemeStyle.current();
        int rad = 8;
        // Soft outer theme aura
        fillRoundedRect(ctx, x - 2, y - 2, w + 4, h + 4, rad + 2, theme.shellGlow);
        // Smooth rounded translucent glass fill
        fillRoundedRect(ctx, x, y, w, h, rad, theme.shellBg);
        // Subtle inner top sheen
        ctx.fillGradient(x + rad, y + 1, x + w - rad, y + Math.max(12, h / 4),
            0x20000000 | (theme.accentRgb & 0xFFFFFF), theme.shellBg & 0x00FFFFFF);

        // Subtle holographic scanlines
        int scanCol = 0x08000000 | (theme.accentRgb & 0xFFFFFF);
        for (int sy = y + 8; sy < y + h - 8; sy += 4) {
            ctx.fill(x + rad, sy, x + w - rad, sy + 1, scanCol);
        }

        // Crisp rounded neon/gilded border + inner hairline
        outlineRoundedRect(ctx, x, y, w, h, rad, theme.shellBorder);
        outlineRoundedRect(ctx, x + 2, y + 2, w - 4, h - 4, Math.max(3, rad - 2), 0x44000000 | (theme.accentRgb & 0xFFFFFF));
    }

    /** Sleek rounded recessed glass container. */
    public static void drawHoloPanel(GuiGraphics ctx, int x, int y, int w, int h, int fillColor, int borderColor) {
        fillRoundedRect(ctx, x, y, w, h, 5, fillColor);
        outlineRoundedRect(ctx, x, y, w, h, 5, borderColor);
    }

    /** Floating rounded secondary modal frame dynamically adapted to {@link MapThemeStyle#current()}. */
    public static void drawHoloModalFrame(GuiGraphics ctx, int x, int y, int w, int h) {
        MapThemeStyle theme = MapThemeStyle.current();
        int rad = 8;
        fillRoundedRect(ctx, x - 3, y - 3, w + 6, h + 6, rad + 2, theme.shellGlow);
        fillRoundedRect(ctx, x, y, w, h, rad, 0xD6000000 | (theme.shellBg & 0xFFFFFF));
        outlineRoundedRect(ctx, x, y, w, h, rad, 0xF8000000 | (theme.accentRgb & 0xFFFFFF));
        outlineRoundedRect(ctx, x + 2, y + 2, w - 4, h - 4, Math.max(3, rad - 2), 0x55000000 | (theme.accentRgb & 0xFFFFFF));
    }

    /** Real-time dynamic ambient decoration pass tinted by {@link MapThemeStyle#current()}. */
    public static void drawHoloAmbientEffects(GuiGraphics ctx, int x, int y, int w, int h, double timeSec) {
        MapThemeStyle theme = MapThemeStyle.current();
        int acc = theme.accentRgb & 0xFFFFFF;
        int sec = theme.secondaryRgb & 0xFFFFFF;
        int cut = 6;

        double wavePhase = (timeSec * 0.21) % 1.0;
        int wy = y + cut + (int) ((h - cut * 2) * wavePhase);
        ctx.fill(x + cut, Math.max(y + cut, wy - 7), x + w - cut, Math.min(y + h - cut, wy + 7), 0x0B000000 | acc);
        ctx.fill(x + cut, Math.max(y + cut, wy - 2), x + w - cut, Math.min(y + h - cut, wy + 2), 0x16000000 | acc);
        ctx.fill(x + cut, wy, x + w - cut, wy + 1, 0x26000000 | acc);

        int spanX = Math.max(20, w - cut * 2);
        int streakW = Math.max(24, w / 8);
        int topPos = x + cut + (int) (((timeSec * 0.16) % 1.0) * (spanX - streakW));
        int botPos = x + w - cut - streakW - (int) (((timeSec * 0.16 + 0.5) % 1.0) * (spanX - streakW));
        ctx.fill(topPos, y, topPos + streakW, y + 2, 0xBB000000 | acc);
        ctx.fill(botPos, y + h - 2, botPos + streakW, y + h, 0xBB000000 | acc);

        for (int i = 0; i < 18; i++) {
            double seedX = ((i * 73 + 19) % 97) / 97.0;
            double speed = 0.035 + (i % 5) * 0.012;
            double pyFrac = 1.0 - ((timeSec * speed + i * 0.17) % 1.0);
            int mx = x + 10 + (int) (seedX * (w - 20));
            int my = y + 10 + (int) (pyFrac * (h - 20));
            int alpha = (int) (24 + 34 * Math.sin(pyFrac * Math.PI));
            int rgb = (i % 4 == 0) ? sec : acc;
            int sz = (i % 3 == 0) ? 2 : 1;
            ctx.fill(mx, my, mx + sz, my + sz, (alpha << 24) | rgb);
        }

        float pulse = 0.5f + 0.5f * (float) Math.sin(timeSec * 3.2);
        int pa = (int) (110 + 135 * pulse);
        int pCol = (pa << 24) | acc;
        ctx.fill(x + cut + 1, y + 3, x + cut + 4, y + 6, pCol);
        ctx.fill(x + w - cut - 4, y + 3, x + w - cut - 1, y + 6, pCol);
        ctx.fill(x + cut + 1, y + h - 6, x + cut + 4, y + h - 3, pCol);
        ctx.fill(x + w - cut - 4, y + h - 6, x + w - cut - 1, y + h - 3, pCol);
    }

    /** Mini animated 4-bar telemetry equalizer tinted by active theme. */
    public static void drawHoloEqualizer(GuiGraphics ctx, int x, int y, double timeSec) {
        int acc = MapThemeStyle.current().accentRgb & 0xFFFFFF;
        for (int i = 0; i < 4; i++) {
            float v = 0.35f + 0.65f * (0.5f + 0.5f * (float) Math.sin(timeSec * (3.6 + i * 1.1) + i * 1.7));
            int bh = Math.max(2, Math.round(9.0f * v));
            int bx = x + i * 3;
            ctx.fill(bx, y + (9 - bh), bx + 2, y + 9, 0xCC000000 | acc);
        }
    }

    /** Compact left-rail vertical navigation button (0=Overview compass, 1=StarMap star, 2=Database grid). */
    public static void drawHoloRailTab(GuiGraphics ctx, Font font, int x, int y, int w, int h,
                                       int kind, String label, boolean selected, boolean hovered) {
        int bg = selected ? 0xDD184460 : (hovered ? 0xBB152C44 : 0x88101E30);
        int rim = selected ? 0xFF5CE4FF : (hovered ? 0xAA48A8D0 : 0x662C4E6C);
        ctx.fill(x, y, x + w, y + h, bg);
        ctx.renderOutline(x, y, w, h, rim);
        if (selected) {
            // Glowing vertical accent bar on left edge
            ctx.fill(x - 3, y + 3, x - 1, y + h - 3, 0xFF64ECFF);
        }

        int icx = x + w / 2;
        int icy = y + Math.max(9, (h - 10) / 2);
        int icCol = selected ? 0xFF88F2FF : (hovered ? 0xFFC0E8FF : 0xFF82A6C0);
        if (kind == 0) {
            // Compass diamond + ring
            ctx.renderOutline(icx - 5, icy - 5, 11, 11, icCol);
            ctx.fill(icx, icy - 3, icx + 1, icy + 4, icCol);
            ctx.fill(icx - 2, icy - 1, icx + 3, icy + 2, icCol);
        } else if (kind == 1) {
            // 4-point star
            ctx.fill(icx, icy - 5, icx + 1, icy + 6, icCol);
            ctx.fill(icx - 5, icy, icx + 6, icy + 1, icCol);
            ctx.fill(icx - 2, icy - 2, icx + 3, icy + 3, icCol);
        } else {
            // 2x2 database grid
            ctx.fill(icx - 4, icy - 4, icx - 1, icy - 1, icCol);
            ctx.fill(icx + 1, icy - 4, icx + 4, icy - 1, icCol);
            ctx.fill(icx - 4, icy + 1, icx - 1, icy + 4, icCol);
            ctx.fill(icx + 1, icy + 1, icx + 4, icy + 4, icCol);
        }

        int ty = y + h - 10;
        drawScaledCenteredString(ctx, font, label, x + w * 0.5f, ty + 1, 0.84f,
            selected ? 0xFFF2FCFF : (hovered ? 0xFFD4ECFA : 0xFF8FAFC8));
    }

    /** Clean rounded vector X close button on the bottom of the left Holo-Pad rail. */
    public static void drawHoloCloseButton(GuiGraphics ctx, int x, int y, int w, int h, boolean hovered) {
        fillRoundedRect(ctx, x, y, w, h, 4, hovered ? 0xB8482028 : 0x7A121F30);
        outlineRoundedRect(ctx, x, y, w, h, 4, hovered ? 0xFFFF8899 : 0x88386280);
        int cx = x + w / 2;
        int cy = y + h / 2;
        int c = hovered ? 0xFFFFD8DE : 0xFFAECFE4;
        for (int i = -3; i <= 3; i++) {
            ctx.fill(cx + i, cy + i, cx + i + 1, cy + i + 1, c);
            ctx.fill(cx + i, cy - i, cx + i + 1, cy - i + 1, c);
        }
    }

    /** Sleek rounded Holo-Pad pill button used inside modals and sub-controls. */
    public static void drawHoloButton(GuiGraphics ctx, int x, int y, int w, int h, boolean active, boolean hovered) {
        int bg = active ? (hovered ? 0xCC22688C : 0xB8185072) : (hovered ? 0xA8183A54 : 0x800E2032);
        int rim = active ? 0xFF70EEFF : (hovered ? 0xCC58C8EE : 0x88386C8E);
        fillRoundedRect(ctx, x, y, w, h, 4, bg);
        outlineRoundedRect(ctx, x, y, w, h, 4, rim);
    }

    /** Compact rounded square fixed-position collectible slot (glowing when unlocked, dark silhouette when locked). */
    public static void drawHoloSlot(GuiGraphics ctx, int x, int y, int size, boolean unlocked, boolean hovered,
                                    int accentRgb, boolean isNew) {
        int bg;
        int rim;
        if (unlocked) {
            bg = hovered ? 0xD81A4A68 : 0xB40F263C;
            rim = hovered ? 0xFF8CF6FF : (0xCC000000 | (accentRgb & 0xFFFFFF));
        } else {
            bg = hovered ? 0xA8142234 : 0x800B131E;
            rim = hovered ? 0xAA527494 : 0x77283A4E;
        }
        fillRoundedRect(ctx, x, y, size, size, 4, bg);
        outlineRoundedRect(ctx, x, y, size, size, 4, rim);
        if (unlocked && isNew) {
            ctx.fill(x + size - 6, y + 3, x + size - 3, y + 6, 0xFFF8CA48);
        }
    }

    /** Vector glowing book glyph centered at (cx, cy) inside a compact Holo-Pad slot. */
    public static void drawHoloBookGlyph(GuiGraphics ctx, int cx, int cy, int accentRgb, boolean unlocked) {
        if (unlocked) {
            int body = 0xE82A7AA5;
            int rim = 0xFFAEEFFF;
            int spine = 0xFF000000 | (accentRgb & 0xFFFFFF);
            ctx.fill(cx - 6, cy - 7, cx + 6, cy + 7, body);
            ctx.renderOutline(cx - 6, cy - 7, 12, 14, rim);
            ctx.fill(cx - 4, cy - 6, cx - 2, cy + 6, spine);
            ctx.fill(cx, cy - 3, cx + 4, cy - 2, 0xDDEEF9FF);
            ctx.fill(cx, cy, cx + 3, cy + 1, 0xBBE4F6FF);
            ctx.fill(cx, cy + 3, cx + 4, cy + 4, 0x99D8F0FF);
        } else {
            ctx.fill(cx - 5, cy - 6, cx + 5, cy + 6, 0xAA16202E);
            ctx.renderOutline(cx - 5, cy - 6, 10, 12, 0x88364A60);
        }
    }

    /** Vector glowing holotext terminal glyph centered at (cx, cy) inside a compact Holo-Pad slot. */
    public static void drawHoloTerminalGlyph(GuiGraphics ctx, int cx, int cy, int accentRgb, boolean unlocked) {
        if (unlocked) {
            int col = 0xFF000000 | (accentRgb & 0xFFFFFF);
            ctx.fill(cx - 7, cy - 5, cx + 7, cy + 5, 0xCC123842);
            ctx.renderOutline(cx - 7, cy - 5, 14, 10, col);
            ctx.fill(cx - 4, cy - 2, cx + 4, cy - 1, 0xFFE6FFF8);
            ctx.fill(cx - 4, cy + 1, cx + 2, cy + 2, 0xBB98F5E0);
            ctx.fill(cx - 3, cy + 6, cx + 3, cy + 7, col);
        } else {
            ctx.fill(cx - 6, cy - 4, cx + 6, cy + 4, 0xAA16202E);
            ctx.renderOutline(cx - 6, cy - 4, 12, 8, 0x88364A60);
        }
    }

    /** Section divider line for pre-classified book/holotext groups: [bar] Title count ───────── */
    public static void drawHoloSectionDivider(GuiGraphics ctx, Font font, int x, int y, int w,
                                              String title, int unlocked, int total, int accentRgb) {
        int col = 0xFF000000 | (accentRgb & 0xFFFFFF);
        ctx.fill(x, y + 1, x + 2, y + 10, col);
        ctx.drawString(font, title, x + 6, y + 2, 0xFFE4F6FF, false);
        int tw = font.width(title);
        String cnt = unlocked + "/" + total;
        ctx.drawString(font, cnt, x + 12 + tw, y + 2, col, false);
        int cw = font.width(cnt);
        int lineX = x + 18 + tw + cw;
        if (lineX < x + w - 4) {
            ctx.fill(lineX, y + 6, x + w, y + 7, 0x66000000 | (accentRgb & 0xFFFFFF));
        }
    }

    /** Floating Holo-Pad tooltip card drawn cleanly near the cursor without clipping off-screen. */
    public static void drawHoloTooltip(GuiGraphics ctx, Font font, int mouseX, int mouseY, int screenW, int screenH,
                                       String header, String title, List<String> lines, String footer,
                                       int accentRgb, boolean isNew) {
        int maxW = Math.max(font.width(header) + (isNew ? 34 : 0), font.width(title));
        if (lines != null) {
            for (String s : lines) maxW = Math.max(maxW, font.width(s));
        }
        if (footer != null && !footer.isBlank()) maxW = Math.max(maxW, font.width(footer));
        int boxW = Math.max(124, Math.min(220, maxW + 18));
        int lineCnt = lines == null ? 0 : lines.size();
        int boxH = 30 + lineCnt * 11 + (footer != null && !footer.isBlank() ? 16 : 4);

        int tx = mouseX + 12;
        int ty = mouseY - 6;
        if (tx + boxW > screenW - 6) tx = mouseX - boxW - 10;
        if (ty + boxH > screenH - 6) ty = screenH - boxH - 6;
        if (tx < 6) tx = 6;
        if (ty < 6) ty = 6;

        ctx.pose().pushPose();
        ctx.pose().translate(0, 0, 420);
        fillRoundedRect(ctx, tx, ty, boxW, boxH, 5, 0xEA081424);
        outlineRoundedRect(ctx, tx, ty, boxW, boxH, 5, 0xEE000000 | (accentRgb & 0xFFFFFF));

        int curY = ty + 6;
        drawScaledString(ctx, font, header, tx + 8, curY, 0.80f, 0xFF000000 | (accentRgb & 0xFFFFFF));
        if (isNew) {
            int nw = font.width("NEW") + 6;
            fillRoundedRect(ctx, tx + boxW - nw - 6, curY - 1, nw, 10, 3, 0xFFF0C03E);
            drawScaledString(ctx, font, "NEW", tx + boxW - nw - 3, curY + 1, 0.80f, 0xFF14120A);
        }
        curY += 10;
        drawScaledString(ctx, font, title, tx + 8, curY, 1.08f, 0xFFF6FCFF);
        curY += 13;
        if (lines != null) {
            for (String s : lines) {
                drawScaledString(ctx, font, s, tx + 8, curY, 0.88f, 0xFFA8C8DC);
                curY += 10;
            }
        }
        if (footer != null && !footer.isBlank()) {
            ctx.fill(tx + 8, curY + 1, tx + boxW - 8, curY + 2, 0x553B8EB2);
            drawScaledString(ctx, font, footer, tx + 8, curY + 5, 0.80f, 0xFF7AF2CE);
        }
        ctx.pose().popPose();
    }

    /**
     * Single-drawcall GPU-batched 2D vector renderer (QUADS + PositionColorShader) for StarMapRenderer.
     * Replaces 10,000+ per-pixel GuiGraphics.fill calls with 1 batched drawcall (60+ FPS on mobile GL4ES).
     */
    public static final class StarBatch {
        private final Matrix4f matrix;
        private final BufferBuilder buf;
        private boolean hasVerts;

        public StarBatch(GuiGraphics ctx) {
            this.matrix = ctx.pose().last().pose();
            this.buf = Tesselator.getInstance().getBuilder();
            this.buf.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        }

        public void rect(float x0, float y0, float x1, float y1, int argb) {
            int a = (argb >>> 24) & 0xFF;
            if (a == 0) return;
            int r = (argb >>> 16) & 0xFF;
            int g = (argb >>> 8) & 0xFF;
            int b = argb & 0xFF;
            buf.vertex(matrix, x0, y1, 0f).color(r, g, b, a).endVertex();
            buf.vertex(matrix, x1, y1, 0f).color(r, g, b, a).endVertex();
            buf.vertex(matrix, x1, y0, 0f).color(r, g, b, a).endVertex();
            buf.vertex(matrix, x0, y0, 0f).color(r, g, b, a).endVertex();
            hasVerts = true;
        }

        public void line(float x0, float y0, float x1, float y1, float thickness, int argb) {
            int a = (argb >>> 24) & 0xFF;
            if (a == 0) return;
            float dx = x1 - x0;
            float dy = y1 - y0;
            float len = (float) Math.sqrt(dx * dx + dy * dy);
            if (len < 0.001f) {
                float h = thickness * 0.5f;
                rect(x0 - h, y0 - h, x0 + h, y0 + h, argb);
                return;
            }
            float nx = (-dy / len) * (thickness * 0.5f);
            float ny = (dx / len) * (thickness * 0.5f);
            int r = (argb >>> 16) & 0xFF;
            int g = (argb >>> 8) & 0xFF;
            int b = argb & 0xFF;
            buf.vertex(matrix, x0 - nx, y0 - ny, 0f).color(r, g, b, a).endVertex();
            buf.vertex(matrix, x1 - nx, y1 - ny, 0f).color(r, g, b, a).endVertex();
            buf.vertex(matrix, x1 + nx, y1 + ny, 0f).color(r, g, b, a).endVertex();
            buf.vertex(matrix, x0 + nx, y0 + ny, 0f).color(r, g, b, a).endVertex();
            hasVerts = true;
        }

        public void ring(float cx, float cy, float radius, int segments, float thickness, int argb) {
            if (radius <= 2f || segments < 8) return;
            double step = (Math.PI * 2.0) / segments;
            float px = cx + radius;
            float py = cy;
            for (int i = 1; i <= segments; i++) {
                double ang = i * step;
                float nx = cx + (float) (Math.cos(ang) * radius);
                float ny = cy + (float) (Math.sin(ang) * radius);
                line(px, py, nx, ny, thickness, argb);
                px = nx;
                py = ny;
            }
        }

        public void hexNode(float cx, float cy, float r, boolean isRoot, boolean unlocked,
                            boolean available, boolean selected, boolean hovered, double timeSec) {
            float pulse = 0.5f + 0.5f * (float) Math.sin(timeSec * 3.4);
            // 6 vertices of a crisp regular pointy-top hexagon
            float[] hx = new float[6];
            float[] hy = new float[6];
            for (int i = 0; i < 6; i++) {
                double ang = Math.toRadians(60.0 * i - 30.0);
                hx[i] = cx + (float) (Math.cos(ang) * r);
                hy[i] = cy + (float) (Math.sin(ang) * r);
            }

            if (selected) {
                // Distinct bright double-ring + 4-corner holographic targeting reticle for the selected node!
                float retR = r + 5.0f + pulse * 2.4f;
                int selCol = 0xEEFFF088;
                int selGlow = 0x667CF6FF;
                ring(cx, cy, r + 3.2f, 24, 1.8f, selGlow);
                float[] ox = new float[6];
                float[] oy = new float[6];
                for (int i = 0; i < 6; i++) {
                    double ang = Math.toRadians(60.0 * i - 30.0) + timeSec * 0.65;
                    ox[i] = cx + (float) (Math.cos(ang) * retR);
                    oy[i] = cy + (float) (Math.sin(ang) * retR);
                }
                for (int i = 0; i < 6; i++) {
                    line(ox[i], oy[i], ox[(i + 1) % 6], oy[(i + 1) % 6], 1.7f, selCol);
                }
            } else if (hovered || (isRoot && unlocked)) {
                float haloR = r + 3.2f;
                int haloCol = isRoot ? 0x88F5CD5F : 0x775CE0FF;
                float[] ox = new float[6];
                float[] oy = new float[6];
                for (int i = 0; i < 6; i++) {
                    double ang = Math.toRadians(60.0 * i - 30.0);
                    ox[i] = cx + (float) (Math.cos(ang) * haloR);
                    oy[i] = cy + (float) (Math.sin(ang) * haloR);
                }
                for (int i = 0; i < 6; i++) {
                    line(ox[i], oy[i], ox[(i + 1) % 6], oy[(i + 1) % 6], 1.4f, haloCol);
                }
            }

            int fillCol;
            int rimCol;
            if (isRoot && unlocked) {
                fillCol = hovered ? 0xCC4A3816 : 0xB8342710;
                rimCol = 0xFFFAD868;
            } else if (unlocked) {
                fillCol = (hovered || selected) ? 0xCC164C70 : 0xB40E3450;
                rimCol = (hovered || selected) ? 0xFFA2FCFF : 0xFF5CE6FF;
            } else if (available) {
                fillCol = hovered ? 0xB814304A : 0x9E0C1E32;
                int a = (int) (170 + 75 * pulse);
                rimCol = (a << 24) | 0x62D4F8;
            } else {
                fillCol = hovered ? 0xA8121E2E : 0x8C0A1220;
                rimCol = hovered ? 0xCC6488A8 : 0x993E5874;
            }

            // Fill exact regular hexagon using 2 convex quads (v0-v1-v2-v3 and v3-v4-v5-v0)
            quad(hx[0], hy[0], hx[1], hy[1], hx[2], hy[2], hx[3], hy[3], fillCol);
            quad(hx[3], hy[3], hx[4], hy[4], hx[5], hy[5], hx[0], hy[0], fillCol);

            // Crisp 6-edge neon rim
            float rimW = (unlocked || selected || hovered) ? 1.8f : 1.25f;
            for (int i = 0; i < 6; i++) {
                line(hx[i], hy[i], hx[(i + 1) % 6], hy[(i + 1) % 6], rimW, rimCol);
            }
        }

        public void quad(float x0, float y0, float x1, float y1, float x2, float y2, float x3, float y3, int argb) {
            int a = (argb >>> 24) & 0xFF;
            if (a == 0) return;
            int r = (argb >>> 16) & 0xFF;
            int g = (argb >>> 8) & 0xFF;
            int b = argb & 0xFF;
            buf.vertex(matrix, x0, y0, 0f).color(r, g, b, a).endVertex();
            buf.vertex(matrix, x1, y1, 0f).color(r, g, b, a).endVertex();
            buf.vertex(matrix, x2, y2, 0f).color(r, g, b, a).endVertex();
            buf.vertex(matrix, x3, y3, 0f).color(r, g, b, a).endVertex();
            hasVerts = true;
        }

        public void flush() {
            if (!hasVerts) return;
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableCull();
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            BufferUploader.drawWithShader(buf.end());
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }
}
