package dev.wayfareratlas.backend.diorama;

import dev.diorama.Facing;
import dev.diorama.MapSession;
import dev.diorama.Projection;
import dev.diorama.bake.BlockLight;
import dev.diorama.bake.BlockLooks;
import dev.diorama.bake.ChunkSource;
import dev.diorama.bake.Mipmaps;
import dev.diorama.bake.TileBaker;
import dev.diorama.bake.TileImage;
import dev.diorama.bake.TileKey;
import dev.diorama.bake.TileSpots;
import dev.diorama.bake.TurnedSource;
import dev.diorama.data.SavedChunkSource;
import dev.diorama.data.SavedChunks;
import dev.diorama.data.TileStore;
import dev.diorama.render.MapLevel;
import dev.wayfareratlas.api.MapBackend;
import dev.wayfareratlas.config.WayfarerClientConfig;
import dev.wayfareratlas.region.RegionGridIndex;
import dev.wayfareratlas.region.RegionRegistry;
import dev.wayfareratlas.util.MapPackLoader;
import dev.wayfareratlas.util.SafeFiles;
import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * High-speed multi-threaded native Diorama offline base-map packer + map-pack {@code prebake/} reader.
 *
 * <p>Three-stage pipeline:
 * <ol>
 *   <li><b>Stage 1 (Native LOD 0 → Diorama's own folder)</b>: bakes missing {@code LOD 0} tiles using
 *       Diorama's native {@link TileBaker} + {@link TileSpots} across {@code N} worker threads and saves
 *       them directly into Diorama's tile folder ({@code liveStore.folder()}) in bit-exact {@code OMT1}
 *       format WITHOUT loading them into {@link MapLevel} or revealing fog. Existing {@code LOD 0} files
 *       are skipped instantly (resumable).</li>
 *   <li><b>Stage 2 (Multi-threaded Pyramid Downsample LOD 0 → 1 → 2 → 3)</b>: reads {@code LOD 0} from
 *       Diorama's folder and downsamples all three base-map tiers ({@code LOD 1}, {@code LOD 2},
 *       {@code LOD 3}) together in a single pass using Diorama's exact {@link Mipmaps#average} and
 *       {@link BlockLight#overview}.</li>
 *   <li><b>Stage 3 (Inject directly into Map Pack {@code .zip})</b>: merges {@code prebake/<dim>/lod1..3/*.omt}
 *       directly into the active map pack {@code .zip} inside {@code config/wayfarer_atlas/packs/}
 *       (or creates one if none exists).</li>
 * </ol>
 */
public final class NativePrebakePacker {
    private static final Logger LOGGER = LoggerFactory.getLogger("wayfarer-atlas");

    private static final int OMT_MAGIC = 0x4F4D5431;
    private static final int SPOTS_MAGIC = 0x53505431;
    private static final int LIGHT_MAGIC = 0x4C495431;
    private static final int IO_BUFFER = 1 << 16;

    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    private static final AtomicBoolean CANCELLED = new AtomicBoolean(false);
    private static final AtomicBoolean PAUSED = new AtomicBoolean(false);
    private static final AtomicInteger COMPLETED_WORK = new AtomicInteger(0);
    private static final AtomicInteger TOTAL_WORK = new AtomicInteger(0);
    private static final AtomicInteger SKIPPED_WORK = new AtomicInteger(0);
    private static volatile int activeThreads = 1;
    private static volatile long startMs = 0L;
    private static volatile String lastStatus = "就绪（多线程原生烘焙 LOD 0 存原目录 → 采样 LOD 1~3 塞入地图包）";
    private static volatile Thread coordinatorThread;

    // Tiny shared scratch TileStore used solely to decode single .omt byte payloads from map pack zips
    private static final Object DECODE_LOCK = new Object();
    private static TileStore decodeStore;
    private static Path decodeDir;

    // Fast O(1) memory index of available prebaked tiles inside loaded map packs: key = "<safeDim>:<lod>"
    private static volatile Map<String, Set<TileKey>> packTileIndex = Map.of();

    private NativePrebakePacker() {}

    /** Scans loaded map packs (< 1ms, metadata-only, ZERO decompression) and builds an O(1) index of LOD 1..3 tiles. */
    public static void refreshPackTileIndex(Path worldSaveDir, String dimension) {
        String safeDim = safeDimKey(dimension);
        Map<String, Set<TileKey>> next = new HashMap<>(packTileIndex);
        for (int lod = 1; lod <= 3; lod++) {
            List<String> names = MapPackLoader.listFileNames(worldSaveDir, "prebake/" + safeDim + "/lod" + lod, ".omt");
            Set<TileKey> keys = new java.util.HashSet<>(names.size() * 2 + 1);
            for (String fn : names) {
                if (fn == null || !fn.endsWith(".omt")) continue;
                String stem = fn.substring(0, fn.length() - 4);
                int us = stem.indexOf('_');
                if (us <= 0 || us >= stem.length() - 1) continue;
                try {
                    int tu = Integer.parseInt(stem.substring(0, us));
                    int tv = Integer.parseInt(stem.substring(us + 1));
                    keys.add(new TileKey(TileKey.SURFACE, tu, tv, lod));
                } catch (NumberFormatException ignored) {
                }
            }
            next.put(safeDim + ":" + lod, java.util.Collections.unmodifiableSet(keys));
        }
        packTileIndex = next;
    }

    /** O(1) check whether loaded map packs contain a prebaked base tile for {@code (dimension, lod, tu, tv)}. */
    public static boolean hasPackBaseTile(String dimension, int lod, int tu, int tv) {
        Set<TileKey> set = packTileIndex.get(safeDimKey(dimension) + ":" + lod);
        return set != null && set.contains(new TileKey(TileKey.SURFACE, tu, tv, lod));
    }

    /** Returns all prebaked {@link TileKey}s indexed for {@code (dimension, lod)}. */
    public static Set<TileKey> packBaseTiles(String dimension, int lod) {
        Set<TileKey> set = packTileIndex.get(safeDimKey(dimension) + ":" + lod);
        return set == null ? Set.of() : set;
    }

    public static boolean isTempPackerStore(Path folder) {
        return folder != null && (folder.toString().contains(".packer_tmp") || folder.toString().contains(".pack_decode_tmp"));
    }

    public static int effectiveThreadCount() {
        int cores = Math.max(1, Runtime.getRuntime().availableProcessors());
        int cfgThreads = WayfarerClientConfig.get().packerThreads;
        if (cfgThreads <= 0) {
            return cores;
        }
        return Math.max(1, Math.min(cores, cfgThreads));
    }

    public static String safeDimKey(String dimension) {
        if (dimension == null || dimension.isBlank()) return "overworld";
        String s = dimension.trim().toLowerCase(Locale.ROOT);
        if (s.startsWith("minecraft:")) s = s.substring("minecraft:".length());
        return s.replaceAll("[^a-z0-9._-]", "_");
    }

    /** Reads and decodes a single prebaked tile from any loaded map pack zip/folder, or null if absent. */
    private static final int PACK_TILE_CACHE_MAX = 24;
    private static final java.util.Map<String, TileStore.Saved> PACK_TILE_LRU =
        java.util.Collections.synchronizedMap(new java.util.LinkedHashMap<>(32, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(java.util.Map.Entry<String, TileStore.Saved> eldest) {
                return size() > PACK_TILE_CACHE_MAX;
            }
        });

    /** Fast cached lookup of a pack base-map tile (avoids repeated zip reads when compositing LOD 0). */
    public static TileStore.Saved readPackTileCached(Path worldSaveDir, String dimension, TileKey key) {
        if (key == null || key.isCave() || key.lod() < 1 || key.lod() > 3) {
            return null;
        }
        String cacheKey = safeDimKey(dimension) + ":" + key.lod() + ":" + key.tileU() + ":" + key.tileV();
        TileStore.Saved cached = PACK_TILE_LRU.get(cacheKey);
        if (cached != null) {
            return cached;
        }
        TileStore.Saved loaded = readPackTile(worldSaveDir, dimension, key);
        if (loaded != null && loaded.pixels() != null) {
            PACK_TILE_LRU.put(cacheKey, loaded);
        }
        return loaded;
    }

    public static TileStore.Saved readPackTile(Path worldSaveDir, String dimension, TileKey key) {
        if (key == null || key.isCave() || key.lod() < 1 || key.lod() > 3) {
            return null;
        }
        String rel = "prebake/" + safeDimKey(dimension) + "/lod" + key.lod()
            + "/" + key.tileU() + "_" + key.tileV() + ".omt";
        MapPackLoader.PackEntry entry = MapPackLoader.findFile(worldSaveDir, rel);
        if (entry == null || entry.bytes() == null || entry.bytes().length < 8) {
            return null;
        }
        synchronized (DECODE_LOCK) {
            try {
                if (decodeStore == null) {
                    decodeDir = MapPackLoader.globalRoot().resolve(".pack_decode_tmp");
                    Files.createDirectories(decodeDir);
                    decodeStore = new TileStore(decodeDir);
                }
                Path dir = decodeDir.resolve("lod" + key.lod());
                Files.createDirectories(dir);
                Path tmp = dir.resolve(key.tileU() + "_" + key.tileV() + ".omt");
                Files.write(tmp, entry.bytes());
                TileStore.Saved saved = decodeStore.readSaved(key);
                Files.deleteIfExists(tmp);
                return saved;
            } catch (Throwable t) {
                LOGGER.debug("[Wayfarer Atlas] Failed to decode pack tile {}: {}", rel, t.toString());
                return null;
            }
        }
    }

    /** Returns a human-readable list of prebaked LOD levels from the O(1) in-memory index (ZERO disk/zip I/O!). */
    public static String availablePackLodsSummary(Path worldSaveDir, String dimension) {
        String safeDim = safeDimKey(dimension);
        if (packTileIndex.isEmpty()) {
            refreshPackTileIndex(worldSaveDir, dimension);
        }
        List<String> found = new ArrayList<>();
        for (int lod = 3; lod >= 1; lod--) {
            Set<TileKey> set = packTileIndex.get(safeDim + ":" + lod);
            if (set != null && !set.isEmpty()) {
                found.add("LOD " + lod + "(" + set.size() + ")");
            }
        }
        return found.isEmpty() ? "未检测到预烘底图" : String.join(" / ", found);
    }

    public static MapBackend.PrebakeStatus status() {
        Minecraft mc = Minecraft.getInstance();
        boolean sp = mc != null && mc.getSingleplayerServer() != null && mc.level != null;
        boolean running = RUNNING.get();
        int done = COMPLETED_WORK.get();
        int total = TOTAL_WORK.get();
        int skipped = SKIPPED_WORK.get();
        double rate = 0.0;
        long eta = -1L;
        if (running && startMs > 0L) {
            int fresh = Math.max(0, done - skipped);
            double elapsedSec = Math.max(0.25, (System.currentTimeMillis() - startMs) / 1000.0);
            rate = fresh / elapsedSec;
            if (rate > 0.05 && total > done) {
                eta = Math.round((total - done) / rate);
            }
        }
        String text = lastStatus;
        if (!sp && !running) {
            text = "离线打包仅单人存档可用（联机直接读取地图包）";
        }
        return new MapBackend.PrebakeStatus(
            sp, running, PAUSED.get(), 3,
            done, total, skipped, rate, eta,
            running ? activeThreads : effectiveThreadCount(), text
        );
    }

    public static boolean startOfflinePack(int ignoredMinLod, String singleRegionIdOrNull) {
        if (RUNNING.get()) {
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || mc.getSingleplayerServer() == null) {
            lastStatus = "仅单人本地存档可离线烘焙打包";
            return false;
        }
        MapSession session = MapSession.get();
        if (session == null || session.map() == null || session.map().savedMap() == null) {
            lastStatus = "请先进入世界加载 Diorama 地图会话";
            return false;
        }
        ClientLevel level = mc.level;
        MapLevel map = session.map();
        TileStore liveStore = map.savedMap();
        String dim = level.dimension().location().toString();
        RegionGridIndex index = RegionRegistry.indexFor(dim);
        if (index.isEmpty()) {
            lastStatus = "未加载区域配置 (regions/*.json)，无法限定范围";
            return false;
        }

        Set<TileKey> macroLod3 = new LinkedHashSet<>();
        int minY = map.minY();
        int maxY = map.maxY();
        if (singleRegionIdOrNull != null && !singleRegionIdOrNull.isBlank()) {
            RegionGridIndex.CompiledRegion reg = index.get(singleRegionIdOrNull);
            if (reg == null) {
                lastStatus = "找不到目标区域: " + singleRegionIdOrNull;
                return false;
            }
            macroLod3.addAll(PrebakedTileMerger.tileKeysForRegionAtLod(reg, minY, maxY, 3));
        } else {
            for (RegionGridIndex.CompiledRegion reg : index.regions()) {
                macroLod3.addAll(PrebakedTileMerger.tileKeysForRegionAtLod(reg, minY, maxY, 3));
            }
        }
        if (macroLod3.isEmpty()) {
            lastStatus = "目标区域范围内无有效瓦片";
            return false;
        }

        int threads = effectiveThreadCount();
        activeThreads = threads;
        RUNNING.set(true);
        CANCELLED.set(false);
        PAUSED.set(false);
        COMPLETED_WORK.set(0);
        SKIPPED_WORK.set(0);
        TOTAL_WORK.set(macroLod3.size() * 64);
        startMs = System.currentTimeMillis();
        String scopeLabel = (singleRegionIdOrNull == null || singleRegionIdOrNull.isBlank()) ? "全区域" : singleRegionIdOrNull;
        lastStatus = "阶段 1/3: 多线程渲染 LOD 0 到原目录 [" + scopeLabel + "] (" + threads + " 线程)…";

        List<TileKey> workList = new ArrayList<>(macroLod3);
        Thread t = new Thread(
            () -> runPipeline(level, map, liveStore, dim, scopeLabel, workList, threads),
            "wayfarer-native-packer-coord"
        );
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY);
        coordinatorThread = t;
        t.start();
        return true;
    }

    public static void togglePause() {
        if (RUNNING.get()) {
            PAUSED.set(!PAUSED.get());
        }
    }

    public static void cancel() {
        CANCELLED.set(true);
        PAUSED.set(false);
    }

    private static void runPipeline(
        ClientLevel level,
        MapLevel map,
        TileStore liveStore,
        String dim,
        String scopeLabel,
        List<TileKey> macroLod3List,
        int threads
    ) {
        String safeDim = safeDimKey(dim);
        Path liveFolder = liveStore.folder();
        Path tmpRoot = MapPackLoader.globalRoot().resolve(".packer_tmp").resolve(safeDim);
        Path exportDir = tmpRoot.resolve("export");
        SavedChunks savedChunks = null;
        ExecutorService pool = null;

        try {
            deleteDirQuietly(tmpRoot);
            Files.createDirectories(liveFolder);
            Files.createDirectories(exportDir.resolve("lod1"));
            Files.createDirectories(exportDir.resolve("lod2"));
            Files.createDirectories(exportDir.resolve("lod3"));

            savedChunks = SavedChunks.open(level, map.roofless());
            if (savedChunks == null) {
                lastStatus = "无法打开当前存档的区块数据 (.mca)";
                return;
            }

            // Build Stage 1 LOD 0 task queue (skipping any LOD 0 already present in Diorama's folder!)
            ConcurrentLinkedQueue<TileKey> lod0Queue = new ConcurrentLinkedQueue<>();
            int totalLod0 = 0;
            int alreadyExists = 0;
            for (TileKey macro : macroLod3List) {
                int bu0 = macro.tileU() << 3;
                int bv0 = macro.tileV() << 3;
                for (int du = 0; du < 8; du++) {
                    for (int dv = 0; dv < 8; dv++) {
                        totalLod0++;
                        TileKey k0 = new TileKey(TileKey.SURFACE, bu0 + du, bv0 + dv, 0);
                        Path existing = liveFolder.resolve(k0.tileU() + "_" + k0.tileV() + ".omt");
                        if (Files.isRegularFile(existing)) {
                            alreadyExists++;
                        } else {
                            lod0Queue.add(k0);
                        }
                    }
                }
            }

            TOTAL_WORK.set(totalLod0);
            SKIPPED_WORK.set(alreadyExists);
            COMPLETED_WORK.set(alreadyExists);

            AtomicInteger workerId = new AtomicInteger();
            pool = Executors.newFixedThreadPool(threads, r -> {
                Thread wt = new Thread(r, "wayfarer-packer-" + workerId.incrementAndGet());
                wt.setDaemon(true);
                wt.setPriority(Thread.NORM_PRIORITY);
                return wt;
            });

            // ==================== STAGE 1: Multi-threaded Native LOD 0 -> Diorama Folder ====================
            if (!lod0Queue.isEmpty()) {
                final SavedChunks scRef = savedChunks;
                final Facing facing = Projection.facing();
                final int totalRef = totalLod0;
                List<java.util.concurrent.Future<?>> futures = new ArrayList<>(threads);
                for (int w = 0; w < threads; w++) {
                    futures.add(pool.submit(() -> {
                        SavedChunkSource chunkSource = new SavedChunkSource(map.world(), scRef, null);
                        ChunkSource turned = new TurnedSource(chunkSource, facing);
                        while (!CANCELLED.get()) {
                            while (PAUSED.get() && !CANCELLED.get()) {
                                try { Thread.sleep(150L); } catch (InterruptedException e) { return; }
                            }
                            if (CANCELLED.get()) break;
                            TileKey k0 = lod0Queue.poll();
                            if (k0 == null) break;

                            BlockLooks looks = BlockLooks.get();
                            if (looks == null) {
                                lod0Queue.add(k0);
                                try { Thread.sleep(250L); } catch (InterruptedException e) { return; }
                                continue;
                            }
                            try {
                                TileImage img = TileBaker.bake(k0, turned, looks, null, map.fogOfWar(), null, null, null, null);
                                if (img != null && !img.failed() && img.isFull() && img.mips() != null && img.mips().length > 0) {
                                    int[] pixels = img.mips()[0];
                                    if (!nothingKnown(pixels)) {
                                        int[] spots = TileSpots.pick(img, turned, looks, map.fogOfWar(), null);
                                        Path outFile = liveFolder.resolve(k0.tileU() + "_" + k0.tileV() + ".omt");
                                        writeOmtFile(outFile, pixels, spots, img.blockLight());
                                    }
                                }
                            } catch (BlockLooks.StatesRenumbered ignored) {
                            } catch (Throwable ignored) {
                            }
                            int done = COMPLETED_WORK.incrementAndGet();
                            if ((done & 7) == 0 || done == totalRef) {
                                lastStatus = String.format(
                                    Locale.ROOT, "阶段 1/3 渲染 LOD 0: %d/%d (跳过 %d)",
                                    done, totalRef, SKIPPED_WORK.get()
                                );
                            }
                        }
                    }));
                }
                for (java.util.concurrent.Future<?> f : futures) {
                    f.get();
                }
            }

            if (CANCELLED.get()) {
                lastStatus = "已取消（已渲染的 LOD 0 保留在原目录，下次自动续烘）";
                return;
            }

            // ==================== STAGE 2: Multi-threaded Downsample LOD 0 -> 1 -> 2 -> 3 ====================
            TOTAL_WORK.set(macroLod3List.size());
            SKIPPED_WORK.set(0);
            COMPLETED_WORK.set(0);
            startMs = System.currentTimeMillis();
            lastStatus = "阶段 2/3: 多线程向下采样 LOD 1 + LOD 2 + LOD 3…";

            ConcurrentLinkedQueue<TileKey> macroQueue = new ConcurrentLinkedQueue<>(macroLod3List);
            AtomicInteger exportedCount = new AtomicInteger(0);
            List<java.util.concurrent.Future<?>> downFutures = new ArrayList<>(threads);
            for (int w = 0; w < threads; w++) {
                downFutures.add(pool.submit(() -> {
                    while (!CANCELLED.get()) {
                        while (PAUSED.get() && !CANCELLED.get()) {
                            try { Thread.sleep(150L); } catch (InterruptedException e) { return; }
                        }
                        if (CANCELLED.get()) break;
                        TileKey lod3Key = macroQueue.poll();
                        if (lod3Key == null) break;

                        try {
                            int count = downsampleMacroAllLods(liveStore, lod3Key, exportDir);
                            exportedCount.addAndGet(count);
                        } catch (Throwable t) {
                            LOGGER.debug("[Wayfarer Atlas] Downsample failed for {}: {}", lod3Key, t.toString());
                        }
                        int done = COMPLETED_WORK.incrementAndGet();
                        lastStatus = String.format(
                            Locale.ROOT, "阶段 2/3 采样 LOD 1~3: %d/%d 宏区 (%d 张)",
                            done, macroLod3List.size(), exportedCount.get()
                        );
                    }
                }));
            }
            for (java.util.concurrent.Future<?> f : downFutures) {
                f.get();
            }

            if (CANCELLED.get()) {
                lastStatus = "已取消打包（LOD 0 已保存在原目录）";
                return;
            }

            // ==================== STAGE 3: Inject Directly Into Active Map Pack .zip ====================
            lastStatus = "阶段 3/3: 正在将 LOD 1~3 写入地图包 .zip…";
            MapPackLoader.ensurePacksDirectory();
            Path targetZip = resolveTargetMapPackZip(safeDim);
            int written = injectIntoMapPackZip(exportDir, targetZip, safeDim, exportedCount.get());
            Minecraft mc = Minecraft.getInstance();
            Path worldDir = (mc != null && mc.getSingleplayerServer() != null)
                ? mc.getSingleplayerServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                : null;
            refreshPackTileIndex(worldDir, dim);
            lastStatus = "完成！已将 " + written + " 张 LOD 1~3 底图塞入 " + targetZip.getFileName();
            LOGGER.info("[Wayfarer Atlas] Injected {} native LOD 1~3 base tiles into map pack: {}", written, targetZip);
        } catch (Throwable t) {
            lastStatus = "打包失败: " + t.getMessage();
            LOGGER.warn("[Wayfarer Atlas] Native offline packer failed", t);
        } finally {
            if (pool != null) {
                pool.shutdownNow();
                try { pool.awaitTermination(3, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
            }
            if (savedChunks != null) {
                try { savedChunks.close(); } catch (Throwable ignored) {}
            }
            deleteDirQuietly(tmpRoot);
            RUNNING.set(false);
            PAUSED.set(false);
        }
    }

    /**
     * Downsamples one {@code LOD 3} macro-tile from Diorama's saved {@code LOD 0} tiles into
     * {@code LOD 1} (up to 16), {@code LOD 2} (up to 4), and {@code LOD 3} (1) in memory and writes
     * all three tiers to {@code exportDir/lod1..3/}.
     */
    private static int downsampleMacroAllLods(TileStore liveStore, TileKey lod3Key, Path exportDir) throws IOException {
        int written = 0;
        int bu0 = lod3Key.tileU() << 3;
        int bv0 = lod3Key.tileV() << 3;
        int bu1 = lod3Key.tileU() << 2;
        int bv1 = lod3Key.tileV() << 2;
        int bu2 = lod3Key.tileU() << 1;
        int bv2 = lod3Key.tileV() << 1;

        TileStore.Saved[][] lod1Grid = new TileStore.Saved[4][4];
        for (int u1 = 0; u1 < 4; u1++) {
            for (int v1 = 0; v1 < 4; v1++) {
                TileStore.Saved[] kids = new TileStore.Saved[4];
                for (int dy = 0; dy < 2; dy++) {
                    for (int dx = 0; dx < 2; dx++) {
                        TileKey k0 = new TileKey(TileKey.SURFACE, bu0 + u1 * 2 + dx, bv0 + v1 * 2 + dy, 0);
                        kids[dy * 2 + dx] = liveStore.readSaved(k0);
                    }
                }
                TileStore.Saved s1 = shrinkQuad(kids);
                if (s1 != null) {
                    lod1Grid[u1][v1] = s1;
                    Path f1 = exportDir.resolve("lod1").resolve((bu1 + u1) + "_" + (bv1 + v1) + ".omt");
                    writeOmtFile(f1, s1.pixels(), null, s1.blockLight());
                    written++;
                }
            }
        }

        TileStore.Saved[][] lod2Grid = new TileStore.Saved[2][2];
        for (int u2 = 0; u2 < 2; u2++) {
            for (int v2 = 0; v2 < 2; v2++) {
                TileStore.Saved[] kids = new TileStore.Saved[4];
                for (int dy = 0; dy < 2; dy++) {
                    for (int dx = 0; dx < 2; dx++) {
                        kids[dy * 2 + dx] = lod1Grid[u2 * 2 + dx][v2 * 2 + dy];
                    }
                }
                TileStore.Saved s2 = shrinkQuad(kids);
                if (s2 != null) {
                    lod2Grid[u2][v2] = s2;
                    Path f2 = exportDir.resolve("lod2").resolve((bu2 + u2) + "_" + (bv2 + v2) + ".omt");
                    writeOmtFile(f2, s2.pixels(), null, s2.blockLight());
                    written++;
                }
            }
        }

        TileStore.Saved[] lod3Kids = new TileStore.Saved[] {
            lod2Grid[0][0], lod2Grid[1][0], lod2Grid[0][1], lod2Grid[1][1]
        };
        TileStore.Saved s3 = shrinkQuad(lod3Kids);
        if (s3 != null) {
            Path f3 = exportDir.resolve("lod3").resolve(lod3Key.tileU() + "_" + lod3Key.tileV() + ".omt");
            writeOmtFile(f3, s3.pixels(), null, s3.blockLight());
            written++;
        }
        return written;
    }

    /** Exact Diorama 2x2 quad downsampler matching {@code TileStore.shrinkChildren}. */
    private static TileStore.Saved shrinkQuad(TileStore.Saved[] kids) {
        int size = Projection.TILE_PIXELS;
        int half = size / 2;
        int[] out = null;
        byte[][] childLight = new byte[4][];
        int[][] childPixels = new int[4][];
        for (int dy = 0; dy < 2; dy++) {
            for (int dx = 0; dx < 2; dx++) {
                TileStore.Saved saved = kids[dy * 2 + dx];
                if (saved == null || saved.pixels() == null) {
                    continue;
                }
                int[] c = saved.pixels();
                childPixels[dy * 2 + dx] = c;
                childLight[dy * 2 + dx] = saved.blockLight();
                if (out == null) {
                    out = new int[size * size];
                }
                for (int y = 0; y < half; y++) {
                    int row = (2 * y) * size;
                    for (int x = 0; x < half; x++) {
                        int i = row + 2 * x;
                        out[(dy * half + y) * size + dx * half + x] =
                            Mipmaps.average(c[i], c[i + 1], c[i + size], c[i + size + 1]);
                    }
                }
            }
        }
        return out == null ? null : new TileStore.Saved(out, BlockLight.overview(childLight, childPixels), null);
    }

    private static boolean nothingKnown(int[] pixels) {
        if (pixels == null) return true;
        for (int p : pixels) {
            if ((p >>> 24) != 0) return false;
        }
        return true;
    }

    /** Bit-exact Diorama {@code OMT1} tile writer (atomic replace). */
    private static void writeOmtFile(Path target, int[] pixels, int[] spots, byte[] blockLight) throws IOException {
        Files.createDirectories(target.getParent());
        Path tmp = target.resolveSibling(target.getFileName().toString() + ".tmp");
        ByteBuffer buf = ByteBuffer.allocate(IO_BUFFER).order(ByteOrder.LITTLE_ENDIAN);
        try (OutputStream raw = Files.newOutputStream(tmp);
             DataOutputStream data = new DataOutputStream(new BufferedOutputStream(raw, IO_BUFFER))) {
            data.writeInt(OMT_MAGIC);
            data.writeInt(Projection.TILE_PIXELS);
            try (OutputStream deflate = new DeflaterOutputStream(data)) {
                writeInts(deflate, buf, pixels);
                if (spots != null) {
                    writeInts(deflate, buf, new int[] {SPOTS_MAGIC});
                    writeInts(deflate, buf, spots);
                }
                if (blockLight != null) {
                    writeInts(deflate, buf, new int[] {LIGHT_MAGIC});
                    deflate.write(blockLight);
                }
            }
        }
        SafeFiles.atomicMove(tmp, target);
    }

    private static void writeInts(OutputStream out, ByteBuffer buffer, int[] ints) throws IOException {
        int perWrite = buffer.capacity() / 4;
        for (int at = 0; at < ints.length; at += perWrite) {
            int n = Math.min(perWrite, ints.length - at);
            buffer.clear();
            buffer.asIntBuffer().put(ints, at, n);
            out.write(buffer.array(), 0, n * 4);
        }
    }

    /** Finds an existing map pack zip in {@code packs/} to inject into, or creates a fallback path. */
    private static Path resolveTargetMapPackZip(String safeDim) {
        Path packsDir = MapPackLoader.globalPacksDir();
        if (Files.isDirectory(packsDir)) {
            try (java.util.stream.Stream<Path> s = Files.list(packsDir)) {
                List<Path> zips = s.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip"))
                    .sorted()
                    .toList();
                // Prefer an existing main map pack zip (containing regions/ or pack.json)
                for (Path z : zips) {
                    if (!z.getFileName().toString().startsWith("prebaked-")) {
                        return z;
                    }
                }
                if (!zips.isEmpty()) {
                    return zips.get(0);
                }
            } catch (IOException ignored) {
            }
        }
        return packsDir.resolve("wayfarer-prebaked-" + safeDim + ".zip");
    }

    /**
     * Injects {@code prebake/<safeDim>/lod1..3/*.omt} directly into {@code targetZip}, preserving
     * all existing entries in the map pack while replacing any outdated entries for the same tiles.
     */
    private static int injectIntoMapPackZip(Path exportDir, Path targetZip, String safeDim, int tileHint) throws IOException {
        Map<String, Path> newEntries = new HashMap<>();
        for (int lod = 1; lod <= 3; lod++) {
            Path lodDir = exportDir.resolve("lod" + lod);
            if (!Files.isDirectory(lodDir)) continue;
            try (java.util.stream.Stream<Path> s = Files.list(lodDir)) {
                for (Path f : s.filter(Files::isRegularFile).toList()) {
                    String entryName = "prebake/" + safeDim + "/lod" + lod + "/" + f.getFileName().toString();
                    newEntries.put(entryName, f);
                }
            }
        }

        Path tmpZip = targetZip.resolveSibling(targetZip.getFileName().toString() + ".tmp");
        boolean existed = Files.isRegularFile(targetZip);
        try (ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(tmpZip)))) {
            if (existed) {
                try (ZipFile oldZip = new ZipFile(targetZip.toFile())) {
                    Enumeration<? extends ZipEntry> en = oldZip.entries();
                    byte[] copyBuf = new byte[16384];
                    while (en.hasMoreElements()) {
                        ZipEntry oldEntry = en.nextElement();
                        String name = oldEntry.getName().replace('\\', '/');
                        if (newEntries.containsKey(name)) {
                            continue; // Replaced by freshly baked tile
                        }
                        ZipEntry copy = new ZipEntry(name);
                        zos.putNextEntry(copy);
                        if (!oldEntry.isDirectory()) {
                            try (InputStream in = oldZip.getInputStream(oldEntry)) {
                                int n;
                                while ((n = in.read(copyBuf)) > 0) {
                                    zos.write(copyBuf, 0, n);
                                }
                            }
                        }
                        zos.closeEntry();
                    }
                }
            } else {
                String meta = "{\n"
                    + "  \"schemaVersion\": 1,\n"
                    + "  \"packId\": \"wayfarer_prebaked_" + safeDim + "\",\n"
                    + "  \"name\": \"Wayfarer Prebaked Base Map (" + safeDim + " LOD 1-3)\",\n"
                    + "  \"version\": \"1.7.1\"\n"
                    + "}\n";
                zos.putNextEntry(new ZipEntry("pack.json"));
                zos.write(meta.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                zos.closeEntry();
            }

            for (Map.Entry<String, Path> e : newEntries.entrySet()) {
                zos.putNextEntry(new ZipEntry(e.getKey()));
                Files.copy(e.getValue(), zos);
                zos.closeEntry();
            }
        }
        SafeFiles.atomicMove(tmpZip, targetZip);
        return newEntries.size();
    }

    private static void deleteDirQuietly(Path dir) {
        if (dir == null || !Files.exists(dir)) return;
        try (java.util.stream.Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                try { Files.deleteIfExists(p); } catch (IOException ignored) {}
            });
        } catch (IOException ignored) {
        }
    }
}
