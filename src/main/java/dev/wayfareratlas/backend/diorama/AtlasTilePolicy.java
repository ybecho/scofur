package dev.wayfareratlas.backend.diorama;

import dev.diorama.Facing;
import dev.diorama.Projection;
import dev.diorama.bake.TileKey;
import dev.wayfareratlas.config.WayfarerClientConfig;
import dev.wayfareratlas.region.ExploredChunkStore;
import dev.wayfareratlas.region.RegionGridIndex;
import dev.wayfareratlas.region.RegionRegistry;
import net.minecraft.util.Mth;

/**
 * Single Source of Truth for tile LOD pinning, streaming LRU eviction, exploration visibility,
 * and dynamic per-region write cutoffs.
 *
 * <p>Base map tiles ({@code lod >= overviewBaseLod()}, i.e. {@code LOD 1..3} from the map pack)
 * remain permanently pinned in VRAM so zooming out never flickers; finer walked tiles
 * ({@code lod < overviewBaseLod()}) stream on-demand via LRU.
 */
public final class AtlasTilePolicy {
    public static final int DEFAULT_OVERVIEW_LOD = 3;

    private AtlasTilePolicy() {}

    /**
     * Returns the effective forced LOD ({@code 0..11}) if dev single-LOD isolation is active,
     * or {@code -1} in normal automatic LOD mode.
     */
    public static int forcedLod() {
        int f = WayfarerClientConfig.get().devForcedLod;
        return f >= 0 ? Mth.clamp(f, 0, TileKey.MAX_LOD) : -1;
    }

    /**
     * Returns the target base map LOD ({@code 1..3}) selected by the user for map-pack prebaked base tiles.
     */
    public static int overviewBaseLod() {
        return Mth.clamp(WayfarerClientConfig.get().packBaseMapLod, 1, 3);
    }

    /**
     * Dynamic per-region write cutoff for real-time Diorama shrinking:
     * returns {@code true} if {@code key} (at {@code lod >= baseLod}) sits inside an already-unlocked
     * region where the map pack's base map is authoritative — eliminating redundant shrink overhead
     * while still allowing walked chunks in LOCKED regions to shrink up to LOD 3 normally.
     */
    public static boolean shouldSkipShrinkForUnlockedBase(TileKey key) {
        if (key == null || key.isCave() || key.lod() < overviewBaseLod()) {
            return false;
        }
        ExploredChunkStore store = ExploredChunkStore.active();
        if (store == null || store.unlockedRegionsSnapshot().isEmpty()) {
            return false;
        }
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        String dim = mc != null && mc.level != null ? mc.level.dimension().location().toString() : "minecraft:overworld";
        RegionGridIndex index = RegionRegistry.indexFor(dim);
        if (index.isEmpty()) {
            return false;
        }
        double units = (double) Projection.TILE_UNITS * (1 << key.lod());
        double centerU = (key.tileU() + 0.5) * units;
        double centerV = (key.tileV() + 0.5) * units;
        int tx = (int) Math.floor(centerU);
        int tz = (int) Math.floor(Projection.zAt(centerV, 68.0));
        Facing facing = Projection.facing();
        int wx = facing.worldBlockX(tx, tz);
        int wz = facing.worldBlockZ(tx, tz);
        RegionGridIndex.CompiledRegion region = index.regionAtBlock(wx, wz);
        return region != null && store.isRegionUnlocked(region.definition().id);
    }

    /**
     * Whether {@code key} is pinned permanently in GPU VRAM (exempt from LRU streaming eviction).
     * Always pins the active base map tier ({@code lod >= overviewBaseLod()}); finer walked tiles
     * stream dynamically via LRU.
     */
    public static boolean isPinned(TileKey key) {
        if (key == null || key.isCave()) {
            return false;
        }
        int f = forcedLod();
        if (f >= 0) {
            return key.lod() == f;
        }
        return key.lod() >= overviewBaseLod();
    }

    /** Whether {@code key} is permitted to load or stand-in under current dev LOD lock. */
    public static boolean isLodPermitted(TileKey key) {
        if (key == null || key.isCave()) {
            return true;
        }
        int f = forcedLod();
        return f < 0 || key.lod() == f;
    }

    /** Whether fog overlay & exploration visibility gating are bypassed (non-destructive dev mode). */
    public static boolean isFogDisabled() {
        return WayfarerClientConfig.get().devDisableFog;
    }

    /**
     * Unified exploration visibility gate for live disk tile loading.
     * Base map tiers ({@code lod >= overviewBaseLod()}) are always permitted to stay resident in VRAM
     * because the independent logical cloud mask strictly seals all locked/unexplored areas.
     */
    public static boolean isAllowedByExploration(TileKey key, int minY, int maxY) {
        if (key == null || key.isCave()) {
            return true;
        }
        WayfarerClientConfig cfg = WayfarerClientConfig.get();
        if (!cfg.enabled || cfg.devDisableFog) {
            return true;
        }
        // Base map tiles stay resident safely beneath the independent logical cloud mask
        if (key.lod() >= overviewBaseLod()) {
            return true;
        }
        ExploredChunkStore explored = ExploredChunkStore.active();
        if (explored == null) {
            return true;
        }
        if (explored.isCompletelyUnexplored()) {
            return false;
        }

        double units = (double) Projection.TILE_UNITS * (1 << key.lod());
        double u0 = key.tileU() * units;
        double u1 = u0 + units;
        double v0 = key.tileV() * units;
        double v1 = v0 + units;
        double tz0 = Projection.zAt(v0, minY);
        double tz1 = Projection.zAt(v1, maxY);
        double minTz = Math.min(tz0, tz1);
        double maxTz = Math.max(tz0, tz1);

        Facing facing = Projection.facing();
        int minBx = Integer.MAX_VALUE;
        int maxBx = Integer.MIN_VALUE;
        int minBz = Integer.MAX_VALUE;
        int maxBz = Integer.MIN_VALUE;
        int[] xs = {(int) Math.floor(u0), (int) Math.ceil(u1)};
        int[] zs = {(int) Math.floor(minTz), (int) Math.ceil(maxTz)};
        for (int tx : xs) {
            for (int tz : zs) {
                int wx = facing.worldBlockX(tx, tz);
                int wz = facing.worldBlockZ(tx, tz);
                if (wx < minBx) minBx = wx;
                if (wx > maxBx) maxBx = wx;
                if (wz < minBz) minBz = wz;
                if (wz > maxBz) maxBz = wz;
            }
        }
        return explored.hasAnyExploredInChunkBox(
            (minBx >> 4) - 3, (minBz >> 4) - 3,
            (maxBx >> 4) + 3, (maxBz >> 4) + 3
        );
    }

    /** Computes dynamic LRU streaming tile cap, automatically tightening under JVM heap pressure. */
    public static int effectiveStreamingCap() {
        WayfarerClientConfig cfg = WayfarerClientConfig.get();
        boolean heapPressure = cfg.autoSafetyGuard && HardwareProfiler.isHeapUnderPressure();
        return heapPressure ? Math.max(64, cfg.maxStreamingTiles / 2) : cfg.maxStreamingTiles;
    }
}
