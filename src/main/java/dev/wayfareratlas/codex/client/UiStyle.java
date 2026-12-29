package dev.wayfareratlas.codex.client;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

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
}
