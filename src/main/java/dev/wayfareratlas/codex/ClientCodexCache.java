package dev.wayfareratlas.codex;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.wayfareratlas.util.SafeFiles;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Client-side cache for server-synced catalogs, player summary metadata, and unlocked book/holotext bodies.
 */
public final class ClientCodexCache {
    private static final Logger LOGGER = LoggerFactory.getLogger("wayfarer-atlas");
    private static final Gson GSON = new GsonBuilder().create();
    private static final Path CACHE_ROOT = FabricLoader.getInstance().getConfigDir()
        .resolve("wayfarer_atlas")
        .resolve("cache");

    private static PlayerCodexData.ClientSummaryPayload summary = new PlayerCodexData.ClientSummaryPayload();
    private static CatalogLoader.ClientCatalogPayload catalog = new CatalogLoader.ClientCatalogPayload();
    private static final AtomicInteger CATALOG_REVISION = new AtomicInteger(0);
    private static final Map<String, List<String>> BODY_CACHE = new ConcurrentHashMap<>();

    private static Path activeCacheFile = null;
    private static String cachedCatalogHash = "";

    private static class LocalCacheFile {
        int cacheVersion = 1;
        String catalogHash = "";
        Map<String, List<String>> bodies = new LinkedHashMap<>();
    }

    private ClientCodexCache() {}

    public static void ensureLoaded(Minecraft client) {
        if (activeCacheFile == null) loadLocalCache(client);
    }

    public static void loadLocalCache(Minecraft client) {
        if (client == null || client.player == null) return;
        UUID uuid = client.player.getUUID();
        String worldKey = resolveWorldKey(client);
        Path target = CACHE_ROOT.resolve(worldKey).resolve(uuid.toString() + ".json");
        if (target.equals(activeCacheFile)) return;

        activeCacheFile = target;
        if (!Files.exists(target)) return;

        try (Reader r = Files.newBufferedReader(target, StandardCharsets.UTF_8)) {
            LocalCacheFile loaded = GSON.fromJson(r, LocalCacheFile.class);
            if (loaded != null) {
                if (cachedCatalogHash.isEmpty() && loaded.catalogHash != null) {
                    cachedCatalogHash = loaded.catalogHash;
                }
                if (loaded.bodies != null && (cachedCatalogHash.isEmpty() || cachedCatalogHash.equals(loaded.catalogHash))) {
                    for (Map.Entry<String, List<String>> e : loaded.bodies.entrySet()) {
                        if (e.getKey() != null && e.getValue() != null) {
                            BODY_CACHE.putIfAbsent(e.getKey(), new ArrayList<>(e.getValue()));
                        }
                    }
                }
            }
        } catch (Exception e) {
            LOGGER.warn("Failed to read local codex body cache {}: {}", target, e.getMessage());
        }
    }

    public static void replaceCatalog(CatalogLoader.ClientCatalogPayload payload) {
        if (payload == null) return;
        if (payload.regions == null) payload.regions = new ArrayList<>();
        if (payload.collectibleCategories == null) payload.collectibleCategories = new ArrayList<>();
        if (payload.collectibles == null) payload.collectibles = new ArrayList<>();
        if (payload.loreSlots == null) payload.loreSlots = new ArrayList<>();
        if (payload.rootAdvancementId == null) payload.rootAdvancementId = "";
        if (payload.advancements == null) payload.advancements = new ArrayList<>();
        if (payload.deities == null) payload.deities = new ArrayList<>();
        if (payload.waypoints == null) payload.waypoints = new ArrayList<>();
        catalog = payload;
        CATALOG_REVISION.incrementAndGet();
    }

    public static void replaceSummary(PlayerCodexData.ClientSummaryPayload payload) {
        if (payload == null) {
            summary = new PlayerCodexData.ClientSummaryPayload();
            BODY_CACHE.clear();
            return;
        }
        if (payload.loreCatalogHash == null) payload.loreCatalogHash = "";
        if (payload.visitedRegions == null) payload.visitedRegions = new LinkedHashSet<>();
        if (payload.unlockedAchievements == null) payload.unlockedAchievements = new LinkedHashSet<>();
        if (payload.collectedCollectibles == null) payload.collectedCollectibles = new LinkedHashSet<>();
        if (payload.deityDevotion == null) payload.deityDevotion = new LinkedHashMap<>();
        if (payload.unlockedTowers == null) payload.unlockedTowers = new LinkedHashSet<>();
        if (payload.entries == null) payload.entries = new ArrayList<>();
        summary = payload;

        boolean cacheChanged = false;
        if (!payload.loreCatalogHash.isBlank() && !payload.loreCatalogHash.equals(cachedCatalogHash)) {
            if (!BODY_CACHE.isEmpty()) BODY_CACHE.clear();
            cachedCatalogHash = payload.loreCatalogHash;
            cacheChanged = true;
        }

        Set<String> alive = new HashSet<>();
        for (PlayerCodexData.EntrySummary e : payload.entries) {
            alive.add(e.id);
            List<String> cachedPages = BODY_CACHE.get(e.id);
            if (cachedPages != null && cachedPages.size() != e.pageCount) {
                BODY_CACHE.remove(e.id);
                cacheChanged = true;
            }
        }
        if (BODY_CACHE.keySet().retainAll(alive)) cacheChanged = true;
        if (cacheChanged) saveLocalCache();
    }

    public static PlayerCodexData.ClientSummaryPayload getSummary() { return summary; }
    public static int getCatalogRevision() { return CATALOG_REVISION.get(); }
    public static List<CatalogLoader.RegionDef> getRegions() { return catalog.regions; }
    public static List<CatalogLoader.CollectibleCategory> getCollectibleCategories() { return catalog.collectibleCategories; }
    public static List<CatalogLoader.CollectibleDef> getCollectibles() { return catalog.collectibles; }
    public static List<CatalogLoader.LoreSlotDef> getLoreSlots() { return catalog.loreSlots; }
    public static String getRootAdvancementId() { return catalog.rootAdvancementId; }
    public static List<CatalogLoader.AdvancementNode> getAdvancements() { return catalog.advancements; }
    public static List<CatalogLoader.DeityDef> getDeities() { return catalog.deities; }
    public static List<CatalogLoader.WaypointNodeDef> getWaypoints() { return catalog.waypoints; }

    public static List<CatalogLoader.WaypointNodeDef> getWaypointsByRegion(String regionId) {
        List<CatalogLoader.WaypointNodeDef> out = new ArrayList<>();
        if (regionId == null) return out;
        for (CatalogLoader.WaypointNodeDef w : catalog.waypoints) {
            if (regionId.equals(w.regionId)) out.add(w);
        }
        return out;
    }

    public static int getTotalWaypoints() {
        if (!catalog.waypoints.isEmpty()) return catalog.waypoints.size();
        int sum = 0;
        for (CatalogLoader.RegionDef r : catalog.regions) {
            if (r != null && r.totalTowers > 0) sum += r.totalTowers;
        }
        return sum > 0 ? sum : 1;
    }

    public static List<String> getCachedBody(String entryId) {
        return entryId == null ? null : BODY_CACHE.get(entryId);
    }

    public static List<String> getBody(String entryId) {
        return getCachedBody(entryId);
    }

    public static void putBody(String entryId, List<String> pages) {
        if (entryId == null || pages == null) return;
        BODY_CACHE.put(entryId, new ArrayList<>(pages));
        saveLocalCache();
    }

    public static void clearSession() {
        summary = new PlayerCodexData.ClientSummaryPayload();
        catalog = new CatalogLoader.ClientCatalogPayload();
        BODY_CACHE.clear();
        activeCacheFile = null;
        cachedCatalogHash = "";
        CATALOG_REVISION.incrementAndGet();
    }

    private static void saveLocalCache() {
        if (activeCacheFile == null) return;
        try {
            LocalCacheFile file = new LocalCacheFile();
            file.catalogHash = cachedCatalogHash;
            file.bodies = new LinkedHashMap<>(BODY_CACHE);
            SafeFiles.atomicWriteString(activeCacheFile, GSON.toJson(file));
        } catch (Exception e) {
            LOGGER.warn("Failed to write local codex cache: {}", e.getMessage());
        }
    }

    private static String resolveWorldKey(Minecraft client) {
        String raw = "local";
        if (client.isLocalServer() && client.getSingleplayerServer() != null) {
            raw = "sp:" + client.getSingleplayerServer().getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
        } else {
            ServerData info = client.getCurrentServer();
            if (info != null && info.ip != null) {
                raw = "mp:" + info.ip;
            }
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] h = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(16);
            for (int i = 0; i < 8; i++) sb.append(String.format("%02x", h[i]));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(raw.hashCode());
        }
    }
}
