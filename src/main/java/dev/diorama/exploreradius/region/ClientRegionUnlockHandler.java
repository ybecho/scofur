package dev.diorama.exploreradius.region;

import dev.diorama.MapSession;
import dev.diorama.data.TileStore;
import dev.diorama.exploreradius.ExploreConfig;
import dev.diorama.exploreradius.ExploredChunkStore;
import dev.diorama.exploreradius.cinematic.UnlockCinematicController;
import dev.diorama.exploreradius.net.ClientNetworkState;
import dev.diorama.render.MapLevel;
import net.minecraft.core.BlockPos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Client-side implementation of {@link RegionUnlockApi.ClientUnlockHandler}.
 * Separated from {@link RegionUnlockApi} so dedicated servers never load client classes.
 */
public final class ClientRegionUnlockHandler {
    private static final Logger LOGGER = LoggerFactory.getLogger("diorama-explore-radius");

    private ClientRegionUnlockHandler() {}

    public static boolean unlock(String dimension, String regionId, BlockPos customAnchor, boolean playCinematic) {
        RegionGridIndex index = RegionRegistry.indexFor(dimension);
        RegionGridIndex.CompiledRegion region = index.get(regionId);
        if (region == null) {
            LOGGER.warn("[Diorama Explore] Cannot unlock unknown region '{}' in dimension '{}'", regionId, dimension);
            return false;
        }

        ExploredChunkStore store = ExploredChunkStore.active();
        boolean newlyUnlocked = true;
        if (store != null) {
            newlyUnlocked = store.markRegionUnlocked(regionId);
            store.markExploredBatch(region.coveredChunks());
            store.saveIfDirty();
        }

        // Singleplayer: merge pre-baked tiles into live Diorama map immediately
        MapSession session = MapSession.get();
        if (session != null && session.map() != null) {
            MapLevel map = session.map();
            TileStore liveStore = map.savedMap();
            SilentPrebakeManager prebaker = SilentPrebakeManager.active();
            if (liveStore != null && prebaker != null) {
                PrebakedTileMerger.mergeRegionAsync(map, liveStore, prebaker.prebakedStore(), index, region)
                    .thenAccept(missing -> {
                        if (!missing.isEmpty()) {
                            prebaker.prioritizeTiles(missing);
                        }
                    });
            }
        }

        // Modded multiplayer server: request rate-limited server LOD tiles for this region
        if (ClientNetworkState.isConnectedToModdedServer()) {
            ClientNetworkState.requestRegionTiles(dimension, regionId);
        }

        if (playCinematic && ExploreConfig.get().unlockCinematicEnabled) {
            UnlockCinematicController.start(region, customAnchor);
        }

        LOGGER.info("[Diorama Explore] Region '{}' unlocked on client (newlyUnlocked={})", regionId, newlyUnlocked);
        return true;
    }
}
