package dev.diorama.exploreradius.region;

import dev.diorama.Facing;
import dev.diorama.Projection;
import dev.diorama.bake.BlockLight;
import dev.diorama.bake.TileBaker;
import dev.diorama.bake.TileChunks;
import dev.diorama.bake.TileImage;
import dev.diorama.bake.TileKey;
import dev.diorama.bake.TileSpots;
import dev.diorama.data.TileStore;
import dev.diorama.exploreradius.MapLevelBridge;
import dev.diorama.render.MapLevel;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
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
 * upon region unlock, using chunk-accurate pixel clipping via {@link TileChunks}/{@link TileSpots}
 * so curved, disconnected, or holed region boundaries never leak locked neighboring terrain.
 */
public final class PrebakedTileMerger {
    private static final Logger LOGGER = LoggerFactory.getLogger("diorama-explore-radius");

    private static final ExecutorService MERGE_POOL = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "diorama-region-merger");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY);
        return t;
    });

    private PrebakedTileMerger() {}

    /**
     * Computes all LOD 0 surface {@link TileKey}s that could project any chunk of {@code region}.
     */
    public static Set<TileKey> tileKeysForRegion(RegionGridIndex.CompiledRegion region, int minY, int maxY) {
        Set<TileKey> keys = new HashSet<>();
        if (region == null || region.coveredChunks().length == 0) {
            return keys;
        }
        double units = Projection.TILE_UNITS;
        for (long ck : region.coveredChunks()) {
            int cx = (int) (ck >> 32);
            int cz = (int) ck;
            double x0 = cx << 4;
            double z0 = cz << 4;
            double x1 = x0 + 16.0;
            double z1 = z0 + 16.0;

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
                    keys.add(new TileKey(TileKey.SURFACE, tu, tv, 0));
                }
            }
        }
        return keys;
    }

    /**
     * Asynchronously clips and merges all available pre-baked tiles for {@code region} into
     * {@code liveStore}, then notifies {@code map} to reload them on the render thread.
     *
     * @return future completing with the list of LOD 0 keys that were NOT yet pre-baked (so singleplayer
     *         pre-baker can prioritize them immediately).
     */
    public static CompletableFuture<List<TileKey>> mergeRegionAsync(
        MapLevel map,
        TileStore liveStore,
        TileStore prebakedStore,
        RegionGridIndex index,
        RegionGridIndex.CompiledRegion region
    ) {
        if (map == null || liveStore == null || region == null) {
            return CompletableFuture.completedFuture(List.of());
        }
        int minY = map.minY();
        int maxY = map.maxY();
        Facing facing = Projection.facing();
        Set<TileKey> lod0Keys = tileKeysForRegion(region, minY, maxY);

        return CompletableFuture.supplyAsync(() -> {
            List<TileKey> missingKeys = new ArrayList<>();
            if (prebakedStore == null || lod0Keys.isEmpty()) {
                missingKeys.addAll(lod0Keys);
                return missingKeys;
            }

            Set<TileKey> refreshed = new HashSet<>();
            int size = Projection.TILE_PIXELS;
            int spotsCols = TileSpots.COLUMNS;
            int perSpotCol = size / spotsCols;

            for (TileKey key : lod0Keys) {
                TileStore.Saved src = prebakedStore.readSaved(key);
                if (src == null || src.pixels() == null) {
                    missingKeys.add(key);
                    continue;
                }

                byte[] pixelChunks = src.spots() != null ? TileChunks.fromSpots(key, src.spots()) : null;
                TileStore.Saved dst = liveStore.readSaved(key);

                int[] mergedPixels = dst != null && dst.pixels() != null
                    ? dst.pixels().clone()
                    : new int[size * size];
                int[] mergedSpots = dst != null && dst.spots() != null
                    ? dst.spots().clone()
                    : (src.spots() != null ? new int[TileSpots.COLUMNS * TileSpots.ROWS] : null);
                byte[] mergedLight = dst != null && dst.blockLight() != null
                    ? dst.blockLight().clone()
                    : (src.blockLight() != null ? new byte[BlockLight.EDGE * BlockLight.EDGE] : null);

                int[] srcPixels = src.pixels();
                int[] srcSpots = src.spots();
                byte[] srcLight = src.blockLight();

                boolean changed = false;
                if (pixelChunks != null) {
                    int[] colChunkX = new int[size];
                    for (int px = 0; px < size; px++) {
                        colChunkX[px] = TileChunks.chunkX(key, px);
                    }
                    for (int py = 0; py < size; py++) {
                        int baseZ = TileChunks.base(key, py);
                        int lastCx = Integer.MIN_VALUE;
                        int lastCz = Integer.MIN_VALUE;
                        boolean lastInRegion = false;

                        for (int px = 0; px < size; px++) {
                            int idx = py * size + px;
                            int sp = srcPixels[idx];
                            if ((sp >>> 24) == 0) {
                                continue;
                            }
                            byte relZ = pixelChunks[idx];
                            if (relZ == TileChunks.NONE) {
                                continue;
                            }
                            int cx = colChunkX[px];
                            int cz = baseZ + relZ;
                            if (cx != lastCx || cz != lastCz) {
                                lastCx = cx;
                                lastCz = cz;
                                int wx = facing.worldBlockX(cx, cz);
                                int wz = facing.worldBlockZ(cx, cz);
                                lastInRegion = index.containsChunk(region, wx, wz);
                            }
                            if (!lastInRegion) {
                                continue;
                            }
                            if ((sp >>> 24) > (mergedPixels[idx] >>> 24)) {
                                mergedPixels[idx] = sp;
                                changed = true;
                            }
                            if (mergedSpots != null && srcSpots != null) {
                                int si = py * spotsCols + (px / perSpotCol);
                                if (srcSpots[si] != TileSpots.UNKNOWN && mergedSpots[si] == TileSpots.UNKNOWN) {
                                    mergedSpots[si] = srcSpots[si];
                                }
                            }
                            if (mergedLight != null && srcLight != null) {
                                int li = (py / BlockLight.SCALE) * BlockLight.EDGE + (px / BlockLight.SCALE);
                                if ((srcLight[li] & 0xFF) > (mergedLight[li] & 0xFF)) {
                                    mergedLight[li] = srcLight[li];
                                }
                            }
                        }
                    }
                } else {
                    // Fallback when spots weren't saved: merge non-transparent pixels directly
                    for (int i = 0; i < srcPixels.length; i++) {
                        int sp = srcPixels[i];
                        if ((sp >>> 24) > (mergedPixels[i] >>> 24)) {
                            mergedPixels[i] = sp;
                            changed = true;
                        }
                    }
                }

                if (changed) {
                    TileImage img = TileBaker.image(key, mergedPixels)
                        .withBlockLight(mergedLight)
                        .withSpots(mergedSpots);
                    liveStore.baked(img);
                    refreshed.add(key);
                    TileKey p = key;
                    for (int lod = 1; lod <= TileKey.MAX_LOD; lod++) {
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
                    "[Diorama Explore] Merged {} pre-baked tiles for unlocked region '{}' ({} tiles pending bake)",
                    refreshed.size(), region.definition().id, missingKeys.size()
                );
            }
            return missingKeys;
        }, MERGE_POOL);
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
                Path tmp = dir.resolve(key.tileU() + "_" + key.tileV() + ".omt.sync");
                Files.write(tmp, omtBytes);
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);

                if ((Object) map instanceof MapLevelBridge bridge) {
                    bridge.der$refreshSavedTiles(List.of(key));
                }
            } catch (IOException e) {
                LOGGER.warn("Failed to install synced tile {}", key, e);
            }
        });
    }
}
