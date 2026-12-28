package com.betterdrehmal.feature.lore;

import com.betterdrehmal.config.CommonConfig;
import com.betterdrehmal.data.CatalogLoader;
import com.betterdrehmal.data.PlayerCodexData;
import com.betterdrehmal.data.PrivateCodexStorage;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.text.TextContent;
import net.minecraft.text.TranslatableTextContent;

import java.util.*;

/**
 * Inspects raw server-side Text components before archiving holotexts.
 * Rejects obfuscated (§k) or corrupted/un-decoded holotext transmissions so
 * garbled text never pollutes the player's private pool or marks radar points collected.
 */
public class HolotextDetector {
    private static final List<String> CORRUPTED_MARKERS = List.of(
            "holotext_corrupted",
            "corrupted",
            "encrypted",
            "access denied",
            "signal lost",
            "信号加密",
            "数据损坏",
            "权限不足",
            "无法读取",
            "乱码"
    );

    public record DetectionResult(boolean archivedOrUpdated, boolean rejectedAsCorrupted, String title) {}

    /**
     * Mirrors the datapack's holotext trigger boxes. Called from the server tick;
     * records only the unlocked static ID in the player's state and returns newly unlocked master entries.
     */
    public static List<CatalogLoader.LoreIndexEntry> scanTriggers(ServerPlayerEntity player, PlayerCodexData data) {
        List<CatalogLoader.LoreIndexEntry> added = new ArrayList<>();
        if (player == null || data == null) return added;
        if (!CommonConfig.get().codex.enabled || !CommonConfig.get().codex.archiveDecodedHolotexts) return added;
        String dim = player.getServerWorld().getRegistryKey().getValue().toString();
        List<CatalogLoader.LoreIndexEntry> nearby = CatalogLoader.getNearbyHolotexts(dim, player.getBlockX(), player.getBlockZ());
        if (nearby.isEmpty()) return added;
        long now = System.currentTimeMillis();
        for (CatalogLoader.LoreIndexEntry e : nearby) {
            if (data.unlockedEntries.containsKey(e.id) || data.collectedStaticIds.contains(e.id)) continue;
            if (!isInTrigger(player, e)) continue;

            data.unlockedEntries.put(e.id, new PlayerCodexData.EntryState(now));
            data.collectedStaticIds.add(e.id);
            added.add(e);
        }
        if (!added.isEmpty()) {
            PrivateCodexStorage.markDirty(player.getUuid());
        }
        return added;
    }

    private static boolean isInTrigger(ServerPlayerEntity player, CatalogLoader.LoreIndexEntry e) {
        double px = player.getX(), py = player.getY(), pz = player.getZ();
        // The datapack uses very narrow boxes (often dx=0, dy=2, dz=0).
        // Add a small player-box tolerance so a player standing on the exact
        // trigger block is not missed due to client/server position rounding.
        double pad = 0.65;
        double minX = e.triggerX - pad;
        double maxX = e.triggerX + Math.max(e.triggerDx, 1.0) + pad;
        double minY = e.triggerY - pad;
        double maxY = e.triggerY + Math.max(e.triggerDy, 1.0) + pad;
        double minZ = e.triggerZ - pad;
        double maxZ = e.triggerZ + Math.max(e.triggerDz, 1.0) + pad;
        return px >= minX && px <= maxX && py >= minY && py <= maxY && pz >= minZ && pz <= maxZ;
    }

    public static DetectionResult onServerMessageToPlayer(ServerPlayerEntity player, Text message, boolean overlay) {
        // Holotext bodies are static transcriptions and the datapack's activation
        // marker is generic; chat must never be mistaken for the terminal text.
        return new DetectionResult(false, false, "");
    }

    private static boolean containsObfuscatedOrCorruptedComponent(Text text) {
        if (text == null) return false;
        Style style = text.getStyle();
        if (style != null && style.isObfuscated()) {
            String raw = text.getString();
            if (raw != null && !raw.isBlank()) {
                return true;
            }
        }
        TextContent content = text.getContent();
        if (content instanceof TranslatableTextContent tr) {
            String key = tr.getKey().toLowerCase(Locale.ROOT);
            if (key.contains("corrupt") || key.contains("encrypt") || key.contains("locked") || key.contains("garble")) {
                return true;
            }
        }
        for (Text sibling : text.getSiblings()) {
            if (containsObfuscatedOrCorruptedComponent(sibling)) {
                return true;
            }
        }
        return false;
    }

    private static boolean looksCorruptedPlainText(String plain) {
        String lower = plain.toLowerCase(Locale.ROOT);
        for (String marker : CORRUPTED_MARKERS) {
            if (lower.contains(marker)) return true;
        }
        // Reject strings dominated by replacement / box-drawing / garble symbols
        int weird = 0;
        for (int i = 0; i < plain.length(); i++) {
            char c = plain.charAt(i);
            if (c == '\uFFFD' || c == '?' || (c >= 0x2580 && c <= 0x259F)) {
                weird++;
            }
        }
        return plain.length() >= 10 && ((double) weird / plain.length()) > 0.35;
    }
}
