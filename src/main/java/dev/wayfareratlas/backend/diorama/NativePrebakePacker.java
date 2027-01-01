package dev.wayfareratlas.backend.diorama;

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
import dev.diorama.render.MapLevel;
import dev.wayfareratlas.api.MapBackend;
import dev.wayfareratlas.region.RegionGridIndex;
import dev.wayfareratlas.region.RegionRegistry;
import dev.wayfareratlas.util.MapPackLoader;
import dev.wayfareratlas.util.SafeFiles;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Native Diorama-pipeline offline base-map packer + map-pack {@code prebake/} tile reader.
 *
 * <p>Replaces the old background silent pre-baker and custom overview baker:
 * <ul>
 *   <li><b>Offline Packer (Dev Tool, Singleplayer)</b>: streams 1 LOD 3 macro-tile ({@code 512x512}
 *       blocks = 64 LOD 0 tiles) at a time inside an isolated temp {@link TileStore} (NEVER touches
 *       the live {@link MapLevel} or GPU VRAM), bakes native Diorama LOD 0 -> native {@code shrinkChildren}
 *       to LOD 1..3, immediately discards LOD 0, and packs {@code prebake/<dim>/lod<N>/*.omt} into a
 *       standalone {@code .zip} in {@code config/wayfarer_atlas/packs/}.</li>
 *   <li><b>Runtime Reader (Singleplayer &amp; Multiplayer)</b>: reads {@code prebake/<dim>/lod<N>/<tu>_<tv>.omt}
 *       directly from any loaded map pack {@code .zip} or folder via {@link MapPackLoader}.</li>
 * </ul>
 */
public final class NativePrebakePacker {
    private static final Logger LOGGER = LoggerFactory.getLogger("wayfarer-atlas");

    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    private static final AtomicBoolean CANCELLED = new AtomicBoolean(false);
    private static final AtomicBoolean PAUSED = new AtomicBoolean(false);
    private static final AtomicInteger COMPLETED_MACROS = new AtomicInteger(0);
    private static final AtomicInteger TOTAL_MACROS = new AtomicInteger(0);
    private static volatile int activeMinLod = 3;
    private static volatile long startMs = 0L;
    private static volatile String lastStatus = "就绪（仅导出至 packs/*.zip，不加载进当前地图）";
    private static volatile String lastExportedZip = "";
    private static volatile Thread workerThread;

    // Tiny shared scratch TileStore used solely to decode single .omt byte payloads from map pack zips
    private static final Object DECODE_LOCK = new Object();
    private static TileStore decodeStore;
    private static Path decodeDir;

    private NativePrebakePacker() {}

    public static boolean isTempPackerStore(Path folder) {
        return folder != null && folder.toString().contains(".packer_tmp");
    }

    public static String safeDimKey(String dimension) {
        if (dimension == null || dimension.isBlank()) return "overworld";
        String s = dimension.trim().toLowerCase(Locale.ROOT);
        if (s.startsWith("minecraft:")) s = s.substring("minecraft:".length());
        return s.replaceAll("[^a-z0-9._-]", "_");
    }

    /** Reads and decodes a single prebaked tile from any loaded map pack zip/folder, or null if absent. */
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

    /** Returns a human-readable list of prebaked LOD levels found in loaded map packs (e.g. "LOD 3, LOD 2"). */
    public static String availablePackLodsSummary(Path worldSaveDir, String dimension) {
        String safeDim = safeDimKey(dimension);
        List<String> found = new ArrayList<>();
        for (int lod = 3; lod >= 1; lod--) {
            List<MapPackLoader.PackEntry> entries = MapPackLoader.listFiles(worldSaveDir, "prebake/" + safeDim + "/lod" + lod, ".omt");
            if (!entries.isEmpty()) {
                found.add("LOD " + lod + "(" + entries.size() + ")");
            }
        }
        return found.isEmpty() ? "未检测到预烘底图包" : String.join(" / ", found);
    }

    public static MapBackend.PrebakeStatus status() {
        Minecraft mc = Minecraft.getInstance();
        boolean sp = mc != null && mc.getSingleplayerServer() != null && mc.level != null;
        boolean running = RUNNING.get();
        int done = COMPLETED_MACROS.get();
        int total = TOTAL_MACROS.get();
        double rate = 0.0;
        long eta = -1L;
        if (running && done > 0 && startMs > 0L) {
            double elapsedSec = Math.max(0.1, (System.currentTimeMillis() - startMs) / 1000.0);
            rate = done / elapsedSec;
            if (rate > 0.001 && total > done) {
                eta = Math.round((total - done) / rate);
            }
        }
        String text = lastStatus;
        if (!sp && !running) {
            text = "离线打包仅单人存档可用（联机直接读取地图包）";
        }
        return new MapBackend.PrebakeStatus(
            sp, running, PAUSED.get(), activeMinLod,
            done, total, 0, rate, eta, 1, text
        );
    }

    public static boolean startOfflinePack(int minLod, String singleRegionIdOrNull) {
        if (RUNNING.get()) {
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || mc.getSingleplayerServer() == null) {
            lastStatus = "仅单人本地存档可离线烘焙打包";
            return false;
        }
        MapSession session = MapSession.get();
        if (session == null || session.map() == null) {
            lastStatus = "请先进入世界加载 Diorama 会话";
            return false;
        }
        ClientLevel level = mc.level;
        MapLevel map = session.map();
        String dim = level.dimension().location().toString();
        RegionGridIndex index = RegionRegistry.indexFor(dim);
        if (index.isEmpty()) {
            lastStatus = "未加载区域配置 (regions/*.json)，无法限定范围";
            return false;
        }

        // Collect strictly scoped LOD 3 macro-tiles covering target region(s)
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

        int clampedMinLod = Math.max(1, Math.min(3, minLod));
        activeMinLod = clampedMinLod;
        RUNNING.set(true);
        CANCELLED.set(false);
        PAUSED.set(false);
        COMPLETED_MACROS.set(0);
        TOTAL_MACROS.set(macroLod3.size());
        startMs = System.currentTimeMillis();
        String scopeLabel = (singleRegionIdOrNull == null || singleRegionIdOrNull.isBlank()) ? "全区域" : singleRegionIdOrNull;
        lastStatus = "开始原生管线离线打包 [" + scopeLabel + "] LOD " + clampedMinLod + "~3 ...";

        List<TileKey> workList = new ArrayList<>(macroLod3);

        Thread t = new Thread(() -> runOfflinePackJob(level, map, dim, clampedMinLod, scopeLabel, workList),
            "wayfarer-native-packer");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        workerThread = t;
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

    private static void runOfflinePackJob(
        ClientLevel level,
        MapLevel map,
        String dim,
        int minLod,
        String scopeLabel,
        List<TileKey> macroLod3List
    ) {
        String safeDim = safeDimKey(dim);
        Path tmpRoot = MapPackLoader.globalRoot().resolve(".packer_tmp").resolve(safeDim);
        Path exportDir = tmpRoot.resolve("export");
        Path macroDir = tmpRoot.resolve("macro");
        SavedChunks savedChunks = null;
        try {
            deleteDirQuietly(tmpRoot);
            Files.createDirectories(tmpRoot);
            Files.createDirectories(exportDir);

            savedChunks = SavedChunks.open(level, map.roofless());
            if (savedChunks == null) {
                lastStatus = "无法打开当前存档的区块数据 (.mca)";
                return;
            }
            SavedChunkSource chunkSource = new SavedChunkSource(map.world(), savedChunks, null);
            Facing facing = Projection.facing();
            ChunkSource turned = new TurnedSource(chunkSource, facing);

            int exportedFiles = 0;
            for (TileKey lod3Key : macroLod3List) {
                if (CANCELLED.get()) {
                    lastStatus = "已取消打包";
                    return;
                }
                while (PAUSED.get() && !CANCELLED.get()) {
                    Thread.sleep(200L);
                }
                BlockLooks looks = BlockLooks.get();
                if (looks == null) {
                    Thread.sleep(500L);
                    looks = BlockLooks.get();
                    if (looks == null) continue;
                }

                // 1. Open a tiny isolated TileStore for this single LOD 3 macro-tile (512x512 blocks = 64 LOD 0 tiles)
                deleteDirQuietly(macroDir);
                Files.createDirectories(macroDir);
                TileStore macroStore = new TileStore(macroDir);
                try {
                    int baseU0 = lod3Key.tileU() << 3;
                    int baseV0 = lod3Key.tileV() << 3;
                    for (int du = 0; du < 8; du++) {
                        for (int dv = 0; dv < 8; dv++) {
                            if (CANCELLED.get()) break;
                            TileKey k0 = new TileKey(TileKey.SURFACE, baseU0 + du, baseV0 + dv, 0);
                            try {
                                TileImage img = TileBaker.bake(k0, turned, looks, null, map.fogOfWar(), null, null, null, null);
                                if (img != null && !img.failed() && img.isFull()) {
                                    int[] spots = TileSpots.pick(img, turned, looks, map.fogOfWar(), null);
                                    macroStore.baked(img.withSpots(spots));
                                }
                            } catch (BlockLooks.StatesRenumbered ignored) {
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                } finally {
                    // 2. Native Diorama close() flushes LOD 0 AND natively builds lod1 -> lod2 -> lod3 overviews!
                    try { macroStore.close(); } catch (Throwable ignored) {}
                }

                if (CANCELLED.get()) {
                    deleteDirQuietly(macroDir);
                    lastStatus = "已取消打包";
                    return;
                }

                // 3. Copy ONLY requested LODs (minLod..3) to export staging folder
                for (int lod = minLod; lod <= 3; lod++) {
                    int shift = 3 - lod;
                    int bu = lod3Key.tileU() << shift;
                    int bv = lod3Key.tileV() << shift;
                    int side = 1 << shift;
                    Path srcDir = macroDir.resolve("lod" + lod);
                    if (!Files.isDirectory(srcDir)) continue;
                    Path dstDir = exportDir.resolve("lod" + lod);
                    Files.createDirectories(dstDir);
                    for (int du = 0; du < side; du++) {
                        for (int dv = 0; dv < side; dv++) {
                            String fname = (bu + du) + "_" + (bv + dv) + ".omt";
                            Path srcFile = srcDir.resolve(fname);
                            if (Files.isRegularFile(srcFile)) {
                                Files.copy(srcFile, dstDir.resolve(fname), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                                exportedFiles++;
                            }
                        }
                    }
                }

                // 4. Immediately purge temp LOD 0..3 macro folder to keep disk & RAM minimal
                deleteDirQuietly(macroDir);

                int done = COMPLETED_MACROS.incrementAndGet();
                lastStatus = String.format(Locale.ROOT, "原生烘焙中: %d/%d 宏区 (%d 张底图)", done, macroLod3List.size(), exportedFiles);
            }

            // 5. Pack exportDir into a standalone map pack zip inside config/wayfarer_atlas/packs/
            MapPackLoader.ensurePacksDirectory();
            String safeScope = scopeLabel.replaceAll("[^a-zA-Z0-9._-]", "_");
            String zipName = "prebaked-" + safeDim + "-" + safeScope + "-lod" + minLod + "-3.zip";
            Path outZip = MapPackLoader.globalPacksDir().resolve(zipName);
            packExportZip(exportDir, outZip, safeDim, minLod, exportedFiles);
            lastExportedZip = zipName;
            lastStatus = "已打包: " + zipName + " (" + exportedFiles + " 张瓦片)";
            LOGGER.info("[Wayfarer Atlas] Exported native prebaked base map pack: {} ({} tiles)", outZip, exportedFiles);
        } catch (Throwable t) {
            lastStatus = "打包失败: " + t.getMessage();
            LOGGER.warn("[Wayfarer Atlas] Native offline packer failed", t);
        } finally {
            if (savedChunks != null) {
                try { savedChunks.close(); } catch (Throwable ignored) {}
            }
            deleteDirQuietly(tmpRoot);
            RUNNING.set(false);
            PAUSED.set(false);
        }
    }

    private static void packExportZip(Path exportDir, Path outZip, String safeDim, int minLod, int tileCount) throws IOException {
        Path tmpZip = outZip.resolveSibling(outZip.getFileName().toString() + ".tmp");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(tmpZip))) {
            String meta = "{\n"
                + "  \"schemaVersion\": 1,\n"
                + "  \"packId\": \"prebaked_" + safeDim + "_lod" + minLod + "_3\",\n"
                + "  \"name\": \"Prebaked Base Map (" + safeDim + " LOD " + minLod + "-3)\",\n"
                + "  \"version\": \"1.7.0\",\n"
                + "  \"description\": \"Native Diorama prebaked base tiles (" + tileCount + " tiles).\"\n"
                + "}\n";
            zos.putNextEntry(new ZipEntry("pack.json"));
            zos.write(meta.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();

            for (int lod = minLod; lod <= 3; lod++) {
                Path lodDir = exportDir.resolve("lod" + lod);
                if (!Files.isDirectory(lodDir)) continue;
                try (java.util.stream.Stream<Path> s = Files.list(lodDir)) {
                    for (Path f : s.filter(Files::isRegularFile).toList()) {
                        String entryName = "prebake/" + safeDim + "/lod" + lod + "/" + f.getFileName().toString();
                        zos.putNextEntry(new ZipEntry(entryName));
                        Files.copy(f, zos);
                        zos.closeEntry();
                    }
                }
            }
        }
        SafeFiles.atomicMove(tmpZip, outZip);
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
