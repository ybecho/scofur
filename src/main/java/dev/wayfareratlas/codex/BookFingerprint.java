package dev.wayfareratlas.codex;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Computes raw NBT content fingerprints for written/writable books in MC 1.20.1 Official Mojang Mappings.
 */
public final class BookFingerprint {
    private static final long DISCOVERY_TTL_MS = 60_000L;
    private static final Set<String> PLACEHOLDER_TITLES = Set.of(
        "writable book turn written", "book and quill", "written book", "书与笔", "成书", ""
    );

    private BookFingerprint() {}

    public static boolean isAutoArchivableBook(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        CompoundTag nbt = stack.getTag();
        if (nbt == null || !nbt.contains("pages", Tag.TAG_LIST)) return false;
        if (nbt.getList("pages", Tag.TAG_STRING).isEmpty()) return false;

        if (stack.is(Items.WRITTEN_BOOK)) return true;
        if (stack.is(Items.WRITABLE_BOOK)) {
            if (nbt.contains("CustomModelData")) return true;
            if (nbt.contains("display", Tag.TAG_COMPOUND)) {
                CompoundTag disp = nbt.getCompound("display");
                if (disp.contains("Name", Tag.TAG_STRING) || disp.contains("Lore", Tag.TAG_LIST)) return true;
            }
        }
        return false;
    }

    public static boolean isWorldReadableBook(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        if (!stack.is(Items.WRITTEN_BOOK) && !stack.is(Items.WRITABLE_BOOK)) return false;
        CompoundTag nbt = stack.getTag();
        return nbt != null && nbt.contains("pages", Tag.TAG_LIST)
            && !nbt.getList("pages", Tag.TAG_STRING).isEmpty();
    }

    public static List<String> extractPages(ItemStack stack) {
        List<String> out = new ArrayList<>();
        CompoundTag nbt = stack.getTag();
        if (nbt == null || !nbt.contains("pages", Tag.TAG_LIST)) return out;
        ListTag list = nbt.getList("pages", Tag.TAG_STRING);
        for (int i = 0; i < list.size(); i++) {
            out.add(deserializeTextComponent(list.getString(i)));
        }
        return out;
    }

    public static String deserializeTextComponent(String raw) {
        if (raw == null || raw.isBlank()) return "";
        String trimmed = raw.trim();
        if (trimmed.startsWith("{") || trimmed.startsWith("[") || (trimmed.startsWith("\"") && trimmed.endsWith("\""))) {
            try {
                Component parsed = Component.Serializer.fromJson(trimmed);
                if (parsed != null) return parsed.getString();
            } catch (Exception ignored) {
            }
        }
        return raw;
    }

    public static String cleanPlainText(String s) {
        return s == null ? "" : s.replaceAll("§[0-9a-fk-orA-FK-OR]", "").trim();
    }

    public static String rawContentKey(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return "";
        CompoundTag nbt = stack.getTag();
        if (nbt == null) return "";
        String display = "";
        if (nbt.contains("display", Tag.TAG_COMPOUND)) {
            CompoundTag d = nbt.getCompound("display");
            if (d.contains("Name", Tag.TAG_STRING)) display = d.getString("Name");
        }
        String title = nbt.contains("title", Tag.TAG_STRING) ? nbt.getString("title") : "";
        String author = nbt.contains("author", Tag.TAG_STRING) ? nbt.getString("author") : "";
        StringBuilder sb = new StringBuilder("v1\n");
        sb.append(display).append('\n').append(title).append('\n').append(author).append('\n');
        if (nbt.contains("pages", Tag.TAG_LIST)) {
            ListTag pages = nbt.getList("pages", Tag.TAG_STRING);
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
}
