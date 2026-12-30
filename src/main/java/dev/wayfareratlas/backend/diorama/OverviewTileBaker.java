package dev.wayfareratlas.backend.diorama;

import dev.diorama.Projection;
import dev.diorama.bake.BlockLooks;
import dev.diorama.bake.ChunkSource;
import dev.diorama.bake.Looks;
import dev.diorama.bake.Mipmaps;
import dev.diorama.bake.TileImage;
import dev.diorama.bake.TileKey;
import dev.diorama.data.ChunkSnapshot;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Multi-scale oblique-projection overview tile baker for {@code lod >= 1}.
 *
 * <p>Diorama's built-in {@code TileBaker} / {@code ColumnBaker} hardcodes {@code 1 / PIXELS_PER_UNIT}
 * (0.25 blocks/pixel, LOD 0 scale). This baker steps strictly at {@code key.units() / TILE_PIXELS}
 * (e.g. exactly 2.0 blocks/pixel at LOD 3) along Diorama's exact oblique projection
 * ({@code v = z * sin - y * cos}), sampling Diorama's {@link BlockLooks} palette, biome tints,
 * translucent water depth, and directional hillshade so Top-Down pre-baked overview tiles align
 * seamlessly with LOD 0 tiles with zero checkerboard misalignment.
 */
public final class OverviewTileBaker {
    private static final int WATER_MAX_DEPTH = 14;

    private OverviewTileBaker() {}

    /**
     * Bakes a {@code 512x512} surface overview {@link TileImage} for {@code key} ({@code lod >= 1}).
     *
     * @param saved optional existing saved pixels to preserve where chunks are missing.
     */
    public static TileImage bake(
        TileKey key,
        ChunkSource source,
        BlockLooks looks,
        int[] saved
    ) {
        int size = Projection.TILE_PIXELS;
        int[] pixels = new int[size * size];
        double minU = key.minU();
        double minV = key.minV();
        double unitsPerPixel = key.units() / (double) size;
        double sin = Projection.sin();
        double cos = Projection.cos();
        double invSin = 1.0 / sin;
        double tanPitch = cos / sin; // dz / dy along the camera ray
        int minY = source.minY();
        int maxY = Math.min(source.maxY() - 1, Math.max(source.topY() + 2, minY + 1));

        // Thread-local tiny chunk cache per tile to avoid repeated ChunkSource map lookups
        Map<Long, ChunkSnapshot> cache = new HashMap<>(512);
        ChunkSnapshot missingSentinel = null; // null value stored via containsKey

        for (int py = 0; py < size; py++) {
            double v = minV + (py + 0.5) * unitsPerPixel;
            int rowOff = py * size;
            for (int px = 0; px < size; px++) {
                double u = minU + (px + 0.5) * unitsPerPixel;
                int bx = (int) Math.floor(u);
                int abgr = traceObliqueColumn(
                    bx, v, minY, maxY, sin, cos, invSin, tanPitch,
                    source, looks, cache
                );
                if (abgr == 0 && saved != null && (rowOff + px) < saved.length) {
                    abgr = saved[rowOff + px];
                }
                pixels[rowOff + px] = abgr;
            }
        }

        byte[] cov = computeCoverage(pixels, size);
        return TileImage.full(key, Mipmaps.build(pixels, size), cov, null);
    }

    /**
     * Traces a single oblique camera ray at fixed {@code bx} and map {@code v} from {@code maxY}
     * down to {@code minY}, jumping cleanly column-by-column using {@link ChunkSnapshot#surface}
     * for high speed and exact 3D mountain/cliff projection.
     */
    private static int traceObliqueColumn(
        int bx,
        double v,
        int minY,
        int maxY,
        double sin,
        double cos,
        double invSin,
        double tanPitch,
        ChunkSource source,
        BlockLooks looks,
        Map<Long, ChunkSnapshot> cache
    ) {
        int cx = bx >> 4;
        int lx = bx & 15;

        // Ray z(y) = (v + y * cos) / sin decreases as y decreases.
        int zTop = (int) Math.floor((v + maxY * cos) * invSin);
        int zBot = (int) Math.floor((v + minY * cos) * invSin);
        if (zTop < zBot) {
            return 0;
        }

        boolean hitWater = false;
        int waterY = minY;
        int waterR = 0, waterG = 0, waterB = 0;

        // Walk columns z from zTop down to zBot (front-to-back along the camera ray)
        for (int bz = zTop; bz >= zBot; bz--) {
            // Height interval [yLow, yHigh] where this ray passes through column bz
            // z in [bz, bz + 1) => y = (z * sin - v) / cos
            double yEnterD = ((bz + 1.0) * sin - v) / cos;
            double yExitD = (bz * sin - v) / cos;
            int yHigh = Math.min(maxY, (int) Math.floor(yEnterD));
            int yLow = Math.max(minY, (int) Math.floor(yExitD));
            if (yHigh < yLow) {
                continue;
            }

            ChunkSnapshot chunk = getChunk(source, cache, cx, bz >> 4);
            if (chunk == null) {
                continue;
            }
            int lz = bz & 15;
            int surf = chunk.surface(lx, lz);
            if (surf < yLow) {
                // Column is completely below our ray! Instant O(1) skip!
                continue;
            }

            int startY = Math.min(yHigh, surf);
            for (int y = startY; y >= yLow; y--) {
                BlockState state = blockAt(chunk, lx, y, lz);
                if (state == null || state.isAir()) {
                    continue;
                }
                int lid = looks.lookId(state);
                byte kind = looks.kind[lid];
                if (kind == Looks.AIR) {
                    continue;
                }

                int rgb = resolveBlockRgb(looks, lid, chunk, bx, lx, y, bz, lz);
                int r = (rgb >> 16) & 0xFF;
                int g = (rgb >> 8) & 0xFF;
                int b = rgb & 0xFF;

                if (kind == Looks.WATER) {
                    if (!hitWater) {
                        hitWater = true;
                        waterY = y;
                        waterR = r;
                        waterG = g;
                        waterB = b;
                    }
                    // Continue slightly deeper to see seafloor through clear water
                    if (waterY - y >= WATER_MAX_DEPTH) {
                        return packShadedWater(waterR, waterG, waterB, r, g, b, WATER_MAX_DEPTH);
                    }
                    continue;
                }

                // Hit solid / plant / glass / lava surface!
                float shade = computeHillshade(source, cache, bx, bz, y, kind == Looks.LAVA);
                int sr = clamp255(Math.round(r * shade));
                int sg = clamp255(Math.round(g * shade));
                int sb = clamp255(Math.round(b * shade));

                if (hitWater) {
                    int depth = Math.max(1, Math.min(WATER_MAX_DEPTH, waterY - y));
                    return packShadedWater(waterR, waterG, waterB, sr, sg, sb, depth);
                }
                return 0xFF000000 | (sb << 16) | (sg << 8) | sr;
            }
        }

        if (hitWater) {
            return packShadedWater(waterR, waterG, waterB, waterR / 2, waterG / 2, waterB / 2, WATER_MAX_DEPTH);
        }
        return 0;
    }

    private static int packShadedWater(int wr, int wg, int wb, int floorR, int floorG, int floorB, int depth) {
        // Shallow water shows seafloor; deeper water shifts cleanly to rich ocean blue
        float waterMix = Math.min(0.86F, 0.34F + (depth / (float) WATER_MAX_DEPTH) * 0.52F);
        float darken = 1.0F - (depth / (float) WATER_MAX_DEPTH) * 0.22F;
        int r = clamp255(Math.round((floorR * (1.0F - waterMix) + wr * waterMix) * darken));
        int g = clamp255(Math.round((floorG * (1.0F - waterMix) + wg * waterMix) * darken));
        int b = clamp255(Math.round((floorB * (1.0F - waterMix) + wb * waterMix) * darken));
        return 0xFF000000 | (b << 16) | (g << 8) | r;
    }

    private static float computeHillshade(
        ChunkSource source,
        Map<Long, ChunkSnapshot> cache,
        int bx,
        int bz,
        int y,
        boolean emissive
    ) {
        if (emissive) {
            return 1.12F;
        }
        int yWest = surfaceAt(source, cache, bx - 1, bz, y);
        int yNorth = surfaceAt(source, cache, bx, bz - 1, y);
        // Sun from west-southwest (matches Diorama's SUN_AZIMUTH_X = -0.878, SUN_AZIMUTH_Z = 0.479)
        int dx = y - yWest;
        int dz = y - yNorth;
        float slope = dx * 0.048F - dz * 0.026F;
        float elev = Math.max(-0.08F, Math.min(0.10F, (y - 64) * 0.0007F));
        return Math.max(0.68F, Math.min(1.18F, 0.96F + slope + elev));
    }

    private static int surfaceAt(ChunkSource source, Map<Long, ChunkSnapshot> cache, int bx, int bz, int fallbackY) {
        ChunkSnapshot c = getChunk(source, cache, bx >> 4, bz >> 4);
        if (c == null) {
            return fallbackY;
        }
        int s = c.surface(bx & 15, bz & 15);
        return s <= Integer.MIN_VALUE + 16 ? fallbackY : s;
    }

    private static int resolveBlockRgb(
        BlockLooks looks,
        int lid,
        ChunkSnapshot chunk,
        int bx, int lx, int y, int bz, int lz
    ) {
        int base = looks.top[lid];
        byte tintKind = looks.tint[lid];
        if (tintKind == Looks.TINT_NONE) {
            return base;
        }
        int tintRgb = 0xFFFFFF;
        if (tintKind == Looks.TINT_OWN) {
            tintRgb = looks.constantTint[lid];
        } else {
            Holder<Biome> bh = chunk.noiseBiome(bx >> 2, y >> 2, bz >> 2);
            if (bh != null && bh.isBound()) {
                Biome biome = bh.value();
                tintRgb = switch (tintKind) {
                    case Looks.TINT_GRASS -> biome.getGrassColor(bx, bz);
                    case Looks.TINT_WATER -> biome.getWaterColor();
                    default -> biome.getFoliageColor();
                };
            }
        }

        int tintedPart = looks.topTinted[lid];
        float w = looks.topTintWeight[lid];
        int tr = (((tintedPart >> 16) & 0xFF) * ((tintRgb >> 16) & 0xFF)) / 255;
        int tg = (((tintedPart >> 8) & 0xFF) * ((tintRgb >> 8) & 0xFF)) / 255;
        int tb = ((tintedPart & 0xFF) * (tintRgb & 0xFF)) / 255;

        int br = (base >> 16) & 0xFF;
        int bg = (base >> 8) & 0xFF;
        int bb = base & 0xFF;

        int r = clamp255(Math.round(br * (1.0F - w) + tr * w));
        int g = clamp255(Math.round(bg * (1.0F - w) + tg * w));
        int b = clamp255(Math.round(bb * (1.0F - w) + tb * w));
        return (r << 16) | (g << 8) | b;
    }

    private static BlockState blockAt(ChunkSnapshot chunk, int lx, int y, int lz) {
        int secIdx = (y >> 4) - chunk.minSectionY;
        if (secIdx < 0 || secIdx >= chunk.sectionCount()) {
            return null;
        }
        ChunkSnapshot.Blocks sec = chunk.section(secIdx);
        if (sec == null) {
            return null;
        }
        return chunk.state(sec, lx, y & 15, lz);
    }

    private static ChunkSnapshot getChunk(ChunkSource source, Map<Long, ChunkSnapshot> cache, int cx, int cz) {
        long key = (((long) cx) << 32) | (cz & 0xFFFFFFFFL);
        if (cache.containsKey(key)) {
            return cache.get(key);
        }
        ChunkSnapshot snap = source.chunk(cx, cz);
        cache.put(key, snap);
        return snap;
    }

    private static byte[] computeCoverage(int[] pixels, int size) {
        int cells = Projection.COVERAGE_CELLS;
        int cellPx = size / cells;
        byte[] cov = new byte[cells * cells];
        for (int cy = 0; cy < cells; cy++) {
            int y0 = cy * cellPx;
            for (int cx = 0; cx < cells; cx++) {
                int x0 = cx * cellPx;
                int filled = 0;
                for (int dy = 0; dy < cellPx; dy++) {
                    int row = (y0 + dy) * size + x0;
                    for (int dx = 0; dx < cellPx; dx++) {
                        if ((pixels[row + dx] >>> 24) != 0) {
                            filled++;
                        }
                    }
                }
                int pct = (filled * 255) / (cellPx * cellPx);
                cov[cy * cells + cx] = (byte) Math.min(255, Math.max(0, pct));
            }
        }
        return cov;
    }

    private static int clamp255(int v) {
        return v < 0 ? 0 : Math.min(255, v);
    }
}
