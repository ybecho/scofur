package dev.wayfareratlas.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.wayfareratlas.util.SafeFiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Persistent unified client configuration stored at {@code config/wayfarer_atlas/client.json}.
 * Pure-common (no client-only imports) so singleplayer integrated servers may inspect toggles safely.
 */
public final class WayfarerClientConfig {
    public static final int MIN_RADIUS_CHUNKS = 1;
    public static final int MAX_RADIUS_CHUNKS = 16;

    public static final int MIN_HEATMAP_OPACITY = 20;
    public static final int MAX_HEATMAP_OPACITY = 90;
    public static final int HEATMAP_OPACITY_STEP = 5;

    public static final int MIN_PINNED_LOD = 2;
    public static final int MAX_PINNED_LOD = 11;

    public static final int MIN_STREAMING_TILES = 64;
    public static final int MAX_STREAMING_TILES = 2048;
    public static final int STREAMING_TILES_STEP = 64;

    private static final Logger LOGGER = LoggerFactory.getLogger("wayfarer-atlas");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH = FabricLoader.getInstance()
        .getConfigDir()
        .resolve("wayfarer_atlas")
        .resolve("client.json");

    private static WayfarerClientConfig instance;

    // --- Exploration Rules ---
    public boolean enabled = true;
    public int radiusChunks = 1;
    public boolean circular = true;
    public boolean allowExploredUpdates = true;
    public boolean disableSavedChunkFill = true;

    // --- Tiered LOD Caching & GPU Compression (Map Backend) ---
    public boolean cacheOptimizeEnabled = true;
    public int pinnedMinLod = 3;
    public int maxStreamingTiles = 256;
    public boolean gpuTextureCompression = false;
    public boolean gpuCompressOverviewOnly = true;
    public boolean autoSafetyGuard = true;
    public boolean hardwareInitialized = false;

    // --- Dwell Heatmap ---
    public boolean heatmapEnabled = false;
    public int heatmapOpacity = 55;
    public int heatmapResolution = 128;

    // --- Region Reveal, Base Map LOD, Visual Theme, Interceptors & Cinematic ---
    public boolean regionSystemEnabled = true;
    /** Target base map LOD read from map pack prebake/ (1 = HD, 2 = Balanced, 3 = Lightweight). */
    public int packBaseMapLod = 3;
    /** Unified visual theme: VANILLA | SKYRIM | ELDEN_RING | STELLAR_BLADE */
    public String mapTheme = "VANILLA";
    /** Worker threads for native offline base-map packer (0 = auto max CPU cores). */
    public int packerThreads = 0;
    public boolean backgroundPrebakeEnabled = false;
    public boolean prebakeInWorldSave = true;
    public boolean unlockCinematicEnabled = true;
    public boolean interceptFirstFunctionWarp = true;
    public boolean smoothRegionBorderMask = true;
    public boolean showRegionBorderLines = false;
    public boolean showRegionNameWatermarks = true;

    // --- Developer & LOD Testing Tools ---
    /** When true, disables map fog & exploration visibility gating for inspection (non-destructive). */
    public boolean devDisableFog = false;
    /** -1 = automatic LOD; 0..11 = lock rendering exclusively to that single LOD level. */
    public int devForcedLod = -1;

    // --- Chronicle Codex UI & Spoiler Controls ---
    /** NONE | HINT | GUIDE */
    public String uncompletedSpoilerMode = "NONE";
    public boolean revealLockedIcons = false;
    /** HIDDEN | FOUND_ONLY */
    public String coordinateDisplayMode = "HIDDEN";
    public boolean showFoundLocation = true;
    public boolean showInventoryButton = false;
    public boolean showPauseMenuButton = false;
    public List<String> codexBookNames = new ArrayList<>(List.of("Wayfarer's Codex", "旅者行记"));

    // --- RPG Minimap Immersion (inspired by diorama-extras) ---
    /** When true, minimap only renders while the player carries a Wayfarer's Codex book in inventory. */
    public boolean minimapRequireCodex = false;
    /** When true, hides the minimap automatically while the F3 debug screen is open. */
    public boolean minimapHideOnF3 = true;

    // --- Fullscreen Map Adaptive Button Grid Layout ---
    public boolean customMapButtonLayout = true;
    public Map<String, MapButtonSlot> mapButtons = defaultMapButtons();

    // --- P1 Per-Region Persistent High-Res Pinning (regionId -> 0|1|2, absent/-1 = inherit) ---
    public Map<String, Integer> persistentHdRegions = new LinkedHashMap<>();

    public int effectiveRegionPinLod(String regionId, int jsonDefault) {
        if (this.persistentHdRegions != null && regionId != null && this.persistentHdRegions.containsKey(regionId)) {
            Integer v = this.persistentHdRegions.get(regionId);
            return v == null ? -1 : Math.max(-1, Math.min(2, v));
        }
        return jsonDefault < 0 ? -1 : Math.min(2, jsonDefault);
    }

    public void setRegionPinLod(String regionId, int lod) {
        if (regionId == null || regionId.isBlank()) return;
        if (this.persistentHdRegions == null) {
            this.persistentHdRegions = new LinkedHashMap<>();
        }
        if (lod < 0) {
            this.persistentHdRegions.remove(regionId);
        } else {
            this.persistentHdRegions.put(regionId, Math.min(2, lod));
        }
    }

    public static final class MapButtonSlot {
        public boolean visible;
        /** "RIGHT" (bottom-right grid) or "LEFT" (bottom-left grid). */
        public String corner;
        public int order;

        public MapButtonSlot() {
            this(true, "RIGHT", 0);
        }

        public MapButtonSlot(boolean visible, String corner, int order) {
            this.visible = visible;
            this.corner = corner;
            this.order = order;
        }
    }

    public static final String[] MAP_BUTTON_IDS = {
        "recenter", "facing", "zoomOut", "dayNight", "zoomIn", "legend", "draw", "export", "dimension", "go"
    };

    public static Map<String, MapButtonSlot> defaultMapButtons() {
        Map<String, MapButtonSlot> m = new LinkedHashMap<>();
        // Bottom-right 2-column grid (filled bottom-to-top, outer-to-inner)
        m.put("recenter",  new MapButtonSlot(true, "RIGHT", 0));
        m.put("facing",    new MapButtonSlot(true, "RIGHT", 1));
        m.put("zoomOut",   new MapButtonSlot(true, "RIGHT", 2));
        m.put("dayNight",  new MapButtonSlot(true, "RIGHT", 3));
        m.put("zoomIn",    new MapButtonSlot(true, "RIGHT", 4));
        m.put("legend",    new MapButtonSlot(true, "RIGHT", 5));
        m.put("draw",      new MapButtonSlot(true, "RIGHT", 6));
        m.put("export",    new MapButtonSlot(true, "RIGHT", 7));
        // Bottom-left 2-column grid
        m.put("dimension", new MapButtonSlot(true, "LEFT", 0));
        m.put("go",        new MapButtonSlot(true, "LEFT", 1));
        return m;
    }

    public MapButtonSlot buttonSlot(String id) {
        if (this.persistentHdRegions == null) {
            this.persistentHdRegions = new LinkedHashMap<>();
        }
        if (this.mapButtons == null) {
            this.mapButtons = defaultMapButtons();
        }
        MapButtonSlot slot = this.mapButtons.get(id);
        if (slot == null) {
            slot = defaultMapButtons().getOrDefault(id, new MapButtonSlot(true, "RIGHT", 99));
            this.mapButtons.put(id, slot);
        }
        return slot;
    }

    /** Resets one config category tab back to factory defaults (0..5). */
    public void resetTabDefaults(int tab) {
        WayfarerClientConfig def = new WayfarerClientConfig();
        switch (tab) {
            case 0 -> { // Explore & Gameplay (Tab 0 in v1.7.0)
                this.enabled = def.enabled;
                this.radiusChunks = def.radiusChunks;
                this.circular = def.circular;
                this.allowExploredUpdates = def.allowExploredUpdates;
                this.regionSystemEnabled = def.regionSystemEnabled;
                this.smoothRegionBorderMask = def.smoothRegionBorderMask;
                this.packBaseMapLod = def.packBaseMapLod;
            }
            case 1 -> { // UI & Display (Tab 1 in v1.7.0)
                this.mapTheme = def.mapTheme;
                this.heatmapEnabled = def.heatmapEnabled;
                this.heatmapOpacity = def.heatmapOpacity;
                this.showRegionBorderLines = def.showRegionBorderLines;
                this.showRegionNameWatermarks = def.showRegionNameWatermarks;
                this.minimapRequireCodex = def.minimapRequireCodex;
                this.minimapHideOnF3 = def.minimapHideOnF3;
                this.uncompletedSpoilerMode = def.uncompletedSpoilerMode;
                this.revealLockedIcons = def.revealLockedIcons;
                this.coordinateDisplayMode = def.coordinateDisplayMode;
                this.showFoundLocation = def.showFoundLocation;
                this.showInventoryButton = def.showInventoryButton;
                this.showPauseMenuButton = def.showPauseMenuButton;
                this.customMapButtonLayout = def.customMapButtonLayout;
                this.mapButtons = defaultMapButtons();
            }
            case 2 -> { // Dev & PC VRAM (Tab 2 in v1.7.0)
                this.devDisableFog = false;
                this.devForcedLod = -1;
                this.unlockCinematicEnabled = def.unlockCinematicEnabled;
                this.interceptFirstFunctionWarp = def.interceptFirstFunctionWarp;
                this.cacheOptimizeEnabled = def.cacheOptimizeEnabled;
                this.pinnedMinLod = def.pinnedMinLod;
                this.maxStreamingTiles = def.maxStreamingTiles;
                this.gpuTextureCompression = def.gpuTextureCompression;
                this.gpuCompressOverviewOnly = def.gpuCompressOverviewOnly;
                this.autoSafetyGuard = def.autoSafetyGuard;
                this.persistentHdRegions = new LinkedHashMap<>();
            }
            default -> {}
        }
        save();
    }

    public static WayfarerClientConfig get() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        if (Files.exists(CONFIG_PATH)) {
            try {
                String json = Files.readString(CONFIG_PATH);
                WayfarerClientConfig loaded = GSON.fromJson(json, WayfarerClientConfig.class);
                if (loaded != null) {
                    loaded.clamp();
                    instance = loaded;
                    return;
                }
            } catch (Exception e) {
                LOGGER.warn("Failed to read {}, using defaults", CONFIG_PATH, e);
            }
        }
        instance = new WayfarerClientConfig();
        save();
    }

    public static void save() {
        WayfarerClientConfig cfg = get();
        cfg.clamp();
        try {
            SafeFiles.atomicWriteString(CONFIG_PATH, GSON.toJson(cfg));
        } catch (IOException e) {
            LOGGER.warn("Failed to save {}", CONFIG_PATH, e);
        }
    }

    public void clamp() {
        this.radiusChunks = Math.max(MIN_RADIUS_CHUNKS, Math.min(MAX_RADIUS_CHUNKS, this.radiusChunks));
        this.heatmapOpacity = Math.max(MIN_HEATMAP_OPACITY, Math.min(MAX_HEATMAP_OPACITY, this.heatmapOpacity));
        this.pinnedMinLod = Math.max(MIN_PINNED_LOD, Math.min(MAX_PINNED_LOD, this.pinnedMinLod));
        this.maxStreamingTiles = Math.max(MIN_STREAMING_TILES, Math.min(MAX_STREAMING_TILES, this.maxStreamingTiles));
        this.heatmapResolution = this.heatmapResolution >= 256 ? 256 : 128;
        if (this.devForcedLod < -1) this.devForcedLod = -1;
        else if (this.devForcedLod > 11) this.devForcedLod = 11;
        if (this.uncompletedSpoilerMode == null) this.uncompletedSpoilerMode = "NONE";
        if (this.coordinateDisplayMode == null) this.coordinateDisplayMode = "HIDDEN";
        if (this.codexBookNames == null || this.codexBookNames.isEmpty()) {
            this.codexBookNames = new ArrayList<>(List.of("Wayfarer's Codex", "旅者行记"));
        }
        if (this.persistentHdRegions == null) {
            this.persistentHdRegions = new LinkedHashMap<>();
        }
        if (this.mapButtons == null) {
            this.mapButtons = defaultMapButtons();
        } else {
            Map<String, MapButtonSlot> defaults = defaultMapButtons();
            for (Map.Entry<String, MapButtonSlot> e : defaults.entrySet()) {
                MapButtonSlot cur = this.mapButtons.get(e.getKey());
                if (cur == null) {
                    this.mapButtons.put(e.getKey(), e.getValue());
                } else if (!"LEFT".equals(cur.corner) && !"RIGHT".equals(cur.corner)) {
                    cur.corner = e.getValue().corner;
                }
            }
        }
    }

    public boolean isWithinRadius(double playerX, double playerZ, int chunkX, int chunkZ) {
        int r = this.radiusChunks;
        int playerChunkX = ((int) Math.floor(playerX)) >> 4;
        int playerChunkZ = ((int) Math.floor(playerZ)) >> 4;
        if (chunkX == playerChunkX && chunkZ == playerChunkZ) {
            return true;
        }
        if (!this.circular) {
            return Math.abs(chunkX - playerChunkX) <= r && Math.abs(chunkZ - playerChunkZ) <= r;
        }
        double chunkCenterX = (chunkX << 4) + 8.0;
        double chunkCenterZ = (chunkZ << 4) + 8.0;
        double dx = chunkCenterX - playerX;
        double dz = chunkCenterZ - playerZ;
        double maxDist = r * 16.0;
        return (dx * dx + dz * dz) <= (maxDist * maxDist);
    }
}
