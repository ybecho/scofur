package dev.wayfareratlas.backend.diorama;

import dev.diorama.MapScreen;
import dev.diorama.MapSession;
import dev.diorama.Projection;
import dev.diorama.Settings;
import dev.diorama.bake.TileKey;
import dev.diorama.data.TileStore;
import dev.diorama.render.MapLevel;
import dev.wayfareratlas.api.MapBackend;
import dev.wayfareratlas.api.MapBackendRegistry;
import dev.wayfareratlas.config.WayfarerClientConfig;
import dev.wayfareratlas.legend.MapLayerConfig;
import dev.wayfareratlas.region.ExploredChunkStore;
import dev.wayfareratlas.region.RegionGridIndex;
import java.nio.file.Path;
import java.util.List;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.storage.LevelResource;

/**
 * Self-contained optional Diorama 0.16+ {@link MapBackend} adapter.
 *
 * <p>Only instantiated and registered when {@code FabricLoader.getInstance().isModLoaded("diorama")}
 * is true; the rest of Wayfarer Atlas never imports Diorama directly.
 */
public final class DioramaMapBackend implements MapBackend {
    public static final String FOLDER_DIORAMA_MARKERS = "diorama_markers";
    public static final String FOLDER_DIORAMA_OVERLAYS = "diorama_overlays";

    public static final String LAYER_DEATHS = "diorama_deaths";
    public static final String LAYER_BEDS = "diorama_beds";
    public static final String LAYER_PORTALS = "diorama_portals";
    public static final String LAYER_DRAWINGS = "diorama_drawings";
    public static final String LAYER_WORLD_BORDER = "diorama_world_border";
    public static final String LAYER_CLAIMS = "diorama_claims";
    public static final String LAYER_SLIME_CHUNKS = "diorama_slime_chunks";
    public static final String LAYER_CHUNK_GRID = "diorama_chunk_grid";

    private static volatile double[] pendingFocus; // {centerU, centerV, zoom}

    private DioramaMapBackend() {}

    /** Registers this backend if Diorama is installed. Safe to call unconditionally on client init. */
    public static void registerIfPresent() {
        if (!FabricLoader.getInstance().isModLoaded("diorama")) {
            return;
        }
        ExploredChunkStore.setChunkDwellListener(HeatmapCache::invalidateChunk);
        MapBackendRegistry.register(new DioramaMapBackend());
    }

    public static double[] consumePendingFocus() {
        double[] f = pendingFocus;
        pendingFocus = null;
        return f;
    }

    @Override
    public String id() {
        return "diorama";
    }

    @Override
    public String displayName() {
        return "Diorama Map";
    }

    @Override
    public boolean isAvailable() {
        return FabricLoader.getInstance().isModLoaded("diorama");
    }

    @Override
    public void openMapScreen() {
        Minecraft.getInstance().setScreen(new MapScreen());
    }

    @Override
    public boolean isMapScreenOpen() {
        return Minecraft.getInstance().screen instanceof MapScreen;
    }

    @Override
    public boolean focusMapOn(String dimension, double x, double y, double z) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return false;
        double u = Projection.u(x, z);
        double v = Projection.v(x, y, z);
        pendingFocus = new double[] {u, v, 0.55};
        mc.setScreen(new MapScreen());
        return true;
    }

    @Override
    public double projectU(double worldX, double worldZ) {
        return Projection.u(worldX, worldZ);
    }

    @Override
    public double projectV(double worldX, double worldY, double worldZ) {
        return Projection.v(worldX, worldY, worldZ);
    }

    @Override
    public void onRegionUnlocked(
        RegionGridIndex index,
        RegionGridIndex.CompiledRegion region,
        List<RegionGridIndex.CompiledRegion> allUnlocked
    ) {
        MapSession session = MapSession.get();
        if (session == null || session.map() == null) return;
        MapLevel map = session.map();
        TileStore liveStore = map.savedMap();
        if (liveStore == null) return;
        Minecraft mc = Minecraft.getInstance();
        Path worldDir = mc.getSingleplayerServer() != null
            ? mc.getSingleplayerServer().getWorldPath(LevelResource.ROOT)
            : null;
        String dim = mc.level != null ? mc.level.dimension().location().toString() : "minecraft:overworld";
        PrebakedTileMerger.mergeRegionFromPackAsync(
            map, liveStore, worldDir, dim, index, region, allUnlocked, AtlasTilePolicy.overviewBaseLod()
        );
    }

    @Override
    public void installSyncedTileBytes(String dimension, int lod, int tileU, int tileV, byte[] bytes) {
        MapSession session = MapSession.get();
        if (session == null || session.map() == null) return;
        MapLevel map = session.map();
        TileStore liveStore = map.savedMap();
        if (liveStore != null) {
            PrebakedTileMerger.installSyncedTileBytes(map, liveStore, new TileKey(TileKey.SURFACE, tileU, tileV, lod), bytes);
        }
    }

    @Override
    public void applyCacheSettingsNow() {
        Minecraft mc = Minecraft.getInstance();
        Path worldDir = mc.getSingleplayerServer() != null
            ? mc.getSingleplayerServer().getWorldPath(LevelResource.ROOT)
            : null;
        String dim = mc.level != null ? mc.level.dimension().location().toString() : "minecraft:overworld";
        NativePrebakePacker.refreshPackTileIndex(worldDir, dim);

        MapSession session = MapSession.get();
        if (session != null && session.map() != null) {
            // If a map pack was installed or base LOD changed, auto-merge already-unlocked regions immediately
            TileStore liveStore = session.map().savedMap();
            ExploredChunkStore explored = ExploredChunkStore.active();
            RegionGridIndex idx = dev.wayfareratlas.region.RegionRegistry.indexFor(dim);
            int baseLod = AtlasTilePolicy.overviewBaseLod();
            if (liveStore != null && explored != null && !idx.isEmpty()
                && !NativePrebakePacker.packBaseTiles(dim, baseLod).isEmpty()) {
                java.util.List<RegionGridIndex.CompiledRegion> unlocked = new java.util.ArrayList<>();
                for (String id : explored.unlockedRegionsSnapshot()) {
                    RegionGridIndex.CompiledRegion cr = idx.get(id);
                    if (cr != null) unlocked.add(cr);
                }
                for (RegionGridIndex.CompiledRegion reg : unlocked) {
                    PrebakedTileMerger.mergeRegionFromPackAsync(
                        session.map(), liveStore, worldDir, dim, idx, reg, unlocked, baseLod
                    );
                }
            }
            if ((Object) session.map() instanceof MapLevelBridge bridge) {
                bridge.der$applyCacheSettingsNow();
            }
        }
    }

    @Override
    public void clearHeatmap() {
        HeatmapCache.clear();
    }

    @Override
    public String autoTuneHardware() {
        HardwareProfiler.probe();
        HardwareProfiler.RecommendedSettings rec = HardwareProfiler.applyRecommended(WayfarerClientConfig.get());
        this.applyCacheSettingsNow();
        return rec.reason();
    }

    @Override
    public String vramEstimateSummary() {
        WayfarerClientConfig cfg = WayfarerClientConfig.get();
        HardwareProfiler.UsageEstimate est = HardwareProfiler.estimate(cfg);
        return String.format("12K 预估显存: %.0f MB [%s] · DXT5: %s",
            est.totalVramMb(), est.risk(),
            CompressedTileTextures.isSupported() ? "支持" : "标准RGBA8");
    }

    @Override
    public String prebakeProgressSummary() {
        return availablePackLodsSummary();
    }

    @Override
    public String availablePackLodsSummary() {
        Minecraft mc = Minecraft.getInstance();
        Path worldDir = mc.getSingleplayerServer() != null
            ? mc.getSingleplayerServer().getWorldPath(LevelResource.ROOT)
            : null;
        String dim = mc.level != null ? mc.level.dimension().location().toString() : "minecraft:overworld";
        return NativePrebakePacker.availablePackLodsSummary(worldDir, dim);
    }

    @Override
    public boolean hasPackBaseLod(int lod) {
        Minecraft mc = Minecraft.getInstance();
        String dim = mc.level != null ? mc.level.dimension().location().toString() : "minecraft:overworld";
        return !NativePrebakePacker.packBaseTiles(dim, lod).isEmpty();
    }

    @Override
    public PrebakeStatus batchPrebakeStatus() {
        return NativePrebakePacker.status();
    }

    @Override
    public boolean startBatchLodPrebake(int lod, boolean overwriteExisting) {
        return NativePrebakePacker.startOfflinePack(lod, null);
    }

    @Override
    public boolean startOfflineBasePack(int minLod, String singleRegionIdOrNull) {
        return NativePrebakePacker.startOfflinePack(minLod, singleRegionIdOrNull);
    }

    @Override
    public void togglePauseBatchPrebake() {
        NativePrebakePacker.togglePause();
    }

    @Override
    public void cancelBatchPrebake() {
        NativePrebakePacker.cancel();
    }

    @Override
    public void registerNativeLegendLayers(MapLayerConfig cfg) {
        cfg.registerExtensionFolder(FOLDER_DIORAMA_MARKERS, "地图后端标记点", 0xF5B942);
        cfg.registerExtensionFolder(FOLDER_DIORAMA_OVERLAYS, "地图后端地形叠加层", 0x6BE08A);

        cfg.registerBackendLayer(MapLayerConfig.LAYER_BACKEND_WAYPOINTS, "自定义路径点", FOLDER_DIORAMA_MARKERS, "waypoint", true, 68);
        cfg.registerBackendLayer(LAYER_DEATHS, "死亡位置标记", FOLDER_DIORAMA_MARKERS, "death", true, 66);
        cfg.registerBackendLayer(LAYER_BEDS, "床 / 重生点标记", FOLDER_DIORAMA_MARKERS, "bed", true, 64);
        cfg.registerBackendLayer(LAYER_PORTALS, "传送门标记", FOLDER_DIORAMA_MARKERS, "portal", false, 62);
        cfg.registerBackendLayer(MapLayerConfig.LAYER_BACKEND_RADAR, "玩家与生物雷达", FOLDER_DIORAMA_MARKERS, "radar", true, 50);

        cfg.registerBackendLayer(LAYER_DRAWINGS, "地图手绘批注", FOLDER_DIORAMA_OVERLAYS, "drawing", true, 40);
        cfg.registerBackendLayer(LAYER_WORLD_BORDER, "世界边界线", FOLDER_DIORAMA_OVERLAYS, "world_border", true, 32);
        cfg.registerBackendLayer(LAYER_CLAIMS, "领地声明区块", FOLDER_DIORAMA_OVERLAYS, "claim", true, 22);
        cfg.registerBackendLayer(LAYER_SLIME_CHUNKS, "史莱姆区块", FOLDER_DIORAMA_OVERLAYS, "slime", false, 18);
        cfg.registerBackendLayer(LAYER_CHUNK_GRID, "区块网格线", FOLDER_DIORAMA_OVERLAYS, "grid", false, 15);
    }

    @Override
    public void syncNativeLegendFromBackend(MapLayerConfig cfg) {
        Settings s = Settings.get();
        cfg.setLocalVisible(MapLayerConfig.LAYER_BACKEND_WAYPOINTS, s.waypointsOnMap);
        cfg.setLocalVisible(LAYER_DEATHS, s.deathMarkers);
        cfg.setLocalVisible(LAYER_BEDS, s.bedMarkers);
        cfg.setLocalVisible(LAYER_PORTALS, s.portalMarkers);
        cfg.setLocalVisible(MapLayerConfig.LAYER_BACKEND_RADAR, s.radarOnMap);
        cfg.setLocalVisible(LAYER_DRAWINGS, s.drawings != Settings.DrawingsShown.OFF);
        cfg.setLocalVisible(LAYER_WORLD_BORDER, s.worldBorder != Settings.WorldBorderShown.OFF);
        cfg.setLocalVisible(LAYER_CLAIMS, s.claims != Settings.ClaimsShown.OFF);
        cfg.setLocalVisible(LAYER_SLIME_CHUNKS, s.slimeChunks);
        cfg.setLocalVisible(LAYER_CHUNK_GRID, s.chunkGrid);
    }

    @Override
    public void applyNativeLegendToBackend(MapLayerConfig cfg, MapLayerConfig.LayerEntry entry) {
        boolean eff = cfg.isEffectiveVisible(entry);
        Settings s = Settings.get();
        boolean changed = true;
        switch (entry.id) {
            case MapLayerConfig.LAYER_BACKEND_WAYPOINTS -> s.waypointsOnMap = eff;
            case LAYER_DEATHS -> s.deathMarkers = eff;
            case LAYER_BEDS -> s.bedMarkers = eff;
            case LAYER_PORTALS -> s.portalMarkers = eff;
            case MapLayerConfig.LAYER_BACKEND_RADAR -> s.radarOnMap = eff;
            case LAYER_DRAWINGS -> s.drawings = eff ? Settings.DrawingsShown.ALWAYS : Settings.DrawingsShown.OFF;
            case LAYER_WORLD_BORDER -> s.worldBorder = eff ? Settings.WorldBorderShown.ALWAYS : Settings.WorldBorderShown.OFF;
            case LAYER_CLAIMS -> s.claims = eff ? Settings.ClaimsShown.ALWAYS : Settings.ClaimsShown.OFF;
            case LAYER_SLIME_CHUNKS -> s.slimeChunks = eff;
            case LAYER_CHUNK_GRID -> s.chunkGrid = eff;
            default -> changed = false;
        }
        if (changed) {
            s.save();
        }
    }

    @Override
    public String statusSummary() {
        WayfarerClientConfig cfg = WayfarerClientConfig.get();
        HardwareProfiler.HardwareInfo hw = HardwareProfiler.current();
        HardwareProfiler.UsageEstimate est = HardwareProfiler.estimate(cfg);
        return String.format(
            "diorama(baseLOD=%d, stream=%d, theme=%s, est12K=%.0fMB[%s], DXT5=%s(%s))",
            cfg.packBaseMapLod, cfg.maxStreamingTiles, cfg.mapTheme,
            est.totalVramMb(), est.risk(),
            cfg.gpuTextureCompression, hw.compressionSupported() ? "ok" : "unsupported"
        );
    }
}
