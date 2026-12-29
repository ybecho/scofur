package dev.wayfareratlas.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.wayfareratlas.util.SafeFiles;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Data-driven unlock cinematic theme configuration ({@code config/wayfarer_atlas/cinematic.json}
 * or {@code <world>/wayfarer_atlas/cinematic.json}). Allows RPG map packs to customize beam height,
 * orbital camera sweep, durations, accent colors, and unlock banner formatting without recompiling.
 */
public final class CinematicThemeConfig {
    private static final Logger LOGGER = LoggerFactory.getLogger("wayfarer-atlas");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static volatile CinematicThemeConfig active = new CinematicThemeConfig();

    public float beamStartSeconds = 0.55F;
    public float ringStartSeconds = 2.65F;
    public float worldDurationSeconds = 4.75F;
    public float mapDurationSeconds = 3.80F;

    public float beamMaxHeight = 140.0F;
    public float shockwaveMaxRadius = 175.0F;
    public float cameraOrbitDegrees = 28.0F;
    public float cameraPeakHeight = 28.0F;
    public float cameraPullbackRadius = 15.5F;

    public String goldAccentHex = "#FFE68F";
    /** Banner title template; {@code {name}} is replaced by the unlocked region's display name. */
    public String bannerTitleTemplate = "✦ 「{name}」 区域已点亮 ✦";

    public static CinematicThemeConfig get() {
        return active;
    }

    public static void reload(Path worldSaveDir) {
        Path globalPath = FabricLoader.getInstance().getConfigDir().resolve("wayfarer_atlas").resolve("cinematic.json");
        CinematicThemeConfig loaded = tryRead(globalPath);
        if (loaded == null) {
            loaded = new CinematicThemeConfig();
            try {
                SafeFiles.atomicWriteString(globalPath, GSON.toJson(loaded));
            } catch (Exception ignored) {
            }
        }
        if (worldSaveDir != null) {
            Path worldPath = worldSaveDir.resolve("wayfarer_atlas").resolve("cinematic.json");
            CinematicThemeConfig override = tryRead(worldPath);
            if (override != null) {
                loaded = override;
            }
        }
        loaded.clamp();
        active = loaded;
    }

    private static CinematicThemeConfig tryRead(Path p) {
        if (!Files.isRegularFile(p)) {
            return null;
        }
        try {
            return GSON.fromJson(Files.readString(p), CinematicThemeConfig.class);
        } catch (Exception e) {
            LOGGER.warn("Failed to parse cinematic theme {}", p, e);
            return null;
        }
    }

    private void clamp() {
        this.beamStartSeconds = Math.max(0.05F, Math.min(3.0F, this.beamStartSeconds));
        this.ringStartSeconds = Math.max(this.beamStartSeconds + 0.3F, Math.min(8.0F, this.ringStartSeconds));
        this.worldDurationSeconds = Math.max(this.ringStartSeconds + 0.5F, Math.min(12.0F, this.worldDurationSeconds));
        this.mapDurationSeconds = Math.max(1.0F, Math.min(10.0F, this.mapDurationSeconds));
        this.beamMaxHeight = Math.max(16.0F, Math.min(256.0F, this.beamMaxHeight));
        this.shockwaveMaxRadius = Math.max(24.0F, Math.min(300.0F, this.shockwaveMaxRadius));
        if (this.bannerTitleTemplate == null || this.bannerTitleTemplate.isBlank()) {
            this.bannerTitleTemplate = "✦ 「{name}」 区域已点亮 ✦";
        }
    }

    public int goldAccentRgb() {
        if (this.goldAccentHex != null) {
            String s = this.goldAccentHex.trim();
            if (s.startsWith("#")) s = s.substring(1);
            if (s.length() == 6) {
                try {
                    return Integer.parseInt(s, 16) & 0x00FFFFFF;
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return 0xFFE68F;
    }
}
