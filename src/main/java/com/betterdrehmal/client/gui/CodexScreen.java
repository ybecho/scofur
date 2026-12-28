package com.betterdrehmal.client.gui;

import com.betterdrehmal.BetterDrehmalClient;
import com.betterdrehmal.client.ClientCodexCache;
import com.betterdrehmal.config.ClientConfig;
import com.betterdrehmal.data.CatalogLoader;
import com.betterdrehmal.data.DeityCatalog;
import com.betterdrehmal.data.PlayerCodexData;
import com.betterdrehmal.data.TowerCatalog;
import com.betterdrehmal.network.ModPackets;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.registry.Registries;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

import java.util.*;

public class CodexScreen extends Screen {
    private static final int TAB_OVERVIEW = 0;
    private static final int TAB_ADVANCEMENTS = 1;
    private static final int TAB_LIBRARY = 2;
    private static final int TAB_COLLECTIBLES = 3;

    private static final int[] SHELL_TAB_XS = {66, 276, 486, 696};
    private static final String[] BRANCH_IDS = {"drehmal", "fabled_equipment", "discoveries", "primordial", "redacted", "mystery"};
    private static final String[] BRANCH_LABELS = {"启程", "传奇", "探秘", "原初", "终焉", "秘密"};
    private static final List<String> FOLDER_ORDER = List.of(
            "书信日志", "宗教神话", "历史地理", "科技研究",
            "政治军事", "指南杂项", "诗歌传说", "人物传记", "全息档案"
    );

    private static final class LibraryRow {
        final boolean isFolder;
        final String folderName;
        final int folderCount;
        final int folderUnread;
        final boolean folderExpanded;
        final PlayerCodexData.EntrySummary entry;

        static LibraryRow folder(String name, int count, int unread, boolean expanded) {
            return new LibraryRow(true, name, count, unread, expanded, null);
        }

        static LibraryRow entry(PlayerCodexData.EntrySummary e) {
            return new LibraryRow(false, null, 0, 0, false, e);
        }

        private LibraryRow(boolean isFolder, String folderName, int folderCount, int folderUnread,
                           boolean folderExpanded, PlayerCodexData.EntrySummary entry) {
            this.isFolder = isFolder;
            this.folderName = folderName;
            this.folderCount = folderCount;
            this.folderUnread = folderUnread;
            this.folderExpanded = folderExpanded;
            this.entry = entry;
        }
    }

    private int activeTab = TAB_ADVANCEMENTS;

    // Proportional window bounds locked to codex_shell.png (960 x 660)
    private int winW, winH, winX, winY;
    private int viewX, viewY, viewW, viewH;

    // Library state
    private TextFieldWidget searchBox;
    private boolean searchExpanded = false;
    private String filterMode = "ALL";
    private boolean hideReadBooks = false;
    private boolean continuousMode = true;
    private String selectedEntryId = null;
    private double listScrollTarget = 0.0, listScrollPx = 0.0;
    private double readerScrollTarget = 0.0, readerScrollPx = 0.0;
    private int readerPage = 0;
    private String confirmDeleteId = null;
    private final Set<String> collapsedFolders = new HashSet<>();
    private boolean foldersInitialized = false;
    private final Map<String, Long> pendingBodyReqMs = new HashMap<>();

    // Star-Map state
    private final StarMapRenderer starMap = new StarMapRenderer();
    private boolean draggingStarMap = false;

    // Collectibles state
    private String selectedCollectibleCategory = "ALL";
    private String collectibleStatusFilter = "ALL"; // ALL | FOUND | UNFOUND
    private TextFieldWidget collectibleSearchBox;
    private boolean collectibleSearchExpanded = false;
    private double collectibleScrollTarget = 0.0, collectibleScrollPx = 0.0;
    private double collectibleCatScrollTarget = 0.0, collectibleCatScrollPx = 0.0;
    private int cachedIconRevision = -1;
    private final Map<String, ItemStack> collectibleIconCache = new HashMap<>();

    // Interactive themed scrollbar drag state (0=none, 1=libraryList, 2=libraryReader, 3=collectiblesGrid, 4=faithGrid, 5=regionTowersGrid, 6=collectiblesCats)
    private int dragScrollTarget = 0;
    private int sbListX, sbListY, sbListW, sbListH;
    private double sbListMax;
    private int sbReaderX, sbReaderY, sbReaderW, sbReaderH;
    private double sbReaderMax;
    private int sbColX, sbColY, sbColW, sbColH;
    private double sbColMax;
    private int sbFaithX, sbFaithY, sbFaithW, sbFaithH;
    private double sbFaithMax;
    private int sbTowerX, sbTowerY, sbTowerW, sbTowerH;
    private double sbTowerMax;
    private int sbCatX, sbCatY, sbCatW, sbCatH;
    private double sbCatMax;

    // Overview secondary menu state (Faith OR Region Towers) + smooth transition animation
    private boolean faithSubMenuOpen = false;
    private String selectedRegionSubMenu = null; // null | "central" | "west" | "east" | "outer"
    private double faithScrollTarget = 0.0, faithScrollPx = 0.0;
    private double towerScrollTarget = 0.0, towerScrollPx = 0.0;
    private long lastScrollRenderNs = 0L;
    private static final long SUB_MENU_ANIM_NS = 180_000_000L;
    private long subMenuAnimStartNs = 0L;

    // Handheld pad open / close / tab-switch animations
    private static final long OPEN_ANIM_NS  = 220_000_000L;
    private static final long CLOSE_ANIM_NS = 150_000_000L;
    private static final long TAB_ANIM_NS   = 180_000_000L;
    private long openAnimStartNs = System.nanoTime();
    private boolean playedOpenSound = false;
    private boolean closing = false;
    private long closeAnimStartNs = 0L;
    private long tabAnimStartNs = 0L;
    private int tabSlideDir = 0;

    public CodexScreen() {
        super(Text.translatable("screen.better_drehmal.title"));
    }

    private int sx(double px) { return winX + (int) Math.round(px * winW / (double) UiStyle.SHELL_TEX_W); }
    private int sy(double py) { return winY + (int) Math.round(py * winH / (double) UiStyle.SHELL_TEX_H); }
    private int sw(double pw) { return Math.max(1, (int) Math.round(pw * winW / (double) UiStyle.SHELL_TEX_W)); }
    private int sh(double ph) { return Math.max(1, (int) Math.round(ph * winH / (double) UiStyle.SHELL_TEX_H)); }
    /** Exact vertical text top-Y for centering Minecraft font (height 9, glyph visual height 8) around centerY */
    private int textCenterY(int centerY) { return centerY - (this.textRenderer.fontHeight - 1) / 2; }
    /** Exact vertical text top-Y for centering inside a box [boxY, boxY + boxH] */
    private int textBoxCenterY(int boxY, int boxH) { return boxY + (boxH - (this.textRenderer.fontHeight - 1)) / 2; }

    @Override
    protected void init() {
        clearChildren();
        double aspect = (double) UiStyle.SHELL_TEX_W / UiStyle.SHELL_TEX_H;
        int maxW = Math.min(440, Math.max(290, this.width - 56));
        int maxH = Math.min(254, Math.max(180, this.height - 22));
        if ((double) maxW / maxH > aspect) {
            this.winH = maxH;
            this.winW = (int) Math.round(this.winH * aspect);
        } else {
            this.winW = maxW;
            this.winH = (int) Math.round(this.winW / aspect);
        }
        this.winX = (this.width - this.winW) / 2;
        this.winY = Math.max(10, (this.height - this.winH) / 2);

        this.viewX = sx(65);
        this.viewY = sy(167);
        this.viewW = sw(830);
        this.viewH = sh(392);

        int listW = Math.min(138, this.viewW / 3 + 8);
        int listPanelW = listW - 4;
        String prevQuery = (this.searchBox != null) ? this.searchBox.getText() : "";
        this.searchBox = new TextFieldWidget(
                this.textRenderer, viewX + 4, viewY + 4, listPanelW - 16, 14,
                Text.translatable("library.better_drehmal.search_placeholder")
        );
        this.searchBox.setPlaceholder(Text.translatable("library.better_drehmal.search_placeholder"));
        this.searchBox.setText(prevQuery);
        this.searchBox.setChangedListener(s -> { this.listScrollTarget = 0.0; this.listScrollPx = 0.0; });
        addDrawableChild(this.searchBox);

        int colGridX = viewX + 4 + 92 + 5;
        int colGridW = viewX + viewW - 4 - colGridX;
        String prevColQuery = (this.collectibleSearchBox != null) ? this.collectibleSearchBox.getText() : "";
        this.collectibleSearchBox = new TextFieldWidget(
                this.textRenderer, colGridX + 2, viewY + 4, Math.max(40, colGridW - 18), 14,
                Text.translatable("collectible.better_drehmal.search_placeholder")
        );
        this.collectibleSearchBox.setPlaceholder(Text.translatable("collectible.better_drehmal.search_placeholder"));
        this.collectibleSearchBox.setText(prevColQuery);
        this.collectibleSearchBox.setChangedListener(s -> { this.collectibleScrollTarget = 0.0; this.collectibleScrollPx = 0.0; });
        addDrawableChild(this.collectibleSearchBox);

        updateWidgetVisibility();
        if (!playedOpenSound) {
            playedOpenSound = true;
            openAnimStartNs = System.nanoTime();
            playUiChime(0.32f, 1.25f);
        }
    }

    private void playUiChime(float volume, float pitch) {
        if (this.client != null) {
            this.client.getSoundManager().play(PositionedSoundInstance.master(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, pitch, volume));
        }
    }

    private void switchTab(int nextTab) {
        if (nextTab == activeTab || closing) return;
        this.tabSlideDir = (nextTab > activeTab) ? 1 : -1;
        this.tabAnimStartNs = System.nanoTime();
        this.activeTab = nextTab;
        this.faithSubMenuOpen = false;
        this.selectedRegionSubMenu = null;
        this.confirmDeleteId = null;
        updateWidgetVisibility();
        if (this.client != null) {
            this.client.getSoundManager().play(PositionedSoundInstance.master(SoundEvents.UI_BUTTON_CLICK.value(), 1.15f, 0.35f));
        }
    }

    private void openFaithSubMenu() {
        this.faithSubMenuOpen = true;
        this.selectedRegionSubMenu = null;
        this.faithScrollTarget = 0.0;
        this.faithScrollPx = 0.0;
        this.subMenuAnimStartNs = System.nanoTime();
        playUiChime(0.28f, 1.32f);
    }

    private void openRegionSubMenu(String regionId) {
        this.faithSubMenuOpen = false;
        this.selectedRegionSubMenu = regionId;
        this.towerScrollTarget = 0.0;
        this.towerScrollPx = 0.0;
        this.subMenuAnimStartNs = System.nanoTime();
        playUiChime(0.28f, 1.28f);
    }

    private void closeOverviewSubMenu() {
        this.faithSubMenuOpen = false;
        this.selectedRegionSubMenu = null;
        this.subMenuAnimStartNs = System.nanoTime();
        playUiChime(0.22f, 0.95f);
    }

    @Override
    public void close() {
        if (!closing) {
            closing = true;
            closeAnimStartNs = System.nanoTime();
            searchExpanded = false;
            collectibleSearchExpanded = false;
            updateWidgetVisibility();
            playUiChime(0.24f, 0.85f);
            return;
        }
        super.close();
    }

    private void updateWidgetVisibility() {
        if (searchBox != null) {
            boolean showSearch = !closing && (activeTab == TAB_LIBRARY) && searchExpanded;
            searchBox.setVisible(showSearch);
            searchBox.active = showSearch;
            if (!showSearch) {
                searchBox.setFocused(false);
            }
        }
        if (collectibleSearchBox != null) {
            boolean showColSearch = !closing && (activeTab == TAB_COLLECTIBLES) && collectibleSearchExpanded;
            collectibleSearchBox.setVisible(showColSearch);
            collectibleSearchBox.active = showColSearch;
            if (!showColSearch) {
                collectibleSearchBox.setFocused(false);
            }
        }
    }

    private double smoothStep(double current, double target, double alpha) {
        double next = current + (target - current) * alpha;
        return Math.abs(target - next) < 0.2 ? target : next;
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        long now = System.nanoTime();
        double dt = lastScrollRenderNs == 0L ? 0.016 : Math.min(0.05, Math.max(0.001, (now - lastScrollRenderNs) / 1_000_000_000.0));
        lastScrollRenderNs = now;
        double scrollAlpha = 1.0 - Math.exp(-16.0 * dt);
        listScrollPx = smoothStep(listScrollPx, listScrollTarget, scrollAlpha);
        readerScrollPx = smoothStep(readerScrollPx, readerScrollTarget, scrollAlpha);
        collectibleScrollPx = smoothStep(collectibleScrollPx, collectibleScrollTarget, scrollAlpha);
        collectibleCatScrollPx = smoothStep(collectibleCatScrollPx, collectibleCatScrollTarget, scrollAlpha);
        faithScrollPx = smoothStep(faithScrollPx, faithScrollTarget, scrollAlpha);
        towerScrollPx = smoothStep(towerScrollPx, towerScrollTarget, scrollAlpha);
        double padEase;
        if (closing) {
            double p = Math.min(1.0, (now - closeAnimStartNs) / (double) CLOSE_ANIM_NS);
            if (p >= 1.0) {
                super.close();
                return;
            }
            padEase = 1.0 - (p * p * p);
        } else {
            double p = Math.min(1.0, (now - openAnimStartNs) / (double) OPEN_ANIM_NS);
            double inv = 1.0 - p;
            padEase = 1.0 - (inv * inv * inv);
        }

        renderBackground(ctx);

        boolean animatingPad = padEase < 0.999;
        if (animatingPad) {
            float pivotX = winX + winW * 0.5f;
            float pivotY = winY + winH * 0.55f;
            float scale = (float) (0.91 + 0.09 * padEase);
            float offsetY = (float) ((1.0 - padEase) * 26.0);
            ctx.getMatrices().push();
            ctx.getMatrices().translate(pivotX, pivotY + offsetY, 0);
            ctx.getMatrices().scale(scale, scale, 1.0f);
            ctx.getMatrices().translate(-pivotX, -pivotY, 0);
        }

        // 1. High-resolution ornate bronze-and-slate handheld pad shell
        UiStyle.drawShell(ctx, winX, winY, winW, winH);

        // 2. Enlarged & centered title inside the octagonal plaque (height balanced with compass emblem)
        int availTitleW = sw(226);
        int rawTitleW = Math.max(1, textRenderer.getWidth(this.title));
        float titleScale = Math.max(1.0f, Math.min(1.45f, (availTitleW - 4) / (float) rawTitleW));
        ctx.getMatrices().push();
        ctx.getMatrices().translate(sx(524), sy(47), 0);
        ctx.getMatrices().scale(titleScale, titleScale, 1.0f);
        ctx.drawCenteredTextWithShadow(textRenderer, this.title, 0, -(textRenderer.fontHeight - 1) / 2, 0xFFF5E6C4);
        ctx.getMatrices().pop();

        // 3. Top-right rectangular "关闭 (Esc)" button left of the top-right corner gemstone
        int closeX = sx(762), closeY = sy(24), closeW = sw(140), closeH = sh(48);
        boolean closeHov = !closing && inBox(mouseX, mouseY, closeX, closeY, closeW, closeH);
        UiStyle.drawRectCloseButton(ctx, closeX, closeY, closeW, closeH, closeHov);
        int closeInnerMidY = closeY + (int) Math.round(closeH * (25.0 / 48.0));
        ctx.drawCenteredTextWithShadow(textRenderer, Text.translatable("screen.better_drehmal.close"),
                closeX + closeW / 2, textCenterY(closeInnerMidY), closeHov ? 0xFFFFFFFF : 0xFFF0E4CA);

        // 4. Integrated 4 tabs with exact artwork tab plates & icons + luminous switch sweep
        double tabEase = 1.0;
        if (tabAnimStartNs > 0L) {
            double tp = Math.min(1.0, (now - tabAnimStartNs) / (double) TAB_ANIM_NS);
            double tinv = 1.0 - tp;
            tabEase = 1.0 - (tinv * tinv * tinv);
        }
        renderIntegratedTabs(ctx, mouseX, mouseY, tabEase);

        // 5. Active tab content inside inner viewport (with smooth directional slide on tab change)
        boolean slidingTab = (tabEase < 0.999) && (tabSlideDir != 0);
        if (slidingTab) {
            float slideX = (float) ((1.0 - tabEase) * 18.0 * tabSlideDir);
            ctx.getMatrices().push();
            ctx.getMatrices().translate(slideX, 0, 0);
        }

        List<Text> pendingTooltip = null;
        if (!BetterDrehmalClient.isServerHasMod()) {
            ctx.drawCenteredTextWithShadow(textRenderer, Text.translatable("screen.better_drehmal.no_server"),
                    viewX + viewW / 2, viewY + viewH / 2 - 4, 0xFFFF6E6E);
        } else {
            switch (activeTab) {
                case TAB_OVERVIEW -> pendingTooltip = renderOverview(ctx, mouseX, mouseY);
                case TAB_ADVANCEMENTS -> pendingTooltip = renderStarMapTab(ctx, mouseX, mouseY);
                case TAB_LIBRARY -> renderLibraryTab(ctx, mouseX, mouseY);
                case TAB_COLLECTIBLES -> pendingTooltip = renderCollectiblesTab(ctx, mouseX, mouseY);
            }
        }

        if (slidingTab) {
            ctx.getMatrices().pop();
        }

        super.render(ctx, mouseX, mouseY, delta);

        if (animatingPad) {
            ctx.getMatrices().pop();
        }

        if (!closing && pendingTooltip != null && !pendingTooltip.isEmpty()) {
            ctx.drawTooltip(textRenderer, pendingTooltip, mouseX, mouseY);
        }
    }

    private void renderIntegratedTabs(DrawContext ctx, int mouseX, int mouseY, double tabEase) {
        String[] keys = {
                "screen.better_drehmal.tab.overview",
                "screen.better_drehmal.tab.advancements",
                "screen.better_drehmal.tab.library",
                "screen.better_drehmal.tab.collectibles"
        };
        int tabW = sw(200);
        int iconSize = Math.max(10, sh(28));
        int iconGap = 4;

        for (int i = 0; i < 4; i++) {
            int tx = sx(SHELL_TAB_XS[i]);
            boolean sel = (activeTab == i);
            int ty = sel ? sy(98) : sy(102);
            int th = sel ? sh(62) : sh(56);
            boolean hov = !closing && inBox(mouseX, mouseY, tx, ty, tabW, th);

            UiStyle.drawCelestialTab(ctx, tx, ty, tabW, th, sel, hov);

            if (sel && tabEase < 0.999) {
                int sweepW = Math.max(8, (int) Math.round((tabW - 12) * tabEase));
                int sweepX = tx + (tabW - sweepW) / 2;
                int alpha = Math.max(0, Math.min(255, (int) Math.round(180 * (1.0 - tabEase * 0.5))));
                ctx.fill(sweepX, ty + th - 4, sweepX + sweepW, ty + th - 2, (alpha << 24) | 0x7BE8FF);
            }

            // True visual vertical center of tab inner recess (active: 28/62, inactive: 28.5/56)
            int tabMidY = sel ? (ty + (int) Math.round(th * (28.0 / 62.0))) : (ty + (int) Math.round(th * (28.5 / 56.0)));

            String label = textRenderer.trimToWidth(Text.translatable(keys[i]).getString(), tabW - iconSize - iconGap - 10);
            int labelW = textRenderer.getWidth(label);
            int groupW = iconSize + iconGap + labelW;
            int startX = tx + (tabW - groupW) / 2;

            UiStyle.drawTabIcon(ctx, i, startX, tabMidY - iconSize / 2, iconSize);
            ctx.drawTextWithShadow(textRenderer, label, startX + iconSize + iconGap, textCenterY(tabMidY), sel ? 0xFFFFFFFF : 0xFFD2C8B4);
        }
    }

    // ============================================================
    // TAB 0: OVERVIEW (+ FAITH & REGION TOWERS SECONDARY MENUS)
    // ============================================================
    private List<Text> renderOverview(DrawContext ctx, int mouseX, int mouseY) {
        // Smooth ease-out zoom + upward glide when entering/exiting secondary menus
        boolean animSub = false;
        if (subMenuAnimStartNs > 0L) {
            double sp = Math.min(1.0, (System.nanoTime() - subMenuAnimStartNs) / (double) SUB_MENU_ANIM_NS);
            if (sp < 0.999) {
                double inv = 1.0 - sp;
                double ease = 1.0 - (inv * inv * inv);
                float scale = (float) (0.94 + 0.06 * ease);
                float offY = (float) ((1.0 - ease) * 10.0);
                float pivX = viewX + viewW * 0.5f;
                float pivY = viewY + viewH * 0.5f;
                ctx.getMatrices().push();
                ctx.getMatrices().translate(pivX, pivY + offY, 0);
                ctx.getMatrices().scale(scale, scale, 1.0f);
                ctx.getMatrices().translate(-pivX, -pivY, 0);
                animSub = true;
            }
        }

        List<Text> tip;
        if (faithSubMenuOpen) {
            tip = renderFaithSubMenu(ctx, mouseX, mouseY);
        } else if (selectedRegionSubMenu != null) {
            tip = renderRegionTowersSubMenu(ctx, mouseX, mouseY);
        } else {
            tip = renderOverviewMain(ctx, mouseX, mouseY);
        }

        if (animSub) {
            ctx.getMatrices().pop();
        }
        return tip;
    }

    private List<Text> renderOverviewMain(DrawContext ctx, int mouseX, int mouseY) {
        PlayerCodexData.ClientSummaryPayload data = ClientCodexCache.getSummary();
        int padX = viewX + 8;
        int padW = viewW - 16;
        int totalAdv = Math.max(1, ClientCodexCache.getAdvancements().size());
        List<CatalogLoader.CollectibleDef> allCols = ClientCodexCache.getCollectibles();
        int totalCol = Math.max(1, allCols.size());

        int totalTowers = TowerCatalog.TOWERS.size();
        int shownTowers = Math.max(0, Math.min(data.towersActivated, totalTowers));

        // Top ornate stats summary panel wrapping the 4 progress bars
        int statsY = viewY + 5;
        int statsH = 66;
        UiStyle.drawOrnateCard(ctx, padX, statsY, padW, statsH, 0xFF131C2B, 0xFF0C121E, 0xFF7D6239, 0xFFE2BC6C);

        int barPadX = padX + 8;
        int barPadW = padW - 16;
        drawProgressBar(ctx, barPadX, statsY + 6, barPadW,
                Text.translatable("overview.better_drehmal.towers").getString(),
                shownTowers + "/" + totalTowers,
                shownTowers / (double) totalTowers, 0xFF66E0FF, 0xFF2896B8, 0xFFC4F8FF);
        drawProgressBar(ctx, barPadX, statsY + 21, barPadW,
                Text.translatable("overview.better_drehmal.exploration").getString(),
                data.explorationPercent + "%",
                data.explorationPercent / 100.0, 0xFF70DF8B, 0xFF33964E, 0xFFC2FFD0);
        drawProgressBar(ctx, barPadX, statsY + 36, barPadW,
                Text.translatable("overview.better_drehmal.achievements").getString(),
                data.unlockedAchievements.size() + "/" + totalAdv,
                data.unlockedAchievements.size() / (double) totalAdv, 0xFFC694FF, 0xFF7C48C2, 0xFFEBD4FF);
        drawProgressBar(ctx, barPadX, statsY + 51, barPadW,
                Text.translatable("overview.better_drehmal.collectibles").getString(),
                data.collectedCollectibles.size() + "/" + totalCol,
                data.collectedCollectibles.size() / (double) totalCol, 0xFFF5D076, 0xFFB88832, 0xFFFFF2C2);

        int gridY = statsY + statsH + 5;
        int cardGap = 6;
        int cardW = (padW - cardGap) / 2;
        int cardH = Math.max(26, (viewY + viewH - 5 - gridY - cardGap) / 2);

        List<CatalogLoader.RegionDef> regions = ClientCodexCache.getRegions();
        for (int i = 0; i < Math.min(4, regions.size()); i++) {
            CatalogLoader.RegionDef r = regions.get(i);
            int cx = padX + (i % 2) * (cardW + cardGap);
            int cy = gridY + (i / 2) * (cardH + cardGap);
            boolean visited = data.visitedRegions.contains(r.id);
            boolean hov = !closing && inBox(mouseX, mouseY, cx, cy, cardW, cardH);

            int[] grad = regionGradient(r.color, visited, hov);
            int rim = visited ? (hov ? 0xFFF6D98B : 0xFFC8A054) : (hov ? 0xFF7A8BA8 : 0xFF434E64);
            int rivet = visited ? (hov ? 0xFF7BE8FF : 0xFFE6C270) : 0xFF5A6880;
            UiStyle.drawOrnateCard(ctx, cx, cy, cardW, cardH, grad[0], grad[1], rim, rivet);

            // Recessed emblem frame on left
            int iconBoxX = cx + 5;
            int iconBoxY = cy + (cardH - 20) / 2;
            ctx.fill(iconBoxX, iconBoxY, iconBoxX + 20, iconBoxY + 20, 0x66070B12);
            ctx.drawBorder(iconBoxX, iconBoxY, 20, 20, visited ? 0x77C8A054 : 0x44505E75);
            UiStyle.drawRegionIcon(ctx, r.id, iconBoxX + 2, iconBoxY + 2, visited);

            int textAreaX = cx + 27;
            int textAreaW = cardW - 31;
            int midX = textAreaX + textAreaW / 2;
            int textTopY = cy + (cardH - 20) / 2;
            if (visited) {
                int bookCnt = 0;
                for (PlayerCodexData.EntrySummary e : data.entries) {
                    if ("BOOK".equals(e.entryType) && r.id.equals(e.regionId)) bookCnt++;
                }
                int regColTotal = 0;
                int regColOwned = 0;
                for (CatalogLoader.CollectibleDef c : allCols) {
                    if (r.id.equals(c.regionId)) {
                        regColTotal++;
                        if (data.collectedCollectibles.contains(c.id)) regColOwned++;
                    }
                }
                ctx.drawCenteredTextWithShadow(textRenderer, r.name, midX, textTopY, hov ? 0xFFFFFFFF : 0xFFFCE8A6);
                ctx.drawTextWithShadow(textRenderer, "›", cx + cardW - 8, textTopY, hov ? 0xFF7BE8FF : 0xAAFFE8B0);

                String bookPart = r.totalBooks > 0 ? ("书册 " + bookCnt + "/" + r.totalBooks) : ("书册 " + bookCnt);
                String progLine = regColTotal > 0
                        ? (bookPart + " · 收集 " + regColOwned + "/" + regColTotal)
                        : bookPart;
                int progW = Math.max(1, textRenderer.getWidth(progLine));
                int maxProgW = Math.max(20, textAreaW - 2);
                if (progW <= maxProgW) {
                    ctx.drawCenteredTextWithShadow(textRenderer, progLine, midX, textTopY + 11, 0xFFD2E4F5);
                } else {
                    float s = Math.max(0.72f, maxProgW / (float) progW);
                    ctx.getMatrices().push();
                    ctx.getMatrices().translate(midX, textTopY + 15, 0);
                    ctx.getMatrices().scale(s, s, 1.0f);
                    ctx.drawCenteredTextWithShadow(textRenderer, progLine, 0, -(textRenderer.fontHeight - 1) / 2, 0xFFD2E4F5);
                    ctx.getMatrices().pop();
                }
            } else {
                ctx.drawCenteredTextWithShadow(textRenderer, "???", midX, textTopY, hov ? 0xFFC2CEDE : 0xFF8B99B0);
                ctx.drawTextWithShadow(textRenderer, "›", cx + cardW - 8, textTopY, hov ? 0xFF7BE8FF : 0x668B99B0);
                ctx.drawCenteredTextWithShadow(textRenderer, Text.translatable("overview.better_drehmal.unexplored_region"),
                        midX, textTopY + 11, 0xFF68768C);
            }
        }

        // Bottom status bar: [Scan Inventory] + [Idol Icon + Faith] on left, lore summary on right
        int scanH = Math.max(12, sh(26));
        int scanY = sy(583) - scanH / 2;
        int scanX = sx(74), scanW = sw(184);
        drawSmallBtn(ctx, scanX, scanY, scanW, scanH, Text.translatable("overview.better_drehmal.scan_inventory").getString(), true, mouseX, mouseY, false);

        int faithX = scanX + scanW + 6;
        int faithW = sw(136);
        boolean faithHov = !closing && inBox(mouseX, mouseY, faithX, scanY, faithW, scanH);
        UiStyle.drawMiniButton(ctx, faithX, scanY, faithW, scanH, true, faithHov, false);
        String faithLbl = Text.translatable("overview.better_drehmal.faith").getString();
        int lblW = textRenderer.getWidth(faithLbl);
        int groupW = 12 + 3 + lblW;
        int fx = faithX + (faithW - groupW) / 2;
        UiStyle.drawIdolIcon(ctx, fx, scanY + (scanH - 12) / 2, faithHov ? 0xFFFFFFFF : 0xFF7BE8FF);
        ctx.drawTextWithShadow(textRenderer, faithLbl, fx + 15, textBoxCenterY(scanY, scanH), 0xFFFCE8A6);

        int holoCnt = 0;
        for (PlayerCodexData.EntrySummary e : data.entries) {
            if ("HOLOTEXT".equals(e.entryType)) holoCnt++;
        }
        Text loreSum = Text.translatable("overview.better_drehmal.lore_summary", data.entries.size(), holoCnt);
        ctx.drawTextWithShadow(textRenderer, loreSum, sx(884) - textRenderer.getWidth(loreSum), textCenterY(sy(583)), 0xFFE0D2B8);
        return null;
    }

    private List<Text> renderRegionTowersSubMenu(DrawContext ctx, int mouseX, int mouseY) {
        PlayerCodexData.ClientSummaryPayload data = ClientCodexCache.getSummary();
        Set<String> unlockedSet = data.unlockedTowers == null ? Set.of() : data.unlockedTowers;

        CatalogLoader.RegionDef regionDef = null;
        for (CatalogLoader.RegionDef r : ClientCodexCache.getRegions()) {
            if (selectedRegionSubMenu.equals(r.id)) {
                regionDef = r;
                break;
            }
        }
        String regionName = regionDef != null ? regionDef.name : selectedRegionSubMenu;
        List<TowerCatalog.TowerDef> towers = TowerCatalog.getByRegion(selectedRegionSubMenu);

        int padX = viewX + 8;
        int topY = viewY + 6;
        int backW = 54;
        int backH = 14;
        drawSmallBtn(ctx, padX, topY, backW, backH, "← 返回总览", false, mouseX, mouseY, false);

        int headerX = padX + backW + 8;
        UiStyle.drawRegionIcon(ctx, selectedRegionSubMenu, headerX, topY - 1, true);
        ctx.drawTextWithShadow(textRenderer, regionName + " · 传送塔网络", headerX + 19, textBoxCenterY(topY, backH), 0xFFFCE8A6);

        int litCount = 0;
        for (TowerCatalog.TowerDef t : towers) {
            if (unlockedSet.contains(t.id())) litCount++;
        }
        String sumStr = "已解锁 " + litCount + " / " + towers.size();
        ctx.drawTextWithShadow(textRenderer, sumStr, viewX + viewW - 10 - textRenderer.getWidth(sumStr), textBoxCenterY(topY, backH), 0xFF7BE8FF);

        int listTop = topY + backH + 6;
        int listH = (viewY + viewH - 5) - listTop;
        int sbW = 6;
        int sbX = viewX + viewW - 8 - sbW;
        int gridW = (sbX - 4) - padX;

        int cols = 2;
        int gapX = 5;
        int gapY = 4;
        int cardW = (gridW - gapX) / cols;
        int cardH = 24;
        int rowPitch = cardH + gapY;
        int totalRows = (towers.size() + cols - 1) / cols;
        double totalPx = totalRows > 0 ? (totalRows * rowPitch - gapY) : 0.0;
        double maxScrollPx = Math.max(0.0, totalPx - listH);
        towerScrollTarget = Math.max(0.0, Math.min(towerScrollTarget, maxScrollPx));
        towerScrollPx = Math.max(0.0, Math.min(towerScrollPx, maxScrollPx));

        this.sbTowerX = sbX; this.sbTowerY = listTop; this.sbTowerW = sbW; this.sbTowerH = listH; this.sbTowerMax = maxScrollPx;

        TowerCatalog.TowerDef hoveredTower = null;
        boolean hoveredUnlocked = false;

        int firstRow = Math.max(0, (int) Math.floor(towerScrollPx / rowPitch));
        int lastRow = Math.min(totalRows - 1, (int) Math.ceil((towerScrollPx + listH) / rowPitch));
        int scrollOff = (int) Math.round(towerScrollPx);

        ctx.enableScissor(padX - 1, listTop, sbX - 2, listTop + listH);
        for (int rowIdx = firstRow; rowIdx <= lastRow; rowIdx++) {
            for (int c = 0; c < cols; c++) {
                int idx = rowIdx * cols + c;
                if (idx >= towers.size()) break;
                TowerCatalog.TowerDef tower = towers.get(idx);
                boolean unlocked = unlockedSet.contains(tower.id());

                int cx = padX + c * (cardW + gapX);
                int cy = listTop + rowIdx * rowPitch - scrollOff;
                boolean hov = inBox(mouseX, mouseY, cx, cy, cardW, cardH)
                        && mouseY >= listTop && mouseY <= listTop + listH;
                if (hov) {
                    hoveredTower = tower;
                    hoveredUnlocked = unlocked;
                }

                int topBg = unlocked ? (hov ? 0xFF1F3C50 : 0xFF162C3D) : (hov ? 0xFF1C2332 : 0xFF111724);
                int botBg = unlocked ? (hov ? 0xFF142736 : 0xFF0E1D2A) : (hov ? 0xFF141A26 : 0xFF0B101A);
                int rim = unlocked ? (hov ? 0xFF9BEFFF : 0xFFE2BC6C) : (hov ? 0xFF6B7C96 : 0xFF3E4A5E);
                int rivet = unlocked ? 0xFF7BE8FF : 0xFF4B586E;
                UiStyle.drawOrnateCard(ctx, cx, cy, cardW, cardH, topBg, botBg, rim, rivet);

                UiStyle.drawTowerIcon(ctx, cx + 6, cy + (cardH - 12) / 2, unlocked);

                String statusBadge = unlocked ? "✦ 已解锁" : "✧ 未解锁";
                int badgeW = textRenderer.getWidth(statusBadge);
                int nameX = cx + 22;
                int maxNameW = Math.max(20, (cx + cardW - badgeW - 8) - nameX);
                ctx.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(tower.nameZh(), maxNameW),
                        nameX, textBoxCenterY(cy, cardH), unlocked ? 0xFFFCE8A6 : 0xFF909EB5);
                ctx.drawTextWithShadow(textRenderer, statusBadge,
                        cx + cardW - badgeW - 5, textBoxCenterY(cy, cardH), unlocked ? 0xFF7BE8FF : 0xFF5D6A80);
            }
        }
        ctx.disableScissor();

        boolean sbHov = inBox(mouseX, mouseY, sbX, listTop, sbW, listH);
        UiStyle.drawBronzeScrollbar(ctx, sbX, listTop, sbW, listH, towerScrollPx, maxScrollPx, listH, totalPx, sbHov, dragScrollTarget == 5);

        int statusY = textCenterY(sy(583));
        ctx.drawTextWithShadow(textRenderer,
                Text.literal("§7按 Esc 或点击「返回总览」回到四大区总览 · 滚轮查看全部传送塔"),
                sx(76), statusY, 0xFFB8C6D8);

        if (hoveredTower != null) {
            List<Text> tip = new ArrayList<>();
            tip.add(Text.literal("§6【" + hoveredTower.nameZh() + "】 §7(" + hoveredTower.nameEn() + ")"));
            tip.add(Text.literal(hoveredUnlocked ? "§b✦ 已接入终站传送网络" : "§8✧ 尚未激活（前往塔顶按下终站按钮解锁）"));
            String mode = ClientConfig.get().uncompletedSpoilerMode;
            if (hoveredUnlocked || !"NONE".equals(mode)) {
                if (hoveredTower.hint() != null && !hoveredTower.hint().isBlank()) {
                    tip.add(Text.literal("§e线索: §f" + hoveredTower.hint()));
                }
                if ("GUIDE".equals(mode) || (hoveredUnlocked && "FOUND_ONLY".equals(ClientConfig.get().coordinateDisplayMode))) {
                    tip.add(Text.literal("§b坐标: §f(" + hoveredTower.x() + ", " + hoveredTower.y() + ", " + hoveredTower.z() + ")"));
                }
                boolean navOn = BetterDrehmalClient.isNavigatingTo("tower:" + hoveredTower.id());
                tip.add(Text.literal(navOn ? "§3✦ 粒子导航中（右键取消）" : "§3右键: 开启贴地粒子导航"));
            } else {
                tip.add(Text.literal("§8防剧透保护已开启：切换为「温和提示」或「完整指引」可查看传送塔线索"));
            }
            return tip;
        }
        return null;
    }

    private List<Text> renderFaithSubMenu(DrawContext ctx, int mouseX, int mouseY) {
        PlayerCodexData.ClientSummaryPayload data = ClientCodexCache.getSummary();
        Map<String, Integer> devMap = data.deityDevotion == null ? Map.of() : data.deityDevotion;

        int padX = viewX + 8;
        int topY = viewY + 6;
        int backW = 54;
        int backH = 14;
        drawSmallBtn(ctx, padX, topY, backW, backH, "← 返回总览", false, mouseX, mouseY, false);

        // Header with Idol icon
        String header = Text.translatable("overview.better_drehmal.faith.title").getString();
        int headerX = padX + backW + 8;
        UiStyle.drawIdolIcon(ctx, headerX, topY + 1, 0xFF7BE8FF);
        ctx.drawTextWithShadow(textRenderer, header, headerX + 15, textBoxCenterY(topY, backH), 0xFFFCE8A6);

        int totalLvl = 0;
        int maxTotalLvl = 0;
        for (DeityCatalog.DeityDef d : DeityCatalog.DEITIES) {
            totalLvl += Math.min(d.maxLevel(), Math.max(0, devMap.getOrDefault(d.id(), 0)));
            maxTotalLvl += d.maxLevel();
        }
        String sumStr = totalLvl + " / " + maxTotalLvl;
        ctx.drawTextWithShadow(textRenderer, sumStr, viewX + viewW - 10 - textRenderer.getWidth(sumStr), textBoxCenterY(topY, backH), 0xFF8CE2F5);

        int listTop = topY + backH + 5;
        int listH = (viewY + viewH - 5) - listTop;
        int sbW = 6;
        int sbX = viewX + viewW - 8 - sbW;
        int gridW = (sbX - 4) - padX;

        int cols = 2;
        int gapX = 5;
        int gapY = 4;
        int cardW = (gridW - gapX) / cols;
        int cardH = 26;
        int rowPitch = cardH + gapY;
        int totalRows = (DeityCatalog.DEITIES.size() + cols - 1) / cols;
        double totalPx = totalRows > 0 ? (totalRows * rowPitch - gapY) : 0.0;
        double maxScrollPx = Math.max(0.0, totalPx - listH);
        faithScrollTarget = Math.max(0.0, Math.min(faithScrollTarget, maxScrollPx));
        faithScrollPx = Math.max(0.0, Math.min(faithScrollPx, maxScrollPx));

        this.sbFaithX = sbX; this.sbFaithY = listTop; this.sbFaithW = sbW; this.sbFaithH = listH; this.sbFaithMax = maxScrollPx;

        DeityCatalog.DeityDef hoveredDeity = null;
        int hoveredLevel = 0;

        int firstRow = Math.max(0, (int) Math.floor(faithScrollPx / rowPitch));
        int lastRow = Math.min(totalRows - 1, (int) Math.ceil((faithScrollPx + listH) / rowPitch));
        int scrollOff = (int) Math.round(faithScrollPx);

        ctx.enableScissor(padX - 1, listTop, sbX - 2, listTop + listH);
        for (int rowIdx = firstRow; rowIdx <= lastRow; rowIdx++) {
            for (int c = 0; c < cols; c++) {
                int idx = rowIdx * cols + c;
                if (idx >= DeityCatalog.DEITIES.size()) break;
                DeityCatalog.DeityDef deity = DeityCatalog.DEITIES.get(idx);
                int lvl = Math.min(deity.maxLevel(), Math.max(0, devMap.getOrDefault(deity.id(), 0)));

                int cx = padX + c * (cardW + gapX);
                int cy = listTop + rowIdx * rowPitch - scrollOff;
                boolean hov = inBox(mouseX, mouseY, cx, cy, cardW, cardH)
                        && mouseY >= listTop && mouseY <= listTop + listH;
                if (hov) {
                    hoveredDeity = deity;
                    hoveredLevel = lvl;
                }

                boolean maxed = lvl >= deity.maxLevel();
                int topBg = maxed ? (hov ? 0xFF253A4A : 0xFF1A2B3A) : (hov ? 0xFF1E293C : 0xFF131B2A);
                int botBg = maxed ? (hov ? 0xFF162430 : 0xFF101B26) : (hov ? 0xFF141C2B : 0xFF0C121D);
                int rim = maxed ? 0xFFF2CF78 : (hov ? 0xFFC8A054 : 0xFF524A3E);
                int rivet = maxed ? 0xFF7BE8FF : 0xFFB8924C;
                UiStyle.drawOrnateCard(ctx, cx, cy, cardW, cardH, topBg, botBg, rim, rivet);

                UiStyle.drawIdolIcon(ctx, cx + 6, cy + (cardH - 12) / 2, deity.accentColor());

                int tx = cx + 22;
                int tw = cardW - 27;
                ctx.drawTextWithShadow(textRenderer, deity.name(), tx, cy + 4, maxed ? 0xFFFCE8A6 : 0xFFF2E6D0);
                String lvlStr = "Lv." + lvl + "/" + deity.maxLevel();
                ctx.drawTextWithShadow(textRenderer, lvlStr, cx + cardW - 5 - textRenderer.getWidth(lvlStr), cy + 4,
                        maxed ? 0xFF7BE8FF : 0xFF9FB0C4);

                UiStyle.drawOrnateProgressBar(ctx, tx, cy + 16, tw, 6,
                        lvl / (double) Math.max(1, deity.maxLevel()),
                        deity.accentColor(), darkenColor(deity.accentColor()), 0xFFFFFFFF);
            }
        }
        ctx.disableScissor();

        boolean sbHov = inBox(mouseX, mouseY, sbX, listTop, sbW, listH);
        UiStyle.drawBronzeScrollbar(ctx, sbX, listTop, sbW, listH, faithScrollPx, maxScrollPx, listH, totalPx, sbHov, dragScrollTarget == 4);

        // Bottom status bar hint
        int statusY = textCenterY(sy(583));
        String mode = ClientConfig.get().uncompletedSpoilerMode;
        Text bottomTip = "NONE".equals(mode)
                ? Text.literal("§7悬停神明卡片查看信仰状态（开启剧透提示可查看供奉物品）")
                : Text.literal("§b悬停神明卡片即可查看神殿位置与喜/钟/挚爱供奉物品");
        ctx.drawTextWithShadow(textRenderer, bottomTip, sx(76), statusY, 0xFFB8C6D8);

        if (hoveredDeity != null) {
            List<Text> tip = new ArrayList<>();
            tip.add(Text.literal("§6【" + hoveredDeity.name() + "】 §7" + hoveredDeity.title()));
            tip.add(Text.literal("§b供奉进度: Lv." + hoveredLevel + " / " + hoveredDeity.maxLevel()));
            if ("NONE".equals(mode)) {
                tip.add(Text.literal("§8防剧透保护已开启：在设置中切换为「温和提示」或「完整指引」可查看所需供奉物品"));
            } else {
                tip.add(Text.literal("§7神殿: " + hoveredDeity.shrineLocation()));
                tip.add(Text.literal("§a喜爱 (少量): §f" + hoveredDeity.likedOfferings()));
                tip.add(Text.literal("§b钟爱 (中量): §f" + hoveredDeity.lovedOfferings()));
                tip.add(Text.literal("§6挚爱 (大量): §f" + hoveredDeity.adoredOfferings()));
            }
            return tip;
        }
        return null;
    }

    private void drawProgressBar(DrawContext ctx, int x, int y, int w, String label, String valueStr,
                                 double ratio, int topFill, int botFill, int glowTip) {
        int labelColW = 104;
        ctx.drawTextWithShadow(textRenderer, label, x, textBoxCenterY(y, 10), 0xFFE8D8B8);
        int valW = textRenderer.getWidth(valueStr);
        ctx.drawTextWithShadow(textRenderer, valueStr, x + labelColW - valW - 6, textBoxCenterY(y, 10), topFill);
        int bx = x + labelColW;
        int bw = Math.max(40, w - labelColW);
        UiStyle.drawOrnateProgressBar(ctx, bx, y, bw, 10, ratio, topFill, botFill, glowTip);
    }

    private int[] regionGradient(String color, boolean visited, boolean hovered) {
        if (!visited) {
            return hovered ? new int[]{0xFF202838, 0xFF151C29} : new int[]{0xFF181F2D, 0xFF101520};
        }
        String c = color == null ? "" : color.toUpperCase(Locale.ROOT);
        return switch (c) {
            case "GREEN"  -> hovered ? new int[]{0xFF26503D, 0xFF163327} : new int[]{0xFF1E4232, 0xFF12281F};
            case "RED"    -> hovered ? new int[]{0xFF5A2A30, 0xFF38181D} : new int[]{0xFF4A2228, 0xFF2C1317};
            case "BLUE"   -> hovered ? new int[]{0xFF234466, 0xFF142A42} : new int[]{0xFF1B3654, 0xFF102236};
            case "YELLOW" -> hovered ? new int[]{0xFF5C4B24, 0xFF3A2F15} : new int[]{0xFF4C3E1E, 0xFF2E2511};
            default       -> hovered ? new int[]{0xFF2D384D, 0xFF1D2434} : new int[]{0xFF232C3D, 0xFF171D2A};
        };
    }

    private int darkenColor(int argb) {
        int a = (argb >>> 24) & 0xFF;
        int r = (int) (((argb >>> 16) & 0xFF) * 0.62);
        int g = (int) (((argb >>> 8) & 0xFF) * 0.62);
        int b = (int) ((argb & 0xFF) * 0.62);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    // ============================================================
    // TAB 1: RADIAL STAR-MAP ADVANCEMENTS (Scheme C: Left Bookmarks + Top-Left Badge)
    // ============================================================
    private int getBookmarkHeight() {
        return Math.min(22, Math.max(18, (viewH - 12 - 5 * 3) / 6));
    }

    private int getBookmarkStartY(int bmH) {
        int totalH = BRANCH_IDS.length * bmH + (BRANCH_IDS.length - 1) * 3;
        return viewY + (viewH - totalH) / 2;
    }

    private List<Text> renderStarMapTab(DrawContext ctx, int mouseX, int mouseY) {
        PlayerCodexData.ClientSummaryPayload data = ClientCodexCache.getSummary();
        StarMapRenderer.LayoutNode hovered = starMap.render(ctx, textRenderer, viewX, viewY, viewW, viewH, mouseX, mouseY, data.unlockedAchievements);

        // Left-edge hanging bronze bookmarks (6 branches, real MC root ItemStack icons, hover tooltip)
        int bmH = getBookmarkHeight();
        int bmStartY = getBookmarkStartY(bmH);
        List<Text> bookmarkTooltip = null;
        for (int i = 0; i < BRANCH_IDS.length; i++) {
            String brId = BRANCH_IDS[i];
            boolean sel = brId.equals(starMap.getBranch());
            int bmY = bmStartY + i * (bmH + 3);
            int baseW = sel ? 24 : 20;
            boolean hov = inBox(mouseX, mouseY, winX - Math.max(baseW, 22) + 2, bmY, Math.max(baseW, 22), bmH);
            int bmW = sel ? 24 : (hov ? 22 : 20);
            int bmX = winX - bmW + 2;

            UiStyle.drawLeftBookmark(ctx, bmX, bmY, bmW, bmH, sel, hov);
            ItemStack rootIcon = starMap.getBranchRootIcon(brId);
            int iconX = bmX + (bmW - 2 - 16) / 2 + 1;
            int iconY = bmY + (bmH - 16) / 2;
            ctx.drawItem(rootIcon, iconX, iconY);

            if (hov) {
                int[] prog = starMap.getBranchProgress(brId, data.unlockedAchievements);
                List<Text> tip = new ArrayList<>();
                tip.add(Text.literal("§6【" + BRANCH_LABELS[i] + "】"));
                tip.add(Text.literal((prog[0] >= prog[1] ? "§b✦ " : "§7") + prog[0] + " / " + prog[1]));
                bookmarkTooltip = tip;
            }
        }

        // Branch name & progress calculation
        int totalNodes = Math.max(1, ClientCodexCache.getAdvancements().size());
        int lit = data.unlockedAchievements.size();
        int pct = (int) Math.round(lit * 100.0 / totalNodes);
        int[] brProg = starMap.getBranchProgress(data.unlockedAchievements);
        String brName = BRANCH_LABELS[0];
        for (int i = 0; i < BRANCH_IDS.length; i++) {
            if (BRANCH_IDS[i].equals(starMap.getBranch())) {
                brName = BRANCH_LABELS[i];
                break;
            }
        }

        // Scheme C: Top-left translucent frameless/thin-bordered badge at elevated Z so 3D node icons never bleed over it
        String badgeText = "◆ " + brName + " · " + brProg[0] + "/" + brProg[1];
        int badgeW = textRenderer.getWidth(badgeText) + 12;
        int badgeH = 14;
        int badgeX = viewX + 6;
        int badgeY = viewY + 6;
        ctx.getMatrices().push();
        ctx.getMatrices().translate(0, 0, 250);
        ctx.fill(badgeX, badgeY, badgeX + badgeW, badgeY + badgeH, 0xB80A1322);
        ctx.drawBorder(badgeX, badgeY, badgeW, badgeH, 0x886B5434);
        ctx.fill(badgeX + 1, badgeY + 1, badgeX + 3, badgeY + badgeH - 1, 0xCC6EE2FF);
        ctx.drawTextWithShadow(textRenderer, badgeText, badgeX + 6, textBoxCenterY(badgeY, badgeH), 0xFFF5E6C4);
        ctx.getMatrices().pop();

        // Bottom status bar (concise branch + total progress on left, controls hint on right with collision guard)
        int statusY = textCenterY(sy(583));
        Text leftProg = Text.translatable("advancement.better_drehmal.starmap.branch_progress", brName, brProg[0], brProg[1], pct);
        ctx.drawTextWithShadow(textRenderer, leftProg, sx(76), statusY, 0xFFF5E6C4);

        int leftEndX = sx(76) + textRenderer.getWidth(leftProg);
        Text hint = Text.translatable("advancement.better_drehmal.starmap.hint");
        int hintW = textRenderer.getWidth(hint);
        int hintX = sx(884) - hintW;
        if (hintX > leftEndX + 10) {
            ctx.drawTextWithShadow(textRenderer, hint, hintX, statusY, 0xFF9FB0C4);
        }

        if (bookmarkTooltip != null) {
            return bookmarkTooltip;
        }
        if (hovered != null) {
            boolean unlocked = data.unlockedAchievements.contains(hovered.def.id);
            return starMap.buildTooltip(hovered.def, unlocked);
        }
        return null;
    }

    // ============================================================
    // TAB 2: LORE LIBRARY (Collapsible Folders + Expandable Bronze Magnifier Search)
    // ============================================================
    private void renderLibraryTab(DrawContext ctx, int mouseX, int mouseY) {
        int listX = viewX + 4;
        int listW = Math.min(138, viewW / 3 + 8);
        int listPanelW = listW - 4;
        int readerX = listX + listW + 4;
        int readerW = viewX + viewW - 4 - readerX;
        int contentBottom = viewY + viewH - 4;

        // Row 1: Either [4 filter chips + bronze magnifier icon] OR [expanded searchBox + close button]
        int row1Y = viewY + 4;
        int row1H = 14;
        int iconBtnW = 14;
        int iconBtnX = listX + listPanelW - iconBtnW;

        if (searchExpanded) {
            // searchBox itself is rendered by super.render(); draw its bronze × close button on the right
            drawSmallBtn(ctx, iconBtnX, row1Y, iconBtnW, row1H, "×", false, mouseX, mouseY, false);
        } else {
            String[] fltIds = {"ALL", "UNREAD", "HOLO", "FAVORITE"};
            String[] fltKeys = {
                    "library.better_drehmal.filter.all",
                    "library.better_drehmal.filter.unread",
                    "library.better_drehmal.filter.holo",
                    "library.better_drehmal.filter.favorite"
            };
            int chipsAreaW = listPanelW - iconBtnW - 2;
            int fw = (chipsAreaW - 3) / 4;
            for (int i = 0; i < 4; i++) {
                int bx = listX + i * (fw + 1);
                int bw = (i == 3) ? (listX + chipsAreaW - bx) : fw;
                drawSmallBtn(ctx, bx, row1Y, bw, row1H, Text.translatable(fltKeys[i]).getString(), filterMode.equals(fltIds[i]), mouseX, mouseY, false);
            }
            boolean hasQuery = searchBox != null && !searchBox.getText().isBlank();
            boolean magHov = inBox(mouseX, mouseY, iconBtnX, row1Y, iconBtnW, row1H);
            UiStyle.drawMiniButton(ctx, iconBtnX, row1Y, iconBtnW, row1H, hasQuery, magHov, false);
            int magCol = hasQuery ? 0xFF7BE8FF : (magHov ? 0xFFFFFFFF : 0xFFE2BC6C);
            UiStyle.drawMagnifierIcon(ctx, iconBtnX + iconBtnW / 2, row1Y + row1H / 2, magCol);
        }

        // Row 2: Hide Read toggle + Hidden filter chip
        int hrY = row1Y + row1H + 2;
        int hrLeftW = (int) Math.round(listPanelW * 0.56);
        int hrRightW = listPanelW - hrLeftW - 2;
        drawSmallBtn(ctx, listX, hrY, hrLeftW, 12,
                (hideReadBooks ? "☑ " : "☐ ") + Text.translatable("library.better_drehmal.hide_read").getString(),
                hideReadBooks, mouseX, mouseY, false);
        drawSmallBtn(ctx, listX + hrLeftW + 2, hrY, hrRightW, 12,
                Text.translatable("library.better_drehmal.filter.hidden").getString(),
                "HIDDEN".equals(filterMode), mouseX, mouseY, false);

        // Catalog collapsible folder tree with themed bronze scrollbar
        int boxY = hrY + 14;
        int boxH = contentBottom - boxY;
        UiStyle.drawInsetPanel(ctx, listX, boxY, listPanelW, boxH, 0xFF101520);

        List<LibraryRow> rows = buildLibraryRows();
        int itemH = 16;
        int innerBoxH = Math.max(1, boxH - 4);
        double totalListPx = rows.size() * (double) itemH;
        double maxListScrollPx = Math.max(0.0, totalListPx - innerBoxH);
        listScrollTarget = Math.max(0.0, Math.min(listScrollTarget, maxListScrollPx));
        listScrollPx = Math.max(0.0, Math.min(listScrollPx, maxListScrollPx));

        int sbW = 6;
        int sbX = listX + listPanelW - sbW - 2;
        int sbY = boxY + 2;
        int sbH = boxH - 4;
        this.sbListX = sbX; this.sbListY = sbY; this.sbListW = sbW; this.sbListH = sbH; this.sbListMax = maxListScrollPx;

        int rowW = listPanelW - sbW - 6;
        int firstRow = Math.max(0, (int) Math.floor(listScrollPx / itemH));
        int lastRow = Math.min(rows.size() - 1, (int) Math.ceil((listScrollPx + innerBoxH) / itemH));
        int listOff = (int) Math.round(listScrollPx);

        ctx.enableScissor(listX + 2, boxY + 2, listX + 2 + rowW, boxY + boxH - 2);
        for (int idx = firstRow; idx <= lastRow; idx++) {
            LibraryRow row = rows.get(idx);
            int iy = boxY + 2 + idx * itemH - listOff;
            boolean hov = inBox(mouseX, mouseY, listX + 2, iy, rowW, itemH)
                    && mouseY >= boxY + 2 && mouseY <= boxY + boxH - 2;

            if (row.isFolder) {
                // Collapsible category folder header
                ctx.fill(listX + 2, iy, listX + 2 + rowW, iy + itemH - 1, hov ? 0xFF263144 : 0xFF1A2231);
                ctx.fill(listX + 2, iy + itemH - 2, listX + 2 + rowW, iy + itemH - 1, 0x44C29B52);
                String arrow = row.folderExpanded ? "▼ " : "▶ ";
                String countStr = "(" + row.folderCount + ")";
                int countW = textRenderer.getWidth(countStr);
                ctx.drawTextWithShadow(textRenderer, arrow, listX + 5, textBoxCenterY(iy, itemH - 1),
                        row.folderExpanded ? 0xFFE2BC6C : 0xFFB89A5A);
                int nameX = listX + 5 + textRenderer.getWidth(arrow);
                int maxNameW = Math.max(16, (listX + 2 + rowW - countW - 5) - nameX);
                ctx.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(row.folderName, maxNameW),
                        nameX, textBoxCenterY(iy, itemH - 1), 0xFFF2E2BE);
                ctx.drawTextWithShadow(textRenderer, countStr,
                        listX + 2 + rowW - countW - 3, textBoxCenterY(iy, itemH - 1),
                        row.folderUnread > 0 ? 0xFF8CE2F5 : 0xFF8A98AE);
            } else {
                PlayerCodexData.EntrySummary e = row.entry;
                boolean sel = e.id.equals(selectedEntryId);
                // Tree indent + subtle vertical guide line
                ctx.fill(listX + 5, iy, listX + 6, iy + itemH, 0x446B5434);
                int ex = listX + 8;
                int ew = rowW - 6;
                ctx.fill(ex, iy, ex + ew, iy + itemH - 1, sel ? 0xFF1E3E54 : (hov ? 0xFF232C3C : 0xFF141B27));
                int accentCol = "HOLOTEXT".equals(e.entryType)
                        ? (e.read ? 0xFF2E6070 : 0xFF4AD2F0)
                        : (e.read ? 0xFF394456 : 0xFFE2BC6C);
                ctx.fill(ex, iy, ex + 2, iy + itemH - 1, accentCol);
                if (sel) ctx.drawBorder(ex, iy, ew, itemH - 1, 0xFFE2BC6C);

                String prefix = "HOLOTEXT".equals(e.entryType) ? "◈ " : (e.favorite ? "★ " : "");
                String rawTitle = prefix + (e.title == null || e.title.isBlank() ? Text.translatable("library.better_drehmal.untitled").getString() : e.title);
                ctx.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(rawTitle, ew - 7),
                        ex + 5, textBoxCenterY(iy, itemH - 1), e.read ? 0xFF8C98AA : 0xFFF6EFE0);
            }
        }
        ctx.disableScissor();

        boolean sbListHov = inBox(mouseX, mouseY, sbX, sbY, sbW, sbH);
        UiStyle.drawBronzeScrollbar(ctx, sbX, sbY, sbW, sbH, listScrollPx, maxListScrollPx, innerBoxH, totalListPx, sbListHov, dragScrollTarget == 1);

        // Bottom bar left: archived count
        ctx.drawTextWithShadow(textRenderer,
                Text.translatable("library.better_drehmal.archived_count", ClientCodexCache.getSummary().entries.size()),
                sx(76), textCenterY(sy(583)), 0xFFB8C6D8);

        // Right Parchment Reader
        int readerH = contentBottom - (viewY + 4);
        UiStyle.drawParchmentPage(ctx, readerX, viewY + 4, readerW, readerH);
        PlayerCodexData.EntrySummary selected = findSelectedEntry();
        if (selected == null) {
            this.sbReaderMax = 0;
            List<OrderedText> lines = textRenderer.wrapLines(Text.translatable("library.better_drehmal.empty_hint"), readerW - 24);
            int totalH = lines.size() * 10;
            int ty = viewY + 4 + (readerH - totalH) / 2;
            for (OrderedText line : lines) {
                ctx.drawText(textRenderer, line, readerX + (readerW - textRenderer.getWidth(line)) / 2, ty, 0xFF5A4834, false);
                ty += 10;
            }
            return;
        }

        int tx = readerX + 10;
        int ty = viewY + 8;

        // Compact single-line metadata strip (Source + Found Location)
        String srcStr = Text.translatable("library.better_drehmal.source", selected.sourceCarrier == null ? "-" : selected.sourceCarrier).getString();
        String metaLine = srcStr;
        ClientConfig cc = ClientConfig.get();
        if (cc.showFoundLocation) {
            String loc = (selected.locationName == null || selected.locationName.isBlank()) ? "-" : selected.locationName;
            Text locText = "FOUND_ONLY".equals(cc.coordinateDisplayMode)
                    ? Text.translatable("library.better_drehmal.found_at_coords", loc, selected.foundX, selected.foundY, selected.foundZ)
                    : Text.translatable("library.better_drehmal.found_at", loc);
            metaLine = srcStr + " · " + locText.getString();
        }
        ctx.drawText(textRenderer, textRenderer.trimToWidth(metaLine, readerW - 18), tx, ty, 0xFF6E5B45, false);

        // 5 concise action buttons (zero truncation)
        int abY = ty + 11;
        int availBtnW = readerW - 18;
        int bw = (availBtnW - 4) / 5;
        drawSmallBtn(ctx, tx, abY, bw, 13, Text.translatable("library.better_drehmal.mode.continuous").getString(), continuousMode, mouseX, mouseY, false);
        drawSmallBtn(ctx, tx + (bw + 1), abY, bw, 13, Text.translatable("library.better_drehmal.mode.paged").getString(), !continuousMode, mouseX, mouseY, false);
        drawSmallBtn(ctx, tx + (bw + 1) * 2, abY, bw, 13, Text.translatable(selected.favorite ? "library.better_drehmal.btn.favorited" : "library.better_drehmal.btn.favorite").getString(), selected.favorite, mouseX, mouseY, false);
        drawSmallBtn(ctx, tx + (bw + 1) * 3, abY, bw, 13, Text.translatable(selected.hidden ? "library.better_drehmal.btn.unhide" : "library.better_drehmal.btn.hide").getString(), selected.hidden, mouseX, mouseY, false);
        boolean confirmingDel = selected.id.equals(confirmDeleteId);
        int lastBtnX = tx + (bw + 1) * 4;
        int lastBtnW = (tx + availBtnW) - lastBtnX;
        drawSmallBtn(ctx, lastBtnX, abY, lastBtnW, 13, Text.translatable(confirmingDel ? "library.better_drehmal.btn.confirm_delete" : "library.better_drehmal.btn.delete").getString(), confirmingDel, mouseX, mouseY, true);

        // Centered Book Title + Antique Divider
        int titleY = abY + 17;
        String rawBookTitle = (selected.title == null || selected.title.isBlank())
                ? Text.translatable("library.better_drehmal.untitled").getString()
                : selected.title;
        String titleDisplay = textRenderer.trimToWidth("《" + rawBookTitle + "》", readerW - 22);
        int titleX = readerX + (readerW - textRenderer.getWidth(titleDisplay)) / 2;
        ctx.drawText(textRenderer, "§l" + titleDisplay, titleX, titleY, 0xFF2B1E12, false);
        ctx.fill(readerX + 14, titleY + 10, readerX + readerW - 14, titleY + 11, 0x668C6E3F);

        int textTop = titleY + 14;
        int bodyBottom = contentBottom - 16;
        int rsbW = 6;
        int rsbX = readerX + readerW - rsbW - 5;
        int rsbY = textTop;
        int rsbH = Math.max(12, bodyBottom - textTop);
        int textWrapW = Math.max(40, (rsbX - 4) - tx);

        List<String> pages = ClientCodexCache.getBody(selected.id);
        if (pages == null) {
            this.sbReaderMax = 0;
            long now = System.currentTimeMillis();
            Long lastReq = pendingBodyReqMs.get(selected.id);
            if ((lastReq == null || (now - lastReq) >= 3000L)
                    && ClientPlayNetworking.canSend(ModPackets.C2S_REQ_ENTRY_BODY)) {
                pendingBodyReqMs.put(selected.id, now);
                PacketByteBuf buf = PacketByteBufs.create();
                buf.writeString(selected.id, 128);
                ClientPlayNetworking.send(ModPackets.C2S_REQ_ENTRY_BODY, buf);
            }
            Text loading = Text.translatable("library.better_drehmal.loading");
            ctx.drawText(textRenderer, loading, readerX + (readerW - textRenderer.getWidth(loading)) / 2, textTop + 14, 0xFF7D6B55, false);
        } else {
            pendingBodyReqMs.remove(selected.id);
            List<OrderedText> wrapped = new ArrayList<>();
            if (continuousMode) {
                for (String p : pages) {
                    wrapped.addAll(textRenderer.wrapLines(Text.literal(p == null ? "" : p), textWrapW));
                    wrapped.add(OrderedText.EMPTY);
                }
            } else if (!pages.isEmpty()) {
                readerPage = Math.max(0, Math.min(readerPage, pages.size() - 1));
                wrapped.addAll(textRenderer.wrapLines(Text.literal(pages.get(readerPage)), textWrapW));
            }
            int lineH = 10;
            double totalTextPx = wrapped.size() * (double) lineH;
            double maxReaderScrollPx = Math.max(0.0, totalTextPx - rsbH);
            readerScrollTarget = Math.max(0.0, Math.min(readerScrollTarget, maxReaderScrollPx));
            readerScrollPx = Math.max(0.0, Math.min(readerScrollPx, maxReaderScrollPx));
            this.sbReaderX = rsbX; this.sbReaderY = rsbY; this.sbReaderW = rsbW; this.sbReaderH = rsbH; this.sbReaderMax = maxReaderScrollPx;

            int firstLine = Math.max(0, (int) Math.floor(readerScrollPx / lineH));
            int lastLine = Math.min(wrapped.size() - 1, (int) Math.ceil((readerScrollPx + rsbH) / lineH));
            int readerOff = (int) Math.round(readerScrollPx);

            ctx.enableScissor(readerX + 7, textTop, rsbX - 2, bodyBottom);
            for (int i = firstLine; i <= lastLine; i++) {
                int ly = textTop + i * lineH - readerOff;
                ctx.drawText(textRenderer, wrapped.get(i), tx, ly, 0xFF2B2016, false);
            }
            ctx.disableScissor();

            // Parchment-themed reading progress scrollbar
            boolean rsbHov = inBox(mouseX, mouseY, rsbX, rsbY, rsbW, rsbH);
            UiStyle.drawParchmentScrollbar(ctx, rsbX, rsbY, rsbW, rsbH, readerScrollPx, maxReaderScrollPx, rsbH, totalTextPx, rsbHov, dragScrollTarget == 2);

            if (!continuousMode && pages.size() > 1) {
                drawSmallBtn(ctx, tx, bodyBottom + 2, 16, 12, "<", false, mouseX, mouseY, false);
                drawSmallBtn(ctx, tx + 19, bodyBottom + 2, 16, 12, ">", false, mouseX, mouseY, false);
                ctx.drawText(textRenderer, Text.translatable("library.better_drehmal.page_indicator", readerPage + 1, pages.size()),
                        tx + 40, textBoxCenterY(bodyBottom + 2, 12), 0xFF5C4B38, false);
            } else if (maxReaderScrollPx > 0.5) {
                int readPct = (int) Math.round(readerScrollPx * 100.0 / maxReaderScrollPx);
                ctx.drawText(textRenderer, readPct + "%", tx, textBoxCenterY(bodyBottom + 2, 12), 0xFF7A654C, false);
            }
        }

        drawSmallBtn(ctx, readerX + readerW - 54, bodyBottom + 2, 46, 12,
                Text.translatable(selected.read ? "library.better_drehmal.btn.mark_unread" : "library.better_drehmal.btn.mark_read").getString(),
                selected.read, mouseX, mouseY, false);
    }

    // ============================================================
    // TAB 3: COLLECTIBLES MENU (Refined Status Filters + Search + Smooth Scroll + Spoiler Locations)
    // ============================================================
    private List<Text> renderCollectiblesTab(DrawContext ctx, int mouseX, int mouseY) {
        int sideX = viewX + 4;
        int sideW = 92;
        int gridX = sideX + sideW + 5;
        int gridW = viewX + viewW - 4 - gridX;
        int topY = viewY + 4;
        int panelH = viewH - 8;

        PlayerCodexData.ClientSummaryPayload data = ClientCodexCache.getSummary();
        Set<String> owned = data.collectedCollectibles;
        List<CatalogLoader.CollectibleDef> allCols = ClientCodexCache.getCollectibles();

        UiStyle.drawInsetPanel(ctx, sideX, topY, sideW, panelH, 0xFF101622);
        List<CatalogLoader.CollectibleCategory> cats = ClientCodexCache.getCollectibleCategories();
        int totalCards = cats.size() + 1;
        int catGap = 3;
        int catH = 23;
        int catPitch = catH + catGap;
        int innerCatH = Math.max(1, panelH - 8);
        double totalCatPx = totalCards > 0 ? (totalCards * catPitch - catGap) : 0.0;
        double maxCatScrollPx = Math.max(0.0, totalCatPx - innerCatH);
        collectibleCatScrollTarget = Math.max(0.0, Math.min(collectibleCatScrollTarget, maxCatScrollPx));
        collectibleCatScrollPx = Math.max(0.0, Math.min(collectibleCatScrollPx, maxCatScrollPx));

        int catSbW = maxCatScrollPx > 0.5 ? 5 : 0;
        int cardW = sideW - 8 - (catSbW > 0 ? (catSbW + 2) : 0);
        this.sbCatX = sideX + sideW - catSbW - 2;
        this.sbCatY = topY + 4;
        this.sbCatW = catSbW;
        this.sbCatH = panelH - 8;
        this.sbCatMax = maxCatScrollPx;

        int totalOwnedAll = 0;
        for (CatalogLoader.CollectibleDef c : allCols) {
            if (owned.contains(c.id)) totalOwnedAll++;
        }

        int firstCat = Math.max(0, (int) Math.floor(collectibleCatScrollPx / catPitch));
        int lastCat = Math.min(totalCards - 1, (int) Math.ceil((collectibleCatScrollPx + innerCatH) / catPitch));
        int catOff = (int) Math.round(collectibleCatScrollPx);

        ctx.enableScissor(sideX + 2, topY + 2, sideX + sideW - 2, topY + panelH - 2);
        for (int cardIdx = firstCat; cardIdx <= lastCat; cardIdx++) {
            int cy = topY + 4 + cardIdx * catPitch - catOff;
            if (cardIdx == 0) {
                drawCatCard(ctx, sideX + 4, cy, cardW, catH,
                        Text.translatable("collectible.better_drehmal.category.all").getString(),
                        totalOwnedAll + " / " + allCols.size(),
                        "ALL".equals(selectedCollectibleCategory), mouseX, mouseY);
            } else {
                CatalogLoader.CollectibleCategory cat = cats.get(cardIdx - 1);
                int catTotal = 0;
                int catOwned = 0;
                for (CatalogLoader.CollectibleDef c : allCols) {
                    if (cat.id.equals(c.categoryId)) {
                        catTotal++;
                        if (owned.contains(c.id)) catOwned++;
                    }
                }
                drawCatCard(ctx, sideX + 4, cy, cardW, catH,
                        Text.translatable(cat.nameKey).getString(),
                        catOwned + " / " + catTotal,
                        cat.id.equals(selectedCollectibleCategory), mouseX, mouseY);
            }
        }
        ctx.disableScissor();
        if (maxCatScrollPx > 0.5) {
            boolean catSbHov = inBox(mouseX, mouseY, sbCatX, sbCatY, sbCatW, sbCatH);
            UiStyle.drawBronzeScrollbar(ctx, sbCatX, sbCatY, sbCatW, sbCatH,
                    collectibleCatScrollPx, maxCatScrollPx, innerCatH, totalCatPx, catSbHov, dragScrollTarget == 6);
        }

        // Right toolbar: [全部 / 已找到 / 未找到] + bronze magnifier search button
        int barY = topY;
        int barH = 14;
        int magW = 14;
        int magX = gridX + gridW - magW;

        int catTotalCount = 0;
        int catOwnedCount = 0;
        for (CatalogLoader.CollectibleDef c : allCols) {
            if ("ALL".equals(selectedCollectibleCategory) || selectedCollectibleCategory.equals(c.categoryId)) {
                catTotalCount++;
                if (owned.contains(c.id)) catOwnedCount++;
            }
        }
        int catUnfoundCount = Math.max(0, catTotalCount - catOwnedCount);

        if (collectibleSearchExpanded) {
            drawSmallBtn(ctx, magX, barY, magW, barH, "×", false, mouseX, mouseY, false);
        } else {
            int chipsAreaW = gridW - magW - 2;
            int chipW = (chipsAreaW - 4) / 3;
            String[] stIds = {"ALL", "FOUND", "UNFOUND"};
            String[] stLabels = {
                    Text.translatable("collectible.better_drehmal.filter.all").getString() + " (" + catTotalCount + ")",
                    Text.translatable("collectible.better_drehmal.filter.found").getString() + " (" + catOwnedCount + ")",
                    Text.translatable("collectible.better_drehmal.filter.unfound").getString() + " (" + catUnfoundCount + ")"
            };
            for (int i = 0; i < 3; i++) {
                int bx = gridX + i * (chipW + 2);
                int bw = (i == 2) ? (gridX + chipsAreaW - bx) : chipW;
                drawSmallBtn(ctx, bx, barY, bw, barH, stLabels[i], collectibleStatusFilter.equals(stIds[i]), mouseX, mouseY, false);
            }
            boolean hasQuery = collectibleSearchBox != null && !collectibleSearchBox.getText().isBlank();
            boolean magHov = inBox(mouseX, mouseY, magX, barY, magW, barH);
            UiStyle.drawMiniButton(ctx, magX, barY, magW, barH, hasQuery, magHov, false);
            int magCol = hasQuery ? 0xFF7BE8FF : (magHov ? 0xFFFFFFFF : 0xFFE2BC6C);
            UiStyle.drawMagnifierIcon(ctx, magX + magW / 2, barY + barH / 2, magCol);
        }

        int gridBoxY = barY + barH + 3;
        int gridBoxH = (topY + panelH) - gridBoxY;
        UiStyle.drawInsetPanel(ctx, gridX, gridBoxY, gridW, gridBoxH, 0xFF0C121D);
        List<CatalogLoader.CollectibleDef> filtered = getFilteredCollectibles(owned);
        // Sort owned items first while keeping catalog order inside each group
        filtered.sort(Comparator.comparingInt(c -> owned.contains(c.id) ? 0 : 1));

        int statusY = textCenterY(sy(583));
        ctx.drawTextWithShadow(textRenderer,
                Text.translatable("collectible.better_drehmal.progress", catOwnedCount, catTotalCount),
                sx(76), statusY, 0xFFF5E6C4);
        int colPct = catTotalCount == 0 ? 0 : (int) Math.round(catOwnedCount * 100.0 / catTotalCount);
        String pctStr = colPct + "%";
        ctx.drawTextWithShadow(textRenderer, pctStr, sx(884) - textRenderer.getWidth(pctStr), statusY, 0xFF8CE2F5);

        if (filtered.isEmpty()) {
            this.sbColMax = 0.0;
            List<OrderedText> lines = textRenderer.wrapLines(Text.translatable("collectible.better_drehmal.empty_category"), gridW - 20);
            int ty = gridBoxY + (gridBoxH - lines.size() * 10) / 2;
            for (OrderedText l : lines) {
                ctx.drawTextWithShadow(textRenderer, l, gridX + (gridW - textRenderer.getWidth(l)) / 2, ty, 0xFF8EA0B8);
                ty += 10;
            }
            return null;
        }

        int slotSize = 26;
        int gap = 5;
        int rowPitch = slotSize + gap;
        int sbW = 6;
        int innerGridW = gridW - sbW - 8;
        int innerGridH = Math.max(1, gridBoxH - 8);
        int cols = Math.max(1, (innerGridW + gap) / (slotSize + gap));
        int totalRows = (filtered.size() + cols - 1) / cols;
        double totalGridPx = totalRows > 0 ? (totalRows * rowPitch - gap) : 0.0;
        double maxColScrollPx = Math.max(0.0, totalGridPx - innerGridH);
        collectibleScrollTarget = Math.max(0.0, Math.min(collectibleScrollTarget, maxColScrollPx));
        collectibleScrollPx = Math.max(0.0, Math.min(collectibleScrollPx, maxColScrollPx));

        int gridContentW = cols * slotSize + (cols - 1) * gap;
        int gridStartX = gridX + 3 + (innerGridW - gridContentW) / 2;
        int gridStartY = gridBoxY + 4;

        int csbX = gridX + gridW - sbW - 3;
        int csbY = gridBoxY + 4;
        int csbH = gridBoxH - 8;
        this.sbColX = csbX; this.sbColY = csbY; this.sbColW = sbW; this.sbColH = csbH; this.sbColMax = maxColScrollPx;

        CatalogLoader.CollectibleDef hoveredItem = null;
        int firstRow = Math.max(0, (int) Math.floor(collectibleScrollPx / rowPitch));
        int lastRow = Math.min(totalRows - 1, (int) Math.ceil((collectibleScrollPx + innerGridH) / rowPitch));
        int colOff = (int) Math.round(collectibleScrollPx);

        ctx.enableScissor(gridX + 2, gridBoxY + 2, csbX - 2, gridBoxY + gridBoxH - 2);
        for (int rowIdx = firstRow; rowIdx <= lastRow; rowIdx++) {
            for (int c = 0; c < cols; c++) {
                int idx = rowIdx * cols + c;
                if (idx >= filtered.size()) break;
                CatalogLoader.CollectibleDef def = filtered.get(idx);
                int sx0 = gridStartX + c * (slotSize + gap);
                int sy0 = gridStartY + rowIdx * rowPitch - colOff;
                boolean isOwned = owned.contains(def.id);
                boolean hov = inBox(mouseX, mouseY, sx0, sy0, slotSize, slotSize)
                        && mouseY >= gridBoxY + 2 && mouseY <= gridBoxY + gridBoxH - 2;
                if (hov) hoveredItem = def;

                UiStyle.drawCollectibleSlot(ctx, sx0, sy0, slotSize, isOwned, hov);
                if (BetterDrehmalClient.isNavigatingTo(def.id)) {
                    ctx.drawBorder(sx0, sy0, slotSize, slotSize, 0xFF7BE8FF);
                }
                if (isOwned || (ClientConfig.get().revealLockedIcons && !"NONE".equals(ClientConfig.get().uncompletedSpoilerMode))) {
                    ctx.drawItem(resolveCollectibleIcon(def), sx0 + (slotSize - 16) / 2, sy0 + (slotSize - 16) / 2);
                } else {
                    ctx.drawCenteredTextWithShadow(textRenderer, "?", sx0 + slotSize / 2, textBoxCenterY(sy0, slotSize), 0xFF7B8CA8);
                }
            }
        }
        ctx.disableScissor();

        boolean csbHov = inBox(mouseX, mouseY, csbX, csbY, sbW, csbH);
        UiStyle.drawBronzeScrollbar(ctx, csbX, csbY, sbW, csbH, collectibleScrollPx, maxColScrollPx, innerGridH, totalGridPx, csbHov, dragScrollTarget == 3);

        if (hoveredItem != null) {
            boolean isOwned = owned.contains(hoveredItem.id);
            List<Text> tip = new ArrayList<>();
            String mode = ClientConfig.get().uncompletedSpoilerMode;
            if (isOwned) {
                tip.add(Text.literal("§6【" + resolveCollectibleName(hoveredItem).getString() + "】"));
                tip.add(Text.translatable("collectible.better_drehmal.status.collected"));
                if (hoveredItem.description != null && !hoveredItem.description.isBlank()) {
                    tip.add(Text.literal("§7" + hoveredItem.description));
                }
                if (ClientConfig.get().showFoundLocation && hoveredItem.locationName != null && !hoveredItem.locationName.isBlank()) {
                    if ("FOUND_ONLY".equals(ClientConfig.get().coordinateDisplayMode) && (hoveredItem.x != 0 || hoveredItem.z != 0)) {
                        tip.add(Text.translatable("library.better_drehmal.found_at_coords", hoveredItem.locationName, hoveredItem.x, hoveredItem.y, hoveredItem.z));
                    } else {
                        tip.add(Text.translatable("library.better_drehmal.found_at", hoveredItem.locationName));
                    }
                }
                if (hoveredItem.x != 0 || hoveredItem.y != 0 || hoveredItem.z != 0) {
                    boolean navOn = BetterDrehmalClient.isNavigatingTo(hoveredItem.id);
                    tip.add(Text.literal(navOn ? "§3✦ 粒子导航中（右键取消）" : "§3右键: 开启贴地粒子导航"));
                }
            } else if ("NONE".equals(mode)) {
                tip.add(Text.translatable("collectible.better_drehmal.locked_name"));
                tip.add(Text.translatable("collectible.better_drehmal.locked_desc"));
            } else {
                tip.add(Text.literal("§e【" + resolveCollectibleName(hoveredItem).getString() + "】"));
                tip.add(Text.translatable("collectible.better_drehmal.status.uncollected"));
                if (hoveredItem.locationName != null && !hoveredItem.locationName.isBlank()) {
                    tip.add(Text.literal("§b" + Text.translatable("collectible.better_drehmal.spoiler_location", hoveredItem.locationName).getString()));
                }
                if ("GUIDE".equals(mode)) {
                    if (hoveredItem.x != 0 || hoveredItem.y != 0 || hoveredItem.z != 0) {
                        tip.add(Text.literal("§b" + Text.translatable("collectible.better_drehmal.spoiler_coords",
                                hoveredItem.x, hoveredItem.y, hoveredItem.z).getString()));
                    } else {
                        tip.add(Text.literal("§7" + Text.translatable("collectible.better_drehmal.spoiler_coords_unknown").getString()));
                    }
                }
                if (hoveredItem.hint != null && !hoveredItem.hint.isBlank()) {
                    tip.add(Text.translatable("advancement.better_drehmal.label.hint", hoveredItem.hint));
                }
                if (hoveredItem.x != 0 || hoveredItem.y != 0 || hoveredItem.z != 0) {
                    boolean navOn = BetterDrehmalClient.isNavigatingTo(hoveredItem.id);
                    tip.add(Text.literal(navOn ? "§3✦ 粒子导航中（右键取消）" : "§3右键: 开启贴地粒子导航"));
                }
            }
            return tip;
        }
        return null;
    }

    private void drawCatCard(DrawContext ctx, int x, int y, int w, int h, String label, String countStr, boolean sel, int mx, int my) {
        boolean hov = inBox(mx, my, x, y, w, h);
        UiStyle.drawMiniButton(ctx, x, y, w, h, sel, hov, false);
        int textTopY = y + (h - 18) / 2;
        ctx.drawCenteredTextWithShadow(textRenderer, textRenderer.trimToWidth(label, w - 6), x + w / 2, textTopY, sel ? 0xFFFCE8A6 : 0xFFD8E0EC);
        ctx.drawCenteredTextWithShadow(textRenderer, countStr, x + w / 2, textTopY + 10, sel ? 0xFF8CE2F5 : 0xFF8A98AE);
    }

    private void drawSmallBtn(DrawContext ctx, int x, int y, int w, int h, String label, boolean active, int mx, int my, boolean danger) {
        boolean hov = inBox(mx, my, x, y, w, h);
        UiStyle.drawMiniButton(ctx, x, y, w, h, active, hov, danger);
        ctx.drawCenteredTextWithShadow(textRenderer, textRenderer.trimToWidth(label, w - 4), x + w / 2, textBoxCenterY(y, h), 0xFFF5F8FC);
    }

    // ============================================================
    // Mouse & Scroll Interaction
    // ============================================================
    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (closing) return false;
        if (super.mouseClicked(mouseX, mouseY, button)) return true;

        // Top-right rectangular "关闭 (Esc)" button
        if (inBox(mouseX, mouseY, sx(762), sy(24), sw(140), sh(48))) {
            close();
            return true;
        }

        // Integrated 4 tabs
        int tabW = sw(200);
        for (int i = 0; i < 4; i++) {
            int tx = sx(SHELL_TAB_XS[i]);
            if (inBox(mouseX, mouseY, tx, sy(98), tabW, sh(62))) {
                switchTab(i);
                return true;
            }
        }

        if (!BetterDrehmalClient.isServerHasMod()) {
            return false;
        }

        if (activeTab == TAB_OVERVIEW) {
            if (faithSubMenuOpen) {
                if (inBox(mouseX, mouseY, viewX + 8, viewY + 6, 54, 14)) {
                    closeOverviewSubMenu();
                    return true;
                }
                if (sbFaithMax > 0 && inBox(mouseX, mouseY, sbFaithX - 1, sbFaithY, sbFaithW + 2, sbFaithH)) {
                    dragScrollTarget = 4;
                    updateScrollFromMouseY(mouseY);
                    return true;
                }
                return false;
            }
            if (selectedRegionSubMenu != null) {
                if (inBox(mouseX, mouseY, viewX + 8, viewY + 6, 54, 14)) {
                    closeOverviewSubMenu();
                    return true;
                }
                if (sbTowerMax > 0 && inBox(mouseX, mouseY, sbTowerX - 1, sbTowerY, sbTowerW + 2, sbTowerH)) {
                    dragScrollTarget = 5;
                    updateScrollFromMouseY(mouseY);
                    return true;
                }
                if (button == 1) {
                    return handleRegionTowerRightClick(mouseX, mouseY);
                }
                return false;
            }

            // Click on any of the 4 Region Cards -> open Region Terminus Towers secondary menu
            int padX = viewX + 8;
            int padW = viewW - 16;
            int gridY = viewY + 5 + 66 + 5;
            int cardGap = 6;
            int cardW = (padW - cardGap) / 2;
            int cardH = Math.max(26, (viewY + viewH - 5 - gridY - cardGap) / 2);
            List<CatalogLoader.RegionDef> regions = ClientCodexCache.getRegions();
            for (int i = 0; i < Math.min(4, regions.size()); i++) {
                int cx = padX + (i % 2) * (cardW + cardGap);
                int cy = gridY + (i / 2) * (cardH + cardGap);
                if (inBox(mouseX, mouseY, cx, cy, cardW, cardH)) {
                    openRegionSubMenu(regions.get(i).id);
                    return true;
                }
            }

            int scanH = Math.max(12, sh(26));
            int scanY = sy(583) - scanH / 2;
            int scanX = sx(74), scanW = sw(184);
            if (inBox(mouseX, mouseY, scanX, scanY, scanW, scanH)) {
                ClientPlayNetworking.send(ModPackets.C2S_SCAN_INVENTORY, PacketByteBufs.empty());
                if (this.client != null && this.client.player != null) {
                    this.client.player.sendMessage(Text.translatable("overview.better_drehmal.scan_sent"), true);
                }
                return true;
            }
            int faithX = scanX + scanW + 6;
            int faithW = sw(136);
            if (inBox(mouseX, mouseY, faithX, scanY, faithW, scanH)) {
                openFaithSubMenu();
                return true;
            }
        } else if (activeTab == TAB_ADVANCEMENTS) {
            // Left-edge hanging bronze bookmarks click detection
            int bmH = getBookmarkHeight();
            int bmStartY = getBookmarkStartY(bmH);
            for (int i = 0; i < BRANCH_IDS.length; i++) {
                int bmY = bmStartY + i * (bmH + 3);
                if (inBox(mouseX, mouseY, winX - 24 + 2, bmY, 24, bmH)) {
                    starMap.setBranch(BRANCH_IDS[i]);
                    return true;
                }
            }

            if (inBox(mouseX, mouseY, viewX, viewY, viewW, viewH)) {
                if (button == 1) {
                    starMap.resetView();
                    return true;
                }
                draggingStarMap = true;
                return true;
            }
        } else if (activeTab == TAB_LIBRARY) {
            return handleLibraryClick(mouseX, mouseY);
        } else if (activeTab == TAB_COLLECTIBLES) {
            return handleCollectiblesClick(mouseX, mouseY, button);
        }
        return false;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY) {
        if (dragScrollTarget != 0) {
            updateScrollFromMouseY(mouseY);
            return true;
        }
        if (activeTab == TAB_ADVANCEMENTS && draggingStarMap) {
            starMap.pan(deltaX, deltaY);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, deltaX, deltaY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        draggingStarMap = false;
        dragScrollTarget = 0;
        return super.mouseReleased(mouseX, mouseY, button);
    }

    private void updateScrollFromMouseY(double mouseY) {
        if (dragScrollTarget == 1 && sbListMax > 0.5 && sbListH > 2) {
            double ratio = Math.max(0.0, Math.min(1.0, (mouseY - sbListY) / (double) sbListH));
            listScrollTarget = ratio * sbListMax;
            listScrollPx = listScrollTarget;
        } else if (dragScrollTarget == 2 && sbReaderMax > 0.5 && sbReaderH > 2) {
            double ratio = Math.max(0.0, Math.min(1.0, (mouseY - sbReaderY) / (double) sbReaderH));
            readerScrollTarget = ratio * sbReaderMax;
            readerScrollPx = readerScrollTarget;
        } else if (dragScrollTarget == 3 && sbColMax > 0.5 && sbColH > 2) {
            double ratio = Math.max(0.0, Math.min(1.0, (mouseY - sbColY) / (double) sbColH));
            collectibleScrollTarget = ratio * sbColMax;
            collectibleScrollPx = collectibleScrollTarget;
        } else if (dragScrollTarget == 4 && sbFaithMax > 0.5 && sbFaithH > 2) {
            double ratio = Math.max(0.0, Math.min(1.0, (mouseY - sbFaithY) / (double) sbFaithH));
            faithScrollTarget = ratio * sbFaithMax;
            faithScrollPx = faithScrollTarget;
        } else if (dragScrollTarget == 5 && sbTowerMax > 0.5 && sbTowerH > 2) {
            double ratio = Math.max(0.0, Math.min(1.0, (mouseY - sbTowerY) / (double) sbTowerH));
            towerScrollTarget = ratio * sbTowerMax;
            towerScrollPx = towerScrollTarget;
        } else if (dragScrollTarget == 6 && sbCatMax > 0.5 && sbCatH > 2) {
            double ratio = Math.max(0.0, Math.min(1.0, (mouseY - sbCatY) / (double) sbCatH));
            collectibleCatScrollTarget = ratio * sbCatMax;
            collectibleCatScrollPx = collectibleCatScrollTarget;
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double amount) {
        if (!BetterDrehmalClient.isServerHasMod()) {
            return super.mouseScrolled(mouseX, mouseY, amount);
        }
        double dir = -Math.signum(amount);
        if (activeTab == TAB_OVERVIEW && faithSubMenuOpen) {
            faithScrollTarget += dir * 32.0;
            return true;
        }
        if (activeTab == TAB_OVERVIEW && selectedRegionSubMenu != null) {
            towerScrollTarget += dir * 32.0;
            return true;
        }
        if (activeTab == TAB_ADVANCEMENTS) {
            starMap.adjustZoom(amount > 0 ? 0.14 : -0.14);
            return true;
        }
        if (activeTab == TAB_LIBRARY) {
            int listX = viewX + 4;
            int listW = Math.min(138, viewW / 3 + 8);
            if (mouseX >= listX && mouseX <= listX + listW) {
                listScrollTarget += dir * 28.0;
            } else {
                readerScrollTarget += dir * 28.0;
            }
            return true;
        }
        if (activeTab == TAB_COLLECTIBLES) {
            int sideX = viewX + 4;
            int sideW = 92;
            if (mouseX >= sideX && mouseX <= sideX + sideW) {
                collectibleCatScrollTarget += dir * 28.0;
            } else {
                collectibleScrollTarget += dir * 36.0;
            }
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, amount);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == 256 && activeTab == TAB_OVERVIEW && (faithSubMenuOpen || selectedRegionSubMenu != null)) {
            closeOverviewSubMenu();
            return true;
        }
        if (activeTab == TAB_LIBRARY) {
            // Ctrl+F opens and focuses the expandable search box
            if (keyCode == 70 && Screen.hasControlDown()) {
                searchExpanded = true;
                updateWidgetVisibility();
                if (searchBox != null) {
                    setFocused(searchBox);
                    searchBox.setFocused(true);
                }
                return true;
            }
            // Esc collapses the search bar first before closing the Codex screen
            if (keyCode == 256 && searchExpanded) {
                searchExpanded = false;
                updateWidgetVisibility();
                return true;
            }
        }
        if (activeTab == TAB_COLLECTIBLES) {
            if (keyCode == 70 && Screen.hasControlDown()) {
                collectibleSearchExpanded = true;
                updateWidgetVisibility();
                if (collectibleSearchBox != null) {
                    setFocused(collectibleSearchBox);
                    collectibleSearchBox.setFocused(true);
                }
                return true;
            }
            if (keyCode == 256 && collectibleSearchExpanded) {
                collectibleSearchExpanded = false;
                updateWidgetVisibility();
                return true;
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private boolean handleLibraryClick(double mx, double my) {
        int listX = viewX + 4;
        int listW = Math.min(138, viewW / 3 + 8);
        int listPanelW = listW - 4;
        int readerX = listX + listW + 4;
        int readerW = viewX + viewW - 4 - readerX;
        int contentBottom = viewY + viewH - 4;

        // Scrollbar clicks (catalog list & parchment reader)
        if (sbListMax > 0 && inBox(mx, my, sbListX - 1, sbListY, sbListW + 2, sbListH)) {
            dragScrollTarget = 1;
            updateScrollFromMouseY(my);
            return true;
        }
        if (sbReaderMax > 0 && inBox(mx, my, sbReaderX - 1, sbReaderY, sbReaderW + 2, sbReaderH)) {
            dragScrollTarget = 2;
            updateScrollFromMouseY(my);
            return true;
        }

        int row1Y = viewY + 4;
        int row1H = 14;
        int iconBtnW = 14;
        int iconBtnX = listX + listPanelW - iconBtnW;

        if (searchExpanded) {
            if (inBox(mx, my, iconBtnX, row1Y, iconBtnW, row1H)) {
                if (searchBox != null && !searchBox.getText().isBlank()) {
                    searchBox.setText("");
                }
                searchExpanded = false;
                updateWidgetVisibility();
                listScrollTarget = 0.0;
                listScrollPx = 0.0;
                return true;
            }
        } else {
            if (inBox(mx, my, iconBtnX, row1Y, iconBtnW, row1H)) {
                searchExpanded = true;
                updateWidgetVisibility();
                if (searchBox != null) {
                    setFocused(searchBox);
                    searchBox.setFocused(true);
                }
                return true;
            }
            String[] fltIds = {"ALL", "UNREAD", "HOLO", "FAVORITE"};
            int chipsAreaW = listPanelW - iconBtnW - 2;
            int fw = (chipsAreaW - 3) / 4;
            for (int i = 0; i < 4; i++) {
                int bx = listX + i * (fw + 1);
                int bw = (i == 3) ? (listX + chipsAreaW - bx) : fw;
                if (inBox(mx, my, bx, row1Y, bw, row1H)) {
                    filterMode = fltIds[i];
                    listScrollTarget = 0.0;
                    listScrollPx = 0.0;
                    return true;
                }
            }
        }

        int hrY = row1Y + row1H + 2;
        int hrLeftW = (int) Math.round(listPanelW * 0.56);
        int hrRightW = listPanelW - hrLeftW - 2;
        if (inBox(mx, my, listX, hrY, hrLeftW, 12)) {
            hideReadBooks = !hideReadBooks;
            listScrollTarget = 0.0;
            listScrollPx = 0.0;
            return true;
        }
        if (inBox(mx, my, listX + hrLeftW + 2, hrY, hrRightW, 12)) {
            filterMode = "HIDDEN".equals(filterMode) ? "ALL" : "HIDDEN";
            listScrollTarget = 0.0;
            listScrollPx = 0.0;
            return true;
        }

        int boxY = hrY + 14;
        int boxH = contentBottom - boxY;
        int rowW = listPanelW - 6 - 6;
        if (inBox(mx, my, listX + 2, boxY + 2, rowW, boxH - 4)) {
            List<LibraryRow> rows = buildLibraryRows();
            int idx = (int) Math.floor((my - (boxY + 2) + listScrollPx) / 16.0);
            if (idx >= 0 && idx < rows.size()) {
                LibraryRow row = rows.get(idx);
                if (row.isFolder) {
                    if (collapsedFolders.contains(row.folderName)) {
                        collapsedFolders.remove(row.folderName);
                    } else {
                        collapsedFolders.add(row.folderName);
                    }
                    return true;
                } else if (row.entry != null) {
                    selectedEntryId = row.entry.id;
                    confirmDeleteId = null;
                    readerScrollTarget = 0.0;
                    readerScrollPx = 0.0;
                    readerPage = 0;
                    return true;
                }
            }
        }

        PlayerCodexData.EntrySummary sel = findSelectedEntry();
        if (sel != null) {
            int tx = readerX + 10;
            int abY = viewY + 19;
            int availBtnW = readerW - 18;
            int bw = (availBtnW - 4) / 5;
            int lastBtnX = tx + (bw + 1) * 4;
            int lastBtnW = (tx + availBtnW) - lastBtnX;

            if (inBox(mx, my, tx, abY, bw, 13)) { continuousMode = true; readerScrollTarget = 0.0; readerScrollPx = 0.0; return true; }
            if (inBox(mx, my, tx + (bw + 1), abY, bw, 13)) { continuousMode = false; readerScrollTarget = 0.0; readerScrollPx = 0.0; return true; }
            if (inBox(mx, my, tx + (bw + 1) * 2, abY, bw, 13)) { sendFlag(sel.id, "favorite", !sel.favorite); return true; }
            if (inBox(mx, my, tx + (bw + 1) * 3, abY, bw, 13)) { sendFlag(sel.id, "hidden", !sel.hidden); return true; }
            if (inBox(mx, my, lastBtnX, abY, lastBtnW, 13)) {
                if (sel.id.equals(confirmDeleteId)) {
                    PacketByteBuf buf = PacketByteBufs.create();
                    buf.writeString(sel.id, 128);
                    ClientPlayNetworking.send(ModPackets.C2S_DELETE_ENTRY, buf);
                    confirmDeleteId = null;
                    selectedEntryId = null;
                } else {
                    confirmDeleteId = sel.id;
                }
                return true;
            }

            int bodyBottom = contentBottom - 16;
            if (!continuousMode) {
                List<String> pages = ClientCodexCache.getBody(sel.id);
                if (pages != null && pages.size() > 1) {
                    if (inBox(mx, my, tx, bodyBottom + 2, 16, 12)) { readerPage = Math.max(0, readerPage - 1); readerScrollTarget = 0.0; readerScrollPx = 0.0; return true; }
                    if (inBox(mx, my, tx + 19, bodyBottom + 2, 16, 12)) { readerPage = Math.min(pages.size() - 1, readerPage + 1); readerScrollTarget = 0.0; readerScrollPx = 0.0; return true; }
                }
            }
            if (inBox(mx, my, readerX + readerW - 54, bodyBottom + 2, 46, 12)) {
                sendFlag(sel.id, "read", !sel.read);
                return true;
            }
        }
        return false;
    }

    private boolean handleRegionTowerRightClick(double mx, double my) {
        if (selectedRegionSubMenu == null) return false;
        PlayerCodexData.ClientSummaryPayload data = ClientCodexCache.getSummary();
        Set<String> unlockedSet = data.unlockedTowers == null ? Set.of() : data.unlockedTowers;
        List<TowerCatalog.TowerDef> towers = TowerCatalog.getByRegion(selectedRegionSubMenu);

        int padX = viewX + 8;
        int listTop = viewY + 6 + 14 + 6;
        int listH = (viewY + viewH - 5) - listTop;
        int sbW = 6;
        int sbX = viewX + viewW - 8 - sbW;
        int gridW = (sbX - 4) - padX;
        if (!inBox(mx, my, padX, listTop, gridW, listH)) return false;

        int cols = 2;
        int gapX = 5;
        int gapY = 4;
        int cardW = (gridW - gapX) / cols;
        int cardH = 24;
        int rowPitch = cardH + gapY;

        double relY = my - listTop + towerScrollPx;
        int rowIdx = (int) Math.floor(relY / rowPitch);
        if (rowIdx < 0 || (relY - rowIdx * rowPitch) > cardH) return false;

        double relX = mx - padX;
        int colIdx = (int) Math.floor(relX / (cardW + gapX));
        if (colIdx < 0 || colIdx >= cols || (relX - colIdx * (cardW + gapX)) > cardW) return false;

        int idx = rowIdx * cols + colIdx;
        if (idx < 0 || idx >= towers.size()) return false;

        TowerCatalog.TowerDef tower = towers.get(idx);
        boolean unlocked = unlockedSet.contains(tower.id());
        if (!unlocked && "NONE".equals(ClientConfig.get().uncompletedSpoilerMode)) {
            if (this.client != null && this.client.player != null) {
                this.client.player.sendMessage(Text.literal("§7防剧透模式已开启：解锁该传送塔或开启剧透提示后可导航"), true);
            }
            return true;
        }
        boolean enabled = BetterDrehmalClient.toggleNavigationTarget(
                "tower:" + tower.id(), tower.nameZh(), "minecraft:overworld", tower.x(), tower.y(), tower.z()
        );
        playUiChime(0.30f, enabled ? 1.38f : 0.90f);
        if (this.client != null && this.client.player != null) {
            this.client.player.sendMessage(Text.literal(enabled
                    ? ("§b✦ 已开启粒子导航: §f" + tower.nameZh())
                    : ("§7已取消粒子导航: " + tower.nameZh())), true);
        }
        return true;
    }

    private boolean handleCollectiblesClick(double mx, double my, int button) {
        int sideX = viewX + 4;
        int sideW = 92;
        int gridX = sideX + sideW + 5;
        int gridW = viewX + viewW - 4 - gridX;
        int topY = viewY + 4;
        int panelH = viewH - 8;

        // Right-click on a collectible slot -> toggle terrain-hugging particle navigation
        if (button == 1) {
            int gridBoxY = topY + 14 + 3;
            int gridBoxH = (topY + panelH) - gridBoxY;
            int sbW = 6;
            int csbX = gridX + gridW - sbW - 3;
            if (!inBox(mx, my, gridX + 2, gridBoxY + 2, (csbX - 2) - (gridX + 2), gridBoxH - 4)) {
                return false;
            }
            Set<String> owned = ClientCodexCache.getSummary().collectedCollectibles;
            List<CatalogLoader.CollectibleDef> filtered = getFilteredCollectibles(owned);
            filtered.sort(Comparator.comparingInt(c -> owned.contains(c.id) ? 0 : 1));
            if (filtered.isEmpty()) return false;

            int slotSize = 26;
            int gap = 5;
            int rowPitch = slotSize + gap;
            int innerGridW = gridW - sbW - 8;
            int cols = Math.max(1, (innerGridW + gap) / (slotSize + gap));
            int gridContentW = cols * slotSize + (cols - 1) * gap;
            int gridStartX = gridX + 3 + (innerGridW - gridContentW) / 2;
            int gridStartY = gridBoxY + 4;

            double relX = mx - gridStartX;
            double relY = my - gridStartY + collectibleScrollPx;
            int colIdx = (int) Math.floor(relX / (slotSize + gap));
            int rowIdx = (int) Math.floor(relY / rowPitch);
            if (colIdx < 0 || colIdx >= cols || rowIdx < 0) return false;
            if ((relX - colIdx * (slotSize + gap)) > slotSize || (relY - rowIdx * rowPitch) > slotSize) return false;

            int idx = rowIdx * cols + colIdx;
            if (idx < 0 || idx >= filtered.size()) return false;

            CatalogLoader.CollectibleDef def = filtered.get(idx);
            boolean isOwned = owned.contains(def.id);
            if (!isOwned && "NONE".equals(ClientConfig.get().uncompletedSpoilerMode)) {
                if (this.client != null && this.client.player != null) {
                    this.client.player.sendMessage(Text.literal("§7防剧透模式已开启：未收集物品不可直接导航"), true);
                }
                return true;
            }
            if (def.x == 0 && def.y == 0 && def.z == 0) {
                if (this.client != null && this.client.player != null) {
                    this.client.player.sendMessage(Text.literal("§7该物品暂无固定坐标，无法开启粒子导航"), true);
                }
                return true;
            }
            String displayName = resolveCollectibleName(def).getString();
            boolean enabled = BetterDrehmalClient.toggleNavigationTarget(def.id, displayName, def.dimension, def.x, def.y, def.z);
            playUiChime(0.30f, enabled ? 1.38f : 0.90f);
            if (this.client != null && this.client.player != null) {
                this.client.player.sendMessage(Text.literal(enabled
                        ? ("§b✦ 已开启贴地粒子导航: §f" + displayName)
                        : ("§7已取消粒子导航: " + displayName)), true);
            }
            return true;
        }

        if (sbColMax > 0.5 && inBox(mx, my, sbColX - 1, sbColY, sbColW + 2, sbColH)) {
            dragScrollTarget = 3;
            updateScrollFromMouseY(my);
            return true;
        }
        if (sbCatMax > 0.5 && inBox(mx, my, sbCatX - 1, sbCatY, sbCatW + 2, sbCatH)) {
            dragScrollTarget = 6;
            updateScrollFromMouseY(my);
            return true;
        }

        // Top status filter toolbar + magnifier search
        int barY = topY;
        int barH = 14;
        int magW = 14;
        int magX = gridX + gridW - magW;
        if (collectibleSearchExpanded) {
            if (inBox(mx, my, magX, barY, magW, barH)) {
                if (collectibleSearchBox != null && !collectibleSearchBox.getText().isBlank()) {
                    collectibleSearchBox.setText("");
                }
                collectibleSearchExpanded = false;
                updateWidgetVisibility();
                collectibleScrollTarget = 0.0;
                collectibleScrollPx = 0.0;
                return true;
            }
        } else {
            if (inBox(mx, my, magX, barY, magW, barH)) {
                collectibleSearchExpanded = true;
                updateWidgetVisibility();
                if (collectibleSearchBox != null) {
                    setFocused(collectibleSearchBox);
                    collectibleSearchBox.setFocused(true);
                }
                return true;
            }
            int chipsAreaW = gridW - magW - 2;
            int chipW = (chipsAreaW - 4) / 3;
            String[] stIds = {"ALL", "FOUND", "UNFOUND"};
            for (int i = 0; i < 3; i++) {
                int bx = gridX + i * (chipW + 2);
                int bw = (i == 2) ? (gridX + chipsAreaW - bx) : chipW;
                if (inBox(mx, my, bx, barY, bw, barH)) {
                    collectibleStatusFilter = stIds[i];
                    collectibleScrollTarget = 0.0;
                    collectibleScrollPx = 0.0;
                    return true;
                }
            }
        }

        List<CatalogLoader.CollectibleCategory> cats = ClientCodexCache.getCollectibleCategories();
        int totalCards = cats.size() + 1;
        int catGap = 3;
        int catH = 23;
        int catPitch = catH + catGap;
        int catSbW = sbCatMax > 0.5 ? 5 : 0;
        int cardW = sideW - 8 - (catSbW > 0 ? (catSbW + 2) : 0);

        if (inBox(mx, my, sideX + 4, topY + 4, cardW, panelH - 8)) {
            double relY = my - (topY + 4) + collectibleCatScrollPx;
            int cardIdx = (int) Math.floor(relY / catPitch);
            double inCardY = relY - cardIdx * catPitch;
            if (cardIdx >= 0 && cardIdx < totalCards && inCardY <= catH) {
                selectedCollectibleCategory = (cardIdx == 0) ? "ALL" : cats.get(cardIdx - 1).id;
                collectibleScrollTarget = 0.0;
                collectibleScrollPx = 0.0;
                return true;
            }
        }
        return false;
    }

    private void sendFlag(String entryId, String flag, boolean val) {
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeString(entryId, 128);
        buf.writeString(flag, 32);
        buf.writeBoolean(val);
        ClientPlayNetworking.send(ModPackets.C2S_TOGGLE_ENTRY_FLAG, buf);
    }

    private String resolveFolderName(PlayerCodexData.EntrySummary e) {
        if (e.storyline != null && !e.storyline.isBlank()) {
            return e.storyline.trim();
        }
        return "HOLOTEXT".equals(e.entryType) ? "全息档案" : "未分类";
    }

    private List<LibraryRow> buildLibraryRows() {
        List<PlayerCodexData.EntrySummary> filtered = getFilteredEntries();
        if (filtered.isEmpty()) return List.of();

        Map<String, List<PlayerCodexData.EntrySummary>> groups = new LinkedHashMap<>();
        for (PlayerCodexData.EntrySummary e : filtered) {
            groups.computeIfAbsent(resolveFolderName(e), k -> new ArrayList<>()).add(e);
        }

        List<String> orderedKeys = new ArrayList<>(groups.keySet());
        orderedKeys.sort((a, b) -> {
            int ia = FOLDER_ORDER.indexOf(a);
            int ib = FOLDER_ORDER.indexOf(b);
            if (ia >= 0 && ib >= 0) return Integer.compare(ia, ib);
            if (ia >= 0) return -1;
            if (ib >= 0) return 1;
            return a.compareTo(b);
        });

        // Default initial folder state: keep the first folder expanded, collapse others so 400+ books stay tidy
        if (!foldersInitialized && orderedKeys.size() > 1) {
            for (int i = 1; i < orderedKeys.size(); i++) {
                collapsedFolders.add(orderedKeys.get(i));
            }
            foldersInitialized = true;
        }

        boolean searching = searchBox != null && !searchBox.getText().isBlank();
        List<LibraryRow> rows = new ArrayList<>();
        for (String folder : orderedKeys) {
            List<PlayerCodexData.EntrySummary> items = groups.get(folder);
            int unread = 0;
            for (PlayerCodexData.EntrySummary e : items) {
                if (!e.read) unread++;
            }
            boolean expanded = searching || !collapsedFolders.contains(folder);
            rows.add(LibraryRow.folder(folder, items.size(), unread, expanded));
            if (expanded) {
                for (PlayerCodexData.EntrySummary e : items) {
                    rows.add(LibraryRow.entry(e));
                }
            }
        }
        return rows;
    }

    private List<PlayerCodexData.EntrySummary> getFilteredEntries() {
        String q = (searchBox == null ? "" : searchBox.getText()).trim().toLowerCase(Locale.ROOT);
        List<PlayerCodexData.EntrySummary> out = new ArrayList<>();
        for (PlayerCodexData.EntrySummary e : ClientCodexCache.getSummary().entries) {
            if ("HIDDEN".equals(filterMode)) {
                if (!e.hidden) continue;
            } else {
                if (e.hidden) continue;
                if ("UNREAD".equals(filterMode) && e.read) continue;
                if ("HOLO".equals(filterMode) && !"HOLOTEXT".equals(e.entryType)) continue;
                if ("FAVORITE".equals(filterMode) && !e.favorite) continue;
            }
            if (hideReadBooks && e.read && !"HIDDEN".equals(filterMode)) continue;
            if (!q.isEmpty()) {
                String hay = ((e.title == null ? "" : e.title) + " "
                        + (e.locationName == null ? "" : e.locationName) + " "
                        + (e.storyline == null ? "" : e.storyline)).toLowerCase(Locale.ROOT);
                if (!hay.contains(q)) continue;
            }
            out.add(e);
        }
        out.sort(Comparator.comparing(e -> (e.title == null ? "" : e.title)));
        return out;
    }

    private PlayerCodexData.EntrySummary findSelectedEntry() {
        List<PlayerCodexData.EntrySummary> filtered = getFilteredEntries();
        if (selectedEntryId != null) {
            for (PlayerCodexData.EntrySummary e : filtered) {
                if (selectedEntryId.equals(e.id)) return e;
            }
        }
        for (LibraryRow row : buildLibraryRows()) {
            if (!row.isFolder && row.entry != null) {
                selectedEntryId = row.entry.id;
                return row.entry;
            }
        }
        if (!filtered.isEmpty()) {
            selectedEntryId = filtered.get(0).id;
            return filtered.get(0);
        }
        selectedEntryId = null;
        return null;
    }

    private List<CatalogLoader.CollectibleDef> getFilteredCollectibles(Set<String> owned) {
        String q = (collectibleSearchBox == null ? "" : collectibleSearchBox.getText()).trim().toLowerCase(Locale.ROOT);
        boolean spoilerAllowed = !"NONE".equals(ClientConfig.get().uncompletedSpoilerMode);
        List<CatalogLoader.CollectibleDef> out = new ArrayList<>();
        for (CatalogLoader.CollectibleDef c : ClientCodexCache.getCollectibles()) {
            if (!"ALL".equals(selectedCollectibleCategory) && !selectedCollectibleCategory.equals(c.categoryId)) {
                continue;
            }
            boolean isOwned = owned != null && owned.contains(c.id);
            if ("FOUND".equals(collectibleStatusFilter) && !isOwned) continue;
            if ("UNFOUND".equals(collectibleStatusFilter) && isOwned) continue;
            if (!q.isEmpty()) {
                if (!isOwned && !spoilerAllowed) continue;
                String hay = (resolveCollectibleName(c).getString() + " "
                        + (c.locationName == null ? "" : c.locationName) + " "
                        + (c.hint == null ? "" : c.hint) + " "
                        + (c.description == null ? "" : c.description)).toLowerCase(Locale.ROOT);
                if (!hay.contains(q)) continue;
            }
            out.add(c);
        }
        return out;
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
                Identifier id = Identifier.tryParse(def.matchItemId);
                if (id != null && Registries.ITEM.containsId(id)) item = Registries.ITEM.get(id);
            } else if ("cat_maps".equals(def.categoryId)) {
                item = Items.FILLED_MAP;
            } else if ("relics".equals(def.categoryId)) {
                item = Items.TOTEM_OF_UNDYING;
            }
            ItemStack st = new ItemStack(item);
            if (def.matchCustomModelData > 0) {
                st.getOrCreateNbt().putInt("CustomModelData", def.matchCustomModelData);
            }
            return st;
        });
    }

    private Text resolveCollectibleName(CatalogLoader.CollectibleDef def) {
        if (def.nameKey != null && !def.nameKey.isBlank()) {
            return Text.translatable(def.nameKey);
        }
        return Text.literal(def.name == null || def.name.isBlank() ? def.id : def.name);
    }

    private boolean inBox(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }

    @Override
    public boolean shouldPause() {
        return false;
    }
}
