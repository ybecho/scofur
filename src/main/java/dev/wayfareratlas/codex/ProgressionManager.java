package dev.wayfareratlas.codex;

import dev.wayfareratlas.config.WayfarerServerConfig;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.advancements.Advancement;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.CommandStorage;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.Score;
import net.minecraft.world.scores.Scoreboard;

/**
 * Map-agnostic server-side progression tracker for exploration cells, waypoints/towers,
 * collectibles, books, deity devotion, discovery places, and star-map advancements.
 * Driven 100% by {@link CatalogLoader} external JSON catalogs.
 */
public final class ProgressionManager {
    private static final Map<UUID, Long> LAST_INVENTORY_SIGNATURE = new ConcurrentHashMap<>();

    private static final Set<String> COUNTER_OBJECTIVE_NAMES = Set.of(
        "towers", "tower_count", "towers_unlocked", "terminus_towers",
        "towers_activated", "towersactivated", "terminus_count", "towercount",
        "waypoints", "waypoints_unlocked", "shrines_unlocked"
    );

    private static final List<String> GLOBAL_SCORE_HOLDERS = List.of(
        "#towers", "#total", "#count", "#unlocked", "#terminus",
        "$towers", "Global", "global", "avSYS", "Terminus", "terminus", "towers", "total", "count", "count_all"
    );

    private ProgressionManager() {}

    public static void clearPlayerCache(UUID uuid) {
        if (uuid != null) LAST_INVENTORY_SIGNATURE.remove(uuid);
    }

    public static void clearAllCaches() {
        LAST_INVENTORY_SIGNATURE.clear();
    }

    public static boolean updateLightweightExploration(ServerPlayer player, PlayerCodexData data) {
        if (player == null || data == null) return false;
        String dim = player.serverLevel().dimension().location().toString();
        if (!"minecraft:overworld".equals(dim)) return false;

        boolean dirty = false;
        int px = player.getBlockX();
        int pz = player.getBlockZ();
        int cellX = Math.floorDiv(px, 128);
        int cellZ = Math.floorDiv(pz, 128);
        if (data.exploredCells.add(cellX + "," + cellZ)) dirty = true;

        CatalogLoader.RegionDef region = CatalogLoader.resolveRegion(px, pz);
        if (region != null && data.visitedRegions.add(region.id)) dirty = true;

        if (dirty) PrivateCodexStorage.markDirty(player.getUUID());
        return dirty;
    }

    public static int scanInventoryIfChanged(ServerPlayer player, PlayerCodexData data, List<CatalogLoader.LoreIndexEntry> newlyUnlockedLore) {
        if (!WayfarerServerConfig.get().codex.enabled || player == null || data == null) return 0;
        Container inv = player.getInventory();
        long sig = computeInventorySignature(inv);
        Long prev = LAST_INVENTORY_SIGNATURE.put(player.getUUID(), sig);
        if (prev != null && prev == sig) return 0;
        return scanInventory(player, inv, data, newlyUnlockedLore);
    }

    private static long computeInventorySignature(Container inv) {
        long h = 1469598103934665603L;
        int sz = inv.getContainerSize();
        for (int i = 0; i < sz; i++) {
            ItemStack st = inv.getItem(i);
            if (st.isEmpty()) continue;
            h = (h ^ i) * 1099511628211L;
            h = (h ^ System.identityHashCode(st.getItem())) * 1099511628211L;
            h = (h ^ st.getCount()) * 1099511628211L;
            CompoundTag nbt = st.getTag();
            if (nbt != null) {
                h = (h ^ nbt.size()) * 1099511628211L;
                if (nbt.contains("CustomModelData")) h = (h ^ nbt.getInt("CustomModelData")) * 1099511628211L;
                if (nbt.contains("map")) h = (h ^ nbt.getInt("map")) * 1099511628211L;
                if (nbt.contains("title", Tag.TAG_STRING)) h = (h ^ nbt.getString("title").hashCode()) * 1099511628211L;
            }
        }
        return h;
    }

    public static boolean updateExplorationAndDiscoveries(ServerPlayer player, PlayerCodexData data) {
        boolean dirty = false;
        int px = player.getBlockX();
        int py = player.getBlockY();
        int pz = player.getBlockZ();
        String dim = player.serverLevel().dimension().location().toString();

        if ("minecraft:overworld".equals(dim)) {
            int cellX = Math.floorDiv(px, 128);
            int cellZ = Math.floorDiv(pz, 128);
            if (data.exploredCells.add(cellX + "," + cellZ)) dirty = true;
            CatalogLoader.RegionDef region = CatalogLoader.resolveRegion(px, pz);
            if (region != null && data.visitedRegions.add(region.id)) dirty = true;
        }

        if (syncIndividualWaypoints(player, data)) dirty = true;
        int totalWaypoints = CatalogLoader.getTotalWaypoints();
        int detected = Math.max(detectActivatedWaypoints(player, totalWaypoints), data.unlockedTowers.size());
        int clamped = Math.max(0, Math.min(totalWaypoints, Math.max(data.towersActivated, detected)));
        if (clamped != data.towersActivated) {
            data.towersActivated = clamped;
            dirty = true;
        }

        for (CatalogLoader.CollectibleDef c : CatalogLoader.getCollectibles()) {
            if (c.matchAdvancementId == null || c.matchAdvancementId.isBlank()) continue;
            if (data.collectedCollectibles.contains(c.id)) continue;
            if (hasVanillaAdvancement(player, c.matchAdvancementId)) {
                data.collectedCollectibles.add(c.id);
                data.collectedStaticIds.add(c.id);
                dirty = true;
            }
        }

        if (syncDeityDevotion(player, data)) dirty = true;

        MinecraftServer server = player.getServer();
        if (server != null) {
            for (Map.Entry<String, String> entry : CatalogLoader.getDiscoveryPlaceNames().entrySet()) {
                String advKey = entry.getKey();
                if (data.seenDiscoveryIds.contains(advKey)) continue;
                if (hasVanillaAdvancement(player, advKey)) {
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
        }

        if (dirty) PrivateCodexStorage.markDirty(player.getUUID());
        return dirty;
    }

    public static int scanInventory(ServerPlayer player, Container inv, PlayerCodexData data, List<CatalogLoader.LoreIndexEntry> newlyUnlockedLore) {
        if (!WayfarerServerConfig.get().codex.enabled) return 0;
        int newlyAdded = 0;
        String dim = player.serverLevel().dimension().location().toString();
        int px = player.getBlockX(), py = player.getBlockY(), pz = player.getBlockZ();

        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack stack = inv.getItem(i);
            if (stack.isEmpty()) continue;

            String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            CompoundTag nbt = stack.getTag();
            int cmd = (nbt != null && nbt.contains("CustomModelData")) ? nbt.getInt("CustomModelData") : 0;
            int mapId = (nbt != null && nbt.contains("map")) ? nbt.getInt("map") : 0;
            String rawDisplayName = "";
            if (nbt != null && nbt.contains("display", Tag.TAG_COMPOUND)) {
                CompoundTag disp = nbt.getCompound("display");
                if (disp.contains("Name", Tag.TAG_STRING)) rawDisplayName = disp.getString("Name");
            }

            List<CatalogLoader.CollectibleDef> matchedAll = null;
            for (CatalogLoader.CollectibleDef c : CatalogLoader.getCollectiblesByItemId(itemId)) {
                if (!matchesCollectibleItem(c, itemId, cmd, nbt, mapId, rawDisplayName)) continue;
                if (matchedAll == null) matchedAll = new ArrayList<>(4);
                matchedAll.add(c);
            }
            for (CatalogLoader.CollectibleDef c : CatalogLoader.getGenericCollectibles()) {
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
                        String cdim = (c.dimension == null || c.dimension.isBlank()) ? dim : c.dimension;
                        if (!cdim.equals(dim)) continue;
                        long dx = (long) px - c.x, dy = (long) py - c.y, dz = (long) pz - c.z;
                        long d = dx * dx + dy * dy + dz * dz;
                        if (d <= 64L * 64L && d < bestDistSq) {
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

            if (WayfarerServerConfig.get().codex.archiveSignedInventoryBooks && BookFingerprint.isAutoArchivableBook(stack)) {
                CatalogLoader.LoreIndexEntry staticBook = BookFingerprint.findStaticBook(stack);
                if (staticBook != null && !data.unlockedEntries.containsKey(staticBook.id)) {
                    data.unlockedEntries.put(staticBook.id, new PlayerCodexData.EntryState(System.currentTimeMillis()));
                    data.collectedStaticIds.add(staticBook.id);
                    if (newlyUnlockedLore != null) newlyUnlockedLore.add(staticBook);
                    newlyAdded++;
                }
            }
        }
        if (newlyAdded > 0) PrivateCodexStorage.markDirty(player.getUUID());
        return newlyAdded;
    }

    public static CatalogLoader.LoreIndexEntry archiveWorldBook(ServerPlayer player, ItemStack stack) {
        if (!WayfarerServerConfig.get().codex.enabled || !WayfarerServerConfig.get().codex.archiveLecternsAndFrames) return null;
        if (!BookFingerprint.isWorldReadableBook(stack)) return null;
        CatalogLoader.LoreIndexEntry staticBook = BookFingerprint.findStaticBook(stack);
        if (staticBook == null) return null;

        PlayerCodexData data = PrivateCodexStorage.get(player.getUUID());
        if (!data.unlockedEntries.containsKey(staticBook.id)) {
            data.unlockedEntries.put(staticBook.id, new PlayerCodexData.EntryState(System.currentTimeMillis()));
            data.collectedStaticIds.add(staticBook.id);
            PrivateCodexStorage.markDirty(player.getUUID());
            return staticBook;
        }
        return null;
    }

    private static boolean matchesCollectibleItem(CatalogLoader.CollectibleDef c, String itemId, int cmd, CompoundTag nbt, int mapId, String rawDisplayName) {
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

    public static List<CatalogLoader.AdvancementNode> evaluateAdvancements(ServerPlayer player, PlayerCodexData data) {
        List<CatalogLoader.AdvancementNode> newlyUnlocked = new ArrayList<>();
        for (CatalogLoader.AdvancementNode node : CatalogLoader.getAdvancements()) {
            if (data.unlockedAchievements.contains(node.id)) continue;
            if (isConditionMet(player, data, node)) {
                data.unlockedAchievements.add(node.id);
                newlyUnlocked.add(node);
            }
        }
        if (!newlyUnlocked.isEmpty()) PrivateCodexStorage.markDirty(player.getUUID());
        return newlyUnlocked;
    }

    public static int detectActivatedWaypoints(ServerPlayer player, int totalWaypoints) {
        int best = 0;
        Scoreboard sb = player.getScoreboard();
        WayfarerServerConfig.CodexSettings cfg = WayfarerServerConfig.get().codex;

        if (cfg.waypointScoreboardObjective != null
            && !cfg.waypointScoreboardObjective.isBlank()
            && !"auto".equalsIgnoreCase(cfg.waypointScoreboardObjective.trim())) {
            Objective customObj = sb.getObjective(cfg.waypointScoreboardObjective.trim());
            if (customObj != null) {
                best = Math.max(best, readWaypointScore(sb, customObj, player.getScoreboardName(), cfg.waypointScoreboardHolder, totalWaypoints));
            }
        }

        for (Objective obj : sb.getObjectives()) {
            String nameLower = obj.getName().toLowerCase(Locale.ROOT);
            if (COUNTER_OBJECTIVE_NAMES.contains(nameLower)
                || ((nameLower.contains("tower") || nameLower.contains("terminus") || nameLower.contains("waypoint"))
                    && !nameLower.contains("timer") && !nameLower.contains("cooldown")
                    && !nameLower.contains("tp") && !nameLower.contains("teleport"))) {
                best = Math.max(best, readWaypointScore(sb, obj, player.getScoreboardName(), "auto", totalWaypoints));
            }
        }

        MinecraftServer server = player.getServer();
        if (server != null) {
            CommandStorage storage = server.getCommandStorage();
            List<String> namespaces = CatalogLoader.getWaypointStorageNamespaces();
            for (ResourceLocation sid : storage.keys().toList()) {
                String ns = sid.getNamespace().toLowerCase(Locale.ROOT);
                String path = sid.getPath().toLowerCase(Locale.ROOT);
                boolean matchedNs = false;
                for (String allowed : namespaces) {
                    if (ns.contains(allowed.toLowerCase(Locale.ROOT))) { matchedNs = true; break; }
                }
                if (!matchedNs && !path.contains("tower") && !path.contains("terminus") && !path.contains("waypoint")) continue;
                best = Math.max(best, extractCountFromNbt(storage.get(sid), totalWaypoints));
            }
        }

        best = Math.max(best, detectMilestoneFloor(player, totalWaypoints));
        return Math.max(0, Math.min(totalWaypoints, best));
    }

    private static int readWaypointScore(Scoreboard sb, Objective obj, String playerName, String holderOverride, int total) {
        if (holderOverride != null && !holderOverride.isBlank() && !"auto".equalsIgnoreCase(holderOverride.trim())) {
            String h = holderOverride.trim();
            if (sb.hasPlayerScore(h, obj)) {
                int s = sb.getOrCreatePlayerScore(h, obj).getScore();
                if (s >= 0 && s <= total) return s;
            }
            return 0;
        }
        int best = 0;
        if (sb.hasPlayerScore(playerName, obj)) {
            int s = sb.getOrCreatePlayerScore(playerName, obj).getScore();
            if (s > 0 && s <= total) best = Math.max(best, s);
        }
        for (String holder : GLOBAL_SCORE_HOLDERS) {
            if (sb.hasPlayerScore(holder, obj)) {
                int s = sb.getOrCreatePlayerScore(holder, obj).getScore();
                if (s > 0 && s <= total) best = Math.max(best, s);
            }
        }
        Collection<Score> allScores = sb.getPlayerScores(obj);
        if (!allScores.isEmpty()) {
            int maxValid = 0, onesCount = 0, maxAny = 0;
            for (Score sps : allScores) {
                int s = sps.getScore();
                if (s > maxAny) maxAny = s;
                if (s == 1) onesCount++;
                if (s > 0 && s <= total) maxValid = Math.max(maxValid, s);
            }
            best = Math.max(best, (maxAny == 1 && onesCount > 1 && onesCount <= total) ? onesCount : maxValid);
        }
        return best;
    }

    private static int extractCountFromNbt(CompoundTag nbt, int total) {
        if (nbt == null || nbt.isEmpty()) return 0;
        int best = 0;
        for (String key : nbt.getAllKeys()) {
            String kl = key.toLowerCase(Locale.ROOT);
            Tag el = nbt.get(key);
            if (el == null) continue;
            if (kl.contains("tower") || kl.contains("waypoint") || kl.equals("count") || kl.equals("unlocked") || kl.equals("unlocked_count")) {
                byte type = el.getId();
                if (type == Tag.TAG_INT || type == Tag.TAG_SHORT || type == Tag.TAG_BYTE) {
                    int v = nbt.getInt(key);
                    if (v > 0 && v <= total) best = Math.max(best, v);
                } else if (type == Tag.TAG_LIST) {
                    ListTag list = (ListTag) el;
                    if (!list.isEmpty() && list.size() <= total) best = Math.max(best, list.size());
                } else if (type == Tag.TAG_COMPOUND) {
                    CompoundTag sub = (CompoundTag) el;
                    int trueFlags = 0;
                    for (String sk : sub.getAllKeys()) {
                        Tag sel = sub.get(sk);
                        if (sel != null && (sel.getId() == Tag.TAG_BYTE || sel.getId() == Tag.TAG_INT) && sub.getInt(sk) >= 1) {
                            trueFlags++;
                        }
                    }
                    if (trueFlags > 0 && trueFlags <= total) best = Math.max(best, trueFlags);
                }
            }
        }
        return best;
    }

    private static int detectMilestoneFloor(ServerPlayer player, int total) {
        int best = 0;
        for (CatalogLoader.MilestoneFloor mf : CatalogLoader.getMilestoneFloors()) {
            if (mf == null || mf.advancementId == null || mf.advancementId.isBlank()) continue;
            if (hasVanillaAdvancement(player, mf.advancementId)) {
                int val = mf.ratio > 0.0 ? (int) Math.ceil(total * mf.ratio) : mf.minCount;
                if (val > best) best = val;
            }
        }
        return best;
    }

    private static boolean syncIndividualWaypoints(ServerPlayer player, PlayerCodexData data) {
        List<CatalogLoader.WaypointNodeDef> allWps = CatalogLoader.getWaypoints();
        if (allWps.isEmpty()) return false;
        if (data.unlockedTowers == null) data.unlockedTowers = new LinkedHashSet<>();
        if (data.unlockedTowers.size() >= allWps.size()) return false;

        boolean changed = false;
        Scoreboard sb = player.getScoreboard();
        for (Objective obj : sb.getObjectives()) {
            String objName = obj.getName().toLowerCase(Locale.ROOT);
            boolean scoped = objName.contains("tower") || objName.contains("terminus") || objName.contains("waypoint");
            for (CatalogLoader.WaypointNodeDef w : allWps) {
                if (data.unlockedTowers.contains(w.id)) continue;
                boolean objMatches = matchesAnyKey(objName, w.matchKeys);
                if (!scoped && !objMatches) continue;
                for (Score sps : sb.getPlayerScores(obj)) {
                    if (sps.getScore() < 1) continue;
                    String holder = sps.getOwner().toLowerCase(Locale.ROOT);
                    if (objMatches || matchesAnyKey(holder, w.matchKeys)) {
                        data.unlockedTowers.add(w.id);
                        changed = true;
                        break;
                    }
                }
            }
        }
        return changed;
    }

    private static boolean matchesAnyKey(String text, List<String> keys) {
        if (text == null || keys == null) return false;
        for (String k : keys) {
            if (k != null && !k.isEmpty() && text.contains(k.toLowerCase(Locale.ROOT))) return true;
        }
        return false;
    }

    private static boolean syncDeityDevotion(ServerPlayer player, PlayerCodexData data) {
        List<CatalogLoader.DeityDef> deities = CatalogLoader.getDeities();
        if (deities.isEmpty()) return false;
        if (data.deityDevotion == null) data.deityDevotion = new LinkedHashMap<>();
        boolean changed = false;
        Scoreboard sb = player.getScoreboard();
        String playerName = player.getScoreboardName();

        for (CatalogLoader.DeityDef deity : deities) {
            int cur = data.deityDevotion.getOrDefault(deity.id, 0);
            int detected = detectDeityLevel(player, sb, playerName, deity, data);
            int next = Math.max(cur, Math.min(deity.maxLevel, detected));
            if (next != cur) {
                data.deityDevotion.put(deity.id, next);
                changed = true;
            }
        }
        return changed;
    }

    private static int detectDeityLevel(ServerPlayer player, Scoreboard sb, String playerName,
                                        CatalogLoader.DeityDef deity, PlayerCodexData data) {
        int best = 0;
        String did = deity.id.toLowerCase(Locale.ROOT);
        String dName = deity.name != null ? deity.name.toLowerCase(Locale.ROOT) : "";

        // 1. Scoreboard objectives (devotion / faith / shrine / deity id)
        for (Objective obj : sb.getObjectives()) {
            String n = obj.getName().toLowerCase(Locale.ROOT);
            boolean matchesObj = n.contains(did) && (n.contains("devot") || n.contains("faith") || n.contains("shrine") || n.contains("xp") || n.contains("lvl") || n.contains("rank") || n.equals(did));
            boolean isShared = n.contains("devot") || n.contains("faith") || n.contains("shrine");
            if (!matchesObj && !isShared) continue;
            if (matchesObj) {
                if (sb.hasPlayerScore(playerName, obj)) {
                    best = Math.max(best, normalizeDevotionScore(sb.getOrCreatePlayerScore(playerName, obj).getScore(), deity.maxLevel));
                }
                for (Score sps : sb.getPlayerScores(obj)) {
                    String holder = sps.getOwner().toLowerCase(Locale.ROOT);
                    if (holder.contains(did) || holder.startsWith("#") || holder.equals("global")) {
                        best = Math.max(best, normalizeDevotionScore(sps.getScore(), deity.maxLevel));
                    }
                }
            } else {
                for (Score sps : sb.getPlayerScores(obj)) {
                    if (sps.getOwner().toLowerCase(Locale.ROOT).contains(did)) {
                        best = Math.max(best, normalizeDevotionScore(sps.getScore(), deity.maxLevel));
                    }
                }
            }
        }

        // 2. Collected Relics belonging to this deity (each relic tier +0/+1/+2/+3 maps to devotion level)
        if (data != null && data.collectedCollectibles != null && !data.collectedCollectibles.isEmpty()) {
            int relicCount = 0;
            for (CatalogLoader.CollectibleDef c : CatalogLoader.getCollectibles()) {
                if (c == null || !"relics".equals(c.categoryId)) continue;
                if (!data.collectedCollectibles.contains(c.id)) continue;
                String meta = ((c.matchDisplayNameContains != null ? c.matchDisplayNameContains : "")
                    + " " + (c.hint != null ? c.hint : "")
                    + " " + (c.description != null ? c.description : "")).toLowerCase(Locale.ROOT);
                if (meta.contains("." + did + ".") || (!dName.isEmpty() && meta.contains(dName))) {
                    relicCount++;
                }
            }
            if (relicCount > 0) {
                best = Math.max(best, Math.min(deity.maxLevel, relicCount));
            }
        }

        // 3. Vanilla Advancements containing devotion + deity id
        MinecraftServer srv = player.getServer();
        if (srv != null && best < deity.maxLevel) {
            int advHits = 0;
            for (Advancement adv : srv.getAdvancements().getAllAdvancements()) {
                String path = adv.getId().toString().toLowerCase(Locale.ROOT);
                if (path.contains(did) && (path.contains("devot") || path.contains("shrine") || path.contains("faith"))) {
                    if (player.getAdvancements().getOrStartProgress(adv).isDone()) {
                        advHits++;
                    }
                }
            }
            if (advHits > 0) {
                best = Math.max(best, Math.min(deity.maxLevel, advHits));
            }
        }
        return best;
    }

    private static int normalizeDevotionScore(int raw, int maxLevel) {
        if (raw <= 0) return 0;
        if (raw <= maxLevel) return raw;
        if (raw <= maxLevel * 150) return Math.min(maxLevel, raw / 100);
        return 0;
    }

    private static boolean hasVanillaAdvancement(ServerPlayer player, String advIdStr) {
        if (player.getServer() == null) return false;
        ResourceLocation id = ResourceLocation.tryParse(advIdStr);
        if (id == null) return false;
        Advancement adv = player.getServer().getAdvancements().getAdvancement(id);
        return adv != null && player.getAdvancements().getOrStartProgress(adv).isDone();
    }

    public static String describeWaypointDiagnostics(ServerPlayer player, PlayerCodexData data) {
        int total = CatalogLoader.getTotalWaypoints();
        int detected = detectActivatedWaypoints(player, total);
        return "记录值: " + data.towersActivated + "/" + total + " | 自动检测: " + detected + " | 里程碑保底: " + detectMilestoneFloor(player, total);
    }

    private static boolean isConditionMet(ServerPlayer player, PlayerCodexData data, CatalogLoader.AdvancementNode node) {
        if (node.triggerType == null) return false;
        return switch (node.triggerType) {
            case "codex_opened" -> data.codexOpened;
            case "books_count" -> data.countBooks() >= node.targetValue;
            case "holo_count" -> data.countHolotexts() >= node.targetValue;
            case "explore_percent" -> data.getExplorationPercent() >= node.targetValue;
            case "collectibles_count", "secrets_count" -> data.collectedCollectibles.size() >= node.targetValue;
            case "towers_count", "waypoints_count" -> data.towersActivated >= node.targetValue;
            case "vanilla_advancement" -> node.vanillaAdvancementId != null && !node.vanillaAdvancementId.isBlank()
                && hasVanillaAdvancement(player, node.vanillaAdvancementId);
            default -> false;
        };
    }
}
