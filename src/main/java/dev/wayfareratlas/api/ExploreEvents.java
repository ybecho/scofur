package dev.wayfareratlas.api;

import dev.wayfareratlas.region.RegionGridIndex;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Common (dedicated-server &amp; client safe) event bus for Wayfarer Atlas modules and external addons.
 */
public final class ExploreEvents {
    private static final Logger LOGGER = LoggerFactory.getLogger("wayfarer-atlas");

    @FunctionalInterface
    public interface ServerRegionUnlockListener {
        void onRegionUnlocked(
            MinecraftServer server,
            ServerPlayer triggeringPlayer,
            String dimension,
            RegionGridIndex.CompiledRegion region,
            BlockPos anchor,
            boolean newlyUnlocked
        );
    }

    @FunctionalInterface
    public interface ClientRegionUnlockListener {
        void onRegionUnlocked(
            String dimension,
            RegionGridIndex.CompiledRegion region,
            BlockPos anchor,
            boolean newlyUnlocked
        );
    }

    @FunctionalInterface
    public interface ServerInterceptorListener {
        void onInterceptorTriggered(
            MinecraftServer server,
            ServerPlayer player,
            String ruleId,
            String capturedKey,
            String dimension,
            RegionGridIndex.CompiledRegion region,
            BlockPos anchor
        );
    }

    private static final List<ServerRegionUnlockListener> SERVER_UNLOCK_LISTENERS = new CopyOnWriteArrayList<>();
    private static final List<ClientRegionUnlockListener> CLIENT_UNLOCK_LISTENERS = new CopyOnWriteArrayList<>();
    private static final List<ServerInterceptorListener> INTERCEPTOR_LISTENERS = new CopyOnWriteArrayList<>();
    private static final List<Runnable> REGIONS_RELOADED_LISTENERS = new CopyOnWriteArrayList<>();

    private ExploreEvents() {}

    public static void onRegionUnlockedServer(ServerRegionUnlockListener listener) {
        if (listener != null) SERVER_UNLOCK_LISTENERS.add(listener);
    }

    public static void onRegionUnlockedClient(ClientRegionUnlockListener listener) {
        if (listener != null) CLIENT_UNLOCK_LISTENERS.add(listener);
    }

    public static void onServerInterceptorTriggered(ServerInterceptorListener listener) {
        if (listener != null) INTERCEPTOR_LISTENERS.add(listener);
    }

    public static void onRegionsReloaded(Runnable listener) {
        if (listener != null) REGIONS_RELOADED_LISTENERS.add(listener);
    }

    public static void fireServerRegionUnlocked(
        MinecraftServer server,
        ServerPlayer triggeringPlayer,
        String dimension,
        RegionGridIndex.CompiledRegion region,
        BlockPos anchor,
        boolean newlyUnlocked
    ) {
        for (ServerRegionUnlockListener l : SERVER_UNLOCK_LISTENERS) {
            try {
                l.onRegionUnlocked(server, triggeringPlayer, dimension, region, anchor, newlyUnlocked);
            } catch (Throwable t) {
                LOGGER.warn("[Wayfarer Atlas] ServerRegionUnlockListener failed", t);
            }
        }
    }

    public static void fireClientRegionUnlocked(
        String dimension,
        RegionGridIndex.CompiledRegion region,
        BlockPos anchor,
        boolean newlyUnlocked
    ) {
        for (ClientRegionUnlockListener l : CLIENT_UNLOCK_LISTENERS) {
            try {
                l.onRegionUnlocked(dimension, region, anchor, newlyUnlocked);
            } catch (Throwable t) {
                LOGGER.warn("[Wayfarer Atlas] ClientRegionUnlockListener failed", t);
            }
        }
    }

    public static void fireServerInterceptorTriggered(
        MinecraftServer server,
        ServerPlayer player,
        String ruleId,
        String capturedKey,
        String dimension,
        RegionGridIndex.CompiledRegion region,
        BlockPos anchor
    ) {
        for (ServerInterceptorListener l : INTERCEPTOR_LISTENERS) {
            try {
                l.onInterceptorTriggered(server, player, ruleId, capturedKey, dimension, region, anchor);
            } catch (Throwable t) {
                LOGGER.warn("[Wayfarer Atlas] ServerInterceptorListener failed", t);
            }
        }
    }

    public static void fireRegionsReloaded() {
        for (Runnable r : REGIONS_RELOADED_LISTENERS) {
            try {
                r.run();
            } catch (Throwable t) {
                LOGGER.warn("[Wayfarer Atlas] RegionsReloaded listener failed", t);
            }
        }
    }
}
