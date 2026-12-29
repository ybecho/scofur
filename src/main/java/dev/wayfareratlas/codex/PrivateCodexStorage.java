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
    private static final Map<UUID, PlayerCodexData> CACHE = new ConcurrentHashMap<>();
    private static final Set<UUID> DIRTY = ConcurrentHashMap.newKeySet();

    private PrivateCodexStorage() {}

    public static void init(MinecraftServer server) {
        CACHE.clear();
        DIRTY.clear();
        playersDir = server.getWorldPath(LevelResource.ROOT).resolve("wayfarer_atlas").resolve("players");
        try {
            Files.createDirectories(playersDir);
        } catch (Exception e) {
            LOGGER.error("Failed to create player codex directory {}", playersDir, e);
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
                    return loaded;
                }
            } catch (Exception e) {
                LOGGER.error("Failed to read codex state for {}", uuid, e);
            }
        }
        return new PlayerCodexData();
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
