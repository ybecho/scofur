package dev.wayfareratlas.codex;

import dev.wayfareratlas.config.WayfarerServerConfig;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.server.level.ServerPlayer;

/**
 * Server-side proximity box detector for holotext / lore terminal triggers defined in {@code lore_index.json}.
 */
public final class HolotextDetector {
    private HolotextDetector() {}

    public static List<CatalogLoader.LoreIndexEntry> scanTriggers(ServerPlayer player, PlayerCodexData data) {
        List<CatalogLoader.LoreIndexEntry> added = new ArrayList<>();
        if (player == null || data == null) return added;
        if (!WayfarerServerConfig.get().codex.enabled || !WayfarerServerConfig.get().codex.archiveDecodedHolotexts) {
            return added;
        }
        String dim = player.serverLevel().dimension().location().toString();
        List<CatalogLoader.LoreIndexEntry> nearby = CatalogLoader.getNearbyHolotexts(dim, player.getBlockX(), player.getBlockZ());
        if (nearby.isEmpty()) return added;
        long now = System.currentTimeMillis();
        for (CatalogLoader.LoreIndexEntry e : nearby) {
            if (data.unlockedEntries.containsKey(e.id) || data.collectedStaticIds.contains(e.id)) continue;
            if (!isInTrigger(player, e)) continue;
            data.unlockedEntries.put(e.id, new PlayerCodexData.EntryState(now));
            data.collectedStaticIds.add(e.id);
            added.add(e);
        }
        if (!added.isEmpty()) {
            PrivateCodexStorage.markDirty(player.getUUID());
        }
        return added;
    }

    private static boolean isInTrigger(ServerPlayer player, CatalogLoader.LoreIndexEntry e) {
        double px = player.getX(), py = player.getY(), pz = player.getZ();
        double pad = 0.65;
        return px >= e.triggerX - pad && px <= e.triggerX + Math.max(e.triggerDx, 1.0) + pad
            && py >= e.triggerY - pad && py <= e.triggerY + Math.max(e.triggerDy, 1.0) + pad
            && pz >= e.triggerZ - pad && pz <= e.triggerZ + Math.max(e.triggerDz, 1.0) + pad;
    }
}
