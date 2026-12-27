package com.betterdrehmal.data;

import java.util.*;

public class PlayerCodexData {
    public boolean starterCodexGranted = false;
    public boolean codexOpened = false;

    public int towersActivated = 0;
    public int rerollLocks = 0;
    public int rerollAutoBuys = 0;

    public Set<String> unlockedAchievements = new LinkedHashSet<>();
    public Set<String> collectedCustomItems = new LinkedHashSet<>();
    public Set<String> collectedSecrets = new LinkedHashSet<>();
    public Set<String> visitedRegions = new LinkedHashSet<>();
    public Set<String> exploredCells = new HashSet<>();
    public Set<String> ignoredContainers = new HashSet<>();

    // 最近一次新触发的原生探索地标（用于给随后拾取/阅读的书自动标注中文发现地点）
    public Set<String> seenDiscoveryIds = new HashSet<>();
    public String lastDiscoveryPlace = "";
    public String lastDiscoveryDim = "minecraft:overworld";
    public int lastDiscoveryX = 0;
    public int lastDiscoveryY = 0;
    public int lastDiscoveryZ = 0;

    public Map<String, ArchivedEntry> entries = new LinkedHashMap<>();

    public static class ArchivedEntry {
        public String id = "";
        public String title = "";
        public String author = "";
        public String entryType = "BOOK"; // BOOK / HOLOTEXT
        public String sourceCarrier = "未知";
        public String dimension = "minecraft:overworld";
        public int x = 0;
        public int y = 0;
        public int z = 0;
        public String regionId = "central";
        public String regionName = "中央大区";
        public String locationName = ""; // 具体发现地点（如：独孤港 / 佳百耶 / Wiki 地标名）
        public String storyline = "散落纪事";
        public List<String> pages = new ArrayList<>();
        public long discoveredAt = 0L;

        public String readState = "UNREAD";
        public int lastPage = 0;
        public boolean favorite = false;
        public boolean hidden = false;
        public String note = "";

        public String joinedText() {
            if (pages == null || pages.isEmpty()) return "";
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < pages.size(); i++) {
                if (i > 0) sb.append("\n\n");
                sb.append(pages.get(i));
            }
            return sb.toString();
        }
    }

    public int countBooks() {
        int c = 0;
        for (ArchivedEntry e : entries.values()) {
            if ("BOOK".equals(e.entryType)) c++;
        }
        return c;
    }

    public int countHolotexts() {
        int c = 0;
        for (ArchivedEntry e : entries.values()) {
            if ("HOLOTEXT".equals(e.entryType)) c++;
        }
        return c;
    }

    public double getExplorationPercent() {
        double pct = (exploredCells.size() / 4500.0) * 100.0;
        return Math.min(100.0, Math.round(pct * 10.0) / 10.0);
    }

    public int countBooksInRegion(String regionId) {
        int c = 0;
        for (ArchivedEntry e : entries.values()) {
            if (regionId.equals(e.regionId)) c++;
        }
        return c;
    }
}
