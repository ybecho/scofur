package dev.wayfareratlas.region;

import dev.wayfareratlas.util.MapPackLoader;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.GZIPInputStream;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Lazy-loaded, ultra-compact surface heightmap registry ({@code heightmaps/<dim>.wahm.gz})
 * bundled inside map packs so right-clicking bare ground in tower-unlocked (unwalked) regions
 * has exact surface {@code Y} elevation for accurate map teleportation and waypoints even without
 * {@code LOD 0} {@code TileSpots}.
 *
 * <p>Binary format ({@code WAHM} v1, gzipped, big-endian):
 * <pre>
 *   4B magic "WAHM" | int32 version(1) | int32 minX | int32 minZ | int32 width | int32 height | int32 step
 *   width * height * int16 surfaceY (Short.MIN_VALUE = missing)
 * </pre>
 */
public final class MapHeightmapRegistry {
    private static final Logger LOGGER = LoggerFactory.getLogger("wayfarer-atlas");
    private static final short MISSING = Short.MIN_VALUE;

    private static final class HeightGrid {
        final int minX, minZ, width, height, step;
        final short[] data;

        HeightGrid(int minX, int minZ, int width, int height, int step, short[] data) {
            this.minX = minX;
            this.minZ = minZ;
            this.width = width;
            this.height = height;
            this.step = Math.max(1, step);
            this.data = data;
        }

        Integer sample(int wx, int wz) {
            int gx = Math.floorDiv(wx - minX, step);
            int gz = Math.floorDiv(wz - minZ, step);
            if (gx < 0 || gx >= width || gz < 0 || gz >= height) {
                return null;
            }
            short v = data[gz * width + gx];
            if (v != MISSING) {
                return (int) v;
            }
            // 3x3 nearest fallback for chunk-edge voids
            for (int dz = -1; dz <= 1; dz++) {
                int nz = gz + dz;
                if (nz < 0 || nz >= height) continue;
                for (int dx = -1; dx <= 1; dx++) {
                    int nx = gx + dx;
                    if (nx < 0 || nx >= width) continue;
                    short nv = data[nz * width + nx];
                    if (nv != MISSING) {
                        return (int) nv;
                    }
                }
            }
            return null;
        }
    }

    private static final HeightGrid EMPTY = new HeightGrid(0, 0, 0, 0, 1, new short[0]);
    private static final Map<String, HeightGrid> CACHE = new ConcurrentHashMap<>();

    private MapHeightmapRegistry() {}

    public static void clearCache() {
        CACHE.clear();
    }

    /**
     * Samples the pre-baked surface height {@code Y} at world coordinates {@code (wx, wz)} in
     * {@code dimension}, or {@code null} if no heightmap layer is available for that spot.
     */
    public static Integer sampleSurfaceY(String dimension, int wx, int wz) {
        if (dimension == null || dimension.isBlank()) {
            return null;
        }
        HeightGrid grid = CACHE.computeIfAbsent(dimension, MapHeightmapRegistry::loadForDimension);
        return grid == EMPTY ? null : grid.sample(wx, wz);
    }

    private static HeightGrid loadForDimension(String dimension) {
        String dimPath = dimension.contains(":") ? dimension.substring(dimension.indexOf(':') + 1) : dimension;
        dimPath = dimPath.replace('/', '_');
        Path worldDir = resolveClientWorldDir();
        MapPackLoader.PackEntry entry = MapPackLoader.findFile(worldDir, "heightmaps/" + dimPath + ".wahm.gz");
        if (entry == null || entry.bytes() == null || entry.bytes().length < 24) {
            return EMPTY;
        }
        try (DataInputStream in = new DataInputStream(new GZIPInputStream(new ByteArrayInputStream(entry.bytes())))) {
            byte b0 = in.readByte(), b1 = in.readByte(), b2 = in.readByte(), b3 = in.readByte();
            if (b0 != 'W' || b1 != 'A' || b2 != 'H' || b3 != 'M') {
                return EMPTY;
            }
            int version = in.readInt();
            if (version != 1) {
                return EMPTY;
            }
            int minX = in.readInt();
            int minZ = in.readInt();
            int width = in.readInt();
            int height = in.readInt();
            int step = in.readInt();
            if (width <= 0 || height <= 0 || (long) width * height > 25_000_000L) {
                return EMPTY;
            }
            short[] data = new short[width * height];
            for (int i = 0; i < data.length; i++) {
                data[i] = in.readShort();
            }
            LOGGER.info("[Wayfarer Atlas] Loaded heightmap '{}' ({}x{}, step={}) from {}",
                dimension, width, height, step, entry.sourceLabel());
            return new HeightGrid(minX, minZ, width, height, step, data);
        } catch (Exception e) {
            LOGGER.warn("[Wayfarer Atlas] Failed to load heightmap for {}: {}", dimension, e.getMessage());
            return EMPTY;
        }
    }

    private static Path resolveClientWorldDir() {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.getSingleplayerServer() != null) {
                return mc.getSingleplayerServer().getWorldPath(LevelResource.ROOT);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }
}
