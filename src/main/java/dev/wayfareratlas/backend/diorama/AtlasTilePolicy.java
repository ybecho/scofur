package dev.wayfareratlas.backend.diorama;

import dev.diorama.Facing;
import dev.diorama.Projection;
import dev.diorama.bake.TileKey;
import dev.wayfareratlas.api.ExploreEvents;
import dev.wayfareratlas.config.WayfarerClientConfig;
import dev.wayfareratlas.region.ExploredChunkStore;
import dev.wayfareratlas.region.RegionGridIndex;
import dev.wayfareratlas.region.RegionRegistry;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.util.Mth;

/**
 * Single Source of Truth for all tile LOD, pinning, streaming LRU eviction, prewarming,
 * exploration visibility, and developer override decisions.
 *
 * <p>Eliminates scattered, conflicting LOD checks across {@code MapLevelMixin},
 * {@code MapViewportMixin}, {@code NativePrebakePacker}, and {@code PrebakedTileMerger}.
 * Future P1 per-region persistent HD pinning hooks cleanly into {@link #isPinned(TileKey)}.
 */
public final class AtlasTilePolicy {
    /** Default Top-Down overview base LOD for fast region unlocks and silent pre-baking. */
    public static final int DEFAULT_OVERVIEW_LOD = 3;
    /** Hard VRAM safety ceiling on total per-region persistent HD pinned tiles. */
    public static final int MAX_PINNED_HD_TILES = 1200;

    private static volatile Set<TileKey> pinnedHdKeys = Set.of();
    private static volatile String pinnedHdDimension = "";
    private static volatile boolean pinnedHdDirty = true;

    static {
        ExploreEvents.onRegionsReloaded(AtlasTilePolicy::invalidatePinnedHdCache);
    }

    private AtlasTilePolicy() {}

    public static void invalidatePinnedHdCache() {
        pinnedHdDirty = true;
    }

    /** Returns the number of currently pinned local high-res (LOD 0..2) tiles for VRAM accounting. */
    public static int pinnedHdTileCount() {
        return pinnedHdKeys.size();
    }

    /**
     * Rebuilds (if dirty) and returns the set of locally pinned high-res {@link TileKey}s for
     * regions configured with {@code persistentPinLod} (in JSON or {@code client.json}), capped
     * safely by {@link #MAX_PINNED_HD_TILES}.
     */
    public static Set<TileKey> pinnedHdTileKeys(String dimension, int minY, int maxY) {
        if (dimension == null) {
            return Set.of();
        }
        if (!pinnedHdDirty && dimension.equals(pinnedHdDimension)) {
            return pinnedHdKeys;
        }
        WayfarerClientConfig cfg = WayfarerClientConfig.get();
        RegionGridIndex index = RegionRegistry.indexFor(dimension);
        if (index.isEmpty()) {
            pinnedHdDimension = dimension;
            pinnedHdKeys = Set.of();
            pinnedHdDirty = false;
            return pinnedHdKeys;
        }
        int globalPin = cfg.pinnedMinLod;
        Set<TileKey> next = new HashSet<>();
        for (RegionGridIndex.CompiledRegion region : index.regions()) {
            int pinLod = cfg.effectiveRegionPinLod(region.definition().id, region.definition().persistentPinLod);
            if (pinLod < 0 || pinLod >= globalPin) {
                continue;
            }
            for (int lod = globalPin - 1; lod >= pinLod; lod--) {
                for (TileKey k : PrebakedTileMerger.tileKeysForRegionAtLod(region, minY, maxY, lod)) {
                    if (next.size() >= MAX_PINNED_HD_TILES) {
                        break;
                    }
                    next.add(k);
                }
                if (next.size() >= MAX_PINNED_HD_TILES) {
                    break;
                }
            }
        }
        pinnedHdDimension = dimension;
        pinnedHdKeys = Collections.unmodifiableSet(next);
        pinnedHdDirty = false;
        return pinnedHdKeys;
    }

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
     * returns {@code true} if {@code key} (at {@code lod >= baseLod}) sits entirely inside an
     * already-unlocked region where the map pack's complete base map is authoritative — preventing
     * redundant CPU/disk shrink overhead while still allowing walked chunks in LOCKED regions
     * to shrink up to LOD 3 normally so zooming out never hides on-foot exploration.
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
     * Minimum LOD that remains permanently pinned in VRAM and prewarmed on world join.
     * Under dev single-LOD lock, only the locked LOD is prewarmed/pinned.
     */
    public static int effectivePinMinLod() {
        int f = forcedLod();
        return f >= 0 ? f : WayfarerClientConfig.get().pinnedMinLod;
    }

    /**
     * Whether {@code key} is pinned permanently in GPU VRAM (exempt from LRU streaming eviction).
     * Future per-region persistent HD pinning only needs to add a check right here.
     */
    public static boolean isPinned(TileKey key) {
        if (key == null || key.isCave()) {
            return false;
        }
        int f = forcedLod();
        if (f >= 0) {
            return key.lod() == f;
        }
        return key.lod() >= WayfarerClientConfig.get().pinnedMinLod || pinnedHdKeys.contains(key);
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
     * Unified exploration visibility gate: returns {@code true} if {@code key} is allowed to be
     * loaded from disk into {@code MapLevel} based on current exploration state & dev toggles.
     */
    public static boolean isAllowedByExploration(TileKey key, int minY, int maxY) {
        if (key == null || key.isCave()) {
            return true;
        }
        WayfarerClientConfig cfg = WayfarerClientConfig.get();
        if (!cfg.enabled || cfg.devDisableFog) {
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
        // Pad by 3 chunks (48 blocks) so 32-block outward feathered borders always remain visible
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
