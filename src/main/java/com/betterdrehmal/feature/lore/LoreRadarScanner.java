package com.betterdrehmal.feature.lore;

import com.betterdrehmal.config.CommonConfig;
import com.betterdrehmal.data.CatalogLoader;
import com.betterdrehmal.data.PlayerCodexData;
import net.minecraft.server.network.ServerPlayerEntity;

import java.util.List;
import java.util.Map;

/**
 * Spatial-grid-backed proximity scanner for uncollected lore & collectibles.
 * Queries only nearby 32x32 chunk buckets (O(1) per scan, zero BlockPos allocations)
 * and returns a normalized 3D direction vector for client-side guiding particles.
 */
public class LoreRadarScanner {
    public record RadarHit(boolean found, double distance, int dy, String label, float dirX, float dirY, float dirZ) {
        public static final RadarHit NONE = new RadarHit(false, 0.0, 0, "", 0f, 0f, 0f);
    }

    public static RadarHit scan(ServerPlayerEntity player, PlayerCodexData data) {
        CommonConfig.LoreRadarSettings cfg = CommonConfig.get().loreRadar;
        if (!cfg.enabled || player == null || data == null) {
            return RadarHit.NONE;
        }

        String dim = player.getServerWorld().getRegistryKey().getValue().toString();
        Map<Long, List<CatalogLoader.RadarTarget>> grid = CatalogLoader.getRadarGridForDimension(dim);
        if (grid == null || grid.isEmpty()) {
            return RadarHit.NONE;
        }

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
                        if (!cfg.trackCollectibles) continue;
                        if (data.collectedCollectibles.contains(t.id())) continue;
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

        if (best == null) {
            return RadarHit.NONE;
        }

        double dist = Math.sqrt(bestDistSq);
        double inv = dist > 1e-4 ? (1.0 / dist) : 0.0;
        float dirX = (float) (((best.x() + 0.5) - px) * inv);
        float dirY = (float) (((best.y() + 0.5) - py) * inv);
        float dirZ = (float) (((best.z() + 0.5) - pz) * inv);
        return new RadarHit(true, dist, best.y() - pby, best.label(), dirX, dirY, dirZ);
    }
}