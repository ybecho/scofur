package com.betterdrehmal.data;

import com.google.gson.Gson;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * External-first static catalog loader:
 * 1. Auto-seeds default JSON templates into config/better_drehmal/ if missing.
 * 2. Loads all 4 static catalogs from config/better_drehmal/ (no JAR rebuild needed).
 * 3. Builds spoiler-safe GZIP payloads for server-to-client sync so multiplayer
 *    players never need to manually copy config files and never receive uncollected coords.
 */
public class CatalogLoader {
    private static final Logger LOGGER = LoggerFactory.getLogger("BetterDrehmal/CatalogLoader");
    private static final Gson GSON = new Gson();
    private static final AtomicInteger CATALOG_REVISION = new AtomicInteger(0);

    private static List<RegionDef> regions = new ArrayList<>();
    private static List<LoreIndexEntry> loreIndex = new ArrayList<>();
    private static List<CollectibleCategory> collectibleCategories = new ArrayList<>();
    private static List<CollectibleDef> collectibles = new ArrayList<>();
    private static String rootAdvancementId = "";
    private static List<AdvancementNode> advancements = new ArrayList<>();
    private static Map<String, String> discoveryPlaceNames = new LinkedHashMap<>();
    private static final Map<String, LoreIndexEntry> bookByContentKey = new HashMap<>();
    private static final Map<String, LoreIndexEntry> loreById = new HashMap<>();
    private static final Map<String, List<CollectibleDef>> collectiblesByItemId = new HashMap<>();
    private static final List<CollectibleDef> genericCollectibles = new ArrayList<>();
    private static final Map<String, Map<Long, List<LoreIndexEntry>>> holotextsByDimCell = new HashMap<>();
    private static final Map<String, Map<Long, List<RadarTarget>>> radarTargetsByDimCell = new HashMap<>();
    private static final int HOLOTEXT_CELL_SHIFT = 6; // 64x64 blocks
    private static final int RADAR_CELL_SHIFT = 5;    // 32x32 blocks
    private static String loreCatalogHash = "";

    public record RadarTarget(String id, boolean isCollectible, String type, String categoryId, String label, int x, int y, int z) {}

    public static class RegionDef {
        public String id;
        public String name;
        public String color;
        public int minX, maxX, minZ, maxZ;
        public int totalTowers;
        public int totalBooks;
    }

    public static class LoreIndexEntry {
        public String id;
        public String type; // BOOK | HOLOTEXT | FERVOR_STONE | CAT_MAP
        public String dimension;
        public int x, y, z;
        public String regionId;
        public String locationName;
        public String storyline;
        public String carrier;
        public String spoilerTier;
        /** Stable raw book key (or other content key); server-side only. */
        public String contentKey;
        /** Localized display title and full static pages; server-side only. */
        public String title;
        public String author;
        public java.util.List<String> pages;
        /** Holotext node identity and exact datapack trigger box. */
        public String nodeTag;
        public double triggerX, triggerY, triggerZ;
        public double triggerDx, triggerDy, triggerDz;
    }

    public static class CollectibleCategory {
        public String id;
        public String nameKey;
        public String iconItem;
    }

    public static class CollectibleDef {
        public String id;
        public String categoryId;
        public String name;
        public String nameKey;
        public String regionId;
        public String locationName;
        public String dimension;
        public int x, y, z;
        public int radius = 6;
        public String matchItemId;
        public int matchCustomModelData;
        public String matchNbtTag;
        public int matchMapId;
        public String matchDisplayNameContains;
        public String matchAdvancementId;
        public String hint;
        public String description;

        public CollectibleDef copySanitized(boolean revealCoords) {
            CollectibleDef c = new CollectibleDef();
            c.id = this.id;
            c.categoryId = this.categoryId;
            c.name = this.name;
            c.nameKey = this.nameKey;
            c.regionId = this.regionId;
            c.locationName = this.locationName;
            c.dimension = this.dimension;
            c.x = revealCoords ? this.x : 0;
            c.y = revealCoords ? this.y : 0;
            c.z = revealCoords ? this.z : 0;
            c.radius = this.radius;
            c.matchItemId = this.matchItemId;
            c.matchCustomModelData = this.matchCustomModelData;
            c.matchNbtTag = this.matchNbtTag;
            c.matchMapId = revealCoords ? this.matchMapId : 0;
            c.matchDisplayNameContains = this.matchDisplayNameContains;
            c.matchAdvancementId = this.matchAdvancementId;
            c.hint = this.hint;
            c.description = this.description;
            return c;
        }
    }

    public static class AdvancementNode {
        public String id;
        public String parentId;
        public String title;
        public String titleKey;
        public String iconItem;
        public int iconCustomModelData;
        public String branch;
        public int tier;
        public Double angleDeg;
        public Double distance;
        public String triggerType;
        public int targetValue;
        public String vanillaAdvancementId;
        public String hint;
        public String guide;
        public String lore;
    }

    public static class ClientCatalogPayload {
        public List<RegionDef> regions = new ArrayList<>();
        public List<CollectibleCategory> collectibleCategories = new ArrayList<>();
        public List<CollectibleDef> collectibles = new ArrayList<>();
        public String rootAdvancementId = "";
        public List<AdvancementNode> advancements = new ArrayList<>();
    }

    private static final String LORE_DATA_VERSION = "2.2.3-static";
    private static final int COLLECTIBLES_DATA_VERSION = 7;
    private static final int ADVANCEMENTS_DATA_VERSION = 2;
    private static final int LOCATIONS_DATA_VERSION = 2;

    private static class LoreIndexFile {
        String version;
        List<RegionDef> regions;
        List<LoreIndexEntry> entries;
    }

    private static class CollectiblesFile {
        List<CollectibleCategory> categories;
        List<CollectibleDef> items;
        int dataVersion;
    }

    private static class AdvancementsFile {
        int dataVersion;
        String rootNodeId;
        List<AdvancementNode> nodes;
    }

    private static class LocationsFile {
        int dataVersion;
        Map<String, String> discoveries;
    }

    public static Path getExternalDir() {
        return FabricLoader.getInstance().getConfigDir().resolve("better_drehmal");
    }

    public static void loadAll() {
        Path dir = getExternalDir();
        try {
            Files.createDirectories(dir);
        } catch (Exception e) {
            LOGGER.error("Failed to create config/better_drehmal directory", e);
        }

        ensureDefaultTemplate(dir, "lore_index.json");
        ensureDefaultTemplate(dir, "collectibles_catalog.json");
        ensureDefaultTemplate(dir, "advancements_catalog.json");
        ensureDefaultTemplate(dir, "locations_catalog.json");

        loadLoreIndex(dir);
        loadCollectibles(dir);
        loadAdvancements(dir);
        loadLocations(dir);
        rebuildIndexes();

        CATALOG_REVISION.incrementAndGet();
        LOGGER.info("Loaded catalogs from {}: {} regions, {} lore entries, {} collectibles, {} star-map nodes",
                dir, regions.size(), loreIndex.size(), collectibles.size(), advancements.size());
    }

    private static void ensureDefaultTemplate(Path dir, String fileName) {
        Path target = dir.resolve(fileName);
        if (Files.exists(target)) return;
        try (InputStream in = CatalogLoader.class.getResourceAsStream("/data/better_drehmal/" + fileName)) {
            if (in != null) {
                Files.copy(in, target);
                LOGGER.info("Seeded default catalog template: {}", target);
            }
        } catch (Exception e) {
            LOGGER.warn("Could not seed default template {}: {}", fileName, e.getMessage());
        }
    }

    private static Reader openCatalogReader(Path dir, String fileName) throws IOException {
        Path ext = dir.resolve(fileName);
        if (Files.exists(ext)) {
            return Files.newBufferedReader(ext, StandardCharsets.UTF_8);
        }
        return openBundledReader(fileName);
    }

    private static Reader openBundledReader(String fileName) {
        InputStream in = CatalogLoader.class.getResourceAsStream("/data/better_drehmal/" + fileName);
        if (in != null) {
            return new InputStreamReader(in, StandardCharsets.UTF_8);
        }
        return null;
    }

    private static long packCellKey(int cx, int cz) {
        return (((long) cx) << 32) | (cz & 0xFFFFFFFFL);
    }

    private static void rebuildIndexes() {
        bookByContentKey.clear();
        loreById.clear();
        collectiblesByItemId.clear();
        genericCollectibles.clear();
        holotextsByDimCell.clear();
        radarTargetsByDimCell.clear();
        Map<String, Integer> bookCountsByRegion = new HashMap<>();
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            for (LoreIndexEntry e : loreIndex) {
                if (e == null) continue;
                if (e.id != null && !e.id.isBlank()) {
                    loreById.putIfAbsent(e.id, e);
                }
                if ("BOOK".equals(e.type)) {
                    if (e.regionId != null && !e.regionId.isBlank()) {
                        bookCountsByRegion.merge(e.regionId, 1, Integer::sum);
                    }
                    if (e.contentKey != null && !e.contentKey.isBlank()) {
                        bookByContentKey.putIfAbsent(e.contentKey, e);
                    }
                }
                if ("HOLOTEXT".equals(e.type) && e.nodeTag != null && !e.nodeTag.isBlank()
                        && e.dimension != null && !e.dimension.isBlank()) {
                    int minCx = Math.floorDiv((int) Math.floor(e.triggerX - 2.0), 1 << HOLOTEXT_CELL_SHIFT);
                    int maxCx = Math.floorDiv((int) Math.ceil(e.triggerX + Math.max(e.triggerDx, 1.0) + 2.0), 1 << HOLOTEXT_CELL_SHIFT);
                    int minCz = Math.floorDiv((int) Math.floor(e.triggerZ - 2.0), 1 << HOLOTEXT_CELL_SHIFT);
                    int maxCz = Math.floorDiv((int) Math.ceil(e.triggerZ + Math.max(e.triggerDz, 1.0) + 2.0), 1 << HOLOTEXT_CELL_SHIFT);
                    Map<Long, List<LoreIndexEntry>> dimMap = holotextsByDimCell.computeIfAbsent(e.dimension, k -> new HashMap<>());
                    for (int cx = minCx; cx <= maxCx; cx++) {
                        for (int cz = minCz; cz <= maxCz; cz++) {
                            dimMap.computeIfAbsent(packCellKey(cx, cz), k -> new ArrayList<>(2)).add(e);
                        }
                    }
                }
                if (e.dimension != null && !e.dimension.isBlank()
                        && !"FERVOR_STONE".equals(e.type) && !"CAT_MAP".equals(e.type)) {
                    String lbl = "HOLOTEXT".equals(e.type) ? "全息档案" : "未收录书册";
                    RadarTarget rt = new RadarTarget(e.id, false, e.type == null ? "BOOK" : e.type, "", lbl, e.x, e.y, e.z);
                    long key = packCellKey(e.x >> RADAR_CELL_SHIFT, e.z >> RADAR_CELL_SHIFT);
                    radarTargetsByDimCell
                            .computeIfAbsent(e.dimension, k -> new HashMap<>())
                            .computeIfAbsent(key, k -> new ArrayList<>(4))
                            .add(rt);
                }
                md.update((e.id == null ? "" : e.id).getBytes(StandardCharsets.UTF_8));
                md.update((byte) '|');
                md.update((e.storyline == null ? "" : e.storyline).getBytes(StandardCharsets.UTF_8));
                md.update((byte) '|');
                md.update((e.title == null ? "" : e.title).getBytes(StandardCharsets.UTF_8));
                md.update((byte) '|');
                if (e.pages != null) {
                    for (String p : e.pages) {
                        md.update((p == null ? "" : p).getBytes(StandardCharsets.UTF_8));
                        md.update((byte) '\n');
                    }
                }
            }
            for (CollectibleDef c : collectibles) {
                if (c == null) continue;
                if (c.matchItemId != null && !c.matchItemId.isBlank()) {
                    collectiblesByItemId.computeIfAbsent(c.matchItemId, k -> new ArrayList<>(4)).add(c);
                } else {
                    genericCollectibles.add(c);
                }
                if (c.dimension != null && !c.dimension.isBlank() && (c.x != 0 || c.y != 0 || c.z != 0)) {
                    String lbl = "cat_maps".equals(c.categoryId) ? "彩蛋猫图"
                            : ("fervor_stones".equals(c.categoryId) ? "隐秘收集石" : "隐秘收集物");
                    RadarTarget rt = new RadarTarget(c.id, true, "COLLECTIBLE", c.categoryId == null ? "" : c.categoryId, lbl, c.x, c.y, c.z);
                    long key = packCellKey(c.x >> RADAR_CELL_SHIFT, c.z >> RADAR_CELL_SHIFT);
                    radarTargetsByDimCell
                            .computeIfAbsent(c.dimension, k -> new HashMap<>())
                            .computeIfAbsent(key, k -> new ArrayList<>(4))
                            .add(rt);
                }
            }
            for (RegionDef r : regions) {
                if (r != null && r.id != null) {
                    r.totalBooks = bookCountsByRegion.getOrDefault(r.id, 0);
                }
            }
            byte[] digest = md.digest();
            StringBuilder hex = new StringBuilder(16);
            for (int i = 0; i < 8 && i < digest.length; i++) {
                hex.append(String.format("%02x", digest[i]));
            }
            loreCatalogHash = hex.toString();
        } catch (Exception ex) {
            loreCatalogHash = Integer.toHexString(loreIndex.size());
        }
    }

    public static List<CollectibleDef> getCollectiblesByItemId(String itemId) {
        if (itemId == null || itemId.isBlank()) return List.of();
        return collectiblesByItemId.getOrDefault(itemId, List.of());
    }

    public static List<CollectibleDef> getGenericCollectibles() {
        return genericCollectibles;
    }

    public static List<LoreIndexEntry> getNearbyHolotexts(String dim, int blockX, int blockZ) {
        Map<Long, List<LoreIndexEntry>> dimMap = holotextsByDimCell.get(dim);
        if (dimMap == null || dimMap.isEmpty()) return List.of();
        List<LoreIndexEntry> bucket = dimMap.get(packCellKey(blockX >> HOLOTEXT_CELL_SHIFT, blockZ >> HOLOTEXT_CELL_SHIFT));
        return bucket == null ? List.of() : bucket;
    }

    public static Map<Long, List<RadarTarget>> getRadarGridForDimension(String dim) {
        return radarTargetsByDimCell.get(dim);
    }

    public static int getRadarCellShift() {
        return RADAR_CELL_SHIFT;
    }

    public static long radarCellKey(int cx, int cz) {
        return packCellKey(cx, cz);
    }

    public static LoreIndexEntry findBookByContentKey(String key) {
        if (key == null || key.isBlank()) return null;
        return bookByContentKey.get(key);
    }

    public static LoreIndexEntry findLoreById(String staticId) {
        if (staticId == null || staticId.isBlank()) return null;
        return loreById.get(staticId);
    }

    public static String getLoreCatalogHash() {
        return loreCatalogHash;
    }

    private static void loadLoreIndex(Path dir) {
        try (Reader r = openCatalogReader(dir, "lore_index.json")) {
            if (r == null) return;
            LoreIndexFile f = GSON.fromJson(r, LoreIndexFile.class);
            // Old external configs (2.x) lack full static text and correct dimensions.
            // Fall back to the bundled 3.x catalog; user-edited 3.x files still win.
            if (f == null || !LORE_DATA_VERSION.equals(f.version)) {
                try (Reader bundled = openBundledReader("lore_index.json")) {
                    if (bundled != null) f = GSON.fromJson(bundled, LoreIndexFile.class);
                }
            }
            if (f != null) {
                regions = f.regions != null ? f.regions : new ArrayList<>();
                loreIndex = f.entries != null ? f.entries : new ArrayList<>();
            }
        } catch (Exception e) {
            LOGGER.error("Failed to load lore_index.json", e);
        }
    }

    private static void loadCollectibles(Path dir) {
        try (Reader r = openCatalogReader(dir, "collectibles_catalog.json")) {
            if (r == null) return;
            CollectiblesFile f = GSON.fromJson(r, CollectiblesFile.class);
            if (f == null || f.dataVersion < COLLECTIBLES_DATA_VERSION) {
                try (Reader bundled = openBundledReader("collectibles_catalog.json")) {
                    if (bundled != null) f = GSON.fromJson(bundled, CollectiblesFile.class);
                }
            }
            if (f != null) {
                collectibleCategories = f.categories != null ? f.categories : new ArrayList<>();
                collectibles = f.items != null ? f.items : new ArrayList<>();
            }
        } catch (Exception e) {
            LOGGER.error("Failed to load collectibles_catalog.json", e);
        }
    }

    private static void loadAdvancements(Path dir) {
        try (Reader r = openCatalogReader(dir, "advancements_catalog.json")) {
            if (r == null) return;
            AdvancementsFile f = GSON.fromJson(r, AdvancementsFile.class);
            if (f == null || f.dataVersion < ADVANCEMENTS_DATA_VERSION) {
                try (Reader bundled = openBundledReader("advancements_catalog.json")) {
                    if (bundled != null) f = GSON.fromJson(bundled, AdvancementsFile.class);
                }
            }
            if (f != null) {
                rootAdvancementId = f.rootNodeId == null ? "" : f.rootNodeId;
                advancements = f.nodes != null ? f.nodes : new ArrayList<>();
            }
        } catch (Exception e) {
            LOGGER.error("Failed to load advancements_catalog.json", e);
        }
    }

    private static void loadLocations(Path dir) {
        try (Reader r = openCatalogReader(dir, "locations_catalog.json")) {
            if (r == null) return;
            LocationsFile f = GSON.fromJson(r, LocationsFile.class);
            if (f == null || f.dataVersion < LOCATIONS_DATA_VERSION) {
                try (Reader bundled = openBundledReader("locations_catalog.json")) {
                    if (bundled != null) f = GSON.fromJson(bundled, LocationsFile.class);
                }
            }
            if (f != null && f.discoveries != null) {
                discoveryPlaceNames = f.discoveries;
            } else {
                discoveryPlaceNames = new LinkedHashMap<>();
            }
        } catch (Exception e) {
            LOGGER.error("Failed to load locations_catalog.json", e);
        }
    }

    /**
     * Server-side: builds a spoiler-safe payload stripping uncollected coordinates.
     */
    public static byte[] encodeServerCatalogPayload(Set<String> collectedCollectibleIds) {
        ClientCatalogPayload payload = new ClientCatalogPayload();
        payload.regions = new ArrayList<>(regions);
        payload.collectibleCategories = new ArrayList<>(collectibleCategories);
        payload.rootAdvancementId = rootAdvancementId;
        payload.advancements = new ArrayList<>(advancements);

        for (CollectibleDef def : collectibles) {
            // Preserve location/coordinates in synced catalog so client-side HINT/GUIDE spoiler modes
            // can display uncollected locations & coordinates; NONE mode still hides them in UI.
            payload.collectibles.add(def.copySanitized(true));
        }
        return gzipUtf8(GSON.toJson(payload));
    }

    /**
     * Client-side: decodes authoritative catalog definitions synced from server
     * without mutating server-side static fields (safe for integrated singleplayer/LAN servers).
     */
    public static ClientCatalogPayload decodeServerCatalogPayload(byte[] compressed) {
        try {
            String json = gunzipUtf8(compressed);
            return GSON.fromJson(json, ClientCatalogPayload.class);
        } catch (Exception e) {
            LOGGER.error("Failed to decode synced server catalogs", e);
            return null;
        }
    }

    private static byte[] gzipUtf8(String text) {
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream();
             GZIPOutputStream gz = new GZIPOutputStream(baos)) {
            gz.write(text.getBytes(StandardCharsets.UTF_8));
            gz.finish();
            return baos.toByteArray();
        } catch (Exception e) {
            LOGGER.error("GZIP encode failed", e);
            return new byte[0];
        }
    }

    private static String gunzipUtf8(byte[] bytes) throws IOException {
        try (ByteArrayInputStream bais = new ByteArrayInputStream(bytes);
             GZIPInputStream gz = new GZIPInputStream(bais);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = gz.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return out.toString(StandardCharsets.UTF_8);
        }
    }

    public static int getCatalogRevision() { return CATALOG_REVISION.get(); }
    public static List<RegionDef> getRegions() { return regions; }
    public static int getTotalTowers() {
        int sum = 0;
        for (RegionDef r : regions) {
            if (r != null && r.totalTowers > 0) sum += r.totalTowers;
        }
        return sum > 0 ? sum : 32;
    }
    public static List<LoreIndexEntry> getLoreIndex() { return loreIndex; }
    public static List<CollectibleCategory> getCollectibleCategories() { return collectibleCategories; }
    public static List<CollectibleDef> getCollectibles() { return collectibles; }
    public static String getRootAdvancementId() { return rootAdvancementId; }
    public static List<AdvancementNode> getAdvancements() { return advancements; }
    public static Map<String, String> getDiscoveryPlaceNames() { return discoveryPlaceNames; }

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
        fallback.color = "GREEN";
        return fallback;
    }

    public static LoreIndexEntry matchNearEntry(String dim, int x, int y, int z, int tolerance, String expectedType) {
        long tolSq = (long) tolerance * tolerance;
        LoreIndexEntry best = null;
        long bestDistSq = Long.MAX_VALUE;
        for (LoreIndexEntry e : loreIndex) {
            if (e.dimension == null || !e.dimension.equals(dim)) continue;
            if (expectedType != null && !expectedType.equals(e.type)) continue;
            long dx = (long) e.x - x, dy = (long) e.y - y, dz = (long) e.z - z;
            long dSq = dx * dx + dy * dy + dz * dz;
            if (dSq <= tolSq && dSq < bestDistSq) {
                bestDistSq = dSq;
                best = e;
            }
        }
        return best;
    }
}
