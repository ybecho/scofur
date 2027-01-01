package dev.wayfareratlas.codex.client;

import dev.wayfareratlas.WayfarerAtlasClientMod;
import dev.wayfareratlas.api.MapBackendRegistry;
import dev.wayfareratlas.codex.CatalogLoader;
import dev.wayfareratlas.codex.ClientCodexCache;
import dev.wayfareratlas.codex.PlayerCodexData;
import dev.wayfareratlas.config.WayfarerClientConfig;
import dev.wayfareratlas.net.WayfarerPackets;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.lwjgl.glfw.GLFW;

import java.util.*;

/**
 * Wayfarer Atlas v1.6.0 — Futuristic Holographic Pad ("Holo-Pad") Codex & Data Bank Screen.
 *
 * <p>Key architecture:
 * <ul>
 *   <li>Chamfered translucent Holo-Pad shell (replaces stone tablet frame).</li>
 *   <li>Compact left vertical 3-tab icon rail (Overview / Star-Map / Data Bank); Library merged into Data Bank.</li>
 *   <li>Dedicated "书籍档案" (Books) and "全息文本" (Holotexts) categories inside Data Bank with pre-classified
 *       section divider lines and fixed-slot in-place lighting (unlocked glows in place, locked stays dim '?').</li>
 *   <li>Compact icon slots with rich floating holographic hover tooltips; left-click unlocked Book/Holotext
 *       opens a floating reader modal over a real-time Gaussian-blurred backdrop ({@link HoloBlurBackdrop}).</li>
 * </ul>
 */
public class CodexScreen extends Screen {
    private static final int TAB_OVERVIEW = 0;
    private static final int TAB_ADVANCEMENTS = 1;
    private static final int TAB_COLLECTIBLES = 2;

    private static final String CAT_BOOKS = "__BOOKS__";
    private static final String CAT_HOLOTEXTS = "__HOLOTEXTS__";

    private static final String[] BRANCH_LABELS = {"启程", "传奇", "探秘", "原初", "终焉", "秘密"};
    private static final List<String> STORYLINE_ORDER = List.of(
        "宗教神话", "书信日志", "历史地理", "科技研究",
        "政治军事", "指南杂项", "诗歌传说", "人物传记", "全息档案", "未分类"
    );
    private static final int[] GROUP_ACCENT_PALETTE = {
        0x5FE8FF, 0xF5CD5F, 0x78F0C3, 0xB996F5, 0xF08C68, 0x7AC8FF, 0xF298B8, 0x98E078
    };

    private static final class LoreSlotView {
        final int globalIndex;
        final String id;
        final String type;
        final String storyline;
        final String regionId;
        final String locationName;
        final String carrier;
        final String dimension;
        final int x, y, z;
        final int pageCount;
        final PlayerCodexData.EntrySummary unlocked; // null if not yet unlocked

        LoreSlotView(int globalIndex, String id, String type, String storyline, String regionId,
                     String locationName, String carrier, String dimension, int x, int y, int z,
                     int pageCount, PlayerCodexData.EntrySummary unlocked) {
            this.globalIndex = globalIndex;
            this.id = id;
            this.type = type;
            this.storyline = storyline;
            this.regionId = regionId;
            this.locationName = locationName;
            this.carrier = carrier;
            this.dimension = (dimension == null || dimension.isBlank()) ? "minecraft:overworld" : dimension;
            this.x = x;
            this.y = y;
            this.z = z;
            this.pageCount = pageCount;
            this.unlocked = unlocked;
        }

        boolean isUnlocked() { return unlocked != null; }
        boolean isNew() { return unlocked != null && !unlocked.read; }
        boolean hasCoords() {
            if (x != 0 || z != 0) return true;
            return unlocked != null && (unlocked.foundX != 0 || unlocked.foundZ != 0);
        }
        int effX() { return (x != 0 || z != 0) ? x : (unlocked != null ? unlocked.foundX : 0); }
        int effY() { return (x != 0 || z != 0) ? y : (unlocked != null ? unlocked.foundY : 64); }
        int effZ() { return (x != 0 || z != 0) ? z : (unlocked != null ? unlocked.foundZ : 0); }
    }

    private static final class LoreGroup {
        final String name;
        final int accentRgb;
        final List<LoreSlotView> items;
        final int unlockedCount;

        LoreGroup(String name, int accentRgb, List<LoreSlotView> items, int unlockedCount) {
            this.name = name;
            this.accentRgb = accentRgb;
            this.items = items;
            this.unlockedCount = unlockedCount;
        }
    }

    private static final class CategoryTab {
        final String id;
        final String label;
        final int accentRgb;
        final int unlocked;
        final int total;

        CategoryTab(String id, String label, int accentRgb, int unlocked, int total) {
            this.id = id;
            this.label = label;
            this.accentRgb = accentRgb;
            this.unlocked = unlocked;
            this.total = total;
        }
    }

    private static final class SlotHitBox {
        final int x, y, size;
        final LoreSlotView loreSlot;
        final CatalogLoader.CollectibleDef collectible;
        final int index;
        final boolean unlocked;
        final int accentRgb;

        SlotHitBox(int x, int y, int size, LoreSlotView loreSlot, int accentRgb) {
            this.x = x; this.y = y; this.size = size;
            this.loreSlot = loreSlot;
            this.collectible = null;
            this.index = loreSlot.globalIndex;
            this.unlocked = loreSlot.isUnlocked();
            this.accentRgb = accentRgb;
        }

        SlotHitBox(int x, int y, int size, CatalogLoader.CollectibleDef collectible, int index, boolean unlocked, int accentRgb) {
            this.x = x; this.y = y; this.size = size;
            this.loreSlot = null;
            this.collectible = collectible;
            this.index = index;
            this.unlocked = unlocked;
            this.accentRgb = accentRgb;
        }

        boolean contains(double mx, double my) {
            return mx >= x && mx < x + size && my >= y && my < y + size;
        }
    }

    // Active top-level tab (default to Data Bank so users immediately see the new Holo-Pad collection grid)
    private int activeTab = TAB_COLLECTIBLES;

    // Holo-Pad layout geometry
    private int winX, winY, winW, winH;
    private int railX, railY, railW, railH;
    private int topBarX, topBarY, topBarW, topBarH;
    private int contentX, contentY, contentW, contentH;

    // Data Bank (Collectibles + Books + Holotexts) state
    private String selectedCategory = CAT_BOOKS;
    private double catScrollTarget = 0.0, catScrollPx = 0.0, catScrollMax = 0.0;
    private double gridScrollTarget = 0.0, gridScrollPx = 0.0, gridScrollMax = 0.0;
    private int cachedIconRevision = -1;
    private final Map<String, ItemStack> collectibleIconCache = new HashMap<>();
    private final List<SlotHitBox> visibleSlotHits = new ArrayList<>();
    private final List<int[]> catButtonBounds = new ArrayList<>();
    private final List<String> catButtonIds = new ArrayList<>();

    // Secondary Modal: Book / Holotext Reader (Gaussian Blur Backdrop)
    private String readerEntryId = null;
    private int readerSlotIndex = 0;
    private int readerPage = 0;
    private boolean continuousMode = true;
    private double readerScrollTarget = 0.0, readerScrollPx = 0.0, readerScrollMax = 0.0;
    private final Map<String, Long> pendingBodyReqMs = new HashMap<>();

    // Secondary Modals on Overview (Gaussian Blur Backdrop)
    private boolean faithSubMenuOpen = false;
    private String selectedRegionSubMenu = null;
    private double subModalScrollTarget = 0.0, subModalScrollPx = 0.0, subModalScrollMax = 0.0;
    private long modalAnimStartNs = 0L;
    private static final long MODAL_ANIM_NS = 180_000_000L;
    private final List<SubModalRowHit> subModalRowHits = new ArrayList<>();

    private record SubModalRowHit(int x, int y, int w, int h, String navId, String label, String dimension, int tx, int ty, int tz) {
        boolean contains(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
        boolean hasCoords() { return tx != 0 || tz != 0; }
    }

    // Star-Map state
    private final StarMapRenderer starMap = new StarMapRenderer();
    private boolean draggingStarMap = false;
    private double starDragStartX = 0.0, starDragStartY = 0.0;
    private boolean starDraggedMoved = false;
    private int starCanvasW = 240;

    // Tab transition slide animation
    private static final long TAB_SLIDE_NS = 150_000_000L;
    private long tabSlideStartNs = 0L;

    // Open / Retract animation & scroll timing
    private static final long OPEN_ANIM_NS = HoloPadAnimState.OPEN_DURATION_NS;
    private static final long CLOSE_ANIM_NS = HoloPadAnimState.CLOSE_DURATION_NS;
    private long openAnimStartNs = System.nanoTime();
    private long lastFrameNs = System.nanoTime();
    private boolean playedOpenSound = false;
    private boolean closing = false;
    private long closeAnimStartNs = 0L;

    // Cached interactive rects for click handling
    private int modalX, modalY, modalW, modalH;
    private int modalCloseX, modalCloseY, modalCloseW, modalCloseH;
    private int readerPrevX, readerPrevY, readerPrevW, readerPrevH;
    private int readerNextX, readerNextY, readerNextW, readerNextH;
    private int readerModeX, readerModeY, readerModeW, readerModeH;
    private int overviewFaithBtnX, overviewFaithBtnY, overviewFaithBtnW, overviewFaithBtnH;
    private int overviewScanBtnX, overviewScanBtnY, overviewScanBtnW, overviewScanBtnH;
    private final List<int[]> overviewRegionRects = new ArrayList<>();
    private final List<String> overviewRegionIds = new ArrayList<>();
    private final List<int[]> branchPillRects = new ArrayList<>();
    private final List<String> branchPillIds = new ArrayList<>();

    public CodexScreen() {
        super(Component.translatable("screen.wayfarer_atlas.title"));
    }

    private boolean hasSecondaryModal() {
        return readerEntryId != null || faithSubMenuOpen || selectedRegionSubMenu != null;
    }

    private void closeSecondaryModal() {
        readerEntryId = null;
        faithSubMenuOpen = false;
        selectedRegionSubMenu = null;
        readerScrollTarget = readerScrollPx = 0.0;
        subModalScrollTarget = subModalScrollPx = 0.0;
    }

    private float modalAnimProgress() {
        if (!hasSecondaryModal()) return 0.0f;
        long elapsed = System.nanoTime() - modalAnimStartNs;
        float t = Math.max(0.0f, Math.min(1.0f, elapsed / (float) MODAL_ANIM_NS));
        return 1.0f - (1.0f - t) * (1.0f - t);
    }

    @Override
    protected void init() {
        if (this.minecraft != null) {
            ClientCodexCache.ensureLoaded(this.minecraft);
        }
        int padX = Math.max(12, this.width / 22);
        int padY = Math.max(10, this.height / 20);
        this.winW = Math.min(this.width - padX * 2, 620);
        this.winH = Math.min(this.height - padY * 2, 370);
        this.winW = Math.max(300, this.winW);
        this.winH = Math.max(200, this.winH);
        this.winX = (this.width - this.winW) / 2;
        this.winY = (this.height - this.winH) / 2;

        // Compact Left Vertical Icon Rail (replaces huge top tabs)
        this.railW = 38;
        this.railX = this.winX + 6;
        this.railY = this.winY + 6;
        this.railH = this.winH - 12;

        // Slim Top Status Bar
        this.topBarX = this.railX + this.railW + 6;
        this.topBarY = this.winY + 6;
        this.topBarW = this.winX + this.winW - 6 - this.topBarX;
        this.topBarH = 22;

        // Main Content Region
        this.contentX = this.topBarX;
        this.contentY = this.topBarY + this.topBarH + 5;
        this.contentW = this.topBarW;
        this.contentH = this.winY + this.winH - 6 - this.contentY;

        if (!playedOpenSound && this.minecraft != null) {
            playedOpenSound = true;
            openAnimStartNs = System.nanoTime();
            HoloPadAnimState.onScreenOpened();
            this.minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.AMETHYST_BLOCK_CHIME, 1.32f, 0.35f));
        }
    }

    @Override
    public void onClose() {
        if (!closing) {
            closing = true;
            closeAnimStartNs = System.nanoTime();
            HoloPadAnimState.onScreenClosing();
            if (this.minecraft != null) {
                this.minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.AMETHYST_BLOCK_CHIME, 0.82f, 0.25f));
            }
            return;
        }
        super.onClose();
    }

    @Override
    public void removed() {
        HoloPadAnimState.onScreenClosed();
        super.removed();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private void playClick() {
        if (this.minecraft != null) {
            this.minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), 1.15f, 0.35f));
        }
    }

    private String[] getBranchIds() {
        LinkedHashSet<String> set = new LinkedHashSet<>();
        for (CatalogLoader.AdvancementNode n : ClientCodexCache.getAdvancements()) {
            if (n != null && n.branch != null && !n.branch.isBlank()) set.add(n.branch);
        }
        if (set.isEmpty()) set.add("main");
        return set.toArray(new String[0]);
    }

    @Override
    public void render(GuiGraphics ctx, int mouseX, int mouseY, float delta) {
        long nowNs = System.nanoTime();
        double dtSec = Math.min(0.1, Math.max(0.001, (nowNs - lastFrameNs) / 1_000_000_000.0));
        lastFrameNs = nowNs;
        double lerp = 1.0 - Math.exp(-16.0 * dtSec);
        catScrollPx += (catScrollTarget - catScrollPx) * lerp;
        gridScrollPx += (gridScrollTarget - gridScrollPx) * lerp;
        readerScrollPx += (readerScrollTarget - readerScrollPx) * lerp;
        subModalScrollPx += (subModalScrollTarget - subModalScrollPx) * lerp;

        // Handle smooth holographic open / retract animation
        float visP;
        float openRaw = Math.min(1.0f, Math.max(0.0f, (nowNs - openAnimStartNs) / (float) OPEN_ANIM_NS));
        if (closing) {
            float closeRaw = Math.min(1.0f, Math.max(0.0f, (nowNs - closeAnimStartNs) / (float) CLOSE_ANIM_NS));
            if (closeRaw >= 1.0f) {
                super.onClose();
                return;
            }
            visP = 1.0f - HoloPadAnimState.easeInOutQuad(closeRaw);
        } else {
            visP = HoloPadAnimState.easeOutCubic(openRaw);
        }

        // Airy holographic atmospheric tint over live 3D world (lets world light shine through!)
        int bgA = Math.round(56.0f * visP);
        ctx.fill(0, 0, this.width, this.height, (bgA << 24) | 0x040B16);

        boolean animatingShell = visP < 0.999f;
        if (animatingShell) {
            float cx = winX + winW * 0.5f;
            float cy = winY + winH * 0.5f;
            float sx = 0.86f + 0.14f * visP;
            float sy = 0.76f + 0.24f * visP;
            float oy = (1.0f - visP) * 14.0f;
            ctx.pose().pushPose();
            ctx.pose().translate(cx, cy + oy, 0.0f);
            ctx.pose().scale(sx, sy, 1.0f);
            ctx.pose().translate(-cx, -cy, 0.0f);
        }

        // 1. Draw Holo-Pad Shell + Real-Time Ambient Holographic Decorations
        double timeSec = nowNs / 1_000_000_000.0;
        UiStyle.drawHoloShell(ctx, winX, winY, winW, winH);
        UiStyle.drawHoloAmbientEffects(ctx, winX, winY, winW, winH, timeSec);

        // Suppress hover highlights underneath when a secondary modal is open or shell is animating
        int baseMouseX = (hasSecondaryModal() || animatingShell) ? -9999 : mouseX;
        int baseMouseY = (hasSecondaryModal() || animatingShell) ? -9999 : mouseY;

        // 2. Draw Left Compact Vertical Icon Rail
        renderLeftRail(ctx, baseMouseX, baseMouseY);

        // 3. Draw Slim Top Status Bar
        renderTopBar(ctx, baseMouseX, baseMouseY, timeSec);

        // 4. Draw Active Tab Content (with smooth 150ms slide-in on tab/category switch)
        float slideT = tabSlideStartNs == 0L ? 1.0f : Math.min(1.0f, (nowNs - tabSlideStartNs) / (float) TAB_SLIDE_NS);
        float slideOffsetX = (1.0f - HoloPadAnimState.easeOutCubic(slideT)) * 10.0f;
        boolean sliding = slideOffsetX > 0.2f;
        if (sliding) {
            ctx.pose().pushPose();
            ctx.pose().translate(slideOffsetX, 0.0f, 0.0f);
        }
        SlotHitBox hoveredSlot = null;
        StarMapRenderer.LayoutNode hoveredStarNode = null;
        if (activeTab == TAB_OVERVIEW) {
            renderOverviewTab(ctx, baseMouseX, baseMouseY);
        } else if (activeTab == TAB_ADVANCEMENTS) {
            hoveredStarNode = renderStarMapTab(ctx, baseMouseX, baseMouseY);
        } else {
            hoveredSlot = renderDataBankTab(ctx, baseMouseX, baseMouseY);
        }
        if (sliding) {
            ctx.pose().popPose();
        }

        // 5. Secondary Modal Layer WITH REAL-TIME GAUSSIAN BLUR BACKDROP (elevated z=220, zero bleed-through!)
        if (hasSecondaryModal() && !animatingShell) {
            float mp = modalAnimProgress();
            HoloBlurBackdrop.renderBlurRegion(ctx, winX + 3, winY + 3, winW - 6, winH - 6, mp);
            ctx.pose().pushPose();
            ctx.pose().translate(0.0f, 0.0f, 220.0f);
            if (readerEntryId != null) {
                renderReaderModal(ctx, mouseX, mouseY);
            } else if (faithSubMenuOpen) {
                renderFaithModal(ctx, mouseX, mouseY);
            } else if (selectedRegionSubMenu != null) {
                renderRegionTowersModal(ctx, mouseX, mouseY);
            }
            ctx.pose().popPose();
        } else if (!animatingShell) {
            // 6. Floating Tooltips (only for Data Bank slots; Star-Map uses the dedicated right-hand Node Inspector!)
            if (hoveredSlot != null) {
                renderSlotTooltip(ctx, hoveredSlot, mouseX, mouseY);
            }
        }

        // Holographic projection scanline sweep during open/retract transition
        if (animatingShell) {
            int sweepY = winY + 6 + (int) ((winH - 12) * visP);
            ctx.fill(winX + 8, Math.max(winY + 6, sweepY - 4), winX + winW - 8, Math.min(winY + winH - 6, sweepY + 4), 0x3366ECFF);
            ctx.fill(winX + 8, Math.max(winY + 6, sweepY - 1), winX + winW - 8, Math.min(winY + winH - 6, sweepY + 1), 0xCC98F6FF);
            ctx.pose().popPose();
        }
    }

    private void renderLeftRail(GuiGraphics ctx, int mouseX, int mouseY) {
        UiStyle.drawHoloPanel(ctx, railX, railY, railW, railH, 0x7A081422, 0x99387FA6);

        // Mini Hologram Emblem at top of rail
        int ex = railX + (railW - 22) / 2;
        int ey = railY + 6;
        ctx.fill(ex, ey, ex + 22, ey + 20, 0xCC12344C);
        ctx.renderOutline(ex, ey, 22, 20, 0xCC5CE2FF);
        int dcx = ex + 11, dcy = ey + 10;
        ctx.fill(dcx, dcy - 5, dcx + 1, dcy + 6, 0xFF7AF0FF);
        ctx.fill(dcx - 3, dcy - 2, dcx + 4, dcy + 3, 0xFF7AF0FF);

        // 3 Main Tabs: 总览 / 星图 / 数据
        String[] labels = {"总览", "星图", "数据"};
        int btnW = railW - 6;
        int btnH = 34;
        int bx = railX + 3;
        int by = railY + 34;
        for (int i = 0; i < 3; i++) {
            boolean sel = (activeTab == i);
            boolean hov = mouseX >= bx && mouseX < bx + btnW && mouseY >= by && mouseY < by + btnH;
            UiStyle.drawHoloRailTab(ctx, this.font, bx, by, btnW, btnH, i, labels[i], sel, hov);
            by += btnH + 6;
        }

        // Bottom Close (X) button
        int closeH = 22;
        int closeY = railY + railH - closeH - 5;
        boolean closeHov = mouseX >= bx && mouseX < bx + btnW && mouseY >= closeY && mouseY < closeY + closeH;
        UiStyle.drawHoloCloseButton(ctx, bx, closeY, btnW, closeH, closeHov);
    }

    private void renderTopBar(GuiGraphics ctx, int mouseX, int mouseY, double timeSec) {
        UiStyle.drawHoloPanel(ctx, topBarX, topBarY, topBarW, topBarH, 0x7A0A1726, 0x99387FA6);
        UiStyle.drawHoloEqualizer(ctx, topBarX + 6, topBarY + 6, timeSec);
        String prefix = "HOLO-PAD // ";
        String pageTitle = switch (activeTab) {
            case TAB_OVERVIEW -> "探索总览";
            case TAB_ADVANCEMENTS -> "星图成就";
            default -> "收集数据库";
        };
        UiStyle.drawScaledString(ctx, this.font, prefix, topBarX + 22, topBarY + 8, 0.78f, 0xFF6CD6F5);
        int prefW = Math.round(this.font.width(prefix) * 0.78f);
        UiStyle.drawScaledString(ctx, this.font, pageTitle, topBarX + 23 + prefW, topBarY + 6, 1.12f, 0xFFF2FCFF);
        int titleEndX = topBarX + 26 + prefW + Math.round(this.font.width(pageTitle) * 1.12f);

        branchPillRects.clear();
        branchPillIds.clear();
        if (activeTab == TAB_ADVANCEMENTS) {
            String[] branches = getBranchIds();
            PlayerCodexData.ClientSummaryPayload summary = ClientCodexCache.getSummary();
            int[] prog = starMap.getBranchProgress(summary.unlockedAchievements);
            String progStr = prog[0] + "/" + prog[1];
            // Fixed-width slot for branch completion count so branch pills NEVER jump horizontally when switching!
            int fixedProgSlotW = 38;
            int progW = this.font.width(progStr);
            ctx.drawString(this.font, progStr, topBarX + topBarW - progW - 8, topBarY + 7, 0xFF6EEBFF, false);

            int pillGap = 3;
            int totalPillW = 0;
            int[] widths = new int[branches.length];
            String[] lbls = new String[branches.length];
            for (int i = 0; i < branches.length; i++) {
                lbls[i] = i < BRANCH_LABELS.length ? BRANCH_LABELS[i] : branches[i];
                widths[i] = Math.max(26, this.font.width(lbls[i]) + 10);
                totalPillW += widths[i] + (i > 0 ? pillGap : 0);
            }
            int px = topBarX + topBarW - fixedProgSlotW - 14 - totalPillW;
            int minPx = titleEndX + 8;
            if (px < minPx) px = minPx;
            int py = topBarY + 3;
            int ph = topBarH - 6;
            for (int i = 0; i < branches.length; i++) {
                int pw = widths[i];
                if (px + pw > topBarX + topBarW - fixedProgSlotW - 10) break;
                boolean sel = branches[i].equals(starMap.getBranch());
                boolean hov = mouseX >= px && mouseX < px + pw && mouseY >= py && mouseY < py + ph;
                UiStyle.drawHoloButton(ctx, px, py, pw, ph, sel, hov);
                int tw = this.font.width(lbls[i]);
                ctx.drawString(this.font, lbls[i], px + (pw - tw) / 2, py + 4, sel ? 0xFFF2FCFF : 0xFFA4C6DC, false);
                branchPillRects.add(new int[]{px, py, pw, ph});
                branchPillIds.add(branches[i]);
                px += pw + pillGap;
            }
        } else if (activeTab == TAB_COLLECTIBLES) {
            // Show current selected category progress bar ONLY (zero redundant filter/search controls!)
            CategoryTab cur = findCategoryTab(selectedCategory);
            if (cur != null) {
                int pct = cur.total > 0 ? (cur.unlocked * 100 / cur.total) : 0;
                String stat = cur.label + "  " + cur.unlocked + "/" + cur.total + " (" + pct + "%)";
                int barW = 54;
                int barX = topBarX + topBarW - barW - 8;
                int barY = topBarY + 9;
                ctx.fill(barX, barY, barX + barW, barY + 4, 0xCC162A3E);
                int fillW = cur.total > 0 ? Math.max(0, Math.min(barW, barW * cur.unlocked / cur.total)) : 0;
                if (fillW > 0) ctx.fill(barX, barY, barX + fillW, barY + 4, 0xFF000000 | (cur.accentRgb & 0xFFFFFF));
                int sw = this.font.width(stat);
                ctx.drawString(this.font, stat, barX - sw - 8, topBarY + 7, 0xFF7CEEFF, false);
            }
        } else {
            // Overview top-right: scan inventory micro button
            PlayerCodexData.ClientSummaryPayload summary = ClientCodexCache.getSummary();
            String scanLbl = "刷新扫描";
            overviewScanBtnW = this.font.width(scanLbl) + 12;
            overviewScanBtnH = topBarH - 6;
            overviewScanBtnX = topBarX + topBarW - overviewScanBtnW - 6;
            overviewScanBtnY = topBarY + 3;
            boolean hov = mouseX >= overviewScanBtnX && mouseX < overviewScanBtnX + overviewScanBtnW
                && mouseY >= overviewScanBtnY && mouseY < overviewScanBtnY + overviewScanBtnH;
            UiStyle.drawHoloButton(ctx, overviewScanBtnX, overviewScanBtnY, overviewScanBtnW, overviewScanBtnH, false, hov);
            ctx.drawString(this.font, scanLbl, overviewScanBtnX + 6, overviewScanBtnY + 4, 0xFFC8EEFF, false);

            String pct = String.format(Locale.ROOT, "探索度 %.1f%%", summary.explorationPercent);
            ctx.drawString(this.font, pct, overviewScanBtnX - this.font.width(pct) - 10, topBarY + 7, 0xFF7CEEFF, false);
        }
    }

    // ==================== TAB 2: DATA BANK (COLLECTIBLES + BOOKS + HOLOTEXTS) ====================

    private List<CategoryTab> buildCategoryTabs() {
        List<CategoryTab> tabs = new ArrayList<>();
        PlayerCodexData.ClientSummaryPayload summary = ClientCodexCache.getSummary();
        Map<String, PlayerCodexData.EntrySummary> unlockedMap = indexUnlockedEntries(summary);

        // 1. Dedicated Books Category
        List<LoreSlotView> books = buildLoreSlots("BOOK", unlockedMap);
        int booksUnlocked = 0;
        for (LoreSlotView s : books) if (s.isUnlocked()) booksUnlocked++;
        tabs.add(new CategoryTab(CAT_BOOKS, "书籍档案", 0x5FE8FF, booksUnlocked, books.size()));

        // 2. Dedicated Holotexts Category
        List<LoreSlotView> holos = buildLoreSlots("HOLOTEXT", unlockedMap);
        int holosUnlocked = 0;
        for (LoreSlotView s : holos) if (s.isUnlocked()) holosUnlocked++;
        tabs.add(new CategoryTab(CAT_HOLOTEXTS, "全息文本", 0x78F0C3, holosUnlocked, holos.size()));

        // 3. Item Collectible Categories (NO "ALL" tab!)
        List<CatalogLoader.CollectibleCategory> cats = ClientCodexCache.getCollectibleCategories();
        List<CatalogLoader.CollectibleDef> allItems = ClientCodexCache.getCollectibles();
        for (int i = 0; i < cats.size(); i++) {
            CatalogLoader.CollectibleCategory c = cats.get(i);
            if (c == null || c.id == null) continue;
            int total = 0, owned = 0;
            for (CatalogLoader.CollectibleDef item : allItems) {
                if (item != null && c.id.equals(item.categoryId)) {
                    total++;
                    if (summary.collectedCollectibles.contains(item.id)) owned++;
                }
            }
            String label = Component.translatable(c.nameKey == null || c.nameKey.isBlank() ? c.id : c.nameKey).getString();
            int accent = GROUP_ACCENT_PALETTE[(i + 2) % GROUP_ACCENT_PALETTE.length];
            tabs.add(new CategoryTab(c.id, label, accent, owned, total));
        }
        return tabs;
    }

    private CategoryTab findCategoryTab(String id) {
        List<CategoryTab> tabs = buildCategoryTabs();
        for (CategoryTab t : tabs) {
            if (t.id.equals(id)) return t;
        }
        return tabs.isEmpty() ? null : tabs.get(0);
    }

    private Map<String, PlayerCodexData.EntrySummary> indexUnlockedEntries(PlayerCodexData.ClientSummaryPayload summary) {
        Map<String, PlayerCodexData.EntrySummary> map = new LinkedHashMap<>();
        if (summary != null && summary.entries != null) {
            for (PlayerCodexData.EntrySummary e : summary.entries) {
                if (e != null && e.id != null) map.put(e.id, e);
            }
        }
        return map;
    }

    /** Builds fixed-order list of BOOK or HOLOTEXT slots (unlocked entries light up in place!). */
    private List<LoreSlotView> buildLoreSlots(String targetType, Map<String, PlayerCodexData.EntrySummary> unlockedMap) {
        List<LoreSlotView> out = new ArrayList<>();
        List<CatalogLoader.LoreSlotDef> catalogSlots = ClientCodexCache.getLoreSlots();
        Set<String> seen = new HashSet<>();
        int idx = 1;
        if (catalogSlots != null && !catalogSlots.isEmpty()) {
            for (CatalogLoader.LoreSlotDef s : catalogSlots) {
                if (s == null || s.id == null) continue;
                String t = (s.type == null || s.type.isBlank()) ? "BOOK" : s.type;
                if (!targetType.equals(t)) continue;
                seen.add(s.id);
                PlayerCodexData.EntrySummary unl = unlockedMap.get(s.id);
                String story = (s.storyline != null && !s.storyline.isBlank()) ? s.storyline.trim()
                    : ("HOLOTEXT".equals(targetType) ? "全息档案" : "未分类");
                out.add(new LoreSlotView(idx++, s.id, t, story, s.regionId, s.locationName, s.carrier,
                    s.dimension, s.x, s.y, s.z, s.pageCount, unl));
            }
        }
        // Append any unlocked entries not present in static catalog (backwards compat with older servers)
        for (PlayerCodexData.EntrySummary e : unlockedMap.values()) {
            if (seen.contains(e.id)) continue;
            String t = (e.entryType == null || e.entryType.isBlank()) ? "BOOK" : e.entryType;
            if (!targetType.equals(t)) continue;
            String story = (e.storyline != null && !e.storyline.isBlank()) ? e.storyline.trim()
                : ("HOLOTEXT".equals(targetType) ? "全息档案" : "未分类");
            out.add(new LoreSlotView(idx++, e.id, t, story, e.regionId, e.locationName, e.sourceCarrier,
                "minecraft:overworld", e.foundX, e.foundY, e.foundZ, e.pageCount, e));
        }
        return out;
    }

    private List<LoreGroup> groupLoreSlots(List<LoreSlotView> slots) {
        Map<String, List<LoreSlotView>> buckets = new LinkedHashMap<>();
        for (String ordered : STORYLINE_ORDER) {
            buckets.put(ordered, new ArrayList<>());
        }
        for (LoreSlotView s : slots) {
            buckets.computeIfAbsent(s.storyline, k -> new ArrayList<>()).add(s);
        }
        List<LoreGroup> out = new ArrayList<>();
        int colorIdx = 0;
        for (Map.Entry<String, List<LoreSlotView>> e : buckets.entrySet()) {
            List<LoreSlotView> list = e.getValue();
            if (list.isEmpty()) continue;
            int unl = 0;
            for (LoreSlotView s : list) if (s.isUnlocked()) unl++;
            int accent = GROUP_ACCENT_PALETTE[colorIdx % GROUP_ACCENT_PALETTE.length];
            colorIdx++;
            out.add(new LoreGroup(e.getKey(), accent, list, unl));
        }
        return out;
    }

    private SlotHitBox renderDataBankTab(GuiGraphics ctx, int mouseX, int mouseY) {
        visibleSlotHits.clear();
        catButtonBounds.clear();
        catButtonIds.clear();

        List<CategoryTab> catTabs = buildCategoryTabs();
        boolean validSelected = false;
        for (CategoryTab t : catTabs) {
            if (t.id.equals(selectedCategory)) { validSelected = true; break; }
        }
        if (!validSelected && !catTabs.isEmpty()) {
            selectedCategory = catTabs.get(0).id;
        }

        // Left Category Column
        int catW = Math.min(108, Math.max(84, contentW / 4));
        int catX = contentX;
        int catY = contentY;
        int catH = contentH;
        UiStyle.drawHoloPanel(ctx, catX, catY, catW, catH, 0x74081422, 0x99387FA6);

        int catBtnH = 20;
        int catGap = 4;
        int catListH = catTabs.size() * (catBtnH + catGap) + 8;
        int catViewH = catH - 28;
        catScrollMax = Math.max(0.0, catListH - catViewH);
        catScrollTarget = Math.max(0.0, Math.min(catScrollMax, catScrollTarget));

        ctx.enableScissor(catX + 1, catY + 4, catX + catW - 1, catY + catViewH + 4);
        int cy = catY + 6 - (int) Math.round(catScrollPx);
        for (CategoryTab t : catTabs) {
            int bx = catX + 4;
            int bw = catW - 8;
            boolean sel = t.id.equals(selectedCategory);
            boolean hov = mouseX >= bx && mouseX < bx + bw && mouseY >= cy && mouseY < cy + catBtnH
                && mouseY >= catY + 4 && mouseY <= catY + catViewH + 4;
            int bg = sel ? 0xB8184460 : (hov ? 0x99142E46 : 0x660D1A2C);
            int rim = sel ? (0xEE000000 | t.accentRgb) : (hov ? 0x994894BE : 0x662A4864);
            UiStyle.fillRoundedRect(ctx, bx, cy, bw, catBtnH, 4, bg);
            UiStyle.outlineRoundedRect(ctx, bx, cy, bw, catBtnH, 4, rim);
            if (sel) {
                ctx.fill(bx + 2, cy + 4, bx + 4, cy + catBtnH - 4, 0xFF000000 | t.accentRgb);
            }
            ctx.fill(bx + 7, cy + 8, bx + 10, cy + 11, 0xFF000000 | t.accentRgb);
            String cnt = t.unlocked + "/" + t.total;
            int cntW = Math.round(this.font.width(cnt) * 0.80f);
            int maxLblW = bw - cntW - 19;
            String lbl = trimToWidth(t.label, maxLblW);
            UiStyle.drawScaledString(ctx, this.font, lbl, bx + 13, cy + 6.5f, 0.92f, sel ? 0xFFF4FCFF : 0xFFB8D0E4);
            UiStyle.drawScaledString(ctx, this.font, cnt, bx + bw - cntW - 5, cy + 7.2f, 0.80f, sel ? (0xFF000000 | t.accentRgb) : 0xFF7A9AB4);

            catButtonBounds.add(new int[]{bx, cy, bw, catBtnH});
            catButtonIds.add(t.id);
            cy += catBtnH + catGap;
        }
        ctx.disableScissor();

        // Subtle hint at bottom of category panel
        UiStyle.drawScaledString(ctx, this.font, "左键阅读 · 右键定位", catX + 6, catY + catH - 11, 0.78f, 0xFF7396B2);

        // Right Main Grid Panel
        int gridX = catX + catW + 6;
        int gridY = contentY;
        int gridW = contentX + contentW - gridX;
        int gridH = contentH;
        UiStyle.drawHoloPanel(ctx, gridX, gridY, gridW, gridH, 0x70071220, 0x99387FA6);

        int slotSize = 26;
        int gap = 5;
        int pad = 8;
        int innerW = gridW - pad * 2 - 6;
        int cols = Math.max(4, (innerW + gap) / (slotSize + gap));

        SlotHitBox hovered = null;
        if (CAT_BOOKS.equals(selectedCategory) || CAT_HOLOTEXTS.equals(selectedCategory)) {
            hovered = renderGroupedLoreGrid(ctx, gridX, gridY, gridW, gridH, pad, cols, slotSize, gap,
                CAT_BOOKS.equals(selectedCategory) ? "BOOK" : "HOLOTEXT", mouseX, mouseY);
        } else {
            hovered = renderItemCollectiblesGrid(ctx, gridX, gridY, gridW, gridH, pad, cols, slotSize, gap,
                selectedCategory, mouseX, mouseY);
        }

        // Slim cyan scrollbar on right edge of grid
        if (gridScrollMax > 1.0) {
            int sbX = gridX + gridW - 5;
            int sbY = gridY + 6;
            int sbH = gridH - 12;
            ctx.fill(sbX, sbY, sbX + 3, sbY + sbH, 0x88142436);
            int thumbH = Math.max(16, (int) (sbH * (gridH / (gridH + gridScrollMax))));
            int thumbY = sbY + (int) ((sbH - thumbH) * (gridScrollPx / gridScrollMax));
            ctx.fill(sbX, thumbY, sbX + 3, thumbY + thumbH, 0xDD58D8F8);
        }

        return hovered;
    }

    private SlotHitBox renderGroupedLoreGrid(GuiGraphics ctx, int gx, int gy, int gw, int gh,
                                             int pad, int cols, int slotSize, int gap,
                                             String targetType, int mouseX, int mouseY) {
        PlayerCodexData.ClientSummaryPayload summary = ClientCodexCache.getSummary();
        Map<String, PlayerCodexData.EntrySummary> unlockedMap = indexUnlockedEntries(summary);
        List<LoreSlotView> slots = buildLoreSlots(targetType, unlockedMap);
        List<LoreGroup> groups = groupLoreSlots(slots);

        if (groups.isEmpty()) {
            String empty = "当前地图包尚未配置该类档案";
            ctx.drawString(this.font, empty, gx + (gw - this.font.width(empty)) / 2, gy + gh / 2 - 4, 0xFF7B9AB2, false);
            gridScrollMax = 0.0;
            return null;
        }

        int totalContentH = pad;
        for (LoreGroup g : groups) {
            int rows = (g.items.size() + cols - 1) / cols;
            totalContentH += 16 + rows * (slotSize + gap) + 6;
        }
        gridScrollMax = Math.max(0.0, totalContentH - gh + pad);
        gridScrollTarget = Math.max(0.0, Math.min(gridScrollMax, gridScrollTarget));

        SlotHitBox hovered = null;
        ctx.enableScissor(gx + 1, gy + 1, gx + gw - 1, gy + gh - 1);
        int curY = gy + pad - (int) Math.round(gridScrollPx);
        boolean isHolo = "HOLOTEXT".equals(targetType);

        for (LoreGroup g : groups) {
            if (curY + 14 >= gy && curY <= gy + gh) {
                UiStyle.drawHoloSectionDivider(ctx, this.font, gx + pad, curY, gw - pad * 2 - 6,
                    g.name, g.unlockedCount, g.items.size(), g.accentRgb);
            }
            curY += 16;

            for (int i = 0; i < g.items.size(); i++) {
                int r = i / cols;
                int c = i % cols;
                int sx = gx + pad + c * (slotSize + gap);
                int sy = curY + r * (slotSize + gap);
                if (sy + slotSize < gy || sy > gy + gh) continue;

                LoreSlotView sv = g.items.get(i);
                boolean hov = mouseX >= sx && mouseX < sx + slotSize && mouseY >= sy && mouseY < sy + slotSize
                    && mouseY >= gy + 1 && mouseY < gy + gh - 1;
                UiStyle.drawHoloSlot(ctx, sx, sy, slotSize, sv.isUnlocked(), hov, g.accentRgb, sv.isNew());

                int icx = sx + slotSize / 2;
                int icy = sy + slotSize / 2;
                if (isHolo) {
                    UiStyle.drawHoloTerminalGlyph(ctx, icx, icy, g.accentRgb, sv.isUnlocked());
                } else {
                    UiStyle.drawHoloBookGlyph(ctx, icx, icy, g.accentRgb, sv.isUnlocked());
                }
                if (!sv.isUnlocked()) {
                    ctx.drawString(this.font, "?", icx - 2, icy - 4, 0xFF4F667E, false);
                }

                SlotHitBox hb = new SlotHitBox(sx, sy, slotSize, sv, g.accentRgb);
                visibleSlotHits.add(hb);
                if (hov) hovered = hb;
            }
            int rows = (g.items.size() + cols - 1) / cols;
            curY += rows * (slotSize + gap) + 6;
        }
        ctx.disableScissor();
        return hovered;
    }

    private SlotHitBox renderItemCollectiblesGrid(GuiGraphics ctx, int gx, int gy, int gw, int gh,
                                                 int pad, int cols, int slotSize, int gap,
                                                 String categoryId, int mouseX, int mouseY) {
        PlayerCodexData.ClientSummaryPayload summary = ClientCodexCache.getSummary();
        List<CatalogLoader.CollectibleDef> items = new ArrayList<>();
        for (CatalogLoader.CollectibleDef c : ClientCodexCache.getCollectibles()) {
            if (c != null && categoryId.equals(c.categoryId)) items.add(c);
        }
        if (items.isEmpty()) {
            String empty = "该分类暂无收集条目";
            ctx.drawString(this.font, empty, gx + (gw - this.font.width(empty)) / 2, gy + gh / 2 - 4, 0xFF7B9AB2, false);
            gridScrollMax = 0.0;
            return null;
        }

        CategoryTab tab = findCategoryTab(categoryId);
        int accent = tab != null ? tab.accentRgb : 0x5FE8FF;
        int rows = (items.size() + cols - 1) / cols;
        int totalH = pad + 16 + rows * (slotSize + gap) + pad;
        gridScrollMax = Math.max(0.0, totalH - gh);
        gridScrollTarget = Math.max(0.0, Math.min(gridScrollMax, gridScrollTarget));

        SlotHitBox hovered = null;
        ctx.enableScissor(gx + 1, gy + 1, gx + gw - 1, gy + gh - 1);
        int curY = gy + pad - (int) Math.round(gridScrollPx);
        int ownedCnt = tab != null ? tab.unlocked : 0;
        UiStyle.drawHoloSectionDivider(ctx, this.font, gx + pad, curY, gw - pad * 2 - 6,
            tab != null ? tab.label : categoryId, ownedCnt, items.size(), accent);
        curY += 16;

        for (int i = 0; i < items.size(); i++) {
            int r = i / cols;
            int c = i % cols;
            int sx = gx + pad + c * (slotSize + gap);
            int sy = curY + r * (slotSize + gap);
            if (sy + slotSize < gy || sy > gy + gh) continue;

            CatalogLoader.CollectibleDef def = items.get(i);
            boolean owned = summary.collectedCollectibles.contains(def.id);
            boolean hov = mouseX >= sx && mouseX < sx + slotSize && mouseY >= sy && mouseY < sy + slotSize
                && mouseY >= gy + 1 && mouseY < gy + gh - 1;
            UiStyle.drawHoloSlot(ctx, sx, sy, slotSize, owned, hov, accent, false);

            if (owned) {
                ItemStack icon = resolveCollectibleIcon(def);
                ctx.renderItem(icon, sx + (slotSize - 16) / 2, sy + (slotSize - 16) / 2);
            } else {
                ctx.drawString(this.font, "?", sx + slotSize / 2 - 2, sy + slotSize / 2 - 4, 0xFF4F667E, false);
            }

            SlotHitBox hb = new SlotHitBox(sx, sy, slotSize, def, i + 1, owned, accent);
            visibleSlotHits.add(hb);
            if (hov) hovered = hb;
        }
        ctx.disableScissor();
        return hovered;
    }

    private void renderSlotTooltip(GuiGraphics ctx, SlotHitBox hb, int mouseX, int mouseY) {
        String num = String.format(Locale.ROOT, "#%03d", hb.index);
        if (hb.loreSlot != null) {
            LoreSlotView s = hb.loreSlot;
            String header = num + "  ·  " + s.storyline;
            if (s.isUnlocked()) {
                PlayerCodexData.EntrySummary e = s.unlocked;
                List<String> lines = new ArrayList<>();
                String loc = (e.locationName != null && !e.locationName.isBlank()) ? e.locationName : resolveRegionLabel(e.regionId);
                lines.add("发现地点：" + loc);
                String carrier = (e.sourceCarrier != null && !e.sourceCarrier.isBlank()) ? e.sourceCarrier : ("HOLOTEXT".equals(s.type) ? "全息终端" : "书籍");
                lines.add("载体：" + carrier + (e.pageCount > 0 ? "  ·  共 " + e.pageCount + " 页" : ""));
                boolean hasPos = s.hasCoords();
                if (hasPos && "FOUND_ONLY".equals(WayfarerClientConfig.get().coordinateDisplayMode)) {
                    lines.add("坐标：(" + s.effX() + ", " + s.effY() + ", " + s.effZ() + ")");
                }
                boolean tracking = WayfarerAtlasClientMod.isNavigatingTo("lore:" + s.id);
                String footer = hasPos
                    ? (tracking ? "▶ 正在导航 · 右键取消 · 左键阅读" : "左键阅读 · 右键全息导航 · Shift+右键地图")
                    : "左键点击：打开全息阅读器";
                UiStyle.drawHoloTooltip(ctx, this.font, mouseX, mouseY, this.width, this.height,
                    header, e.title, lines, footer, hb.accentRgb, s.isNew());
            } else {
                String sp = WayfarerClientConfig.get().uncompletedSpoilerMode;
                boolean allowNav = !"NONE".equals(sp) && s.hasCoords();
                boolean tracking = WayfarerAtlasClientMod.isNavigatingTo("lore:" + s.id);
                List<String> lines = new ArrayList<>();
                lines.add("所属区域：" + resolveRegionLabel(s.regionId));
                if ("GUIDE".equals(sp) && s.hasCoords()) {
                    lines.add("坐标：(" + s.effX() + ", " + s.effY() + ", " + s.effZ() + ")");
                }
                lines.add("状态：尚未收录");
                String footer = allowNav
                    ? (tracking ? "▶ 正在导航 · 右键取消" : "右键全息导航 · Shift+右键地图")
                    : "";
                UiStyle.drawHoloTooltip(ctx, this.font, mouseX, mouseY, this.width, this.height,
                    header, "？？？", lines, footer, 0x5C7894, false);
            }
        } else if (hb.collectible != null) {
            CatalogLoader.CollectibleDef c = hb.collectible;
            CategoryTab tab = findCategoryTab(c.categoryId);
            String header = num + "  ·  " + (tab != null ? tab.label : c.categoryId);
            boolean hasPos = (c.x != 0 || c.z != 0);
            boolean tracking = WayfarerAtlasClientMod.isNavigatingTo("col:" + c.id);
            if (hb.unlocked) {
                String name = (c.name != null && !c.name.isBlank()) ? c.name : c.id;
                List<String> lines = new ArrayList<>();
                if (c.locationName != null && !c.locationName.isBlank()) lines.add("出处：" + c.locationName);
                else if (c.regionId != null && !c.regionId.isBlank()) lines.add("区域：" + resolveRegionLabel(c.regionId));
                if (hasPos && "FOUND_ONLY".equals(WayfarerClientConfig.get().coordinateDisplayMode)) {
                    lines.add("坐标：(" + c.x + ", " + c.y + ", " + c.z + ")");
                }
                if (c.description != null && !c.description.isBlank()) {
                    for (FormattedCharSequence seq : this.font.split(Component.literal(c.description), 196)) {
                        if (lines.size() >= 4) break;
                        lines.add(extractPlain(seq));
                    }
                }
                String footer = hasPos
                    ? (tracking ? "▶ 正在导航 · 右键取消" : "右键全息导航 · Shift+右键地图")
                    : "已收录入库";
                UiStyle.drawHoloTooltip(ctx, this.font, mouseX, mouseY, this.width, this.height,
                    header, name, lines, footer, hb.accentRgb, false);
            } else {
                String sp = WayfarerClientConfig.get().uncompletedSpoilerMode;
                boolean allowNav = !"NONE".equals(sp) && hasPos;
                List<String> lines = new ArrayList<>();
                if (!"NONE".equals(sp)) {
                    lines.add("线索：" + ((c.hint != null && !c.hint.isBlank()) ? c.hint : resolveRegionLabel(c.regionId)));
                } else {
                    lines.add("所属区域：" + resolveRegionLabel(c.regionId));
                }
                if ("GUIDE".equals(sp) && hasPos) {
                    lines.add("坐标：(" + c.x + ", " + c.y + ", " + c.z + ")");
                }
                lines.add("状态：尚未发现");
                String footer = allowNav
                    ? (tracking ? "▶ 正在导航 · 右键取消" : "右键全息导航 · Shift+右键地图")
                    : "";
                UiStyle.drawHoloTooltip(ctx, this.font, mouseX, mouseY, this.width, this.height,
                    header, "？？？", lines, footer, 0x5C7894, false);
            }
        }
    }

    // ==================== SECONDARY MODAL: BOOK / HOLOTEXT READER (GAUSSIAN BLUR) ====================

    private void renderReaderModal(GuiGraphics ctx, int mouseX, int mouseY) {
        PlayerCodexData.ClientSummaryPayload summary = ClientCodexCache.getSummary();
        PlayerCodexData.EntrySummary entry = indexUnlockedEntries(summary).get(readerEntryId);
        if (entry == null) {
            closeSecondaryModal();
            return;
        }

        modalW = Math.min(winW - 56, 396);
        modalH = Math.min(winH - 42, 276);
        modalX = winX + (winW - modalW) / 2;
        modalY = winY + (winH - modalH) / 2;
        UiStyle.drawHoloModalFrame(ctx, modalX, modalY, modalW, modalH);

        // Header (L3 tag + L1 book title)
        String typeLbl = "HOLOTEXT".equals(entry.entryType) ? "全息文本" : "书籍档案";
        String subHdr = String.format(Locale.ROOT, "ARCHIVE #%03d  //  %s", Math.max(1, readerSlotIndex), typeLbl);
        UiStyle.drawScaledString(ctx, this.font, subHdr, modalX + 14, modalY + 9, 0.78f, 0xFF66E8FF);
        UiStyle.drawScaledString(ctx, this.font, trimToWidth(entry.title, modalW - 96), modalX + 14, modalY + 19, 1.18f, 0xFFF6FCFF);

        // Close button top-right
        modalCloseW = 46;
        modalCloseH = 16;
        modalCloseX = modalX + modalW - modalCloseW - 10;
        modalCloseY = modalY + 10;
        boolean closeHov = mouseX >= modalCloseX && mouseX < modalCloseX + modalCloseW
            && mouseY >= modalCloseY && mouseY < modalCloseY + modalCloseH;
        UiStyle.drawHoloButton(ctx, modalCloseX, modalCloseY, modalCloseW, modalCloseH, false, closeHov);
        ctx.drawString(this.font, "× 返回", modalCloseX + 8, modalCloseY + 4, 0xFFE2F6FF, false);

        // Metadata pills
        int pillY = modalY + 35;
        int px = modalX + 14;
        String[] pills = {
            entry.storyline != null ? entry.storyline : typeLbl,
            entry.locationName != null ? entry.locationName : resolveRegionLabel(entry.regionId),
            "载体：" + (entry.sourceCarrier != null ? entry.sourceCarrier : "书籍")
        };
        for (String p : pills) {
            if (p == null || p.isBlank()) continue;
            int pw = this.font.width(p) + 10;
            if (px + pw > modalX + modalW - 12) break;
            ctx.fill(px, pillY, px + pw, pillY + 13, 0xCC133248);
            ctx.renderOutline(px, pillY, pw, 13, 0x884EC2E8);
            ctx.drawString(this.font, p, px + 5, pillY + 3, 0xFFBCEAFF, false);
            px += pw + 5;
        }

        // Body Container (opaque deep-space glass so blurred backdrop never interferes with reading)
        int bodyX = modalX + 12;
        int bodyY = modalY + 54;
        int bodyW = modalW - 24;
        int bodyH = modalH - 84;
        UiStyle.drawHoloPanel(ctx, bodyX, bodyY, bodyW, bodyH, 0xFA0B1626, 0xAA3A7FA6);

        List<String> pages = ClientCodexCache.getBody(entry.id);
        if (pages == null) {
            readerScrollMax = 0.0;
            long now = System.currentTimeMillis();
            Long lastReq = pendingBodyReqMs.get(entry.id);
            if ((lastReq == null || (now - lastReq) >= 3000L)
                && ClientPlayNetworking.canSend(WayfarerPackets.C2S_REQ_ENTRY_BODY)) {
                pendingBodyReqMs.put(entry.id, now);
                FriendlyByteBuf buf = PacketByteBufs.create();
                buf.writeUtf(entry.id, 128);
                ClientPlayNetworking.send(WayfarerPackets.C2S_REQ_ENTRY_BODY, buf);
            }
            String loading = "正在从档案核心解码正文...";
            ctx.drawString(this.font, loading, bodyX + (bodyW - this.font.width(loading)) / 2, bodyY + bodyH / 2 - 4, 0xFF7CE8FF, false);
        } else {
            pendingBodyReqMs.remove(entry.id);
            int wrapW = Math.max(60, bodyW - 22);
            List<FormattedCharSequence> wrapped = new ArrayList<>();
            if (continuousMode) {
                for (int pi = 0; pi < pages.size(); pi++) {
                    String p = pages.get(pi);
                    if (pages.size() > 1) {
                        wrapped.add(Component.literal("§b— 第 " + (pi + 1) + " 页 —").getVisualOrderText());
                    }
                    wrapped.addAll(this.font.split(Component.literal(p == null ? "" : p), wrapW));
                    wrapped.add(FormattedCharSequence.EMPTY);
                }
            } else if (!pages.isEmpty()) {
                readerPage = Math.max(0, Math.min(readerPage, pages.size() - 1));
                wrapped.addAll(this.font.split(Component.literal(pages.get(readerPage)), wrapW));
            }

            int lineH = 11;
            int totalTextH = wrapped.size() * lineH + 14;
            readerScrollMax = Math.max(0.0, totalTextH - bodyH);
            readerScrollTarget = Math.max(0.0, Math.min(readerScrollMax, readerScrollTarget));

            ctx.enableScissor(bodyX + 1, bodyY + 1, bodyX + bodyW - 1, bodyY + bodyH - 1);
            int ty = bodyY + 8 - (int) Math.round(readerScrollPx);
            for (FormattedCharSequence seq : wrapped) {
                if (ty + lineH >= bodyY && ty <= bodyY + bodyH) {
                    ctx.drawString(this.font, seq, bodyX + 10, ty, 0xFFE4EFF8, false);
                }
                ty += lineH;
            }
            ctx.disableScissor();

            if (readerScrollMax > 1.0) {
                int sbX = bodyX + bodyW - 5;
                int sbY = bodyY + 4;
                int sbH = bodyH - 8;
                ctx.fill(sbX, sbY, sbX + 3, sbY + sbH, 0x88142436);
                int thumbH = Math.max(14, (int) (sbH * (bodyH / (bodyH + readerScrollMax))));
                int thumbY = sbY + (int) ((sbH - thumbH) * (readerScrollPx / readerScrollMax));
                ctx.fill(sbX, thumbY, sbX + 3, thumbY + thumbH, 0xDD62E2FF);
            }
        }

        // Footer controls
        int fy = modalY + modalH - 24;
        int fh = 16;
        readerPrevW = 48; readerPrevH = fh;
        readerPrevX = modalX + 12; readerPrevY = fy;
        readerNextW = 48; readerNextH = fh;
        readerNextX = readerPrevX + readerPrevW + 6; readerNextY = fy;
        if (!continuousMode && pages != null && pages.size() > 1) {
            boolean pHov = mouseX >= readerPrevX && mouseX < readerPrevX + readerPrevW && mouseY >= readerPrevY && mouseY < readerPrevY + readerPrevH;
            boolean nHov = mouseX >= readerNextX && mouseX < readerNextX + readerNextW && mouseY >= readerNextY && mouseY < readerNextY + readerNextH;
            UiStyle.drawHoloButton(ctx, readerPrevX, readerPrevY, readerPrevW, readerPrevH, false, pHov);
            UiStyle.drawHoloButton(ctx, readerNextX, readerNextY, readerNextW, readerNextH, false, nHov);
            ctx.drawString(this.font, "< 上页", readerPrevX + 9, readerPrevY + 4, 0xFFD8F2FF, false);
            ctx.drawString(this.font, "下页 >", readerNextX + 9, readerNextY + 4, 0xFFD8F2FF, false);
            String pg = "第 " + (readerPage + 1) + " / " + pages.size() + " 页";
            ctx.drawString(this.font, pg, modalX + (modalW - this.font.width(pg)) / 2, fy + 4, 0xFF7CEBFF, false);
        } else if (pages != null) {
            String pg = "连续阅读 · 共 " + Math.max(1, pages.size()) + " 页";
            ctx.drawString(this.font, pg, modalX + 14, fy + 4, 0xFF7CEBFF, false);
        }

        // Mode toggle pill bottom-right
        String modeLbl = continuousMode ? "切至翻页" : "切至连续";
        readerModeW = this.font.width(modeLbl) + 14;
        readerModeH = fh;
        readerModeX = modalX + modalW - readerModeW - 12;
        readerModeY = fy;
        boolean mHov = mouseX >= readerModeX && mouseX < readerModeX + readerModeW && mouseY >= readerModeY && mouseY < readerModeY + readerModeH;
        UiStyle.drawHoloButton(ctx, readerModeX, readerModeY, readerModeW, readerModeH, false, mHov);
        ctx.drawString(this.font, modeLbl, readerModeX + 7, readerModeY + 4, 0xFFE2F6FF, false);
    }

    // ==================== TAB 0: OVERVIEW (HOLO-PAD) ====================

    private void renderOverviewTab(GuiGraphics ctx, int mouseX, int mouseY) {
        overviewRegionRects.clear();
        overviewRegionIds.clear();
        PlayerCodexData.ClientSummaryPayload summary = ClientCodexCache.getSummary();
        Map<String, PlayerCodexData.EntrySummary> unlockedMap = indexUnlockedEntries(summary);

        // Top 4 Stat Cards (adaptive height so all 4 regions below ALWAYS fit on compact mobile screens)
        int cardGap = 6;
        int cardW = (contentW - cardGap * 3) / 4;
        int cardH = Math.min(42, Math.max(32, contentH / 4));
        int cy = contentY;

        int totalTowers = ClientCodexCache.getTotalWaypoints();
        int booksCnt = 0, holosCnt = 0;
        for (PlayerCodexData.EntrySummary e : unlockedMap.values()) {
            if ("HOLOTEXT".equals(e.entryType)) holosCnt++;
            else booksCnt++;
        }
        int totalCol = ClientCodexCache.getCollectibles().size();

        String[][] stats = {
            {"探索覆盖", String.format(Locale.ROOT, "%.1f%%", summary.explorationPercent), "0x5FE8FF"},
            {"传送塔网络", summary.towersActivated + " / " + totalTowers, "0xF5CD5F"},
            {"档案收录", (booksCnt + holosCnt) + " 篇", "0x78F0C3"},
            {"物品收藏", summary.collectedCollectibles.size() + " / " + totalCol, "0xB996F5"}
        };
        for (int i = 0; i < 4; i++) {
            int cx = contentX + i * (cardW + cardGap);
            int accent = Integer.decode(stats[i][2]);
            UiStyle.drawHoloPanel(ctx, cx, cy, cardW, cardH, 0xC00A1626, 0xAA000000 | accent);
            ctx.fill(cx + 1, cy + 1, cx + cardW - 1, cy + 3, 0xFF000000 | accent);
            UiStyle.drawScaledString(ctx, this.font, stats[i][0], cx + 8, cy + 7, 0.80f, 0xFF9AC4DC);
            UiStyle.drawScaledString(ctx, this.font, stats[i][1], cx + 8, cy + 20, 1.28f, 0xFFF4FCFF);
        }

        // Region Grid (Click any region -> Gaussian Blur Region Towers Modal)
        int regY = cy + cardH + 6;
        int regAreaH = Math.max(60, contentH - cardH - 34);
        UiStyle.drawHoloPanel(ctx, contentX, regY, contentW, regAreaH, 0x74081422, 0x99387FA6);
        UiStyle.drawHoloSectionDivider(ctx, this.font, contentX + 8, regY + 5, contentW - 16,
            "大区探索与传送塔", summary.visitedRegions.size(), Math.max(1, ClientCodexCache.getRegions().size()), 0x5FE8FF);

        List<CatalogLoader.RegionDef> regs = ClientCodexCache.getRegions();
        int rCols = 2;
        int rRows = Math.max(1, (regs.size() + rCols - 1) / rCols);
        int rGap = regAreaH < 105 ? 4 : 6;
        int rW = (contentW - 16 - rGap) / rCols;
        int availH = Math.max(24, regAreaH - 24 - (rRows - 1) * rGap);
        int rH = Math.max(22, Math.min(50, availH / rRows));
        for (int i = 0; i < regs.size(); i++) {
            CatalogLoader.RegionDef r = regs.get(i);
            if (r == null) continue;
            int col = i % rCols;
            int row = i / rCols;
            int rx = contentX + 8 + col * (rW + rGap);
            int ry = regY + 19 + row * (rH + rGap);
            boolean visited = summary.visitedRegions.contains(r.id);
            boolean hov = mouseX >= rx && mouseX < rx + rW && mouseY >= ry && mouseY < ry + rH;
            UiStyle.drawHoloPanel(ctx, rx, ry, rW, rH, hov ? 0xDD163850 : (visited ? 0xCC0E2236 : 0xAA0C1420),
                hov ? 0xFF7CEEFF : (visited ? 0xAA46B4DC : 0x6630465E));
            UiStyle.drawRegionIcon(ctx, r.id, rx + 7, ry + (rH - 16) / 2, visited);
            int nameY = ry + Math.max(3, (rH - 19) / 2);
            int subY = nameY + 11;
            UiStyle.drawScaledString(ctx, this.font, r.name != null ? r.name : r.id, rx + 28, nameY, 1.02f, visited ? 0xFFF4FCFF : 0xFF8AA4BC);
            List<CatalogLoader.WaypointNodeDef> wps = ClientCodexCache.getWaypointsByRegion(r.id);
            int lit = 0;
            for (CatalogLoader.WaypointNodeDef w : wps) if (summary.unlockedTowers.contains(w.id)) lit++;
            String sub = "传送塔 " + lit + "/" + Math.max(r.totalTowers, wps.size()) + "  ·  点击查看";
            UiStyle.drawScaledString(ctx, this.font, trimToWidth(sub, rW - 34), rx + 28, subY, 0.78f, 0xFF7FBCD8);
            overviewRegionRects.add(new int[]{rx, ry, rW, rH});
            overviewRegionIds.add(r.id);
        }

        // Bottom Faith / Pantheon Button (opens Gaussian Blur Faith Modal)
        overviewFaithBtnW = contentW;
        overviewFaithBtnH = 22;
        overviewFaithBtnX = contentX;
        overviewFaithBtnY = contentY + contentH - overviewFaithBtnH;
        boolean fHov = mouseX >= overviewFaithBtnX && mouseX < overviewFaithBtnX + overviewFaithBtnW
            && mouseY >= overviewFaithBtnY && mouseY < overviewFaithBtnY + overviewFaithBtnH;
        UiStyle.drawHoloButton(ctx, overviewFaithBtnX, overviewFaithBtnY, overviewFaithBtnW, overviewFaithBtnH, false, fHov);
        String fLbl = "查看神明信仰与供奉档案（" + ClientCodexCache.getDeities().size() + " 位）";
        ctx.drawString(this.font, fLbl, overviewFaithBtnX + (overviewFaithBtnW - this.font.width(fLbl)) / 2,
            overviewFaithBtnY + 7, 0xFFE2F6FF, false);
    }

    private void renderFaithModal(GuiGraphics ctx, int mouseX, int mouseY) {
        modalW = Math.min(winW - 56, 396);
        modalH = Math.min(winH - 42, 270);
        modalX = winX + (winW - modalW) / 2;
        modalY = winY + (winH - modalH) / 2;
        UiStyle.drawHoloModalFrame(ctx, modalX, modalY, modalW, modalH);

        UiStyle.drawScaledString(ctx, this.font, "PANTHEON ARCHIVE //", modalX + 14, modalY + 9, 0.78f, 0xFF66E8FF);
        UiStyle.drawScaledString(ctx, this.font, "神明信仰与供奉档案", modalX + 14, modalY + 18, 1.12f, 0xFFF6FCFF);
        modalCloseW = 46; modalCloseH = 16;
        modalCloseX = modalX + modalW - modalCloseW - 10; modalCloseY = modalY + 10;
        boolean cHov = mouseX >= modalCloseX && mouseX < modalCloseX + modalCloseW && mouseY >= modalCloseY && mouseY < modalCloseY + modalCloseH;
        UiStyle.drawHoloButton(ctx, modalCloseX, modalCloseY, modalCloseW, modalCloseH, false, cHov);
        ctx.drawString(this.font, "× 返回", modalCloseX + 8, modalCloseY + 4, 0xFFE2F6FF, false);

        int bx = modalX + 12, by = modalY + 32, bw = modalW - 24, bh = modalH - 44;
        UiStyle.drawHoloPanel(ctx, bx, by, bw, bh, 0xC80B1626, 0x882E6686);

        PlayerCodexData.ClientSummaryPayload summary = ClientCodexCache.getSummary();
        List<CatalogLoader.DeityDef> deities = ClientCodexCache.getDeities();
        if (deities.isEmpty()) {
            String empty = "当前地图包尚未配置神明信仰与供奉档案 (deities_catalog.json)";
            ctx.drawString(this.font, trimToWidth(empty, bw - 16), bx + 10, by + bh / 2 - 4, 0xFF88A8C0, false);
            subModalScrollMax = 0.0;
            return;
        }
        String spoiler = WayfarerClientConfig.get().uncompletedSpoilerMode;
        boolean showOfferings = !"NONE".equals(spoiler);
        int rowH = showOfferings ? 74 : 48;
        subModalScrollMax = Math.max(0.0, deities.size() * (rowH + 6) + 12 - bh);
        subModalScrollTarget = Math.max(0.0, Math.min(subModalScrollMax, subModalScrollTarget));

        subModalRowHits.clear();
        ctx.enableScissor(bx + 1, by + 1, bx + bw - 1, by + bh - 1);
        int cy = by + 6 - (int) Math.round(subModalScrollPx);
        for (CatalogLoader.DeityDef d : deities) {
            if (cy + rowH >= by && cy <= by + bh) {
                int lv = summary.deityDevotion.getOrDefault(d.id, 0);
                int maxLv = Math.max(1, d.maxLevel);
                int acc = (int) d.accentColor & 0xFFFFFF;
                String navId = "deity:" + d.id;
                boolean tracking = WayfarerAtlasClientMod.isNavigatingTo(navId);
                boolean hasPos = (d.x != 0 || d.z != 0);
                boolean hov = mouseX >= bx + 6 && mouseX < bx + bw - 6 && mouseY >= Math.max(by, cy) && mouseY < Math.min(by + bh, cy + rowH);
                UiStyle.drawHoloPanel(ctx, bx + 6, cy, bw - 12, rowH,
                    tracking ? 0xCC12344A : (hov ? 0xBB10263A : 0x990D1D30),
                    tracking ? 0xFF7AF2CE : (0xAA000000 | acc));
                ctx.fill(bx + 8, cy + 5, bx + 10, cy + rowH - 5, 0xFF000000 | acc);
                String dName = (d.name != null ? d.name : d.id);
                String title = dName + (d.title != null && !d.title.isBlank() ? "  ·  " + d.title : "");
                UiStyle.drawScaledString(ctx, this.font, trimToWidth(title, bw - 120), bx + 15, cy + 5, 1.02f, 0xFFF4FCFF);

                // Visual devotion progress bar + level text
                String lvStr = tracking ? "▶ 导航中" : ("虔诚 Lv." + lv + "/" + maxLv);
                int lvW = Math.round(this.font.width(lvStr) * 0.85f);
                UiStyle.drawScaledString(ctx, this.font, lvStr, bx + bw - lvW - 14, cy + 6, 0.85f,
                    tracking ? 0xFF7AF2CE : (lv > 0 ? 0xFFF7D46E : 0xFF8AA6BE));

                int barX = bx + 15, barY = cy + 18, barW = bw - 30, barH = 4;
                UiStyle.fillRoundedRect(ctx, barX, barY, barW, barH, 2, 0xAA162638);
                int fillW = Math.round(barW * Math.min(1.0f, lv / (float) maxLv));
                if (fillW > 0) {
                    UiStyle.fillRoundedRect(ctx, barX, barY, fillW, barH, 2, 0xFF000000 | acc);
                }

                String loc = (d.shrineLocation != null && !d.shrineLocation.isBlank()) ? d.shrineLocation : "未知神殿";
                String locLine = "神殿：" + loc + (hasPos ? "  [右键导航]" : "");
                UiStyle.drawScaledString(ctx, this.font, trimToWidth(locLine, bw - 30), bx + 15, cy + 25, 0.84f, 0xFF9EC6E0);
                if (hasPos) {
                    subModalRowHits.add(new SubModalRowHit(bx + 6, Math.max(by, cy), bw - 12,
                        Math.min(by + bh, cy + rowH) - Math.max(by, cy),
                        navId, dName + "神殿", d.dimension, d.x, d.y, d.z));
                }
                if (showOfferings) {
                    String liked = (d.likedOfferings != null && !d.likedOfferings.isBlank()) ? d.likedOfferings : "—";
                    String loved = (d.lovedOfferings != null && !d.lovedOfferings.isBlank()) ? d.lovedOfferings : "—";
                    String adored = (d.adoredOfferings != null && !d.adoredOfferings.isBlank()) ? d.adoredOfferings : "—";
                    UiStyle.drawScaledString(ctx, this.font, trimToWidth("喜欢：" + liked, bw - 30), bx + 15, cy + 37, 0.82f, 0xFF9ED4B8);
                    UiStyle.drawScaledString(ctx, this.font, trimToWidth("喜爱：" + loved, bw - 30), bx + 15, cy + 48, 0.82f, 0xFF7CE8C8);
                    UiStyle.drawScaledString(ctx, this.font, trimToWidth("挚爱：" + adored, bw - 30), bx + 15, cy + 59, 0.82f, 0xFFF7D46E);
                } else {
                    UiStyle.drawScaledString(ctx, this.font, "防剧透已开启（设置中切至提示/引导模式可查看供品清单）", bx + 15, cy + 36, 0.80f, 0xFF6B859E);
                }
            }
            cy += rowH + 6;
        }
        ctx.disableScissor();
    }

    private void renderRegionTowersModal(GuiGraphics ctx, int mouseX, int mouseY) {
        modalW = Math.min(winW - 36, 400);
        modalH = Math.min(winH - 26, 270);
        modalX = winX + (winW - modalW) / 2;
        modalY = winY + (winH - modalH) / 2;
        UiStyle.drawHoloModalFrame(ctx, modalX, modalY, modalW, modalH);

        UiStyle.drawScaledString(ctx, this.font, "REGION TOWERS //", modalX + 14, modalY + 9, 0.78f, 0xFF66E8FF);
        UiStyle.drawScaledString(ctx, this.font, resolveRegionLabel(selectedRegionSubMenu), modalX + 14, modalY + 18, 1.12f, 0xFFF6FCFF);
        modalCloseW = 46; modalCloseH = 16;
        modalCloseX = modalX + modalW - modalCloseW - 10; modalCloseY = modalY + 10;
        boolean cHov = mouseX >= modalCloseX && mouseX < modalCloseX + modalCloseW && mouseY >= modalCloseY && mouseY < modalCloseY + modalCloseH;
        UiStyle.drawHoloButton(ctx, modalCloseX, modalCloseY, modalCloseW, modalCloseH, false, cHov);
        ctx.drawString(this.font, "× 返回", modalCloseX + 8, modalCloseY + 4, 0xFFE2F6FF, false);

        int bx = modalX + 12, by = modalY + 32, bw = modalW - 24, bh = modalH - 44;
        UiStyle.drawHoloPanel(ctx, bx, by, bw, bh, 0xC80B1626, 0x882E6686);

        PlayerCodexData.ClientSummaryPayload summary = ClientCodexCache.getSummary();
        List<CatalogLoader.WaypointNodeDef> wps = ClientCodexCache.getWaypointsByRegion(selectedRegionSubMenu);
        int rowH = 30;
        subModalScrollMax = Math.max(0.0, wps.size() * (rowH + 4) + 10 - bh);
        subModalScrollTarget = Math.max(0.0, Math.min(subModalScrollMax, subModalScrollTarget));

        subModalRowHits.clear();
        ctx.enableScissor(bx + 1, by + 1, bx + bw - 1, by + bh - 1);
        int cy = by + 6 - (int) Math.round(subModalScrollPx);
        for (CatalogLoader.WaypointNodeDef w : wps) {
            if (cy + rowH >= by && cy <= by + bh) {
                boolean lit = summary.unlockedTowers.contains(w.id);
                String navId = "tower:" + w.id;
                boolean tracking = WayfarerAtlasClientMod.isNavigatingTo(navId);
                boolean hov = mouseX >= bx + 6 && mouseX < bx + bw - 6 && mouseY >= Math.max(by, cy) && mouseY < Math.min(by + bh, cy + rowH);
                UiStyle.drawHoloPanel(ctx, bx + 6, cy, bw - 12, rowH,
                    tracking ? 0xCC163C54 : (hov ? 0xCC12283C : (lit ? 0xCC123046 : 0xAA0C1420)),
                    tracking ? 0xFF7AF2CE : (lit ? 0xCC5FE8FF : 0x6630465E));
                String name = (w.nameZh != null && !w.nameZh.isBlank()) ? w.nameZh : w.id;
                ctx.drawString(this.font, name, bx + 14, cy + 5, lit ? 0xFFF2FCFF : 0xFF8AA4BC, false);
                String st = tracking ? "▶ 导航中" : (lit ? "已点亮" : "未点亮");
                ctx.drawString(this.font, st, bx + bw - this.font.width(st) - 14, cy + 5,
                    tracking ? 0xFF7AF2CE : (lit ? 0xFF7AF2CE : 0xFF6B8094), false);
                String sub = (lit ? ("坐标 (" + w.x + ", " + w.z + ")") : (w.hint != null && !w.hint.isBlank() ? w.hint : "探索该区域以点亮")) + "  ·  右键导航";
                ctx.drawString(this.font, trimToWidth(sub, bw - 28), bx + 14, cy + 17, 0xFF8CB4CC, false);
                if (w.x != 0 || w.z != 0) {
                    String wDim = "aphelion".equals(w.id) ? "minecraft:space"
                        : ("lodahr".equals(w.id) ? "minecraft:lodahr" : "minecraft:overworld");
                    subModalRowHits.add(new SubModalRowHit(bx + 6, Math.max(by, cy), bw - 12,
                        Math.min(by + bh, cy + rowH) - Math.max(by, cy),
                        navId, name + "终止塔", wDim, w.x, w.y, w.z));
                }
            }
            cy += rowH + 4;
        }
        ctx.disableScissor();
    }

    // ==================== TAB 1: STAR-MAP ACHIEVEMENTS ====================

    private StarMapRenderer.LayoutNode renderStarMapTab(GuiGraphics ctx, int mouseX, int mouseY) {
        PlayerCodexData.ClientSummaryPayload summary = ClientCodexCache.getSummary();
        boolean showInspector = contentW >= 320;
        int inspW = showInspector ? Math.min(138, Math.max(114, contentW / 3 - 8)) : 0;
        starCanvasW = showInspector ? (contentW - inspW - 6) : contentW;

        // Left: Cosmic Holo Star-Map Canvas
        UiStyle.drawHoloPanel(ctx, contentX, contentY, starCanvasW, contentH, 0x72060E1C, 0x99387FA6);
        StarMapRenderer.LayoutNode hovered = starMap.render(ctx, this.font,
            contentX + 2, contentY + 2, starCanvasW - 4, contentH - 4,
            mouseX, mouseY, summary.unlockedAchievements);

        // Compact Holo-Pad zoom controls at bottom-left of star-map canvas
        int zy = contentY + contentH - 22;
        int zx = contentX + 8;
        String[] zBtns = {"-", "+", "居中"};
        int[] zWs = {18, 18, 30};
        for (int i = 0; i < zBtns.length; i++) {
            boolean hov = mouseX >= zx && mouseX < zx + zWs[i] && mouseY >= zy && mouseY < zy + 16;
            UiStyle.drawHoloButton(ctx, zx, zy, zWs[i], 16, false, hov);
            UiStyle.drawScaledCenteredString(ctx, this.font, zBtns[i], zx + zWs[i] * 0.5f, zy + 4.5f, 0.88f, 0xFFD8F4FF);
            zx += zWs[i] + 4;
        }

        // Right: Floating Rounded Holo-Pad Node Inspector Card
        if (showInspector) {
            int ix = contentX + starCanvasW + 6;
            int iy = contentY;
            UiStyle.drawHoloPanel(ctx, ix, iy, inspW, contentH, 0x7A091626, 0xCC52CAEE);
            UiStyle.drawScaledString(ctx, this.font, "NODE INSPECTOR", ix + 8, iy + 8, 0.78f, 0xFF66E8FF);
            StarMapRenderer.LayoutNode sel = starMap.getSelectedNode();
            if (sel != null) {
                boolean unlocked = summary.unlockedAchievements.contains(sel.def.id);
                boolean showTitle = unlocked || sel.isRoot;
                String name = showTitle ? (sel.def.title != null && !sel.def.title.isBlank() ? sel.def.title : sel.def.id) : "？？？";
                UiStyle.drawScaledString(ctx, this.font, trimToWidth(name, inspW - 20), ix + 8, iy + 19, 1.15f, 0xFFF6FCFF);

                // Rounded status pill badge
                String stLbl = unlocked ? "✦ 已点亮" : (sel.isRoot ? "◈ 分支起点" : "✧ 未解锁");
                int stW = Math.round(this.font.width(stLbl) * 0.82f) + 12;
                UiStyle.fillRoundedRect(ctx, ix + 8, iy + 35, stW, 13, 4, unlocked ? 0xB8144E40 : (sel.isRoot ? 0x99123448 : 0x991C2A3C));
                UiStyle.outlineRoundedRect(ctx, ix + 8, iy + 35, stW, 13, 4, unlocked ? 0xDD62EEBC : (sel.isRoot ? 0xAA64D8FF : 0x8856728C));
                UiStyle.drawScaledString(ctx, this.font, stLbl, ix + 13, iy + 38, 0.82f, unlocked ? 0xFF90FAD2 : (sel.isRoot ? 0xFF8EE8FF : 0xFF98B0C6));

                ctx.fill(ix + 8, iy + 54, ix + inspW - 8, iy + 55, 0x663882A6);

                int ty = iy + 61;
                int wrapW = inspW - 16;
                String sec1 = (sel.def.hint != null && !sel.def.hint.isBlank()) ? sel.def.hint : "点击星图节点查看详情";
                UiStyle.drawScaledString(ctx, this.font, "探索指引", ix + 8, ty, 0.84f, 0xFFF5CD5F);
                ty += 11;
                for (FormattedCharSequence seq : this.font.split(Component.literal(sec1), wrapW)) {
                    if (ty > iy + contentH - 36) break;
                    ctx.drawString(this.font, seq, ix + 8, ty, 0xFFD0E4F2, false);
                    ty += 10;
                }
                if (unlocked && sel.def.lore != null && !sel.def.lore.isBlank() && ty < iy + contentH - 42) {
                    ty += 6;
                    ctx.drawString(this.font, "星图纪要", ix + 8, ty, 0xFF6AEBFF, false);
                    ty += 12;
                    for (FormattedCharSequence seq : this.font.split(Component.literal(sel.def.lore), wrapW)) {
                        if (ty > iy + contentH - 22) break;
                        ctx.drawString(this.font, seq, ix + 8, ty, 0xFFA4C6DC, false);
                        ty += 10;
                    }
                }
            }
            ctx.drawString(this.font, "点击节点切换查看", ix + 8, iy + contentH - 13, 0xFF6B8DA6, false);
        }
        return hovered;
    }

    // ==================== INPUT HANDLING ====================

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (closing) return true;
        if (button != 0 && button != 1) return super.mouseClicked(mouseX, mouseY, button);

        // 1. Secondary Modal clicks first
        if (hasSecondaryModal()) {
            // Right-click inside Faith / Region Towers modal -> toggle Holographic Gyro Navigation!
            if (button == 1) {
                if (faithSubMenuOpen || selectedRegionSubMenu != null) {
                    for (SubModalRowHit row : subModalRowHits) {
                        if (row.contains(mouseX, mouseY) && row.hasCoords()) {
                            playClick();
                            triggerNavigationOrFocus(row.navId(), row.label(), row.dimension(), row.tx(), row.ty(), row.tz());
                            return true;
                        }
                    }
                }
                return true;
            }
            // Click outside modal -> close modal
            if (mouseX < modalX || mouseX > modalX + modalW || mouseY < modalY || mouseY > modalY + modalH) {
                playClick();
                closeSecondaryModal();
                return true;
            }
            if (mouseX >= modalCloseX && mouseX < modalCloseX + modalCloseW
                && mouseY >= modalCloseY && mouseY < modalCloseY + modalCloseH) {
                playClick();
                closeSecondaryModal();
                return true;
            }
            if (readerEntryId != null) {
                if (mouseX >= readerModeX && mouseX < readerModeX + readerModeW
                    && mouseY >= readerModeY && mouseY < readerModeY + readerModeH) {
                    playClick();
                    continuousMode = !continuousMode;
                    readerScrollTarget = readerScrollPx = 0.0;
                    return true;
                }
                List<String> pages = ClientCodexCache.getBody(readerEntryId);
                if (!continuousMode && pages != null && pages.size() > 1) {
                    if (mouseX >= readerPrevX && mouseX < readerPrevX + readerPrevW
                        && mouseY >= readerPrevY && mouseY < readerPrevY + readerPrevH) {
                        playClick();
                        readerPage = Math.max(0, readerPage - 1);
                        readerScrollTarget = readerScrollPx = 0.0;
                        return true;
                    }
                    if (mouseX >= readerNextX && mouseX < readerNextX + readerNextW
                        && mouseY >= readerNextY && mouseY < readerNextY + readerNextH) {
                        playClick();
                        readerPage = Math.min(pages.size() - 1, readerPage + 1);
                        readerScrollTarget = readerScrollPx = 0.0;
                        return true;
                    }
                }
            }
            return true;
        }

        // 2. Left Vertical Rail clicks (left-click only)
        if (button == 0) {
            int btnW = railW - 6;
            int btnH = 34;
            int bx = railX + 3;
            int by = railY + 34;
            for (int i = 0; i < 3; i++) {
                if (mouseX >= bx && mouseX < bx + btnW && mouseY >= by && mouseY < by + btnH) {
                    if (activeTab != i) {
                        playClick();
                        activeTab = i;
                        tabSlideStartNs = System.nanoTime();
                    }
                    return true;
                }
                by += btnH + 6;
            }
            int closeH = 22;
            int closeY = railY + railH - closeH - 5;
            if (mouseX >= bx && mouseX < bx + btnW && mouseY >= closeY && mouseY < closeY + closeH) {
                playClick();
                this.onClose();
                return true;
            }
        }

        // 3. Tab-specific clicks
        if (activeTab == TAB_COLLECTIBLES) {
            // Category tabs (left-click only)
            if (button == 0) {
                for (int i = 0; i < catButtonBounds.size(); i++) {
                    int[] r = catButtonBounds.get(i);
                    if (mouseX >= r[0] && mouseX < r[0] + r[2] && mouseY >= r[1] && mouseY < r[1] + r[3]) {
                        String cid = catButtonIds.get(i);
                        if (!cid.equals(selectedCategory)) {
                            playClick();
                            selectedCategory = cid;
                            gridScrollTarget = gridScrollPx = 0.0;
                            tabSlideStartNs = System.nanoTime();
                        }
                        return true;
                    }
                }
            }
            // Compact fixed-position slots -> Left click opens Reader; Right click toggles Gyro Navigation!
            for (SlotHitBox hb : visibleSlotHits) {
                if (hb.contains(mouseX, mouseY)) {
                    if (button == 1) {
                        if (tryLocateSlotOnMap(hb)) {
                            playClick();
                            return true;
                        }
                        return true;
                    }
                    if (button == 0 && hb.loreSlot != null && hb.loreSlot.isUnlocked()) {
                        playClick();
                        readerEntryId = hb.loreSlot.id;
                        readerSlotIndex = hb.loreSlot.globalIndex;
                        readerPage = 0;
                        readerScrollTarget = readerScrollPx = 0.0;
                        modalAnimStartNs = System.nanoTime();
                        if (hb.loreSlot.isNew()) {
                            hb.loreSlot.unlocked.read = true;
                            sendFlag(hb.loreSlot.id, "read", true);
                        }
                        return true;
                    }
                }
            }
        } else if (button == 0 && activeTab == TAB_ADVANCEMENTS) {
            // Top bar branch pills
            for (int i = 0; i < branchPillRects.size(); i++) {
                int[] r = branchPillRects.get(i);
                if (mouseX >= r[0] && mouseX < r[0] + r[2] && mouseY >= r[1] && mouseY < r[1] + r[3]) {
                    playClick();
                    starMap.setBranch(branchPillIds.get(i));
                    return true;
                }
            }
            // Bottom-left zoom buttons
            int zy = contentY + contentH - 22;
            int zx = contentX + 8;
            int[] zWs = {18, 18, 30};
            for (int i = 0; i < zWs.length; i++) {
                if (mouseX >= zx && mouseX < zx + zWs[i] && mouseY >= zy && mouseY < zy + 16) {
                    playClick();
                    if (i == 0) starMap.adjustZoom(-0.15);
                    else if (i == 1) starMap.adjustZoom(0.15);
                    else starMap.resetView();
                    return true;
                }
                zx += zWs[i] + 4;
            }
            if (mouseX >= contentX && mouseX < contentX + starCanvasW && mouseY >= contentY && mouseY < contentY + contentH) {
                draggingStarMap = true;
                starDragStartX = mouseX;
                starDragStartY = mouseY;
                starDraggedMoved = false;
                return true;
            }
        } else if (button == 0 && activeTab == TAB_OVERVIEW) {
            if (mouseX >= overviewScanBtnX && mouseX < overviewScanBtnX + overviewScanBtnW
                && mouseY >= overviewScanBtnY && mouseY < overviewScanBtnY + overviewScanBtnH) {
                playClick();
                if (ClientPlayNetworking.canSend(WayfarerPackets.C2S_SCAN_INVENTORY)) {
                    ClientPlayNetworking.send(WayfarerPackets.C2S_SCAN_INVENTORY, PacketByteBufs.empty());
                }
                return true;
            }
            if (mouseX >= overviewFaithBtnX && mouseX < overviewFaithBtnX + overviewFaithBtnW
                && mouseY >= overviewFaithBtnY && mouseY < overviewFaithBtnY + overviewFaithBtnH) {
                playClick();
                faithSubMenuOpen = true;
                subModalScrollTarget = subModalScrollPx = 0.0;
                modalAnimStartNs = System.nanoTime();
                return true;
            }
            for (int i = 0; i < overviewRegionRects.size(); i++) {
                int[] r = overviewRegionRects.get(i);
                if (mouseX >= r[0] && mouseX < r[0] + r[2] && mouseY >= r[1] && mouseY < r[1] + r[3]) {
                    playClick();
                    selectedRegionSubMenu = overviewRegionIds.get(i);
                    subModalScrollTarget = subModalScrollPx = 0.0;
                    modalAnimStartNs = System.nanoTime();
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dx, double dy) {
        if (!hasSecondaryModal() && activeTab == TAB_ADVANCEMENTS && draggingStarMap && button == 0) {
            if (Math.hypot(mouseX - starDragStartX, mouseY - starDragStartY) > 3.0) {
                starDraggedMoved = true;
            }
            starMap.pan(dx, dy);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (draggingStarMap && !starDraggedMoved && activeTab == TAB_ADVANCEMENTS && !hasSecondaryModal()) {
            PlayerCodexData.ClientSummaryPayload summary = ClientCodexCache.getSummary();
            StarMapRenderer.LayoutNode hit = starMap.hitTest(contentX + 2, contentY + 2, starCanvasW - 4, contentH - 4,
                mouseX, mouseY, summary.unlockedAchievements);
            if (hit != null) {
                playClick();
                starMap.setSelectedNodeId(hit.def.id);
            }
        }
        draggingStarMap = false;
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double amount) {
        if (hasSecondaryModal()) {
            if (readerEntryId != null) {
                readerScrollTarget = Math.max(0.0, Math.min(readerScrollMax, readerScrollTarget - amount * 26.0));
            } else {
                subModalScrollTarget = Math.max(0.0, Math.min(subModalScrollMax, subModalScrollTarget - amount * 26.0));
            }
            return true;
        }
        if (activeTab == TAB_ADVANCEMENTS) {
            starMap.adjustZoom(amount * 0.12);
            return true;
        }
        if (activeTab == TAB_COLLECTIBLES) {
            int catW = Math.min(108, Math.max(84, contentW / 4));
            if (mouseX < contentX + catW) {
                catScrollTarget = Math.max(0.0, Math.min(catScrollMax, catScrollTarget - amount * 22.0));
            } else {
                gridScrollTarget = Math.max(0.0, Math.min(gridScrollMax, gridScrollTarget - amount * 28.0));
            }
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, amount);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE && hasSecondaryModal()) {
            playClick();
            closeSecondaryModal();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    // ==================== HELPERS ====================

    private boolean tryLocateSlotOnMap(SlotHitBox hb) {
        String sp = WayfarerClientConfig.get().uncompletedSpoilerMode;
        if (hb.loreSlot != null) {
            LoreSlotView s = hb.loreSlot;
            boolean allowed = s.isUnlocked() || !"NONE".equals(sp);
            if (!allowed) {
                WayfarerAtlasClientMod.showToast("无剧透模式下不可导航未收集条目（可在设置中切换提示/引导模式）");
                return false;
            }
            if (!s.hasCoords()) {
                WayfarerAtlasClientMod.showToast("该条目暂无坐标信息");
                return false;
            }
            String label = s.isUnlocked() ? s.unlocked.title : ("未收录" + ("HOLOTEXT".equals(s.type) ? "全息" : "书籍") + " #" + s.globalIndex);
            return triggerNavigationOrFocus("lore:" + s.id, label, s.dimension, s.effX(), s.effY(), s.effZ());
        } else if (hb.collectible != null) {
            CatalogLoader.CollectibleDef c = hb.collectible;
            boolean allowed = hb.unlocked || !"NONE".equals(sp);
            if (!allowed) {
                WayfarerAtlasClientMod.showToast("无剧透模式下不可导航未收集条目（可在设置中切换提示/引导模式）");
                return false;
            }
            if (c.x == 0 && c.z == 0) {
                WayfarerAtlasClientMod.showToast("该收集物暂无坐标信息");
                return false;
            }
            String dim = (c.dimension == null || c.dimension.isBlank()) ? "minecraft:overworld" : c.dimension;
            String label = hb.unlocked ? ((c.name != null && !c.name.isBlank()) ? c.name : c.id) : ("未发现收集物 #" + hb.index);
            return triggerNavigationOrFocus("col:" + c.id, label, dim, c.x, c.y, c.z);
        }
        return false;
    }

    private boolean triggerNavigationOrFocus(String navId, String label, String dim, int x, int y, int z) {
        String effDim = (dim == null || dim.isBlank()) ? "minecraft:overworld" : dim;
        if (Screen.hasShiftDown()) {
            return MapBackendRegistry.active().focusMapOn(effDim, x, y, z);
        }
        boolean started = WayfarerAtlasClientMod.toggleNavigationTarget(navId, label, effDim, x, y, z);
        WayfarerAtlasClientMod.showToast(started ? ("✦ 已开启全息导航: " + label) : "已取消全息导航");
        return true;
    }

    private void sendFlag(String entryId, String flag, boolean val) {
        if (!ClientPlayNetworking.canSend(WayfarerPackets.C2S_TOGGLE_ENTRY_FLAG)) return;
        FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeUtf(entryId, 128);
        buf.writeUtf(flag, 32);
        buf.writeBoolean(val);
        ClientPlayNetworking.send(WayfarerPackets.C2S_TOGGLE_ENTRY_FLAG, buf);
    }

    private ItemStack resolveCollectibleIcon(CatalogLoader.CollectibleDef def) {
        int rev = ClientCodexCache.getCatalogRevision();
        if (cachedIconRevision != rev) {
            collectibleIconCache.clear();
            cachedIconRevision = rev;
        }
        return collectibleIconCache.computeIfAbsent(def.id, k -> {
            Item item = Items.NETHER_STAR;
            if (def.matchItemId != null && !def.matchItemId.isBlank()) {
                ResourceLocation rl = ResourceLocation.tryParse(def.matchItemId);
                if (rl != null && BuiltInRegistries.ITEM.containsKey(rl)) {
                    item = BuiltInRegistries.ITEM.get(rl);
                }
            }
            ItemStack st = new ItemStack(item);
            if (def.matchCustomModelData > 0) {
                st.getOrCreateTag().putInt("CustomModelData", def.matchCustomModelData);
            }
            return st;
        });
    }

    private String resolveRegionLabel(String regionId) {
        if (regionId == null || regionId.isBlank()) return "未知区域";
        for (CatalogLoader.RegionDef r : ClientCodexCache.getRegions()) {
            if (r != null && regionId.equals(r.id) && r.name != null && !r.name.isBlank()) {
                return r.name;
            }
        }
        return regionId;
    }

    private String trimToWidth(String text, int maxW) {
        if (text == null) return "";
        if (maxW <= 10 || this.font.width(text) <= maxW) return text;
        String ell = "..";
        int ew = this.font.width(ell);
        return this.font.plainSubstrByWidth(text, Math.max(4, maxW - ew)) + ell;
    }

    private static String extractPlain(FormattedCharSequence seq) {
        StringBuilder sb = new StringBuilder();
        seq.accept((idx, style, codePoint) -> {
            sb.appendCodePoint(codePoint);
            return true;
        });
        return sb.toString();
    }
}
