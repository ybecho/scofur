package com.betterdrehmal.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public class ClientConfig {
    private static final Logger LOGGER = LoggerFactory.getLogger("BetterDrehmal/ClientConfig");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH = FabricLoader.getInstance().getConfigDir().resolve("better_drehmal_client.json");

    private static ClientConfig instance;

    /** Strict spoiler protection ON by default: NONE | HINT | GUIDE */
    public String uncompletedSpoilerMode = "NONE";
    /** Whether locked collectibles / star-map nodes reveal their item icon when spoiler mode is enabled */
    public boolean revealLockedIcons = false;
    /** Coordinates hidden by default: HIDDEN | FOUND_ONLY */
    public String coordinateDisplayMode = "HIDDEN";
    public boolean showFoundLocation = true;
    public boolean showInventoryButton = false;
    public boolean showPauseMenuButton = false;
    public List<String> codexBookNames = new ArrayList<>(List.of("德雷马尔行者手记", "Drehmal Traveler's Codex"));

    public static ClientConfig get() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        if (Files.exists(CONFIG_PATH)) {
            try (Reader r = Files.newBufferedReader(CONFIG_PATH, StandardCharsets.UTF_8)) {
                ClientConfig loaded = GSON.fromJson(r, ClientConfig.class);
                if (loaded != null) {
                    instance = loaded;
                    if (instance.uncompletedSpoilerMode == null) instance.uncompletedSpoilerMode = "NONE";
                    if (instance.coordinateDisplayMode == null) instance.coordinateDisplayMode = "HIDDEN";
                    if (instance.codexBookNames == null || instance.codexBookNames.isEmpty()) {
                        instance.codexBookNames = new ArrayList<>(List.of("德雷马尔行者手记", "Drehmal Traveler's Codex"));
                    }
                    return;
                }
            } catch (Exception e) {
                LOGGER.error("Failed to load better_drehmal_client.json, using defaults in memory without overwriting the file", e);
                instance = new ClientConfig();
                return;
            }
        }
        instance = new ClientConfig();
        save();
    }

    public static void save() {
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            try (Writer w = Files.newBufferedWriter(CONFIG_PATH, StandardCharsets.UTF_8)) {
                GSON.toJson(get(), w);
            }
        } catch (Exception e) {
            LOGGER.error("Failed to save better_drehmal_client.json", e);
        }
    }
}
