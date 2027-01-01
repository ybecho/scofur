package dev.wayfareratlas.codex;

import dev.wayfareratlas.config.WayfarerServerConfig;
import java.util.List;
import java.util.Map;
import net.minecraft.server.level.ServerPlayer;

/**
 * Spatial-grid-backed proximity scanner for uncollected lore &amp; collectibles.
 */
public final class LoreRadarScanner {
    public record RadarHit(boolean found, double distance, int dy, String label,
                           float dirX, float dirY, float dirZ,
                           int targetX, int targetY, int targetZ) {
        public static final RadarHit NONE = new RadarHit(false, 0.0, 0, "", 0f, 0f, 0f, 0, 0, 0);
    }

    private LoreRadarScanner() {}

    public static RadarHit scan(ServerPlayer player, PlayerCodexData data) {
        WayfarerServerConfig.LoreRadarSettings cfg = WayfarerServerConfig.get().loreRadar;
        if (!cfg.enabled || player == null || data == null) return RadarHit.NONE;

        String dim = player.serverLevel().dimension().location().toString();
        Map<Long, List<CatalogLoader.RadarTarget>> grid = CatalogLoader.getRadarGridForDimension(dim);
        if (grid == null || grid.isEmpty()) return RadarHit.NONE;

        int radius = Math.max(4, cfg.scanRadius);
        double bestDistSq = (double) radius * radius;
        double px = player.getX();
        double py = player.getY() + 1.15;
        double pz = player.getZ();
        int pbx = player.getBlockX();
        int pby = player.getBlockY();
        int pbz = player.getBlockZ();

        int shift = CatalogLoader.getRadarCellShift();
        int minCx = (pbx - radius) >> shift;
        int maxCx = (pbx + radius) >> shift;
        int minCz = (pbz - radius) >> shift;
        int maxCz = (pbz + radius) >> shift;

        CatalogLoader.RadarTarget best = null;
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                List<CatalogLoader.RadarTarget> bucket = grid.get(CatalogLoader.radarCellKey(cx, cz));
                if (bucket == null) continue;
                for (int i = 0, sz = bucket.size(); i < sz; i++) {
                    CatalogLoader.RadarTarget t = bucket.get(i);
                    if (t.isCollectible()) {
                        if (!cfg.trackCollectibles || data.collectedCollectibles.contains(t.id())) continue;
                    } else {
                        if ("BOOK".equals(t.type()) && !cfg.trackBooks) continue;
                        if ("HOLOTEXT".equals(t.type()) && !cfg.trackHolotexts) continue;
                        if (data.unlockedEntries.containsKey(t.id()) || data.collectedStaticIds.contains(t.id())) continue;
                    }
                    double dx = (t.x() + 0.5) - px;
                    double dy = (t.y() + 0.5) - py;
                    double dz = (t.z() + 0.5) - pz;
                    double distSq = dx * dx + dy * dy + dz * dz;
                    if (distSq < bestDistSq) {
                        bestDistSq = distSq;
                        best = t;
                    }
                }
            }
        }
        if (best == null) return RadarHit.NONE;

        double dist = Math.sqrt(bestDistSq);
        double inv = dist > 1e-4 ? (1.0 / dist) : 0.0;
        return new RadarHit(
            true, dist, best.y() - pby, best.label(),
            (float) (((best.x() + 0.5) - px) * inv),
            (float) (((best.y() + 0.5) - py) * inv),
            (float) (((best.z() + 0.5) - pz) * inv),
            best.x(), best.y(), best.z()
        );
    }
}
