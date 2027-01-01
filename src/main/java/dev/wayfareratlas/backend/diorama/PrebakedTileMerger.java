package dev.wayfareratlas.backend.diorama;

import dev.wayfareratlas.region.ExploredChunkStore;
import dev.wayfareratlas.region.RegionGridIndex;
import dev.wayfareratlas.region.RegionRegistry;

import dev.diorama.Facing;
import dev.diorama.Projection;
import dev.diorama.bake.BlockLight;
import dev.diorama.bake.TileBaker;
import dev.diorama.bake.TileImage;
import dev.diorama.bake.TileKey;
import dev.diorama.bake.TileSpots;
import dev.diorama.data.TileStore;
import dev.wayfareratlas.config.WayfarerClientConfig;
import dev.wayfareratlas.backend.diorama.MapLevelBridge;
import dev.wayfareratlas.util.SafeFiles;
import dev.diorama.render.MapLevel;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Merges pre-baked hidden tiles from {@code prebaked/} into Diorama's live {@link TileStore}
 * upon region unlock, using exact block-level polygon clipping and symmetric smoothstep alpha
 * feathering via {@link TileSpots} so curved/diagonal region boundaries have zero 16-block
 * staircase jaggedness while adjacent unlocked regions join seamlessly with zero seam.
 */
public final class PrebakedTileMerger {
    private static final Logger LOGGER = LoggerFactory.getLogger("wayfarer-atlas");

    /**
     * Default outward fog feather extension (in blocks) beyond a region's logical polygon boundary.
     * Inside the logical polygon is 100% opaque; 0..32 blocks outward smoothly fade to 0% alpha
     * (clamped strictly inside {@code worldBounds}).
     */
    public static final double DEFAULT_OUTWARD_FEATHER_BLOCKS = 32.0;

    private static final ExecutorService MERGE_POOL = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "diorama-region-merger");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY);
        return t;
    });

    private PrebakedTileMerger() {}

    /**
     * Computes all LOD 0 surface {@link TileKey}s that could project any chunk of {@code region},
     * padded slightly outward so the smooth border feather band never clips on a tile boundary.
     */
    public static Set<TileKey> tileKeysForRegion(RegionGridIndex.CompiledRegion region, int minY, int maxY) {
        return tileKeysForRegionAtLod(region, minY, maxY, 0);
    }

    /**
     * Computes all surface {@link TileKey}s at a specific {@code lod} (0..11) covering {@code region}.
     */
    public static Set<TileKey> tileKeysForRegionAtLod(
        RegionGridIndex.CompiledRegion region,
        int minY,
        int maxY,
        int lod
    ) {
        Set<TileKey> keys = new HashSet<>();
        if (region == null || region.coveredChunks().length == 0) {
            return keys;
        }
        int clampedLod = Math.max(0, Math.min(TileKey.MAX_LOD, lod));
        double units = (double) Projection.TILE_UNITS * (1 << clampedLod);
        double pad = DEFAULT_OUTWARD_FEATHER_BLOCKS + 8.0;
        for (long ck : region.coveredChunks()) {
            int cx = (int) (ck >> 32);
            int cz = (int) ck;
            double x0 = (cx << 4) - pad;
            double z0 = (cz << 4) - pad;
            double x1 = (cx << 4) + 16.0 + pad;
            double z1 = (cz << 4) + 16.0 + pad;

            double minU = Double.POSITIVE_INFINITY;
            double maxU = Double.NEGATIVE_INFINITY;
            double minV = Double.POSITIVE_INFINITY;
            double maxV = Double.NEGATIVE_INFINITY;
            for (int corner = 0; corner < 4; corner++) {
                double wx = (corner & 1) == 0 ? x0 : x1;
                double wz = (corner >> 1) == 0 ? z0 : z1;
                double u = Projection.u(wx, wz);
                minU = Math.min(minU, u);
                maxU = Math.max(maxU, u);
                minV = Math.min(minV, Projection.v(wx, maxY, wz));
                maxV = Math.max(maxV, Projection.v(wx, minY, wz));
            }
            int tu0 = (int) Math.floor(minU / units);
            int tu1 = (int) Math.floor(maxU / units);
            int tv0 = (int) Math.floor(minV / units);
            int tv1 = (int) Math.floor(maxV / units);
            for (int tu = tu0; tu <= tu1; tu++) {
                for (int tv = tv0; tv <= tv1; tv++) {
                    keys.add(new TileKey(TileKey.SURFACE, tu, tv, clampedLod));
                }
            }
        }
        return keys;
    }

    /** Convenience overload merging a single region. */
    public static CompletableFuture<List<TileKey>> mergeRegionAsync(
        MapLevel map,
        TileStore liveStore,
        TileStore prebakedStore,
        RegionGridIndex index,
        RegionGridIndex.CompiledRegion region
    ) {
        return mergeRegionAsync(
            map, liveStore, prebakedStore, index, region,
            region == null ? List.of() : List.of(region)
        );
    }

    /**
     * Asynchronously clips, smooth-feathers, and merges all available pre-baked tiles for
     * {@code region} into {@code liveStore} (evaluating combined weights across {@code allUnlocked}
     * so shared borders with already-unlocked neighbors reach full opacity 255 seamlessly), then
     * rebuilds overview tiles immediately and notifies {@code map}.
     *
     * @return future completing with LOD 0 keys that were NOT yet pre-baked.
     */
    public static CompletableFuture<List<TileKey>> mergeRegionAsync(
        MapLevel map,
        TileStore liveStore,
        TileStore prebakedStore,
        RegionGridIndex index,
        RegionGridIndex.CompiledRegion region,
        List<RegionGridIndex.CompiledRegion> allUnlocked
    ) {
        return mergeRegionAtLodAsync(map, liveStore, prebakedStore, index, region, allUnlocked, AtlasTilePolicy.overviewBaseLod());
    }

    /**
     * Top-Down LOD-aware region merger: clips, 32-block smooth-feathers, and merges all pre-baked
     * tiles at {@code targetLod} (default {@code LOD 3}, only ~4–10 tiles per region → &lt; 0.1s!)
     * into {@code liveStore}, rebuilds upper overviews ({@code targetLod+1..11}), and refreshes GPU
     * immediately so native fog clears instantaneously upon region unlock.
     *
     * @return future completing with {@code targetLod} keys not yet pre-baked (for sub-second urgent baking).
     */
    public static CompletableFuture<List<TileKey>> mergeRegionAtLodAsync(
        MapLevel map,
        TileStore liveStore,
        TileStore prebakedStore,
        RegionGridIndex index,
        RegionGridIndex.CompiledRegion region,
        List<RegionGridIndex.CompiledRegion> allUnlocked,
        int targetLod
    ) {
        if (map == null || liveStore == null || region == null) {
            return CompletableFuture.completedFuture(List.of());
        }
        int minY = map.minY();
        int maxY = map.maxY();
        Facing facing = Projection.facing();
        int lod = Math.max(0, Math.min(TileKey.MAX_LOD, targetLod));
        Set<TileKey> targetKeys = tileKeysForRegionAtLod(region, minY, maxY, lod);
        List<RegionGridIndex.CompiledRegion> effectiveUnlocked =
            (allUnlocked == null || allUnlocked.isEmpty()) ? List.of(region) : List.copyOf(allUnlocked);
        double featherOutward = WayfarerClientConfig.get().smoothRegionBorderMask
            ? (index != null ? index.outwardFeatherBlocks() : DEFAULT_OUTWARD_FEATHER_BLOCKS)
            : 0.0;

        return CompletableFuture.supplyAsync(() -> {
            List<TileKey> missingKeys = new ArrayList<>();
            if (prebakedStore == null || targetKeys.isEmpty()) {
                missingKeys.addAll(targetKeys);
                return missingKeys;
            }

            Set<TileKey> refreshed = new HashSet<>();
            for (TileKey key : targetKeys) {
                TileStore.Saved src = prebakedStore.readSaved(key);
                if (src == null || src.pixels() == null) {
                    missingKeys.add(key);
                    continue;
                }
                if (clipAndMergeTile(
                    liveStore, index, effectiveUnlocked, facing, key,
                    src.pixels(), src.blockLight(), src.spots(), featherOutward
                )) {
                    refreshed.add(key);
                    TileKey p = key;
                    for (int up = key.lod() + 1; up <= TileKey.MAX_LOD; up++) {
                        p = p.parent();
                        refreshed.add(p);
                    }
                }
            }

            if (!refreshed.isEmpty()) {
                try {
                    liveStore.catchUp();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                if ((Object) map instanceof MapLevelBridge bridge) {
                    bridge.der$refreshSavedTiles(refreshed);
                }
                LOGGER.info(
                    "[Wayfarer Atlas] Merged {} pre-baked LOD {}+ tiles for unlocked region '{}' ({} pending bake)",
                    refreshed.size(), lod, region.definition().id, missingKeys.size()
                );
            }
            return missingKeys;
        }, MERGE_POOL);
    }

    /**
     * Merges prebaked base map tiles ({@code LOD 1..3}) directly from loaded map pack {@code .zip}s
     * ({@code prebake/<dim>/lod<N>/<tu>_<tv>.omt}) into the live {@link TileStore}, clipped strictly
     * to unlocked region polygons (+32-block feather). Works identically in Singleplayer &amp; Multiplayer!
     * Also cascades upward to {@code LOD 3} if {@code baseLod < 3} so far-zoomed maps stay complete.
     */
    public static CompletableFuture<Integer> mergeRegionFromPackAsync(
        MapLevel map,
        TileStore liveStore,
        java.nio.file.Path worldSaveDir,
        String dimension,
        RegionGridIndex index,
        RegionGridIndex.CompiledRegion region,
        List<RegionGridIndex.CompiledRegion> allUnlocked,
        int baseLod
    ) {
        if (map == null || liveStore == null || region == null) {
            return CompletableFuture.completedFuture(0);
        }
        int minY = map.minY();
        int maxY = map.maxY();
        Facing facing = Projection.facing();
        int lod = Math.max(1, Math.min(3, baseLod));
        Set<TileKey> targetKeys = tileKeysForRegionAtLod(region, minY, maxY, lod);
        List<RegionGridIndex.CompiledRegion> effectiveUnlocked =
            (allUnlocked == null || allUnlocked.isEmpty()) ? List.of(region) : List.copyOf(allUnlocked);
        double featherOutward = WayfarerClientConfig.get().smoothRegionBorderMask
            ? (index != null ? index.outwardFeatherBlocks() : DEFAULT_OUTWARD_FEATHER_BLOCKS)
            : 0.0;

        return CompletableFuture.supplyAsync(() -> {
            Set<TileKey> refreshed = new HashSet<>();
            for (TileKey key : targetKeys) {
                TileStore.Saved src = NativePrebakePacker.readPackTile(worldSaveDir, dimension, key);
                if (src == null || src.pixels() == null) {
                    continue;
                }
                if (clipAndMergeTile(
                    liveStore, index, effectiveUnlocked, facing, key,
                    src.pixels(), src.blockLight(), src.spots(), featherOutward
                )) {
                    refreshed.add(key);
                    TileKey p = key;
                    for (int up = key.lod() + 1; up <= TileKey.MAX_LOD; up++) {
                        p = p.parent();
                        refreshed.add(p);
                    }
                }
            }
            // If user selected LOD 1 or LOD 2 base map, also merge LOD 3 from pack if present so far zoom is instant
            if (lod < 3) {
                for (TileKey k3 : tileKeysForRegionAtLod(region, minY, maxY, 3)) {
                    TileStore.Saved s3 = NativePrebakePacker.readPackTile(worldSaveDir, dimension, k3);
                    if (s3 != null && s3.pixels() != null && clipAndMergeTile(
                        liveStore, index, effectiveUnlocked, facing, k3,
                        s3.pixels(), s3.blockLight(), s3.spots(), featherOutward
                    )) {
                        refreshed.add(k3);
                    }
                }
            }
            if (!refreshed.isEmpty()) {
                try {
                    liveStore.catchUp();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                if ((Object) map instanceof MapLevelBridge bridge) {
                    bridge.der$refreshSavedTiles(refreshed);
                }
                LOGGER.info(
                    "[Wayfarer Atlas] Merged {} pack prebaked LOD {} tiles for region '{}'",
                    refreshed.size(), lod, region.definition().id
                );
            }
            return refreshed.size();
        }, MERGE_POOL);
    }

    /**
     * O(1) direct in-memory merge for a single freshly baked urgent LOD 0 {@link TileImage}.
     * Avoids re-reading {@code prebakedStore} from disk and avoids re-scanning the entire region.
     *
     * @return {@code true} if any pixel in {@code liveStore} changed.
     */
    public static boolean mergeSingleTileImage(
        MapLevel map,
        TileStore liveStore,
        RegionGridIndex index,
        List<RegionGridIndex.CompiledRegion> allUnlocked,
        TileKey key,
        TileImage freshImage
    ) {
        if (map == null || liveStore == null || index == null || key == null
            || freshImage == null || !freshImage.isFull() || allUnlocked == null || allUnlocked.isEmpty()) {
            return false;
        }
        int[][] mips = freshImage.mips();
        if (mips == null || mips.length == 0 || mips[0] == null) {
            return false;
        }
        double featherOutward = WayfarerClientConfig.get().smoothRegionBorderMask
            ? index.outwardFeatherBlocks()
            : 0.0;
        return clipAndMergeTile(
            liveStore, index, allUnlocked, Projection.facing(), key,
            mips[0], freshImage.blockLight(), freshImage.spots(), featherOutward
        );
    }

    /**
     * Block-accurate polygon clipping and smoothstep alpha feathering for a single LOD 0 tile.
     */
    private static boolean clipAndMergeTile(
        TileStore liveStore,
        RegionGridIndex index,
        List<RegionGridIndex.CompiledRegion> unlockedRegions,
        Facing facing,
        TileKey key,
        int[] srcPixels,
        byte[] srcLight,
        int[] srcSpots,
        double featherHalf
    ) {
        int size = Projection.TILE_PIXELS;
        int spotsCols = TileSpots.COLUMNS;
        int perSpotCol = size / spotsCols;

        TileStore.Saved dst = liveStore.readSaved(key);
        int[] mergedPixels = dst != null && dst.pixels() != null
            ? dst.pixels().clone()
            : new int[size * size];
        int[] mergedSpots = dst != null && dst.spots() != null
            ? dst.spots().clone()
            : (srcSpots != null ? new int[TileSpots.COLUMNS * TileSpots.ROWS] : null);
        byte[] mergedLight = dst != null && dst.blockLight() != null
            ? dst.blockLight().clone()
            : (srcLight != null ? new byte[BlockLight.EDGE * BlockLight.EDGE] : null);

        boolean changed = false;
        if (srcSpots != null) {
            int baseTurnedX = (int) Math.floor(key.minU());
            for (int py = 0; py < size; py++) {
                int rowOffset = py * size;
                int spotRowOffset = py * spotsCols;
                int lightRowOffset = (py / BlockLight.SCALE) * BlockLight.EDGE;

                int lastTx = Integer.MIN_VALUE;
                int lastTz = Integer.MIN_VALUE;
                double lastWeight = 0.0;

                for (int col = 0; col < spotsCols; col++) {
                    int pxStart = col * perSpotCol;

                    // Quick check: skip column if all pixels under this 1-block column are transparent
                    boolean anyOpaque = false;
                    for (int k = 0; k < perSpotCol; k++) {
                        if ((srcPixels[rowOffset + pxStart + k] >>> 24) != 0) {
                            anyOpaque = true;
                            break;
                        }
                    }
                    if (!anyOpaque) {
                        continue;
                    }

                    int tz = TileSpots.z(key, srcSpots, col, py);
                    if (tz == Integer.MIN_VALUE) {
                        continue;
                    }
                    int tx = baseTurnedX + col;
                    double weight;
                    if (tx == lastTx && tz == lastTz) {
                        weight = lastWeight;
                    } else {
                        lastTx = tx;
                        lastTz = tz;
                        double wx = facing.worldBlockX(tx, tz) + 0.5;
                        double wz = facing.worldBlockZ(tx, tz) + 0.5;
                        weight = index.sampleCombinedFeatherWeight(unlockedRegions, wx, wz, featherHalf);
                        lastWeight = weight;
                    }
                    if (weight <= 0.004) {
                        continue;
                    }

                    boolean columnVisible = false;
                    for (int k = 0; k < perSpotCol; k++) {
                        int px = pxStart + k;
                        int idx = rowOffset + px;
                        int sp = srcPixels[idx];
                        int srcA = sp >>> 24;
                        if (srcA == 0) {
                            continue;
                        }
                        int targetA = weight >= 0.996 ? srcA : (int) Math.round(srcA * weight);
                        if (targetA <= 0) {
                            continue;
                        }
                        int dstA = mergedPixels[idx] >>> 24;
                        if (targetA > dstA) {
                            mergedPixels[idx] = (targetA << 24) | (sp & 0x00FFFFFF);
                            changed = true;
                        }
                        if (targetA >= 64) {
                            columnVisible = true;
                        }
                    }

                    if (columnVisible) {
                        if (mergedSpots != null) {
                            int si = spotRowOffset + col;
                            if (srcSpots[si] != TileSpots.UNKNOWN && mergedSpots[si] == TileSpots.UNKNOWN) {
                                mergedSpots[si] = srcSpots[si];
                            }
                        }
                        if (mergedLight != null && srcLight != null) {
                            int li = lightRowOffset + (pxStart / BlockLight.SCALE);
                            if ((srcLight[li] & 0xFF) > (mergedLight[li] & 0xFF)) {
                                mergedLight[li] = srcLight[li];
                            }
                        }
                    }
                }
            }
        } else {
            // Overview tiles (lod >= 1) have no per-block TileSpots: apply exact oblique-projected
            // polygon clipping + 32-block outward smoothstep feathering so region unlocks stay crisp!
            double minU = key.minU();
            double minV = key.minV();
            double unitsPerPixel = key.units() / (double) size;
            for (int py = 0; py < size; py++) {
                double v = minV + (py + 0.5) * unitsPerPixel;
                int tz = (int) Math.floor(Projection.zAt(v, 68.0));
                int rowOff = py * size;
                for (int px = 0; px < size; px++) {
                    int idx = rowOff + px;
                    int sp = srcPixels[idx];
                    int srcA = sp >>> 24;
                    if (srcA == 0) {
                        continue;
                    }
                    int tx = (int) Math.floor(minU + (px + 0.5) * unitsPerPixel);
                    double wx = facing.worldBlockX(tx, tz) + 0.5;
                    double wz = facing.worldBlockZ(tx, tz) + 0.5;
                    double weight = index.sampleCombinedFeatherWeight(unlockedRegions, wx, wz, featherHalf);
                    if (weight <= 0.004) {
                        continue;
                    }
                    int targetA = weight >= 0.996 ? srcA : (int) Math.round(srcA * weight);
                    if (targetA > (mergedPixels[idx] >>> 24)) {
                        mergedPixels[idx] = (targetA << 24) | (sp & 0x00FFFFFF);
                        changed = true;
                    }
                }
            }
        }

        if (changed) {
            TileImage img = TileBaker.image(key, mergedPixels)
                .withBlockLight(mergedLight)
                .withSpots(mergedSpots);
            liveStore.baked(img);
        }
        return changed;
    }

    /**
     * Writes a server-synchronized `.omt` tile file directly into the live Diorama tile folder
     * (without overwriting existing higher-quality local tiles unless missing) and refreshes it in {@link MapLevel}.
     */
    public static void installSyncedTileBytes(MapLevel map, TileStore liveStore, TileKey key, byte[] omtBytes) {
        if (map == null || liveStore == null || key == null || omtBytes == null || omtBytes.length < 8) {
            return;
        }
        MERGE_POOL.execute(() -> {
            try {
                Path folder = liveStore.folder();
                Path dir = key.lod() == 0 ? folder : folder.resolve("lod" + key.lod());
                Files.createDirectories(dir);
                Path target = dir.resolve(key.tileU() + "_" + key.tileV() + ".omt");
                // Do not overwrite an already locally-rendered LOD 0 tile; overview tiles can update cleanly.
                if (key.lod() == 0 && Files.isRegularFile(target)) {
                    return;
                }
                SafeFiles.atomicWriteBytes(target, omtBytes);

                if ((Object) map instanceof MapLevelBridge bridge) {
                    bridge.der$refreshSavedTiles(List.of(key));
                }
            } catch (IOException e) {
                LOGGER.warn("Failed to install synced tile {}", key, e);
            }
        });
    }
}
