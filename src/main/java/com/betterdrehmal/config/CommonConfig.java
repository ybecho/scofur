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

public class CommonConfig {
    private static final Logger LOGGER = LoggerFactory.getLogger("BetterDrehmal/CommonConfig");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH = FabricLoader.getInstance().getConfigDir().resolve("better_drehmal.json");

    private static CommonConfig instance;

    public CodexSettings codex = new CodexSettings();
    public LoreRadarSettings loreRadar = new LoreRadarSettings();
    public VillagerRerollSettings villagerReroll = new VillagerRerollSettings();

    public static class CodexSettings {
        public boolean enabled = true;
        public boolean archiveLecternsAndFrames = true;
        public boolean archiveSignedInventoryBooks = true;
        public boolean archiveDecodedHolotexts = true;
        /** Optional override for Drehmal tower scoreboard objective name ("auto" = auto-detect) */
        public String towerScoreboardObjective = "auto";
        /** Optional override for Drehmal tower scoreboard holder/fake-player name ("auto" = auto-detect) */
        public String towerScoreboardHolder = "auto";
    }

    public static class LoreRadarSettings {
        public boolean enabled = false;
        public int scanRadius = 32;
        public int scanIntervalTicks = 40;
        public String mode = "VERTICAL"; // SIMPLE | VERTICAL
        public boolean trackBooks = true;
        public boolean trackHolotexts = true;
        public boolean trackCollectibles = true;
    }

    public static class VillagerRerollSettings {
        public boolean enabled = false;
        public int maxAutoAttempts = 64;
        public int cooldownMs = 150;
        public boolean protectNamedAndTaggedNpcs = true;
    }

    public static CommonConfig get() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        if (Files.exists(CONFIG_PATH)) {
            try (Reader r = Files.newBufferedReader(CONFIG_PATH, StandardCharsets.UTF_8)) {
                CommonConfig loaded = GSON.fromJson(r, CommonConfig.class);
                if (loaded != null) {
                    instance = loaded;
                    if (instance.codex == null) instance.codex = new CodexSettings();
                    if (instance.loreRadar == null) instance.loreRadar = new LoreRadarSettings();
                    if (instance.villagerReroll == null) instance.villagerReroll = new VillagerRerollSettings();
                    return;
                }
            } catch (Exception e) {
                LOGGER.error("Failed to load better_drehmal.json, using defaults in memory without overwriting the file", e);
                instance = new CommonConfig();
                return;
            }
        }
        instance = new CommonConfig();
        save();
    }

    public static void save() {
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            try (Writer w = Files.newBufferedWriter(CONFIG_PATH, StandardCharsets.UTF_8)) {
                GSON.toJson(get(), w);
            }
        } catch (Exception e) {
            LOGGER.error("Failed to save better_drehmal.json", e);
        }
    }
}
