package com.betterdrehmal.feature.progression;

import com.betterdrehmal.config.CommonConfig;
import com.betterdrehmal.data.CatalogLoader;
import com.betterdrehmal.data.DeityCatalog;
import com.betterdrehmal.data.PlayerCodexData;
import com.betterdrehmal.data.PrivateCodexStorage;
import com.betterdrehmal.data.TowerCatalog;
import com.betterdrehmal.feature.lore.BookFingerprint;
import net.minecraft.advancement.Advancement;
import net.minecraft.command.DataCommandStorage;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtList;
import net.minecraft.registry.Registries;
import net.minecraft.scoreboard.Scoreboard;
import net.minecraft.scoreboard.ScoreboardObjective;
import net.minecraft.scoreboard.ScoreboardPlayerScore;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Identifier;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class ProgressionManager {
    private static final Map<UUID, Long> LAST_INVENTORY_SIGNATURE = new ConcurrentHashMap<>();

    public static void clearPlayerCache(UUID uuid) {
        if (uuid != null) LAST_INVENTORY_SIGNATURE.remove(uuid);
    }

    public static void clearAllCaches() {
        LAST_INVENTORY_SIGNATURE.clear();
    }

    /**
     * Ultra-lightweight O(1) exploration tracker safe for periodic server ticks.
     * Heavy scoreboard / command-storage / advancement scans run on-demand via
     * {@link #updateExplorationAndDiscoveries(ServerPlayerEntity, PlayerCodexData)}.
     */
    public static boolean updateLightweightExploration(ServerPlayerEntity player, PlayerCodexData data) {
        if (player == null || data == null) return false;
        String dim = player.getServerWorld().getRegistryKey().getValue().toString();
        if (!"minecraft:overworld".equals(dim)) return false;

        boolean dirty = false;
        int px = player.getBlockX();
        int pz = player.getBlockZ();
        int cellX = Math.floorDiv(px, 128);
        int cellZ = Math.floorDiv(pz, 128);
        if (data.exploredCells.add(cellX + "," + cellZ)) {
            dirty = true;
        }
        CatalogLoader.RegionDef region = CatalogLoader.resolveRegion(px, pz);
        if (region != null && data.visitedRegions.add(region.id)) {
            dirty = true;
        }
        if (dirty) {
            PrivateCodexStorage.markDirty(player.getUuid());
        }
        return dirty;
    }

    /**
     * Skips full inventory matching when the player's inventory signature has not changed.
     */
    public static int scanInventoryIfChanged(ServerPlayerEntity player, PlayerCodexData data,
                                             List<CatalogLoader.LoreIndexEntry> newlyUnlockedLore) {
        if (!CommonConfig.get().codex.enabled || player == null || data == null) return 0;
        Inventory inv = player.getInventory();
        long sig = computeInventorySignature(inv);
        Long prev = LAST_INVENTORY_SIGNATURE.put(player.getUuid(), sig);
        if (prev != null && prev == sig) {
            return 0;
        }
        return scanInventory(player, inv, data, newlyUnlockedLore);
    }

    private static long computeInventorySignature(Inventory inv) {
        long h = 1469598103934665603L;
        int sz = inv.size();
        for (int i = 0; i < sz; i++) {
            ItemStack st = inv.getStack(i);
            if (st.isEmpty()) continue;
            h = (h ^ i) * 1099511628211L;
            h = (h ^ System.identityHashCode(st.getItem())) * 1099511628211L;
            h = (h ^ st.getCount()) * 1099511628211L;
            NbtCompound nbt = st.getNbt();
            if (nbt != null) {
                h = (h ^ nbt.getSize()) * 1099511628211L;
                if (nbt.contains("CustomModelData")) {
                    h = (h ^ nbt.getInt("CustomModelData")) * 1099511628211L;
                }
                if (nbt.contains("map")) {
                    h = (h ^ nbt.getInt("map")) * 1099511628211L;
                }
                if (nbt.contains("title", NbtElement.STRING_TYPE)) {
                    h = (h ^ nbt.getString("title").hashCode()) * 1099511628211L;
                }
            }
        }
        return h;
    }

    public static boolean updateExplorationAndDiscoveries(ServerPlayerEntity player, PlayerCodexData data) {
        boolean dirty = false;
        int px = player.getBlockX();
        int py = player.getBlockY();
        int pz = player.getBlockZ();
        String dim = player.getServerWorld().getRegistryKey().getValue().toString();

        // 1. Track explored 128x128 cells & visited regions (Overworld only)
        if ("minecraft:overworld".equals(dim)) {
            int cellX = Math.floorDiv(px, 128);
            int cellZ = Math.floorDiv(pz, 128);
            if (data.exploredCells.add(cellX + "," + cellZ)) {
                dirty = true;
            }
            CatalogLoader.RegionDef region = CatalogLoader.resolveRegion(px, pz);
            if (region != null && data.visitedRegions.add(region.id)) {
                dirty = true;
            }
        }

        // 1b. Sync Drehmal tower activation count & per-tower unlock flags from scoreboard,
        //     command storage, and official Terminus milestone advancements.
        if (syncIndividualTowers(player, data)) {
            dirty = true;
        }
        int totalTowers = TowerCatalog.TOWERS.size();
        int detectedTowers = Math.max(detectActivatedTowers(player, totalTowers), data.unlockedTowers.size());
        int clamped = Math.max(0, Math.min(totalTowers, Math.max(data.towersActivated, detectedTowers)));
        if (clamped != data.towersActivated) {
            data.towersActivated = clamped;
            dirty = true;
        }

        // 1c. Unlock advancement-linked collectibles (e.g. 39 Fabled & Mythical weapons/armor)
        for (CatalogLoader.CollectibleDef c : CatalogLoader.getCollectibles()) {
            if (c.matchAdvancementId == null || c.matchAdvancementId.isBlank()) continue;
            if (data.collectedCollectibles.contains(c.id)) continue;
            if (hasVanillaAdvancement(player, c.matchAdvancementId)) {
                data.collectedCollectibles.add(c.id);
                data.collectedStaticIds.add(c.id);
                dirty = true;
            }
        }

        // 1d. Sync 11-deity devotion progress from Drehmal scoreboards / command storage
        if (syncDeityDevotion(player, data)) {
            dirty = true;
        }

        // 2. Track newly completed native discovery advancements (with 60s TTL timestamp)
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
                data.lastDiscoveryX = px;
                data.lastDiscoveryY = py;
                data.lastDiscoveryZ = pz;
                data.lastDiscoveryTimestampMs = System.currentTimeMillis();
                dirty = true;
            }
        }

        if (dirty) {
            PrivateCodexStorage.markDirty(player.getUuid());
        }
        return dirty;
    }

    public static int scanInventory(ServerPlayerEntity player, Inventory inv, PlayerCodexData data, List<CatalogLoader.LoreIndexEntry> newlyUnlockedLore) {
        if (!CommonConfig.get().codex.enabled) return 0;
        int newlyAdded = 0;
        String dim = player.getServerWorld().getRegistryKey().getValue().toString();
        int px = player.getBlockX();
        int py = player.getBlockY();
        int pz = player.getBlockZ();

        for (int i = 0; i < inv.size(); i++) {
            ItemStack stack = inv.getStack(i);
            if (stack.isEmpty()) continue;

            String itemId = Registries.ITEM.getId(stack.getItem()).toString();
            NbtCompound nbt = stack.getNbt();
            int cmd = (nbt != null && nbt.contains("CustomModelData")) ? nbt.getInt("CustomModelData") : 0;
            int mapId = (nbt != null && nbt.contains("map")) ? nbt.getInt("map") : 0;
            String rawDisplayName = "";
            if (nbt != null && nbt.contains("display", NbtElement.COMPOUND_TYPE)) {
                NbtCompound disp = nbt.getCompound("display");
                if (disp.contains("Name", NbtElement.STRING_TYPE)) {
                    rawDisplayName = disp.getString("Name");
                }
            }

            // Static collectibles: use O(1) itemId index instead of scanning all 515 entries per slot
            List<CatalogLoader.CollectibleDef> matchedAll = null;
            List<CatalogLoader.CollectibleDef> byItem = CatalogLoader.getCollectiblesByItemId(itemId);
            for (int k = 0, sz = byItem.size(); k < sz; k++) {
                CatalogLoader.CollectibleDef c = byItem.get(k);
                if (!matchesCollectibleItem(c, itemId, cmd, nbt, mapId, rawDisplayName)) continue;
                if (matchedAll == null) matchedAll = new ArrayList<>(4);
                matchedAll.add(c);
            }
            List<CatalogLoader.CollectibleDef> generic = CatalogLoader.getGenericCollectibles();
            for (int k = 0, sz = generic.size(); k < sz; k++) {
                CatalogLoader.CollectibleDef c = generic.get(k);
                if (!matchesCollectibleItem(c, itemId, cmd, nbt, mapId, rawDisplayName)) continue;
                if (matchedAll == null) matchedAll = new ArrayList<>(4);
                matchedAll.add(c);
            }
            if (matchedAll != null) {
                if (matchedAll.size() == 1) {
                    CatalogLoader.CollectibleDef unique = matchedAll.get(0);
                    if (data.collectedCollectibles.add(unique.id)) {
                        data.collectedStaticIds.add(unique.id);
                        newlyAdded++;
                    }
                } else {
                    CatalogLoader.CollectibleDef best = null;
                    long bestDistSq = Long.MAX_VALUE;
                    for (CatalogLoader.CollectibleDef c : matchedAll) {
                        if (data.collectedCollectibles.contains(c.id)) continue;
                        String cdim = c.dimension == null || c.dimension.isBlank() ? dim : c.dimension;
                        if (!cdim.equals(dim)) continue;
                        long dx = (long) px - c.x;
                        long dy = (long) py - c.y;
                        long dz = (long) pz - c.z;
                        long d = dx * dx + dy * dy + dz * dz;
                        if (d > 64L * 64L) continue;
                        if (d < bestDistSq) {
                            bestDistSq = d;
                            best = c;
                        }
                    }
                    if (best != null) {
                        data.collectedCollectibles.add(best.id);
                        data.collectedStaticIds.add(best.id);
                        newlyAdded++;
                    }
                }
            }

            // Static books: match by raw NBT content key and record only unlock state on server.
            // Unknown/player-written books are ignored.
            if (CommonConfig.get().codex.archiveSignedInventoryBooks && BookFingerprint.isAutoArchivableBook(stack)) {
                CatalogLoader.LoreIndexEntry staticBook = BookFingerprint.findStaticBook(stack);
                if (staticBook != null && !data.unlockedEntries.containsKey(staticBook.id)) {
                    data.unlockedEntries.put(staticBook.id, new PlayerCodexData.EntryState(System.currentTimeMillis()));
                    data.collectedStaticIds.add(staticBook.id);
                    if (newlyUnlockedLore != null) {
                        newlyUnlockedLore.add(staticBook);
                    }
                    newlyAdded++;
                }
            }
        }

        if (newlyAdded > 0) {
            PrivateCodexStorage.markDirty(player.getUuid());
        }
        return newlyAdded;
    }

    public static CatalogLoader.LoreIndexEntry archiveWorldBook(ServerPlayerEntity player, ItemStack stack) {
        if (!CommonConfig.get().codex.enabled || !CommonConfig.get().codex.archiveLecternsAndFrames) return null;
        if (!BookFingerprint.isWorldReadableBook(stack)) return null;

        CatalogLoader.LoreIndexEntry staticBook = BookFingerprint.findStaticBook(stack);
        if (staticBook == null) return null;

        PlayerCodexData data = PrivateCodexStorage.get(player.getUuid());
        if (!data.unlockedEntries.containsKey(staticBook.id)) {
            data.unlockedEntries.put(staticBook.id, new PlayerCodexData.EntryState(System.currentTimeMillis()));
            data.collectedStaticIds.add(staticBook.id);
            PrivateCodexStorage.markDirty(player.getUuid());
            return staticBook;
        }
        return null;
    }

    private static boolean matchesCollectibleItem(CatalogLoader.CollectibleDef c, String itemId, int cmd, NbtCompound nbt, int mapId, String rawDisplayName) {
        boolean hasItemRule = c.matchItemId != null && !c.matchItemId.isBlank();
        boolean hasCmdRule = c.matchCustomModelData > 0;
        boolean hasTagRule = c.matchNbtTag != null && !c.matchNbtTag.isBlank();
        boolean hasMapRule = c.matchMapId > 0;
        boolean hasNameRule = c.matchDisplayNameContains != null && !c.matchDisplayNameContains.isBlank();
        if (!hasItemRule && !hasCmdRule && !hasTagRule && !hasMapRule && !hasNameRule) return false;

        if (hasItemRule && !c.matchItemId.equals(itemId)) return false;
        if (hasCmdRule && c.matchCustomModelData != cmd) return false;
        if (hasTagRule && (nbt == null || !nbt.contains(c.matchNbtTag))) return false;
        if (hasMapRule && c.matchMapId != mapId) return false;
        if (hasNameRule && (rawDisplayName == null || !rawDisplayName.contains(c.matchDisplayNameContains))) return false;
        return true;
    }

    public static List<CatalogLoader.AdvancementNode> evaluateAdvancements(ServerPlayerEntity player, PlayerCodexData data) {
        List<CatalogLoader.AdvancementNode> newlyUnlocked = new ArrayList<>();
        for (CatalogLoader.AdvancementNode node : CatalogLoader.getAdvancements()) {
            if (data.unlockedAchievements.contains(node.id)) continue;
            if (isConditionMet(player, data, node)) {
                data.unlockedAchievements.add(node.id);
                newlyUnlocked.add(node);
            }
        }
        if (!newlyUnlocked.isEmpty()) {
            PrivateCodexStorage.markDirty(player.getUuid());
        }
        return newlyUnlocked;
    }

    private static final Set<String> COUNTER_OBJECTIVE_NAMES = Set.of(
            "towers", "tower_count", "towers_unlocked", "terminus_towers",
            "towers_activated", "towersactivated", "terminus_count", "towercount"
    );

    private static final List<String> GLOBAL_SCORE_HOLDERS = List.of(
            "#towers", "#total", "#count", "#unlocked", "#terminus",
            "$towers", "Global", "global", "avSYS", "Terminus", "terminus", "towers", "total", "count"
    );

    public static int detectActivatedTowers(ServerPlayerEntity player, int totalTowers) {
        int best = 0;
        Scoreboard sb = player.getScoreboard();
        CommonConfig.CodexSettings cfg = CommonConfig.get().codex;

        // Tier 1: Explicit config override if admin specified a scoreboard objective
        if (cfg.towerScoreboardObjective != null
                && !cfg.towerScoreboardObjective.isBlank()
                && !"auto".equalsIgnoreCase(cfg.towerScoreboardObjective.trim())) {
            ScoreboardObjective customObj = sb.getNullableObjective(cfg.towerScoreboardObjective.trim());
            if (customObj != null) {
                int v = readTowerScoreFromObjective(sb, customObj, player.getEntityName(), cfg.towerScoreboardHolder, totalTowers);
                if (v > best) best = v;
            }
        }

        // Tier 2: Auto-detect Drehmal scoreboard objectives (exact counter names + fuzzy tower/terminus objectives)
        for (ScoreboardObjective obj : sb.getObjectives()) {
            String nameLower = obj.getName().toLowerCase(Locale.ROOT);
            if (COUNTER_OBJECTIVE_NAMES.contains(nameLower)) {
                int v = readTowerScoreFromObjective(sb, obj, player.getEntityName(), "auto", totalTowers);
                if (v > best) best = v;
            } else if ((nameLower.contains("tower") || nameLower.contains("terminus"))
                    && !nameLower.contains("timer") && !nameLower.contains("cooldown")
                    && !nameLower.contains("tp") && !nameLower.contains("teleport")) {
                int v = readTowerScoreFromObjective(sb, obj, player.getEntityName(), "auto", totalTowers);
                if (v > best) best = v;
            }
        }

        // Tier 3: Auto-detect Drehmal command storage (terminus:* / drehmal:*)
        MinecraftServer server = player.getServer();
        if (server != null) {
            DataCommandStorage storage = server.getDataCommandStorage();
            List<Identifier> storageIds = storage.getIds().toList();
            for (Identifier sid : storageIds) {
                String ns = sid.getNamespace().toLowerCase(Locale.ROOT);
                String path = sid.getPath().toLowerCase(Locale.ROOT);
                if (!ns.contains("terminus") && !ns.contains("drehmal") && !path.contains("tower") && !path.contains("terminus")) {
                    continue;
                }
                NbtCompound root = storage.get(sid);
                int v = extractTowerCountFromNbt(root, totalTowers);
                if (v > best) best = v;
            }
        }

        // Tier 4: Official Drehmal Terminus milestone advancements as guaranteed floor fallback
        int milestoneFloor = detectMilestoneTowerFloor(player, totalTowers);
        if (milestoneFloor > best) best = milestoneFloor;

        return Math.max(0, Math.min(totalTowers, best));
    }

    private static int readTowerScoreFromObjective(Scoreboard sb, ScoreboardObjective obj, String playerName, String holderOverride, int totalTowers) {
        if (holderOverride != null && !holderOverride.isBlank() && !"auto".equalsIgnoreCase(holderOverride.trim())) {
            String h = holderOverride.trim();
            if (sb.playerHasObjective(h, obj)) {
                int s = sb.getPlayerScore(h, obj).getScore();
                if (s >= 0 && s <= totalTowers) return s;
            }
            return 0;
        }

        // 1) Check real player holder first
        int best = 0;
        if (sb.playerHasObjective(playerName, obj)) {
            int s = sb.getPlayerScore(playerName, obj).getScore();
            if (s > 0 && s <= totalTowers) best = Math.max(best, s);
        }

        // 2) Check common fake-player / global holders used by Drehmal datapacks
        for (String holder : GLOBAL_SCORE_HOLDERS) {
            if (sb.playerHasObjective(holder, obj)) {
                int s = sb.getPlayerScore(holder, obj).getScore();
                if (s > 0 && s <= totalTowers) best = Math.max(best, s);
            }
        }

        // 3) Inspect all scores in this objective: supports both counter-style and per-tower 0/1 flag-style objectives
        Collection<ScoreboardPlayerScore> allScores = sb.getAllPlayerScores(obj);
        if (!allScores.isEmpty()) {
            int maxValid = 0;
            int onesCount = 0;
            int maxAny = 0;
            for (ScoreboardPlayerScore sps : allScores) {
                int s = sps.getScore();
                if (s > maxAny) maxAny = s;
                if (s == 1) onesCount++;
                if (s > 0 && s <= totalTowers) {
                    maxValid = Math.max(maxValid, s);
                }
            }
            if (maxAny == 1 && onesCount > 1 && onesCount <= totalTowers) {
                best = Math.max(best, onesCount);
            } else {
                best = Math.max(best, maxValid);
            }
        }
        return best;
    }

    private static int extractTowerCountFromNbt(NbtCompound nbt, int totalTowers) {
        if (nbt == null || nbt.isEmpty()) return 0;
        int best = 0;
        for (String key : nbt.getKeys()) {
            String kl = key.toLowerCase(Locale.ROOT);
            NbtElement el = nbt.get(key);
            if (el == null) continue;
            if ((kl.contains("tower") || kl.equals("count") || kl.equals("unlocked") || kl.equals("unlocked_count"))) {
                byte type = el.getType();
                if (type == NbtElement.INT_TYPE || type == NbtElement.SHORT_TYPE || type == NbtElement.BYTE_TYPE) {
                    int v = nbt.getInt(key);
                    if (v > 0 && v <= totalTowers) best = Math.max(best, v);
                } else if (type == NbtElement.LIST_TYPE) {
                    NbtList list = (NbtList) el;
                    if (!list.isEmpty() && list.size() <= totalTowers) {
                        best = Math.max(best, list.size());
                    }
                } else if (type == NbtElement.COMPOUND_TYPE) {
                    NbtCompound sub = (NbtCompound) el;
                    int trueFlags = 0;
                    for (String sk : sub.getKeys()) {
                        NbtElement sel = sub.get(sk);
                        if (sel != null && (sel.getType() == NbtElement.BYTE_TYPE || sel.getType() == NbtElement.INT_TYPE) && sub.getInt(sk) >= 1) {
                            trueFlags++;
                        }
                    }
                    if (trueFlags > 0 && trueFlags <= totalTowers) {
                        best = Math.max(best, trueFlags);
                    }
                }
            }
        }
        return best;
    }

    private static int detectMilestoneTowerFloor(ServerPlayerEntity player, int totalTowers) {
        if (hasVanillaAdvancement(player, "advancements:primordial/full_terminus")) return totalTowers;
        if (hasVanillaAdvancement(player, "advancements:primordial/75p")) return (int) Math.ceil(totalTowers * 0.75);
        if (hasVanillaAdvancement(player, "advancements:primordial/b1_50p")) return (int) Math.ceil(totalTowers * 0.50);
        if (hasVanillaAdvancement(player, "advancements:primordial/a8_25p")) return (int) Math.ceil(totalTowers * 0.25);
        if (hasVanillaAdvancement(player, "advancements:primordial/terminus")) return 1;
        return 0;
    }

    private static boolean syncIndividualTowers(ServerPlayerEntity player, PlayerCodexData data) {
        if (data.unlockedTowers == null) data.unlockedTowers = new LinkedHashSet<>();
        if (data.unlockedTowers.size() >= TowerCatalog.TOWERS.size()) {
            return false;
        }
        boolean changed = false;
        Scoreboard sb = player.getScoreboard();

        // Check scoreboard objectives/holders for individual tower flags
        for (ScoreboardObjective obj : sb.getObjectives()) {
            String objName = obj.getName().toLowerCase(Locale.ROOT);
            boolean towerScopedObj = objName.contains("tower") || objName.contains("terminus");
            for (TowerCatalog.TowerDef t : TowerCatalog.TOWERS) {
                if (data.unlockedTowers.contains(t.id())) continue;
                boolean objMatchesTower = matchesAnyKey(objName, t.matchKeys());
                if (!towerScopedObj && !objMatchesTower) continue;
                for (ScoreboardPlayerScore sps : sb.getAllPlayerScores(obj)) {
                    if (sps.getScore() < 1) continue;
                    String holder = sps.getPlayerName().toLowerCase(Locale.ROOT);
                    if (objMatchesTower || matchesAnyKey(holder, t.matchKeys())) {
                        data.unlockedTowers.add(t.id());
                        changed = true;
                        break;
                    }
                }
            }
        }

        if (data.unlockedTowers.size() >= TowerCatalog.TOWERS.size()) {
            return changed;
        }

        // Check tower/terminus command storage directly via NBT keys (NEVER call root.toString())
        MinecraftServer server = player.getServer();
        if (server != null) {
            DataCommandStorage storage = server.getDataCommandStorage();
            for (Identifier sid : storage.getIds().toList()) {
                String ns = sid.getNamespace().toLowerCase(Locale.ROOT);
                String path = sid.getPath().toLowerCase(Locale.ROOT);
                boolean directTowerStorage = ns.contains("terminus") || path.contains("tower") || path.contains("terminus");
                boolean drehmalStorage = ns.contains("drehmal");
                if (!directTowerStorage && !drehmalStorage) continue;

                NbtCompound root = storage.get(sid);
                if (root == null || root.isEmpty()) continue;

                if (directTowerStorage) {
                    if (scanNbtForTowerFlags(root, 0, data)) {
                        changed = true;
                    }
                } else {
                    // For broad drehmal:* storages, only inspect top-level keys related to towers/terminus
                    for (String key : root.getKeys()) {
                        String kl = key.toLowerCase(Locale.ROOT);
                        if (!kl.contains("tower") && !kl.contains("terminus")) continue;
                        NbtElement el = root.get(key);
                        if (el instanceof NbtCompound sub && scanNbtForTowerFlags(sub, 1, data)) {
                            changed = true;
                        }
                    }
                }
                if (data.unlockedTowers.size() >= TowerCatalog.TOWERS.size()) break;
            }
        }
        return changed;
    }

    private static boolean scanNbtForTowerFlags(NbtCompound compound, int depth, PlayerCodexData data) {
        if (compound == null || compound.isEmpty() || depth > 3) return false;
        boolean changed = false;
        for (String key : compound.getKeys()) {
            NbtElement el = compound.get(key);
            if (el == null) continue;
            byte type = el.getType();
            if (type == NbtElement.BYTE_TYPE || type == NbtElement.SHORT_TYPE || type == NbtElement.INT_TYPE) {
                if (compound.getInt(key) >= 1) {
                    String kl = key.toLowerCase(Locale.ROOT);
                    for (TowerCatalog.TowerDef t : TowerCatalog.TOWERS) {
                        if (data.unlockedTowers.contains(t.id())) continue;
                        if (matchesAnyKey(kl, t.matchKeys())) {
                            data.unlockedTowers.add(t.id());
                            changed = true;
                        }
                    }
                }
            } else if (type == NbtElement.COMPOUND_TYPE && depth < 3) {
                if (scanNbtForTowerFlags((NbtCompound) el, depth + 1, data)) {
                    changed = true;
                }
            }
        }
        return changed;
    }

    private static boolean matchesAnyKey(String text, String[] keys) {
        if (text == null || keys == null) return false;
        for (String k : keys) {
            if (text.contains(k)) return true;
        }
        return false;
    }

    private static boolean syncDeityDevotion(ServerPlayerEntity player, PlayerCodexData data) {
        if (data.deityDevotion == null) data.deityDevotion = new LinkedHashMap<>();
        boolean changed = false;
        Scoreboard sb = player.getScoreboard();
        String playerName = player.getEntityName();

        for (DeityCatalog.DeityDef deity : DeityCatalog.DEITIES) {
            int cur = data.deityDevotion.getOrDefault(deity.id(), 0);
            int detected = detectDeityLevel(sb, player, playerName, deity);
            int next = Math.max(cur, Math.min(deity.maxLevel(), detected));
            if (next != cur) {
                data.deityDevotion.put(deity.id(), next);
                changed = true;
            }
        }
        return changed;
    }

    private static int detectDeityLevel(Scoreboard sb, ServerPlayerEntity player, String playerName, DeityCatalog.DeityDef deity) {
        int best = 0;
        String did = deity.id().toLowerCase(Locale.ROOT);
        for (ScoreboardObjective obj : sb.getObjectives()) {
            String n = obj.getName().toLowerCase(Locale.ROOT);
            boolean matchesDeityObj = n.contains(did) && (n.contains("devot") || n.contains("faith") || n.contains("shrine") || n.contains("xp") || n.contains("lvl") || n.contains("rank") || n.equals(did));
            boolean isSharedDevotionObj = n.contains("devot") || n.contains("faith");
            if (!matchesDeityObj && !isSharedDevotionObj) continue;

            if (matchesDeityObj) {
                if (sb.playerHasObjective(playerName, obj)) {
                    best = Math.max(best, normalizeDevotionScore(sb.getPlayerScore(playerName, obj).getScore(), deity.maxLevel()));
                }
                for (ScoreboardPlayerScore sps : sb.getAllPlayerScores(obj)) {
                    String holder = sps.getPlayerName().toLowerCase(Locale.ROOT);
                    if (holder.contains(did) || holder.startsWith("#") || holder.equals("global")) {
                        best = Math.max(best, normalizeDevotionScore(sps.getScore(), deity.maxLevel()));
                    }
                }
            } else {
                for (ScoreboardPlayerScore sps : sb.getAllPlayerScores(obj)) {
                    String holder = sps.getPlayerName().toLowerCase(Locale.ROOT);
                    if (holder.contains(did)) {
                        best = Math.max(best, normalizeDevotionScore(sps.getScore(), deity.maxLevel()));
                    }
                }
            }
        }
        return best;
    }

    private static int normalizeDevotionScore(int raw, int maxLevel) {
        if (raw <= 0) return 0;
        if (raw <= maxLevel) return raw;
        // Drehmal grants 1 rank per 100 devotion XP
        if (raw <= maxLevel * 150) {
            return Math.min(maxLevel, raw / 100);
        }
        return 0;
    }

    private static boolean hasVanillaAdvancement(ServerPlayerEntity player, String advIdStr) {
        if (player.getServer() == null) return false;
        Identifier id = Identifier.tryParse(advIdStr);
        if (id == null) return false;
        Advancement adv = player.getServer().getAdvancementLoader().get(id);
        return adv != null && player.getAdvancementTracker().getProgress(adv).isDone();
    }

    public static String describeTowerDiagnostics(ServerPlayerEntity player, PlayerCodexData data) {
        int totalTowers = CatalogLoader.getTotalTowers();
        int detected = detectActivatedTowers(player, totalTowers);
        Scoreboard sb = player.getScoreboard();
        List<String> matchedObjs = new ArrayList<>();
        for (ScoreboardObjective obj : sb.getObjectives()) {
            String n = obj.getName().toLowerCase(Locale.ROOT);
            if (n.contains("tower") || n.contains("terminus")) {
                matchedObjs.add(obj.getName() + "(" + sb.getAllPlayerScores(obj).size() + ")");
            }
        }
        List<String> matchedStorages = new ArrayList<>();
        if (player.getServer() != null) {
            for (Identifier sid : player.getServer().getDataCommandStorage().getIds().toList()) {
                String s = sid.toString().toLowerCase(Locale.ROOT);
                if (s.contains("terminus") || s.contains("tower") || s.contains("drehmal")) {
                    matchedStorages.add(sid.toString());
                }
            }
        }
        return "记录值: " + data.towersActivated + "/" + totalTowers
                + " | 自动检测: " + detected
                + " | 里程碑保底: " + detectMilestoneTowerFloor(player, totalTowers)
                + " | 计分板: " + (matchedObjs.isEmpty() ? "无" : String.join(", ", matchedObjs))
                + " | Storage: " + (matchedStorages.isEmpty() ? "无" : String.join(", ", matchedStorages));
    }

    private static boolean isConditionMet(ServerPlayerEntity player, PlayerCodexData data, CatalogLoader.AdvancementNode node) {
        if (node.triggerType == null) return false;
        return switch (node.triggerType) {
            case "codex_opened" -> data.codexOpened;
            case "books_count" -> data.countBooks() >= node.targetValue;
            case "holo_count" -> data.countHolotexts() >= node.targetValue;
            case "explore_percent" -> data.getExplorationPercent() >= node.targetValue;
            case "collectibles_count", "secrets_count" -> data.collectedCollectibles.size() >= node.targetValue;
            case "towers_count" -> data.towersActivated >= node.targetValue;
            case "vanilla_advancement" -> {
                if (node.vanillaAdvancementId == null || node.vanillaAdvancementId.isBlank()) yield false;
                Identifier id = Identifier.tryParse(node.vanillaAdvancementId);
                if (id == null) yield false;
                Advancement adv = player.getServer().getAdvancementLoader().get(id);
                yield adv != null && player.getAdvancementTracker().getProgress(adv).isDone();
            }
            default -> false;
        };
    }
}
