package com.betterdrehmal.feature.lore;

import com.betterdrehmal.data.CatalogLoader;
import com.betterdrehmal.data.PlayerCodexData;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtList;
import net.minecraft.text.Text;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class BookFingerprint {

    public static boolean isLoreBook(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        if (!stack.isOf(Items.WRITABLE_BOOK) && !stack.isOf(Items.WRITTEN_BOOK)) return false;
        List<String> pages = extractPages(stack);
        for (String p : pages) {
            if (p != null && !p.trim().isEmpty()) return true;
        }
        return false;
    }

    public static List<String> extractPages(ItemStack stack) {
        List<String> result = new ArrayList<>();
        NbtCompound nbt = stack.getNbt();
        if (nbt == null || !nbt.contains("pages", NbtElement.LIST_TYPE)) return result;
        NbtList list = nbt.getList("pages", NbtElement.STRING_TYPE);
        boolean isWritten = stack.isOf(Items.WRITTEN_BOOK);
        for (int i = 0; i < list.size(); i++) {
            String raw = list.getString(i);
            if (isWritten) {
                try {
                    Text t = Text.Serializer.fromJson(raw);
                    result.add(t != null ? t.getString() : raw);
                } catch (Exception e) {
                    result.add(raw);
                }
            } else {
                result.add(raw);
            }
        }
        return result;
    }

    public static String extractTitle(ItemStack stack, List<String> pages) {
        NbtCompound nbt = stack.getNbt();
        if (stack.isOf(Items.WRITTEN_BOOK) && nbt != null && nbt.contains("title", NbtElement.STRING_TYPE)) {
            String t = nbt.getString("title").trim();
            if (!t.isEmpty()) return t;
        }
        if (stack.hasCustomName()) {
            String custom = stack.getName().getString().trim();
            if (!custom.isEmpty()) return custom;
        }
        if (pages != null && !pages.isEmpty()) {
            String first = pages.get(0).replace("\n", " ").trim();
            if (!first.isEmpty()) {
                return first.length() > 16 ? first.substring(0, 16) + "…" : first;
            }
        }
        return "无题残页";
    }

    public static String extractAuthor(ItemStack stack) {
        NbtCompound nbt = stack.getNbt();
        if (stack.isOf(Items.WRITTEN_BOOK) && nbt != null && nbt.contains("author", NbtElement.STRING_TYPE)) {
            return nbt.getString("author");
        }
        return "";
    }

    public static String computeId(String title, String author, List<String> pages) {
        StringBuilder sb = new StringBuilder();
        sb.append(title == null ? "" : title.trim()).append("|");
        sb.append(author == null ? "" : author.trim()).append("|");
        if (pages != null) {
            for (String p : pages) {
                sb.append(p == null ? "" : p.replaceAll("\\s+", " ").trim()).append("\n");
            }
        }
        return sha256(sb.toString());
    }


    public static String resolveLocationName(PlayerCodexData data, String dim, int x, int y, int z,
                                             CatalogLoader.LoreIndexEntry matchedWiki, String fallbackRegionName) {
        // 1. 优先使用最近刚触发的中文原生探索地标（同维度 150 格内）
        if (data != null && data.lastDiscoveryPlace != null && !data.lastDiscoveryPlace.isBlank()
                && dim.equals(data.lastDiscoveryDim)) {
            long dx = (long) x - data.lastDiscoveryX;
            long dz = (long) z - data.lastDiscoveryZ;
            if (dx * dx + dz * dz <= 150L * 150L) {
                return data.lastDiscoveryPlace;
            }
        }
        // 2. 其次使用 Wiki 坐标索引匹配的地点名（4 格容差内）
        if (matchedWiki != null && matchedWiki.locationName != null && !matchedWiki.locationName.isBlank()) {
            return matchedWiki.locationName;
        }
        // 3. 兜底使用所属大区名
        return (fallbackRegionName == null || fallbackRegionName.isBlank()) ? "未知地点" : fallbackRegionName;
    }

    public static PlayerCodexData.ArchivedEntry buildEntry(
            ItemStack stack, String carrier, String dim, int x, int y, int z
    ) {
        return buildEntry(null, stack, carrier, dim, x, y, z);
    }

    public static PlayerCodexData.ArchivedEntry buildEntry(
            PlayerCodexData contextData, ItemStack stack, String carrier, String dim, int x, int y, int z
    ) {
        List<String> pages = extractPages(stack);
        String title = extractTitle(stack, pages);
        String author = extractAuthor(stack);
        String id = computeId(title, author, pages);

        PlayerCodexData.ArchivedEntry entry = new PlayerCodexData.ArchivedEntry();
        entry.id = id;
        entry.title = title;
        entry.author = author;
        entry.entryType = "BOOK";
        entry.sourceCarrier = carrier;
        entry.dimension = dim;
        entry.x = x;
        entry.y = y;
        entry.z = z;
        entry.pages = pages;
        entry.discoveredAt = System.currentTimeMillis();

        CatalogLoader.RegionDef region = CatalogLoader.resolveRegion(x, z);
        entry.regionId = region.id;
        entry.regionName = region.name;

        CatalogLoader.LoreIndexEntry matched = CatalogLoader.matchNearEntry(dim, x, y, z, 4);
        entry.locationName = resolveLocationName(contextData, dim, x, y, z, matched, region.name);
        if (matched != null && matched.storyline != null && !matched.storyline.isBlank()) {
            entry.storyline = matched.storyline;
        } else {
            entry.storyline = inferStoryline(title, pages, region.name);
        }
        return entry;
    }

    public static PlayerCodexData.ArchivedEntry buildHolotextEntry(
            String content, String dim, int x, int y, int z
    ) {
        return buildHolotextEntry(null, content, dim, x, y, z);
    }

    public static PlayerCodexData.ArchivedEntry buildHolotextEntry(
            PlayerCodexData contextData, String content, String dim, int x, int y, int z
    ) {
        String clean = content == null ? "" : content.trim();
        String title = clean.length() > 16 ? "全息：" + clean.substring(0, 14) + "…" : "全息：" + clean;
        List<String> pages = new ArrayList<>(Collections.singletonList(clean));
        String id = computeId("HOLOTEXT", "", pages);

        PlayerCodexData.ArchivedEntry entry = new PlayerCodexData.ArchivedEntry();
        entry.id = id;
        entry.title = title;
        entry.author = "全息投影";
        entry.entryType = "HOLOTEXT";
        entry.sourceCarrier = "全息投影";
        entry.dimension = dim;
        entry.x = x;
        entry.y = y;
        entry.z = z;
        entry.pages = pages;
        entry.discoveredAt = System.currentTimeMillis();

        CatalogLoader.RegionDef region = CatalogLoader.resolveRegion(x, z);
        entry.regionId = region.id;
        entry.regionName = region.name;
        CatalogLoader.LoreIndexEntry matched = CatalogLoader.matchNearEntry(dim, x, y, z, 8);
        entry.locationName = resolveLocationName(contextData, dim, x, y, z, matched, region.name);
        entry.storyline = "全息档案";
        return entry;
    }

    private static String inferStoryline(String title, List<String> pages, String regionName) {
        String combined = (title + " " + (pages.isEmpty() ? "" : pages.get(0))).toLowerCase();
        if (combined.contains("avsohm") || combined.contains("阿夫索姆") || combined.contains("av'sal") || combined.contains("阿夫萨尔")) {
            return "阿夫索姆纪元";
        }
        if (combined.contains("terminus") || combined.contains("枢纽") || combined.contains("传送塔")) {
            return "枢纽与传送网络";
        }
        if (combined.contains("神") || combined.contains("圣殿") || combined.contains("原初") || combined.contains("primordial")) {
            return "原初与神明传记";
        }
        return regionName + "见闻";
    }

    public static String sha256(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 16; i++) {
                sb.append(String.format("%02x", hash[i]));
            }
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(input.hashCode());
        }
    }
}
