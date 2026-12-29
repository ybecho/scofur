package dev.wayfareratlas.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.wayfareratlas.util.SafeFiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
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
    public int pinnedMinLod = 4;
    public int maxStreamingTiles = 256;
    public boolean gpuTextureCompression = false;
    public boolean gpuCompressOverviewOnly = true;
    public boolean autoSafetyGuard = true;
    public boolean hardwareInitialized = false;

    // --- Dwell Heatmap ---
    public boolean heatmapEnabled = false;
    public int heatmapOpacity = 55;
    public int heatmapResolution = 128;

    // --- Region Reveal, Pre-baking, Interceptors & Cinematic ---
    public boolean regionSystemEnabled = true;
    public boolean backgroundPrebakeEnabled = true;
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
