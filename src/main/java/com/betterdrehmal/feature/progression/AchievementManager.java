package com.betterdrehmal.feature.progression;

import com.betterdrehmal.config.CommonConfig;
import com.betterdrehmal.data.CatalogLoader;
import com.betterdrehmal.data.PlayerCodexData;
import com.betterdrehmal.feature.lore.BookFingerprint;
import com.betterdrehmal.network.ModPackets;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.advancement.Advancement;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.registry.Registries;
import net.minecraft.scoreboard.Scoreboard;
import net.minecraft.scoreboard.ScoreboardObjective;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class AchievementManager {

    public static void updatePlayerProgressFromWorld(ServerPlayerEntity player, PlayerCodexData data) {
        int cellX = Math.floorDiv(player.getBlockX(), 128);
        int cellZ = Math.floorDiv(player.getBlockZ(), 128);
        data.exploredCells.add(cellX + "," + cellZ);
        CatalogLoader.RegionDef region = CatalogLoader.resolveRegion(player.getBlockX(), player.getBlockZ());
        if (region != null) {
            data.visitedRegions.add(region.id);
        }

        String objName = CommonConfig.get().progression.towerScoreboardObjective;
        Scoreboard sb = player.getScoreboard();
        ScoreboardObjective obj = sb.getNullableObjective(objName);
        if (obj != null && sb.playerHasObjective(player.getEntityName(), obj)) {
            int score = sb.getPlayerScore(player.getEntityName(), obj).getScore();
            if (score > data.towersActivated) {
                data.towersActivated = score;
            }
        }

        trackRecentDiscovery(player, data);
        scanInventory(player, player.getInventory(), "背包", data);
    }


    private static void trackRecentDiscovery(ServerPlayerEntity player, PlayerCodexData data) {
        if (player.getServer() == null) return;
        String dim = player.getServerWorld().getRegistryKey().getValue().toString();
        for (Map.Entry<String, String> entry : CatalogLoader.getDiscoveryPlaceNames().entrySet()) {
            String advKey = entry.getKey();
            if (data.seenDiscoveryIds.contains(advKey)) continue;
            Identifier advId = Identifier.tryParse(advKey);
            if (advId == null) continue;
            Advancement adv = player.getServer().getAdvancementLoader().get(advId);
            if (adv != null && player.getAdvancementTracker().getProgress(adv).isDone()) {
                data.seenDiscoveryIds.add(advKey);
                data.lastDiscoveryPlace = entry.getValue();
                data.lastDiscoveryDim = dim;
                data.lastDiscoveryX = player.getBlockX();
                data.lastDiscoveryY = player.getBlockY();
                data.lastDiscoveryZ = player.getBlockZ();
            }
        }
    }

    public static int scanInventory(ServerPlayerEntity player, Inventory inv, String carrier, PlayerCodexData data) {
        int newlyAdded = 0;
        String dim = player.getServerWorld().getRegistryKey().getValue().toString();
        for (int i = 0; i < inv.size(); i++) {
            ItemStack stack = inv.getStack(i);
            if (stack.isEmpty()) continue;

            NbtCompound nbt = stack.getNbt();
            if (nbt != null && nbt.contains("CustomModelData")) {
                int cmd = nbt.getInt("CustomModelData");
                String itemId = Registries.ITEM.getId(stack.getItem()).toString();
                if (CatalogLoader.isKnownCustomItem(itemId, cmd)) {
                    if (data.collectedCustomItems.add(itemId + "#" + cmd)) {
                        newlyAdded++;
                    }
                }
            }

            if (BookFingerprint.isLoreBook(stack)) {
                PlayerCodexData.ArchivedEntry entry = BookFingerprint.buildEntry(
                        data, stack, carrier, dim, player.getBlockX(), player.getBlockY(), player.getBlockZ()
                );
                if (!data.entries.containsKey(entry.id)) {
                    data.entries.put(entry.id, entry);
                    newlyAdded++;
                }
            }
        }
        return newlyAdded;
    }

    public static List<CatalogLoader.AdvancementDef> evaluateAndNotify(ServerPlayerEntity player, PlayerCodexData data) {
        List<CatalogLoader.AdvancementDef> unlockedNow = new ArrayList<>();
        for (CatalogLoader.AdvancementDef def : CatalogLoader.getAdvancements()) {
            if (data.unlockedAchievements.contains(def.id)) continue;
            if (isConditionMet(player, data, def)) {
                data.unlockedAchievements.add(def.id);
                unlockedNow.add(def);
                sendUnlockToast(player, def);
                if (CommonConfig.get().progression.broadcastAchievementsInChat && player.getServer() != null) {
                    player.getServer().getPlayerManager().broadcast(
                            Text.literal("[" + player.getName().getString() + "] 达成了德雷马尔成就：")
                                    .formatted(Formatting.GRAY)
                                    .append(Text.literal("[" + def.title + "]").formatted(Formatting.GOLD)),
                            false
                    );
                }
            }
        }
        return unlockedNow;
    }

    private static boolean isConditionMet(ServerPlayerEntity player, PlayerCodexData data, CatalogLoader.AdvancementDef def) {
        switch (def.triggerType) {
            case "codex_opened": return data.codexOpened;
            case "towers": return data.towersActivated >= def.targetValue;
            case "explore_percent": return data.getExplorationPercent() >= def.targetValue;
            case "books_count": return data.countBooks() >= def.targetValue;
            case "holo_count": return data.countHolotexts() >= def.targetValue;
            case "custom_items_count": return data.collectedCustomItems.size() >= def.targetValue;
            case "secrets_count": return data.collectedSecrets.size() >= def.targetValue;
            case "reroll_locks": return data.rerollLocks >= def.targetValue;
            case "reroll_auto_buys": return data.rerollAutoBuys >= def.targetValue;
            case "vanilla_advancement":
                if (def.vanillaAdvancementId == null || def.vanillaAdvancementId.isEmpty() || player.getServer() == null) {
                    return false;
                }
                Identifier advId = Identifier.tryParse(def.vanillaAdvancementId);
                if (advId == null) return false;
                Advancement adv = player.getServer().getAdvancementLoader().get(advId);
                return adv != null && player.getAdvancementTracker().getProgress(adv).isDone();
            default:
                return false;
        }
    }

    private static void sendUnlockToast(ServerPlayerEntity player, CatalogLoader.AdvancementDef def) {
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeString(def.title);
        buf.writeString(def.frame);
        buf.writeString(def.icon);
        ServerPlayNetworking.send(player, ModPackets.S2C_UNLOCK_TOAST, buf);
    }
}
