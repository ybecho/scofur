package dev.wayfareratlas.codex;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Lightweight per-player unlock state persisted on the server at
 * {@code <world>/wayfarer_atlas/players/<UUID>.json}.
 */
public class PlayerCodexData {
    public int schemaVersion = 3;
    public boolean codexOpened = false;
    public boolean codexItemGranted = false;
    public int towersActivated = 0;

    public Set<String> exploredCells = new LinkedHashSet<>();
    public Set<String> visitedRegions = new LinkedHashSet<>();
    public Set<String> unlockedAchievements = new LinkedHashSet<>();
    public Set<String> seenDiscoveryIds = new LinkedHashSet<>();
    public Set<String> collectedStaticIds = new LinkedHashSet<>();
    public Set<String> collectedCollectibles = new LinkedHashSet<>();
    public Map<String, Integer> deityDevotion = new LinkedHashMap<>();
    public Set<String> unlockedTowers = new LinkedHashSet<>();

    public String lastDiscoveryPlace = "";
    public String lastDiscoveryDim = "";
    public int lastDiscoveryX = 0;
    public int lastDiscoveryY = 0;
    public int lastDiscoveryZ = 0;
    public long lastDiscoveryTimestampMs = 0L;

    public Map<String, EntryState> unlockedEntries = new LinkedHashMap<>();

    public static class EntryState {
        public long unlockedAtMs = 0L;
        public boolean read = false;
        public boolean favorite = false;
        public boolean hidden = false;

        public EntryState() {}

        public EntryState(long unlockedAtMs) {
            this.unlockedAtMs = unlockedAtMs;
        }
    }

    public static class EntrySummary {
        public String id;
        public String staticId;
        public String title;
        public String author;
        public String entryType;
        public String sourceCarrier;
        public String regionId;
        public String locationName;
        public String storyline;
        public int foundX;
        public int foundY;
        public int foundZ;
        public boolean read;
        public boolean favorite;
        public boolean hidden;
        public int pageCount;

        public static EntrySummary fromMaster(CatalogLoader.LoreIndexEntry master, EntryState state) {
            EntrySummary s = new EntrySummary();
            s.id = master.id;
            s.staticId = master.id;
            s.title = (master.title != null && !master.title.isBlank()) ? master.title
                : (master.locationName != null && !master.locationName.isBlank() ? master.locationName : master.id);
            s.author = master.author != null ? master.author : ("HOLOTEXT".equals(master.type) ? "Holotext Archive" : "");
            s.entryType = master.type != null ? master.type : "BOOK";
            s.sourceCarrier = (master.carrier != null && !master.carrier.isBlank()) ? master.carrier
                : ("HOLOTEXT".equals(s.entryType) ? "全息终端" : "书籍");
            s.regionId = (master.regionId != null && !master.regionId.isBlank()) ? master.regionId : "central";
            s.locationName = (master.locationName != null && !master.locationName.isBlank()) ? master.locationName : "未知地点";
            s.storyline = (master.storyline != null && !master.storyline.isBlank()) ? master.storyline
                : ("HOLOTEXT".equals(s.entryType) ? "全息档案" : "书籍");
            s.foundX = master.x;
            s.foundY = master.y;
            s.foundZ = master.z;
            s.read = state != null && state.read;
            s.favorite = state != null && state.favorite;
            s.hidden = state != null && state.hidden;
            s.pageCount = master.pages == null ? 0 : master.pages.size();
            return s;
        }
    }

    public static class ClientSummaryPayload {
        public String loreCatalogHash = "";
        public int towersActivated;
        public double explorationPercent;
        public Set<String> visitedRegions = new LinkedHashSet<>();
        public Set<String> unlockedAchievements = new LinkedHashSet<>();
        public Set<String> collectedCollectibles = new LinkedHashSet<>();
        public Map<String, Integer> deityDevotion = new LinkedHashMap<>();
        public Set<String> unlockedTowers = new LinkedHashSet<>();
        public List<EntrySummary> entries = new ArrayList<>();
    }

    public double getExplorationPercent() {
        double pct = (this.exploredCells.size() * 100.0) / 2400.0;
        return Math.min(100.0, Math.round(pct * 10.0) / 10.0);
    }

    public int countBooks() {
        int c = 0;
        for (String staticId : this.unlockedEntries.keySet()) {
            CatalogLoader.LoreIndexEntry master = CatalogLoader.findLoreById(staticId);
            if (master != null && "BOOK".equals(master.type)) c++;
        }
        return c;
    }

    public int countHolotexts() {
        int c = 0;
        for (String staticId : this.unlockedEntries.keySet()) {
            CatalogLoader.LoreIndexEntry master = CatalogLoader.findLoreById(staticId);
            if (master != null && "HOLOTEXT".equals(master.type)) c++;
        }
        return c;
    }

    public ClientSummaryPayload toClientSummary() {
        ClientSummaryPayload p = new ClientSummaryPayload();
        p.loreCatalogHash = CatalogLoader.getLoreCatalogHash();
        p.towersActivated = this.towersActivated;
        p.explorationPercent = this.getExplorationPercent();
        p.visitedRegions.addAll(this.visitedRegions);
        p.unlockedAchievements.addAll(this.unlockedAchievements);
        p.collectedCollectibles.addAll(this.collectedCollectibles);
        if (this.deityDevotion != null) p.deityDevotion.putAll(this.deityDevotion);
        if (this.unlockedTowers != null) p.unlockedTowers.addAll(this.unlockedTowers);
        for (Map.Entry<String, EntryState> e : this.unlockedEntries.entrySet()) {
            CatalogLoader.LoreIndexEntry master = CatalogLoader.findLoreById(e.getKey());
            if (master != null) {
                p.entries.add(EntrySummary.fromMaster(master, e.getValue()));
            }
        }
        return p;
    }
}
