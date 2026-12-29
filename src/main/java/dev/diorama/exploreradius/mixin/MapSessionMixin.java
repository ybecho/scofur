package dev.diorama.exploreradius.mixin;

import dev.diorama.MapSession;
import dev.diorama.data.ChunkSnapshot;
import dev.diorama.data.TileStore;
import dev.diorama.exploreradius.ExploreConfig;
import dev.diorama.exploreradius.ExploredChunkStore;
import dev.diorama.exploreradius.HeatmapCache;
import dev.diorama.exploreradius.net.ClientNetworkState;
import dev.diorama.exploreradius.region.RegionGridIndex;
import dev.diorama.exploreradius.region.RegionRegistry;
import dev.diorama.exploreradius.region.RegionTriggerFramework;
import dev.diorama.exploreradius.region.SilentPrebakeManager;
import dev.diorama.render.MapLevel;
import dev.diorama.render.SavedChunkImport;
import java.nio.file.Path;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.storage.LevelResource;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Intercepts Diorama's chunk scheduling, periodic sweep, resnapshot, and singleplayer save backfill
 * so unexplored areas are only mapped within the player's configured accurate chunk radius or inside
 * unlocked regions, while managing per-chunk dwell tracking, singleplayer silent background pre-baking,
 * and client-side region trigger evaluation.
 */
@Mixin(MapSession.class)
public abstract class MapSessionMixin {
    @Shadow(remap = false)
    @Final
    private ClientLevel level;

    @Shadow(remap = false)
    @Final
    private MapLevel map;

    @Shadow(remap = false)
    @Final
    private Map<Long, ?> pending;

    @Shadow(remap = false)
    private SavedChunkImport savedChunks;

    @Shadow(remap = false)
    private int ticks;

    @Shadow(remap = false)
    private void schedule(int chunkX, int chunkZ, long delayMs, int[] box) {
        throw new AssertionError();
    }

    @Unique
    private ExploredChunkStore der$exploredStore;

    @Unique
    private boolean der$sessionBootstrapped;

    @Unique
    private double der$lastSweepX = Double.NaN;

    @Unique
    private double der$lastSweepZ = Double.NaN;

    @Unique
    private int der$dwellTickCounter;

    @Unique
    private ExploredChunkStore der$store() {
        if (this.der$exploredStore == null) {
            TileStore savedMap = this.map.savedMap();
            Path folder = savedMap != null ? savedMap.folder() : null;
            this.der$exploredStore = new ExploredChunkStore(folder);
        }
        ExploredChunkStore.setActive(this.der$exploredStore);
        return this.der$exploredStore;
    }

    @Unique
    private boolean der$isAlreadyExplored(int chunkX, int chunkZ) {
        if (this.map.worldChunk(chunkX, chunkZ) != null || this.der$store().isExplored(chunkX, chunkZ)) {
            return true;
        }
        if (ExploreConfig.get().regionSystemEnabled && this.level != null) {
            String dim = this.level.dimension().location().toString();
            RegionGridIndex idx = RegionRegistry.indexFor(dim);
            if (!idx.isEmpty()) {
                for (RegionGridIndex.CompiledRegion cr : idx.regionsAtChunk(chunkX, chunkZ)) {
                    if (this.der$store().isRegionUnlocked(cr.definition().id)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    @Inject(method = "schedule(IIJ[I)V", at = @At("HEAD"), cancellable = true, remap = false)
    private void der$filterSchedule(int chunkX, int chunkZ, long delayMs, int[] box, CallbackInfo ci) {
        ExploreConfig cfg = ExploreConfig.get();
        ExploredChunkStore store = this.der$store();

        if (!cfg.enabled) {
            store.markExplored(chunkX, chunkZ);
            return;
        }

        Entity viewer = MapSession.viewer();
        if (viewer != null && cfg.isWithinRadius(viewer.getX(), viewer.getZ(), chunkX, chunkZ)) {
            store.markExplored(chunkX, chunkZ);
            return;
        }

        if (cfg.allowExploredUpdates && this.der$isAlreadyExplored(chunkX, chunkZ)) {
            store.markExplored(chunkX, chunkZ);
            return;
        }

        ci.cancel();
    }

    @Inject(method = "sweepLoadedChunks", at = @At("HEAD"), cancellable = true)
    private void der$sweepWithinExploreRadius(Entity viewer, CallbackInfo ci) {
        ExploreConfig cfg = ExploreConfig.get();
        if (!cfg.enabled) {
            return;
        }
        this.der$sweepNow(viewer, cfg);
        ci.cancel();
    }

    @Inject(method = "resnapshotLoaded()V", at = @At("HEAD"), cancellable = true, remap = false)
    private void der$resnapshotWithinExploreRadius(CallbackInfo ci) {
        ExploreConfig cfg = ExploreConfig.get();
        if (!cfg.enabled) {
            return;
        }
        Entity viewer = MapSession.viewer();
        ClientLevel lvl = Minecraft.getInstance().level;
        if (viewer == null || lvl == null) {
            ci.cancel();
            return;
        }
        int renderRadius = Minecraft.getInstance().options.renderDistance().get() + 2;
        int scanRadius = cfg.allowExploredUpdates ? renderRadius : Math.min(renderRadius, cfg.radiusChunks + 1);
        int pcx = viewer.blockPosition().getX() >> 4;
        int pcz = viewer.blockPosition().getZ() >> 4;
        for (int cx = pcx - scanRadius; cx <= pcx + scanRadius; cx++) {
            for (int cz = pcz - scanRadius; cz <= pcz + scanRadius; cz++) {
                boolean allowed = cfg.isWithinRadius(viewer.getX(), viewer.getZ(), cx, cz)
                    || (cfg.allowExploredUpdates && this.der$isAlreadyExplored(cx, cz));
                if (allowed && lvl.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false) != null) {
                    this.schedule(cx, cz, 0L, null);
                }
            }
        }
        ci.cancel();
    }

    @Inject(method = "updateSavedChunks", at = @At("HEAD"), cancellable = true)
    private void der$suppressSavedChunkBackfill(Minecraft mc, CallbackInfo ci) {
        ExploreConfig cfg = ExploreConfig.get();
        if (cfg.enabled && cfg.disableSavedChunkFill) {
            if (this.savedChunks != null) {
                this.savedChunks.stop();
                this.savedChunks = null;
            }
            ci.cancel();
        }
    }

    @Inject(method = "tickSession", at = @At("TAIL"))
    private void der$onTickSession(Minecraft mc, CallbackInfo ci) {
        ExploreConfig cfg = ExploreConfig.get();
        ExploredChunkStore store = this.der$store();

        if (!this.der$sessionBootstrapped) {
            this.der$sessionBootstrapped = true;
            IntegratedServer spServer = mc.getSingleplayerServer();
            Path worldSaveDir = spServer != null ? spServer.getWorldPath(LevelResource.ROOT) : null;
            RegionRegistry.reload(worldSaveDir);
            SilentPrebakeManager.startIfEligible(this.level, this.map);
        }

        Entity viewer = MapSession.viewer();
        if (viewer != null) {
            if (!mc.isPaused() && ++this.der$dwellTickCounter >= 20) {
                this.der$dwellTickCounter = 0;
                store.addDwellSecond(viewer.blockPosition().getX() >> 4, viewer.blockPosition().getZ() >> 4);
            }

            if (cfg.enabled) {
                double vx = viewer.getX();
                double vz = viewer.getZ();
                boolean movedEnough = Double.isNaN(this.der$lastSweepX)
                    || (vx - this.der$lastSweepX) * (vx - this.der$lastSweepX)
                        + (vz - this.der$lastSweepZ) * (vz - this.der$lastSweepZ) >= 16.0;
                if (movedEnough) {
                    this.der$lastSweepX = vx;
                    this.der$lastSweepZ = vz;
                    this.der$sweepNow(viewer, cfg);
                }
            }

            // Fallback client-side trigger evaluation ONLY when connected to a remote unmodded vanilla server
            // (in singleplayer and on modded servers, RegionTriggerFramework.tickServer runs authoritatively).
            if (!mc.isPaused()
                && mc.getSingleplayerServer() == null
                && !ClientNetworkState.isConnectedToModdedServer()
                && viewer instanceof Player player) {
                RegionTriggerFramework.tickClient(this.level, player);
            }
        }

        if (this.ticks % 600 == 0) {
            store.saveIfDirty();
        }
    }

    @Inject(method = "end(J)V", at = @At("HEAD"), remap = false)
    private void der$onSessionEnd(long traceNanos, CallbackInfo ci) {
        SilentPrebakeManager.stopActive();
        if (this.der$exploredStore != null) {
            this.der$exploredStore.saveIfDirty();
            if (ExploredChunkStore.active() == this.der$exploredStore) {
                ExploredChunkStore.setActive(null);
            }
        }
        HeatmapCache.clear();
    }

    @Unique
    private void der$sweepNow(Entity viewer, ExploreConfig cfg) {
        ClientLevel lvl = Minecraft.getInstance().level;
        if (lvl == null) {
            return;
        }
        int renderRadius = Minecraft.getInstance().options.renderDistance().get() + 2;
        int scanRadius = Math.min(renderRadius, cfg.radiusChunks + 1);
        int pcx = viewer.blockPosition().getX() >> 4;
        int pcz = viewer.blockPosition().getZ() >> 4;
        double vx = viewer.getX();
        double vz = viewer.getZ();

        for (int cx = pcx - scanRadius; cx <= pcx + scanRadius; cx++) {
            for (int cz = pcz - scanRadius; cz <= pcz + scanRadius; cz++) {
                if (!cfg.isWithinRadius(vx, vz, cx, cz)) {
                    continue;
                }
                if (this.map.worldChunk(cx, cz) == null
                    && !this.pending.containsKey(ChunkSnapshot.key(cx, cz))
                    && lvl.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false) != null) {
                    this.schedule(cx, cz, 0L, null);
                }
            }
        }
    }
}
