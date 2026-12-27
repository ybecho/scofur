package com.betterdrehmal.data;

import com.google.gson.Gson;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class CatalogLoader {
    private static final Logger LOGGER = LoggerFactory.getLogger("BetterDrehmal");
    private static final Gson GSON = new Gson();

    private static List<AdvancementDef> advancements = new ArrayList<>();
    private static Set<String> customItemKeys = new HashSet<>();
    private static List<RegionDef> regions = new ArrayList<>();
    private static List<LoreIndexEntry> loreIndex = new ArrayList<>();
    private static Map<String, String> discoveryPlaceNames = new HashMap<>();

    public static class AdvancementCatalogFile {
        public List<AdvancementDef> advancements = new ArrayList<>();
    }

    public static class AdvancementDef {
        public String id = "";
        public String category = "path";
        public String frame = "TASK";
        public String icon = "minecraft:book";
        public String title = "";
        public String completedDesc = "";
        public String hintDesc = "";
        public String guideDesc = "";
        public String spoilerTier = "OPEN_WORLD";
        public String triggerType = "";
        public int targetValue = 1;
        public String parent = "";
        public String vanillaAdvancementId = "";
    }

    public static class ItemsCatalogFile {
        public List<ItemDef> items = new ArrayList<>();
    }

    public static class ItemDef {
        public String item = "";
        public int customModelData = 0;
        public String model = "";
    }

    public static class LoreIndexFile {
        public List<RegionDef> regions = new ArrayList<>();
        public List<LoreIndexEntry> entries = new ArrayList<>();
    }

    public static class RegionDef {
        public String id = "";
        public String name = "";
        public String color = "GREEN";
        public int minX, maxX, minZ, maxZ;
        public int totalTowers = 8;
    }

    public static class LocationsCatalogFile {
        public Map<String, String> discoveries = new HashMap<>();
    }

    public static class LoreIndexEntry {
        public String id = "";
        public String type = "BOOK";
        public String dimension = "minecraft:overworld";
        public int x, y, z;
        public String regionId = "central";
        public String locationName = "";
        public String storyline = "散落纪事";
        public String carrier = "箱子";
        public String spoilerTier = "OPEN_WORLD";
    }

    public static void loadAll() {
        loadAdvancements();
        loadItems();
        loadLoreIndex();
        loadLocations();
    }

    private static void loadAdvancements() {
        try (InputStream in = CatalogLoader.class.getResourceAsStream("/data/better_drehmal/advancements_catalog.json")) {
            if (in == null) return;
            AdvancementCatalogFile f = GSON.fromJson(new InputStreamReader(in, StandardCharsets.UTF_8), AdvancementCatalogFile.class);
            if (f != null && f.advancements != null) {
                advancements = f.advancements;
            }
        } catch (Exception e) {
            LOGGER.error("Failed to load advancements_catalog.json", e);
        }
    }

    private static void loadItems() {
        try (InputStream in = CatalogLoader.class.getResourceAsStream("/data/better_drehmal/items_catalog.json")) {
            if (in == null) return;
            ItemsCatalogFile f = GSON.fromJson(new InputStreamReader(in, StandardCharsets.UTF_8), ItemsCatalogFile.class);
            customItemKeys.clear();
            if (f != null && f.items != null) {
                for (ItemDef item : f.items) {
                    customItemKeys.add(item.item + "#" + item.customModelData);
                }
            }
        } catch (Exception e) {
            LOGGER.error("Failed to load items_catalog.json", e);
        }
    }

    private static void loadLoreIndex() {
        try (InputStream in = CatalogLoader.class.getResourceAsStream("/data/better_drehmal/lore_index.json")) {
            if (in == null) return;
            LoreIndexFile f = GSON.fromJson(new InputStreamReader(in, StandardCharsets.UTF_8), LoreIndexFile.class);
            if (f != null) {
                if (f.regions != null) regions = f.regions;
                if (f.entries != null) loreIndex = f.entries;
            }
        } catch (Exception e) {
            LOGGER.error("Failed to load lore_index.json", e);
        }
    }

    private static void loadLocations() {
        try (InputStream in = CatalogLoader.class.getResourceAsStream("/data/better_drehmal/locations_catalog.json")) {
            if (in == null) return;
            LocationsCatalogFile f = GSON.fromJson(new InputStreamReader(in, StandardCharsets.UTF_8), LocationsCatalogFile.class);
            if (f != null && f.discoveries != null) {
                discoveryPlaceNames = f.discoveries;
            }
        } catch (Exception e) {
            LOGGER.error("Failed to load locations_catalog.json", e);
        }
    }

    public static Map<String, String> getDiscoveryPlaceNames() { return discoveryPlaceNames; }
    public static List<AdvancementDef> getAdvancements() { return advancements; }
    public static boolean isKnownCustomItem(String itemId, int customModelData) {
        return customModelData > 0 && customItemKeys.contains(itemId + "#" + customModelData);
    }
    public static List<RegionDef> getRegions() { return regions; }
    public static List<LoreIndexEntry> getLoreIndex() { return loreIndex; }

    public static RegionDef resolveRegion(int x, int z) {
        for (RegionDef r : regions) {
            if ("outer".equals(r.id)) continue;
            if (x >= r.minX && x <= r.maxX && z >= r.minZ && z <= r.maxZ) return r;
        }
        for (RegionDef r : regions) {
            if ("outer".equals(r.id)) return r;
        }
        RegionDef fallback = new RegionDef();
        fallback.id = "central";
        fallback.name = "中央大区";
        return fallback;
    }

    public static LoreIndexEntry matchNearEntry(String dim, int x, int y, int z, int tolerance) {
        int tolSq = tolerance * tolerance;
        for (LoreIndexEntry e : loreIndex) {
            if (!e.dimension.equals(dim)) continue;
            int dx = e.x - x, dy = e.y - y, dz = e.z - z;
            if (dx * dx + dy * dy + dz * dz <= tolSq) return e;
        }
        return null;
    }
}
