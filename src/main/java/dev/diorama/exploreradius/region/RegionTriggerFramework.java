package dev.diorama.exploreradius.region;

import dev.diorama.exploreradius.ExploreConfig;
import dev.diorama.exploreradius.ExploredChunkStore;
import dev.diorama.exploreradius.net.ServerRegionManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;

/**
 * Throttled evaluator framework for declarative region triggers.
 * Concrete condition logic is injected via {@link RegionTriggerRegistry}; this class handles
 * scheduling, per-region interval throttling, and routing satisfied triggers to {@link RegionUnlockApi}.
 */
public final class RegionTriggerFramework {
    private record CompiledEntry(RegionDefinition region, int intervalTicks, RegionCondition condition) {}

    private static final Map<String, List<CompiledEntry>> EVALUATORS = new ConcurrentHashMap<>();
    private static long clientTickCounter;
    private static long serverTickCounter;

    private RegionTriggerFramework() {}

    public static void rebuildEvaluators() {
        Map<String, List<CompiledEntry>> next = new ConcurrentHashMap<>();
        for (Map.Entry<String, RegionGridIndex> e : RegionRegistry.allIndices().entrySet()) {
            List<CompiledEntry> list = new ArrayList<>();
            for (RegionGridIndex.CompiledRegion cr : e.getValue().regions()) {
                RegionDefinition def = cr.definition();
                if (def.trigger != null) {
                    int interval = Math.max(10, def.trigger.intervalTicks());
                    RegionCondition cond = RegionTriggerRegistry.compile(def, def.trigger);
                    list.add(new CompiledEntry(def, interval, cond));
                }
            }
            if (!list.isEmpty()) {
                next.put(e.getKey(), list);
            }
        }
        EVALUATORS.clear();
        EVALUATORS.putAll(next);
    }

    /** Called once per client tick when in a singleplayer world (or non-modded server). */
    public static void tickClient(Level level, Player player) {
        if (!ExploreConfig.get().regionSystemEnabled || level == null || player == null) {
            return;
        }
        ExploredChunkStore store = ExploredChunkStore.active();
        if (store == null) {
            return;
        }
        long tick = ++clientTickCounter;
        String dim = level.dimension().location().toString();
        List<CompiledEntry> list = EVALUATORS.get(dim);
        if (list == null || list.isEmpty()) {
            return;
        }
        for (CompiledEntry entry : list) {
            if (tick % entry.intervalTicks() != 0) {
                continue;
            }
            if (store.isRegionUnlocked(entry.region().id)) {
                continue;
            }
            RegionCondition.TriggerContext ctx = new RegionCondition.TriggerContext(null, level, player, entry.region(), false);
            if (entry.condition().evaluate(ctx)) {
                RegionUnlockApi.unlockRegionClient(dim, entry.region().id, null, true);
            }
        }
    }

    /** Called once per dedicated-server tick for authoritative multiplayer trigger evaluation. */
    public static void tickServer(MinecraftServer server) {
        if (server == null) {
            return;
        }
        long tick = ++serverTickCounter;
        if (EVALUATORS.isEmpty()) {
            return;
        }
        ServerRegionManager manager = ServerRegionManager.get();
        if (manager == null) {
            return;
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            String dim = player.level().dimension().location().toString();
            List<CompiledEntry> list = EVALUATORS.get(dim);
            if (list == null || list.isEmpty()) {
                continue;
            }
            for (CompiledEntry entry : list) {
                if (tick % entry.intervalTicks() != 0) {
                    continue;
                }
                if (manager.isUnlockedFor(player, dim, entry.region().id)) {
                    continue;
                }
                RegionCondition.TriggerContext ctx = new RegionCondition.TriggerContext(
                    server, player.level(), player, entry.region(), true
                );
                if (entry.condition().evaluate(ctx)) {
                    RegionUnlockApi.unlockRegionServer(server, player, dim, entry.region().id, null, true);
                }
            }
        }
    }
}
