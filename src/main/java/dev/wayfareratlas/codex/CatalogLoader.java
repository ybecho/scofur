package dev.wayfareratlas.codex;

import com.google.gson.Gson;
import dev.wayfareratlas.util.MapPackLoader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * External-first, 100% map-agnostic static catalog loader for Wayfarer Atlas.
 *
 * <p>Loads up to 6 external JSON catalogs from {@code config/wayfarer_atlas/codex/} (with
 * higher-priority world-save overrides at {@code <world>/wayfarer_atlas/codex/}):
 * {@code lore_index.json}, {@code collectibles_catalog.json}, {@code advancements_catalog.json},
 * {@code locations_catalog.json}, {@code deities_catalog.json}, and {@code waypoints_catalog.json}.
 * Zero map-specific content is hardcoded in Java.
 */
public final class CatalogLoader {
    private static final Logger LOGGER = LoggerFactory.getLogger("wayfarer-atlas");
    private static final Gson GSON = new Gson();
    private static final AtomicInteger CATALOG_REVISION = new AtomicInteger(0);

    private static final int HOLOTEXT_CELL_SHIFT = 6; // 64x64 blocks
    private static final int RADAR_CELL_SHIFT = 5;    // 32x32 blocks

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
        public String contentKey;
        public String title;
        public String author;
        public List<String> pages;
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

    /** Generic pantheon / faction / devotion entry loaded from {@code deities_catalog.json}. */
    public static class DeityDef {
        public String id;
        public String name;
        public String title;
        public String shrineLocation;
        public String dimension = "minecraft:overworld";
        public int x;
        public int y;
        public int z;
        public int maxLevel = 4;
        public long accentColor = 0xFF7BE8FFL;
        public String likedOfferings = "";
        public String lovedOfferings = "";
        public String adoredOfferings = "";
    }

    /** Generic fast-travel tower / waystone entry loaded from {@code waypoints_catalog.json}. */
    public static class WaypointNodeDef {
        public String id;
        public String regionId;
        public String nameZh;
        public String nameEn;
        public int x, y, z;
        public String hint = "";
        public List<String> matchKeys = new ArrayList<>();
    }

    /** Optional milestone advancement -> minimum unlocked waypoint count floor. */
    public static class MilestoneFloor {
        public String advancementId;
        public double ratio; // e.g. 0.25, 0.50, 0.75, 1.0 (or 0 to use minCount)
        public int minCount;
    }

    /** Sanitized fixed-slot metadata for BOOK / HOLOTEXT entries (no page body text to avoid spoilers). */
    public static class LoreSlotDef {
        public String id;
        public String type; // BOOK | HOLOTEXT
        public String storyline;
        public String regionId;
        public String locationName;
        public String carrier;
        public String dimension = "minecraft:overworld";
        public int x;
        public int y;
        public int z;
        public int pageCount;
    }

    public static class ClientCatalogPayload {
        public List<RegionDef> regions = new ArrayList<>();
        public List<CollectibleCategory> collectibleCategories = new ArrayList<>();
        public List<CollectibleDef> collectibles = new ArrayList<>();
        public List<LoreSlotDef> loreSlots = new ArrayList<>();
        public String rootAdvancementId = "";
        public List<AdvancementNode> advancements = new ArrayList<>();
        public List<DeityDef> deities = new ArrayList<>();
        public List<WaypointNodeDef> waypoints = new ArrayList<>();
    }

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

    private static class DeitiesFile {
        int dataVersion;
        List<DeityDef> deities;
    }

    private static class WaypointsFile {
        int dataVersion;
        List<String> storageNamespaces;
        List<MilestoneFloor> milestoneFloors;
        List<WaypointNodeDef> waypoints;
    }

    private static List<RegionDef> regions = new ArrayList<>();
    private static List<LoreIndexEntry> loreIndex = new ArrayList<>();
    private static List<CollectibleCategory> collectibleCategories = new ArrayList<>();
    private static List<CollectibleDef> collectibles = new ArrayList<>();
    private static String rootAdvancementId = "";
    private static List<AdvancementNode> advancements = new ArrayList<>();
    private static Map<String, String> discoveryPlaceNames = new LinkedHashMap<>();
    private static List<DeityDef> deities = new ArrayList<>();
    private static List<WaypointNodeDef> waypoints = new ArrayList<>();
    private static List<String> waypointStorageNamespaces = new ArrayList<>(List.of("terminus", "waypoints"));
    private static List<MilestoneFloor> milestoneFloors = new ArrayList<>();

    private static final Map<String, LoreIndexEntry> bookByContentKey = new HashMap<>();
    private static final Map<String, LoreIndexEntry> loreById = new HashMap<>();
    private static final Map<String, List<CollectibleDef>> collectiblesByItemId = new HashMap<>();
    private static final List<CollectibleDef> genericCollectibles = new ArrayList<>();
    private static final Map<String, Map<Long, List<LoreIndexEntry>>> holotextsByDimCell = new HashMap<>();
    private static final Map<String, Map<Long, List<RadarTarget>>> radarTargetsByDimCell = new HashMap<>();
    private static String loreCatalogHash = "";

    private CatalogLoader() {}

    public static Path getExternalDir() {
        return FabricLoader.getInstance().getConfigDir().resolve("wayfarer_atlas").resolve("codex");
    }

    private static volatile Path lastCatalogWorldDir;

    public static void loadAll(Path worldSaveDir) {
        lastCatalogWorldDir = worldSaveDir;
        MapPackLoader.ensurePacksDirectory();
        Path globalDir = getExternalDir();
        Path worldDir = worldSaveDir != null ? worldSaveDir.resolve("wayfarer_atlas").resolve("codex") : null;

        loadLoreIndex(globalDir, worldDir);
        loadCollectibles(globalDir, worldDir);
        loadAdvancements(globalDir, worldDir);
        loadLocations(globalDir, worldDir);
        loadDeities(globalDir, worldDir);
        loadWaypoints(globalDir, worldDir);
        rebuildIndexes();

        CATALOG_REVISION.incrementAndGet();
        LOGGER.info(
            "[Wayfarer Atlas] Loaded codex catalogs: {} regions, {} lore, {} collectibles, {} star-map nodes, {} deities, {} waypoints",
            regions.size(), loreIndex.size(), collectibles.size(), advancements.size(), deities.size(), waypoints.size()
        );
    }

    private static Reader openCatalogReader(Path globalDir, Path worldDir, String fileName) throws IOException {
        MapPackLoader.PackEntry entry = MapPackLoader.findFile(lastCatalogWorldDir, "codex/" + fileName);
        if (entry != null) {
            return new InputStreamReader(new ByteArrayInputStream(entry.bytes()), StandardCharsets.UTF_8);
        }
        InputStream in = CatalogLoader.class.getResourceAsStream("/data/wayfarer_atlas/templates/" + fileName);
        return in != null ? new InputStreamReader(in, StandardCharsets.UTF_8) : null;
    }

    private static void loadLoreIndex(Path globalDir, Path worldDir) {
        try (Reader r = openCatalogReader(globalDir, worldDir, "lore_index.json")) {
            if (r == null) { regions = new ArrayList<>(); loreIndex = new ArrayList<>(); return; }
            LoreIndexFile f = GSON.fromJson(r, LoreIndexFile.class);
            if (f != null) {
                regions = f.regions != null ? f.regions : new ArrayList<>();
                loreIndex = f.entries != null ? f.entries : new ArrayList<>();
            }
        } catch (Exception e) {
            LOGGER.error("Failed to load lore_index.json", e);
        }
    }

    private static void loadCollectibles(Path globalDir, Path worldDir) {
        try (Reader r = openCatalogReader(globalDir, worldDir, "collectibles_catalog.json")) {
            if (r == null) { collectibleCategories = new ArrayList<>(); collectibles = new ArrayList<>(); return; }
            CollectiblesFile f = GSON.fromJson(r, CollectiblesFile.class);
            if (f != null) {
                collectibleCategories = f.categories != null ? f.categories : new ArrayList<>();
                collectibles = f.items != null ? f.items : new ArrayList<>();
            }
        } catch (Exception e) {
            LOGGER.error("Failed to load collectibles_catalog.json", e);
        }
    }

    private static void loadAdvancements(Path globalDir, Path worldDir) {
        try (Reader r = openCatalogReader(globalDir, worldDir, "advancements_catalog.json")) {
            if (r == null) { rootAdvancementId = ""; advancements = new ArrayList<>(); return; }
            AdvancementsFile f = GSON.fromJson(r, AdvancementsFile.class);
            if (f != null) {
                rootAdvancementId = f.rootNodeId == null ? "" : f.rootNodeId;
                advancements = f.nodes != null ? f.nodes : new ArrayList<>();
            }
        } catch (Exception e) {
            LOGGER.error("Failed to load advancements_catalog.json", e);
        }
    }

    private static void loadLocations(Path globalDir, Path worldDir) {
        try (Reader r = openCatalogReader(globalDir, worldDir, "locations_catalog.json")) {
            if (r == null) { discoveryPlaceNames = new LinkedHashMap<>(); return; }
            LocationsFile f = GSON.fromJson(r, LocationsFile.class);
            discoveryPlaceNames = (f != null && f.discoveries != null) ? f.discoveries : new LinkedHashMap<>();
        } catch (Exception e) {
            LOGGER.error("Failed to load locations_catalog.json", e);
        }
    }

    private static void loadDeities(Path globalDir, Path worldDir) {
        try (Reader r = openCatalogReader(globalDir, worldDir, "deities_catalog.json")) {
            if (r == null) { deities = new ArrayList<>(); return; }
            DeitiesFile f = GSON.fromJson(r, DeitiesFile.class);
            deities = (f != null && f.deities != null) ? f.deities : new ArrayList<>();
        } catch (Exception e) {
            LOGGER.error("Failed to load deities_catalog.json", e);
        }
    }

    private static void loadWaypoints(Path globalDir, Path worldDir) {
        try (Reader r = openCatalogReader(globalDir, worldDir, "waypoints_catalog.json")) {
            if (r == null) { waypoints = new ArrayList<>(); milestoneFloors = new ArrayList<>(); return; }
            WaypointsFile f = GSON.fromJson(r, WaypointsFile.class);
            if (f != null) {
                waypoints = f.waypoints != null ? f.waypoints : new ArrayList<>();
                milestoneFloors = f.milestoneFloors != null ? f.milestoneFloors : new ArrayList<>();
                if (f.storageNamespaces != null && !f.storageNamespaces.isEmpty()) {
                    waypointStorageNamespaces = f.storageNamespaces;
                }
            }
        } catch (Exception e) {
            LOGGER.error("Failed to load waypoints_catalog.json", e);
        }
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
                if (e.id != null && !e.id.isBlank()) loreById.putIfAbsent(e.id, e);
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
                    radarTargetsByDimCell.computeIfAbsent(e.dimension, k -> new HashMap<>())
                        .computeIfAbsent(key, k -> new ArrayList<>(4)).add(rt);
                }
                md.update((e.id == null ? "" : e.id).getBytes(StandardCharsets.UTF_8));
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
                    RadarTarget rt = new RadarTarget(c.id, true, "COLLECTIBLE", c.categoryId == null ? "" : c.categoryId, "隐秘收集物", c.x, c.y, c.z);
                    long key = packCellKey(c.x >> RADAR_CELL_SHIFT, c.z >> RADAR_CELL_SHIFT);
                    radarTargetsByDimCell.computeIfAbsent(c.dimension, k -> new HashMap<>())
                        .computeIfAbsent(key, k -> new ArrayList<>(4)).add(rt);
                }
            }
            for (RegionDef r : regions) {
                if (r != null && r.id != null) {
                    r.totalBooks = bookCountsByRegion.getOrDefault(r.id, 0);
                }
            }
            byte[] digest = md.digest();
            StringBuilder hex = new StringBuilder(16);
            for (int i = 0; i < 8 && i < digest.length; i++) hex.append(String.format("%02x", digest[i]));
            loreCatalogHash = hex.toString();
        } catch (Exception ex) {
            loreCatalogHash = Integer.toHexString(loreIndex.size());
        }
    }

    public static byte[] encodeServerCatalogPayload(Set<String> collectedCollectibleIds) {
        ClientCatalogPayload payload = new ClientCatalogPayload();
        payload.regions = new ArrayList<>(regions);
        payload.collectibleCategories = new ArrayList<>(collectibleCategories);
        payload.rootAdvancementId = rootAdvancementId;
        payload.advancements = new ArrayList<>(advancements);
        // Auto-backfill deity shrine coordinates from collectibles matching shrineLocation if omitted in JSON
        for (DeityDef d : deities) {
            if (d != null && d.x == 0 && d.z == 0 && d.shrineLocation != null && !d.shrineLocation.isBlank()) {
                for (CollectibleDef c : collectibles) {
                    if (c != null && (c.x != 0 || c.z != 0) && d.shrineLocation.equals(c.locationName)) {
                        d.x = c.x;
                        d.y = c.y;
                        d.z = c.z;
                        d.dimension = (c.dimension == null || c.dimension.isBlank()) ? "minecraft:overworld" : c.dimension;
                        break;
                    }
                }
            }
        }
        payload.deities = new ArrayList<>(deities);
        payload.waypoints = new ArrayList<>(waypoints);
        for (CollectibleDef def : collectibles) {
            payload.collectibles.add(def.copySanitized(true));
        }
        for (LoreIndexEntry e : loreIndex) {
            if (e == null || e.id == null || e.id.isBlank()) continue;
            if (!"BOOK".equals(e.type) && !"HOLOTEXT".equals(e.type)) continue;
            LoreSlotDef slot = new LoreSlotDef();
            slot.id = e.id;
            slot.type = e.type;
            slot.storyline = e.storyline == null ? "" : e.storyline;
            slot.regionId = e.regionId == null ? "" : e.regionId;
            slot.locationName = e.locationName == null ? "" : e.locationName;
            slot.carrier = e.carrier == null ? "" : e.carrier;
            slot.dimension = (e.dimension == null || e.dimension.isBlank()) ? "minecraft:overworld" : e.dimension;
            slot.x = e.x;
            slot.y = e.y;
            slot.z = e.z;
            slot.pageCount = e.pages != null ? e.pages.size() : 0;
            payload.loreSlots.add(slot);
        }
        return gzipUtf8(GSON.toJson(payload));
    }

    public static ClientCatalogPayload decodeServerCatalogPayload(byte[] compressed) {
        try {
            return GSON.fromJson(gunzipUtf8(compressed), ClientCatalogPayload.class);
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
            return new byte[0];
        }
    }

    private static String gunzipUtf8(byte[] bytes) throws IOException {
        try (ByteArrayInputStream bais = new ByteArrayInputStream(bytes);
             GZIPInputStream gz = new GZIPInputStream(bais);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = gz.read(buf)) > 0) out.write(buf, 0, n);
            return out.toString(StandardCharsets.UTF_8);
        }
    }

    public static int getCatalogRevision() { return CATALOG_REVISION.get(); }
    public static List<RegionDef> getRegions() { return regions; }
    public static List<LoreIndexEntry> getLoreIndex() { return loreIndex; }
    public static List<CollectibleCategory> getCollectibleCategories() { return collectibleCategories; }
    public static List<CollectibleDef> getCollectibles() { return collectibles; }
    public static String getRootAdvancementId() { return rootAdvancementId; }
    public static List<AdvancementNode> getAdvancements() { return advancements; }
    public static Map<String, String> getDiscoveryPlaceNames() { return discoveryPlaceNames; }
    public static List<DeityDef> getDeities() { return deities; }
    public static List<WaypointNodeDef> getWaypoints() { return waypoints; }
    public static List<String> getWaypointStorageNamespaces() { return waypointStorageNamespaces; }
    public static List<MilestoneFloor> getMilestoneFloors() { return milestoneFloors; }
    public static String getLoreCatalogHash() { return loreCatalogHash; }

    public static List<WaypointNodeDef> getWaypointsByRegion(String regionId) {
        List<WaypointNodeDef> out = new ArrayList<>();
        if (regionId == null) return out;
        for (WaypointNodeDef w : waypoints) {
            if (regionId.equals(w.regionId)) out.add(w);
        }
        return out;
    }

    public static int getTotalWaypoints() {
        if (!waypoints.isEmpty()) return waypoints.size();
        int sum = 0;
        for (RegionDef r : regions) {
            if (r != null && r.totalTowers > 0) sum += r.totalTowers;
        }
        return sum > 0 ? sum : 1;
    }

    public static List<CollectibleDef> getCollectiblesByItemId(String itemId) {
        if (itemId == null || itemId.isBlank()) return List.of();
        return collectiblesByItemId.getOrDefault(itemId, List.of());
    }

    public static List<CollectibleDef> getGenericCollectibles() { return genericCollectibles; }

    public static List<LoreIndexEntry> getNearbyHolotexts(String dim, int blockX, int blockZ) {
        Map<Long, List<LoreIndexEntry>> dimMap = holotextsByDimCell.get(dim);
        if (dimMap == null || dimMap.isEmpty()) return List.of();
        List<LoreIndexEntry> bucket = dimMap.get(packCellKey(blockX >> HOLOTEXT_CELL_SHIFT, blockZ >> HOLOTEXT_CELL_SHIFT));
        return bucket == null ? List.of() : bucket;
    }

    public static Map<Long, List<RadarTarget>> getRadarGridForDimension(String dim) { return radarTargetsByDimCell.get(dim); }
    public static int getRadarCellShift() { return RADAR_CELL_SHIFT; }
    public static long radarCellKey(int cx, int cz) { return packCellKey(cx, cz); }
    public static LoreIndexEntry findBookByContentKey(String key) { return (key == null || key.isBlank()) ? null : bookByContentKey.get(key); }
    public static LoreIndexEntry findLoreById(String staticId) { return (staticId == null || staticId.isBlank()) ? null : loreById.get(staticId); }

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
}
