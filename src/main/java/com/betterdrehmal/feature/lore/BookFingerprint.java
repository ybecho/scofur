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
import java.util.*;

public class BookFingerprint {
    private static final long DISCOVERY_TTL_MS = 60_000L;
    private static final Set<String> PLACEHOLDER_TITLES = Set.of(
            "writable book turn written",
            "book and quill",
            "written book",
            "书与笔",
            "成书",
            ""
    );

    /**
     * Strict filter for periodic inventory scans: prevents archiving player's own unsigned drafts.
     * Allows signed written_book OR writable_book carrying custom map NBT (display.Name / Lore / CustomModelData).
     */
    public static boolean isAutoArchivableBook(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        NbtCompound nbt = stack.getNbt();
        if (nbt == null || !nbt.contains("pages", NbtElement.LIST_TYPE)) return false;
        if (nbt.getList("pages", NbtElement.STRING_TYPE).isEmpty()) return false;

        if (stack.isOf(Items.WRITTEN_BOOK)) {
            return true;
        }
        if (stack.isOf(Items.WRITABLE_BOOK)) {
            if (nbt.contains("CustomModelData")) return true;
            if (nbt.contains("display", NbtElement.COMPOUND_TYPE)) {
                NbtCompound disp = nbt.getCompound("display");
                if (disp.contains("Name", NbtElement.STRING_TYPE) || disp.contains("Lore", NbtElement.LIST_TYPE)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Permissive filter for explicit world interactions (lecterns / item frames).
     */
    public static boolean isWorldReadableBook(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        if (!stack.isOf(Items.WRITTEN_BOOK) && !stack.isOf(Items.WRITABLE_BOOK)) return false;
        NbtCompound nbt = stack.getNbt();
        return nbt != null && nbt.contains("pages", NbtElement.LIST_TYPE)
                && !nbt.getList("pages", NbtElement.STRING_TYPE).isEmpty();
    }

    public static List<String> extractPages(ItemStack stack) {
        List<String> out = new ArrayList<>();
        NbtCompound nbt = stack.getNbt();
        if (nbt == null || !nbt.contains("pages", NbtElement.LIST_TYPE)) return out;
        NbtList list = nbt.getList("pages", NbtElement.STRING_TYPE);
        for (int i = 0; i < list.size(); i++) {
            out.add(deserializeTextComponent(list.getString(i)));
        }
        return out;
    }

    public static String extractTitle(ItemStack stack, List<String> pages) {
        NbtCompound nbt = stack.getNbt();
        String candidate = "";

        if (nbt != null && nbt.contains("display", NbtElement.COMPOUND_TYPE)) {
            NbtCompound display = nbt.getCompound("display");
            if (display.contains("Name", NbtElement.STRING_TYPE)) {
                candidate = cleanPlainText(deserializeTextComponent(display.getString("Name")));
            }
        }
        if (isInvalidTitle(candidate) && nbt != null && nbt.contains("title", NbtElement.STRING_TYPE)) {
            candidate = cleanPlainText(deserializeTextComponent(nbt.getString("title")));
        }
        if (isInvalidTitle(candidate) && pages != null && !pages.isEmpty()) {
            for (String p : pages) {
                if (p == null) continue;
                for (String line : p.split("\r?\n")) {
                    String trimmed = cleanPlainText(line);
                    if (!trimmed.isBlank()) {
                        candidate = trimmed.length() > 36 ? trimmed.substring(0, 36) + "…" : trimmed;
                        break;
                    }
                }
                if (!isInvalidTitle(candidate)) break;
            }
        }
        return isInvalidTitle(candidate) ? "无题残页" : candidate;
    }

    public static String extractAuthor(ItemStack stack) {
        NbtCompound nbt = stack.getNbt();
        if (nbt != null && nbt.contains("author", NbtElement.STRING_TYPE)) {
            return cleanPlainText(deserializeTextComponent(nbt.getString("author")));
        }
        return "";
    }

    public static String deserializeTextComponent(String raw) {
        if (raw == null || raw.isBlank()) return "";
        String trimmed = raw.trim();
        if (trimmed.startsWith("{") || trimmed.startsWith("[") || (trimmed.startsWith("\"") && trimmed.endsWith("\""))) {
            try {
                Text parsed = Text.Serializer.fromJson(trimmed);
                if (parsed != null) {
                    return parsed.getString();
                }
            } catch (Exception ignored) {
            }
        }
        return raw;
    }

    public static String cleanPlainText(String s) {
        if (s == null) return "";
        // Strip legacy § formatting codes
        return s.replaceAll("§[0-9a-fk-orA-FK-OR]", "").trim();
    }

    private static boolean isInvalidTitle(String title) {
        if (title == null) return true;
        String norm = title.trim().toLowerCase(Locale.ROOT);
        return norm.isEmpty() || PLACEHOLDER_TITLES.contains(norm);
    }

    /**
     * Raw identity key, independent of the server's language resolution.
     * Mirrors the Python static-data builder exactly.
     */
    public static String rawContentKey(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return "";
        NbtCompound nbt = stack.getNbt();
        if (nbt == null) return "";
        String display = "";
        if (nbt.contains("display", NbtElement.COMPOUND_TYPE)) {
            NbtCompound d = nbt.getCompound("display");
            if (d.contains("Name", NbtElement.STRING_TYPE)) display = d.getString("Name");
        }
        String title = nbt.contains("title", NbtElement.STRING_TYPE) ? nbt.getString("title") : "";
        String author = nbt.contains("author", NbtElement.STRING_TYPE) ? nbt.getString("author") : "";
        StringBuilder sb = new StringBuilder("v1\n");
        sb.append(display).append('\n').append(title).append('\n').append(author).append('\n');
        if (nbt.contains("pages", NbtElement.LIST_TYPE)) {
            NbtList pages = nbt.getList("pages", NbtElement.STRING_TYPE);
            for (int i = 0; i < pages.size(); i++) {
                if (i > 0) sb.append('\n');
                sb.append(pages.getString(i));
            }
        }
        return sha256Full(sb.toString());
    }

    public static CatalogLoader.LoreIndexEntry findStaticBook(ItemStack stack) {
        return CatalogLoader.findBookByContentKey(rawContentKey(stack));
    }

    public static String computeId(String title, String author, List<String> pages) {
        StringBuilder sb = new StringBuilder();
        sb.append(title == null ? "" : title.trim()).append("|");
        sb.append(author == null ? "" : author.trim()).append("|");
        if (pages != null) {
            for (String p : pages) {
                sb.append(p == null ? "" : p.replaceAll("\s+", " ").trim()).append("\n");
            }
        }
        return sha256(sb.toString());
    }

    public static String resolveLocationName(PlayerCodexData data, String dim, int x, int y, int z,
                                             CatalogLoader.LoreIndexEntry matchedStatic, String fallbackRegionName) {
        long now = System.currentTimeMillis();
        // 1. Fresh native discovery place (within 60s TTL AND 150-block horizontal radius)
        if (data != null && data.lastDiscoveryPlace != null && !data.lastDiscoveryPlace.isBlank()
                && dim.equals(data.lastDiscoveryDim)
                && (now - data.lastDiscoveryTimestampMs) <= DISCOVERY_TTL_MS) {
            long dx = (long) x - data.lastDiscoveryX;
            long dz = (long) z - data.lastDiscoveryZ;
            if (dx * dx + dz * dz <= 150L * 150L) {
                return data.lastDiscoveryPlace;
            }
        }
        // 2. Static index location name
        if (matchedStatic != null && matchedStatic.locationName != null && !matchedStatic.locationName.isBlank()) {
            return matchedStatic.locationName;
        }
        // 3. Fallback region name
        return (fallbackRegionName == null || fallbackRegionName.isBlank()) ? "未知地点" : fallbackRegionName;
    }

    public static String resolveDisplayTitle(CatalogLoader.LoreIndexEntry entry) {
        if (entry == null) return "无题残页";
        if (entry.title != null && !entry.title.isBlank()) return entry.title;
        if (entry.locationName != null && !entry.locationName.isBlank()) return entry.locationName;
        return entry.id != null ? entry.id : "无题残页";
    }

    public static String sha256Full(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : hash) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (Exception e) {
            return Integer.toHexString(input.hashCode());
        }
    }

    public static String sha256(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 8 && i < hash.length; i++) {
                hex.append(String.format("%02x", hash[i]));
            }
            return hex.toString();
        } catch (Exception e) {
            return Integer.toHexString(input.hashCode());
        }
    }
}
