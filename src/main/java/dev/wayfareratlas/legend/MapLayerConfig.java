package dev.wayfareratlas.legend;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.wayfareratlas.api.MapBackendRegistry;
import dev.wayfareratlas.config.WayfarerClientConfig;
import dev.wayfareratlas.region.RegionDefinition;
import dev.wayfareratlas.util.SafeFiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Map-mod-agnostic persistent Layer &amp; Legend configuration ({@code config/wayfarer_atlas/legend.json}).
 *
 * <p>Native third-party map layers (e.g. Diorama waypoints/radar/claims) are registered and synced
 * purely through {@link dev.wayfareratlas.api.MapBackend}, so this core class has zero dependency on
 * any specific map mod.
 */
public final class MapLayerConfig {
    private static final Logger LOGGER = LoggerFactory.getLogger("wayfarer-atlas");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH = FabricLoader.getInstance()
        .getConfigDir()
        .resolve("wayfarer_atlas")
        .resolve("legend.json");

    public static final String FOLDER_EXPLORE = "explore_atlas";
    public static final String LAYER_HEATMAP = "dwell_heatmap";
    public static final String LAYER_BORDER_MASK = "region_border_mask";
    public static final String LAYER_REGION_TOWERS = "region_towers";
    public static final String LAYER_REGION_STATUES = "region_statues";
    public static final String LAYER_REGION_LANDMARKS = "region_landmarks";

    // Optional native backend anchor IDs (used when a map backend provides radar/waypoints strata)
    public static final String LAYER_BACKEND_RADAR = "backend_radar";
    public static final String LAYER_BACKEND_WAYPOINTS = "backend_waypoints";

    public enum RenderStratum {
        UNDER_MARKERS,
        MID_MARKERS,
        ABOVE_MARKERS
    }

    public static final class LayerFolder {
        public String id;
        public String name;
        public int colorRgb = 0x56D4FF;
        public boolean visible = true;
        public boolean collapsed = false;
        public boolean builtin = false;

        public LayerFolder() {}

        public LayerFolder(String id, String name, int colorRgb, boolean builtin) {
            this.id = id;
            this.name = name;
            this.colorRgb = colorRgb & 0x00FFFFFF;
            this.builtin = builtin;
        }
    }

    public static final class LayerEntry {
        public String id;
        public String name;
        public String folderId;
        public String source = "ATLAS"; // "ATLAS" or "BACKEND"
        public String iconKind = "tower";
        public boolean visible = true;
        public int zOrder = 50;
        public int opacity = 100;
        public int iconScale = 100;
        public boolean showLocked = true;

        public LayerEntry() {}

        public LayerEntry(
            String id, String name, String folderId, String source, String iconKind,
            boolean visible, int zOrder, int opacity, int iconScale, boolean showLocked
        ) {
            this.id = id;
            this.name = name;
            this.folderId = folderId;
            this.source = source;
            this.iconKind = iconKind;
            this.visible = visible;
            this.zOrder = zOrder;
            this.opacity = opacity;
            this.iconScale = iconScale;
            this.showLocked = showLocked;
        }

        public boolean isAtlasLayer() {
            return !"BACKEND".equals(this.source);
        }

        public boolean isRegionIconLayer() {
            return LAYER_REGION_TOWERS.equals(this.id)
                || LAYER_REGION_STATUES.equals(this.id)
                || LAYER_REGION_LANDMARKS.equals(this.id);
        }

        public boolean isExtensionPinLayer() {
            return this.isAtlasLayer()
                && !this.isRegionIconLayer()
                && !LAYER_BORDER_MASK.equals(this.id)
                && !LAYER_HEATMAP.equals(this.id);
        }

        public boolean supportsIconScale() {
            return this.isRegionIconLayer() || this.isExtensionPinLayer();
        }
    }

    private static MapLayerConfig instance;
    private static final List<LayerFolder> REGISTERED_EXT_FOLDERS = new ArrayList<>();
    private static final List<LayerEntry> REGISTERED_EXT_LAYERS = new ArrayList<>();

    public List<LayerFolder> folders = new ArrayList<>();
    public List<LayerEntry> layers = new ArrayList<>();

    public static MapLayerConfig get() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        if (Files.exists(CONFIG_PATH)) {
            try {
                MapLayerConfig loaded = GSON.fromJson(Files.readString(CONFIG_PATH), MapLayerConfig.class);
                if (loaded != null) {
                    loaded.ensureIntegrity();
                    MapBackendRegistry.active().registerNativeLegendLayers(loaded);
                    loaded.syncFromExternalSettings();
                    instance = loaded;
                    return;
                }
            } catch (Exception e) {
                LOGGER.warn("Failed to read {}, recreating defaults", CONFIG_PATH, e);
            }
        }
        instance = createDefaults();
        MapBackendRegistry.active().registerNativeLegendLayers(instance);
        instance.syncFromExternalSettings();
        save();
    }

    public static void save() {
        MapLayerConfig cfg = get();
        cfg.ensureIntegrity();
        try {
            SafeFiles.atomicWriteString(CONFIG_PATH, GSON.toJson(cfg));
        } catch (IOException e) {
            LOGGER.warn("Failed to save {}", CONFIG_PATH, e);
        }
    }

    public void registerExtensionFolder(String id, String name, int colorRgb) {
        if (id == null || id.isBlank()) return;
        if (REGISTERED_EXT_FOLDERS.stream().noneMatch(f -> id.equals(f.id))) {
            REGISTERED_EXT_FOLDERS.add(new LayerFolder(id, name, colorRgb, true));
        }
        if (findFolder(id) == null) {
            this.folders.add(new LayerFolder(id, name, colorRgb, true));
            save();
        }
    }

    public void registerExtensionLayer(
        String id, String name, String folderId, String iconKind,
        boolean defaultVisible, int defaultZOrder, int defaultOpacity, int defaultScale
    ) {
        registerLayerWithSource(id, name, folderId, "ATLAS", iconKind, defaultVisible, defaultZOrder, defaultOpacity, defaultScale, false);
    }

    public void registerBackendLayer(
        String id, String name, String folderId, String iconKind,
        boolean defaultVisible, int defaultZOrder
    ) {
        registerLayerWithSource(id, name, folderId, "BACKEND", iconKind, defaultVisible, defaultZOrder, 100, 100, true);
    }

    private void registerLayerWithSource(
        String id, String name, String folderId, String source, String iconKind,
        boolean defaultVisible, int defaultZOrder, int defaultOpacity, int defaultScale, boolean showLocked
    ) {
        if (id == null || id.isBlank()) return;
        if (REGISTERED_EXT_LAYERS.stream().noneMatch(e -> id.equals(e.id))) {
            REGISTERED_EXT_LAYERS.add(new LayerEntry(
                id, name, folderId, source, iconKind, defaultVisible, defaultZOrder, defaultOpacity, defaultScale, showLocked
            ));
        }
        if (findLayer(id) == null) {
            this.layers.add(new LayerEntry(
                id, name, folderId, source, iconKind, defaultVisible, defaultZOrder, defaultOpacity, defaultScale, showLocked
            ));
            save();
        }
    }

    public void resetDefaults() {
        MapLayerConfig fresh = createDefaults();
        for (LayerFolder ef : REGISTERED_EXT_FOLDERS) {
            if (fresh.findFolder(ef.id) == null) {
                fresh.folders.add(new LayerFolder(ef.id, ef.name, ef.colorRgb, true));
            }
        }
        for (LayerEntry el : REGISTERED_EXT_LAYERS) {
            if (fresh.findLayer(el.id) == null) {
                fresh.layers.add(new LayerEntry(
                    el.id, el.name, el.folderId, el.source, el.iconKind,
                    el.visible, el.zOrder, el.opacity, el.iconScale, el.showLocked
                ));
            }
        }
        MapBackendRegistry.active().registerNativeLegendLayers(fresh);
        this.folders = fresh.folders;
        this.layers = fresh.layers;
        this.syncFromExternalSettings();
        save();
    }

    private static MapLayerConfig createDefaults() {
        MapLayerConfig cfg = new MapLayerConfig();
        cfg.folders.add(new LayerFolder(FOLDER_EXPLORE, "探索与区域图例", 0x4FD6FF, true));
        cfg.layers.add(new LayerEntry(LAYER_REGION_TOWERS, "传送塔 / 锚点", FOLDER_EXPLORE, "ATLAS", "tower", true, 90, 100, 105, true));
        cfg.layers.add(new LayerEntry(LAYER_REGION_STATUES, "核心神像 / 主城标点", FOLDER_EXPLORE, "ATLAS", "statue", true, 85, 100, 110, true));
        cfg.layers.add(new LayerEntry(LAYER_REGION_LANDMARKS, "方尖碑与秘境星标", FOLDER_EXPLORE, "ATLAS", "star", true, 80, 100, 100, true));
        cfg.layers.add(new LayerEntry(LAYER_BORDER_MASK, "区域边界羽化雾罩", FOLDER_EXPLORE, "ATLAS", "border_mask", true, 26, 85, 100, true));
        cfg.layers.add(new LayerEntry(LAYER_HEATMAP, "停留时长热力图", FOLDER_EXPLORE, "ATLAS", "heatmap", false, 12, 55, 100, true));
        return cfg;
    }

    private void ensureIntegrity() {
        if (this.folders == null) this.folders = new ArrayList<>();
        if (this.layers == null) this.layers = new ArrayList<>();
        MapLayerConfig defaults = createDefaults();
        Set<String> folderIds = new HashSet<>();
        for (LayerFolder f : this.folders) {
            if (f != null && f.id != null) folderIds.add(f.id);
        }
        for (LayerFolder df : defaults.folders) {
            if (!folderIds.contains(df.id)) {
                this.folders.add(df);
                folderIds.add(df.id);
            }
        }
        Set<String> layerIds = new HashSet<>();
        for (LayerEntry e : this.layers) {
            if (e == null || e.id == null) continue;
            layerIds.add(e.id);
            if (!folderIds.contains(e.folderId)) e.folderId = FOLDER_EXPLORE;
            e.opacity = Math.max(20, Math.min(100, e.opacity));
            e.iconScale = Math.max(70, Math.min(160, e.iconScale));
        }
        for (LayerEntry dl : defaults.layers) {
            if (!layerIds.contains(dl.id)) {
                this.layers.add(dl);
                layerIds.add(dl.id);
            }
        }
    }

    public void syncFromExternalSettings() {
        WayfarerClientConfig ec = WayfarerClientConfig.get();
        setLocalVisible(LAYER_HEATMAP, ec.heatmapEnabled);
        LayerEntry heat = findLayer(LAYER_HEATMAP);
        if (heat != null) heat.opacity = Math.max(20, Math.min(100, ec.heatmapOpacity));
        setLocalVisible(LAYER_BORDER_MASK, ec.smoothRegionBorderMask);
        MapBackendRegistry.active().syncNativeLegendFromBackend(this);
    }

    public void setLocalVisible(String id, boolean visible) {
        LayerEntry e = findLayer(id);
        if (e != null) e.visible = visible;
    }

    public void applyExternal(LayerEntry entry) {
        if (entry == null) return;
        boolean eff = isEffectiveVisible(entry);
        WayfarerClientConfig ec = WayfarerClientConfig.get();
        if (LAYER_HEATMAP.equals(entry.id)) {
            ec.heatmapEnabled = eff;
            ec.heatmapOpacity = Math.max(WayfarerClientConfig.MIN_HEATMAP_OPACITY, Math.min(WayfarerClientConfig.MAX_HEATMAP_OPACITY, entry.opacity));
            if (!eff) MapBackendRegistry.active().clearHeatmap();
            WayfarerClientConfig.save();
        } else if (LAYER_BORDER_MASK.equals(entry.id)) {
            ec.smoothRegionBorderMask = eff;
            WayfarerClientConfig.save();
        } else if (!entry.isAtlasLayer()) {
            MapBackendRegistry.active().applyNativeLegendToBackend(this, entry);
        }
    }

    public LayerFolder findFolder(String folderId) {
        for (LayerFolder f : this.folders) {
            if (f.id.equals(folderId)) return f;
        }
        return null;
    }

    public LayerEntry findLayer(String layerId) {
        for (LayerEntry e : this.layers) {
            if (e.id.equals(layerId)) return e;
        }
        return null;
    }

    public boolean isEffectiveVisible(LayerEntry entry) {
        if (entry == null || !entry.visible) return false;
        LayerFolder folder = findFolder(entry.folderId);
        return folder == null || folder.visible;
    }

    public boolean isLayerVisible(String layerId) {
        return isEffectiveVisible(findLayer(layerId));
    }

    public LayerEntry layerForIconType(RegionDefinition.IconType iconType) {
        if (iconType == null) return findLayer(LAYER_REGION_TOWERS);
        return switch (iconType) {
            case TOWER -> findLayer(LAYER_REGION_TOWERS);
            case STATUE -> findLayer(LAYER_REGION_STATUES);
            case OBELISK, STAR -> findLayer(LAYER_REGION_LANDMARKS);
        };
    }

    public List<LayerEntry> layersInFolderTopFirst(String folderId) {
        List<LayerEntry> out = new ArrayList<>();
        for (LayerEntry e : this.layers) {
            if (folderId.equals(e.folderId)) out.add(e);
        }
        out.sort(Comparator.comparingInt((LayerEntry e) -> e.zOrder).reversed());
        return out;
    }

    public List<LayerEntry> allLayersTopFirst() {
        List<LayerEntry> out = new ArrayList<>(this.layers);
        out.sort(Comparator.comparingInt((LayerEntry e) -> e.zOrder).reversed());
        return out;
    }

    public List<LayerEntry> atlasLayersForStratum(RenderStratum stratum) {
        List<LayerEntry> out = new ArrayList<>();
        for (LayerEntry e : this.layers) {
            if (!e.isAtlasLayer() || LAYER_HEATMAP.equals(e.id)) continue;
            if (stratumFor(e) == stratum) out.add(e);
        }
        out.sort(Comparator.comparingInt(e -> e.zOrder));
        return out;
    }

    public RenderStratum stratumFor(LayerEntry entry) {
        if (entry == null) return RenderStratum.ABOVE_MARKERS;
        LayerEntry radar = findLayer(LAYER_BACKEND_RADAR);
        LayerEntry waypoints = findLayer(LAYER_BACKEND_WAYPOINTS);
        int radarZ = radar != null ? radar.zOrder : 50;
        int waypointsZ = waypoints != null ? waypoints.zOrder : 68;
        int lowCut = Math.min(radarZ, waypointsZ);
        int highCut = Math.max(radarZ, waypointsZ);
        if (entry.zOrder < lowCut) return RenderStratum.UNDER_MARKERS;
        if (entry.zOrder < highCut) return RenderStratum.MID_MARKERS;
        return RenderStratum.ABOVE_MARKERS;
    }

    public void setLayerVisible(String layerId, boolean visible) {
        LayerEntry e = findLayer(layerId);
        if (e == null) return;
        e.visible = visible;
        applyExternal(e);
        save();
    }

    public void setFolderVisible(String folderId, boolean visible) {
        LayerFolder f = findFolder(folderId);
        if (f == null) return;
        f.visible = visible;
        for (LayerEntry e : this.layers) {
            if (folderId.equals(e.folderId)) applyExternal(e);
        }
        save();
    }

    public void setAllVisible(boolean visible) {
        for (LayerFolder f : this.folders) f.visible = visible;
        for (LayerEntry e : this.layers) {
            e.visible = visible;
            applyExternal(e);
        }
        save();
    }

    public void moveLayerZ(String layerId, int delta) {
        List<LayerEntry> sorted = allLayersTopFirst();
        int idx = -1;
        for (int i = 0; i < sorted.size(); i++) {
            if (sorted.get(i).id.equals(layerId)) { idx = i; break; }
        }
        if (idx < 0) return;
        int targetIdx = Math.max(0, Math.min(sorted.size() - 1, idx - delta));
        if (targetIdx == idx) return;
        LayerEntry moved = sorted.remove(idx);
        sorted.add(targetIdx, moved);
        renumberZOrders(sorted);
        save();
    }

    public void bringLayerToTop(String layerId) {
        List<LayerEntry> sorted = allLayersTopFirst();
        LayerEntry target = null;
        for (int i = 0; i < sorted.size(); i++) {
            if (sorted.get(i).id.equals(layerId)) { target = sorted.remove(i); break; }
        }
        if (target != null) {
            sorted.add(0, target);
            renumberZOrders(sorted);
            save();
        }
    }

    public void sendLayerToBottom(String layerId) {
        List<LayerEntry> sorted = allLayersTopFirst();
        LayerEntry target = null;
        for (int i = 0; i < sorted.size(); i++) {
            if (sorted.get(i).id.equals(layerId)) { target = sorted.remove(i); break; }
        }
        if (target != null) {
            sorted.add(target);
            renumberZOrders(sorted);
            save();
        }
    }

    private static void renumberZOrders(List<LayerEntry> topFirst) {
        int n = topFirst.size();
        for (int i = 0; i < n; i++) topFirst.get(i).zOrder = (n - i) * 10;
    }

    public void moveFolder(String folderId, int listDelta) {
        int idx = -1;
        for (int i = 0; i < this.folders.size(); i++) {
            if (this.folders.get(i).id.equals(folderId)) { idx = i; break; }
        }
        if (idx < 0) return;
        int target = Math.max(0, Math.min(this.folders.size() - 1, idx + listDelta));
        if (target == idx) return;
        LayerFolder f = this.folders.remove(idx);
        this.folders.add(target, f);
        save();
    }

    public LayerFolder createCustomFolder(String name) {
        String clean = (name == null || name.isBlank()) ? "自定义分组" : name.trim();
        int[] palette = {0xC77DFF, 0xFF7B9C, 0x4FE3C1, 0xFFAE52, 0x7BA4FF, 0xD9E85B};
        int color = palette[this.folders.size() % palette.length];
        String id = "custom_" + Long.toHexString(System.currentTimeMillis() & 0xFFFFF);
        LayerFolder folder = new LayerFolder(id, clean, color, false);
        this.folders.add(folder);
        save();
        return folder;
    }

    public void renameFolder(String folderId, String newName) {
        LayerFolder f = findFolder(folderId);
        if (f != null && newName != null && !newName.isBlank()) {
            f.name = newName.trim();
            save();
        }
    }

    public boolean deleteCustomFolder(String folderId) {
        LayerFolder f = findFolder(folderId);
        if (f == null || f.builtin) return false;
        this.folders.remove(f);
        for (LayerEntry e : this.layers) {
            if (folderId.equals(e.folderId)) {
                e.folderId = FOLDER_EXPLORE;
                applyExternal(e);
            }
        }
        save();
        return true;
    }

    public void reassignLayerFolder(String layerId, String targetFolderId) {
        LayerEntry e = findLayer(layerId);
        LayerFolder f = findFolder(targetFolderId);
        if (e == null || f == null) return;
        e.folderId = f.id;
        applyExternal(e);
        save();
    }

    public void cycleLayerFolder(String layerId) {
        LayerEntry e = findLayer(layerId);
        if (e == null || this.folders.isEmpty()) return;
        int cur = 0;
        for (int i = 0; i < this.folders.size(); i++) {
            if (this.folders.get(i).id.equals(e.folderId)) { cur = i; break; }
        }
        reassignLayerFolder(layerId, this.folders.get((cur + 1) % this.folders.size()).id);
    }
}
