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
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;

/**
 * Renders the high-resolution celestial bronze-and-slate UI artwork bundled in
 * assets/wayfarer_atlas/textures/gui/*.png using scaled GuiGraphics.blit calls.
 */
public final class UiStyle {
    public static final ResourceLocation SHELL_TEX       = new ResourceLocation("wayfarer_atlas", "textures/gui/codex_shell.png");
    public static final ResourceLocation CLOSE_BTN_TEX   = new ResourceLocation("wayfarer_atlas", "textures/gui/codex_close_btn.png");
    public static final ResourceLocation CLOSE_HOV_TEX   = new ResourceLocation("wayfarer_atlas", "textures/gui/codex_close_btn_hover.png");
    public static final ResourceLocation TAB_ACTIVE_TEX  = new ResourceLocation("wayfarer_atlas", "textures/gui/codex_tab_active.png");
    public static final ResourceLocation TAB_INACT_TEX   = new ResourceLocation("wayfarer_atlas", "textures/gui/codex_tab_inactive.png");
    public static final ResourceLocation TAB_ICONS_TEX   = new ResourceLocation("wayfarer_atlas", "textures/gui/codex_tab_icons.png");
    public static final ResourceLocation NODES_TEX       = new ResourceLocation("wayfarer_atlas", "textures/gui/codex_nodes.png");
    public static final ResourceLocation CONTROLS_TEX    = new ResourceLocation("wayfarer_atlas", "textures/gui/codex_controls.png");

    public static final int SHELL_TEX_W = 960;
    public static final int SHELL_TEX_H = 660;

    private UiStyle() {}

    /** Draws the full high-res ornate frame shell (corners, cyan gems, runes, title plaque, status bar) */
    public static void drawShell(GuiGraphics ctx, int x, int y, int w, int h) {
        RenderSystem.enableBlend();
        ctx.blit(SHELL_TEX, x, y, w, h, 0, 0, SHELL_TEX_W, SHELL_TEX_H, SHELL_TEX_W, SHELL_TEX_H);
        RenderSystem.disableBlend();
    }

    /** Draws the ornate rectangular close button placed left of the top-right corner gemstone */
    public static void drawRectCloseButton(GuiGraphics ctx, int x, int y, int w, int h, boolean hovered) {
        RenderSystem.enableBlend();
        ctx.blit(hovered ? CLOSE_HOV_TEX : CLOSE_BTN_TEX, x, y, w, h, 0, 0, 140, 48, 140, 48);
        RenderSystem.disableBlend();
    }

    /** Draws either the active cyan-lit tab or inactive dark bronze tab */
    public static void drawCelestialTab(GuiGraphics ctx, int x, int y, int w, int h, boolean selected, boolean hovered) {
        RenderSystem.enableBlend();
        if (selected) {
            ctx.blit(TAB_ACTIVE_TEX, x, y, w, h, 0, 0, 200, 62, 200, 62);
        } else {
            ctx.blit(TAB_INACT_TEX, x, y, w, h, 0, 0, 200, 56, 200, 56);
            if (hovered) {
                ctx.fill(x + 2, y + 2, x + w - 2, y + h - 2, 0x22FFE8B0);
            }
        }
        RenderSystem.disableBlend();
    }

    /** Draws one of the 4 high-res tab icons (0=Overview, 1=StarMap, 2=Library, 3=Collectibles) */
    public static void drawTabIcon(GuiGraphics ctx, int tabIndex, int x, int y, int size) {
        int idx = Math.max(0, Math.min(3, tabIndex));
        RenderSystem.enableBlend();
        ctx.blit(TAB_ICONS_TEX, x, y, size, size, idx * 64, 0, 64, 64, 256, 64);
        RenderSystem.disableBlend();
    }

    /** Draws one of the 4 high-res circular star-map node frames from codex_nodes.png */
    public static void drawStarNodeSprite(GuiGraphics ctx, int centerX, int centerY, boolean isRoot, boolean unlocked, boolean hovered) {
        int slot;
        int drawSize;
        if (isRoot && unlocked) {
            slot = 0;
            drawSize = 40;
        } else if (unlocked) {
            slot = hovered ? 2 : 1;
            drawSize = 32;
        } else {
            slot = 3;
            drawSize = 30;
        }
        int half = drawSize / 2;
        RenderSystem.enableBlend();
        ctx.blit(NODES_TEX, centerX - half, centerY - half, drawSize, drawSize, slot * 128, 0, 128, 128, 512, 128);
        RenderSystem.disableBlend();
    }

    /** Draws the ornate square (+ / -) or rectangular (居中) control button from codex_controls.png */
    public static void drawControlButton(GuiGraphics ctx, int x, int y, int w, int h, boolean wide, boolean hovered) {
        RenderSystem.enableBlend();
        if (wide) {
            ctx.blit(CONTROLS_TEX, x, y, w, h, 72, 4, 112, 56, 192, 64);
        } else {
            ctx.blit(CONTROLS_TEX, x, y, w, h, 4, 4, 56, 56, 192, 64);
        }
        if (hovered) {
            ctx.fill(x + 1, y + 1, x + w - 1, y + h - 1, 0x26FFE8B0);
        }
        RenderSystem.disableBlend();
    }

    /** Recessed dark-slate content panel with bronze hairline border */
    public static void drawInsetPanel(GuiGraphics ctx, int x, int y, int w, int h, int bgColor) {
        ctx.fill(x, y, x + w, y + h, bgColor);
        ctx.renderOutline(x, y, w, h, 0xFF6B5434);
        ctx.renderOutline(x + 1, y + 1, w - 2, h - 2, 0xFF0E121A);
    }

    /** Warm antique parchment reading page framed for comfortable long-text reading */
    public static void drawParchmentPage(GuiGraphics ctx, int x, int y, int w, int h) {
        ctx.fill(x, y, x + w, y + h, 0xFFF2E5C6);
        ctx.renderOutline(x, y, w, h, 0xFF8C6E3F);
        ctx.renderOutline(x + 1, y + 1, w - 2, h - 2, 0xFFDCC89E);
        ctx.fill(x + 2, y + 2, x + 5, y + h - 2, 0x307A5E3B);
        ctx.fill(x + 5, y + 2, x + 8, y + h - 2, 0x167A5E3B);
    }

    /** Sleek bronze-and-slate button for Library/Collectibles sub-controls */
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

    /** Ornate collectible slot matching the bronze-slate palette */
    public static void drawCollectibleSlot(GuiGraphics ctx, int x, int y, int size, boolean owned, boolean hovered) {
        int bg = owned ? (hovered ? 0xFF1E3A4C : 0xFF152A38) : (hovered ? 0xFF1D2432 : 0xFF141822);
        int rim = owned ? (hovered ? 0xFFFCE8A6 : 0xFFC9A052) : (hovered ? 0xFF7D8FA8 : 0xFF424D5E);
        ctx.fill(x, y, x + size, y + size, bg);
        ctx.renderOutline(x, y, size, size, rim);
        ctx.renderOutline(x + 1, y + 1, size - 2, size - 2, owned ? 0x6644C4E0 : 0xFF0A0D14);
    }

    /**
     * Chamfered bronze-and-slate bookmark hanging off the outer left edge of the Codex shell.
     * Right edge attaches seamlessly to the main frame; left corners are chamfered for an antique bookmark silhouette.
     */
    public static void drawLeftBookmark(GuiGraphics ctx, int x, int y, int w, int h, boolean selected, boolean hovered) {
        int topCol = selected ? 0xFF234D66 : (hovered ? 0xFF2C3647 : 0xFF1D2330);
        int botCol = selected ? 0xFF142E3F : (hovered ? 0xFF1E2533 : 0xFF141924);
        int outerRim = selected ? 0xFFE6C270 : (hovered ? 0xFFC29B52 : 0xFF6B5434);
        int innerRim = selected ? 0x557BE8FF : 0xFF0D111A;

        // Chamfered fill (2px left corner bevel)
        ctx.fillGradient(x + 2, y, x + w, y + h, topCol, botCol);
        ctx.fillGradient(x + 1, y + 1, x + 2, y + h - 1, topCol, botCol);
        ctx.fillGradient(x, y + 2, x + 1, y + h - 2, topCol, botCol);

        // Outer bronze border (open slightly on right to merge into shell rim)
        ctx.fill(x + 2, y, x + w, y + 1, outerRim);
        ctx.fill(x + 2, y + h - 1, x + w, y + h, outerRim);
        ctx.fill(x, y + 2, x + 1, y + h - 2, outerRim);
        ctx.fill(x + 1, y + 1, x + 2, y + 2, outerRim);
        ctx.fill(x + 1, y + h - 2, x + 2, y + h - 1, outerRim);

        // Subtle inner highlight / shadow line
        ctx.fill(x + 2, y + 1, x + w, y + 2, innerRim);
        ctx.fill(x + 2, y + h - 2, x + w, y + h - 1, 0xFF0B0F17);

        // Cyan luminous edge strip on the left spine when selected
        if (selected) {
            ctx.fill(x + 1, y + 3, x + 3, y + h - 3, 0xFF6EE2FF);
        }
    }

    /**
     * Crisp pixel-drawn magnifying glass icon centered at (cx, cy), matching the bronze-slate theme.
     */
    public static void drawMagnifierIcon(GuiGraphics ctx, int cx, int cy, int color) {
        // 5x5 circular lens shifted slightly top-left from center
        int lx = cx - 2;
        int ly = cy - 2;
        ctx.fill(lx - 1, ly - 2, lx + 2, ly - 1, color); // top
        ctx.fill(lx - 1, ly + 2, lx + 2, ly + 3, color); // bottom
        ctx.fill(lx - 2, ly - 1, lx - 1, ly + 2, color); // left
        ctx.fill(lx + 2, ly - 1, lx + 3, ly + 2, color); // right
        // 45-degree handle going bottom-right
        ctx.fill(lx + 2, ly + 2, lx + 3, ly + 3, color);
        ctx.fill(lx + 3, ly + 3, lx + 4, ly + 4, color);
        ctx.fill(lx + 4, ly + 4, lx + 5, ly + 5, color);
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
     * Draws a crisp 12x12 golden-bronze Deity Idol / Statue icon (神像) with glowing accent gem.
     */
    public static void drawIdolIcon(GuiGraphics ctx, int x, int y, int gemColor) {
        int goldHi  = 0xFFF5D88E;
        int goldMid = 0xFFC9A052;
        int goldDk  = 0xFF7A5B2A;
        // Crown / Halo arc
        ctx.fill(x + 4, y + 0, x + 8, y + 1, goldHi);
        ctx.fill(x + 3, y + 1, x + 4, y + 2, goldMid);
        ctx.fill(x + 8, y + 1, x + 9, y + 2, goldMid);
        // Head
        ctx.fill(x + 4, y + 2, x + 8, y + 5, goldHi);
        ctx.fill(x + 5, y + 3, x + 6, y + 4, 0xFF1A1F29);
        ctx.fill(x + 6, y + 3, x + 7, y + 4, 0xFF1A1F29);
        // Shoulders & robed torso
        ctx.fill(x + 3, y + 5, x + 9, y + 9, goldMid);
        ctx.fill(x + 2, y + 6, x + 3, y + 8, goldDk);
        ctx.fill(x + 9, y + 6, x + 10, y + 8, goldDk);
        // Glowing devotion gem on chest
        ctx.fill(x + 5, y + 6, x + 7, y + 8, gemColor);
        // Altar pedestal base
        ctx.fill(x + 2, y + 9, x + 10, y + 10, goldHi);
        ctx.fill(x + 1, y + 10, x + 11, y + 12, goldDk);
    }

    /**
     * Ornate bronze-and-slate recessed card with vertical gradient, double bevel rim, and 4 corner rivets.
     */
    public static void drawOrnateCard(GuiGraphics ctx, int x, int y, int w, int h,
                                      int topBg, int botBg, int rimColor, int rivetColor) {
        ctx.fillGradient(x, y, x + w, y + h, topBg, botBg);
        ctx.renderOutline(x, y, w, h, rimColor);
        ctx.renderOutline(x + 1, y + 1, w - 2, h - 2, 0x55060910);
        // Subtle top inner sheen
        ctx.fill(x + 2, y + 1, x + w - 2, y + 2, 0x26FFE8B0);
        // 4 sculpted corner rivets
        ctx.fill(x + 1, y + 1, x + 3, y + 3, rivetColor);
        ctx.fill(x + w - 3, y + 1, x + w - 1, y + 3, rivetColor);
        ctx.fill(x + 1, y + h - 3, x + 3, y + h - 1, rivetColor);
        ctx.fill(x + w - 3, y + h - 3, x + w - 1, y + h - 1, rivetColor);
    }

    /**
     * Ornate glossy progress bar with recessed bronze groove, vertical gradient fill, top sheen, and glowing tip.
     */
    public static void drawOrnateProgressBar(GuiGraphics ctx, int x, int y, int w, int h,
                                             double ratio, int topFill, int botFill, int glowTip) {
        ctx.fill(x, y, x + w, y + h, 0xFF070C15);
        ctx.renderOutline(x, y, w, h, 0xFF6B5434);
        ctx.fill(x + 1, y + 1, x + w - 1, y + 2, 0x8803060B);
        double clamped = Math.max(0.0, Math.min(1.0, ratio));
        int fillW = (int) Math.round(clamped * (w - 2));
        if (fillW > 0) {
            ctx.fillGradient(x + 1, y + 1, x + 1 + fillW, y + h - 1, topFill, botFill);
            // 1px glossy top highlight
            ctx.fill(x + 1, y + 1, x + 1 + fillW, y + 2, 0x44FFFFFF);
            // Bright leading edge spark
            if (fillW >= 3 && clamped < 0.999) {
                ctx.fill(x + fillW, y + 1, x + fillW + 1, y + h - 1, glowTip);
            }
        }
    }

    /**
     * Crisp 12x12 Terminus Tower spire icon (glowing cyan crystal spire when unlocked, dim slate when locked).
     */
    public static void drawTowerIcon(GuiGraphics ctx, int x, int y, boolean unlocked) {
        int spireHi  = unlocked ? 0xFFE6FAFF : 0xFF566378;
        int spireMid = unlocked ? 0xFF6EE2FF : 0xFF3E4A5E;
        int body     = unlocked ? 0xFFD9C7E8 : 0xFF323C4D;
        int base     = unlocked ? 0xFFB8924C : 0xFF424B5C;
        // Beacon crystal tip
        ctx.fill(x + 5, y + 0, x + 7, y + 2, spireHi);
        ctx.fill(x + 4, y + 2, x + 8, y + 4, spireMid);
        // Tower shaft
        ctx.fill(x + 4, y + 4, x + 8, y + 9, body);
        ctx.fill(x + 5, y + 5, x + 7, y + 8, spireMid);
        // Stepped pedestal
        ctx.fill(x + 3, y + 9, x + 9, y + 10, base);
        ctx.fill(x + 2, y + 10, x + 10, y + 12, base);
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

    /**
     * Warm antique parchment-themed vertical scrollbar for the Lore Library reading pane.
     */
    public static void drawParchmentScrollbar(GuiGraphics ctx, int x, int y, int w, int h,
                                              int scrollPos, int maxScroll, int visibleCount, int totalCount,
                                              boolean hovered, boolean dragging) {
        drawParchmentScrollbar(ctx, x, y, w, h, (double) scrollPos, (double) maxScroll, (double) visibleCount, (double) totalCount, hovered, dragging);
    }

    public static void drawParchmentScrollbar(GuiGraphics ctx, int x, int y, int w, int h,
                                              double scrollPos, double maxScroll, double visibleCount, double totalCount,
                                              boolean hovered, boolean dragging) {
        if (h < 10 || w < 4) return;
        // Pressed parchment groove
        ctx.fill(x, y, x + w, y + h, 0x387A5E3B);
        ctx.renderOutline(x, y, w, h, 0x778C6E3F);

        int innerX = x + 1;
        int innerW = w - 2;
        int trackTop = y + 1;
        int trackH = h - 2;
        if (trackH <= 2) return;

        if (maxScroll <= 0.5 || totalCount <= visibleCount) {
            ctx.fill(innerX, trackTop, innerX + innerW, trackTop + trackH, 0x339C7C4E);
            return;
        }

        int thumbH = Math.max(12, (int) Math.round(trackH * (visibleCount / Math.max(1.0, totalCount))));
        thumbH = Math.min(trackH, thumbH);
        int travel = Math.max(1, trackH - thumbH);
        double ratio = Math.max(0.0, Math.min(1.0, scrollPos / maxScroll));
        int thumbY = trackTop + (int) Math.round(travel * ratio);

        int topCol = dragging ? 0xFFB58642 : (hovered ? 0xFFA2763A : 0xFF8C6736);
        int botCol = dragging ? 0xFF8C6228 : (hovered ? 0xFF7A5424 : 0xFF63441E);
        int borderCol = dragging ? 0xFF4A3114 : (hovered ? 0xFF5A3D1C : 0xFF4E351A);
        ctx.fillGradient(innerX, thumbY, innerX + innerW, thumbY + thumbH, topCol, botCol);
        ctx.renderOutline(innerX, thumbY, innerW, thumbH, borderCol);
        if (thumbH >= 14 && innerW >= 3) {
            int mid = thumbY + thumbH / 2;
            ctx.fill(innerX + 1, mid, innerX + innerW - 1, mid + 1, 0x66F5E6C4);
        }
    }

    /** Mobile-safe stepped pixel line */
    public static void drawLine(GuiGraphics ctx, int x0, int y0, int x1, int y1, int color, int thickness) {
        int dx = x1 - x0;
        int dy = y1 - y0;
        int steps = Math.max(Math.abs(dx), Math.abs(dy));
        if (steps == 0) {
            ctx.fill(x0, y0, x0 + thickness, y0 + thickness, color);
            return;
        }
        double sx = dx / (double) steps;
        double sy = dy / (double) steps;
        double cx = x0;
        double cy = y0;
        int half = thickness / 2;
        for (int i = 0; i <= steps; i++) {
            int px = (int) Math.round(cx) - half;
            int py = (int) Math.round(cy) - half;
            ctx.fill(px, py, px + thickness, py + thickness, color);
            cx += sx;
            cy += sy;
        }
    }

    /** Glowing 2-pass constellation edge */
    public static void drawGlowingLine(GuiGraphics ctx, int x0, int y0, int x1, int y1, boolean bothUnlocked, boolean parentUnlocked) {
        if (bothUnlocked) {
            drawLine(ctx, x0, y0, x1, y1, 0x445CE6FF, 4);
            drawLine(ctx, x0, y0, x1, y1, 0xEEB8F6FF, 2);
        } else if (parentUnlocked) {
            drawLine(ctx, x0, y0, x1, y1, 0x333A6A8C, 3);
            drawLine(ctx, x0, y0, x1, y1, 0xAA6A9AC0, 1);
        } else {
            drawLine(ctx, x0, y0, x1, y1, 0x5534425C, 1);
        }
    }

    /** Midpoint circle ring for faint astrolabe rings in the starry viewport */
    public static void drawAstrolabeRing(GuiGraphics ctx, int cx, int cy, int radius, int color) {
        if (radius <= 2) return;
        int x = radius;
        int y = 0;
        int err = 1 - x;
        while (x >= y) {
            ctx.fill(cx + x, cy + y, cx + x + 1, cy + y + 1, color);
            ctx.fill(cx + y, cy + x, cx + y + 1, cy + x + 1, color);
            ctx.fill(cx - y, cy + x, cx - y + 1, cy + x + 1, color);
            ctx.fill(cx - x, cy + y, cx - x + 1, cy + y + 1, color);
            ctx.fill(cx - x, cy - y, cx - x + 1, cy - y + 1, color);
            ctx.fill(cx - y, cy - x, cx - y + 1, cy - x + 1, color);
            ctx.fill(cx + y, cy - x, cx + y + 1, cy - x + 1, color);
            ctx.fill(cx + x, cy - y, cx + x + 1, cy - y + 1, color);
            y++;
            if (err < 0) {
                err += 2 * y + 1;
            } else {
                x--;
                err += 2 * (y - x + 1);
            }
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

    /**
     * Holo-Pad futuristic hexagonal star-map node (replaces old bronze codex_nodes.png circles).
     */
    public static void drawHoloHexNode(GuiGraphics ctx, int cx, int cy, int r, boolean isRoot,
                                       boolean unlocked, boolean available, boolean selected,
                                       boolean hovered, double timeSec) {
        float pulse = 0.5f + 0.5f * (float) Math.sin(timeSec * 3.4);

        // Outer pulsing halo for root / selected / hovered
        if (selected || hovered || (isRoot && unlocked)) {
            int haloR = r + 3 + (selected ? Math.round(pulse * 2.0f) : 0);
            int haloCol = isRoot ? 0x66F5CD5F : (selected ? 0x887CF2FF : 0x555CE0FF);
            drawAstrolabeRing(ctx, cx, cy, haloR, haloCol);
        }

        int fillCol;
        int rimCol;
        if (isRoot && unlocked) {
            fillCol = hovered ? 0xEE3E3014 : 0xE62E2410;
            rimCol = 0xFFFAD664;
        } else if (unlocked) {
            fillCol = (hovered || selected) ? 0xEE184B6E : 0xE210344E;
            rimCol = (hovered || selected) ? 0xFF98FAFF : 0xFF5CE4FF;
        } else if (available) {
            fillCol = hovered ? 0xDC163048 : 0xCC0E2034;
            int a = (int) (145 + 75 * pulse);
            rimCol = (a << 24) | 0x5CC0E8;
        } else {
            fillCol = hovered ? 0xC8141E2C : 0xB80C121D;
            rimCol = hovered ? 0xAA56728C : 0x8832445A;
        }

        // Crisp octagonal/hexagonal chamfered badge centered at (cx, cy)
        int size = r * 2;
        int cut = Math.max(4, r / 2);
        fillChamferRect(ctx, cx - r, cy - r, size, size, cut, fillCol);
        outlineChamferRect(ctx, cx - r, cy - r, size, size, cut, rimCol);
        if (unlocked) {
            outlineChamferRect(ctx, cx - r + 2, cy - r + 2, size - 4, size - 4, Math.max(2, cut - 2),
                isRoot ? 0x55FCE490 : 0x5588F4FF);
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

    private static void fillChamferRect(GuiGraphics ctx, int x, int y, int w, int h, int cut, int color) {
        int c = Math.max(0, Math.min(cut, Math.min(w, h) / 3));
        if (c == 0) {
            ctx.fill(x, y, x + w, y + h, color);
            return;
        }
        ctx.fill(x + c, y, x + w - c, y + h, color);
        ctx.fill(x, y + c, x + c, y + h - c, color);
        ctx.fill(x + w - c, y + c, x + w, y + h - c, color);
        for (int i = 1; i < c; i++) {
            ctx.fill(x + c - i, y + i, x + c - i + 1, y + h - i, color);
            ctx.fill(x + w - c + i - 1, y + i, x + w - c + i, y + h - i, color);
        }
    }

    private static void outlineChamferRect(GuiGraphics ctx, int x, int y, int w, int h, int cut, int color) {
        int c = Math.max(0, Math.min(cut, Math.min(w, h) / 3));
        if (c == 0) {
            ctx.renderOutline(x, y, w, h, color);
            return;
        }
        ctx.fill(x + c, y, x + w - c, y + 1, color);
        ctx.fill(x + c, y + h - 1, x + w - c, y + h, color);
        ctx.fill(x, y + c, x + 1, y + h - c, color);
        ctx.fill(x + w - 1, y + c, x + w, y + h - c, color);
        for (int i = 0; i < c; i++) {
            ctx.fill(x + c - i, y + i, x + c - i + 1, y + i + 1, color);
            ctx.fill(x + w - c + i - 1, y + i, x + w - c + i, y + i + 1, color);
            ctx.fill(x + c - i, y + h - 1 - i, x + c - i + 1, y + h - i, color);
            ctx.fill(x + w - c + i - 1, y + h - 1 - i, x + w - c + i, y + h - i, color);
        }
    }
}
