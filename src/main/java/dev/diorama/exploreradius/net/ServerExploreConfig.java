package dev.diorama.exploreradius.net;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Dedicated/integrated server configuration stored at {@code config/diorama-explore-radius-server.json}.
 * Controls multiplayer progress sharing and bandwidth-bounded LOD tile synchronization.
 */
public final class ServerExploreConfig {
    public enum ShareMode {
        /** All players on the server share one unlocked-region progression. */
        GLOBAL,
        /** Players on the same vanilla scoreboard team share unlocked regions. */
        TEAM,
        /** Each player tracks their own unlocked regions independently. */
        PLAYER
    }

    private static final Logger LOGGER = LoggerFactory.getLogger("diorama-explore-radius");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH = FabricLoader.getInstance()
        .getConfigDir()
        .resolve("diorama-explore-radius-server.json");

    private static ServerExploreConfig instance;

    /** Multiplayer region unlock sharing mode. */
    public ShareMode shareMode = ShareMode.GLOBAL;

    /**
     * Finest LOD tile level the server transmits to clients for unlocked regions:
     * {@code -1} = disable tile transfer (sync unlock status only);
     * {@code 3} (recommended default) = sends LOD 3..11 (~10-20 MB full 12k world, ~0.5-1 MB per region);
     * {@code 0..11} = configurable fineness vs bandwidth tradeoff.
     */
    public int serverSyncMinLod = 3;

    /** Per-player outbound tile bandwidth cap in KB/s (10..2048). */
    public int maxKilobytesPerSecondPerPlayer = 150;

    /**
     * Optional crowdsourced caching: allows clients to upload overview tiles (lod >= serverSyncMinLod)
     * to the server cache for sharing with teammates. Disabled by default for security/bandwidth.
     */
    public boolean allowClientTileUpload = false;

    /**
     * Directory containing pre-baked `.omt` tiles on the server (organized as {@code <dim>/<style>/lodN/u_v.omt}
     * or directly {@code <dim>/lodN/u_v.omt}). Relative paths resolve from the server game directory.
     */
    public String serverPrebakedTilesDir = "world/diorama_explore/prebaked";

    public static ServerExploreConfig get() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        if (Files.exists(CONFIG_PATH)) {
            try {
                String json = Files.readString(CONFIG_PATH);
                ServerExploreConfig loaded = GSON.fromJson(json, ServerExploreConfig.class);
                if (loaded != null) {
                    loaded.clamp();
                    instance = loaded;
                    return;
                }
            } catch (Exception e) {
                LOGGER.warn("Failed to read {}, using defaults", CONFIG_PATH, e);
            }
        }
        instance = new ServerExploreConfig();
        save();
    }

    public static void save() {
        ServerExploreConfig cfg = get();
        cfg.clamp();
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            Files.writeString(CONFIG_PATH, GSON.toJson(cfg));
        } catch (IOException e) {
            LOGGER.warn("Failed to save {}", CONFIG_PATH, e);
        }
    }

    public void clamp() {
        if (this.shareMode == null) {
            this.shareMode = ShareMode.GLOBAL;
        }
        if (this.serverSyncMinLod < -1) {
            this.serverSyncMinLod = -1;
        } else if (this.serverSyncMinLod > 11) {
            this.serverSyncMinLod = 11;
        }
        this.maxKilobytesPerSecondPerPlayer = Math.max(10, Math.min(2048, this.maxKilobytesPerSecondPerPlayer));
        if (this.serverPrebakedTilesDir == null || this.serverPrebakedTilesDir.isBlank()) {
            this.serverPrebakedTilesDir = "world/diorama_explore/prebaked";
        }
    }

    /** Estimates full 12000x12000 outbound bandwidth per player (MB) for the given sync min LOD. */
    public static double estimateFull12kTrafficMb(int minLod) {
        if (minLod < 0 || minLod > 11) {
            return 0.0;
        }
        int[] cumulativeTiles = {9550, 2450, 624, 168, 48, 18, 9, 5, 4, 3, 2, 1};
        // Average compressed .omt overview tile ~100 KB; LOD 0 ~160 KB
        double avgKb = minLod == 0 ? 150.0 : 100.0;
        return cumulativeTiles[minLod] * avgKb / 1024.0;
    }
}
