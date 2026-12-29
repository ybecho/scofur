package dev.diorama.exploreradius.region;

import dev.diorama.exploreradius.net.ServerRegionManager;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Common (client + dedicated-server safe) public API for unlocking map regions from triggers,
 * commands, external mods, or network packets.
 */
public final class RegionUnlockApi {
    @FunctionalInterface
    public interface ClientUnlockHandler {
        boolean unlock(String dimension, String regionId, BlockPos customAnchor, boolean playCinematic);
    }

    private static volatile ClientUnlockHandler clientHandler;

    private RegionUnlockApi() {}

    /** Registered during client initialization by {@code DioramaExploreRadiusMod}. */
    public static void registerClientHandler(ClientUnlockHandler handler) {
        clientHandler = handler;
    }

    /**
     * Authoritative server-side unlock (for dedicated servers / multiplayer shared progress).
     * Persists the unlock for the player's share group, broadcasts to group members, and prepares
     * rate-limited LOD tile delivery.
     */
    public static boolean unlockRegionServer(
        MinecraftServer server,
        ServerPlayer triggeringPlayer,
        String dimension,
        String regionId,
        BlockPos customAnchor,
        boolean playCinematic
    ) {
        ServerRegionManager mgr = ServerRegionManager.get();
        if (mgr == null) {
            return false;
        }
        return mgr.unlockRegion(server, triggeringPlayer, dimension, regionId, customAnchor, playCinematic);
    }

    /**
     * Client-side region unlock (singleplayer or upon receiving a server unlock packet).
     */
    public static boolean unlockRegionClient(
        String dimension,
        String regionId,
        BlockPos customAnchor,
        boolean playCinematic
    ) {
        ClientUnlockHandler handler = clientHandler;
        return handler != null && handler.unlock(dimension, regionId, customAnchor, playCinematic);
    }
}
