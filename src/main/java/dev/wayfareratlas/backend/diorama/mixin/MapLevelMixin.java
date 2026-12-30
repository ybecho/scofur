package dev.wayfareratlas.backend.diorama.mixin;

import dev.diorama.Facing;
import dev.diorama.MapSession;
import dev.diorama.Projection;
import dev.diorama.bake.TileKey;
import dev.diorama.data.TileStore;
import dev.wayfareratlas.config.WayfarerClientConfig;
import dev.wayfareratlas.backend.diorama.HardwareProfiler;
import dev.wayfareratlas.backend.diorama.MapLevelBridge;
import dev.wayfareratlas.region.ExploredChunkStore;
import dev.diorama.render.MapLevel;
import dev.diorama.render.MapTile;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Tiered LOD caching & eviction for 12000x12000+ worlds under tight memory budgets:
 * <ol>
 *   <li><b>Pinned overview floor</b> ({@code lod >= pinnedMinLod}, configurable 2..11): prewarmed
 *       immediately on world entry and NEVER evicted, guaranteeing zero cloud flicker at any pan/zoom.</li>
 *   <li><b>Streaming detail pool</b> ({@code lod < pinnedMinLod}): loaded on-demand as the viewport
 *       moves (plus a tiny 3x3 ring around the player on join), evicted cleanly via LRU down to 75%
 *       of {@code maxStreamingTiles} (or 50% when JVM heap pressure > 88%).</li>
 *   <li><b>Live refresh hook</b> ({@link MapLevelBridge}): allows region unlocks and multiplayer tile
 *       sync to immediately reload newly materialized tiles from disk.</li>
 * </ol>
 */
@Mixin(MapLevel.class)
public abstract class MapLevelMixin implements MapLevelBridge {
    @Shadow(remap = false)
    @Final
    private Map<TileKey, MapTile> tiles;

    @Shadow(remap = false)
    @Final
    private Map<TileKey, ?> dirty;

    @Shadow(remap = false)
    @Final
    private Map<TileKey, Long> unsaved;

    @Shadow(remap = false)
    private TileStore store;

    @Shadow(remap = false)
    private long coverageVersion;

    @Shadow(remap = false)
    @Final
    private Set<TileKey> inFlight;

    @Shadow(remap = false)
    @Final
    private Set<TileKey> emptyTiles;

    @Shadow(remap = false)
    @Final
    private int minY;

    @Shadow(remap = false)
    @Final
    private int maxY;

    @Shadow(remap = false)
    private void loadSaved(TileKey key, TileStore store) {
        throw new AssertionError();
    }

    @Unique
    private TileStore der$prewarmedStore;

    @Unique
    private int der$prewarmedMinLod = -1;

    @Unique
    private final Deque<TileKey> der$prewarmQueue = new ArrayDeque<>();

    @Unique
    private final ConcurrentLinkedQueue<TileKey> der$pendingRefreshes = new ConcurrentLinkedQueue<>();

    @Unique
    private boolean der$resetRequested;

    @Unique
    private int der$safetyCheckTick;

    @Override
    public void der$refreshSavedTiles(Collection<TileKey> keys) {
        if (keys == null || keys.isEmpty()) {
            return;
        }
        this.der$pendingRefreshes.addAll(keys);
    }

    @Override
    public void der$applyCacheSettingsNow() {
        this.der$resetRequested = true;
    }

    @Inject(method = "update()V", at = @At("HEAD"), remap = false)
    private void der$tieredPrewarmAndRefresh(CallbackInfo ci) {
        WayfarerClientConfig cfg = WayfarerClientConfig.get();

        // First-time render-thread hardware probe & optional auto-recommendation
        if (!cfg.hardwareInitialized) {
            HardwareProfiler.probe();
            if (cfg.autoSafetyGuard) {
                HardwareProfiler.applyRecommended(cfg);
            } else {
                cfg.hardwareInitialized = true;
                WayfarerClientConfig.save();
            }
        } else if (++this.der$safetyCheckTick >= 200) {
            this.der$safetyCheckTick = 0;
            HardwareProfiler.enforceSafety(cfg);
        }

        TileStore s = this.store;
        if (s == null) {
            return;
        }

        if (this.der$resetRequested) {
            this.der$resetRequested = false;
            this.der$prewarmedStore = null;
            this.der$prewarmQueue.clear();
            // Drop existing tile textures so new compression / LOD settings take effect immediately.
            for (MapTile tile : this.tiles.values()) {
                ((MapTileAccessor) (Object) tile).der$close();
            }
            this.tiles.clear();
            this.emptyTiles.clear();
            this.coverageVersion++;
        }

        // Drain region-unlock / server-sync tile refreshes swiftly so newly unlocked regions pop in smoothly
        int refreshBudget = 32;
        TileKey refreshKey;
        while (refreshBudget > 0 && this.inFlight.size() < 48 && (refreshKey = this.der$pendingRefreshes.poll()) != null) {
            this.emptyTiles.remove(refreshKey);
            if (!this.inFlight.contains(refreshKey)) {
                this.loadSaved(refreshKey, s);
                refreshBudget--;
            }
        }

        if (!cfg.cacheOptimizeEnabled) {
            return;
        }

        int pinMinLod = cfg.devForcedLod >= 0 ? cfg.devForcedLod : cfg.pinnedMinLod;
        if (s != this.der$prewarmedStore || pinMinLod != this.der$prewarmedMinLod) {
            this.der$prewarmedStore = s;
            this.der$prewarmedMinLod = pinMinLod;
            this.der$prewarmQueue.clear();

            if (cfg.devForcedLod >= 0) {
                Set<TileKey> saved = s.saved(cfg.devForcedLod);
                if (saved != null && !saved.isEmpty()) {
                    for (TileKey key : saved) {
                        if (!key.isCave()) {
                            this.der$prewarmQueue.addLast(key);
                        }
                    }
                }
            } else {
                // Phase 1: Prewarm ALL saved surface tiles at LOD >= pinnedMinLod (coarsest -> finest).
                for (int lod = TileKey.MAX_LOD; lod >= pinMinLod; lod--) {
                    Set<TileKey> saved = s.saved(lod);
                    if (saved == null || saved.isEmpty()) {
                        continue;
                    }
                    for (TileKey key : saved) {
                        if (!key.isCave()) {
                            this.der$prewarmQueue.addLast(key);
                        }
                    }
                }

                // Phase 2: Warm only a tiny 3x3 LOD 0 ring immediately around the player so local view is crisp at spawn.
                Entity viewer = MapSession.viewer();
                if (viewer != null) {
                    int centerTu = (int) Math.floor(Projection.u(viewer.getX(), viewer.getZ()) / Projection.TILE_UNITS);
                    int centerTv = (int) Math.floor(Projection.v(viewer.getX(), viewer.getY(), viewer.getZ()) / Projection.TILE_UNITS);
                    for (int du = -1; du <= 1; du++) {
                        for (int dv = -1; dv <= 1; dv++) {
                            TileKey near = new TileKey(TileKey.SURFACE, centerTu + du, centerTv + dv, 0);
                            this.der$prewarmQueue.addLast(near);
                        }
                    }
                }
            }
        }

        // Throttle async disk prewarm by CPU core count to avoid GC/IO spikes on low-end PCs.
        int cores = HardwareProfiler.current().cpuCores();
        int maxInFlight = Math.min(20, Math.max(6, cores * 2));
        int perTick = Math.min(8, Math.max(2, cores));
        while (perTick > 0 && !this.der$prewarmQueue.isEmpty() && this.inFlight.size() < maxInFlight) {
            TileKey key = this.der$prewarmQueue.pollFirst();
            if (key == null || this.tiles.containsKey(key) || this.inFlight.contains(key) || this.emptyTiles.contains(key)) {
                continue;
            }
            this.loadSaved(key, s);
            perTick--;
        }
    }

    @Unique
    private boolean der$isTileAllowedByExploration(TileKey key) {
        WayfarerClientConfig cfg = WayfarerClientConfig.get();
        if (!cfg.enabled || cfg.devDisableFog || key.isCave()) {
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
        double tz0 = Projection.zAt(v0, this.minY);
        double tz1 = Projection.zAt(v1, this.maxY);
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
        return explored.hasAnyExploredInChunkBox((minBx >> 4) - 3, (minBz >> 4) - 3, (maxBx >> 4) + 3, (maxBz >> 4) + 3);
    }

    @Inject(method = "standIn(Ldev/diorama/bake/TileKey;)Ldev/diorama/render/MapTile;", at = @At("HEAD"), cancellable = true, remap = false)
    private void der$blockOtherLodStandIn(TileKey key, CallbackInfoReturnable<MapTile> cir) {
        int forcedLod = WayfarerClientConfig.get().devForcedLod;
        if (forcedLod >= 0 && !key.isCave() && key.lod() != forcedLod) {
            cir.setReturnValue(null);
        }
    }

    @Inject(method = "loadSaved(Ldev/diorama/bake/TileKey;Ldev/diorama/data/TileStore;)V", at = @At("HEAD"), cancellable = true, remap = false)
    private void der$filterSavedTileLoad(TileKey key, TileStore store, CallbackInfo ci) {
        WayfarerClientConfig cfg = WayfarerClientConfig.get();
        int forcedLod = cfg.devForcedLod;
        if (forcedLod >= 0 && !key.isCave() && key.lod() != forcedLod) {
            ci.cancel();
            return;
        }
        // In dev fog-off mode, allow direct zero-spoiler preview of tiles baked into hidden prebaked/
        if (cfg.devDisableFog && store == this.store && !key.isCave()) {
            dev.wayfareratlas.backend.diorama.SilentPrebakeManager pre =
                dev.wayfareratlas.backend.diorama.SilentPrebakeManager.active();
            if (pre != null && pre.hasPrebakedTile(key) && pre.prebakedStore() != store) {
                this.loadSaved(key, pre.prebakedStore());
                ci.cancel();
                return;
            }
        }
        if (!this.der$isTileAllowedByExploration(key)) {
            this.emptyTiles.add(key);
            ci.cancel();
        }
    }

    @Inject(method = "evict()V", at = @At("HEAD"), cancellable = true, remap = false)
    private void der$tieredLruEvict(CallbackInfo ci) {
        WayfarerClientConfig cfg = WayfarerClientConfig.get();
        if (!cfg.cacheOptimizeEnabled) {
            return;
        }

        int pinMinLod = cfg.pinnedMinLod;
        int streamingCount = 0;
        for (Map.Entry<TileKey, MapTile> e : this.tiles.entrySet()) {
            if (e.getValue().isEmpty()) {
                continue;
            }
            TileKey k = e.getKey();
            boolean pinned = !k.isCave() && k.lod() >= pinMinLod;
            if (!pinned) {
                streamingCount++;
            }
        }

        boolean heapPressure = cfg.autoSafetyGuard && HardwareProfiler.isHeapUnderPressure();
        int effectiveLimit = heapPressure ? Math.max(64, cfg.maxStreamingTiles / 2) : cfg.maxStreamingTiles;
        if (streamingCount <= effectiveLimit) {
            ci.cancel();
            return;
        }

        int targetKept = heapPressure ? effectiveLimit / 2 : (effectiveLimit * 3 / 4);
        List<Map.Entry<TileKey, MapTile>> evictable = new ArrayList<>();
        for (Map.Entry<TileKey, MapTile> e : this.tiles.entrySet()) {
            TileKey k = e.getKey();
            boolean pinned = !k.isCave() && k.lod() >= pinMinLod;
            if (!pinned) {
                evictable.add(e);
            }
        }

        // Oldest drawn streaming tiles leave first; among ties, evict LOD 0 / caves before LOD 1..2
        evictable.sort((a, b) -> {
            long da = ((MapTileAccessor) (Object) a.getValue()).der$getLastDrawn();
            long db = ((MapTileAccessor) (Object) b.getValue()).der$getLastDrawn();
            int cmp = Long.compare(da, db);
            if (cmp != 0) {
                return cmp;
            }
            return Integer.compare(a.getKey().lod(), b.getKey().lod());
        });

        Iterator<Map.Entry<TileKey, MapTile>> it = evictable.iterator();
        while (it.hasNext() && streamingCount > targetKept) {
            Map.Entry<TileKey, MapTile> e = it.next();
            MapTile tile = e.getValue();
            if (!tile.isEmpty()) {
                streamingCount--;
            }
            ((MapTileAccessor) (Object) tile).der$close();
            TileKey key = e.getKey();
            this.tiles.remove(key);
            this.coverageVersion++;
            if (this.dirty.remove(key) != null && this.store != null && !key.isCave() && key.lod() == 0) {
                this.unsaved.put(key, 0L);
            }
        }

        ci.cancel();
    }
}
