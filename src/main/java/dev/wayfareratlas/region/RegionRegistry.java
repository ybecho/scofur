package dev.wayfareratlas.region;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.wayfareratlas.api.ExploreEvents;
import dev.wayfareratlas.util.MapPackLoader;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Loads and compiles static region definition JSON files (plus optional PNG color masks) from:
 * <ol>
 *   <li>{@code config/wayfarer_atlas/regions/*.json}</li>
 *   <li>{@code <world_save>/wayfarer_atlas/regions/*.json} (higher priority override)</li>
 * </ol>
 */
public final class RegionRegistry {
    private static final Logger LOGGER = LoggerFactory.getLogger("wayfarer-atlas");
    public static final int SUPPORTED_SCHEMA = 1;
    private static final int DEFAULT_THEME_RGB = 0x55E6FF;

    /** Atomically swapped immutable map so background bakers & render threads never observe a half-cleared index. */
    private static volatile Map<String, RegionGridIndex> indices = Map.of();
    private static volatile Path lastWorldSaveDir;

    private RegionRegistry() {}

    public static Path globalRegionsDir() {
        return FabricLoader.getInstance().getConfigDir().resolve("wayfarer_atlas").resolve("regions");
    }

    public static void reload(Path worldSaveDir) {
        lastWorldSaveDir = worldSaveDir;
        Map<String, Map<String, RegionDefinition>> perDimDefs = new HashMap<>();
        Map<String, List<RegionGridIndex.MaskGrid>> perDimMasks = new HashMap<>();
        Map<String, RegionGridIndex.WorldBounds> perDimBounds = new HashMap<>();
        Map<String, Double> perDimFeather = new HashMap<>();

        List<MapPackLoader.PackEntry> entries = MapPackLoader.listFiles(worldSaveDir, "regions", ".json");
        for (MapPackLoader.PackEntry entry : entries) {
            parseEntry(worldSaveDir, entry, perDimDefs, perDimMasks, perDimBounds, perDimFeather);
        }

        List<String> zipPacks = MapPackLoader.discoverZipPackNames(worldSaveDir);
        if (!zipPacks.isEmpty()) {
            LOGGER.info("[Wayfarer Atlas] Active zip map packs: {}", zipPacks);
        }

        Map<String, RegionGridIndex> compiled = new HashMap<>();
        int totalRegions = 0;
        for (Map.Entry<String, Map<String, RegionDefinition>> entry : perDimDefs.entrySet()) {
            String dim = entry.getKey();
            List<RegionDefinition> list = new ArrayList<>(entry.getValue().values());
            List<RegionGridIndex.MaskGrid> masks = perDimMasks.getOrDefault(dim, List.of());
            RegionGridIndex.WorldBounds bounds = perDimBounds.get(dim);
            double feather = perDimFeather.getOrDefault(dim, 32.0);
            RegionGridIndex idx = RegionGridIndex.compile(dim, list, masks, bounds, feather);
            compiled.put(dim, idx);
            totalRegions += list.size();
        }

        indices = Collections.unmodifiableMap(compiled);
        // Disabled in v1.9.1: all regions are now unlocked exclusively via Light Orb absorption
        // instead of command-block / datapack function interception or expression polling triggers.
        // RegionTriggerFramework.rebuildEvaluators();
        // FunctionInterceptorRegistry.reload(worldSaveDir);
        ExploreEvents.fireRegionsReloaded();
        LOGGER.info("[Wayfarer Atlas] Loaded {} static regions across {} dimensions", totalRegions, compiled.size());
    }

    public static void reloadLast() {
        reload(lastWorldSaveDir);
    }

    public static RegionGridIndex indexFor(String dimension) {
        if (dimension == null) {
            return RegionGridIndex.empty("minecraft:overworld");
        }
        return indices.getOrDefault(dimension, RegionGridIndex.empty(dimension));
    }

    public static RegionGridIndex.CompiledRegion region(String dimension, String regionId) {
        return indexFor(dimension).get(regionId);
    }

    public static Map<String, RegionGridIndex> allIndices() {
        return indices;
    }

    private static void parseEntry(
        Path worldSaveDir,
        MapPackLoader.PackEntry entry,
        Map<String, Map<String, RegionDefinition>> perDimDefs,
        Map<String, List<RegionGridIndex.MaskGrid>> perDimMasks,
        Map<String, RegionGridIndex.WorldBounds> perDimBounds,
        Map<String, Double> perDimFeather
    ) {
        try {
            JsonObject root = JsonParser.parseString(entry.utf8()).getAsJsonObject();
            int schema = root.has("schemaVersion") ? root.get("schemaVersion").getAsInt() : 1;
            if (schema > SUPPORTED_SCHEMA) {
                LOGGER.warn("Skipping {} with unsupported schemaVersion={}", entry.sourceLabel(), schema);
                return;
            }
            String dimension = root.has("dimension") ? root.get("dimension").getAsString() : "minecraft:overworld";

            if (root.has("worldBounds") && root.get("worldBounds").isJsonObject()) {
                JsonObject wb = root.getAsJsonObject("worldBounds");
                if (wb.has("minX") && wb.has("minZ") && wb.has("maxX") && wb.has("maxZ")) {
                    int x0 = wb.get("minX").getAsInt();
                    int z0 = wb.get("minZ").getAsInt();
                    int x1 = wb.get("maxX").getAsInt();
                    int z1 = wb.get("maxZ").getAsInt();
                    perDimBounds.put(dimension, new RegionGridIndex.WorldBounds(
                        Math.min(x0, x1), Math.min(z0, z1), Math.max(x0, x1), Math.max(z0, z1)
                    ));
                }
            }
            if (root.has("renderOutwardFeatherBlocks") && root.get("renderOutwardFeatherBlocks").isJsonPrimitive()) {
                double f = root.get("renderOutwardFeatherBlocks").getAsDouble();
                perDimFeather.put(dimension, Math.max(0.0, Math.min(128.0, f)));
            }

            if (root.has("grid") && root.get("grid").isJsonObject()) {
                JsonObject grid = root.getAsJsonObject("grid");
                if (grid.has("maskImage")) {
                    String maskName = grid.get("maskImage").getAsString();
                    MapPackLoader.PackEntry imgEntry = MapPackLoader.findFile(worldSaveDir, "regions/" + maskName);
                    if (imgEntry != null) {
                        try {
                            BufferedImage img = ImageIO.read(new ByteArrayInputStream(imgEntry.bytes()));
                            if (img != null) {
                                int ox = grid.has("originBlockX") ? grid.get("originBlockX").getAsInt() : 0;
                                int oz = grid.has("originBlockZ") ? grid.get("originBlockZ").getAsInt() : 0;
                                int bpp = grid.has("blocksPerPixel") ? grid.get("blocksPerPixel").getAsInt() : 16;
                                perDimMasks.computeIfAbsent(dimension, k -> new ArrayList<>())
                                    .add(new RegionGridIndex.MaskGrid(img, ox, oz, Math.max(1, bpp)));
                            }
                        } catch (Throwable imgErr) {
                            LOGGER.warn("Skipping PNG mask {} (headless JRE or decode failure): {}", imgEntry.sourceLabel(), imgErr.getMessage());
                        }
                    } else {
                        LOGGER.warn("Region mask image {} referenced by {} not found", maskName, entry.sourceLabel());
                    }
                }
            }

            if (!root.has("regions") || !root.get("regions").isJsonArray()) {
                return;
            }
            Map<String, RegionDefinition> dimMap = perDimDefs.computeIfAbsent(dimension, k -> new LinkedHashMap<>());
            for (JsonElement el : root.getAsJsonArray("regions")) {
                if (!el.isJsonObject()) {
                    continue;
                }
                RegionDefinition def = parseRegion(el.getAsJsonObject(), dimension);
                if (def != null) {
                    dimMap.put(def.id, def);
                }
            }
        } catch (Exception e) {
            LOGGER.error("Failed to parse region config file {}", entry.sourceLabel(), e);
        }
    }

    private static RegionDefinition parseRegion(JsonObject obj, String dimension) {
        if (!obj.has("id")) {
            return null;
        }
        String id = obj.get("id").getAsString().trim();
        if (id.isEmpty()) {
            return null;
        }
        String name = obj.has("name") ? obj.get("name").getAsString() : id;
        String subtitle = obj.has("subtitle") ? obj.get("subtitle").getAsString() : "";
        Integer parsedTheme = obj.has("color") ? RegionDefinition.parseHexRgb(obj.get("color").getAsString()) : null;
        int themeRgb = parsedTheme != null ? parsedTheme : DEFAULT_THEME_RGB;
        RegionDefinition.IconType icon = obj.has("icon")
            ? RegionDefinition.IconType.parse(obj.get("icon").getAsString())
            : RegionDefinition.IconType.STATUE;

        BlockPos anchor = parseBlockPos(obj, "anchor");
        BlockPos orbPos = parseBlockPos(obj, "orbPos");
        BlockPos cinematicAnchor = parseBlockPos(obj, "cinematicAnchor");
        // Default TRUE for all regions in v1.9.1 (all regions use Light Orb absorption unless explicitly disabled)
        boolean useLightOrb = !(obj.has("useLightOrb") && obj.get("useLightOrb").isJsonPrimitive() && !obj.get("useLightOrb").getAsBoolean());

        Integer maskColor = obj.has("maskColor")
            ? RegionDefinition.parseHexRgb(obj.get("maskColor").getAsString())
            : null;

        List<RegionDefinition.ShapeSpec> shapes = new ArrayList<>();
        if (obj.has("shapes") && obj.get("shapes").isJsonArray()) {
            for (JsonElement el : obj.getAsJsonArray("shapes")) {
                if (el.isJsonObject()) {
                    RegionDefinition.ShapeSpec shape = parseShape(el.getAsJsonObject());
                    if (shape != null) {
                        shapes.add(shape);
                    }
                }
            }
        }

        RegionDefinition.TriggerSpec trigger = null;
        if (obj.has("trigger")) {
            JsonElement trigEl = obj.get("trigger");
            if (trigEl.isJsonObject()) {
                trigger = parseTrigger(trigEl.getAsJsonObject());
            } else if (trigEl.isJsonPrimitive() && trigEl.getAsJsonPrimitive().isString()) {
                // Shorthand: "trigger": "score('akhlo_rohma', 'towers') >= 1"
                JsonObject p = new JsonObject();
                p.addProperty("expr", trigEl.getAsString());
                trigger = new RegionDefinition.TriggerSpec(false, RegionDefinition.LogicMode.ALL, 20, "expr", null, p, List.of());
            }
        }
        return new RegionDefinition(
            id, name, subtitle, dimension, themeRgb, icon,
            anchor, orbPos != null ? orbPos : anchor, cinematicAnchor != null ? cinematicAnchor : anchor,
            useLightOrb, maskColor, shapes, trigger
        );
    }

    private static BlockPos parseBlockPos(JsonObject obj, String key) {
        if (obj.has(key) && obj.get(key).isJsonArray()) {
            JsonArray arr = obj.getAsJsonArray(key);
            if (arr.size() >= 3) {
                return new BlockPos(arr.get(0).getAsInt(), arr.get(1).getAsInt(), arr.get(2).getAsInt());
            }
        }
        return null;
    }

    private static RegionDefinition.ShapeSpec parseShape(JsonObject o) {
        String opRaw = o.has("op") ? o.get("op").getAsString().trim().toLowerCase() : "include";
        RegionDefinition.Op op = "exclude".equals(opRaw) ? RegionDefinition.Op.EXCLUDE : RegionDefinition.Op.INCLUDE;
        String typeRaw = o.has("type") ? o.get("type").getAsString().trim().toLowerCase() : "polygon";

        return switch (typeRaw) {
            case "rect" -> new RegionDefinition.ShapeSpec(
                op,
                RegionDefinition.ShapeType.RECT,
                null,
                null,
                o.get("minX").getAsDouble(),
                o.get("minZ").getAsDouble(),
                o.get("maxX").getAsDouble(),
                o.get("maxZ").getAsDouble(),
                0, 0, 0,
                null
            );
            case "circle" -> new RegionDefinition.ShapeSpec(
                op,
                RegionDefinition.ShapeType.CIRCLE,
                null,
                null,
                0, 0, 0, 0,
                o.get("centerX").getAsDouble(),
                o.get("centerZ").getAsDouble(),
                Math.abs(o.get("radius").getAsDouble()),
                null
            );
            case "chunks" -> {
                List<int[]> chunks = new ArrayList<>();
                if (o.has("list") && o.get("list").isJsonArray()) {
                    for (JsonElement e : o.getAsJsonArray("list")) {
                        if (e.isJsonArray() && e.getAsJsonArray().size() >= 2) {
                            JsonArray pair = e.getAsJsonArray();
                            chunks.add(new int[] {pair.get(0).getAsInt(), pair.get(1).getAsInt()});
                        }
                    }
                }
                yield new RegionDefinition.ShapeSpec(
                    op, RegionDefinition.ShapeType.CHUNKS, null, null, 0, 0, 0, 0, 0, 0, 0, chunks
                );
            }
            case "polygon" -> {
                double[][] outer = parseRing(o.get("outer"));
                List<double[][]> holes = new ArrayList<>();
                if (o.has("holes") && o.get("holes").isJsonArray()) {
                    for (JsonElement h : o.getAsJsonArray("holes")) {
                        double[][] ring = parseRing(h);
                        if (ring != null && ring.length >= 3) {
                            holes.add(ring);
                        }
                    }
                }
                yield new RegionDefinition.ShapeSpec(
                    op, RegionDefinition.ShapeType.POLYGON, outer, holes, 0, 0, 0, 0, 0, 0, 0, null
                );
            }
            default -> null;
        };
    }

    private static double[][] parseRing(JsonElement el) {
        if (el == null || !el.isJsonArray()) {
            return null;
        }
        JsonArray arr = el.getAsJsonArray();
        double[][] pts = new double[arr.size()][2];
        for (int i = 0; i < arr.size(); i++) {
            JsonArray p = arr.get(i).getAsJsonArray();
            pts[i][0] = p.get(0).getAsDouble();
            pts[i][1] = p.get(1).getAsDouble();
        }
        return pts;
    }

    private static RegionDefinition.TriggerSpec parseTrigger(JsonObject o) {
        int interval = o.has("intervalTicks") ? Math.max(10, o.get("intervalTicks").getAsInt()) : 20;
        if (o.has("conditions") && o.get("conditions").isJsonArray()) {
            RegionDefinition.LogicMode mode = RegionDefinition.LogicMode.parse(
                o.has("mode") ? o.get("mode").getAsString() : "all"
            );
            List<RegionDefinition.TriggerSpec> children = new ArrayList<>();
            for (JsonElement el : o.getAsJsonArray("conditions")) {
                if (el.isJsonObject()) {
                    children.add(parseTrigger(el.getAsJsonObject()));
                }
            }
            return new RegionDefinition.TriggerSpec(true, mode, interval, null, null, null, children);
        }
        String type = o.has("type") ? o.get("type").getAsString().trim()
            : ((o.has("expr") || o.has("expression") || o.has("code")) ? "expr" : "manual_only");
        String handler = o.has("handler") ? o.get("handler").getAsString().trim() : null;
        JsonObject params = o.has("params") && o.get("params").isJsonObject()
            ? o.getAsJsonObject("params").deepCopy()
            : new JsonObject();
        // Allow writing expr / expression / code directly on the trigger object without nesting inside "params"
        if (o.has("expr") && !params.has("expr")) {
            params.addProperty("expr", o.get("expr").getAsString());
        }
        if (o.has("expression") && !params.has("expression")) {
            params.addProperty("expression", o.get("expression").getAsString());
        }
        if (o.has("code") && !params.has("code")) {
            params.addProperty("code", o.get("code").getAsString());
        }
        if (handler == null && params.has("handler")) {
            handler = params.get("handler").getAsString().trim();
        }
        return new RegionDefinition.TriggerSpec(false, RegionDefinition.LogicMode.ALL, interval, type, handler, params, List.of());
    }
}
