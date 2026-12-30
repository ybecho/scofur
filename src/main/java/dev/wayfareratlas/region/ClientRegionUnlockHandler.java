package dev.wayfareratlas.region;

import dev.wayfareratlas.api.ExploreEvents;
import dev.wayfareratlas.api.MapBackendRegistry;
import dev.wayfareratlas.cinematic.UnlockCinematicController;
import dev.wayfareratlas.config.WayfarerClientConfig;
import dev.wayfareratlas.net.ClientNetworkState;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Map-mod-agnostic client-side handler for region unlocks.
 * Delegates map-specific tile merging/refresh to the active {@link dev.wayfareratlas.api.MapBackend}.
 */
public final class ClientRegionUnlockHandler {
    private static final Logger LOGGER = LoggerFactory.getLogger("wayfarer-atlas");

    private ClientRegionUnlockHandler() {}

    public static boolean unlock(String dimension, String regionId, BlockPos customAnchor, boolean playCinematic) {
        RegionGridIndex index = RegionRegistry.indexFor(dimension);
        RegionGridIndex.CompiledRegion region = index.get(regionId);
        if (region == null) {
            LOGGER.warn("[Wayfarer Atlas] Cannot unlock unknown region '{}' in dimension '{}'", regionId, dimension);
            return false;
        }

        ExploredChunkStore store = ExploredChunkStore.active();
        boolean newlyUnlocked = true;
        List<RegionGridIndex.CompiledRegion> allUnlocked = new ArrayList<>();
        if (store != null) {
            newlyUnlocked = store.markRegionUnlocked(regionId);
            store.markExploredBatch(region.coveredChunks());
            store.saveIfDirty();
            for (String id : store.unlockedRegionsSnapshot()) {
                RegionGridIndex.CompiledRegion cr = index.get(id);
                if (cr != null) {
                    allUnlocked.add(cr);
                }
            }
        }
        if (allUnlocked.isEmpty()) {
            allUnlocked.add(region);
        }

        // Notify pluggable map backend (e.g. Diorama pre-baked tile merge + parallel urgent baker)
        MapBackendRegistry.active().onRegionUnlocked(index, region, allUnlocked);

        // Modded multiplayer server: request rate-limited server LOD tiles for this region
        if (ClientNetworkState.isConnectedToModdedServer()) {
            ClientNetworkState.requestRegionTiles(dimension, regionId);
        }

        ExploreEvents.fireClientRegionUnlocked(dimension, region, customAnchor, newlyUnlocked);

        boolean willPlayCinematic = playCinematic && WayfarerClientConfig.get().unlockCinematicEnabled;
        dev.wayfareratlas.cinematic.MapRevealOverlayRenderer.triggerFogReveal(region, customAnchor, willPlayCinematic);

        if (willPlayCinematic) {
            UnlockCinematicController.start(region, customAnchor);
        }

        LOGGER.info("[Wayfarer Atlas] Region '{}' unlocked on client (newlyUnlocked={})", regionId, newlyUnlocked);
        return true;
    }
}
