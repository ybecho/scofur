package dev.diorama.exploreradius.region;

import dev.diorama.Facing;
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
import dev.diorama.exploreradius.ExploreConfig;
import dev.diorama.exploreradius.ExploredChunkStore;
import dev.diorama.exploreradius.HardwareProfiler;
import dev.diorama.exploreradius.MapLevelBridge;
import dev.diorama.render.MapLevel;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Progressive, spoiler-free singleplayer background pre-baker.
 *
 * <p>While the player plays normally, this low-priority daemon thread slowly bakes unrendered
 * world-save chunks of defined regions into an isolated hidden {@code prebaked/} {@link TileStore}
 * (stored inside {@code saves/<world>/diorama_explore/prebaked/<style>/} by default so it travels
 * with the save). Already-baked tiles are recorded in {@code prebaked_progress.bin} and are NEVER
 * baked a second time.
 *
 * <p>Because {@code prebaked/} is completely separate from Diorama's live {@link TileStore}, locked
 * regions remain 100% hidden behind fog until unlocked; upon unlock, {@link PrebakedTileMerger}
 * merges the pre-baked pixels into the live map in milliseconds.
 */
public final class SilentPrebakeManager {
    private static final Logger LOGGER = LoggerFactory.getLogger("diorama-explore-radius");
    private static final int PROGRESS_MAGIC = 0x50424B31; // "PBK1"
    private static final String PROGRESS_FILE = "prebaked_progress.bin";

    /** Gentle pacing while unpaused so gameplay FPS stays smooth. */
    private static final long PACE_UNPAUSED_MS = 350L;
    private static final long PACE_PAUSED_MS = 40L;
    private static final long HEAP_BACKOFF_MS = 2000L;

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
    private final ConcurrentLinkedDeque<TileKey> priorityQueue = new ConcurrentLinkedDeque<>();
    private final Deque<TileKey> backgroundQueue = new ArrayDeque<>();
    private final CountDownLatch stopLatch = new CountDownLatch(1);
    private final Thread worker;

    private volatile boolean progressDirty;
    private volatile int bakedThisSession;
    private volatile int totalPlanned;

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
        this.worker = new Thread(this::runLoop, "diorama-silent-prebake");
        this.worker.setDaemon(true);
        this.worker.setPriority(Thread.MIN_PRIORITY);
    }

    public static SilentPrebakeManager active() {
        return active;
    }

    /** Starts the singleplayer silent pre-baker if enabled and a local world save exists. */
    public static void startIfEligible(ClientLevel level, MapLevel map) {
        stopActive();
        ExploreConfig cfg = ExploreConfig.get();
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
        mgr.worker.start();
        LOGGER.info("[Diorama Explore] Silent pre-baker started for {} -> {}", dim, prebakeRoot);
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
        return this.bakedKeys.size();
    }

    public int totalPlannedCount() {
        return this.totalPlanned;
    }

    /** Pushes missing tiles of a freshly unlocked region to the front of the bake queue. */
    public void prioritizeTiles(Collection<TileKey> keys) {
        if (keys == null || keys.isEmpty()) {
            return;
        }
        for (TileKey k : keys) {
            if (!this.bakedKeys.contains(k)) {
                this.priorityQueue.addFirst(k);
            }
        }
    }

    public void stop() {
        this.stopLatch.countDown();
        this.savedChunks.close();
    }

    private void runLoop() {
        try {
            // Wait briefly after world load so chunk generation/initial rendering finishes smoothly.
            if (this.sleep(4000L)) {
                return;
            }
            this.planRegionTiles();

            long lastSaveMs = System.currentTimeMillis();
            while (this.stopLatch.getCount() > 0) {
                if (!ExploreConfig.get().backgroundPrebakeEnabled) {
                    if (this.sleep(1500L)) {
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
                if (this.prebakedStore.unwrittenTiles() > 24) {
                    if (this.sleep(500L)) {
                        break;
                    }
                    continue;
                }

                TileKey next = this.priorityQueue.pollFirst();
                boolean urgent = next != null;
                if (next == null) {
                    next = this.backgroundQueue.pollFirst();
                }
                if (next == null) {
                    // All planned region tiles are baked; flush progress and idle quietly.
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
                    this.priorityQueue.addFirst(next);
                    if (this.sleep(1000L)) {
                        break;
                    }
                    continue;
                }

                boolean bakedOk = this.bakeSingleTile(next, looks);
                if (bakedOk) {
                    this.bakedKeys.add(next);
                    this.bakedThisSession++;
                    this.progressDirty = true;

                    // If this urgent tile belongs to an already-unlocked region, immediately merge it live!
                    if (urgent) {
                        this.mergeLiveIfUnlocked(next);
                    }
                }

                long now = System.currentTimeMillis();
                if (this.progressDirty && now - lastSaveMs >= 10_000L) {
                    lastSaveMs = now;
                    this.saveProgressIfDirty();
                }

                boolean paused = Minecraft.getInstance().isPaused();
                long delay = urgent ? 30L : (paused ? PACE_PAUSED_MS : PACE_UNPAUSED_MS);
                if (this.sleep(delay)) {
                    break;
                }
            }
        } catch (Throwable t) {
            if (this.stopLatch.getCount() > 0) {
                LOGGER.warn("[Diorama Explore] Silent pre-baker stopped with error", t);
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
        Set<TileKey> planned = new HashSet<>();
        int minY = this.map.minY();
        int maxY = this.map.maxY();
        for (RegionGridIndex.CompiledRegion region : index.regions()) {
            planned.addAll(PrebakedTileMerger.tileKeysForRegion(region, minY, maxY));
        }
        this.totalPlanned = planned.size();
        for (TileKey key : planned) {
            if (!this.bakedKeys.contains(key)) {
                this.backgroundQueue.addLast(key);
            }
        }
        LOGGER.info(
            "[Diorama Explore] Pre-bake plan for {}: {} total region tiles, {} already cached, {} remaining",
            this.dimension, planned.size(), this.bakedKeys.size(), this.backgroundQueue.size()
        );
    }

    private boolean bakeSingleTile(TileKey key, BlockLooks looks) {
        try {
            Facing facing = Projection.facing();
            ChunkSource source = new TurnedSource(this.chunkSource, facing);
            TileStore.Saved existing = this.prebakedStore.readSaved(key);
            int[] savedPixels = existing == null ? null : existing.pixels();
            byte[] savedLight = existing == null ? null : existing.blockLight();
            int[] savedSpots = existing == null ? null : existing.spots();

            TileImage img = TileBaker.bake(
                key, source, looks, null, this.map.fogOfWar(), savedPixels, savedLight, savedSpots, null
            );
            int[] spots = TileSpots.pick(img, source, looks, this.map.fogOfWar(), savedSpots);
            img = img.withSpots(spots);
            this.prebakedStore.baked(img);
            return true;
        } catch (BlockLooks.StatesRenumbered e) {
            return false;
        } catch (Throwable t) {
            LOGGER.debug("Pre-bake skipped tile {}: {}", key, t.getMessage());
            return false;
        }
    }

    private void mergeLiveIfUnlocked(TileKey key) {
        TileStore live = this.map.savedMap();
        ExploredChunkStore explored = ExploredChunkStore.active();
        if (live == null || explored == null) {
            return;
        }
        RegionGridIndex index = RegionRegistry.indexFor(this.dimension);
        for (String unlockedId : explored.unlockedRegionsSnapshot()) {
            RegionGridIndex.CompiledRegion cr = index.get(unlockedId);
            if (cr != null) {
                PrebakedTileMerger.mergeRegionAsync(this.map, live, this.prebakedStore, index, cr);
            }
        }
        if ((Object) this.map instanceof MapLevelBridge bridge) {
            bridge.der$refreshSavedTiles(List.of(key, key.parent()));
        }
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
            Files.move(tmp, this.progressFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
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
                .resolve("diorama_explore")
                .resolve("prebaked")
                .resolve(safeDim)
                .resolve(styleFolderName);
        }
        return liveStyleFolder.resolveSibling("prebaked_" + styleFolderName);
    }
}
