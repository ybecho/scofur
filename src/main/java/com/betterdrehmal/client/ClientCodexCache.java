package com.betterdrehmal.client;

import com.betterdrehmal.data.CatalogLoader;
import com.betterdrehmal.data.PlayerCodexData;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ServerInfo;
import net.minecraft.util.WorldSavePath;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Client-side cache for:
 * 1. Sanitized catalog definitions synced from the server (isolated from server CatalogLoader).
 * 2. Player summary metadata synced from the server.
 * 3. Persistent local disk cache of unlocked book/holotext bodies at
 *    config/better_drehmal/cache/<worldHash>/<playerUUID>.json, validated by server loreCatalogHash.
 */
public class ClientCodexCache {
    private static final Logger LOGGER = LoggerFactory.getLogger("BetterDrehmal/ClientCache");
    private static final Gson GSON = new GsonBuilder().create();
    private static final Path CACHE_ROOT = FabricLoader.getInstance().getConfigDir()
            .resolve("better_drehmal")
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

    public static void ensureLoaded(MinecraftClient client) {
        if (activeCacheFile == null) {
            loadLocalCache(client);
        }
    }

    public static void loadLocalCache(MinecraftClient client) {
        if (client == null || client.player == null) return;
        UUID uuid = client.player.getUuid();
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
        if (payload.rootAdvancementId == null) payload.rootAdvancementId = "";
        if (payload.advancements == null) payload.advancements = new ArrayList<>();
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
        if (payload.entries == null) payload.entries = new ArrayList<>();
        summary = payload;

        boolean cacheChanged = false;
        // If server's master lore_index.json changed, invalidate stale cached texts
        if (!payload.loreCatalogHash.isBlank() && !payload.loreCatalogHash.equals(cachedCatalogHash)) {
            if (!BODY_CACHE.isEmpty()) {
                BODY_CACHE.clear();
            }
            cachedCatalogHash = payload.loreCatalogHash;
            cacheChanged = true;
        }

        // Prune deleted entries and invalidate cached bodies whose page count changed
        Set<String> alive = new HashSet<>();
        for (PlayerCodexData.EntrySummary e : payload.entries) {
            alive.add(e.id);
            List<String> cachedPages = BODY_CACHE.get(e.id);
            if (cachedPages != null && cachedPages.size() != e.pageCount) {
                BODY_CACHE.remove(e.id);
                cacheChanged = true;
            }
        }
        if (BODY_CACHE.keySet().retainAll(alive)) {
            cacheChanged = true;
        }

        if (cacheChanged) {
            saveLocalCache();
        }
    }

    public static PlayerCodexData.ClientSummaryPayload getSummary() {
        return summary;
    }

    public static int getCatalogRevision() {
        return CATALOG_REVISION.get();
    }

    public static List<CatalogLoader.RegionDef> getRegions() {
        return catalog.regions;
    }

    public static List<CatalogLoader.CollectibleCategory> getCollectibleCategories() {
        return catalog.collectibleCategories;
    }

    public static List<CatalogLoader.CollectibleDef> getCollectibles() {
        return catalog.collectibles;
    }

    public static String getRootAdvancementId() {
        return catalog.rootAdvancementId;
    }

    public static List<CatalogLoader.AdvancementNode> getAdvancements() {
        return catalog.advancements;
    }

    public static void putBody(String entryId, String catalogHash, List<String> pages) {
        if (entryId == null || entryId.isBlank()) return;
        if (catalogHash != null && !catalogHash.isBlank() && !catalogHash.equals(cachedCatalogHash)) {
            BODY_CACHE.clear();
            cachedCatalogHash = catalogHash;
        }
        BODY_CACHE.put(entryId, pages == null ? List.of() : new ArrayList<>(pages));
        saveLocalCache();
    }

    public static List<String> getBody(String entryId) {
        return BODY_CACHE.get(entryId);
    }

    public static void clear() {
        summary = new PlayerCodexData.ClientSummaryPayload();
        catalog = new CatalogLoader.ClientCatalogPayload();
        BODY_CACHE.clear();
        cachedCatalogHash = "";
        activeCacheFile = null;
        CATALOG_REVISION.incrementAndGet();
    }

    private static void saveLocalCache() {
        if (activeCacheFile == null) return;
        LocalCacheFile fileData = new LocalCacheFile();
        fileData.catalogHash = cachedCatalogHash;
        fileData.bodies.putAll(BODY_CACHE);
        Path tmp = activeCacheFile.resolveSibling(activeCacheFile.getFileName().toString() + ".tmp");
        try {
            Files.createDirectories(activeCacheFile.getParent());
            try (Writer w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
                GSON.toJson(fileData, w);
            }
            try {
                Files.move(tmp, activeCacheFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmp, activeCacheFile, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            LOGGER.warn("Failed to write local codex body cache {}: {}", activeCacheFile, e.getMessage());
        }
    }

    private static String resolveWorldKey(MinecraftClient client) {
        String raw;
        if (client.isInSingleplayer() && client.getServer() != null) {
            Path root = client.getServer().getSavePath(WorldSavePath.ROOT).normalize();
            Path name = root.getFileName();
            raw = "sp:" + (name != null ? name.toString() : "world");
        } else {
            ServerInfo info = client.getCurrentServerEntry();
            raw = "mp:" + (info != null && info.address != null ? info.address.toLowerCase(Locale.ROOT).trim() : "unknown");
        }
        return sha1Short(raw);
    }

    private static String sha1Short(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] bytes = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(16);
            for (int i = 0; i < 8 && i < bytes.length; i++) {
                sb.append(String.format("%02x", bytes[i]));
            }
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(input.hashCode());
        }
    }
}
