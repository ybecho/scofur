package dev.wayfareratlas.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.wayfareratlas.util.SafeFiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Unified server &amp; common configuration stored at {@code config/wayfarer_atlas/server.json}.
 * Controls multiplayer region sharing, bandwidth-bounded LOD tile sync, declarative function
 * interceptors, chronicle codex archiving, lore radar, and protected villager rerolling.
 */
public final class WayfarerServerConfig {
    public enum ShareMode {
        GLOBAL,
        TEAM,
        PLAYER
    }

    public static final class CodexSettings {
        public boolean enabled = true;
        public boolean archiveLecternsAndFrames = true;
        public boolean archiveSignedInventoryBooks = true;
        public boolean archiveDecodedHolotexts = true;
        /** Optional override for waypoint/tower scoreboard objective ("auto" = auto-detect). */
        public String waypointScoreboardObjective = "auto";
        /** Optional override for waypoint/tower scoreboard holder ("auto" = auto-detect). */
        public String waypointScoreboardHolder = "auto";
    }

    public static final class LoreRadarSettings {
        public boolean enabled = false;
        public int scanRadius = 32;
        public int scanIntervalTicks = 40;
        public String mode = "VERTICAL"; // SIMPLE | VERTICAL
        public boolean trackBooks = true;
        public boolean trackHolotexts = true;
        public boolean trackCollectibles = true;
    }

    public static final class VillagerRerollSettings {
        public boolean enabled = false;
        public int maxAutoAttempts = 64;
        public int cooldownMs = 150;
        public boolean protectNamedAndTaggedNpcs = true;
    }

    private static final Logger LOGGER = LoggerFactory.getLogger("wayfarer-atlas");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH = FabricLoader.getInstance()
        .getConfigDir()
        .resolve("wayfarer_atlas")
        .resolve("server.json");

    private static WayfarerServerConfig instance;

    // --- Atlas Multiplayer & Sync ---
    public ShareMode shareMode = ShareMode.GLOBAL;
    public int serverSyncMinLod = 3;
    public int maxKilobytesPerSecondPerPlayer = 150;
    public boolean allowClientTileUpload = false;
    public String serverPrebakedTilesDir = "world/wayfarer_atlas/prebaked";
    public boolean enableFunctionInterceptors = true;

    // --- Chronicle Codex, Radar & Utility ---
    public CodexSettings codex = new CodexSettings();
    public LoreRadarSettings loreRadar = new LoreRadarSettings();
    public VillagerRerollSettings villagerReroll = new VillagerRerollSettings();

    public static WayfarerServerConfig get() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        if (Files.exists(CONFIG_PATH)) {
            try {
                String json = Files.readString(CONFIG_PATH);
                WayfarerServerConfig loaded = GSON.fromJson(json, WayfarerServerConfig.class);
                if (loaded != null) {
                    loaded.clamp();
                    instance = loaded;
                    return;
                }
            } catch (Exception e) {
                LOGGER.warn("Failed to read {}, using defaults", CONFIG_PATH, e);
            }
        }
        instance = new WayfarerServerConfig();
        save();
    }

    public static void save() {
        WayfarerServerConfig cfg = get();
        cfg.clamp();
        try {
            SafeFiles.atomicWriteString(CONFIG_PATH, GSON.toJson(cfg));
        } catch (IOException e) {
            LOGGER.warn("Failed to save {}", CONFIG_PATH, e);
        }
    }

    public void clamp() {
        if (this.shareMode == null) this.shareMode = ShareMode.GLOBAL;
        if (this.serverSyncMinLod < -1) this.serverSyncMinLod = -1;
        else if (this.serverSyncMinLod > 11) this.serverSyncMinLod = 11;
        this.maxKilobytesPerSecondPerPlayer = Math.max(10, Math.min(2048, this.maxKilobytesPerSecondPerPlayer));
        if (this.serverPrebakedTilesDir == null || this.serverPrebakedTilesDir.isBlank()) {
            this.serverPrebakedTilesDir = "world/wayfarer_atlas/prebaked";
        }
        if (this.codex == null) this.codex = new CodexSettings();
        if (this.loreRadar == null) this.loreRadar = new LoreRadarSettings();
        if (this.villagerReroll == null) this.villagerReroll = new VillagerRerollSettings();
    }

    public static double estimateFull12kTrafficMb(int minLod) {
        if (minLod < 0 || minLod > 11) {
            return 0.0;
        }
        int[] cumulativeTiles = {9550, 2450, 624, 168, 48, 18, 9, 5, 4, 3, 2, 1};
        double avgKb = minLod == 0 ? 150.0 : 100.0;
        return cumulativeTiles[minLod] * avgKb / 1024.0;
    }
}
