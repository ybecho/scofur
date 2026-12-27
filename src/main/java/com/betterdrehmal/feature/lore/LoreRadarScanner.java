package com.betterdrehmal.feature.lore;

import com.betterdrehmal.config.CommonConfig;
import com.betterdrehmal.data.CatalogLoader;
import com.betterdrehmal.data.PlayerCodexData;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.ChiseledBookshelfBlockEntity;
import net.minecraft.block.entity.LecternBlockEntity;
import net.minecraft.block.entity.LootableContainerBlockEntity;
import net.minecraft.entity.decoration.ItemFrameEntity;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.ItemStack;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.world.chunk.WorldChunk;

import java.util.List;

public class LoreRadarScanner {
    public record RadarHit(boolean found, double distance, int dy, String label) {}

    public static RadarHit scanNearPlayer(ServerPlayerEntity player, PlayerCodexData data) {
        CommonConfig.LoreRadarSettings cfg = CommonConfig.get().loreRadar;
        if (!cfg.enabled || "OFF".equalsIgnoreCase(cfg.mode)) {
            return new RadarHit(false, 0, 0, "");
        }

        ServerWorld world = player.getServerWorld();
        String dim = world.getRegistryKey().getValue().toString();
        BlockPos pPos = player.getBlockPos();
        int radius = Math.max(8, Math.min(48, cfg.scanRadius));
        int minChunkX = (pPos.getX() - radius) >> 4;
        int maxChunkX = (pPos.getX() + radius) >> 4;
        int minChunkZ = (pPos.getZ() - radius) >> 4;
        int maxChunkZ = (pPos.getZ() + radius) >> 4;

        double bestDistSq = radius * radius + 1.0;
        BlockPos bestPos = null;
        String bestLabel = "未收录书册";

        for (int cx = minChunkX; cx <= maxChunkX; cx++) {
            for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                if (!world.isChunkLoaded(cx, cz)) continue;
                WorldChunk chunk = world.getChunk(cx, cz);
                for (BlockEntity be : chunk.getBlockEntities().values()) {
                    BlockPos pos = be.getPos();
                    double distSq = pos.getSquaredDistance(pPos);
                    if (distSq >= bestDistSq) continue;
                    String ignoreKey = dim + "@" + pos.getX() + "," + pos.getY() + "," + pos.getZ();
                    if (data.ignoredContainers.contains(ignoreKey)) continue;

                    if (be instanceof LecternBlockEntity lectern) {
                        if (isUncollectedBook(lectern.getBook(), data)) {
                            bestDistSq = distSq;
                            bestPos = pos;
                            bestLabel = "讲台书册";
                        }
                    } else if (be instanceof ChiseledBookshelfBlockEntity shelf) {
                        if (inventoryHasUncollectedBook(shelf, data)) {
                            bestDistSq = distSq;
                            bestPos = pos;
                            bestLabel = "书架藏书";
                        }
                    } else if (be instanceof LootableContainerBlockEntity container) {
                        if (inventoryHasUncollectedBook(container, data)) {
                            bestDistSq = distSq;
                            bestPos = pos;
                            bestLabel = "容器书册";
                        }
                    }
                }
            }
        }

        Box box = new Box(pPos).expand(radius);
        List<ItemFrameEntity> frames = world.getEntitiesByClass(ItemFrameEntity.class, box, f -> true);
        for (ItemFrameEntity frame : frames) {
            double distSq = frame.getBlockPos().getSquaredDistance(pPos);
            if (distSq >= bestDistSq) continue;
            if (isUncollectedBook(frame.getHeldItemStack(), data)) {
                bestDistSq = distSq;
                bestPos = frame.getBlockPos();
                bestLabel = "展示框书册";
            }
        }

        for (CatalogLoader.LoreIndexEntry entry : CatalogLoader.getLoreIndex()) {
            if (!entry.dimension.equals(dim)) continue;
            if ("FERVOR_STONE".equals(entry.type) && !cfg.trackFervorStones) continue;
            if ("CAT_MAP".equals(entry.type) && !cfg.trackCatMaps) continue;
            if (data.entries.containsKey(entry.id) || data.collectedSecrets.contains(entry.id)) continue;
            BlockPos pos = new BlockPos(entry.x, entry.y, entry.z);
            double distSq = pos.getSquaredDistance(pPos);
            if (distSq < bestDistSq) {
                bestDistSq = distSq;
                bestPos = pos;
                bestLabel = "FERVOR_STONE".equals(entry.type) ? "隐秘收集石" :
                        ("CAT_MAP".equals(entry.type) ? "彩蛋猫图" : "未收录书册");
            }
        }

        if (bestPos == null) {
            return new RadarHit(false, 0, 0, "");
        }
        return new RadarHit(true, Math.sqrt(bestDistSq), bestPos.getY() - pPos.getY(), bestLabel);
    }

    private static boolean inventoryHasUncollectedBook(Inventory inv, PlayerCodexData data) {
        for (int i = 0; i < inv.size(); i++) {
            if (isUncollectedBook(inv.getStack(i), data)) return true;
        }
        return false;
    }

    private static boolean isUncollectedBook(ItemStack stack, PlayerCodexData data) {
        if (!BookFingerprint.isLoreBook(stack)) return false;
        List<String> pages = BookFingerprint.extractPages(stack);
        String id = BookFingerprint.computeId(
                BookFingerprint.extractTitle(stack, pages),
                BookFingerprint.extractAuthor(stack),
                pages
        );
        return !data.entries.containsKey(id);
    }
}
