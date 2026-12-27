package com.betterdrehmal.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class CommonConfig {
    private static final Logger LOGGER = LoggerFactory.getLogger("BetterDrehmal");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH = FabricLoader.getInstance().getConfigDir().resolve("better_drehmal.json");

    private static CommonConfig INSTANCE = new CommonConfig();

    public CodexSettings codex = new CodexSettings();
    public VillagerRerollSettings villagerReroll = new VillagerRerollSettings();
    public LoreRadarSettings loreRadar = new LoreRadarSettings();
    public ProgressionSettings progression = new ProgressionSettings();

    public static class CodexSettings {
        public boolean enabled = true;
        public boolean grantStarterBookOnFirstJoin = true;
        public String defaultBookName = "德雷马尔行者手记";
    }

    public static class VillagerRerollSettings {
        public boolean enabled = false;
        public int maxAutoRerolls = 500;
        public int rerollIntervalTicks = 5;
        public boolean protectPersistenceRequired = true;
        public boolean protectAnyCustomTag = false;
        public List<String> protectedTags = new ArrayList<>(Arrays.asList("m1", "vt_immune", "nah_native"));
    }

    public static class LoreRadarSettings {
        public boolean enabled = false;
        public String mode = "PULSE"; // OFF, PULSE, DIRECTION
        public int scanRadius = 32;
        public int scanIntervalTicks = 40;
        public boolean trackFervorStones = false;
        public boolean trackCatMaps = false;
    }

    public static class ProgressionSettings {
        public String towerScoreboardObjective = "towers";
        public int totalTowers = 32;
        public boolean broadcastAchievementsInChat = false;
    }

    public static CommonConfig get() {
        return INSTANCE;
    }

    public static void load() {
        if (Files.exists(CONFIG_PATH)) {
            try {
                String json = Files.readString(CONFIG_PATH, StandardCharsets.UTF_8);
                CommonConfig loaded = GSON.fromJson(json, CommonConfig.class);
                if (loaded != null) {
                    INSTANCE = loaded;
                }
            } catch (Exception e) {
                LOGGER.error("Failed to read better_drehmal.json, using defaults", e);
            }
        }
        save();
    }

    public static void save() {
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            Files.writeString(CONFIG_PATH, GSON.toJson(INSTANCE), StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.error("Failed to write better_drehmal.json", e);
        }
    }
}
