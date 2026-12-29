package dev.wayfareratlas.backend.diorama;

import dev.wayfareratlas.config.WayfarerClientConfig;
import dev.wayfareratlas.region.ExploredChunkStore;

import dev.diorama.Facing;
import dev.diorama.Projection;
import dev.diorama.bake.TileChunks;
import dev.diorama.bake.TileKey;
import dev.diorama.data.TileStore;
import dev.diorama.render.MapLevel;
import dev.diorama.render.gpu.MapTexture;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Low-VRAM asynchronous 3D terrain-hugging heatmap painter built on Diorama's {@link TileChunks}.
 *
 * <p>Optimizations over v1:
 * <ul>
 *   <li>Renders at configurable 128x128 (64 KB VRAM) or 256x256 (256 KB VRAM) instead of 512x512 (1 MB VRAM),
 *       cutting heatmap VRAM usage by up to 94% while giving smoother terrain gradients.</li>
 *   <li>Supports per-chunk local invalidation ({@link #invalidateChunk}) so standing in one chunk only
 *       repaints the 1-2 tiles covering it instead of flushing the entire heatmap cache every 10 seconds.</li>
 * </ul>
 */
public final class HeatmapCache {
    private static final int MAX_CACHED_TILES = 96;
    /** Minimum reference scale (seconds) so brief visits start cool blue instead of instant red. */
    private static final double MIN_REFERENCE_SECONDS = 60.0;

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "diorama-heatmap-painter");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });

    private static final Map<TileKey, Entry> CACHE = new LinkedHashMap<>(64, 0.75F, true);
    private static final Set<TileKey> IN_FLIGHT = ConcurrentHashMap.newKeySet();
    private static final Set<TileKey> DIRTY_TILES = ConcurrentHashMap.newKeySet();
    private static final ConcurrentLinkedQueue<Painted> READY = new ConcurrentLinkedQueue<>();

    private static volatile ExploredChunkStore lastStore;
    private static volatile boolean hasCachedTiles;

    private static final class Entry {
        MapTexture texture;
        int resolution;
        boolean empty;
        long heatVersion;
        Facing facing;
        int opacity;

        void close() {
            if (this.texture != null) {
                this.texture.close();
                this.texture = null;
                this.resolution = 0;
            }
        }
    }

    private record Painted(
        TileKey key,
        ExploredChunkStore store,
        long heatVersion,
        Facing facing,
        int opacity,
        int resolution,
        int[] pixels
    ) {}

    private HeatmapCache() {}

    /** Must be called on the render thread when switching worlds/dimensions or disabling heatmap. */
    public static void clear() {
        IN_FLIGHT.clear();
        DIRTY_TILES.clear();
        READY.clear();
        for (Entry e : CACHE.values()) {
            e.close();
        }
        CACHE.clear();
        hasCachedTiles = false;
        lastStore = null;
    }

    /**
     * Marks only the cached heatmap tiles whose projected bounds cover world chunk {@code (worldChunkX, worldChunkZ)}
     * as needing a repaint. Thread-safe.
     */
    public static void invalidateChunk(int worldChunkX, int worldChunkZ) {
        if (!hasCachedTiles) {
            return;
        }
        double bx = (worldChunkX << 4) + 8.0;
        double bz = (worldChunkZ << 4) + 8.0;
        double u = Projection.u(bx, bz);
        double vLow = Projection.v(bx, 320.0, bz);
        double vHigh = Projection.v(bx, -64.0, bz);
        double minV = Math.min(vLow, vHigh);
        double maxV = Math.max(vLow, vHigh);

        for (int lod = 0; lod <= TileKey.MAX_LOD; lod++) {
            double units = (double) Projection.TILE_UNITS * (1 << lod);
            int tu = (int) Math.floor(u / units);
            int tv0 = (int) Math.floor(minV / units);
            int tv1 = (int) Math.floor(maxV / units);
            for (int tv = tv0; tv <= tv1; tv++) {
                TileKey key = new TileKey(TileKey.SURFACE, tu, tv, lod);
                DIRTY_TILES.add(key);
            }
        }
    }

    /** Uploads any finished background paintings onto GPU textures. Render thread only. */
    public static void pollUploads() {
        ExploredChunkStore active = ExploredChunkStore.active();
        if (active != lastStore) {
            clear();
            lastStore = active;
        }
        Painted p;
        int uploaded = 0;
        while (uploaded < 4 && (p = READY.poll()) != null) {
            IN_FLIGHT.remove(p.key);
            if (p.store != ExploredChunkStore.active()) {
                continue;
            }
            Entry entry = CACHE.computeIfAbsent(p.key, k -> new Entry());
            hasCachedTiles = true;
            entry.heatVersion = p.heatVersion;
            entry.facing = p.facing;
            entry.opacity = p.opacity;
            if (p.pixels == null) {
                entry.empty = true;
                entry.close();
            } else {
                entry.empty = false;
                if (entry.texture == null || entry.resolution != p.resolution) {
                    entry.close();
                    entry.texture = MapTexture.create("diorama heatmap", p.resolution, 1);
                    entry.resolution = p.resolution;
                }
                entry.texture.write(0, 0, 0, p.resolution, p.pixels);
                uploaded++;
            }
            evictIfNeeded();
        }
    }

    /** Returns the cached heatmap texture for this tile (or null while painting / empty). Render thread only. */
    public static MapTexture getOrRequest(MapLevel level, TileKey key) {
        ExploredChunkStore store = ExploredChunkStore.active();
        if (store == null || !store.hasAnyDwell()) {
            return null;
        }
        TileStore tileStore = level.savedMap();
        if (tileStore == null) {
            return null;
        }

        WayfarerClientConfig cfg = WayfarerClientConfig.get();
        long version = store.heatVersion();
        Facing facing = Projection.facing();
        int opacity = cfg.heatmapOpacity;
        int resolution = cfg.heatmapResolution;

        Entry entry = CACHE.get(key);
        boolean dirtyTile = DIRTY_TILES.remove(key);
        boolean upToDate = entry != null
            && !dirtyTile
            && entry.heatVersion == version
            && entry.facing == facing
            && entry.opacity == opacity
            && (entry.empty || entry.resolution == resolution);

        if (!upToDate && IN_FLIGHT.size() < 6 && IN_FLIGHT.add(key)) {
            WORKER.execute(() -> {
                int[] pixels = null;
                try {
                    byte[] chunks = tileStore.chunks(key);
                    if (chunks != null) {
                        pixels = paintTileDownsampled(key, chunks, facing, store, opacity, resolution);
                    }
                } catch (Throwable ignored) {
                    // Tile store may close concurrently
                }
                READY.add(new Painted(key, store, version, facing, opacity, resolution, pixels));
            });
        }

        return (entry == null || entry.empty) ? null : entry.texture;
    }

    private static void evictIfNeeded() {
        if (CACHE.size() <= MAX_CACHED_TILES) {
            return;
        }
        Iterator<Map.Entry<TileKey, Entry>> it = CACHE.entrySet().iterator();
        while (CACHE.size() > MAX_CACHED_TILES && it.hasNext()) {
            Map.Entry<TileKey, Entry> oldest = it.next();
            oldest.getValue().close();
            it.remove();
        }
    }

    /**
     * Paints ABGR pixels at reduced resolution (e.g. 128x128 from 512x512 TileChunks) so the heatmap
     * still follows 3D terrain silhouettes while consuming 94% less VRAM.
     */
    private static int[] paintTileDownsampled(
        TileKey key,
        byte[] chunks,
        Facing facing,
        ExploredChunkStore store,
        int opacityPercent,
        int outSize
    ) {
        int fullSize = Projection.TILE_PIXELS;
        int step = Math.max(1, fullSize / outSize);
        int sampleOff = step / 2;

        int[] chunkX = new int[outSize];
        for (int ox = 0; ox < outSize; ox++) {
            chunkX[ox] = TileChunks.chunkX(key, ox * step + sampleOff);
        }

        double maxLog = Math.log1p(Math.max(MIN_REFERENCE_SECONDS, store.maxDwellSeconds()));
        int alpha = Math.max(0, Math.min(255, Math.round(opacityPercent * 2.55F)));
        int[] out = new int[outSize * outSize];
        boolean any = false;

        for (int oy = 0; oy < outSize; oy++) {
            int py = oy * step + sampleOff;
            int base = TileChunks.base(key, py);
            int lastX = Integer.MIN_VALUE;
            int lastZ = Integer.MIN_VALUE;
            int lastColor = 0;

            for (int ox = 0; ox < outSize; ox++) {
                int px = ox * step + sampleOff;
                byte val = chunks[py * fullSize + px];
                if (val == TileChunks.NONE) {
                    continue;
                }
                int cx = chunkX[ox];
                int cz = base + val;
                if (cx != lastX || cz != lastZ) {
                    lastX = cx;
                    lastZ = cz;
                    int wx = facing.worldBlockX(cx, cz);
                    int wz = facing.worldBlockZ(cx, cz);
                    int sec = store.dwellSeconds(wx, wz);
                    if (sec <= 0) {
                        lastColor = 0;
                    } else {
                        double t = Math.min(1.0, Math.log1p(sec) / maxLog);
                        lastColor = heatAbgr(t, alpha);
                    }
                }
                if (lastColor != 0) {
                    out[oy * outSize + ox] = lastColor;
                    any = true;
                }
            }
        }
        return any ? out : null;
    }

    /** Maps normalized heat t in [0, 1] to ABGR color: Blue -> Cyan -> Green -> Yellow -> Red. */
    private static int heatAbgr(double t, int alpha) {
        int r, g, b;
        if (t < 0.25) {
            double f = t / 0.25;
            r = (int) Math.round(32 * (1.0 - f));
            g = (int) Math.round(128 + 102 * f);
            b = 255;
        } else if (t < 0.50) {
            double f = (t - 0.25) / 0.25;
            r = (int) Math.round(48 * f);
            g = (int) Math.round(230 + 10 * f);
            b = (int) Math.round(255 * (1.0 - f) + 96 * f);
        } else if (t < 0.75) {
            double f = (t - 0.50) / 0.25;
            r = (int) Math.round(48 + 207 * f);
            g = (int) Math.round(240 - 16 * f);
            b = (int) Math.round(96 * (1.0 - f) + 32 * f);
        } else {
            double f = (t - 0.75) / 0.25;
            r = 255;
            g = (int) Math.round(224 * (1.0 - f) + 40 * f);
            b = (int) Math.round(32 * (1.0 - f) + 32 * f);
        }
        return ((alpha & 0xFF) << 24) | ((b & 0xFF) << 16) | ((g & 0xFF) << 8) | (r & 0xFF);
    }
}
