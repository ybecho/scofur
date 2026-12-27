package com.betterdrehmal.data;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ServerInfo;
import net.minecraft.util.WorldSavePath;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.UUID;

public class ClientProfileStorage {
    private static final Logger LOGGER = LoggerFactory.getLogger("BetterDrehmal");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path PROFILES_ROOT = FabricLoader.getInstance().getConfigDir()
            .resolve("better_drehmal").resolve("profiles");

    private static PlayerCodexData cachedData = new PlayerCodexData();
    private static Path activeFile = null;

    public static PlayerCodexData getData() {
        return cachedData;
    }

    public static void replaceFromServer(PlayerCodexData synced) {
        if (synced != null) {
            cachedData = synced;
        }
    }

    public static void clearOnDisconnect() {
        cachedData = new PlayerCodexData();
        activeFile = null;
    }

    public static void loadForCurrentSession(MinecraftClient client) {
        if (client.player == null) return;
        UUID uuid = client.player.getUuid();
        String worldKey = resolveWorldKey(client);
        activeFile = PROFILES_ROOT.resolve(worldKey).resolve(uuid.toString() + ".json");
        if (Files.exists(activeFile)) {
            try {
                String json = Files.readString(activeFile, StandardCharsets.UTF_8);
                PlayerCodexData loaded = GSON.fromJson(json, PlayerCodexData.class);
                cachedData = loaded != null ? loaded : new PlayerCodexData();
                return;
            } catch (Exception e) {
                LOGGER.error("Failed to read client codex profile: {}", activeFile, e);
            }
        }
        cachedData = new PlayerCodexData();
    }

    public static void saveCurrent() {
        if (activeFile == null) return;
        try {
            Files.createDirectories(activeFile.getParent());
            Files.writeString(activeFile, GSON.toJson(cachedData), StandardCharsets.UTF_8);
        } catch (Exception e) {
            LOGGER.error("Failed to save client codex profile: {}", activeFile, e);
        }
    }

    private static String resolveWorldKey(MinecraftClient client) {
        String raw;
        if (client.isIntegratedServerRunning() && client.getServer() != null) {
            raw = "singleplayer:" + client.getServer().getSavePath(WorldSavePath.ROOT).getParent().getFileName().toString();
        } else {
            ServerInfo entry = client.getCurrentServerEntry();
            raw = "server:" + (entry != null ? entry.address.toLowerCase().trim() : "unknown");
        }
        return sha1Short(raw);
    }

    private static String sha1Short(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] bytes = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 8; i++) {
                sb.append(String.format("%02x", bytes[i]));
            }
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(input.hashCode());
        }
    }
}
