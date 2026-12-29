package dev.diorama.exploreradius;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Persistent client configuration stored at {@code config/diorama-explore-radius.json}.
 */
public final class ExploreConfig {
    public static final int MIN_RADIUS_CHUNKS = 1;
    public static final int MAX_RADIUS_CHUNKS = 16;

    public static final int MIN_HEATMAP_OPACITY = 20;
    public static final int MAX_HEATMAP_OPACITY = 90;
    public static final int HEATMAP_OPACITY_STEP = 5;

    /** Pinned overview floor LOD: 2 (finest, high VRAM) .. 11 (coarsest, tiny VRAM). */
    public static final int MIN_PINNED_LOD = 2;
    public static final int MAX_PINNED_LOD = 11;

    /** Streaming LRU pool cap for unpinned tiles (LOD < pinnedMinLod). */
    public static final int MIN_STREAMING_TILES = 64;
    public static final int MAX_STREAMING_TILES = 2048;
    public static final int STREAMING_TILES_STEP = 64;

    private static final Logger LOGGER = LoggerFactory.getLogger("diorama-explore-radius");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH = FabricLoader.getInstance()
        .getConfigDir()
        .resolve("diorama-explore-radius.json");

    private static ExploreConfig instance;

    // --- Exploration Rules ---
    /** Whether custom explore-radius filtering is active. */
    public boolean enabled = true;

    /** Exploration radius in chunks (1 chunk = 16 blocks). */
    public int radiusChunks = 1;

    /** True = accurate Euclidean circle; false = square Chebyshev chunk radius. */
    public boolean circular = true;

    /** Whether previously explored chunks inside render distance still update live. */
    public boolean allowExploredUpdates = true;

    /** Suppress Diorama's automatic world-save backfill into the visible map so locked regions stay fogged. */
    public boolean disableSavedChunkFill = true;

    // --- Tiered LOD Caching & GPU Compression ---
    /** Replaces Diorama's 3-minute tile eviction with tiered overview-pinned + streaming LRU cache. */
    public boolean cacheOptimizeEnabled = true;

    /**
     * Lowest LOD level pinned permanently in VRAM and prewarmed on world entry (2..11).
     * Tiles with {@code lod >= pinnedMinLod} never evict; tiles with {@code lod < pinnedMinLod} stream via LRU.
     */
    public int pinnedMinLod = 4;

    /** Maximum resident streaming (unpinned) tiles kept in VRAM via LRU (64..2048). */
    public int maxStreamingTiles = 256;

    /**
     * Legacy field retained for JSON backward compatibility; mapped into {@link #maxStreamingTiles}
     * only if an older config file didn't specify {@code maxStreamingTiles}.
     */
    public Integer maxCachedTiles;

    /** Optional GPU S3TC/DXT5 (BC3) texture compression for map tiles (75% VRAM reduction when supported). */
    public boolean gpuTextureCompression = false;

    /** When true, only overview tiles (LOD >= 1) use GPU compression while LOD 0 remains lossless RGBA8. */
    public boolean gpuCompressOverviewOnly = true;

    /** Automatically detects device memory/VRAM limits and safely falls back if settings are too aggressive. */
    public boolean autoSafetyGuard = true;

    /** Whether recommended hardware profile has already been evaluated once on first launch. */
    public boolean hardwareInitialized = false;

    // --- Dwell Heatmap ---
    /** Whether the 3D terrain-hugging dwell-time heatmap overlay (and hover tooltip) is shown. */
    public boolean heatmapEnabled = false;

    /** Heatmap overlay opacity in percent (20..90). */
    public int heatmapOpacity = 55;

    /** Heatmap texture edge resolution (128 or 256; 128 saves 94% VRAM vs 512). */
    public int heatmapResolution = 128;

    // --- Region Reveal, Silent Pre-baking & Cinematic ---
    /** Enables static region definitions, trigger evaluation framework, and region-wide reveal. */
    public boolean regionSystemEnabled = true;

    /**
     * In singleplayer, gradually pre-bakes unrendered world-save chunks into an isolated hidden cache
     * during gameplay (never twice) so unlocked regions reveal instantly without waiting.
     */
    public boolean backgroundPrebakeEnabled = true;

    /**
     * Store singleplayer pre-baked tiles and region progress inside the world save folder
     * ({@code saves/<world>/diorama_explore/}) so they travel with the save.
     */
    public boolean prebakeInWorldSave = true;

    /** Plays the Genshin-style world beam, rising camera, shockwave ring, and map fog-sweep unlock cinematic. */
    public boolean unlockCinematicEnabled = true;

    public static ExploreConfig get() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        if (Files.exists(CONFIG_PATH)) {
            try {
                String json = Files.readString(CONFIG_PATH);
                ExploreConfig loaded = GSON.fromJson(json, ExploreConfig.class);
                if (loaded != null) {
                    if (loaded.maxCachedTiles != null && !json.contains("\"maxStreamingTiles\"")) {
                        loaded.maxStreamingTiles = Math.min(512, Math.max(MIN_STREAMING_TILES, loaded.maxCachedTiles / 2));
                    }
                    loaded.maxCachedTiles = null;
                    loaded.clamp();
                    instance = loaded;
                    return;
                }
            } catch (Exception e) {
                LOGGER.warn("Failed to read {}, using defaults", CONFIG_PATH, e);
            }
        }
        instance = new ExploreConfig();
        save();
    }

    public static void save() {
        ExploreConfig cfg = get();
        cfg.clamp();
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            Files.writeString(CONFIG_PATH, GSON.toJson(cfg));
        } catch (IOException e) {
            LOGGER.warn("Failed to save {}", CONFIG_PATH, e);
        }
    }

    public void clamp() {
        this.radiusChunks = clampInt(this.radiusChunks, MIN_RADIUS_CHUNKS, MAX_RADIUS_CHUNKS);
        this.heatmapOpacity = clampInt(this.heatmapOpacity, MIN_HEATMAP_OPACITY, MAX_HEATMAP_OPACITY);
        this.pinnedMinLod = clampInt(this.pinnedMinLod, MIN_PINNED_LOD, MAX_PINNED_LOD);
        this.maxStreamingTiles = clampInt(this.maxStreamingTiles, MIN_STREAMING_TILES, MAX_STREAMING_TILES);
        this.heatmapResolution = this.heatmapResolution >= 256 ? 256 : 128;
    }

    private static int clampInt(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    /**
     * Accurate distance test between player world coordinates (playerX, playerZ) and chunk (chunkX, chunkZ).
     */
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
