package dev.wayfareratlas.codex.client;

import dev.wayfareratlas.WayfarerAtlasClientMod;
import dev.wayfareratlas.api.MapBackendRegistry;
import dev.wayfareratlas.cinematic.UnlockCinematicController;
import dev.wayfareratlas.config.CinematicThemeConfig;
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
import java.util.List;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;

/**
 * Clean, standard-Minecraft tabbed settings & developer tools screen shared by ModMenu,
 * Diorama's secondary-menu buttons, and {@code /wayfarer config}.
 *
 * <p>Organized into 5 focused tabs to eliminate clutter:
 * <ol>
 *   <li>0: Exploration &amp; Map</li>
 *   <li>1: Performance &amp; LOD</li>
 *   <li>2: Regions &amp; Cinematic</li>
 *   <li>3: Codex &amp; Server</li>
 *   <li>4: Developer / LOD Testing</li>
 * </ol>
 */
public class WayfarerConfigScreen extends Screen {
    public static final int TAB_EXPLORE = 0;
    public static final int TAB_LOD = 1;
    public static final int TAB_REGION = 2;
    public static final int TAB_CODEX = 3;
    public static final int TAB_DEV = 4;

    private static final String[] TAB_LABELS = {
        "探索与地图",
        "显存与LOD",
        "区域与演出",
        "行记与服务端",
        "开发调试"
    };

    private final Screen parent;
    private int activeTab;

    // Server config working copies
    private boolean srvCodex;
    private boolean srvRadar;
    private boolean srvReroll;
    private boolean canEditServer;

    // Dev tab state
    private int selectedRegionIdx = 0;
    private boolean confirmSoftReset = false;
    private String statusBanner = "";

    public WayfarerConfigScreen(Screen parent) {
        this(parent, TAB_EXPLORE);
    }

    public WayfarerConfigScreen(Screen parent, int initialTab) {
        super(Component.translatable("config.wayfarer_atlas.title"));
        this.parent = parent;
        this.activeTab = Math.max(0, Math.min(TAB_LABELS.length - 1, initialTab));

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

        int contentW = Math.min(440, this.width - 24);
        int left = (this.width - contentW) / 2;
        int colGap = 8;
        int colW = (contentW - colGap) / 2;

        // Top tab bar
        int tabCount = TAB_LABELS.length;
        int tabGap = 4;
        int tabW = (contentW - tabGap * (tabCount - 1)) / tabCount;
        int tabY = 26;
        for (int i = 0; i < tabCount; i++) {
            final int idx = i;
            String label = (i == this.activeTab ? "▸ " : "") + TAB_LABELS[i];
            Button tb = Button.builder(Component.literal(label), b -> {
                this.activeTab = idx;
                this.confirmSoftReset = false;
                this.statusBanner = "";
                this.init();
            }).bounds(left + i * (tabW + tabGap), tabY, tabW, 20).build();
            tb.active = (i != this.activeTab);
            this.addRenderableWidget(tb);
        }

        int bodyY = 56;
        switch (this.activeTab) {
            case TAB_EXPLORE -> buildExploreTab(left, bodyY, contentW, colW, colGap);
            case TAB_LOD -> buildLodTab(left, bodyY, contentW, colW, colGap);
            case TAB_REGION -> buildRegionTab(left, bodyY, contentW, colW, colGap);
            case TAB_CODEX -> buildCodexServerTab(left, bodyY, contentW, colW, colGap);
            case TAB_DEV -> buildDevTab(left, bodyY, contentW, colW, colGap);
            default -> buildExploreTab(left, bodyY, contentW, colW, colGap);
        }

        // Bottom bar
        int footY = this.height - 28;
        this.addRenderableWidget(Button.builder(
            Component.translatable("config.wayfarer_atlas.save"),
            b -> this.saveAndClose()
        ).bounds(this.width / 2 - 104, footY, 100, 20).build());

        this.addRenderableWidget(Button.builder(
            Component.translatable("config.wayfarer_atlas.cancel"),
            b -> this.onClose()
        ).bounds(this.width / 2 + 4, footY, 100, 20).build());
    }

    private void buildExploreTab(int left, int y, int w, int colW, int gap) {
        WayfarerClientConfig cfg = WayfarerClientConfig.get();
        int r = left + colW + gap;
        int row = 24;

        this.addRenderableWidget(Button.builder(
            Component.literal("自定义探索距离: " + onOff(cfg.enabled)),
            b -> { cfg.enabled = !cfg.enabled; WayfarerClientConfig.save(); this.init(); }
        ).bounds(left, y, colW, 20).build());

        this.addRenderableWidget(Button.builder(
            Component.literal("探索形状: " + (cfg.circular ? "圆形" : "方形")),
            b -> { cfg.circular = !cfg.circular; WayfarerClientConfig.save(); this.init(); }
        ).bounds(r, y, colW, 20).build());
        y += row;

        // Radius stepper
        this.addRenderableWidget(Button.builder(Component.literal("-"), b -> {
            cfg.radiusChunks = Math.max(WayfarerClientConfig.MIN_RADIUS_CHUNKS, cfg.radiusChunks - 1);
            WayfarerClientConfig.save();
            this.init();
        }).bounds(left, y, 22, 20).build());
        Button radLabel = Button.builder(
            Component.literal("探索半径: " + cfg.radiusChunks + " 区块 (" + (cfg.radiusChunks * 16) + "格)"),
            b -> {}
        ).bounds(left + 24, y, colW - 48, 20).build();
        radLabel.active = false;
        this.addRenderableWidget(radLabel);
        this.addRenderableWidget(Button.builder(Component.literal("+"), b -> {
            cfg.radiusChunks = Math.min(WayfarerClientConfig.MAX_RADIUS_CHUNKS, cfg.radiusChunks + 1);
            WayfarerClientConfig.save();
            this.init();
        }).bounds(left + colW - 22, y, 22, 20).build());

        this.addRenderableWidget(Button.builder(
            Component.literal("已探索区域刷新: " + onOff(cfg.allowExploredUpdates)),
            b -> { cfg.allowExploredUpdates = !cfg.allowExploredUpdates; WayfarerClientConfig.save(); this.init(); }
        ).bounds(r, y, colW, 20).build());
        y += row;

        this.addRenderableWidget(Button.builder(
            Component.literal("停留热力图: " + onOff(cfg.heatmapEnabled)),
            b -> {
                cfg.heatmapEnabled = !cfg.heatmapEnabled;
                WayfarerClientConfig.save();
                MapLayerConfig.get().syncFromExternalSettings();
                if (!cfg.heatmapEnabled) MapBackendRegistry.active().clearHeatmap();
                this.init();
            }
        ).bounds(left, y, colW, 20).build());

        // Heatmap opacity stepper
        this.addRenderableWidget(Button.builder(Component.literal("-"), b -> {
            cfg.heatmapOpacity = Math.max(WayfarerClientConfig.MIN_HEATMAP_OPACITY, cfg.heatmapOpacity - WayfarerClientConfig.HEATMAP_OPACITY_STEP);
            WayfarerClientConfig.save();
            MapLayerConfig.get().syncFromExternalSettings();
            this.init();
        }).bounds(r, y, 22, 20).build());
        Button opLbl = Button.builder(
            Component.literal("热力图透明度: " + cfg.heatmapOpacity + "%"),
            b -> {}
        ).bounds(r + 24, y, colW - 48, 20).build();
        opLbl.active = false;
        this.addRenderableWidget(opLbl);
        this.addRenderableWidget(Button.builder(Component.literal("+"), b -> {
            cfg.heatmapOpacity = Math.min(WayfarerClientConfig.MAX_HEATMAP_OPACITY, cfg.heatmapOpacity + WayfarerClientConfig.HEATMAP_OPACITY_STEP);
            WayfarerClientConfig.save();
            MapLayerConfig.get().syncFromExternalSettings();
            this.init();
        }).bounds(r + colW - 22, y, 22, 20).build());
        y += row;

        this.addRenderableWidget(Button.builder(
            Component.literal("显示区域边界线: " + onOff(cfg.showRegionBorderLines)),
            b -> { cfg.showRegionBorderLines = !cfg.showRegionBorderLines; WayfarerClientConfig.save(); this.init(); }
        ).bounds(left, y, colW, 20).build());

        this.addRenderableWidget(Button.builder(
            Component.literal("远景区域名水印: " + onOff(cfg.showRegionNameWatermarks)),
            b -> { cfg.showRegionNameWatermarks = !cfg.showRegionNameWatermarks; WayfarerClientConfig.save(); this.init(); }
        ).bounds(r, y, colW, 20).build());
        y += row + 6;

        // Secondary submenu button -> Legend & Map Layers Studio
        this.addRenderableWidget(Button.builder(
            Component.literal("打开二级菜单：图例与图层管理 →"),
            b -> Minecraft.getInstance().setScreen(new LegendLayersScreen(this))
        ).bounds(left, y, w, 20).build());
    }

    private void buildLodTab(int left, int y, int w, int colW, int gap) {
        WayfarerClientConfig cfg = WayfarerClientConfig.get();
        int r = left + colW + gap;
        int row = 24;

        // Leave 16px at top of tab body for live VRAM estimate line
        y += 16;

        this.addRenderableWidget(Button.builder(
            Component.literal("分级缓存防变云: " + onOff(cfg.cacheOptimizeEnabled)),
            b -> {
                cfg.cacheOptimizeEnabled = !cfg.cacheOptimizeEnabled;
                WayfarerClientConfig.save();
                MapBackendRegistry.active().applyCacheSettingsNow();
                this.init();
            }
        ).bounds(left, y, colW, 20).build());

        this.addRenderableWidget(Button.builder(
            Component.literal("安全自动回退: " + onOff(cfg.autoSafetyGuard)),
            b -> { cfg.autoSafetyGuard = !cfg.autoSafetyGuard; WayfarerClientConfig.save(); this.init(); }
        ).bounds(r, y, colW, 20).build());
        y += row;

        // Pinned LOD stepper (11 -> 2)
        this.addRenderableWidget(Button.builder(Component.literal("-"), b -> {
            cfg.pinnedMinLod = Math.max(WayfarerClientConfig.MIN_PINNED_LOD, cfg.pinnedMinLod - 1);
            WayfarerClientConfig.save();
            MapBackendRegistry.active().applyCacheSettingsNow();
            this.init();
        }).bounds(left, y, 22, 20).build());
        Button lodLbl = Button.builder(
            Component.literal("常驻底图: LOD " + cfg.pinnedMinLod + "~11"),
            b -> {}
        ).bounds(left + 24, y, colW - 48, 20).build();
        lodLbl.active = false;
        this.addRenderableWidget(lodLbl);
        this.addRenderableWidget(Button.builder(Component.literal("+"), b -> {
            cfg.pinnedMinLod = Math.min(WayfarerClientConfig.MAX_PINNED_LOD, cfg.pinnedMinLod + 1);
            WayfarerClientConfig.save();
            MapBackendRegistry.active().applyCacheSettingsNow();
            this.init();
        }).bounds(left + colW - 22, y, 22, 20).build());

        // Streaming tiles cap stepper
        this.addRenderableWidget(Button.builder(Component.literal("-"), b -> {
            cfg.maxStreamingTiles = Math.max(WayfarerClientConfig.MIN_STREAMING_TILES,
                cfg.maxStreamingTiles - WayfarerClientConfig.STREAMING_TILES_STEP);
            WayfarerClientConfig.save();
            this.init();
        }).bounds(r, y, 22, 20).build());
        Button capLbl = Button.builder(
            Component.literal("流式上限: " + cfg.maxStreamingTiles + " 瓦片"),
            b -> {}
        ).bounds(r + 24, y, colW - 48, 20).build();
        capLbl.active = false;
        this.addRenderableWidget(capLbl);
        this.addRenderableWidget(Button.builder(Component.literal("+"), b -> {
            cfg.maxStreamingTiles = Math.min(WayfarerClientConfig.MAX_STREAMING_TILES,
                cfg.maxStreamingTiles + WayfarerClientConfig.STREAMING_TILES_STEP);
            WayfarerClientConfig.save();
            this.init();
        }).bounds(r + colW - 22, y, 22, 20).build());
        y += row;

        this.addRenderableWidget(Button.builder(
            Component.literal("GPU 压缩(DXT5): " + onOff(cfg.gpuTextureCompression)),
            b -> {
                cfg.gpuTextureCompression = !cfg.gpuTextureCompression;
                WayfarerClientConfig.save();
                MapBackendRegistry.active().applyCacheSettingsNow();
                this.init();
            }
        ).bounds(left, y, colW, 20).build());

        this.addRenderableWidget(Button.builder(
            Component.literal("仅压缩概览层(LOD≥1): " + onOff(cfg.gpuCompressOverviewOnly)),
            b -> {
                cfg.gpuCompressOverviewOnly = !cfg.gpuCompressOverviewOnly;
                WayfarerClientConfig.save();
                MapBackendRegistry.active().applyCacheSettingsNow();
                this.init();
            }
        ).bounds(r, y, colW, 20).build());
        y += row + 6;

        this.addRenderableWidget(Button.builder(
            Component.literal("一键检测硬件并应用推荐配置"),
            b -> {
                this.statusBanner = MapBackendRegistry.active().autoTuneHardware();
                this.init();
            }
        ).bounds(left, y, w, 20).build());
    }

    private void buildRegionTab(int left, int y, int w, int colW, int gap) {
        WayfarerClientConfig cfg = WayfarerClientConfig.get();
        int r = left + colW + gap;
        int row = 24;

        this.addRenderableWidget(Button.builder(
            Component.literal("区域全开放系统: " + onOff(cfg.regionSystemEnabled)),
            b -> { cfg.regionSystemEnabled = !cfg.regionSystemEnabled; WayfarerClientConfig.save(); this.init(); }
        ).bounds(left, y, colW, 20).build());

        this.addRenderableWidget(Button.builder(
            Component.literal("32格平滑边界羽化: " + onOff(cfg.smoothRegionBorderMask)),
            b -> {
                cfg.smoothRegionBorderMask = !cfg.smoothRegionBorderMask;
                WayfarerClientConfig.save();
                MapLayerConfig.get().syncFromExternalSettings();
                this.init();
            }
        ).bounds(r, y, colW, 20).build());
        y += row;

        this.addRenderableWidget(Button.builder(
            Component.literal("单人后台渐进暗烘: " + onOff(cfg.backgroundPrebakeEnabled)),
            b -> { cfg.backgroundPrebakeEnabled = !cfg.backgroundPrebakeEnabled; WayfarerClientConfig.save(); this.init(); }
        ).bounds(left, y, colW, 20).build());

        this.addRenderableWidget(Button.builder(
            Component.literal("预烘文件随存档保存: " + onOff(cfg.prebakeInWorldSave)),
            b -> { cfg.prebakeInWorldSave = !cfg.prebakeInWorldSave; WayfarerClientConfig.save(); this.init(); }
        ).bounds(r, y, colW, 20).build());
        y += row;

        this.addRenderableWidget(Button.builder(
            Component.literal("区域解锁电影演出: " + onOff(cfg.unlockCinematicEnabled)),
            b -> { cfg.unlockCinematicEnabled = !cfg.unlockCinematicEnabled; WayfarerClientConfig.save(); this.init(); }
        ).bounds(left, y, colW, 20).build());

        this.addRenderableWidget(Button.builder(
            Component.literal("首次传送触发拦截: " + onOff(cfg.interceptFirstFunctionWarp)),
            b -> { cfg.interceptFirstFunctionWarp = !cfg.interceptFirstFunctionWarp; WayfarerClientConfig.save(); this.init(); }
        ).bounds(r, y, colW, 20).build());
        y += row + 6;

        this.addRenderableWidget(Button.builder(
            Component.literal("热重载外部地图包 (区域 / 图钉 / 图标 / 演出)"),
            b -> {
                Minecraft mc = Minecraft.getInstance();
                Path worldDir = (mc.isLocalServer() && mc.getSingleplayerServer() != null)
                    ? mc.getSingleplayerServer().getWorldPath(LevelResource.ROOT)
                    : null;
                RegionRegistry.reload(worldDir);
                CinematicThemeConfig.reload(worldDir);
                JsonPinRegistry.reload(worldDir);
                ExternalIconLoader.reload(worldDir);
                this.statusBanner = "已热重载外部地图包配置（当前维度区域数: " + currentRegions().size() + "）";
                this.init();
            }
        ).bounds(left, y, w, 20).build());
    }

    private void buildCodexServerTab(int left, int y, int w, int colW, int gap) {
        WayfarerClientConfig cfg = WayfarerClientConfig.get();
        int r = left + colW + gap;
        int row = 24;

        this.addRenderableWidget(Button.builder(
            Component.literal("防剧透模式: " + cfg.uncompletedSpoilerMode),
            b -> {
                cfg.uncompletedSpoilerMode = switch (cfg.uncompletedSpoilerMode) {
                    case "NONE" -> "HINT";
                    case "HINT" -> "GUIDE";
                    default -> "NONE";
                };
                WayfarerClientConfig.save();
                this.init();
            }
        ).bounds(left, y, colW, 20).build());

        this.addRenderableWidget(Button.builder(
            Component.literal("剧透显示未解锁图标: " + onOff(cfg.revealLockedIcons)),
            b -> { cfg.revealLockedIcons = !cfg.revealLockedIcons; WayfarerClientConfig.save(); this.init(); }
        ).bounds(r, y, colW, 20).build());
        y += row;

        this.addRenderableWidget(Button.builder(
            Component.literal("坐标显示: " + ("FOUND_ONLY".equals(cfg.coordinateDisplayMode) ? "仅已发现" : "隐藏")),
            b -> {
                cfg.coordinateDisplayMode = "FOUND_ONLY".equals(cfg.coordinateDisplayMode) ? "HIDDEN" : "FOUND_ONLY";
                WayfarerClientConfig.save();
                this.init();
            }
        ).bounds(left, y, colW, 20).build());

        this.addRenderableWidget(Button.builder(
            Component.literal("显示发现地点: " + onOff(cfg.showFoundLocation)),
            b -> { cfg.showFoundLocation = !cfg.showFoundLocation; WayfarerClientConfig.save(); this.init(); }
        ).bounds(r, y, colW, 20).build());
        y += row;

        this.addRenderableWidget(Button.builder(
            Component.literal("背包入口按钮: " + onOff(cfg.showInventoryButton)),
            b -> { cfg.showInventoryButton = !cfg.showInventoryButton; WayfarerClientConfig.save(); this.init(); }
        ).bounds(left, y, colW, 20).build());

        this.addRenderableWidget(Button.builder(
            Component.literal("暂停菜单入口: " + onOff(cfg.showPauseMenuButton)),
            b -> { cfg.showPauseMenuButton = !cfg.showPauseMenuButton; WayfarerClientConfig.save(); this.init(); }
        ).bounds(r, y, colW, 20).build());
        y += row + 10;

        // Server feature toggles
        Button bCodex = Button.builder(
            Component.literal("服务端·旅者行记: " + onOff(this.srvCodex)),
            b -> { this.srvCodex = !this.srvCodex; this.init(); }
        ).bounds(left, y, colW, 20).build();
        bCodex.active = this.canEditServer;
        this.addRenderableWidget(bCodex);

        Button bRadar = Button.builder(
            Component.literal("服务端·寻书雷达: " + onOff(this.srvRadar)),
            b -> { this.srvRadar = !this.srvRadar; this.init(); }
        ).bounds(r, y, colW, 20).build();
        bRadar.active = this.canEditServer;
        this.addRenderableWidget(bRadar);
        y += row;

        Button bReroll = Button.builder(
            Component.literal("服务端·村民刷交易: " + onOff(this.srvReroll)),
            b -> { this.srvReroll = !this.srvReroll; this.init(); }
        ).bounds(left, y, colW, 20).build();
        bReroll.active = this.canEditServer;
        this.addRenderableWidget(bReroll);

        this.addRenderableWidget(Button.builder(
            Component.literal("打开旅者行记界面 →"),
            b -> WayfarerAtlasClientMod.openCodex(Minecraft.getInstance())
        ).bounds(r, y, colW, 20).build());
    }

    private void buildDevTab(int left, int y, int w, int colW, int gap) {
        WayfarerClientConfig cfg = WayfarerClientConfig.get();
        int r = left + colW + gap;
        int row = 24;

        // 1. Force single LOD selector (blocks all other LODs & stand-ins!)
        this.addRenderableWidget(Button.builder(Component.literal("◀"), b -> {
            cfg.devForcedLod = cfg.devForcedLod <= -1 ? 11 : cfg.devForcedLod - 1;
            WayfarerClientConfig.save();
            MapBackendRegistry.active().applyCacheSettingsNow();
            this.statusBanner = cfg.devForcedLod < 0
                ? "已恢复自动多级 LOD 渲染"
                : "已锁定仅渲染 LOD " + cfg.devForcedLod + "（已拦截其他层级干扰）";
            this.init();
        }).bounds(left, y, 22, 20).build());

        String forcedText = cfg.devForcedLod < 0 ? "强制单一LOD: 自动(关闭)" : ("强制单一LOD: 仅 LOD " + cfg.devForcedLod);
        Button lodDisplay = Button.builder(Component.literal(forcedText), b -> {
            cfg.devForcedLod = -1;
            WayfarerClientConfig.save();
            MapBackendRegistry.active().applyCacheSettingsNow();
            this.statusBanner = "已重置为自动 LOD";
            this.init();
        }).bounds(left + 24, y, colW - 48, 20).build();
        this.addRenderableWidget(lodDisplay);

        this.addRenderableWidget(Button.builder(Component.literal("▶"), b -> {
            cfg.devForcedLod = cfg.devForcedLod >= 11 ? -1 : cfg.devForcedLod + 1;
            WayfarerClientConfig.save();
            MapBackendRegistry.active().applyCacheSettingsNow();
            this.statusBanner = cfg.devForcedLod < 0
                ? "已恢复自动多级 LOD 渲染"
                : "已锁定仅渲染 LOD " + cfg.devForcedLod + "（已拦截其他层级干扰）";
            this.init();
        }).bounds(left + colW - 22, y, 22, 20).build());

        // 2. One-click disable fog
        this.addRenderableWidget(Button.builder(
            Component.literal("一键关闭迷雾: " + (cfg.devDisableFog ? "已关闭(透视)" : "正常迷雾")),
            b -> {
                cfg.devDisableFog = !cfg.devDisableFog;
                WayfarerClientConfig.save();
                MapBackendRegistry.active().applyCacheSettingsNow();
                this.statusBanner = cfg.devDisableFog ? "已关闭地图迷雾（不破坏原有探索进度）" : "已恢复正常迷雾显示";
                this.init();
            }
        ).bounds(r, y, colW, 20).build());
        y += row + 4;

        // 3. Region selector + one-click unlock
        List<RegionGridIndex.CompiledRegion> regions = currentRegions();
        if (!regions.isEmpty()) {
            this.selectedRegionIdx = Math.floorMod(this.selectedRegionIdx, regions.size());
        } else {
            this.selectedRegionIdx = 0;
        }
        RegionGridIndex.CompiledRegion sel = regions.isEmpty() ? null : regions.get(this.selectedRegionIdx);
        ExploredChunkStore store = ExploredChunkStore.active();

        this.addRenderableWidget(Button.builder(Component.literal("◀"), b -> {
            if (!regions.isEmpty()) {
                this.selectedRegionIdx = Math.floorMod(this.selectedRegionIdx - 1, regions.size());
                this.init();
            }
        }).bounds(left, y, 24, 20).build());

        String regLabel;
        if (sel == null) {
            regLabel = "当前维度未加载区域 (请检查 config/wayfarer_atlas/regions/)";
        } else {
            boolean unlocked = store != null && store.isRegionUnlocked(sel.definition().id);
            regLabel = "[" + (this.selectedRegionIdx + 1) + "/" + regions.size() + "] "
                + sel.definition().name + " (" + (unlocked ? "已解锁" : "未解锁") + ")";
        }
        Button regBox = Button.builder(Component.literal(regLabel), b -> {}).bounds(left + 26, y, w - 52, 20).build();
        regBox.active = false;
        this.addRenderableWidget(regBox);

        this.addRenderableWidget(Button.builder(Component.literal("▶"), b -> {
            if (!regions.isEmpty()) {
                this.selectedRegionIdx = Math.floorMod(this.selectedRegionIdx + 1, regions.size());
                this.init();
            }
        }).bounds(left + w - 24, y, 24, 20).build());
        y += row;

        Button unlockQuiet = Button.builder(
            Component.literal("解锁所选区域 (无演出)"),
            b -> unlockSelectedRegion(sel, false)
        ).bounds(left, y, colW, 20).build();
        unlockQuiet.active = (sel != null);
        this.addRenderableWidget(unlockQuiet);

        Button unlockCine = Button.builder(
            Component.literal("解锁所选区域 (播电影演出)"),
            b -> unlockSelectedRegion(sel, true)
        ).bounds(r, y, colW, 20).build();
        unlockCine.active = (sel != null);
        this.addRenderableWidget(unlockCine);
        y += row;

        Button unlockAll = Button.builder(
            Component.literal("一键解锁当前维度全部区域"),
            b -> {
                String dim = currentDimension();
                if (dim == null || regions.isEmpty()) return;
                int cnt = 0;
                for (RegionGridIndex.CompiledRegion cr : regions) {
                    if (RegionUnlockApi.unlockRegionClient(dim, cr.definition().id, null, false)) {
                        cnt++;
                    }
                }
                this.statusBanner = "已触发解锁全部 " + cnt + " 个区域";
                this.init();
            }
        ).bounds(left, y, colW, 20).build();
        unlockAll.active = !regions.isEmpty();
        this.addRenderableWidget(unlockAll);

        // 4. Non-destructive soft reset (marks all explored/regions unexplored WITHOUT deleting .omt files!)
        String resetLabel = this.confirmSoftReset
            ? "确认重置？(再次点击执行，不删文件)"
            : "标记全部未探索 (不删地图文件)";
        this.addRenderableWidget(Button.builder(
            Component.literal(resetLabel),
            b -> {
                if (!this.confirmSoftReset) {
                    this.confirmSoftReset = true;
                    this.statusBanner = "再次点击确认：将清空探索与区域解锁标记，完整保留所有地图与预烘文件";
                    this.init();
                    return;
                }
                this.confirmSoftReset = false;
                performNonDestructiveReset();
                this.init();
            }
        ).bounds(r, y, colW, 20).build());
        y += row + 4;

        // 5. Quick preview / cancel cinematic
        this.addRenderableWidget(Button.builder(
            Component.literal("打开全屏地图预览 →"),
            b -> {
                if (MapBackendRegistry.hasMapBackend()) {
                    MapBackendRegistry.active().openMapScreen();
                } else {
                    this.statusBanner = "未检测到地图后端模组";
                }
            }
        ).bounds(left, y, colW, 20).build());

        this.addRenderableWidget(Button.builder(
            Component.literal("停止当前演出动画"),
            b -> {
                UnlockCinematicController.cancel();
                this.statusBanner = "已停止当前演出";
            }
        ).bounds(r, y, colW, 20).build());
    }

    private void unlockSelectedRegion(RegionGridIndex.CompiledRegion sel, boolean playCinematic) {
        String dim = currentDimension();
        if (sel == null || dim == null) return;
        if (playCinematic) {
            this.onClose();
        }
        Minecraft mc = Minecraft.getInstance();
        MinecraftServer sp = mc.getSingleplayerServer();
        if (sp != null && mc.player != null) {
            ServerPlayer spPlayer = sp.getPlayerList().getPlayer(mc.player.getUUID());
            RegionUnlockApi.unlockRegionServer(sp, spPlayer, dim, sel.definition().id, sel.effectiveAnchor(), playCinematic);
        } else {
            RegionUnlockApi.unlockRegionClient(dim, sel.definition().id, sel.effectiveAnchor(), playCinematic);
        }
        this.statusBanner = "已解锁区域: " + sel.definition().name;
        if (!playCinematic) {
            this.init();
        }
    }

    private void performNonDestructiveReset() {
        ExploredChunkStore store = ExploredChunkStore.active();
        if (store != null) {
            store.resetAllExploredAndRegions();
        }
        Minecraft mc = Minecraft.getInstance();
        MinecraftServer sp = mc.getSingleplayerServer();
        String dim = currentDimension();
        if (sp != null && mc.player != null) {
            ServerRegionManager mgr = ServerRegionManager.get();
            ServerPlayer spPlayer = sp.getPlayerList().getPlayer(mc.player.getUUID());
            if (mgr != null && spPlayer != null) {
                mgr.resetUnlockedForPlayer(spPlayer, dim);
            }
        }
        MapBackendRegistry.active().clearHeatmap();
        MapBackendRegistry.active().applyCacheSettingsNow();
        this.statusBanner = "已将全部区域与区块软重置为未探索（磁盘 .omt 与预烘文件零删除）";
    }

    private List<RegionGridIndex.CompiledRegion> currentRegions() {
        String dim = currentDimension();
        return dim == null ? List.of() : RegionRegistry.indexFor(dim).regions();
    }

    private String currentDimension() {
        Minecraft mc = Minecraft.getInstance();
        return mc.level != null ? mc.level.dimension().location().toString() : null;
    }

    @Override
    public void render(GuiGraphics ctx, int mouseX, int mouseY, float delta) {
        this.renderBackground(ctx);
        ctx.drawCenteredString(this.font, this.title, this.width / 2, 10, 0xFFFFFF);

        int contentW = Math.min(440, this.width - 24);
        int left = (this.width - contentW) / 2;

        if (this.activeTab == TAB_LOD) {
            String vram = MapBackendRegistry.active().vramEstimateSummary();
            if (!vram.isEmpty()) {
                ctx.drawCenteredString(this.font, vram, this.width / 2, 56, 0x99E6FF);
            }
        } else if (this.activeTab == TAB_REGION) {
            String info = "当前维度区域: " + currentRegions().size()
                + " · 后台预烘: " + MapBackendRegistry.active().prebakeProgressSummary();
            ctx.drawCenteredString(this.font, info, this.width / 2, this.height - 54, 0xCCCCCC);
        } else if (this.activeTab == TAB_CODEX && !this.canEditServer) {
            ctx.drawCenteredString(this.font, Component.translatable("config.wayfarer_atlas.server_readonly"),
                this.width / 2, 130, 0xAAAAAA);
        } else if (this.activeTab == TAB_DEV) {
            String info = "后端: " + MapBackendRegistry.active().displayName()
                + " · 预烘: " + MapBackendRegistry.active().prebakeProgressSummary();
            ctx.drawCenteredString(this.font, info, this.width / 2, this.height - 56, 0xAADDFF);
        }

        if (!this.statusBanner.isEmpty()) {
            ctx.drawCenteredString(this.font, this.statusBanner, this.width / 2, this.height - 42, 0xFFE680);
        }

        // Subtle divider below tab bar
        ctx.fill(left, 49, left + contentW, 50, 0x55FFFFFF);

        super.render(ctx, mouseX, mouseY, delta);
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
        if (this.minecraft != null) {
            this.minecraft.setScreen(this.parent);
        }
    }

    private static String onOff(boolean v) {
        return v ? "开" : "关";
    }
}
