package dev.wayfareratlas.region;

import dev.wayfareratlas.util.SafeFiles;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Memory-efficient persistent per-dimension store of explored chunks, accumulated dwell time, and unlocked regions.
 *
 * <p>Uses 32x32-chunk (Region) buckets backed by primitive arrays ({@code long[16]} bitset for exploration
 * and lazily allocated {@code int[1024]} for dwell seconds). For a full 12000x12000 world (562,500 chunks),
 * this uses ~576 bucket objects (~70 KB for explored flags, ~2.3 MB with full dwell data) instead of
 * ~50 MB of boxed HashMap nodes.
 *
 * <p>File formats:
 * <ul>
 *   <li>DER1 (v1): int magic, int count, count * long(chunkKey)</li>
 *   <li>DER2 (v2): int magic, int count, count * (long chunkKey, int dwellSeconds)</li>
 *   <li>DER3 (v3): int magic, int regionCount, per region: (int rx, int rz, long[16] exploredBits,
 *       boolean hasDwell, optional int[1024] dwell), then int unlockedRegionCount + UTF strings</li>
 * </ul>
 */
public final class ExploredChunkStore {
    private static final Logger LOGGER = LoggerFactory.getLogger("wayfarer-atlas");
    private static final int MAGIC_V1 = 0x44455231; // "DER1"
    private static final int MAGIC_V2 = 0x44455232; // "DER2"
    private static final int MAGIC_V3 = 0x44455233; // "DER3"
    private static final String FILE_NAME = "explored_chunks.bin";

    private static volatile ExploredChunkStore activeStore;
    private static volatile BiConsumer<Integer, Integer> chunkDwellListener;

    private static final class RegionBucket {
        final long[] explored = new long[16]; // 16 * 64 = 1024 chunks
        int[] dwell; // Lazily allocated only when a chunk in this region has dwell > 0

        boolean isExplored(int idx) {
            return (this.explored[idx >>> 6] & (1L << (idx & 63))) != 0L;
        }

        boolean markExplored(int idx) {
            int word = idx >>> 6;
            long bit = 1L << (idx & 63);
            if ((this.explored[word] & bit) != 0L) {
                return false;
            }
            this.explored[word] |= bit;
            return true;
        }

        int dwellSeconds(int idx) {
            return this.dwell == null ? 0 : this.dwell[idx];
        }

        int addDwellSecond(int idx) {
            this.markExplored(idx);
            if (this.dwell == null) {
                this.dwell = new int[1024];
            }
            int cur = this.dwell[idx];
            int next = cur == Integer.MAX_VALUE ? cur : cur + 1;
            this.dwell[idx] = next;
            return next;
        }

        void setDwellSeconds(int idx, int seconds) {
            this.markExplored(idx);
            if (seconds > 0) {
                if (this.dwell == null) {
                    this.dwell = new int[1024];
                }
                this.dwell[idx] = seconds;
            }
        }

        boolean hasAnyDwell() {
            if (this.dwell == null) {
                return false;
            }
            for (int v : this.dwell) {
                if (v > 0) {
                    return true;
                }
            }
            return false;
        }
    }

    private final Path file;
    private final Object lock = new Object();
    private final Long2ObjectOpenHashMap<RegionBucket> regions = new Long2ObjectOpenHashMap<>();
    private final Set<String> unlockedRegions = new HashSet<>();
    private final AtomicLong heatVersion = new AtomicLong(1L);
    private final AtomicLong maskVersion = new AtomicLong(1L);
    private volatile int maxDwellSeconds;
    private volatile int lastScaledMaxDwell;
    private volatile boolean dirty;
    private int secondsSinceBump;

    public ExploredChunkStore(Path mapFolder) {
        this.file = mapFolder == null ? null : mapFolder.resolve(FILE_NAME);
        this.load();
    }

    public static void setActive(ExploredChunkStore store) {
        activeStore = store;
    }

    public static ExploredChunkStore active() {
        return activeStore;
    }

    /** Registers a client-side listener notified when a chunk's dwell time changes (e.g. HeatmapCache). */
    public static void setChunkDwellListener(BiConsumer<Integer, Integer> listener) {
        chunkDwellListener = listener;
    }

    public static long key(int chunkX, int chunkZ) {
        return (((long) chunkX) << 32) | (chunkZ & 0xFFFFFFFFL);
    }

    private static long regionKey(int chunkX, int chunkZ) {
        return key(chunkX >> 5, chunkZ >> 5);
    }

    private static int localIndex(int chunkX, int chunkZ) {
        return ((chunkZ & 31) << 5) | (chunkX & 31);
    }

    public long maskVersion() {
        return this.maskVersion.get();
    }

    public boolean isExplored(int chunkX, int chunkZ) {
        synchronized (this.lock) {
            RegionBucket bucket = this.regions.get(regionKey(chunkX, chunkZ));
            return bucket != null && bucket.isExplored(localIndex(chunkX, chunkZ));
        }
    }

    public void markExplored(int chunkX, int chunkZ) {
        synchronized (this.lock) {
            long rk = regionKey(chunkX, chunkZ);
            RegionBucket bucket = this.regions.get(rk);
            if (bucket == null) {
                bucket = new RegionBucket();
                this.regions.put(rk, bucket);
            }
            if (bucket.markExplored(localIndex(chunkX, chunkZ))) {
                this.dirty = true;
                this.maskVersion.incrementAndGet();
            }
        }
    }

    /** Marks a batch of packed chunk keys ({@code (cx << 32) | (cz & 0xFFFFFFFFL)}) as explored in one lock acquisition. */
    public int markExploredBatch(long[] chunkKeys) {
        if (chunkKeys == null || chunkKeys.length == 0) {
            return 0;
        }
        int added = 0;
        synchronized (this.lock) {
            long lastRk = Long.MIN_VALUE;
            RegionBucket bucket = null;
            for (long ck : chunkKeys) {
                int cx = (int) (ck >> 32);
                int cz = (int) ck;
                long rk = regionKey(cx, cz);
                if (rk != lastRk || bucket == null) {
                    lastRk = rk;
                    bucket = this.regions.get(rk);
                    if (bucket == null) {
                        bucket = new RegionBucket();
                        this.regions.put(rk, bucket);
                    }
                }
                if (bucket.markExplored(localIndex(cx, cz))) {
                    added++;
                }
            }
            if (added > 0) {
                this.dirty = true;
                this.maskVersion.incrementAndGet();
            }
        }
        return added;
    }

    public boolean isRegionUnlocked(String regionId) {
        synchronized (this.lock) {
            return this.unlockedRegions.contains(regionId);
        }
    }

    public boolean markRegionUnlocked(String regionId) {
        if (regionId == null || regionId.isEmpty()) {
            return false;
        }
        synchronized (this.lock) {
            if (this.unlockedRegions.add(regionId)) {
                this.dirty = true;
                this.maskVersion.incrementAndGet();
                return true;
            }
            return false;
        }
    }

    public Set<String> unlockedRegionsSnapshot() {
        synchronized (this.lock) {
            return Collections.unmodifiableSet(new HashSet<>(this.unlockedRegions));
        }
    }

    /** Adds one second of dwell time to the chunk the player is currently standing in. */
    public void addDwellSecond(int chunkX, int chunkZ) {
        int updated;
        synchronized (this.lock) {
            long rk = regionKey(chunkX, chunkZ);
            RegionBucket bucket = this.regions.get(rk);
            if (bucket == null) {
                bucket = new RegionBucket();
                this.regions.put(rk, bucket);
            }
            updated = bucket.addDwellSecond(localIndex(chunkX, chunkZ));
            this.dirty = true;
        }

        boolean scaleChanged = false;
        if (updated > this.maxDwellSeconds) {
            this.maxDwellSeconds = updated;
            if (this.lastScaledMaxDwell == 0
                || updated >= this.lastScaledMaxDwell * 1.15
                || updated - this.lastScaledMaxDwell >= 60) {
                this.lastScaledMaxDwell = updated;
                scaleChanged = true;
            }
        }

        if (scaleChanged) {
            // Color scale shifted noticeably: refresh visible heatmap tiles
            this.secondsSinceBump = 0;
            this.heatVersion.incrementAndGet();
        } else if (updated == 1 || ++this.secondsSinceBump >= 10) {
            // Local update only: invalidate just the tiles overlapping this chunk
            this.secondsSinceBump = 0;
            BiConsumer<Integer, Integer> listener = chunkDwellListener;
            if (listener != null) {
                listener.accept(chunkX, chunkZ);
            }
        }
    }

    public int dwellSeconds(int chunkX, int chunkZ) {
        synchronized (this.lock) {
            RegionBucket bucket = this.regions.get(regionKey(chunkX, chunkZ));
            return bucket == null ? 0 : bucket.dwellSeconds(localIndex(chunkX, chunkZ));
        }
    }

    public int maxDwellSeconds() {
        return this.maxDwellSeconds;
    }

    public long heatVersion() {
        return this.heatVersion.get();
    }

    public boolean hasAnyDwell() {
        return this.maxDwellSeconds > 0;
    }

    public int regionBucketCount() {
        synchronized (this.lock) {
            return this.regions.size();
        }
    }

    /** Clears all recorded dwell times in this dimension while keeping explored-chunk & unlocked-region records intact. */
    public void resetDwellTimes() {
        synchronized (this.lock) {
            for (RegionBucket bucket : this.regions.values()) {
                bucket.dwell = null;
            }
            this.maxDwellSeconds = 0;
            this.lastScaledMaxDwell = 0;
            this.secondsSinceBump = 0;
            this.dirty = true;
        }
        this.heatVersion.incrementAndGet();
        this.maskVersion.incrementAndGet();
        this.saveIfDirty();
    }

    /**
     * Non-destructive soft-reset: marks every chunk and region as unexplored WITHOUT deleting
     * any Diorama {@code .omt} or {@code prebaked/} map files on disk.
     */
    public void resetAllExploredAndRegions() {
        synchronized (this.lock) {
            this.regions.clear();
            this.unlockedRegions.clear();
            this.maxDwellSeconds = 0;
            this.lastScaledMaxDwell = 0;
            this.secondsSinceBump = 0;
            this.dirty = true;
        }
        this.heatVersion.incrementAndGet();
        this.maskVersion.incrementAndGet();
        this.saveIfDirty();
    }

    /** Returns true if neither any explored chunk nor any unlocked region is recorded yet. */
    public boolean isCompletelyUnexplored() {
        synchronized (this.lock) {
            return this.regions.isEmpty() && this.unlockedRegions.isEmpty();
        }
    }

    /**
     * Fast bucket-level query testing whether at least one explored chunk exists in chunk box
     * {@code [minCx..maxCx, minCz..maxCz]}. Used to keep unexplored disk tiles hidden under fog
     * without deleting any saved map files.
     */
    public boolean hasAnyExploredInChunkBox(int minCx, int minCz, int maxCx, int maxCz) {
        synchronized (this.lock) {
            if (this.regions.isEmpty()) {
                return false;
            }
            int rx0 = minCx >> 5;
            int rx1 = maxCx >> 5;
            int rz0 = minCz >> 5;
            int rz1 = maxCz >> 5;
            for (int rx = rx0; rx <= rx1; rx++) {
                for (int rz = rz0; rz <= rz1; rz++) {
                    RegionBucket bucket = this.regions.get(key(rx, rz));
                    if (bucket == null) {
                        continue;
                    }
                    int bx0 = Math.max(0, minCx - (rx << 5));
                    int bx1 = Math.min(31, maxCx - (rx << 5));
                    int bz0 = Math.max(0, minCz - (rz << 5));
                    int bz1 = Math.min(31, maxCz - (rz << 5));
                    if (bx0 == 0 && bx1 == 31 && bz0 == 0 && bz1 == 31) {
                        for (long w : bucket.explored) {
                            if (w != 0L) return true;
                        }
                    } else {
                        for (int lz = bz0; lz <= bz1; lz++) {
                            int rowBase = lz << 5;
                            for (int lx = bx0; lx <= bx1; lx++) {
                                if (bucket.isExplored(rowBase | lx)) {
                                    return true;
                                }
                            }
                        }
                    }
                }
            }
            return false;
        }
    }

    private void load() {
        if (this.file == null || !Files.exists(this.file)) {
            return;
        }
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(this.file)))) {
            int magic = in.readInt();
            int maxSec = 0;
            synchronized (this.lock) {
                if (magic == MAGIC_V1) {
                    int count = in.readInt();
                    for (int i = 0; i < count; i++) {
                        long ck = in.readLong();
                        markLoadedChunk((int) (ck >> 32), (int) ck, 0);
                    }
                    this.dirty = true; // upgrade on next save
                } else if (magic == MAGIC_V2) {
                    int count = in.readInt();
                    for (int i = 0; i < count; i++) {
                        long ck = in.readLong();
                        int sec = Math.max(0, in.readInt());
                        markLoadedChunk((int) (ck >> 32), (int) ck, sec);
                        if (sec > maxSec) {
                            maxSec = sec;
                        }
                    }
                    this.dirty = true; // upgrade on next save
                } else if (magic == MAGIC_V3) {
                    int bucketCount = in.readInt();
                    for (int i = 0; i < bucketCount; i++) {
                        int rx = in.readInt();
                        int rz = in.readInt();
                        RegionBucket bucket = new RegionBucket();
                        for (int w = 0; w < 16; w++) {
                            bucket.explored[w] = in.readLong();
                        }
                        boolean hasDwell = in.readBoolean();
                        if (hasDwell) {
                            bucket.dwell = new int[1024];
                            for (int j = 0; j < 1024; j++) {
                                int sec = Math.max(0, in.readInt());
                                bucket.dwell[j] = sec;
                                if (sec > maxSec) {
                                    maxSec = sec;
                                }
                            }
                        }
                        this.regions.put(key(rx, rz), bucket);
                    }
                    int unlockedCount = in.readInt();
                    for (int i = 0; i < unlockedCount; i++) {
                        this.unlockedRegions.add(in.readUTF());
                    }
                } else {
                    LOGGER.warn("Ignoring unknown explored-chunks file header in {}", this.file);
                    return;
                }
            }
            this.maxDwellSeconds = maxSec;
            this.lastScaledMaxDwell = maxSec;
            this.heatVersion.incrementAndGet();
        } catch (IOException e) {
            LOGGER.warn("Failed to read explored chunks from {}", this.file, e);
        }
    }

    private void markLoadedChunk(int cx, int cz, int dwellSeconds) {
        long rk = regionKey(cx, cz);
        RegionBucket bucket = this.regions.get(rk);
        if (bucket == null) {
            bucket = new RegionBucket();
            this.regions.put(rk, bucket);
        }
        bucket.setDwellSeconds(localIndex(cx, cz), dwellSeconds);
    }

    public synchronized void saveIfDirty() {
        if (!this.dirty || this.file == null) {
            return;
        }
        this.dirty = false;
        long[] regionKeys;
        long[][] exploredCopy;
        int[][] dwellCopy;
        String[] unlockedCopy;

        synchronized (this.lock) {
            int n = this.regions.size();
            regionKeys = new long[n];
            exploredCopy = new long[n][];
            dwellCopy = new int[n][];
            int idx = 0;
            for (var entry : this.regions.long2ObjectEntrySet()) {
                RegionBucket b = entry.getValue();
                regionKeys[idx] = entry.getLongKey();
                exploredCopy[idx] = Arrays.copyOf(b.explored, 16);
                dwellCopy[idx] = b.hasAnyDwell() ? Arrays.copyOf(b.dwell, 1024) : null;
                idx++;
            }
            unlockedCopy = this.unlockedRegions.toArray(new String[0]);
        }

        try {
            Files.createDirectories(this.file.getParent());
            Path tmp = this.file.resolveSibling(FILE_NAME + ".tmp");
            try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(tmp)))) {
                out.writeInt(MAGIC_V3);
                out.writeInt(regionKeys.length);
                for (int i = 0; i < regionKeys.length; i++) {
                    long rk = regionKeys[i];
                    out.writeInt((int) (rk >> 32));
                    out.writeInt((int) rk);
                    long[] bits = exploredCopy[i];
                    for (int w = 0; w < 16; w++) {
                        out.writeLong(bits[w]);
                    }
                    int[] dwell = dwellCopy[i];
                    out.writeBoolean(dwell != null);
                    if (dwell != null) {
                        for (int j = 0; j < 1024; j++) {
                            out.writeInt(dwell[j]);
                        }
                    }
                }
                out.writeInt(unlockedCopy.length);
                for (String id : unlockedCopy) {
                    out.writeUTF(id);
                }
            }
            SafeFiles.atomicMove(tmp, this.file);
        } catch (IOException e) {
            this.dirty = true;
            LOGGER.warn("Failed to save explored chunks to {}", this.file, e);
        }
    }
}
