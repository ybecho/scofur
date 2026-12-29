package dev.wayfareratlas.api;

import dev.wayfareratlas.legend.MapLayerConfig;
import dev.wayfareratlas.region.RegionGridIndex;
import java.util.List;

/**
 * Pluggable client map-mod backend SPI.
 *
 * <p>Decouples Wayfarer Atlas's core exploration, region reveal, legend layer manager, cinematic,
 * and chronicle codex from any specific map mod. Diorama is provided as a self-contained optional
 * implementation under {@code dev.wayfareratlas.backend.diorama}; future adapters (e.g. Xaero's
 * World Map or JourneyMap) only need to implement this interface and register via
 * {@link MapBackendRegistry#register(MapBackend)}.
 */
public interface MapBackend {
    /** Stable backend identifier (e.g. {@code "diorama"}, {@code "xaero"}, {@code "none"}). */
    String id();

    /** Human-readable backend name shown in UI/status output. */
    String displayName();

    /** Whether this backend is currently active and ready to handle map operations. */
    boolean isAvailable();

    /** Opens the backend's fullscreen map screen (used at the end of the world unlock cinematic). */
    void openMapScreen();

    /** Returns {@code true} if the currently open Minecraft screen is this backend's fullscreen map. */
    boolean isMapScreenOpen();

    /**
     * Opens the fullscreen map and centers the camera on world coordinates {@code (x, y, z)}.
     * Used by the Chronicle Codex "Locate on Map" button.
     */
    boolean focusMapOn(String dimension, double x, double y, double z);

    /** Projects world (x, z) to map horizontal coordinate U (default: top-down x). */
    default double projectU(double worldX, double worldZ) {
        return worldX;
    }

    /** Projects world (x, y, z) to map vertical coordinate V (default: top-down z). */
    default double projectV(double worldX, double worldY, double worldZ) {
        return worldZ;
    }

    /** Called on client region unlock so the backend can merge pre-baked tiles or refresh fog. */
    default void onRegionUnlocked(
        RegionGridIndex index,
        RegionGridIndex.CompiledRegion region,
        List<RegionGridIndex.CompiledRegion> allUnlocked
    ) {}

    /** Installs a rate-limited server-synced tile payload if supported by this backend. */
    default void installSyncedTileBytes(String dimension, int lod, int tileU, int tileV, byte[] bytes) {}

    /** Applies updated cache/compression settings immediately on the active map. */
    default void applyCacheSettingsNow() {}

    /** Clears backend-owned heatmap GPU resources. */
    default void clearHeatmap() {}

    /** Runs hardware auto-detection & applies recommended LOD/compression settings if supported. */
    default String autoTuneHardware() {
        return "Backend does not provide hardware auto-tuning.";
    }

    /** Short memory/VRAM usage estimate string for settings UI. */
    default String vramEstimateSummary() {
        return "";
    }

    /** Pre-bake progress summary string (e.g. "128 / 420 tiles") if supported. */
    default String prebakeProgressSummary() {
        return "off";
    }

    /** Registers backend-native legend folders &amp; layers into {@link MapLayerConfig}. */
    default void registerNativeLegendLayers(MapLayerConfig cfg) {}

    /** Syncs backend-native marker/overlay toggles into {@link MapLayerConfig}. */
    default void syncNativeLegendFromBackend(MapLayerConfig cfg) {}

    /** Pushes a {@link MapLayerConfig} toggle change back to the map mod's native settings. */
    default void applyNativeLegendToBackend(MapLayerConfig cfg, MapLayerConfig.LayerEntry entry) {}

    /** Short diagnostic status line for {@code /wayfarer status}. */
    default String statusSummary() {
        return this.id() + (this.isAvailable() ? "(active)" : "(inactive)");
    }
}
