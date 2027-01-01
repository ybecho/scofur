package dev.wayfareratlas.codex;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.wayfareratlas.util.SafeFiles;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Per-UUID lightweight unlock-state storage inside {@code <world>/wayfarer_atlas/players/<UUID>.json}.
 */
public final class PrivateCodexStorage {
    private static final Logger LOGGER = LoggerFactory.getLogger("wayfarer-atlas");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static Path playersDir;
    private static Path sharedCollectiblesFile;
    private static final Map<UUID, PlayerCodexData> CACHE = new ConcurrentHashMap<>();
    private static final Set<UUID> DIRTY = ConcurrentHashMap.newKeySet();
    private static final Set<String> SHARED_COLLECTIBLES = ConcurrentHashMap.newKeySet();
    private static volatile boolean sharedDirty = false;

    private PrivateCodexStorage() {}

    public static void init(MinecraftServer server) {
        CACHE.clear();
        DIRTY.clear();
        SHARED_COLLECTIBLES.clear();
        sharedDirty = false;
        Path atlasDir = server.getWorldPath(LevelResource.ROOT).resolve("wayfarer_atlas");
        playersDir = atlasDir.resolve("players");
        sharedCollectiblesFile = atlasDir.resolve("shared_collectibles.json");
        try {
            Files.createDirectories(playersDir);
        } catch (Exception e) {
            LOGGER.error("Failed to create player codex directory {}", playersDir, e);
        }
        loadSharedCollectibles();
    }

    /** Merges all globally shared collectibles into {@code data}. */
    public static boolean syncSharedInto(PlayerCodexData data) {
        if (data == null || SHARED_COLLECTIBLES.isEmpty()) return false;
        ensureNonNull(data);
        boolean changed = false;
        for (String id : SHARED_COLLECTIBLES) {
            if (data.collectedCollectibles.add(id)) {
                data.collectedStaticIds.add(id);
                changed = true;
            }
        }
        return changed;
    }

    /**
     * Merges {@code candidateIds} into the server-wide shared collectible pool and propagates
     * newly discovered IDs into all cached players. Returns the set of brand-new shared IDs.
     */
    public static Set<String> mergeIntoSharedCollectibles(Set<String> candidateIds) {
        if (candidateIds == null || candidateIds.isEmpty()) return Set.of();
        Set<String> newlyShared = new LinkedHashSet<>();
        for (String id : candidateIds) {
            if (id != null && !id.isBlank() && SHARED_COLLECTIBLES.add(id)) {
                newlyShared.add(id);
            }
        }
        if (!newlyShared.isEmpty()) {
            sharedDirty = true;
            saveSharedIfDirty();
            for (Map.Entry<UUID, PlayerCodexData> e : CACHE.entrySet()) {
                if (syncSharedInto(e.getValue())) {
                    DIRTY.add(e.getKey());
                }
            }
        }
        return newlyShared;
    }

    public static void saveSharedIfDirty() {
        if (!sharedDirty || sharedCollectiblesFile == null) return;
        sharedDirty = false;
        try {
            SafeFiles.atomicWriteString(sharedCollectiblesFile, GSON.toJson(new ArrayList<>(SHARED_COLLECTIBLES)));
        } catch (Exception e) {
            sharedDirty = true;
            LOGGER.error("Failed to save shared collectibles {}", sharedCollectiblesFile, e);
        }
    }

    private static void loadSharedCollectibles() {
        if (sharedCollectiblesFile == null || !Files.isRegularFile(sharedCollectiblesFile)) return;
        try (Reader r = Files.newBufferedReader(sharedCollectiblesFile, StandardCharsets.UTF_8)) {
            String[] arr = GSON.fromJson(r, String[].class);
            if (arr != null) {
                for (String id : arr) {
                    if (id != null && !id.isBlank()) SHARED_COLLECTIBLES.add(id);
                }
            }
        } catch (Exception e) {
            LOGGER.error("Failed to read shared collectibles {}", sharedCollectiblesFile, e);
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
            if (data != null) writeToDisk(uuid, data);
        }
    }

    public static void saveAllDirty() {
        saveSharedIfDirty();
        List<UUID> snapshot = new ArrayList<>(DIRTY);
        for (UUID uuid : snapshot) saveIfDirty(uuid);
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
        if (Files.isRegularFile(file)) {
            try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                PlayerCodexData loaded = GSON.fromJson(r, PlayerCodexData.class);
                if (loaded != null) {
                    ensureNonNull(loaded);
                    // Back-populate existing personal collectibles into global shared pool & sync shared pool in
                    if (!loaded.collectedCollectibles.isEmpty()) {
                        mergeIntoSharedCollectibles(loaded.collectedCollectibles);
                    }
                    syncSharedInto(loaded);
                    return loaded;
                }
            } catch (Exception e) {
                LOGGER.error("Failed to read codex state for {}", uuid, e);
            }
        }
        PlayerCodexData fresh = new PlayerCodexData();
        syncSharedInto(fresh);
        return fresh;
    }

    private static void ensureNonNull(PlayerCodexData d) {
        if (d.exploredCells == null) d.exploredCells = new LinkedHashSet<>();
        if (d.visitedRegions == null) d.visitedRegions = new LinkedHashSet<>();
        if (d.unlockedAchievements == null) d.unlockedAchievements = new LinkedHashSet<>();
        if (d.seenDiscoveryIds == null) d.seenDiscoveryIds = new LinkedHashSet<>();
        if (d.collectedStaticIds == null) d.collectedStaticIds = new LinkedHashSet<>();
        if (d.collectedCollectibles == null) d.collectedCollectibles = new LinkedHashSet<>();
        if (d.deityDevotion == null) d.deityDevotion = new LinkedHashMap<>();
        if (d.unlockedTowers == null) d.unlockedTowers = new LinkedHashSet<>();
        if (d.unlockedEntries == null) d.unlockedEntries = new LinkedHashMap<>();
    }

    private static void writeToDisk(UUID uuid, PlayerCodexData data) {
        if (playersDir == null) return;
        Path file = playersDir.resolve(uuid.toString() + ".json");
        try {
            SafeFiles.atomicWriteString(file, GSON.toJson(data));
        } catch (Exception e) {
            LOGGER.error("Failed to save codex state for {}", uuid, e);
        }
    }
}
