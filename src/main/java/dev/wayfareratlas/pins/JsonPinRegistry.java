package dev.wayfareratlas.pins;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.wayfareratlas.api.MapPinProvider;
import dev.wayfareratlas.legend.MapLayerConfig;
import dev.wayfareratlas.region.RegionCondition;
import dev.wayfareratlas.region.RegionDefinition;
import dev.wayfareratlas.region.TriggerExpressionEngine;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Generic data-driven spoiler-safe POI/Pin loader reading {@code config/wayfarer_atlas/pins/*.json}
 * and {@code <world>/wayfarer_atlas/pins/*.json}.
 *
 * <p>Allows any RPG map pack to define custom folders, legend layers, icons (including external PNGs
 * from {@code config/wayfarer_atlas/icons/}), coordinates, and optional per-pin {@code unlockExpr}
 * conditions evaluated through {@link TriggerExpressionEngine} with zero Java coding.
 */
public final class JsonPinRegistry implements MapPinProvider {
    private static final Logger LOGGER = LoggerFactory.getLogger("wayfarer-atlas");
    private static final JsonPinRegistry INSTANCE = new JsonPinRegistry();

    private record RawPin(
        String dimension,
        MapPin pin,
        TriggerExpressionEngine.CompiledExpr unlockExpr
    ) {}

    private static volatile Map<String, List<RawPin>> byLayer = Map.of();

    private JsonPinRegistry() {}

    public static void initClient() {
        MapPinProvider.Registry.register(INSTANCE);
    }

    public static Path globalDir() {
        return FabricLoader.getInstance().getConfigDir().resolve("wayfarer_atlas").resolve("pins");
    }

    public static void reload(Path worldSaveDir) {
        Map<String, List<RawPin>> next = new HashMap<>();
        Path gDir = globalDir();
        try {
            Files.createDirectories(gDir);
        } catch (IOException ignored) {
        }
        loadFolder(gDir, next);
        if (worldSaveDir != null) {
            Path wDir = worldSaveDir.resolve("wayfarer_atlas").resolve("pins");
            if (Files.isDirectory(wDir)) {
                loadFolder(wDir, next);
            }
        }
        byLayer = next;
        int total = next.values().stream().mapToInt(List::size).sum();
        if (total > 0) {
            LOGGER.info("[Wayfarer Atlas] Loaded {} data-driven JSON map pins across {} layers", total, next.size());
        }
    }

    private static void loadFolder(Path dir, Map<String, List<RawPin>> out) {
        if (!Files.isDirectory(dir)) return;
        try (Stream<Path> s = Files.list(dir)) {
            s.filter(p -> Files.isRegularFile(p) && p.getFileName().toString().endsWith(".json"))
                .sorted()
                .forEach(p -> parseFile(p, out));
        } catch (IOException e) {
            LOGGER.warn("Failed to list pins dir {}", dir, e);
        }
    }

    private static void parseFile(Path file, Map<String, List<RawPin>> out) {
        try {
            JsonObject root = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            String defaultDim = root.has("dimension") ? root.get("dimension").getAsString() : "minecraft:overworld";
            String folderId = root.has("folderId") ? root.get("folderId").getAsString() : "custom_pins";
            String folderName = root.has("folderName") ? root.get("folderName").getAsString() : "自定义地图标点";
            int folderColor = parseRgb(root.has("folderColor") ? root.get("folderColor").getAsString() : null, 0x4FE3C1);

            String layerId = root.has("layerId") ? root.get("layerId").getAsString() : ("json_pins_" + file.getFileName().toString().replace(".json", ""));
            String layerName = root.has("layerName") ? root.get("layerName").getAsString() : layerId;
            String defaultIcon = root.has("icon") ? root.get("icon").getAsString() : "star";
            int zOrder = root.has("zOrder") ? root.get("zOrder").getAsInt() : 75;
            boolean defVis = !root.has("defaultVisible") || root.get("defaultVisible").getAsBoolean();

            MapLayerConfig cfg = MapLayerConfig.get();
            cfg.registerExtensionFolder(folderId, folderName, folderColor);
            cfg.registerExtensionLayer(layerId, layerName, folderId, defaultIcon, defVis, zOrder, 95, 95);

            if (!root.has("pins") || !root.get("pins").isJsonArray()) {
                return;
            }
            List<RawPin> list = out.computeIfAbsent(layerId, k -> new ArrayList<>());
            int idx = 0;
            for (JsonElement el : root.getAsJsonArray("pins")) {
                if (!el.isJsonObject()) continue;
                JsonObject o = el.getAsJsonObject();
                String id = o.has("id") ? o.get("id").getAsString() : (layerId + "_" + (++idx));
                String dim = o.has("dimension") ? o.get("dimension").getAsString() : defaultDim;
                String title = o.has("title") ? o.get("title").getAsString() : id;
                String subtitle = o.has("subtitle") ? o.get("subtitle").getAsString() : "";
                String status = o.has("status") ? o.get("status").getAsString() : "已发现";
                int statusRgb = parseRgb(o.has("statusColor") ? o.get("statusColor").getAsString() : null, 0x5CF2C4);
                int accentRgb = parseRgb(o.has("color") ? o.get("color").getAsString() : null, folderColor);
                String icon = o.has("icon") ? o.get("icon").getAsString() : defaultIcon;
                int x = o.has("x") ? o.get("x").getAsInt() : 0;
                int y = o.has("y") ? o.get("y").getAsInt() : 72;
                int z = o.has("z") ? o.get("z").getAsInt() : 0;

                TriggerExpressionEngine.CompiledExpr expr = null;
                if (o.has("unlockExpr") && !o.get("unlockExpr").getAsString().isBlank()) {
                    expr = TriggerExpressionEngine.compile(o.get("unlockExpr").getAsString());
                }
                MapPin pin = new MapPin(id, layerId, title, subtitle, status, statusRgb, accentRgb, x, y, z, icon, true);
                list.add(new RawPin(dim, pin, expr));
            }
        } catch (Exception e) {
            LOGGER.error("Failed to parse pins file {}", file, e);
        }
    }

    @Override
    public String id() {
        return "json_pins";
    }

    @Override
    public List<MapPin> pinsFor(String dimension, String layerId) {
        List<RawPin> raw = byLayer.get(layerId);
        if (raw == null || raw.isEmpty() || dimension == null) {
            return List.of();
        }
        Minecraft mc = Minecraft.getInstance();
        RegionCondition.TriggerContext ctx = (mc.level != null && mc.player != null)
            ? new RegionCondition.TriggerContext(null, mc.level, mc.player, null, false)
            : null;
        List<MapPin> visible = new ArrayList<>();
        for (RawPin r : raw) {
            if (!dimension.equals(r.dimension())) continue;
            if (r.unlockExpr() != null && (ctx == null || !r.unlockExpr().evalBoolean(ctx))) {
                continue;
            }
            visible.add(r.pin());
        }
        return visible;
    }

    private static int parseRgb(String hex, int fallback) {
        Integer parsed = RegionDefinition.parseHexRgb(hex);
        return parsed != null ? parsed : fallback;
    }
}
