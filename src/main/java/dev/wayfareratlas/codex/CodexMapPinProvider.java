package dev.wayfareratlas.codex;

import dev.wayfareratlas.api.MapPinProvider;
import dev.wayfareratlas.legend.MapLayerConfig;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * Built-in spoiler-safe {@link MapPinProvider} projecting the player's already-unlocked
 * Chronicle Codex Books, Holotexts, and Collected Relics directly into the unified map legend.
 */
public final class CodexMapPinProvider implements MapPinProvider {
    public static final String FOLDER_CODEX = "wayfarer_codex";
    public static final String LAYER_CODEX_BOOKS = "codex_lore_books";
    public static final String LAYER_CODEX_HOLOTEXTS = "codex_holotexts";
    public static final String LAYER_CODEX_COLLECTIBLES = "codex_collectibles";

    private static final CodexMapPinProvider INSTANCE = new CodexMapPinProvider();

    private volatile int lastRevision = -1;
    private volatile int lastEntryCount = -1;
    private volatile int lastCollectedCount = -1;
    private volatile List<MapPin> cachedBooks = List.of();
    private volatile List<MapPin> cachedHolotexts = List.of();
    private volatile List<MapPin> cachedCollectibles = List.of();

    private CodexMapPinProvider() {}

    public static void initClient() {
        MapLayerConfig cfg = MapLayerConfig.get();
        cfg.registerExtensionFolder(FOLDER_CODEX, "行记收集图例", 0xC77DFF);
        cfg.registerExtensionLayer(LAYER_CODEX_BOOKS, "行记 · 已收典籍", FOLDER_CODEX, "lore_book", true, 76, 95, 90);
        cfg.registerExtensionLayer(LAYER_CODEX_HOLOTEXTS, "行记 · 全息档案", FOLDER_CODEX, "holotext", true, 74, 95, 90);
        cfg.registerExtensionLayer(LAYER_CODEX_COLLECTIBLES, "行记 · 传奇遗物", FOLDER_CODEX, "collectible", true, 72, 95, 90);
        MapPinProvider.Registry.register(INSTANCE);
    }

    @Override
    public String id() {
        return "wayfarer_codex";
    }

    @Override
    public List<MapPin> pinsFor(String dimension, String layerId) {
        if (dimension == null) return List.of();
        this.refreshIfChanged();
        if (LAYER_CODEX_BOOKS.equals(layerId)) {
            return "minecraft:overworld".equals(dimension) ? this.cachedBooks : List.of();
        }
        if (LAYER_CODEX_HOLOTEXTS.equals(layerId)) {
            return "minecraft:overworld".equals(dimension) ? this.cachedHolotexts : List.of();
        }
        if (LAYER_CODEX_COLLECTIBLES.equals(layerId)) {
            List<MapPin> all = this.cachedCollectibles;
            if (all.isEmpty()) return List.of();
            List<MapPin> out = new ArrayList<>();
            String prefix = dimension + "|";
            for (MapPin p : all) {
                if (p.id().startsWith(prefix)) out.add(p);
            }
            return out;
        }
        return List.of();
    }

    private void refreshIfChanged() {
        PlayerCodexData.ClientSummaryPayload summary = ClientCodexCache.getSummary();
        if (summary == null) return;
        int rev = ClientCodexCache.getCatalogRevision();
        int entryCount = summary.entries == null ? 0 : summary.entries.size();
        int collectedCount = summary.collectedCollectibles == null ? 0 : summary.collectedCollectibles.size();
        if (rev == this.lastRevision && entryCount == this.lastEntryCount && collectedCount == this.lastCollectedCount) {
            return;
        }
        this.lastRevision = rev;
        this.lastEntryCount = entryCount;
        this.lastCollectedCount = collectedCount;

        List<MapPin> books = new ArrayList<>();
        List<MapPin> holos = new ArrayList<>();
        if (summary.entries != null) {
            for (PlayerCodexData.EntrySummary e : summary.entries) {
                if (e == null || (e.foundX == 0 && e.foundY == 0 && e.foundZ == 0)) continue;
                String loc = e.locationName == null ? "" : e.locationName.trim();
                String story = e.storyline == null ? "" : e.storyline.trim();
                String sub = loc.isEmpty() ? story : (story.isEmpty() ? loc : loc + " · " + story);
                if ("HOLOTEXT".equalsIgnoreCase(e.entryType)) {
                    holos.add(new MapPin(e.id, LAYER_CODEX_HOLOTEXTS, e.title, sub, "已解码", 0x5CE8FF, 0x4ED8FF, e.foundX, e.foundY, e.foundZ, "holotext", true));
                } else {
                    books.add(new MapPin(e.id, LAYER_CODEX_BOOKS, e.title, sub, "已收录", 0xFFD978, 0xF5BE52, e.foundX, e.foundY, e.foundZ, "lore_book", true));
                }
            }
        }

        List<MapPin> relics = new ArrayList<>();
        Set<String> collected = summary.collectedCollectibles;
        if (collected != null && !collected.isEmpty()) {
            for (CatalogLoader.CollectibleDef c : ClientCodexCache.getCollectibles()) {
                if (c == null || !collected.contains(c.id)) continue;
                if (c.x == 0 && c.y == 0 && c.z == 0) continue;
                String dim = (c.dimension == null || c.dimension.isBlank()) ? "minecraft:overworld" : c.dimension;
                relics.add(new MapPin(
                    dim + "|" + c.id, LAYER_CODEX_COLLECTIBLES,
                    (c.name == null || c.name.isBlank()) ? c.id : c.name,
                    c.locationName == null ? "" : c.locationName,
                    "已收集", 0xDF9BFF, 0xC77DFF, c.x, c.y, c.z, "collectible", true
                ));
            }
        }

        this.cachedBooks = Collections.unmodifiableList(books);
        this.cachedHolotexts = Collections.unmodifiableList(holos);
        this.cachedCollectibles = Collections.unmodifiableList(relics);
    }
}
