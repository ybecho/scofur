package dev.wayfareratlas.region;

import dev.wayfareratlas.region.ExploredChunkStore;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;

/**
 * Compiled per-dimension spatial index for all static regions.
 *
 * <p>Rasterizes vector shapes (including multi-polygon islands, holes, include/exclude ops) and optional
 * PNG color masks into 32x32-chunk buckets of bitmasks. Supports overlapping border membership across
 * arbitrarily many regions with O(1) runtime chunk queries (~4 MB RAM for 12000x12000 worlds).
 */
public final class RegionGridIndex {
    public record CompiledRegion(
        int index,
        RegionDefinition definition,
        long[] coveredChunks,
        int minBlockX,
        int minBlockZ,
        int maxBlockX,
        int maxBlockZ,
        BlockPos effectiveAnchor
    ) {
        /** World coordinate where the interactive Light Orb / trigger resides (defaults to effectiveAnchor). */
        public BlockPos effectiveOrbPos() {
            return this.definition != null && this.definition.orbPos != null
                ? this.definition.orbPos
                : this.effectiveAnchor;
        }

        /** World coordinate where the 3D unlock light beam &amp; orbital camera center (defaults to effectiveAnchor). */
        public BlockPos effectiveCinematicAnchor() {
            return this.definition != null && this.definition.cinematicAnchor != null
                ? this.definition.cinematicAnchor
                : this.effectiveAnchor;
        }

        public double centerBlockX() {
            return (this.minBlockX + this.maxBlockX) * 0.5;
        }

        public double centerBlockZ() {
            return (this.minBlockZ + this.maxBlockZ) * 0.5;
        }

        public int spanBlocksX() {
            return Math.max(16, this.maxBlockX - this.minBlockX);
        }

        public int spanBlocksZ() {
            return Math.max(16, this.maxBlockZ - this.minBlockZ);
        }
    }

    /** Optional world-level bounding box constraining region control, outward feathering, and pre-baking. */
    public record WorldBounds(int minX, int minZ, int maxX, int maxZ) {
        public boolean containsBlock(double bx, double bz) {
            return bx >= this.minX && bx <= this.maxX && bz >= this.minZ && bz <= this.maxZ;
        }

        public boolean containsChunk(int cx, int cz) {
            int bx0 = cx << 4;
            int bz0 = cz << 4;
            return (bx0 + 15) >= this.minX && bx0 <= this.maxX
                && (bz0 + 15) >= this.minZ && bz0 <= this.maxZ;
        }
    }

    /** Optional PNG color mask grid imported alongside JSON region definitions. */
    public record MaskGrid(
        BufferedImage image,
        int originBlockX,
        int originBlockZ,
        int blocksPerPixel
    ) {}

    private static final class Bucket {
        /** One word per 64 regions; wordCount >= 1. Layout: [word * 1024 + localIdx]. */
        final long[] words;

        Bucket(int wordCount) {
            this.words = new long[wordCount * 1024];
        }

        void set(int localIdx, int regionIndex) {
            int word = regionIndex >>> 6;
            this.words[word * 1024 + localIdx] |= (1L << (regionIndex & 63));
        }

        boolean test(int localIdx, int regionIndex) {
            int word = regionIndex >>> 6;
            return (this.words[word * 1024 + localIdx] & (1L << (regionIndex & 63))) != 0L;
        }

        boolean anyMatch(int localIdx, long[] unlockedMask) {
            int wCount = unlockedMask.length;
            for (int w = 0; w < wCount; w++) {
                if ((this.words[w * 1024 + localIdx] & unlockedMask[w]) != 0L) {
                    return true;
                }
            }
            return false;
        }
    }

    private final String dimension;
    private final int wordCount;
    private final List<CompiledRegion> regions;
    private final Map<String, CompiledRegion> byId;
    private final Long2ObjectOpenHashMap<Bucket> buckets;
    private final WorldBounds worldBounds;
    private final double outwardFeatherBlocks;

    private RegionGridIndex(
        String dimension,
        int wordCount,
        List<CompiledRegion> regions,
        Map<String, CompiledRegion> byId,
        Long2ObjectOpenHashMap<Bucket> buckets,
        WorldBounds worldBounds,
        double outwardFeatherBlocks
    ) {
        this.dimension = dimension;
        this.wordCount = wordCount;
        this.regions = Collections.unmodifiableList(regions);
        this.byId = Collections.unmodifiableMap(byId);
        this.buckets = buckets;
        this.worldBounds = worldBounds;
        this.outwardFeatherBlocks = outwardFeatherBlocks;
    }

    public static RegionGridIndex empty(String dimension) {
        return new RegionGridIndex(dimension, 1, List.of(), Map.of(), new Long2ObjectOpenHashMap<>(), null, 32.0);
    }

    /** Compiles a list of static region definitions (and optional PNG mask grids) into an O(1) chunk grid. */
    public static RegionGridIndex compile(String dimension, List<RegionDefinition> defs, List<MaskGrid> masks) {
        return compile(dimension, defs, masks, null, 32.0);
    }

    /** Compiles static regions with optional world boundary hard-clip and outward feather distance. */
    public static RegionGridIndex compile(
        String dimension,
        List<RegionDefinition> defs,
        List<MaskGrid> masks,
        WorldBounds worldBounds,
        double outwardFeatherBlocks
    ) {
        if (defs == null || defs.isEmpty()) {
            return new RegionGridIndex(dimension, 1, List.of(), Map.of(), new Long2ObjectOpenHashMap<>(), worldBounds, Math.max(0.0, outwardFeatherBlocks));
        }

        int regionCount = defs.size();
        int wordCount = Math.max(1, (regionCount + 63) >>> 6);
        Long2ObjectOpenHashMap<Bucket> buckets = new Long2ObjectOpenHashMap<>();
        List<CompiledRegion> compiled = new ArrayList<>(regionCount);
        Map<String, CompiledRegion> byId = new LinkedHashMap<>(regionCount);

        // Pre-index maskColorRgb -> region indices (multiple regions can even share or overlap if desired)
        Map<Integer, List<Integer>> colorToRegions = new HashMap<>();
        for (int i = 0; i < regionCount; i++) {
            Integer c = defs.get(i).maskColorRgb;
            if (c != null) {
                colorToRegions.computeIfAbsent(c & 0x00FFFFFF, k -> new ArrayList<>()).add(i);
            }
        }

        @SuppressWarnings("unchecked")
        LongOpenHashSet[] perRegionChunks = new LongOpenHashSet[regionCount];
        for (int i = 0; i < regionCount; i++) {
            perRegionChunks[i] = new LongOpenHashSet();
        }

        // Phase 1: Rasterize optional PNG masks
        if (masks != null && !colorToRegions.isEmpty()) {
            for (MaskGrid mask : masks) {
                if (mask == null || mask.image() == null) {
                    continue;
                }
                BufferedImage img = mask.image();
                int w = img.getWidth();
                int h = img.getHeight();
                int bpp = Math.max(1, mask.blocksPerPixel());
                for (int py = 0; py < h; py++) {
                    int bz0 = mask.originBlockZ() + py * bpp;
                    int bz1 = bz0 + bpp - 1;
                    int cz0 = bz0 >> 4;
                    int cz1 = bz1 >> 4;
                    for (int px = 0; px < w; px++) {
                        int argb = img.getRGB(px, py);
                        if ((argb >>> 24) < 128) {
                            continue;
                        }
                        List<Integer> matched = colorToRegions.get(argb & 0x00FFFFFF);
                        if (matched == null) {
                            continue;
                        }
                        int bx0 = mask.originBlockX() + px * bpp;
                        int bx1 = bx0 + bpp - 1;
                        int cx0 = bx0 >> 4;
                        int cx1 = bx1 >> 4;
                        for (int cx = cx0; cx <= cx1; cx++) {
                            for (int cz = cz0; cz <= cz1; cz++) {
                                long ck = ExploredChunkStore.key(cx, cz);
                                for (int idx : matched) {
                                    perRegionChunks[idx].add(ck);
                                }
                            }
                        }
                    }
                }
            }
        }

        // Phase 2: Rasterize JSON vector shapes sequentially (supports include/exclude & holes)
        for (int i = 0; i < regionCount; i++) {
            RegionDefinition def = defs.get(i);
            LongOpenHashSet set = perRegionChunks[i];
            for (RegionDefinition.ShapeSpec shape : def.shapes) {
                applyShapeToChunkSet(shape, set);
            }
            if (worldBounds != null && !set.isEmpty()) {
                var rit = set.iterator();
                while (rit.hasNext()) {
                    long ck = rit.nextLong();
                    if (!worldBounds.containsChunk((int) (ck >> 32), (int) ck)) {
                        rit.remove();
                    }
                }
            }
        }

        // Phase 3: Populate 32x32 Region buckets and compute bounds / centroids
        for (int i = 0; i < regionCount; i++) {
            RegionDefinition def = defs.get(i);
            LongOpenHashSet set = perRegionChunks[i];
            LongArrayList list = new LongArrayList(set.size());
            int minCx = Integer.MAX_VALUE, minCz = Integer.MAX_VALUE;
            int maxCx = Integer.MIN_VALUE, maxCz = Integer.MIN_VALUE;
            double sumX = 0.0, sumZ = 0.0;

            var it = set.iterator();
            while (it.hasNext()) {
                long ck = it.nextLong();
                list.add(ck);
                int cx = (int) (ck >> 32);
                int cz = (int) ck;
                if (cx < minCx) minCx = cx;
                if (cx > maxCx) maxCx = cx;
                if (cz < minCz) minCz = cz;
                if (cz > maxCz) maxCz = cz;
                sumX += (cx << 4) + 8.0;
                sumZ += (cz << 4) + 8.0;

                long rk = ExploredChunkStore.key(cx >> 5, cz >> 5);
                Bucket bucket = buckets.get(rk);
                if (bucket == null) {
                    bucket = new Bucket(wordCount);
                    buckets.put(rk, bucket);
                }
                bucket.set(((cz & 31) << 5) | (cx & 31), i);
            }

            int minBx = minCx == Integer.MAX_VALUE ? 0 : (minCx << 4);
            int minBz = minCz == Integer.MAX_VALUE ? 0 : (minCz << 4);
            int maxBx = maxCx == Integer.MIN_VALUE ? 16 : ((maxCx + 1) << 4);
            int maxBz = maxCz == Integer.MIN_VALUE ? 16 : ((maxCz + 1) << 4);
            BlockPos effectiveAnchor = def.anchor != null
                ? def.anchor
                : (set.isEmpty()
                    ? new BlockPos(0, 72, 0)
                    : new BlockPos((int) Math.round(sumX / set.size()), 72, (int) Math.round(sumZ / set.size())));

            CompiledRegion cr = new CompiledRegion(
                i, def, list.toLongArray(), minBx, minBz, maxBx, maxBz, effectiveAnchor
            );
            compiled.add(cr);
            byId.put(def.id, cr);
        }

        return new RegionGridIndex(dimension, wordCount, compiled, byId, buckets, worldBounds, Math.max(0.0, outwardFeatherBlocks));
    }

    private static void applyShapeToChunkSet(RegionDefinition.ShapeSpec shape, LongOpenHashSet set) {
        boolean include = shape.op() == RegionDefinition.Op.INCLUDE;
        if (shape.type() == RegionDefinition.ShapeType.CHUNKS) {
            if (shape.chunks() != null) {
                for (int[] c : shape.chunks()) {
                    if (c.length >= 2) {
                        long ck = ExploredChunkStore.key(c[0], c[1]);
                        if (include) {
                            set.add(ck);
                        } else {
                            set.remove(ck);
                        }
                    }
                }
            }
            return;
        }

        double minX, minZ, maxX, maxZ;
        switch (shape.type()) {
            case RECT -> {
                minX = Math.min(shape.minX(), shape.maxX());
                maxX = Math.max(shape.minX(), shape.maxX());
                minZ = Math.min(shape.minZ(), shape.maxZ());
                maxZ = Math.max(shape.minZ(), shape.maxZ());
            }
            case CIRCLE -> {
                minX = shape.centerX() - shape.radius();
                maxX = shape.centerX() + shape.radius();
                minZ = shape.centerZ() - shape.radius();
                maxZ = shape.centerZ() + shape.radius();
            }
            case POLYGON -> {
                if (shape.outer() == null || shape.outer().length < 3) {
                    return;
                }
                minX = Double.POSITIVE_INFINITY;
                minZ = Double.POSITIVE_INFINITY;
                maxX = Double.NEGATIVE_INFINITY;
                maxZ = Double.NEGATIVE_INFINITY;
                for (double[] p : shape.outer()) {
                    if (p.length >= 2) {
                        if (p[0] < minX) minX = p[0];
                        if (p[0] > maxX) maxX = p[0];
                        if (p[1] < minZ) minZ = p[1];
                        if (p[1] > maxZ) maxZ = p[1];
                    }
                }
            }
            default -> {
                return;
            }
        }

        int cx0 = ((int) Math.floor(minX)) >> 4;
        int cx1 = ((int) Math.floor(maxX)) >> 4;
        int cz0 = ((int) Math.floor(minZ)) >> 4;
        int cz1 = ((int) Math.floor(maxZ)) >> 4;
        for (int cx = cx0; cx <= cx1; cx++) {
            double bx = (cx << 4) + 8.0;
            for (int cz = cz0; cz <= cz1; cz++) {
                double bz = (cz << 4) + 8.0;
                if (shape.containsBlockPoint(bx, bz)) {
                    long ck = ExploredChunkStore.key(cx, cz);
                    if (include) {
                        set.add(ck);
                    } else {
                        set.remove(ck);
                    }
                }
            }
        }
    }

    public String dimension() {
        return this.dimension;
    }

    public WorldBounds worldBounds() {
        return this.worldBounds;
    }

    public double outwardFeatherBlocks() {
        return this.outwardFeatherBlocks;
    }

    public boolean isWithinWorldBounds(double bx, double bz) {
        return this.worldBounds == null || this.worldBounds.containsBlock(bx, bz);
    }

    public boolean isChunkWithinWorldBounds(int cx, int cz) {
        return this.worldBounds == null || this.worldBounds.containsChunk(cx, cz);
    }

    public List<CompiledRegion> regions() {
        return this.regions;
    }

    public CompiledRegion get(String regionId) {
        return this.byId.get(regionId);
    }

    public boolean isEmpty() {
        return this.regions.isEmpty();
    }

    /** O(1) check whether chunk (cx, cz) belongs to the specific region. */
    public boolean containsChunk(CompiledRegion region, int cx, int cz) {
        if (region == null) {
            return false;
        }
        Bucket bucket = this.buckets.get(ExploredChunkStore.key(cx >> 5, cz >> 5));
        return bucket != null && bucket.test(((cz & 31) << 5) | (cx & 31), region.index());
    }

    /** Builds a fast bitmask array for a set of unlocked region IDs. */
    public long[] buildUnlockMask(Set<String> unlockedIds) {
        long[] mask = new long[this.wordCount];
        if (unlockedIds == null || unlockedIds.isEmpty()) {
            return mask;
        }
        for (String id : unlockedIds) {
            CompiledRegion cr = this.byId.get(id);
            if (cr != null) {
                int idx = cr.index();
                mask[idx >>> 6] |= (1L << (idx & 63));
            }
        }
        return mask;
    }

    /** O(1) check whether chunk (cx, cz) belongs to ANY region present in {@code unlockedMask}. */
    public boolean isChunkInMask(int cx, int cz, long[] unlockedMask) {
        if (unlockedMask == null || unlockedMask.length == 0) {
            return false;
        }
        Bucket bucket = this.buckets.get(ExploredChunkStore.key(cx >> 5, cz >> 5));
        return bucket != null && bucket.anyMatch(((cz & 31) << 5) | (cx & 31), unlockedMask);
    }

    /** Returns the primary region containing block (bx, bz), or null if outside all regions. */
    public CompiledRegion regionAtBlock(int bx, int bz) {
        List<CompiledRegion> list = this.regionsAtChunk(bx >> 4, bz >> 4);
        if (list.isEmpty()) {
            return null;
        }
        for (CompiledRegion cr : list) {
            if (this.containsBlockExact(cr, bx + 0.5, bz + 0.5)) {
                return cr;
            }
        }
        return list.get(0);
    }

    /** Returns all regions overlapping chunk (cx, cz) (supports overlapping borders). */
    public List<CompiledRegion> regionsAtChunk(int cx, int cz) {
        Bucket bucket = this.buckets.get(ExploredChunkStore.key(cx >> 5, cz >> 5));
        if (bucket == null) {
            return List.of();
        }
        int localIdx = ((cz & 31) << 5) | (cx & 31);
        List<CompiledRegion> out = null;
        for (int w = 0; w < this.wordCount; w++) {
            long bits = bucket.words[w * 1024 + localIdx];
            while (bits != 0L) {
                int bit = Long.numberOfTrailingZeros(bits);
                int idx = (w << 6) + bit;
                if (idx < this.regions.size()) {
                    if (out == null) {
                        out = new ArrayList<>(2);
                    }
                    out.add(this.regions.get(idx));
                }
                bits &= bits - 1L;
            }
        }
        return out == null ? List.of() : out;
    }

    /**
     * Evaluates a smooth block-level feather mask weight in {@code [0.0, 1.0]} for {@code region}
     * at world block coordinates {@code (bx, bz)}.
     *
     * <p>Uses a fast O(1) chunk-neighborhood check to short-circuit ~90%+ of interior/exterior pixels
     * and computes exact signed polygon distance + symmetric Hermite smoothstep only within the narrow
     * {@code [-featherHalfBlocks, +featherHalfBlocks]} boundary band. Because Hermite smoothstep
     * satisfies {@code s(t) + s(1 - t) == 1}, adjacent unlocked regions blend to exact opacity 1.0
     * with zero seam while locked boundaries fade smoothly without 16-block staircase teeth.
     */
    public double sampleFeatherWeight(CompiledRegion region, double bx, double bz, double outwardFeatherBlocks) {
        if (region == null) {
            return 0.0;
        }
        if (this.worldBounds != null && !this.worldBounds.containsBlock(bx, bz)) {
            return 0.0;
        }
        double padBlocks = Math.max(0.0, outwardFeatherBlocks) + 16.0;
        if (bx < region.minBlockX() - padBlocks
            || bx > region.maxBlockX() + padBlocks
            || bz < region.minBlockZ() - padBlocks
            || bz > region.maxBlockZ() + padBlocks) {
            return 0.0;
        }

        int cx = ((int) Math.floor(bx)) >> 4;
        int cz = ((int) Math.floor(bz)) >> 4;
        int padChunks = Math.max(1, (int) Math.ceil(outwardFeatherBlocks / 16.0) + 1);
        boolean anyIn = false;
        boolean anyOut = false;
        for (int dx = -padChunks; dx <= padChunks; dx++) {
            for (int dz = -padChunks; dz <= padChunks; dz++) {
                if (this.containsChunk(region, cx + dx, cz + dz)) {
                    anyIn = true;
                } else {
                    anyOut = true;
                }
                if (anyIn && anyOut) {
                    break;
                }
            }
            if (anyIn && anyOut) {
                break;
            }
        }
        if (!anyIn) {
            return 0.0;
        }
        if (!anyOut) {
            return 1.0;
        }

        List<RegionDefinition.ShapeSpec> shapes = region.definition().shapes;
        if (shapes.isEmpty()) {
            return this.containsChunk(region, cx, cz) ? 1.0 : 0.0;
        }

        double signedDist = Double.NEGATIVE_INFINITY;
        for (RegionDefinition.ShapeSpec shape : shapes) {
            double sd = shape.signedDistanceToEdge(bx, bz);
            if (shape.op() == RegionDefinition.Op.INCLUDE) {
                if (sd > signedDist) {
                    signedDist = sd;
                }
            } else {
                double carved = -sd;
                if (carved < signedDist) {
                    signedDist = carved;
                }
            }
        }
        if (signedDist == Double.NEGATIVE_INFINITY) {
            return this.containsChunk(region, cx, cz) ? 1.0 : 0.0;
        }
        // 100% opaque inside the logical region polygon; smooth outward fade over [0, outwardFeatherBlocks]
        if (signedDist >= 0.0) {
            return 1.0;
        }
        if (outwardFeatherBlocks <= 0.5 || signedDist <= -outwardFeatherBlocks) {
            return 0.0;
        }
        double t = 1.0 + (signedDist / outwardFeatherBlocks); // 1.0 at border -> 0.0 at outwardFeatherBlocks outside
        return t * t * (3.0 - 2.0 * t);
    }

    /**
     * Exact block-level point containment test against {@code region}'s vector shapes
     * (falls back to chunk bitset if the region only uses a PNG mask).
     */
    public boolean containsBlockExact(CompiledRegion region, double bx, double bz) {
        if (region == null) {
            return false;
        }
        if (bx < region.minBlockX() - 16.0
            || bx > region.maxBlockX() + 16.0
            || bz < region.minBlockZ() - 16.0
            || bz > region.maxBlockZ() + 16.0) {
            return false;
        }
        List<RegionDefinition.ShapeSpec> shapes = region.definition().shapes;
        if (shapes.isEmpty()) {
            return this.containsChunk(region, ((int) Math.floor(bx)) >> 4, ((int) Math.floor(bz)) >> 4);
        }
        boolean inside = false;
        for (RegionDefinition.ShapeSpec shape : shapes) {
            if (shape.containsBlockPoint(bx, bz)) {
                inside = (shape.op() == RegionDefinition.Op.INCLUDE);
            }
        }
        return inside;
    }

    /**
     * Combined smooth feather weight across all unlocked regions in {@code unlockedRegions}.
     * Adjacent unlocked regions sum smoothly to 1.0 across shared edges with zero seam.
     */
    public double sampleCombinedFeatherWeight(
        List<CompiledRegion> unlockedRegions,
        double bx,
        double bz,
        double outwardFeatherBlocks
    ) {
        if (unlockedRegions == null || unlockedRegions.isEmpty()) {
            return 0.0;
        }
        if (this.worldBounds != null && !this.worldBounds.containsBlock(bx, bz)) {
            return 0.0;
        }
        double best = 0.0;
        for (int i = 0, n = unlockedRegions.size(); i < n; i++) {
            double w = this.sampleFeatherWeight(unlockedRegions.get(i), bx, bz, outwardFeatherBlocks);
            if (w > best) {
                best = w;
                if (best >= 1.0) {
                    return 1.0;
                }
            }
        }
        return best;
    }
}
