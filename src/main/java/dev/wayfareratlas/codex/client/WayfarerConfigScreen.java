package dev.wayfareratlas.codex.client;

import dev.wayfareratlas.WayfarerAtlasClientMod;
import dev.wayfareratlas.api.MapBackend;
import dev.wayfareratlas.api.MapBackendRegistry;
import dev.wayfareratlas.config.CinematicThemeConfig;
import dev.wayfareratlas.config.MapThemeStyle;
import dev.wayfareratlas.config.WayfarerClientConfig;
import dev.wayfareratlas.config.WayfarerServerConfig;
import dev.wayfareratlas.legend.LegendLayersScreen;
import dev.wayfareratlas.legend.MapLayerConfig;
import dev.wayfareratlas.net.ServerRegionManager;
import dev.wayfareratlas.net.WayfarerPackets;
import dev.wayfareratlas.pins.ExternalIconLoader;
import dev.wayfareratlas.pins.JsonPinRegistry;
import dev.wayfareratlas.region.ExploredChunkStore;
import dev.wayfareratlas.region.RegionGridIndex;
import dev.wayfareratlas.region.RegionRegistry;
import dev.wayfareratlas.region.RegionUnlockApi;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.level.storage.LevelResource;

/**
 * Clean Jade-inspired single-column scrollable configuration screen with:
 * <ul>
 *   <li>Compact category tabs across the top with active underline indicator.</li>
 *   <li>Short left-aligned labels + rich hover tooltips (zero oversized text buttons).</li>
 *   <li>Graphical Toggle Switches, interactive Sliders, compact Cycle Pills, and Action Pills.</li>
 *   <li>Dedicated One-Click Batch LOD Prebake controls with live progress bar, speed &amp; ETA.</li>
 * </ul>
 */
public class WayfarerConfigScreen extends Screen {
    public static final int TAB_EXPLORE = 0;
    public static final int TAB_UI = 1;
    public static final int TAB_DEV = 2;

    private static final int SUB_NONE = 0;
    private static final int SUB_BUTTONS = 1;
    private static final int SUB_VRAM = 2;

    private static final String[] TAB_LABELS = {
        "探索与玩法",
        "界面与显示",
        "开发调试"
    };

    private static final int HEADER_H = 30;
    private static final int FOOTER_H = 32;
    private static final int SIDEBAR_W = 84;
    private static final int SIDEBAR_TAB_H = 24;

    private final Screen parent;
    private int activeTab;
    private int subPage = SUB_NONE;

    // Server config working copies
    private boolean srvCodex;
    private boolean srvRadar;
    private boolean srvReroll;
    private boolean canEditServer;

    // Dev & HD-pin tab state
    private int selectedRegionIdx = 0;
    private int selectedHdRegionIdx = 0;
    private int packExportMinLod = 3; // 3 = 仅LOD3, 2 = LOD2~3, 1 = LOD1~3
    private boolean packSingleRegionOnly = false;
    private boolean confirmSoftReset = false;
    private String statusBanner = "";

    // Scrollable list state
    private final List<Row> rows = new ArrayList<>();
    private double scrollY = 0.0;
    private int totalContentH = 0;
    private SliderRow draggingSlider = null;

    // Cross-tab live search
    private EditBox searchBox;
    private String searchQuery = "";

    // Cached layout geometry
    private int frameX, frameW;
    private int sidebarX, sidebarY;
    private int listX, listY, listW, listH;

    public WayfarerConfigScreen(Screen parent) {
        this(parent, TAB_EXPLORE);
    }

    public WayfarerConfigScreen(Screen parent, int initialTab) {
        super(Component.translatable("config.wayfarer_atlas.title"));
        this.parent = parent;
        this.activeTab = Mth.clamp(initialTab, 0, TAB_LABELS.length - 1);

        if (WayfarerAtlasClientMod.isInWorld() && WayfarerAtlasClientMod.isServerHasMod()) {
            this.srvCodex = WayfarerAtlasClientMod.isServerCodexEnabled();
            this.srvRadar = WayfarerAtlasClientMod.isServerLoreRadarEnabled();
            this.srvReroll = WayfarerAtlasClientMod.isServerTradeRerollEnabled();
            this.canEditServer = WayfarerAtlasClientMod.canEditServerConfig();
        } else {
            WayfarerServerConfig sc = WayfarerServerConfig.get();
            this.srvCodex = sc.codex.enabled;
            this.srvRadar = sc.loreRadar.enabled;
            this.srvReroll = sc.villagerReroll.enabled;
            this.canEditServer = !WayfarerAtlasClientMod.isInWorld();
        }
    }

    @Override
    protected void init() {
        this.clearWidgets();

        this.frameW = Math.min(440, this.width - 20);
        this.frameX = (this.width - this.frameW) / 2;
        this.sidebarX = this.frameX;
        this.sidebarY = HEADER_H + 4;
        this.listX = this.frameX + SIDEBAR_W + 6;
        this.listY = HEADER_H + 4;
        this.listW = this.frameW - SIDEBAR_W - 6;
        this.listH = Math.max(80, this.height - HEADER_H - FOOTER_H - 8);

        // Compact search box + Reset button on the right side of the slim top header bar
        int barY = 7;
        int resetW = 42;
        int searchW = Math.min(130, Math.max(80, this.listW / 2));
        int resetX = this.frameX + this.frameW - resetW;
        int searchX = resetX - searchW - 4;

        this.searchBox = new EditBox(this.font, searchX, barY, searchW, 16, Component.literal("搜索"));
        this.searchBox.setHint(Component.literal("搜索配置…").withStyle(ChatFormatting.DARK_GRAY));
        this.searchBox.setMaxLength(28);
        this.searchBox.setValue(this.searchQuery);
        this.searchBox.setResponder(q -> {
            this.searchQuery = q == null ? "" : q.trim();
            this.scrollY = 0.0;
            this.rebuildRows();
        });
        this.addRenderableWidget(this.searchBox);

        this.addRenderableWidget(Button.builder(
            Component.literal("重置"),
            b -> {
                WayfarerClientConfig.get().resetTabDefaults(this.activeTab);
                MapBackendRegistry.active().applyCacheSettingsNow();
                this.statusBanner = "已将「" + TAB_LABELS[this.activeTab] + "」恢复默认";
                this.rebuildRows();
            }
        ).bounds(resetX, barY, resetW, 16).build());

        this.rebuildRows();

        int footY = this.height - 25;
        this.addRenderableWidget(Button.builder(
            Component.translatable("config.wayfarer_atlas.save"),
            b -> this.saveAndClose()
        ).bounds(this.width / 2 - 96, footY, 92, 20).build());

        this.addRenderableWidget(Button.builder(
            Component.translatable("config.wayfarer_atlas.cancel"),
            b -> this.onClose()
        ).bounds(this.width / 2 + 4, footY, 92, 20).build());
    }

    private void rebuildRows() {
        this.rows.clear();
        if (this.searchQuery != null && !this.searchQuery.isEmpty()) {
            String q = this.searchQuery.toLowerCase(java.util.Locale.ROOT);
            List<Row> all = new ArrayList<>();
            this.collectTabRows(TAB_EXPLORE, all);
            this.collectTabRows(TAB_UI, all);
            this.collectTabRows(TAB_DEV, all);
            this.collectSubRows(SUB_BUTTONS, all);
            this.collectSubRows(SUB_VRAM, all);
            this.rows.add(new HeaderRow("搜索结果: \"" + this.searchQuery + "\""));
            int matched = 0;
            for (Row r : all) {
                if (r instanceof HeaderRow || r instanceof InfoBannerRow) continue;
                String title = r.titleForTip() == null ? "" : r.titleForTip().toLowerCase(java.util.Locale.ROOT);
                String tip = r.tooltip() == null ? "" : r.tooltip().toLowerCase(java.util.Locale.ROOT);
                if (title.contains(q) || tip.contains(q)) {
                    this.rows.add(r);
                    matched++;
                }
            }
            if (matched == 0) {
                this.rows.add(new InfoBannerRow(() -> "未找到匹配 \"" + this.searchQuery + "\" 的配置项"));
            }
        } else if (this.subPage == SUB_BUTTONS) {
            this.buildButtonLayoutSubRows();
        } else if (this.subPage == SUB_VRAM) {
            this.buildVramSubRows();
        } else {
            this.collectTabRows(this.activeTab, this.rows);
        }
        int h = 4;
        for (Row r : this.rows) {
            h += r.height();
        }
        this.totalContentH = h + 6;
        this.clampScroll();
    }

    private void collectSubRows(int sub, List<Row> out) {
        List<Row> backup = new ArrayList<>(this.rows);
        this.rows.clear();
        if (sub == SUB_BUTTONS) {
            this.buildButtonLayoutSubRows();
        } else if (sub == SUB_VRAM) {
            this.buildVramSubRows();
        }
        out.addAll(this.rows);
        this.rows.clear();
        this.rows.addAll(backup);
    }

    private void collectTabRows(int tab, List<Row> out) {
        if (out == this.rows) {
            this.buildRowsForTab(tab);
            return;
        }
        List<Row> backup = new ArrayList<>(this.rows);
        this.rows.clear();
        this.buildRowsForTab(tab);
        out.addAll(this.rows);
        this.rows.clear();
        this.rows.addAll(backup);
    }

    private void buildRowsForTab(int tab) {
        switch (tab) {
            case TAB_EXPLORE -> buildExploreRows();
            case TAB_UI -> buildUiRows();
            case TAB_DEV -> buildDevRows();
            default -> buildExploreRows();
        }
    }

    private void clampScroll() {
        int maxScroll = Math.max(0, this.totalContentH - this.listH);
        this.scrollY = Mth.clamp(this.scrollY, 0.0, maxScroll);
    }

    // ==================== Tab 0: Explore & Gameplay ====================

    private void buildExploreRows() {
        WayfarerClientConfig cfg = WayfarerClientConfig.get();

        this.rows.add(new InfoBannerRow(() -> {
            Path wd = resolveCurrentWorldDir();
            List<String> packs = dev.wayfareratlas.util.MapPackLoader.discoverZipPackNames(wd);
            int regCount = currentDimensionRegions().size();
            String packLods = MapBackendRegistry.active().availablePackLodsSummary();
            if (packs.isEmpty()) {
                return "区域 " + regCount + " 个 · 底图包: " + packLods;
            }
            return "地图包(" + packs.size() + ") · 区域 " + regCount + " 个 · " + packLods;
        }));

        this.rows.add(new HeaderRow("探索规则"));
        this.rows.add(new ToggleRow(
            "探索距离限制",
            "开启后仅点亮玩家周围指定半径内的区块，未走过区域保持迷雾。",
            () -> cfg.enabled,
            v -> { cfg.enabled = v; WayfarerClientConfig.save(); }
        ));
        this.rows.add(new SliderRow(
            "探索半径",
            "玩家实时点亮地图的半径（单位：区块，1 区块 = 16 格）。",
            WayfarerClientConfig.MIN_RADIUS_CHUNKS,
            WayfarerClientConfig.MAX_RADIUS_CHUNKS,
            1,
            () -> cfg.radiusChunks,
            v -> { cfg.radiusChunks = v; WayfarerClientConfig.save(); },
            v -> v + " 区块 (" + (v * 16) + "格)"
        ));
        this.rows.add(new CycleRow(
            "探索形状",
            "选择探索点亮区域为自然圆形或传统方形。",
            () -> cfg.circular ? "圆形" : "方形",
            () -> { cfg.circular = !cfg.circular; WayfarerClientConfig.save(); },
            () -> { cfg.circular = !cfg.circular; WayfarerClientConfig.save(); }
        ));
        this.rows.add(new ToggleRow(
            "已探索区刷新",
            "允许已探索过的区块在地形改动后随玩家经过自动刷新地图画面。",
            () -> cfg.allowExploredUpdates,
            v -> { cfg.allowExploredUpdates = v; WayfarerClientConfig.save(); }
        ));

        this.rows.add(new HeaderRow("区域与地图包底图"));
        this.rows.add(new ToggleRow(
            "区域解锁系统",
            "启用基于多边形的区域迷雾与开塔解锁点亮机制。",
            () -> cfg.regionSystemEnabled,
            v -> { cfg.regionSystemEnabled = v; WayfarerClientConfig.save(); }
        ));
        this.rows.add(new ToggleRow(
            "边界柔雾羽化",
            "解锁区域时向外延拓 32 格做平滑柔雾羽化，消除 16 格锯齿；相邻解锁区无缝融合。",
            () -> cfg.smoothRegionBorderMask,
            v -> { cfg.smoothRegionBorderMask = v; WayfarerClientConfig.save(); }
        ));
        this.rows.add(new CycleRow(
            "底图精度 (地图包)",
            "选择开塔解锁后从地图包读取的静态底图层级。已解锁区域跑图时自动截止于底图层下方（如选 LOD 3 则实时渲染 LOD 0~2），绝不重复覆盖。",
            () -> switch (cfg.packBaseMapLod) {
                case 1 -> "LOD 1 (超清 · 实时仅LOD0)";
                case 2 -> "LOD 2 (高清 · 实时LOD0~1)";
                default -> "LOD 3 (轻量 · 实时LOD0~2)";
            },
            () -> {
                cfg.packBaseMapLod = cfg.packBaseMapLod >= 3 ? 1 : cfg.packBaseMapLod + 1;
                WayfarerClientConfig.save();
                MapBackendRegistry.active().applyCacheSettingsNow();
            },
            () -> {
                cfg.packBaseMapLod = cfg.packBaseMapLod <= 1 ? 3 : cfg.packBaseMapLod - 1;
                WayfarerClientConfig.save();
                MapBackendRegistry.active().applyCacheSettingsNow();
            }
        ));
        this.rows.add(new ActionRow(
            "重载全部配置包",
            "热重载全部地图包（区域、预烘底图、行记目录、拦截器、图例标点、图标与演出主题）并刷新地图缓存。",
            "立即重载",
            0x3A6E9E,
            () -> {
                Path worldDir = resolveCurrentWorldDir();
                RegionRegistry.reload(worldDir);
                dev.wayfareratlas.codex.CatalogLoader.loadAll(worldDir);
                JsonPinRegistry.reload(worldDir);
                ExternalIconLoader.reload(worldDir);
                CinematicThemeConfig.reload(worldDir);
                MapBackendRegistry.active().applyCacheSettingsNow();
                int count = currentDimensionRegions().size();
                this.statusBanner = "热重载完成！已加载 " + count + " 个区域 · " + MapBackendRegistry.active().availablePackLodsSummary();
                this.rebuildRows();
            }
        ));

        this.rows.add(new HeaderRow(this.canEditServer ? "服务端模块（可编辑）" : "服务端模块（仅查看 / 需 OP）"));
        this.rows.add(new ToggleRow(
            "全息行记收集系统",
            "服务端总开关：控制全服是否启用全息行记终端进度追踪与奖励。",
            () -> this.srvCodex,
            v -> this.srvCodex = v,
            () -> this.canEditServer
        ));
        this.rows.add(new ToggleRow(
            "文献感知雷达",
            "服务端总开关：控制玩家靠近未收集文献/全息文本时的感应提示。",
            () -> this.srvRadar,
            v -> this.srvRadar = v,
            () -> this.canEditServer
        ));
        this.rows.add(new ToggleRow(
            "村民刷新面板",
            "服务端总开关：控制交易界面内的村民交易快捷刷新面板。",
            () -> this.srvReroll,
            v -> this.srvReroll = v,
            () -> this.canEditServer
        ));
    }

    // ==================== Tab 1: UI & Visuals ====================

    private void buildUiRows() {
        WayfarerClientConfig cfg = WayfarerClientConfig.get();

        this.rows.add(new HeaderRow("视觉风格主题"));
        this.rows.add(new CycleRow(
            "地图与界面主题",
            "统一联动切换大地图瓦片渲染、体积云雾配色与全息行记 UI 配色（零帧率损耗，底图与实时探索完全一致）。",
            () -> MapThemeStyle.fromId(cfg.mapTheme).displayName(),
            () -> {
                MapThemeStyle next = MapThemeStyle.fromId(cfg.mapTheme).prev();
                cfg.mapTheme = next.id();
                WayfarerClientConfig.save();
                MapBackendRegistry.active().applyCacheSettingsNow();
                this.statusBanner = "已切换视觉主题: " + next.displayName();
            },
            () -> {
                MapThemeStyle next = MapThemeStyle.fromId(cfg.mapTheme).next();
                cfg.mapTheme = next.id();
                WayfarerClientConfig.save();
                MapBackendRegistry.active().applyCacheSettingsNow();
                this.statusBanner = "已切换视觉主题: " + next.displayName();
            }
        ));

        this.rows.add(new HeaderRow("全屏地图显示"));
        this.rows.add(new ActionRow(
            "地图按钮布局",
            "进入二级菜单自定义全屏地图左下角/右下角全部按钮的显隐、停靠角与排列顺序。",
            "打开 →",
            0x2D88A8,
            () -> {
                this.subPage = SUB_BUTTONS;
                this.scrollY = 0.0;
                this.rebuildRows();
            }
        ));
        this.rows.add(new ActionRow(
            "图例与图层管理",
            "打开图例与图层二级菜单，自定义图标缩放、显隐与层级顺序。",
            "打开 →",
            0x2D88A8,
            () -> Minecraft.getInstance().setScreen(new LegendLayersScreen(this))
        ));
        this.rows.add(new ToggleRow(
            "区域边界线",
            "在全屏地图上显示各区域的逻辑轮廓线与金色世界边界框。",
            () -> cfg.showRegionBorderLines,
            v -> { cfg.showRegionBorderLines = v; WayfarerClientConfig.save(); }
        ));
        this.rows.add(new ToggleRow(
            "远景区域水印",
            "在地图缩小至远景时，于各已解锁区域中心显示区域名称水印。",
            () -> cfg.showRegionNameWatermarks,
            v -> { cfg.showRegionNameWatermarks = v; WayfarerClientConfig.save(); }
        ));
        this.rows.add(new ToggleRow(
            "停留热力图",
            "在地图上叠加记录玩家停留时长的 3D 贴地热力层。",
            () -> cfg.heatmapEnabled,
            v -> {
                cfg.heatmapEnabled = v;
                WayfarerClientConfig.save();
                MapLayerConfig.get().syncFromExternalSettings();
                if (!v) MapBackendRegistry.active().clearHeatmap();
            }
        ));
        this.rows.add(new SliderRow(
            "热力透明度",
            "调节停留热力图叠加层的透明度百分比。",
            WayfarerClientConfig.MIN_HEATMAP_OPACITY,
            WayfarerClientConfig.MAX_HEATMAP_OPACITY,
            WayfarerClientConfig.HEATMAP_OPACITY_STEP,
            () -> cfg.heatmapOpacity,
            v -> {
                cfg.heatmapOpacity = v;
                WayfarerClientConfig.save();
                MapLayerConfig.get().syncFromExternalSettings();
            },
            v -> v + "%"
        ));

        this.rows.add(new HeaderRow("小地图 HUD"));
        this.rows.add(new ToggleRow(
            "携带终端显小地图",
            "RPG 沉浸模式：仅当背包或副手携带「全息行记终端」时才显示右上角小地图。",
            () -> cfg.minimapRequireCodex,
            v -> { cfg.minimapRequireCodex = v; WayfarerClientConfig.save(); }
        ));
        this.rows.add(new ToggleRow(
            "F3 自动隐藏小地图",
            "按下 F3 打开调试信息界面时自动隐藏小地图，避免文字遮挡。",
            () -> cfg.minimapHideOnF3,
            v -> { cfg.minimapHideOnF3 = v; WayfarerClientConfig.save(); }
        ));

        this.rows.add(new HeaderRow("全息行记显示"));
        this.rows.add(new CycleRow(
            "剧透保护模式",
            "控制未收集条目在行记中的剧透程度：无剧透 / 模糊提示 / 详细引导。",
            () -> switch (cfg.uncompletedSpoilerMode) {
                case "HINT" -> "模糊提示";
                case "GUIDE" -> "详细引导";
                default -> "无剧透";
            },
            () -> {
                cfg.uncompletedSpoilerMode = switch (cfg.uncompletedSpoilerMode) {
                    case "GUIDE" -> "HINT";
                    case "HINT" -> "NONE";
                    default -> "GUIDE";
                };
                WayfarerClientConfig.save();
            },
            () -> {
                cfg.uncompletedSpoilerMode = switch (cfg.uncompletedSpoilerMode) {
                    case "NONE" -> "HINT";
                    case "HINT" -> "GUIDE";
                    default -> "NONE";
                };
                WayfarerClientConfig.save();
            }
        ));
        this.rows.add(new ToggleRow(
            "未解锁图标显形",
            "开启后在行记内显示尚未发现条目的原始图标而非剪影。",
            () -> cfg.revealLockedIcons,
            v -> { cfg.revealLockedIcons = v; WayfarerClientConfig.save(); }
        ));
        this.rows.add(new CycleRow(
            "条目坐标显示",
            "控制行记中是否显示条目的精确坐标（仅已发现 / 始终隐藏）。",
            () -> "FOUND_ONLY".equals(cfg.coordinateDisplayMode) ? "仅已发现" : "始终隐藏",
            () -> {
                cfg.coordinateDisplayMode = "FOUND_ONLY".equals(cfg.coordinateDisplayMode) ? "HIDDEN" : "FOUND_ONLY";
                WayfarerClientConfig.save();
            },
            () -> {
                cfg.coordinateDisplayMode = "FOUND_ONLY".equals(cfg.coordinateDisplayMode) ? "HIDDEN" : "FOUND_ONLY";
                WayfarerClientConfig.save();
            }
        ));
        this.rows.add(new ToggleRow(
            "显示发现地点",
            "在已收集条目详情下方显示对应的区域或发现地点标签。",
            () -> cfg.showFoundLocation,
            v -> { cfg.showFoundLocation = v; WayfarerClientConfig.save(); }
        ));
        this.rows.add(new ToggleRow(
            "背包快捷入口",
            "在玩家背包界面角落添加一个快捷按钮以打开全息行记终端。",
            () -> cfg.showInventoryButton,
            v -> { cfg.showInventoryButton = v; WayfarerClientConfig.save(); }
        ));
        this.rows.add(new ToggleRow(
            "暂停菜单入口",
            "在 ESC 暂停菜单中添加全息行记终端快捷按钮。",
            () -> cfg.showPauseMenuButton,
            v -> { cfg.showPauseMenuButton = v; WayfarerClientConfig.save(); }
        ));
    }

    // ==================== Sub-Menu: Map Button Grid Layout ====================

    private void buildButtonLayoutSubRows() {
        WayfarerClientConfig cfg = WayfarerClientConfig.get();
        this.rows.add(new ActionRow(
            "界面与显示 / 地图按钮布局",
            "返回「界面与显示」主页面。",
            "← 返回",
            0x3A4E68,
            () -> {
                this.subPage = SUB_NONE;
                this.scrollY = 0.0;
                this.rebuildRows();
            }
        ));
        this.rows.add(new HeaderRow("自适应按钮网格"));
        this.rows.add(new ToggleRow(
            "启用网格布局",
            "开启后接管全屏地图左下角/右下角所有方形按钮：支持逐个隐藏、切换左右角，且自动紧缩补位不留空洞。",
            () -> cfg.customMapButtonLayout,
            v -> { cfg.customMapButtonLayout = v; WayfarerClientConfig.save(); }
        ));

        this.rows.add(new HeaderRow("按钮开关 · 停靠角 · 槽位顺序"));
        addButtonSlotRow(cfg, "legend", "图例图层", "打开图例与图层管理菜单（三层菱形图标）。");
        addButtonSlotRow(cfg, "recenter", "回到玩家", "镜头瞬间回到玩家当前位置并开启跟随。");
        addButtonSlotRow(cfg, "facing", "视角方向", "旋转地图视角（北/东/南/西）。");
        addButtonSlotRow(cfg, "zoomIn", "放大 (+)", "放大地图视图。");
        addButtonSlotRow(cfg, "zoomOut", "缩小 (-)", "缩小地图视图。");
        addButtonSlotRow(cfg, "dayNight", "昼夜光照", "切换白天与夜晚方块光照预览。");
        addButtonSlotRow(cfg, "draw", "画笔工具", "开关地图自由绘制标注模式。");
        addButtonSlotRow(cfg, "export", "导出图片", "将当前地图区域导出为 PNG 图片。");
        addButtonSlotRow(cfg, "go", "快速跳转", "打开坐标与路径点快速搜索跳转栏。");
        addButtonSlotRow(cfg, "dimension", "切换维度", "在多个已探索维度地图之间切换。");
    }

    private void addButtonSlotRow(WayfarerClientConfig cfg, String id, String label, String tip) {
        this.rows.add(new ButtonSlotRow(id, label, tip, cfg));
    }

    // ==================== Sub-Menu: PC VRAM & LOD Optimization ====================

    private void buildVramSubRows() {
        WayfarerClientConfig cfg = WayfarerClientConfig.get();
        this.rows.add(new ActionRow(
            "开发调试 / PC 显存与 LOD 优化",
            "返回「开发调试」主页面。",
            "← 返回",
            0x3A4E68,
            () -> {
                this.subPage = SUB_NONE;
                this.scrollY = 0.0;
                this.rebuildRows();
            }
        ));
        this.rows.add(new InfoBannerRow(() -> {
            String s = MapBackendRegistry.active().vramEstimateSummary();
            return s == null || s.isBlank() ? "当前地图后端未提供显存估算" : s;
        }));

        this.rows.add(new HeaderRow("PC 端显存与流式池控制"));
        this.rows.add(new SliderRow(
            "常驻起始 LOD",
            "常驻显存保护的最低概览层级（默认与地图包底图一致）。",
            WayfarerClientConfig.MIN_PINNED_LOD,
            WayfarerClientConfig.MAX_PINNED_LOD,
            1,
            () -> cfg.pinnedMinLod,
            v -> {
                cfg.pinnedMinLod = v;
                WayfarerClientConfig.save();
                MapBackendRegistry.active().applyCacheSettingsNow();
            },
            v -> "LOD " + v + "..11"
        ));
        this.rows.add(new SliderRow(
            "高清流式上限",
            "近景高清瓦片（低于常驻 LOD）的 LRU 显存池最大保留数量。",
            WayfarerClientConfig.MIN_STREAMING_TILES,
            WayfarerClientConfig.MAX_STREAMING_TILES,
            WayfarerClientConfig.STREAMING_TILES_STEP,
            () -> cfg.maxStreamingTiles,
            v -> {
                cfg.maxStreamingTiles = v;
                WayfarerClientConfig.save();
                MapBackendRegistry.active().applyCacheSettingsNow();
            },
            v -> v + " 张"
        ));
        this.rows.add(new ToggleRow(
            "DXT5 纹理压缩",
            "使用显卡硬件 BC3/DXT5 压缩瓦片贴图，可节省约 75% 显存占用（移动端自动安全回退）。",
            () -> cfg.gpuTextureCompression,
            v -> {
                cfg.gpuTextureCompression = v;
                WayfarerClientConfig.save();
                MapBackendRegistry.active().applyCacheSettingsNow();
            }
        ));
        this.rows.add(new CycleRow(
            "压缩范围",
            "仅压缩远景概览瓦片（近景保持原画质），或全部瓦片均启用压缩。",
            () -> cfg.gpuCompressOverviewOnly ? "仅概览" : "全等级",
            () -> {
                cfg.gpuCompressOverviewOnly = !cfg.gpuCompressOverviewOnly;
                WayfarerClientConfig.save();
                MapBackendRegistry.active().applyCacheSettingsNow();
            },
            () -> {
                cfg.gpuCompressOverviewOnly = !cfg.gpuCompressOverviewOnly;
                WayfarerClientConfig.save();
                MapBackendRegistry.active().applyCacheSettingsNow();
            },
            () -> cfg.gpuTextureCompression
        ));
        this.rows.add(new ActionRow(
            "硬件自动调优",
            "自动检测当前显卡显存与内存，并应用推荐的 LOD 与压缩参数。",
            "自动推荐",
            0x2C966E,
            () -> this.statusBanner = MapBackendRegistry.active().autoTuneHardware()
        ));

        this.rows.add(new HeaderRow("局部持久化高清区"));
        List<RegionGridIndex.CompiledRegion> hdRegions = currentDimensionRegions();
        if (!hdRegions.isEmpty()) {
            this.selectedHdRegionIdx = Math.floorMod(this.selectedHdRegionIdx, hdRegions.size());
        } else {
            this.selectedHdRegionIdx = 0;
        }
        this.rows.add(new CycleRow(
            "选择高清区域",
            "为特定重点区域（如主城）单独指定持久化高清常驻 LOD，不受流式 LRU 淘汰。",
            () -> {
                if (hdRegions.isEmpty()) return "无已加载区域";
                RegionGridIndex.CompiledRegion sel = hdRegions.get(this.selectedHdRegionIdx);
                String nm = sel.definition().name != null && !sel.definition().name.isBlank()
                    ? sel.definition().name : sel.definition().id;
                return nm + " (" + (this.selectedHdRegionIdx + 1) + "/" + hdRegions.size() + ")";
            },
            () -> {
                if (!hdRegions.isEmpty()) {
                    this.selectedHdRegionIdx = Math.floorMod(this.selectedHdRegionIdx - 1, hdRegions.size());
                }
            },
            () -> {
                if (!hdRegions.isEmpty()) {
                    this.selectedHdRegionIdx = (this.selectedHdRegionIdx + 1) % hdRegions.size();
                }
            },
            () -> !hdRegions.isEmpty()
        ));
        this.rows.add(new CycleRow(
            "该区常驻等级",
            "跟随全局，或强制常驻 LOD 2/1/0。",
            () -> {
                if (hdRegions.isEmpty()) return "不可用";
                RegionGridIndex.CompiledRegion sel = hdRegions.get(this.selectedHdRegionIdx);
                int cur = cfg.effectiveRegionPinLod(sel.definition().id, sel.definition().persistentPinLod);
                return switch (cur) {
                    case 0 -> "常驻 LOD 0";
                    case 1 -> "常驻 LOD 1";
                    case 2 -> "常驻 LOD 2";
                    default -> "跟随全局";
                };
            },
            () -> {
                if (hdRegions.isEmpty()) return;
                RegionGridIndex.CompiledRegion sel = hdRegions.get(this.selectedHdRegionIdx);
                int cur = cfg.effectiveRegionPinLod(sel.definition().id, sel.definition().persistentPinLod);
                int next = cur <= -1 ? 0 : (cur == 0 ? 1 : (cur == 1 ? 2 : -1));
                cfg.setRegionPinLod(sel.definition().id, next);
                WayfarerClientConfig.save();
                MapBackendRegistry.active().applyCacheSettingsNow();
                this.statusBanner = sel.definition().name + " 高清常驻: " + (next < 0 ? "跟随全局" : "LOD " + next);
            },
            () -> {
                if (hdRegions.isEmpty()) return;
                RegionGridIndex.CompiledRegion sel = hdRegions.get(this.selectedHdRegionIdx);
                int cur = cfg.effectiveRegionPinLod(sel.definition().id, sel.definition().persistentPinLod);
                int next = cur < 0 ? 2 : (cur == 2 ? 1 : (cur == 1 ? 0 : -1));
                cfg.setRegionPinLod(sel.definition().id, next);
                WayfarerClientConfig.save();
                MapBackendRegistry.active().applyCacheSettingsNow();
                this.statusBanner = sel.definition().name + " 高清常驻: " + (next < 0 ? "跟随全局" : "LOD " + next);
            },
            () -> !hdRegions.isEmpty()
        ));
    }

    // ==================== Tab 2: Developer & Debug ====================

    private void buildDevRows() {
        WayfarerClientConfig cfg = WayfarerClientConfig.get();
        List<RegionGridIndex.CompiledRegion> regions = currentDimensionRegions();
        if (!regions.isEmpty()) {
            this.selectedRegionIdx = Math.floorMod(this.selectedRegionIdx, regions.size());
        } else {
            this.selectedRegionIdx = 0;
        }

        this.rows.add(new HeaderRow("PC 端显存与演出调试"));
        this.rows.add(new ActionRow(
            "显存与 LOD 优化 (PC)",
            "进入二级菜单配置 PC 端流式上限、DXT5 硬件纹理压缩、局部高清常驻与自动调优。",
            "打开 →",
            0x2D88A8,
            () -> {
                this.subPage = SUB_VRAM;
                this.scrollY = 0.0;
                this.rebuildRows();
            }
        ));
        this.rows.add(new ToggleRow(
            "开塔解锁演出",
            "激活区域塔时播放光柱环绕镜头 + 大地图迷雾从塔向外散开动效。",
            () -> cfg.unlockCinematicEnabled,
            v -> { cfg.unlockCinematicEnabled = v; WayfarerClientConfig.save(); }
        ));
        this.rows.add(new ToggleRow(
            "首开延迟传送",
            "首次激活塔并触发数据包传送时，先播放完开塔演出再执行原传送。",
            () -> cfg.interceptFirstFunctionWarp,
            v -> { cfg.interceptFirstFunctionWarp = v; WayfarerClientConfig.save(); }
        ));
        this.rows.add(new ToggleRow(
            "一键关闭迷雾",
            "非破坏性关闭全图迷雾以便测试；关掉即恢复。",
            () -> cfg.devDisableFog,
            v -> {
                cfg.devDisableFog = v;
                WayfarerClientConfig.save();
                MapBackendRegistry.active().applyCacheSettingsNow();
                this.statusBanner = v ? "迷雾已关闭" : "已恢复正常探索迷雾";
            }
        ));

        this.rows.add(new HeaderRow("原生管线离线底图打包器 (单人)"));
        this.rows.add(new CycleRow(
            "打包范围",
            "限定为 regions/*.json 内的全部区域，或仅下方选中的单个测试区域。",
            () -> this.packSingleRegionOnly ? "仅选中单区" : "全部已配置区域",
            () -> this.packSingleRegionOnly = !this.packSingleRegionOnly,
            () -> this.packSingleRegionOnly = !this.packSingleRegionOnly,
            () -> !MapBackendRegistry.active().batchPrebakeStatus().running()
        ));
        this.rows.add(new CycleRow(
            "导出底图层级",
            "使用 Diorama 原生渲染管线流式烘焙并自动降采样，不加载进当前地图，直接打包成独立 .zip 到 config/wayfarer_atlas/packs/。",
            () -> switch (this.packExportMinLod) {
                case 1 -> "LOD 1 ~ 3 (最精细)";
                case 2 -> "LOD 2 ~ 3 (平衡)";
                default -> "仅 LOD 3 (最轻量)";
            },
            () -> this.packExportMinLod = this.packExportMinLod >= 3 ? 1 : this.packExportMinLod + 1,
            () -> this.packExportMinLod = this.packExportMinLod <= 1 ? 3 : this.packExportMinLod - 1,
            () -> !MapBackendRegistry.active().batchPrebakeStatus().running()
        ));
        this.rows.add(new DualActionRow(
            "离线打包控制",
            "逐个 LOD 3 宏区流式渲染并立即释放 LOD 0 临时文件，绝不污染当前地图或爆显存。",
            "开始 / 暂停",
            0x2C966E,
            () -> {
                MapBackend.PrebakeStatus st = MapBackendRegistry.active().batchPrebakeStatus();
                if (!st.available()) {
                    this.statusBanner = st.statusText();
                    return;
                }
                if (st.running()) {
                    MapBackendRegistry.active().togglePauseBatchPrebake();
                } else {
                    String singleId = (this.packSingleRegionOnly && !regions.isEmpty())
                        ? regions.get(this.selectedRegionIdx).definition().id
                        : null;
                    boolean ok = MapBackendRegistry.active().startOfflineBasePack(this.packExportMinLod, singleId);
                    this.statusBanner = ok
                        ? "已启动原生离线打包 (LOD " + this.packExportMinLod + "~3)"
                        : "启动失败，请确认在单人存档且已加载区域 JSON";
                }
            },
            "停止取消",
            0xA84444,
            () -> {
                MapBackendRegistry.active().cancelBatchPrebake();
                this.statusBanner = "已请求取消打包";
            },
            () -> MapBackendRegistry.active().batchPrebakeStatus().available()
        ));
        this.rows.add(new PrebakeProgressRow());

        this.rows.add(new HeaderRow("区域解锁与非破坏性重置"));
        this.rows.add(new CycleRow(
            "目标测试区域",
            "左右切换当前维度已加载的区域，用于解锁测试或单区打包。",
            () -> {
                if (regions.isEmpty()) return "无已加载区域";
                RegionGridIndex.CompiledRegion sel = regions.get(this.selectedRegionIdx);
                String name = sel.definition().name != null && !sel.definition().name.isBlank()
                    ? sel.definition().name : sel.definition().id;
                return name + " (" + (this.selectedRegionIdx + 1) + "/" + regions.size() + ")";
            },
            () -> {
                if (!regions.isEmpty()) {
                    this.selectedRegionIdx = Math.floorMod(this.selectedRegionIdx - 1, regions.size());
                }
            },
            () -> {
                if (!regions.isEmpty()) {
                    this.selectedRegionIdx = (this.selectedRegionIdx + 1) % regions.size();
                }
            },
            () -> !regions.isEmpty()
        ));
        this.rows.add(new DualActionRow(
            "解锁选中区域",
            "静默解锁：立即从地图包合入底图并解迷雾；演出解锁：播放完整开塔光柱 + 迷雾散开演出。",
            "静默解锁",
            0x2D88A8,
            () -> {
                if (!regions.isEmpty()) {
                    RegionGridIndex.CompiledRegion sel = regions.get(this.selectedRegionIdx);
                    RegionUnlockApi.unlockRegionClient(sel.definition().dimension, sel.definition().id, sel.effectiveAnchor(), false);
                    this.statusBanner = "已静默解锁: " + sel.definition().name;
                }
            },
            "演出解锁",
            0xB8872C,
            () -> {
                if (!regions.isEmpty()) {
                    RegionGridIndex.CompiledRegion sel = regions.get(this.selectedRegionIdx);
                    Minecraft.getInstance().setScreen(null);
                    RegionUnlockApi.unlockRegionClient(sel.definition().dimension, sel.definition().id, sel.effectiveAnchor(), true);
                }
            },
            () -> !regions.isEmpty()
        ));
        this.rows.add(new ActionRow(
            "一键全区解锁",
            "静默解锁当前维度全部 " + regions.size() + " 个区域，用于快速检查全图拼接效果。",
            "全部解锁",
            0x3A6E9E,
            () -> {
                for (RegionGridIndex.CompiledRegion reg : regions) {
                    RegionUnlockApi.unlockRegionClient(reg.definition().dimension, reg.definition().id, reg.effectiveAnchor(), false);
                }
                this.statusBanner = "已静默解锁全部 " + regions.size() + " 个区域";
            },
            () -> !regions.isEmpty()
        ));
        this.rows.add(new ActionRow(
            "重置为未探索",
            "仅清除探索与区域解锁状态，绝不删除任何 .omt 地图瓦片或地图包文件。",
            this.confirmSoftReset ? "再次确认!" : "软重置",
            this.confirmSoftReset ? 0xC93838 : 0x8F4B3B,
            () -> {
                if (!this.confirmSoftReset) {
                    this.confirmSoftReset = true;
                    this.statusBanner = "不删任何地图文件！请再次点击「再次确认!」执行";
                    this.rebuildRows();
                    return;
                }
                this.confirmSoftReset = false;
                this.performNonDestructiveSoftReset();
                this.rebuildRows();
            }
        ));
    }

    // ==================== Rendering ====================

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(g);

        // Slim top header bar backdrop
        g.fill(0, 0, this.width, HEADER_H, 0xCC11161F);
        g.fill(0, HEADER_H, this.width, HEADER_H + 1, 0xFF283344);

        // Left-aligned title inside top bar
        g.drawString(this.font, this.title, this.frameX + 2, 11, 0xFFF3F6FA, true);

        // Left vertical Jade-style sidebar column
        g.fill(this.sidebarX, this.sidebarY, this.sidebarX + SIDEBAR_W, this.listY + this.listH, 0xAA0E131C);
        g.fill(this.sidebarX + SIDEBAR_W, this.sidebarY, this.sidebarX + SIDEBAR_W + 1, this.listY + this.listH, 0xFF253042);

        for (int i = 0; i < TAB_LABELS.length; i++) {
            int ty = this.sidebarY + 4 + i * (SIDEBAR_TAB_H + 2);
            boolean active = (i == this.activeTab) && (this.searchQuery == null || this.searchQuery.isEmpty());
            boolean hovered = mouseX >= this.sidebarX && mouseX < this.sidebarX + SIDEBAR_W
                && mouseY >= ty && mouseY < ty + SIDEBAR_TAB_H;
            int bg = active ? 0xFF1D2C3D : (hovered ? 0xAA192332 : 0x00000000);
            if (bg != 0) {
                g.fill(this.sidebarX + 2, ty, this.sidebarX + SIDEBAR_W - 2, ty + SIDEBAR_TAB_H, bg);
            }
            if (active) {
                g.fill(this.sidebarX + 2, ty + 2, this.sidebarX + 5, ty + SIDEBAR_TAB_H - 2, 0xFF2CC990);
            }
            int txtColor = active ? 0xFFFFFFFF : (hovered ? 0xFFD9E3F0 : 0xFF93A0B4);
            g.drawString(this.font, TAB_LABELS[i], this.sidebarX + 11, ty + 7, txtColor, active);
        }

        // Right scrollable list dark card container
        g.fill(this.listX - 2, this.listY, this.listX + this.listW + 2, this.listY + this.listH, 0x9910151E);

        // Render rows with scissor clipping
        Row hoveredRow = null;
        g.enableScissor(this.listX - 4, this.listY, this.listX + this.listW + 4, this.listY + this.listH);
        int curY = this.listY + 4 - (int) Math.round(this.scrollY);
        for (Row row : this.rows) {
            int rh = row.height();
            if (curY + rh >= this.listY && curY <= this.listY + this.listH) {
                boolean rowHover = mouseX >= this.listX && mouseX < this.listX + this.listW
                    && mouseY >= Math.max(this.listY, curY)
                    && mouseY < Math.min(this.listY + this.listH, curY + rh);
                if (rowHover) {
                    hoveredRow = row;
                }
                row.render(g, this.listX, curY, this.listW, rh, mouseX, mouseY, rowHover);
            }
            curY += rh;
        }
        g.disableScissor();

        // Slim scrollbar
        if (this.totalContentH > this.listH) {
            int barX = this.listX + this.listW + 1;
            int maxScroll = this.totalContentH - this.listH;
            int thumbH = Math.max(20, (int) ((double) this.listH * this.listH / this.totalContentH));
            int thumbY = this.listY + (int) ((this.scrollY / maxScroll) * (this.listH - thumbH));
            g.fill(barX, this.listY + 2, barX + 2, this.listY + this.listH - 2, 0x44303B4C);
            g.fill(barX, thumbY, barX + 2, thumbY + thumbH, 0xCC5BC9A0);
        }

        // Footer bar
        int footTop = this.height - FOOTER_H;
        g.fill(0, footTop, this.width, footTop + 1, 0xFF283344);
        g.fill(0, footTop + 1, this.width, this.height, 0xCC11161F);

        if (this.statusBanner != null && !this.statusBanner.isEmpty()) {
            g.drawCenteredString(this.font, this.statusBanner, this.width / 2, footTop - 12, 0xFF6BE8B4);
        }

        super.render(g, mouseX, mouseY, partialTick);

        // Render row hover tooltip last so it sits on top of everything
        if (hoveredRow != null && hoveredRow.tooltip() != null && !hoveredRow.tooltip().isEmpty()) {
            List<Component> tip = List.of(
                Component.literal(hoveredRow.titleForTip()).withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD),
                Component.literal(hoveredRow.tooltip()).withStyle(ChatFormatting.GRAY)
            );
            g.renderComponentTooltip(this.font, tip, mouseX, mouseY);
        }
    }

    // ==================== Input Handling ====================

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        // Left vertical sidebar clicks
        if (button == 0 && mouseX >= this.sidebarX && mouseX < this.sidebarX + SIDEBAR_W) {
            for (int i = 0; i < TAB_LABELS.length; i++) {
                int ty = this.sidebarY + 4 + i * (SIDEBAR_TAB_H + 2);
                if (mouseY >= ty && mouseY < ty + SIDEBAR_TAB_H) {
                    boolean hadSearch = this.searchQuery != null && !this.searchQuery.isEmpty();
                    if (this.activeTab != i || this.subPage != SUB_NONE || hadSearch) {
                        this.activeTab = i;
                        this.subPage = SUB_NONE;
                        this.searchQuery = "";
                        if (this.searchBox != null) {
                            this.searchBox.setValue("");
                        }
                        this.scrollY = 0.0;
                        this.confirmSoftReset = false;
                        this.statusBanner = "";
                        playClick();
                        this.rebuildRows();
                    }
                    return true;
                }
            }
        }

        // Scrollable list row clicks
        if (mouseX >= this.listX && mouseX < this.listX + this.listW
            && mouseY >= this.listY && mouseY < this.listY + this.listH) {
            int curY = this.listY + 4 - (int) Math.round(this.scrollY);
            for (Row row : this.rows) {
                int rh = row.height();
                if (mouseY >= curY && mouseY < curY + rh) {
                    if (row.onClick(this.listX, curY, this.listW, rh, mouseX, mouseY, button)) {
                        if (row instanceof SliderRow sr) {
                            this.draggingSlider = sr;
                        }
                        return true;
                    }
                    break;
                }
                curY += rh;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (this.draggingSlider != null && button == 0) {
            this.draggingSlider.updateFromMouse(this.listX, this.listW, mouseX);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        this.draggingSlider = null;
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double amount) {
        if (this.totalContentH > this.listH) {
            this.scrollY -= amount * 22.0;
            this.clampScroll();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, amount);
    }

    // ==================== Actions & Persistence ====================

    private void performNonDestructiveSoftReset() {
        ExploredChunkStore store = ExploredChunkStore.active();
        if (store != null) {
            store.resetAllExploredAndRegions();
        }
        Minecraft mc = Minecraft.getInstance();
        MinecraftServer sp = mc.getSingleplayerServer();
        if (sp != null && mc.player != null) {
            ServerPlayer serverPlayer = sp.getPlayerList().getPlayer(mc.player.getUUID());
            if (serverPlayer != null) {
                ServerRegionManager.get().resetUnlockedForPlayer(
                    serverPlayer,
                    serverPlayer.level().dimension().location().toString()
                );
            }
        }
        WayfarerClientConfig cfg = WayfarerClientConfig.get();
        cfg.devDisableFog = false;
        WayfarerClientConfig.save();
        MapBackendRegistry.active().applyCacheSettingsNow();
        this.statusBanner = "已将所有区域标记为未探索（地图文件完好保留）";
    }

    private void saveAndClose() {
        WayfarerClientConfig.save();
        if (this.canEditServer) {
            if (WayfarerAtlasClientMod.isInWorld() && WayfarerAtlasClientMod.isServerHasMod()) {
                FriendlyByteBuf buf = PacketByteBufs.create();
                buf.writeBoolean(this.srvCodex);
                buf.writeBoolean(this.srvRadar);
                buf.writeBoolean(this.srvReroll);
                ClientPlayNetworking.send(WayfarerPackets.C2S_UPDATE_SERVER_CONFIG, buf);
            } else {
                WayfarerServerConfig sc = WayfarerServerConfig.get();
                sc.codex.enabled = this.srvCodex;
                sc.loreRadar.enabled = this.srvRadar;
                sc.villagerReroll.enabled = this.srvReroll;
                WayfarerServerConfig.save();
            }
        }
        this.onClose();
    }

    @Override
    public void onClose() {
        if (this.subPage != SUB_NONE) {
            this.subPage = SUB_NONE;
            this.scrollY = 0.0;
            this.rebuildRows();
            return;
        }
        Minecraft.getInstance().setScreen(this.parent);
    }

    private static List<RegionGridIndex.CompiledRegion> currentDimensionRegions() {
        Minecraft mc = Minecraft.getInstance();
        String dim = mc.level != null ? mc.level.dimension().location().toString() : "minecraft:overworld";
        return RegionRegistry.indexFor(dim).regions();
    }

    private static Path resolveCurrentWorldDir() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.getSingleplayerServer() != null) {
            return mc.getSingleplayerServer().getWorldPath(LevelResource.ROOT);
        }
        return null;
    }

    private static void playClick() {
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
    }

    private static String formatEta(long sec) {
        if (sec < 0) return "--";
        if (sec < 60) return sec + "秒";
        long m = sec / 60;
        long s = sec % 60;
        if (m < 60) return m + "分" + s + "秒";
        return (m / 60) + "时" + (m % 60) + "分";
    }

    // ==================== Jade-Style Row Widgets ====================

    private interface Row {
        int height();
        default String titleForTip() { return ""; }
        default String tooltip() { return null; }
        void render(GuiGraphics g, int x, int y, int w, int h, int mx, int my, boolean hovered);
        default boolean onClick(int x, int y, int w, int h, double mx, double my, int button) { return false; }
    }

    private final class HeaderRow implements Row {
        private final String title;
        HeaderRow(String title) { this.title = title; }
        @Override public int height() { return 20; }
        @Override
        public void render(GuiGraphics g, int x, int y, int w, int h, int mx, int my, boolean hovered) {
            int tw = font.width(this.title);
            g.drawString(font, this.title, x + 6, y + 6, 0xFF66D9B8, false);
            g.fill(x + 12 + tw, y + 10, x + w - 6, y + 11, 0x44586A84);
        }
    }

    private final class InfoBannerRow implements Row {
        private final Supplier<String> text;
        InfoBannerRow(Supplier<String> text) { this.text = text; }
        @Override public int height() { return 22; }
        @Override
        public void render(GuiGraphics g, int x, int y, int w, int h, int mx, int my, boolean hovered) {
            g.fill(x + 4, y + 2, x + w - 4, y + h - 2, 0xAA17202E);
            g.fill(x + 4, y + 2, x + 6, y + h - 2, 0xFF2CC990);
            g.drawString(font, this.text.get(), x + 12, y + 7, 0xFFD0DEEE, false);
        }
    }

    private final class ToggleRow implements Row {
        private final String label;
        private final String tip;
        private final BooleanSupplier getter;
        private final Consumer<Boolean> setter;
        private final BooleanSupplier enabled;

        ToggleRow(String label, String tip, BooleanSupplier getter, Consumer<Boolean> setter) {
            this(label, tip, getter, setter, () -> true);
        }

        ToggleRow(String label, String tip, BooleanSupplier getter, Consumer<Boolean> setter, BooleanSupplier enabled) {
            this.label = label;
            this.tip = tip;
            this.getter = getter;
            this.setter = setter;
            this.enabled = enabled;
        }

        @Override public int height() { return 24; }
        @Override public String titleForTip() { return this.label; }
        @Override public String tooltip() { return this.tip; }

        @Override
        public void render(GuiGraphics g, int x, int y, int w, int h, int mx, int my, boolean hovered) {
            boolean en = this.enabled.getAsBoolean();
            boolean on = this.getter.getAsBoolean();
            if (hovered) {
                g.fill(x + 2, y + 1, x + w - 2, y + h - 1, 0x22FFFFFF);
            }
            g.drawString(font, this.label, x + 8, y + 8, en ? 0xFFE8EEF5 : 0xFF707B8C, false);

            // Green/Red status text + rounded pill toggle switch (34x14)
            int sw = 34, sh = 14;
            int sx = x + w - sw - 8;
            int sy = y + (h - sh) / 2;

            String stateTxt = on ? "开" : "关";
            int stateColor = !en ? 0xFF6B7280 : (on ? 0xFF5CE68A : 0xFFFF6B6B);
            g.drawString(font, stateTxt, sx - font.width(stateTxt) - 6, y + 8, stateColor, false);

            int track = !en ? 0xFF2D333E : (on ? 0xFF26B882 : 0xFF8C3B44);
            int border = !en ? 0xFF3A414E : (on ? 0xFF4CE0A8 : 0xFFC25862);
            g.fill(sx + 1, sy, sx + sw - 1, sy + sh, border);
            g.fill(sx, sy + 1, sx + sw, sy + sh - 1, border);
            g.fill(sx + 1, sy + 1, sx + sw - 1, sy + sh - 1, track);

            // Sliding white thumb
            int knobSize = 10;
            int kx = on ? (sx + sw - knobSize - 2) : (sx + 2);
            int ky = sy + 2;
            g.fill(kx, ky, kx + knobSize, ky + knobSize, en ? 0xFFF7FAFF : 0xFF8C96A6);
        }

        @Override
        public boolean onClick(int x, int y, int w, int h, double mx, double my, int button) {
            if (button != 0 || !this.enabled.getAsBoolean()) return false;
            this.setter.accept(!this.getter.getAsBoolean());
            playClick();
            return true;
        }
    }

    private final class SliderRow implements Row {
        private final String label;
        private final String tip;
        private final int min, max, step;
        private final IntSupplier getter;
        private final IntConsumer setter;
        private final IntFunction<String> fmt;

        SliderRow(String label, String tip, int min, int max, int step, IntSupplier getter, IntConsumer setter, IntFunction<String> fmt) {
            this.label = label;
            this.tip = tip;
            this.min = min;
            this.max = max;
            this.step = Math.max(1, step);
            this.getter = getter;
            this.setter = setter;
            this.fmt = fmt;
        }

        @Override public int height() { return 26; }
        @Override public String titleForTip() { return this.label; }
        @Override public String tooltip() { return this.tip; }

        private int trackX(int x, int w) { return x + w - 120; }
        private int trackW() { return 112; }

        @Override
        public void render(GuiGraphics g, int x, int y, int w, int h, int mx, int my, boolean hovered) {
            if (hovered) {
                g.fill(x + 2, y + 1, x + w - 2, y + h - 1, 0x22FFFFFF);
            }
            int val = Mth.clamp(this.getter.getAsInt(), this.min, this.max);
            String valStr = this.fmt.apply(val);
            g.drawString(font, this.label, x + 8, y + 9, 0xFFE8EEF5, false);

            int tx = trackX(x, w);
            int tw = trackW();
            // Value text just left of slider
            g.drawString(font, valStr, tx - font.width(valStr) - 8, y + 9, 0xFF8BE2C2, false);

            // Slim track bar
            int ty = y + h / 2 - 2;
            float frac = this.max > this.min ? (float) (val - this.min) / (this.max - this.min) : 0.0F;
            int fillW = Math.round(frac * tw);
            g.fill(tx, ty, tx + tw, ty + 4, 0xFF343D4B);
            if (fillW > 0) {
                g.fill(tx, ty, tx + fillW, ty + 4, 0xFF28C48B);
            }
            // Thumb
            int kx = tx + Mth.clamp(fillW - 3, 0, tw - 6);
            g.fill(kx, ty - 4, kx + 6, ty + 8, 0xFFF5F8FC);
        }

        @Override
        public boolean onClick(int x, int y, int w, int h, double mx, double my, int button) {
            if (button != 0) return false;
            int tx = trackX(x, w);
            if (mx >= tx - 4 && mx <= tx + trackW() + 4) {
                updateFromMouse(x, w, mx);
                playClick();
                return true;
            }
            return false;
        }

        void updateFromMouse(int x, int w, double mx) {
            int tx = trackX(x, w);
            int tw = trackW();
            double frac = Mth.clamp((mx - tx) / tw, 0.0, 1.0);
            int raw = this.min + (int) Math.round(frac * (this.max - this.min));
            int snapped = this.min + Math.round((float) (raw - this.min) / this.step) * this.step;
            int clamped = Mth.clamp(snapped, this.min, this.max);
            if (clamped != this.getter.getAsInt()) {
                this.setter.accept(clamped);
            }
        }
    }

    private final class CycleRow implements Row {
        private final String label;
        private final String tip;
        private final Supplier<String> valueText;
        private final Runnable onPrev;
        private final Runnable onNext;
        private final BooleanSupplier enabled;

        CycleRow(String label, String tip, Supplier<String> valueText, Runnable onPrev, Runnable onNext) {
            this(label, tip, valueText, onPrev, onNext, () -> true);
        }

        CycleRow(String label, String tip, Supplier<String> valueText, Runnable onPrev, Runnable onNext, BooleanSupplier enabled) {
            this.label = label;
            this.tip = tip;
            this.valueText = valueText;
            this.onPrev = onPrev;
            this.onNext = onNext;
            this.enabled = enabled;
        }

        @Override public int height() { return 24; }
        @Override public String titleForTip() { return this.label; }
        @Override public String tooltip() { return this.tip; }

        @Override
        public void render(GuiGraphics g, int x, int y, int w, int h, int mx, int my, boolean hovered) {
            boolean en = this.enabled.getAsBoolean();
            if (hovered) {
                g.fill(x + 2, y + 1, x + w - 2, y + h - 1, 0x22FFFFFF);
            }
            g.drawString(font, this.label, x + 8, y + 8, en ? 0xFFE8EEF5 : 0xFF707B8C, false);

            int pw = 122, ph = 18;
            int px = x + w - pw - 8;
            int py = y + (h - ph) / 2;
            boolean pillHover = en && mx >= px && mx < px + pw && my >= py && my < py + ph;
            g.fill(px, py, px + pw, py + ph, pillHover ? 0xFF28374C : 0xFF1B2432);
            g.fill(px, py, px + pw, py + 1, pillHover ? 0xFF4FB896 : 0xFF334156);
            g.fill(px, py + ph - 1, px + pw, py + ph, pillHover ? 0xFF4FB896 : 0xFF334156);

            String val = this.valueText.get();
            if (font.width(val) > pw - 22) {
                val = font.plainSubstrByWidth(val, pw - 26) + "…";
            }
            g.drawString(font, "‹", px + 5, py + 5, en ? 0xFF7E92AE : 0xFF495364, false);
            g.drawCenteredString(font, val, px + pw / 2, py + 5, en ? 0xFFF2F6FC : 0xFF707B8C);
            g.drawString(font, "›", px + pw - 9, py + 5, en ? 0xFF7E92AE : 0xFF495364, false);
        }

        @Override
        public boolean onClick(int x, int y, int w, int h, double mx, double my, int button) {
            if (!this.enabled.getAsBoolean()) return false;
            int pw = 122;
            int px = x + w - pw - 8;
            if (button == 1 || (button == 0 && mx >= px && mx < px + 22)) {
                this.onPrev.run();
                playClick();
                return true;
            }
            if (button == 0) {
                this.onNext.run();
                playClick();
                return true;
            }
            return false;
        }
    }

    private final class ActionRow implements Row {
        private final String label;
        private final String tip;
        private final String btnLabel;
        private final int accentRgb;
        private final Runnable action;
        private final BooleanSupplier enabled;

        ActionRow(String label, String tip, String btnLabel, int accentRgb, Runnable action) {
            this(label, tip, btnLabel, accentRgb, action, () -> true);
        }

        ActionRow(String label, String tip, String btnLabel, int accentRgb, Runnable action, BooleanSupplier enabled) {
            this.label = label;
            this.tip = tip;
            this.btnLabel = btnLabel;
            this.accentRgb = accentRgb;
            this.action = action;
            this.enabled = enabled;
        }

        @Override public int height() { return 24; }
        @Override public String titleForTip() { return this.label; }
        @Override public String tooltip() { return this.tip; }

        @Override
        public void render(GuiGraphics g, int x, int y, int w, int h, int mx, int my, boolean hovered) {
            boolean en = this.enabled.getAsBoolean();
            if (hovered) {
                g.fill(x + 2, y + 1, x + w - 2, y + h - 1, 0x22FFFFFF);
            }
            g.drawString(font, this.label, x + 8, y + 8, en ? 0xFFE8EEF5 : 0xFF707B8C, false);

            int bw = 88, bh = 18;
            int bx = x + w - bw - 8;
            int by = y + (h - bh) / 2;
            boolean bHover = en && mx >= bx && mx < bx + bw && my >= by && my < by + bh;
            int bg = !en ? 0xFF282E38 : ((bHover ? 0xEE000000 : 0xBB000000) | this.accentRgb);
            g.fill(bx, by, bx + bw, by + bh, bg);
            g.drawCenteredString(font, this.btnLabel, bx + bw / 2, by + 5, en ? 0xFFFFFFFF : 0xFF7A8391);
        }

        @Override
        public boolean onClick(int x, int y, int w, int h, double mx, double my, int button) {
            if (button != 0 || !this.enabled.getAsBoolean()) return false;
            int bw = 88;
            int bx = x + w - bw - 8;
            if (mx >= bx && mx < bx + bw) {
                this.action.run();
                playClick();
                return true;
            }
            return false;
        }
    }

    private final class DualActionRow implements Row {
        private final String label, tip, btn1, btn2;
        private final int rgb1, rgb2;
        private final Runnable act1, act2;
        private final BooleanSupplier enabled;

        DualActionRow(String label, String tip, String btn1, int rgb1, Runnable act1, String btn2, int rgb2, Runnable act2, BooleanSupplier enabled) {
            this.label = label;
            this.tip = tip;
            this.btn1 = btn1;
            this.rgb1 = rgb1;
            this.act1 = act1;
            this.btn2 = btn2;
            this.rgb2 = rgb2;
            this.act2 = act2;
            this.enabled = enabled;
        }

        @Override public int height() { return 24; }
        @Override public String titleForTip() { return this.label; }
        @Override public String tooltip() { return this.tip; }

        @Override
        public void render(GuiGraphics g, int x, int y, int w, int h, int mx, int my, boolean hovered) {
            boolean en = this.enabled.getAsBoolean();
            if (hovered) {
                g.fill(x + 2, y + 1, x + w - 2, y + h - 1, 0x22FFFFFF);
            }
            g.drawString(font, this.label, x + 8, y + 8, en ? 0xFFE8EEF5 : 0xFF707B8C, false);

            int bw = 62, bh = 18, gap = 4;
            int bx2 = x + w - bw - 8;
            int bx1 = bx2 - bw - gap;
            int by = y + (h - bh) / 2;

            boolean h1 = en && mx >= bx1 && mx < bx1 + bw && my >= by && my < by + bh;
            boolean h2 = en && mx >= bx2 && mx < bx2 + bw && my >= by && my < by + bh;
            g.fill(bx1, by, bx1 + bw, by + bh, !en ? 0xFF282E38 : ((h1 ? 0xEE000000 : 0xBB000000) | this.rgb1));
            g.fill(bx2, by, bx2 + bw, by + bh, !en ? 0xFF282E38 : ((h2 ? 0xEE000000 : 0xBB000000) | this.rgb2));
            g.drawCenteredString(font, this.btn1, bx1 + bw / 2, by + 5, en ? 0xFFFFFFFF : 0xFF7A8391);
            g.drawCenteredString(font, this.btn2, bx2 + bw / 2, by + 5, en ? 0xFFFFFFFF : 0xFF7A8391);
        }

        @Override
        public boolean onClick(int x, int y, int w, int h, double mx, double my, int button) {
            if (button != 0 || !this.enabled.getAsBoolean()) return false;
            int bw = 62, gap = 4;
            int bx2 = x + w - bw - 8;
            int bx1 = bx2 - bw - gap;
            if (mx >= bx1 && mx < bx1 + bw) {
                this.act1.run();
                playClick();
                return true;
            }
            if (mx >= bx2 && mx < bx2 + bw) {
                this.act2.run();
                playClick();
                return true;
            }
            return false;
        }
    }

    private final class PrebakeProgressRow implements Row {
        @Override public int height() { return 58; }
        @Override public String titleForTip() { return "实时预烘焙进度"; }
        @Override public String tooltip() {
            return "实时显示全区 LOD 预烘焙进度、已跳过缓存数、烘焙速率、预计剩余时间与 JVM 堆内存。";
        }

        @Override
        public void render(GuiGraphics g, int x, int y, int w, int h, int mx, int my, boolean hovered) {
            MapBackend.PrebakeStatus st = MapBackendRegistry.active().batchPrebakeStatus();
            int bx = x + 6, by = y + 2, bw = w - 12, bh = h - 4;
            g.fill(bx, by, bx + bw, by + bh, 0xCC141C28);
            g.fill(bx, by, bx + bw, by + 1, 0xFF2B3A4E);
            g.fill(bx, by + bh - 1, bx + bw, by + bh, 0xFF2B3A4E);

            // Line 1: status message
            int stColor = st.running() ? (st.paused() ? 0xFFFFD166 : 0xFF6CF2B8) : 0xFFC8D4E4;
            g.drawString(font, st.statusText(), bx + 8, by + 6, stColor, false);

            // Line 2: progress bar
            int barX = bx + 8, barY = by + 19, barW = bw - 16, barH = 8;
            g.fill(barX, barY, barX + barW, barY + barH, 0xFF263040);
            float frac = st.progressFraction();
            int fillW = Math.round(frac * barW);
            if (fillW > 0) {
                int barColor = st.paused() ? 0xFFD9A338 : 0xFF2CC990;
                g.fill(barX, barY, barX + fillW, barY + barH, barColor);
            }

            // Line 3: metrics (count + pct + rate + ETA)
            String leftMetrics = st.total() > 0
                ? String.format("LOD %d: %d / %d (%.1f%%) · 跳过 %d",
                    st.targetLod(), st.completed(), st.total(), frac * 100.0F, st.skippedExisting())
                : "待命 · 后台已缓存: " + MapBackendRegistry.active().prebakeProgressSummary();
            g.drawString(font, leftMetrics, bx + 8, by + 31, 0xFFDCE5F2, false);

            // Line 4: speed, ETA, threads, JVM heap
            Runtime rt = Runtime.getRuntime();
            long usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L);
            long maxMb = rt.maxMemory() / (1024L * 1024L);
            String bottomMetrics = String.format(
                "速率: %.1f 张/秒 · 剩余: %s · 线程: %d · 堆: %d/%dMB",
                st.tilesPerSec(), formatEta(st.etaSeconds()), st.workerThreads(), usedMb, maxMb
            );
            g.drawString(font, bottomMetrics, bx + 8, by + 43, 0xFF8FA0B8, false);
        }
    }

    /** Per-button adaptive grid configuration row: Switch + Corner Pill (右下/左下) + Order ↑/↓. */
    private final class ButtonSlotRow implements Row {
        private final String id;
        private final String label;
        private final String tip;
        private final WayfarerClientConfig cfg;

        ButtonSlotRow(String id, String label, String tip, WayfarerClientConfig cfg) {
            this.id = id;
            this.label = label;
            this.tip = tip;
            this.cfg = cfg;
        }

        @Override public int height() { return 24; }
        @Override public String titleForTip() { return this.label; }
        @Override public String tooltip() { return this.tip + " 关闭后剩余按钮会自动紧缩补位。"; }

        @Override
        public void render(GuiGraphics g, int x, int y, int w, int h, int mx, int my, boolean hovered) {
            boolean en = this.cfg.customMapButtonLayout;
            WayfarerClientConfig.MapButtonSlot slot = this.cfg.buttonSlot(this.id);
            if (hovered) {
                g.fill(x + 2, y + 1, x + w - 2, y + h - 1, 0x22FFFFFF);
            }
            g.drawString(font, this.label, x + 8, y + 8, en ? (slot.visible ? 0xFFE8EEF5 : 0xFF7B8698) : 0xFF5D6676, false);

            // Right layout: [Corner 48px] [↑ 16px] [↓ 16px] [Switch 34px]
            int sw = 34, sh = 14;
            int sx = x + w - sw - 8;
            int sy = y + (h - sh) / 2;

            int downX = sx - 20;
            int upX = downX - 18;
            int cornerW = 46;
            int cornerX = upX - cornerW - 6;
            int by = y + (h - 16) / 2;

            // Corner pill (右下 / 左下)
            boolean cHover = en && slot.visible && mx >= cornerX && mx < cornerX + cornerW && my >= by && my < by + 16;
            g.fill(cornerX, by, cornerX + cornerW, by + 16, !en || !slot.visible ? 0xFF232934 : (cHover ? 0xFF2B3E54 : 0xFF1B2534));
            g.drawCenteredString(font, "LEFT".equals(slot.corner) ? "左下角" : "右下角", cornerX + cornerW / 2, by + 4, en && slot.visible ? 0xFF9BE6CC : 0xFF606A7A);

            // Order ↑ / ↓ mini buttons
            boolean uHover = en && slot.visible && mx >= upX && mx < upX + 16 && my >= by && my < by + 16;
            boolean dHover = en && slot.visible && mx >= downX && mx < downX + 16 && my >= by && my < by + 16;
            g.fill(upX, by, upX + 16, by + 16, !en || !slot.visible ? 0xFF232934 : (uHover ? 0xFF2B3E54 : 0xFF1B2534));
            g.drawCenteredString(font, "↑", upX + 8, by + 4, en && slot.visible ? 0xFFD6E2F0 : 0xFF606A7A);
            g.fill(downX, by, downX + 16, by + 16, !en || !slot.visible ? 0xFF232934 : (dHover ? 0xFF2B3E54 : 0xFF1B2534));
            g.drawCenteredString(font, "↓", downX + 8, by + 4, en && slot.visible ? 0xFFD6E2F0 : 0xFF606A7A);

            // Toggle switch (green ON / red OFF) + status label
            int track = !en ? 0xFF2D333E : (slot.visible ? 0xFF26B882 : 0xFF8C3B44);
            int border = !en ? 0xFF3A414E : (slot.visible ? 0xFF4CE0A8 : 0xFFC25862);
            g.fill(sx + 1, sy, sx + sw - 1, sy + sh, border);
            g.fill(sx, sy + 1, sx + sw, sy + sh - 1, border);
            g.fill(sx + 1, sy + 1, sx + sw - 1, sy + sh - 1, track);
            int knobSize = 10;
            int kx = slot.visible ? (sx + sw - knobSize - 2) : (sx + 2);
            g.fill(kx, sy + 2, kx + knobSize, sy + 2 + knobSize, en ? 0xFFF7FAFF : 0xFF8C96A6);
            String stTxt = slot.visible ? "开" : "关";
            int stCol = !en ? 0xFF6B7280 : (slot.visible ? 0xFF5CE68A : 0xFFFF6B6B);
            g.drawString(font, stTxt, cornerX - font.width(stTxt) - 6, y + 8, stCol, false);
        }

        @Override
        public boolean onClick(int x, int y, int w, int h, double mx, double my, int button) {
            if (button != 0 || !this.cfg.customMapButtonLayout) return false;
            WayfarerClientConfig.MapButtonSlot slot = this.cfg.buttonSlot(this.id);
            int sw = 34;
            int sx = x + w - sw - 8;
            int downX = sx - 20;
            int upX = downX - 18;
            int cornerW = 46;
            int cornerX = upX - cornerW - 6;

            if (mx >= sx && mx < sx + sw) {
                slot.visible = !slot.visible;
                WayfarerClientConfig.save();
                playClick();
                return true;
            }
            if (!slot.visible) return false;
            if (mx >= cornerX && mx < cornerX + cornerW) {
                slot.corner = "LEFT".equals(slot.corner) ? "RIGHT" : "LEFT";
                WayfarerClientConfig.save();
                playClick();
                return true;
            }
            if (mx >= upX && mx < upX + 16) {
                slot.order = Math.max(0, slot.order - 1);
                WayfarerClientConfig.save();
                playClick();
                return true;
            }
            if (mx >= downX && mx < downX + 16) {
                slot.order = Math.min(20, slot.order + 1);
                WayfarerClientConfig.save();
                playClick();
                return true;
            }
            return false;
        }
    }
}
