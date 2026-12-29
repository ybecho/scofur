package dev.wayfareratlas.codex;

import dev.wayfareratlas.api.ExploreEvents;
import dev.wayfareratlas.region.RegionCondition;
import dev.wayfareratlas.region.TriggerExpressionEngine;
import net.minecraft.server.level.ServerPlayer;

/**
 * Registers built-in Chronicle Codex query functions into {@link TriggerExpressionEngine}
 * and wires real-time server sync from {@link ExploreEvents} into {@link PrivateCodexStorage}.
 */
public final class CodexExpressionFunctions {
    private CodexExpressionFunctions() {}

    public static void initCommon() {
        TriggerExpressionEngine.registerFunction("codex_has_lore", (ctx, args) -> {
            PlayerCodexData d = dataFor(ctx);
            return d != null && !args.isEmpty() && d.unlockedEntries.containsKey(TriggerExpressionEngine.toStr(args.get(0)));
        });
        TriggerExpressionEngine.registerFunction("codex_has_collectible", (ctx, args) -> {
            PlayerCodexData d = dataFor(ctx);
            return d != null && !args.isEmpty() && d.collectedCollectibles.contains(TriggerExpressionEngine.toStr(args.get(0)));
        });
        TriggerExpressionEngine.registerFunction("codex_has_achievement", (ctx, args) -> {
            PlayerCodexData d = dataFor(ctx);
            return d != null && !args.isEmpty() && d.unlockedAchievements.contains(TriggerExpressionEngine.toStr(args.get(0)));
        });
        TriggerExpressionEngine.registerFunction("codex_deity_level", (ctx, args) -> {
            PlayerCodexData d = dataFor(ctx);
            if (d == null || args.isEmpty()) return 0.0;
            return (double) d.deityDevotion.getOrDefault(TriggerExpressionEngine.toStr(args.get(0)), 0);
        });
        TriggerExpressionEngine.registerFunction("codex_waypoints_count", (ctx, args) -> {
            PlayerCodexData d = dataFor(ctx);
            return d == null ? 0.0 : (double) d.towersActivated;
        });
        TriggerExpressionEngine.registerFunction("codex_lore_count", (ctx, args) -> {
            PlayerCodexData d = dataFor(ctx);
            return d == null ? 0.0 : (double) d.unlockedEntries.size();
        });
        TriggerExpressionEngine.registerFunction("codex_collectible_count", (ctx, args) -> {
            PlayerCodexData d = dataFor(ctx);
            return d == null ? 0.0 : (double) d.collectedCollectibles.size();
        });

        // Real-time sync when a region unlocks or a declarative interceptor activates a waypoint
        ExploreEvents.onServerInterceptorTriggered((server, player, ruleId, key, dim, region, anchor) -> {
            if (player == null) return;
            PlayerCodexData data = PrivateCodexStorage.get(player.getUUID());
            boolean changed = false;
            if (key != null && !key.isBlank() && data.unlockedTowers.add(key)) {
                if (data.unlockedTowers.size() > data.towersActivated) {
                    data.towersActivated = data.unlockedTowers.size();
                }
                changed = true;
            }
            if (region != null && data.visitedRegions.add(region.definition().id)) {
                changed = true;
            }
            if (ProgressionManager.updateExplorationAndDiscoveries(player, data)) changed = true;
            if (changed) PrivateCodexStorage.markDirty(player.getUUID());
        });

        ExploreEvents.onRegionUnlockedServer((server, player, dim, region, anchor, newlyUnlocked) -> {
            if (!newlyUnlocked || player == null || region == null) return;
            PlayerCodexData data = PrivateCodexStorage.get(player.getUUID());
            if (data.visitedRegions.add(region.definition().id)) {
                PrivateCodexStorage.markDirty(player.getUUID());
            }
        });
    }

    private static PlayerCodexData dataFor(RegionCondition.TriggerContext ctx) {
        if (ctx == null || !(ctx.player() instanceof ServerPlayer sp)) return null;
        return PrivateCodexStorage.get(sp.getUUID());
    }
}
