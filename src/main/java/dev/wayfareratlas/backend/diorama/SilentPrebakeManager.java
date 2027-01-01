package dev.wayfareratlas.backend.diorama;

import dev.wayfareratlas.api.ExploreEvents;
import dev.wayfareratlas.region.ExploredChunkStore;
import dev.wayfareratlas.region.RegionGridIndex;
import dev.wayfareratlas.region.RegionRegistry;

import dev.diorama.Facing;
import dev.diorama.MapSession;
import dev.diorama.Projection;
import dev.diorama.bake.BlockLooks;
import dev.diorama.bake.ChunkSource;
import dev.diorama.bake.TileBaker;
import dev.diorama.bake.TileImage;
import dev.diorama.bake.TileKey;
import dev.diorama.bake.TileSpots;
import dev.diorama.bake.TurnedSource;
import dev.diorama.data.SavedChunkSource;
import dev.diorama.data.SavedChunks;
import dev.diorama.data.TileStore;
import dev.wayfareratlas.config.WayfarerClientConfig;
import dev.wayfareratlas.util.SafeFiles;
import dev.diorama.render.MapLevel;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Progressive, spoiler-free singleplayer background pre-baker + multi-threaded urgent unlock baker.
 *
 * <p>While the player plays normally, a gentle low-priority daemon thread pre-bakes unrendered
 * world-save chunks (starting radially outward from the player's current position) into an isolated
 * hidden {@code prebaked/} {@link TileStore}. Already-baked tiles are recorded in
 * {@code prebaked_progress.bin} and are NEVER baked a second time.
 *
 * <p>When a region unlocks, any tiles not yet pre-baked are sorted radially outward from the tower
 * anchor and dispatched across a multi-core urgent worker pool ({@code 2..6} threads) with O(1)
 * direct in-memory merging and debounced overview flushes so the entire region renders rapidly
 * during the unlock cinematic.
 */
public final class SilentPrebakeManager {
    private static final Logger LOGGER = LoggerFactory.getLogger("wayfarer-atlas");
    private static final int PROGRESS_MAGIC = 0x50424B31; // "PBK1"
    private static final String PROGRESS_FILE = "prebaked_progress.bin";

    /** Idle background pre-bake pacing (gentle while unpaused, quicker while paused). */
    private static final long PACE_UNPAUSED_MS = 100L;
    private static final long PACE_PAUSED_MS = 15L;
    private static final long HEAP_BACKOFF_MS = 1500L;

    /** Flush overview LODs every N urgent merged tiles or every 450 ms during an active reveal. */
    private static final int CATCHUP_BATCH_TILES = 10;
    private static final long CATCHUP_INTERVAL_MS = 450L;

    private static volatile SilentPrebakeManager active;

    private final ClientLevel level;
    private final MapLevel map;
    private final String dimension;
    private final Path rootFolder;
    private final Path progressFile;
    private final TileStore prebakedStore;
    private final SavedChunks savedChunks;
    private final SavedChunkSource chunkSource;

    private final Set<TileKey> bakedKeys = ConcurrentHashMap.newKeySet();
    private final Set<TileKey> batchBakedKeys = ConcurrentHashMap.newKeySet();
    private final ConcurrentLinkedQueue<TileKey> urgentQueue = new ConcurrentLinkedQueue<>();
    private final Set<TileKey> urgentEnqueued = ConcurrentHashMap.newKeySet();
    private final Set<TileKey> pendingOverviewRefresh = ConcurrentHashMap.newKeySet();
    private final Deque<TileKey> backgroundQueue = new ArrayDeque<>();
    private final CountDownLatch stopLatch = new CountDownLatch(1);
    private final Thread bgWorker;
    private final int urgentThreadCount;
    private final ExecutorService urgentPool;
    private final ExecutorService catchUpPool;

    private final AtomicInteger activeUrgentWorkers = new AtomicInteger();
    private final AtomicInteger urgentMergedSinceCatchUp = new AtomicInteger();
    private final AtomicLong lastCatchUpMs = new AtomicLong();
    private final AtomicBoolean catchUpRunning = new AtomicBoolean();
    private final AtomicBoolean catchUpPending = new AtomicBoolean();

    private volatile boolean progressDirty;
    private volatile int bakedThisSession;
    private volatile int totalPlanned;

    // --- One-Click Batch LOD Prebaker state ---
    private final ConcurrentLinkedQueue<TileKey> batchQueue = new ConcurrentLinkedQueue<>();
    private final AtomicInteger batchActiveWorkers = new AtomicInteger();
    private final AtomicInteger batchCompleted = new AtomicInteger();
    private final AtomicInteger batchFreshlyBaked = new AtomicInteger();
    private volatile int batchTargetLod = 3;
    private volatile int batchTotal = 0;
    private volatile int batchSkippedExisting = 0;
    private volatile boolean batchRunning = false;
    private volatile boolean batchPaused = false;
    private volatile boolean batchCancelled = false;
    private volatile boolean batchOverwrite = false;
    private volatile long batchStartMs = 0L;
    private volatile String batchStatusMessage = "空闲 · 可一键预烘焙任意 LOD 到隐藏缓存池";

    private SilentPrebakeManager(
        ClientLevel level,
        MapLevel map,
        String dimension,
        Path rootFolder,
        TileStore prebakedStore,
        SavedChunks savedChunks
    ) {
        this.level = level;
        this.map = map;
        this.dimension = dimension;
        this.rootFolder = rootFolder;
        this.progressFile = rootFolder.resolve(PROGRESS_FILE);
        this.prebakedStore = prebakedStore;
        this.savedChunks = savedChunks;
        this.chunkSource = new SavedChunkSource(map.world(), savedChunks, null);
        this.loadProgress();

        int cores = HardwareProfiler.current().cpuCores();
        this.urgentThreadCount = Math.max(2, Math.min(6, cores - 1));
        AtomicInteger workerIdx = new AtomicInteger();
        this.urgentPool = Executors.newFixedThreadPool(this.urgentThreadCount, r -> {
            Thread t = new Thread(r, "diorama-urgent-bake-" + workerIdx.incrementAndGet());
            t.setDaemon(true);
            t.setPriority(Thread.NORM_PRIORITY);
            return t;
        });
        this.catchUpPool = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "diorama-overview-flush");
            t.setDaemon(true);
            t.setPriority(Thread.NORM_PRIORITY);
            return t;
        });

        this.bgWorker = new Thread(this::runBackgroundLoop, "diorama-silent-prebake");
        this.bgWorker.setDaemon(true);
        this.bgWorker.setPriority(Thread.MIN_PRIORITY);
    }

    static {
        ExploreEvents.onRegionsReloaded(() -> {
            SilentPrebakeManager cur = active;
            if (cur != null) {
                cur.replan();
            }
        });
    }

    /** Re-queues any newly loaded regions into the background pre-baker without losing prior progress. */
    public void replan() {
        if (this.stopLatch.getCount() == 0) {
            return;
        }
        this.catchUpPool.execute(this::planRegionTiles);
    }

    public static SilentPrebakeManager active() {
        return active;
    }

    /** Starts the singleplayer silent pre-baker if enabled and a local world save exists. */
    public static void startIfEligible(ClientLevel level, MapLevel map) {
        stopActive();
        WayfarerClientConfig cfg = WayfarerClientConfig.get();
        if (!cfg.regionSystemEnabled || !cfg.backgroundPrebakeEnabled) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        IntegratedServer server = mc.getSingleplayerServer();
        if (server == null || level == null || map == null) {
            return;
        }
        TileStore liveStore = map.savedMap();
        if (liveStore == null) {
            return;
        }

        SavedChunks save = SavedChunks.open(level, map.roofless());
        if (save == null) {
            return;
        }

        String dim = level.dimension().location().toString();
        Path prebakeRoot = resolvePrebakeRoot(server, liveStore.folder(), dim, cfg.prebakeInWorldSave);
        try {
            Files.createDirectories(prebakeRoot);
        } catch (IOException e) {
            LOGGER.warn("Failed to create prebake directory {}", prebakeRoot, e);
            save.close();
            return;
        }

        TileStore store = new TileStore(prebakeRoot);
        SilentPrebakeManager mgr = new SilentPrebakeManager(level, map, dim, prebakeRoot, store, save);
        active = mgr;
        mgr.bgWorker.start();
        LOGGER.info(
            "[Wayfarer Atlas] Silent pre-baker started for {} -> {} (urgent workers: {})",
            dim, prebakeRoot, mgr.urgentThreadCount
        );
    }

    public static void stopActive() {
        SilentPrebakeManager cur = active;
        active = null;
        if (cur != null) {
            cur.stop();
        }
    }

    public TileStore prebakedStore() {
        return this.prebakedStore;
    }

    public Path rootFolder() {
        return this.rootFolder;
    }

    public int bakedCount() {
        return Math.max(this.bakedKeys.size(), this.batchBakedKeys.size());
    }

    public int totalPlannedCount() {
        return this.totalPlanned;
    }

    /** O(1) render-thread-safe check whether {@code key} is ready inside {@code prebakedStore}. */
    public boolean hasPrebakedTile(TileKey key) {
        return key != null && (this.bakedKeys.contains(key) || this.batchBakedKeys.contains(key));
    }

    /** Returns live progress snapshot of the one-click batch baker (or active silent background baker when idle). */
    public dev.wayfareratlas.api.MapBackend.PrebakeStatus batchPrebakeStatus() {
        int done = this.batchCompleted.get();
        int total = this.batchTotal;
        if (!this.batchRunning && total <= 0 && this.totalPlanned > 0) {
            int bgDone = Math.min(this.totalPlanned, this.bakedCount());
            String bgMsg = bgDone >= this.totalPlanned
                ? "后台静默预烘焙已全部就绪 (LOD " + AtlasTilePolicy.overviewBaseLod() + ")"
                : "后台静默预烘焙进行中 (LOD " + AtlasTilePolicy.overviewBaseLod() + ")…";
            return new dev.wayfareratlas.api.MapBackend.PrebakeStatus(
                true, false, false, AtlasTilePolicy.overviewBaseLod(),
                bgDone, this.totalPlanned, 0, 0.0, -1L, 1, bgMsg
            );
        }
        int fresh = this.batchFreshlyBaked.get();
        double rate = 0.0;
        long eta = -1L;
        if (this.batchRunning && !this.batchPaused && this.batchStartMs > 0L) {
            double elapsedSec = Math.max(0.5, (System.currentTimeMillis() - this.batchStartMs) / 1000.0);
            rate = fresh / elapsedSec;
            int rem = Math.max(0, total - done);
            if (rate > 0.05) {
                eta = Math.round(rem / rate);
            }
        }
        return new dev.wayfareratlas.api.MapBackend.PrebakeStatus(
            true,
            this.batchRunning,
            this.batchPaused,
            this.batchTargetLod,
            done,
            total,
            this.batchSkippedExisting,
            rate,
            eta,
            this.urgentThreadCount,
            this.batchStatusMessage
        );
    }

    public boolean startBatchLodPrebake(int targetLod) {
        return this.startBatchLodPrebake(targetLod, false);
    }

    /**
     * Starts a multi-threaded one-click prebake of all regions at {@code targetLod} into the hidden
     * {@code prebaked/} TileStore (and automatically rebuilds parent overview levels {@code targetLod+1..11}).
     * When {@code overwriteExisting} is true, previously cached tiles at {@code targetLod..11} are
     * cleanly cleared and re-baked from scratch.
     */
    public boolean startBatchLodPrebake(int targetLod, boolean overwriteExisting) {
        if (this.stopLatch.getCount() == 0) {
            return false;
        }
        if (this.batchRunning) {
            this.batchPaused = false;
            return true;
        }
        RegionGridIndex index = RegionRegistry.indexFor(this.dimension);
        if (index.isEmpty()) {
            this.batchStatusMessage = "当前维度无已加载区域，请先配置区域 JSON";
            return false;
        }

        int lod = Math.max(0, Math.min(6, targetLod));
        this.batchTargetLod = lod;
        this.batchOverwrite = overwriteExisting;
        this.batchPaused = false;
        this.batchCancelled = false;
        this.batchQueue.clear();
        this.batchCompleted.set(0);
        this.batchFreshlyBaked.set(0);
        this.batchTotal = 0;
        this.batchSkippedExisting = 0;
        this.batchStartMs = System.currentTimeMillis();
        this.batchRunning = true;
        this.batchStatusMessage = overwriteExisting
            ? "正在清理旧 LOD " + lod + " 缓存并扫描全区瓦片…"
            : "正在扫描所有区域的 LOD " + lod + " 瓦片范围…";

        this.catchUpPool.execute(() -> {
            try {
                if (overwriteExisting) {
                    this.deletePrebakedLodRange(lod);
                    this.batchBakedKeys.removeIf(k -> k.lod() >= lod);
                    if (lod == 0) {
                        this.bakedKeys.clear();
                        this.progressDirty = true;
                    }
                }
                int minY = this.map.minY();
                int maxY = this.map.maxY();
                Set<TileKey> allKeys = new HashSet<>();
                for (RegionGridIndex.CompiledRegion region : index.regions()) {
                    allKeys.addAll(PrebakedTileMerger.tileKeysForRegionAtLod(region, minY, maxY, lod));
                }
                if (allKeys.isEmpty() || this.batchCancelled || this.stopLatch.getCount() == 0) {
                    this.batchRunning = false;
                    this.batchStatusMessage = "未找到可烘焙瓦片";
                    return;
                }

                Set<TileKey> alreadyOnDisk = overwriteExisting ? Set.of() : this.prebakedStore.saved(lod);
                this.batchBakedKeys.addAll(alreadyOnDisk);
                List<TileKey> todo = new ArrayList<>(allKeys.size());
                int skipped = 0;
                for (TileKey k : allKeys) {
                    if (!overwriteExisting && (alreadyOnDisk.contains(k) || (lod == 0 && this.bakedKeys.contains(k)))) {
                        skipped++;
                    } else {
                        todo.add(k);
                    }
                }
                this.batchTotal = allKeys.size();
                this.batchSkippedExisting = skipped;
                this.batchCompleted.set(skipped);

                if (todo.isEmpty()) {
                    this.batchStatusMessage = "LOD " + lod + " 全部 " + allKeys.size() + " 张瓦片已存在于缓存池，正在校验上层概览…";
                    try {
                        this.prebakedStore.catchUp();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    this.batchRunning = false;
                    this.batchStatusMessage = "LOD " + lod + " 已全部就绪 (" + allKeys.size() + " 张，断点跳过)";
                    return;
                }

                // Sort radially outward from viewer or map origin
                Entity viewer = MapSession.viewer();
                double units = (double) Projection.TILE_UNITS * (1 << lod);
                double refU = viewer != null ? Projection.u(viewer.getX(), viewer.getZ()) / units : 0.0;
                double refV = viewer != null ? Projection.v(viewer.getX(), viewer.getY(), viewer.getZ()) / units : 0.0;
                todo.sort(Comparator.comparingDouble(k -> {
                    double du = (k.tileU() + 0.5) - refU;
                    double dv = (k.tileV() + 0.5) - refV;
                    return du * du + dv * dv;
                }));

                this.batchQueue.addAll(todo);
                this.batchStartMs = System.currentTimeMillis();
                this.batchStatusMessage = "正在烘焙 LOD " + lod + " (" + this.urgentThreadCount + " 线程并发)…";
                LOGGER.info(
                    "[Wayfarer Atlas] Starting batch LOD {} prebake: {} total ({} cached, {} to bake) across {} threads",
                    lod, allKeys.size(), skipped, todo.size(), this.urgentThreadCount
                );
                this.launchBatchWorkers();
            } catch (Throwable t) {
                this.batchRunning = false;
                this.batchStatusMessage = "预烘焙初始化失败: " + t.getMessage();
                LOGGER.warn("[Wayfarer Atlas] Batch LOD prebake planning failed", t);
            }
        });
        return true;
    }

    public void togglePauseBatchPrebake() {
        if (!this.batchRunning) {
            return;
        }
        this.batchPaused = !this.batchPaused;
        this.batchStatusMessage = this.batchPaused
            ? "已暂停 LOD " + this.batchTargetLod + " 预烘焙"
            : "继续烘焙 LOD " + this.batchTargetLod + "…";
    }

    public void cancelBatchPrebake() {
        if (!this.batchRunning) {
            return;
        }
        this.batchCancelled = true;
        this.batchPaused = false;
        this.batchQueue.clear();
        this.batchStatusMessage = "已取消（已烘完瓦片已保留，可断点续烘）";
    }

    private void launchBatchWorkers() {
        while (this.batchActiveWorkers.get() < this.urgentThreadCount && !this.batchQueue.isEmpty()) {
            if (this.batchActiveWorkers.incrementAndGet() > this.urgentThreadCount) {
                this.batchActiveWorkers.decrementAndGet();
                break;
            }
            this.urgentPool.execute(this::runBatchWorker);
        }
    }

    private void runBatchWorker() {
        try {
            while (this.stopLatch.getCount() > 0 && !this.batchCancelled) {
                if (this.batchPaused) {
                    if (this.sleep(200L)) {
                        break;
                    }
                    continue;
                }
                if (HardwareProfiler.isHeapUnderPressure() || this.prebakedStore.unwrittenTiles() > 48) {
                    if (this.sleep(120L)) {
                        break;
                    }
                    continue;
                }
                TileKey next = this.batchQueue.poll();
                if (next == null) {
                    break;
                }
                BlockLooks looks = BlockLooks.get();
                if (looks == null) {
                    this.batchQueue.add(next);
                    if (this.sleep(250L)) {
                        break;
                    }
                    continue;
                }
                TileImage img = this.bakeSingleTileImage(next, looks, this.batchOverwrite);
                if (img != null) {
                    this.batchBakedKeys.add(next);
                    if (next.lod() == 0) {
                        this.bakedKeys.add(next);
                        this.progressDirty = true;
                    }
                }
                this.batchFreshlyBaked.incrementAndGet();
                this.batchCompleted.incrementAndGet();
            }
        } catch (Throwable t) {
            if (this.stopLatch.getCount() > 0) {
                LOGGER.warn("[Wayfarer Atlas] Batch LOD worker error", t);
            }
        } finally {
            int rem = this.batchActiveWorkers.decrementAndGet();
            if (rem <= 0 && (this.batchQueue.isEmpty() || this.batchCancelled || this.stopLatch.getCount() == 0)) {
                boolean cancelled = this.batchCancelled;
                int lod = this.batchTargetLod;
                int done = this.batchCompleted.get();
                int total = this.batchTotal;
                this.saveProgressIfDirty();
                if (this.stopLatch.getCount() > 0) {
                    this.batchStatusMessage = cancelled
                        ? "已停止（已完成 " + done + "/" + total + "，正在刷盘…）"
                        : "正在生成上层概览 LOD " + (lod + 1) + "..11 并刷盘…";
                    this.catchUpPool.execute(() -> {
                        try {
                            this.prebakedStore.catchUp();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        } finally {
                            this.batchRunning = false;
                            this.batchPaused = false;
                            this.batchStatusMessage = cancelled
                                ? "已取消 (" + done + "/" + total + " 已保存)"
                                : "完成！LOD " + lod + " 及上层概览共就绪 " + done + "/" + total + " 张";
                            LOGGER.info("[Wayfarer Atlas] Batch LOD {} prebake finished: {}/{} (cancelled={})", lod, done, total, cancelled);
                        }
                    });
                } else {
                    this.batchRunning = false;
                }
            }
        }
    }

    /** Convenience overload prioritizing tiles without a specific region anchor. */
    public void prioritizeTiles(Collection<TileKey> keys) {
        this.prioritizeTiles(keys, null);
    }

    /**
     * Sorts missing tiles of a freshly unlocked region radially outward from its anchor (or player)
     * and launches the multi-threaded urgent baker pool to materialize & merge them at full speed.
     */
    public void prioritizeTiles(Collection<TileKey> keys, RegionGridIndex.CompiledRegion region) {
        if (keys == null || keys.isEmpty() || this.stopLatch.getCount() == 0) {
            return;
        }
        List<TileKey> sorted = new ArrayList<>(keys.size());
        for (TileKey k : keys) {
            if (k != null && !this.bakedKeys.contains(k) && this.urgentEnqueued.add(k)) {
                sorted.add(k);
            }
        }
        if (sorted.isEmpty()) {
            return;
        }

        double centerTu = 0.0;
        double centerTv = 0.0;
        if (region != null) {
            BlockPos anchor = region.effectiveAnchor();
            centerTu = Projection.u(anchor.getX() + 0.5, anchor.getZ() + 0.5) / Projection.TILE_UNITS;
            centerTv = Projection.v(anchor.getX() + 0.5, anchor.getY(), anchor.getZ() + 0.5) / Projection.TILE_UNITS;
        } else {
            Entity viewer = MapSession.viewer();
            if (viewer != null) {
                centerTu = Projection.u(viewer.getX(), viewer.getZ()) / Projection.TILE_UNITS;
                centerTv = Projection.v(viewer.getX(), viewer.getY(), viewer.getZ()) / Projection.TILE_UNITS;
            }
        }
        final double refU = centerTu;
        final double refV = centerTv;
        sorted.sort(Comparator.comparingDouble(k -> {
            double du = (k.tileU() + 0.5) - refU;
            double dv = (k.tileV() + 0.5) - refV;
            return du * du + dv * dv;
        }));

        this.urgentQueue.addAll(sorted);
        LOGGER.info(
            "[Wayfarer Atlas] Queued {} urgent tiles across {} parallel workers{}",
            sorted.size(), this.urgentThreadCount,
            region != null ? " for region '" + region.definition().id + "'" : ""
        );
        this.launchUrgentWorkers();
    }

    private void launchUrgentWorkers() {
        while (this.activeUrgentWorkers.get() < this.urgentThreadCount && !this.urgentQueue.isEmpty()) {
            if (this.activeUrgentWorkers.incrementAndGet() > this.urgentThreadCount) {
                this.activeUrgentWorkers.decrementAndGet();
                break;
            }
            this.urgentPool.execute(this::runUrgentWorker);
        }
    }

    private void runUrgentWorker() {
        try {
            while (this.stopLatch.getCount() > 0) {
                TileKey next = this.urgentQueue.poll();
                if (next == null) {
                    break;
                }
                this.urgentEnqueued.remove(next);
                if (this.bakedKeys.contains(next)) {
                    continue;
                }

                // Wait briefly if JVM heap is critically high or TileStore writer queue is saturated
                TileStore live = this.map.savedMap();
                if (HardwareProfiler.isHeapUnderPressure() || (live != null && live.unwrittenTiles() > 64)) {
                    if (this.sleep(80L)) {
                        break;
                    }
                }

                BlockLooks looks = BlockLooks.get();
                if (looks == null) {
                    this.urgentQueue.add(next);
                    if (this.sleep(250L)) {
                        break;
                    }
                    continue;
                }

                TileImage img = this.bakeSingleTileImage(next, looks);
                if (img != null) {
                    this.bakedKeys.add(next);
                    this.bakedThisSession++;
                    this.progressDirty = true;
                    this.mergeSingleUrgentTile(next, img);
                }
            }
        } catch (Throwable t) {
            if (this.stopLatch.getCount() > 0) {
                LOGGER.warn("[Wayfarer Atlas] Urgent bake worker interrupted", t);
            }
        } finally {
            int remaining = this.activeUrgentWorkers.decrementAndGet();
            if (remaining <= 0 && this.urgentQueue.isEmpty() && this.stopLatch.getCount() > 0) {
                // Final overview catch-up + save progress once urgent burst completes
                TileStore live = this.map.savedMap();
                if (live != null) {
                    this.scheduleOverviewCatchUp(live, true);
                }
                this.saveProgressIfDirty();
            }
        }
    }

    private void mergeSingleUrgentTile(TileKey key, TileImage img) {
        TileStore live = this.map.savedMap();
        ExploredChunkStore explored = ExploredChunkStore.active();
        if (live == null || explored == null) {
            return;
        }
        RegionGridIndex index = RegionRegistry.indexFor(this.dimension);
        List<RegionGridIndex.CompiledRegion> unlocked = collectUnlockedRegions(index, explored);
        if (unlocked.isEmpty()) {
            return;
        }
        boolean changed = PrebakedTileMerger.mergeSingleTileImage(this.map, live, index, unlocked, key, img);
        if (!changed) {
            return;
        }
        this.pendingOverviewRefresh.add(key);
        TileKey parent = key;
        for (int lod = key.lod() + 1; lod <= TileKey.MAX_LOD; lod++) {
            parent = parent.parent();
            this.pendingOverviewRefresh.add(parent);
        }
        int mergedCount = this.urgentMergedSinceCatchUp.incrementAndGet();
        long now = System.currentTimeMillis();
        if (mergedCount >= CATCHUP_BATCH_TILES || (now - this.lastCatchUpMs.get()) >= CATCHUP_INTERVAL_MS) {
            this.scheduleOverviewCatchUp(live, false);
        }
    }

    private void scheduleOverviewCatchUp(TileStore live, boolean force) {
        if (this.stopLatch.getCount() == 0) {
            return;
        }
        if (!this.catchUpRunning.compareAndSet(false, true)) {
            if (force) {
                this.catchUpPending.set(true);
            }
            return;
        }
        this.urgentMergedSinceCatchUp.set(0);
        this.lastCatchUpMs.set(System.currentTimeMillis());

        this.catchUpPool.execute(() -> {
            try {
                do {
                    this.catchUpPending.set(false);
                    if (this.stopLatch.getCount() == 0) {
                        break;
                    }
                    try {
                        live.catchUp();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                    if (!this.pendingOverviewRefresh.isEmpty() && (Object) this.map instanceof MapLevelBridge bridge) {
                        List<TileKey> batch = new ArrayList<>(this.pendingOverviewRefresh);
                        this.pendingOverviewRefresh.removeAll(batch);
                        bridge.der$refreshSavedTiles(batch);
                    }
                } while (this.catchUpPending.get() && this.stopLatch.getCount() > 0);
            } finally {
                this.catchUpRunning.set(false);
            }
        });
    }

    public void stop() {
        this.stopLatch.countDown();
        this.urgentPool.shutdownNow();
        this.catchUpPool.shutdownNow();
        this.savedChunks.close();
    }

    private void runBackgroundLoop() {
        try {
            // Brief initial warmup so world join & spawn chunks settle cleanly
            if (this.sleep(1500L)) {
                return;
            }
            this.planRegionTiles();

            long lastSaveMs = System.currentTimeMillis();
            while (this.stopLatch.getCount() > 0) {
                if (!WayfarerClientConfig.get().backgroundPrebakeEnabled) {
                    if (this.sleep(1500L)) {
                        break;
                    }
                    continue;
                }
                // Yield CPU to urgent unlock or batch LOD prebake workers
                if (!this.urgentQueue.isEmpty() || this.activeUrgentWorkers.get() > 0 || this.batchRunning) {
                    if (this.sleep(250L)) {
                        break;
                    }
                    continue;
                }
                if (HardwareProfiler.isHeapUnderPressure()) {
                    if (this.sleep(HEAP_BACKOFF_MS)) {
                        break;
                    }
                    continue;
                }
                if (this.prebakedStore.unwrittenTiles() > 32) {
                    if (this.sleep(300L)) {
                        break;
                    }
                    continue;
                }

                TileKey next = this.backgroundQueue.pollFirst();
                if (next == null) {
                    this.saveProgressIfDirty();
                    if (this.sleep(5000L)) {
                        break;
                    }
                    continue;
                }
                if (this.bakedKeys.contains(next)) {
                    continue;
                }

                BlockLooks looks = BlockLooks.get();
                if (looks == null) {
                    this.backgroundQueue.addFirst(next);
                    if (this.sleep(1000L)) {
                        break;
                    }
                    continue;
                }

                TileImage img = this.bakeSingleTileImage(next, looks);
                if (img != null) {
                    this.batchBakedKeys.add(next);
                    if (next.lod() == 0) {
                        this.bakedKeys.add(next);
                        this.progressDirty = true;
                    }
                    this.bakedThisSession++;
                }

                long now = System.currentTimeMillis();
                if (this.progressDirty && now - lastSaveMs >= 10_000L) {
                    lastSaveMs = now;
                    this.saveProgressIfDirty();
                }

                boolean paused = Minecraft.getInstance().isPaused();
                long delay = paused ? PACE_PAUSED_MS : PACE_UNPAUSED_MS;
                if (this.sleep(delay)) {
                    break;
                }
            }
        } catch (Throwable t) {
            if (this.stopLatch.getCount() > 0) {
                LOGGER.warn("[Wayfarer Atlas] Silent pre-baker stopped with error", t);
            }
        } finally {
            this.saveProgressIfDirty();
            this.savedChunks.close();
            this.prebakedStore.close();
        }
    }

    private void planRegionTiles() {
        RegionGridIndex index = RegionRegistry.indexFor(this.dimension);
        if (index.isEmpty()) {
            return;
        }
        // Top-Down architecture: background silent pre-baker warms the overview base LOD (default LOD 3,
        // ~160 tiles across a 13.8K world -> finishes in ~20-30s instead of 9,500 LOD 0 tiles!).
        int targetLod = AtlasTilePolicy.overviewBaseLod();
        Set<TileKey> planned = new HashSet<>();
        int minY = this.map.minY();
        int maxY = this.map.maxY();
        for (RegionGridIndex.CompiledRegion region : index.regions()) {
            planned.addAll(PrebakedTileMerger.tileKeysForRegionAtLod(region, minY, maxY, targetLod));
        }
        Set<TileKey> alreadyOnDisk = this.prebakedStore.saved(targetLod);
        this.batchBakedKeys.addAll(alreadyOnDisk);
        this.totalPlanned = planned.size();

        List<TileKey> remaining = new ArrayList<>();
        for (TileKey key : planned) {
            if (!alreadyOnDisk.contains(key) && !this.bakedKeys.contains(key)) {
                remaining.add(key);
            }
        }

        // Pre-bake closest tiles around the player first so the player's current region is ready first!
        Entity viewer = MapSession.viewer();
        double units = (double) Projection.TILE_UNITS * (1 << targetLod);
        if (viewer != null && !remaining.isEmpty()) {
            double refU = Projection.u(viewer.getX(), viewer.getZ()) / units;
            double refV = Projection.v(viewer.getX(), viewer.getY(), viewer.getZ()) / units;
            remaining.sort(Comparator.comparingDouble(k -> {
                double du = (k.tileU() + 0.5) - refU;
                double dv = (k.tileV() + 0.5) - refV;
                return du * du + dv * dv;
            }));
        }

        for (TileKey key : remaining) {
            this.backgroundQueue.addLast(key);
        }
        LOGGER.info(
            "[Wayfarer Atlas] Top-Down LOD {} pre-bake plan for {}: {} total tiles, {} already cached, {} remaining",
            targetLod, this.dimension, planned.size(), alreadyOnDisk.size(), this.backgroundQueue.size()
        );
    }

    private TileImage bakeSingleTileImage(TileKey key, BlockLooks looks) {
        return this.bakeSingleTileImage(key, looks, false);
    }

    private TileImage bakeSingleTileImage(TileKey key, BlockLooks looks, boolean overwrite) {
        try {
            Facing facing = Projection.facing();
            ChunkSource source = new TurnedSource(this.chunkSource, facing);
            TileStore.Saved existing = overwrite ? null : this.prebakedStore.readSaved(key);
            int[] savedPixels = existing == null ? null : existing.pixels();
            byte[] savedLight = existing == null ? null : existing.blockLight();
            int[] savedSpots = existing == null ? null : existing.spots();

            TileImage img;
            if (key.lod() > 0) {
                // Multi-scale oblique overview baker (exact key.units()/512 step, zero misalignment!)
                img = OverviewTileBaker.bake(key, source, looks, savedPixels);
            } else {
                img = TileBaker.bake(
                    key, source, looks, null, this.map.fogOfWar(),
                    savedPixels, savedLight, savedSpots, null
                );
                int[] spots = TileSpots.pick(img, source, looks, this.map.fogOfWar(), savedSpots);
                img = img.withSpots(spots);
            }
            this.prebakedStore.baked(img);
            return img;
        } catch (BlockLooks.StatesRenumbered e) {
            return null;
        } catch (Throwable t) {
            LOGGER.warn("[Wayfarer Atlas] Pre-bake failed for tile {}: {}", key, t.toString());
            return null;
        }
    }

    private void deletePrebakedLodRange(int fromLod) {
        for (int l = fromLod; l <= TileKey.MAX_LOD; l++) {
            Path dir = (l == 0) ? this.rootFolder : this.rootFolder.resolve("lod" + l);
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (java.util.stream.Stream<Path> s = Files.list(dir)) {
                s.filter(p -> p.getFileName().toString().endsWith(".omt")).forEach(p -> {
                    try {
                        Files.deleteIfExists(p);
                    } catch (IOException ignored) {}
                });
            } catch (IOException ignored) {}
        }
    }

    private static List<RegionGridIndex.CompiledRegion> collectUnlockedRegions(
        RegionGridIndex index,
        ExploredChunkStore explored
    ) {
        List<RegionGridIndex.CompiledRegion> out = new ArrayList<>();
        for (String id : explored.unlockedRegionsSnapshot()) {
            RegionGridIndex.CompiledRegion cr = index.get(id);
            if (cr != null) {
                out.add(cr);
            }
        }
        return out;
    }

    private boolean sleep(long ms) {
        try {
            return this.stopLatch.await(ms, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return true;
        }
    }

    private void loadProgress() {
        if (!Files.isRegularFile(this.progressFile)) {
            return;
        }
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(this.progressFile)))) {
            if (in.readInt() != PROGRESS_MAGIC) {
                return;
            }
            int count = in.readInt();
            for (int i = 0; i < count; i++) {
                int tu = in.readInt();
                int tv = in.readInt();
                this.bakedKeys.add(new TileKey(TileKey.SURFACE, tu, tv, 0));
            }
        } catch (IOException e) {
            LOGGER.warn("Failed to read prebake progress from {}", this.progressFile, e);
        }
    }

    private synchronized void saveProgressIfDirty() {
        if (!this.progressDirty) {
            return;
        }
        this.progressDirty = false;
        try {
            Files.createDirectories(this.rootFolder);
            Path tmp = this.rootFolder.resolve(PROGRESS_FILE + ".tmp");
            TileKey[] snapshot = this.bakedKeys.toArray(new TileKey[0]);
            try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(tmp)))) {
                out.writeInt(PROGRESS_MAGIC);
                out.writeInt(snapshot.length);
                for (TileKey k : snapshot) {
                    out.writeInt(k.tileU());
                    out.writeInt(k.tileV());
                }
            }
            SafeFiles.atomicMove(tmp, this.progressFile);
        } catch (IOException e) {
            this.progressDirty = true;
            LOGGER.warn("Failed to save prebake progress to {}", this.progressFile, e);
        }
    }

    private static Path resolvePrebakeRoot(IntegratedServer server, Path liveStyleFolder, String dim, boolean inWorldSave) {
        String styleFolderName = liveStyleFolder.getFileName().toString();
        if (inWorldSave) {
            String safeDim = dim.replace(':', '_').replace('/', '_');
            return server.getWorldPath(LevelResource.ROOT)
                .resolve("wayfarer_atlas")
                .resolve("prebaked")
                .resolve(safeDim)
                .resolve(styleFolderName);
        }
        return liveStyleFolder.resolveSibling("prebaked_" + styleFolderName);
    }
}
