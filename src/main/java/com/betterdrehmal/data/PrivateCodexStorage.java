package com.betterdrehmal.data;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.WorldSavePath;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-UUID lightweight unlock-state storage inside <world>/better_drehmal/players/<UUID>.json.
 * Only stores unlocked static IDs and personal flags; full text lives in master CatalogLoader.
 */
public class PrivateCodexStorage {
    private static final Logger LOGGER = LoggerFactory.getLogger("BetterDrehmal/PrivatePool");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static Path playersDir;
    private static final Map<UUID, PlayerCodexData> CACHE = new ConcurrentHashMap<>();
    private static final Set<UUID> DIRTY = ConcurrentHashMap.newKeySet();

    public static void init(MinecraftServer server) {
        CACHE.clear();
        DIRTY.clear();
        playersDir = server.getSavePath(WorldSavePath.ROOT)
                .resolve("better_drehmal")
                .resolve("players");
        try {
            Files.createDirectories(playersDir);
        } catch (Exception e) {
            LOGGER.error("Failed to create private codex pool directory: {}", playersDir, e);
        }
    }

    public static PlayerCodexData get(UUID uuid) {
        return CACHE.computeIfAbsent(uuid, PrivateCodexStorage::loadFromDisk);
    }

    public static void markDirty(UUID uuid) {
        DIRTY.add(uuid);
    }

    public static void saveIfDirty(UUID uuid) {
        if (DIRTY.remove(uuid)) {
            PlayerCodexData data = CACHE.get(uuid);
            if (data != null) {
                writeToDisk(uuid, data);
            }
        }
    }

    public static void saveAllDirty() {
        List<UUID> snapshot = new ArrayList<>(DIRTY);
        for (UUID uuid : snapshot) {
            saveIfDirty(uuid);
        }
    }

    public static void unloadPlayer(UUID uuid) {
        saveIfDirty(uuid);
        CACHE.remove(uuid);
    }

    public static void shutdown() {
        saveAllDirty();
        CACHE.clear();
        DIRTY.clear();
    }

    public static boolean deleteEntry(UUID uuid, String staticId) {
        PlayerCodexData data = get(uuid);
        PlayerCodexData.EntryState removed = data.unlockedEntries.remove(staticId);
        if (removed == null) return false;
        data.collectedStaticIds.remove(staticId);
        markDirty(uuid);
        saveIfDirty(uuid);
        return true;
    }

    private static PlayerCodexData loadFromDisk(UUID uuid) {
        if (playersDir == null) return new PlayerCodexData();
        Path file = playersDir.resolve(uuid.toString() + ".json");
        if (Files.exists(file)) {
            try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                PlayerCodexData loaded = GSON.fromJson(r, PlayerCodexData.class);
                if (loaded != null) {
                    if (ensureNonNullAndMigrate(loaded)) {
                        DIRTY.add(uuid);
                    }
                    return loaded;
                }
            } catch (Exception e) {
                LOGGER.error("Failed to read private pool for {}, starting fresh", uuid, e);
            }
        }
        return new PlayerCodexData();
    }

    private static void writeToDisk(UUID uuid, PlayerCodexData data) {
        if (playersDir == null) return;
        Path file = playersDir.resolve(uuid.toString() + ".json");
        Path tmp = playersDir.resolve(uuid.toString() + ".json.tmp");
        try {
            Files.createDirectories(playersDir);
            try (Writer w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
                GSON.toJson(data, w);
            }
            try {
                Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            LOGGER.error("Failed to save private pool for {}", uuid, e);
        }
    }

    @SuppressWarnings("deprecation")
    private static boolean ensureNonNullAndMigrate(PlayerCodexData d) {
        boolean migrated = false;
        if (d.exploredCells == null) d.exploredCells = new LinkedHashSet<>();
        if (d.visitedRegions == null) d.visitedRegions = new LinkedHashSet<>();
        if (d.unlockedAchievements == null) d.unlockedAchievements = new LinkedHashSet<>();
        if (d.seenDiscoveryIds == null) d.seenDiscoveryIds = new LinkedHashSet<>();
        if (d.collectedStaticIds == null) d.collectedStaticIds = new LinkedHashSet<>();
        if (d.collectedCollectibles == null) d.collectedCollectibles = new LinkedHashSet<>();
        if (d.unlockedEntries == null) d.unlockedEntries = new LinkedHashMap<>();
        if (d.lastDiscoveryPlace == null) d.lastDiscoveryPlace = "";
        if (d.lastDiscoveryDim == null) d.lastDiscoveryDim = "";

        // One-time transparent migration from legacy v2 entries (with duplicated pages) to v3 unlock states
        if (d.entries != null && !d.entries.isEmpty()) {
            for (PlayerCodexData.LegacyArchivedEntry old : d.entries.values()) {
                if (old == null) continue;
                String sid = (old.staticId != null && !old.staticId.isBlank()) ? old.staticId : null;
                if (sid == null && old.id != null) {
                    if (old.id.startsWith("holo_")) {
                        sid = old.id.substring(5);
                    } else {
                        CatalogLoader.LoreIndexEntry byKey = CatalogLoader.findBookByContentKey(old.id);
                        if (byKey != null) sid = byKey.id;
                    }
                }
                if (sid != null && CatalogLoader.findLoreById(sid) != null) {
                    PlayerCodexData.EntryState st = d.unlockedEntries.computeIfAbsent(sid, k -> new PlayerCodexData.EntryState());
                    st.unlockedAtMs = old.archivedAtMs;
                    st.read = old.read;
                    st.favorite = old.favorite;
                    st.hidden = old.hidden;
                    d.collectedStaticIds.add(sid);
                }
            }
            d.entries = null;
            d.schemaVersion = 3;
            migrated = true;
        }
        return migrated;
    }
}
