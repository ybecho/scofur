package com.betterdrehmal.config;

import com.betterdrehmal.feature.tradereroll.RerollRule;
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
import java.util.Collections;
import java.util.List;

public class ClientConfig {
    private static final Logger LOGGER = LoggerFactory.getLogger("BetterDrehmal");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH = FabricLoader.getInstance().getConfigDir().resolve("better_drehmal_client.json");

    private static ClientConfig INSTANCE = new ClientConfig();

    // 仅原版普通书 (minecraft:book) 改名触发，默认：德雷马尔行者手记
    public List<String> codexBookNames = new ArrayList<>(Collections.singletonList("德雷马尔行者手记"));

    // 界面附加按钮默认关闭，全部收进配置文件
    public boolean showInventoryButton = false;
    public boolean showPauseMenuButton = false;

    // 是否在已找到/已归档条目中显示发现地点名称（未找到的永远不显示）
    public boolean showFoundLocation = true;

    // 坐标显示策略（仅配置文件控制）：
    // HIDDEN (默认：全部隐藏) / FOUND_ONLY (仅显示已找到/已归档物品的发现坐标，未找到的一律隐藏)
    public String coordinateDisplayMode = "HIDDEN";

    // 未完成成就剧透显示级别（仅配置文件控制，无游戏内开关）: NONE / HINT / GUIDE
    public String uncompletedSpoilerMode = "NONE";

    // 客户端默认雷达配置（服务端未装且开启时使用；默认关闭）
    public boolean clientRadarEnabled = false;
    public String clientRadarMode = "PULSE";

    // 村民自动刷新客户端侧偏好（仅在服务端也开启 villagerReroll 时生效）
    public boolean autoBuyToLock = false;
    public List<RerollRule> villagerRules = new ArrayList<>();

    public static ClientConfig get() {
        return INSTANCE;
    }

    public static void load() {
        if (Files.exists(CONFIG_PATH)) {
            try {
                String json = Files.readString(CONFIG_PATH, StandardCharsets.UTF_8);
                ClientConfig loaded = GSON.fromJson(json, ClientConfig.class);
                if (loaded != null) {
                    INSTANCE = loaded;
                }
            } catch (Exception e) {
                LOGGER.error("Failed to read better_drehmal_client.json, using defaults", e);
            }
        }
        if (INSTANCE.codexBookNames == null || INSTANCE.codexBookNames.isEmpty()) {
            INSTANCE.codexBookNames = new ArrayList<>(Collections.singletonList("德雷马尔行者手记"));
        }
        if (INSTANCE.coordinateDisplayMode == null || INSTANCE.coordinateDisplayMode.isBlank()) {
            INSTANCE.coordinateDisplayMode = "HIDDEN";
        }
        if (INSTANCE.villagerRules == null || INSTANCE.villagerRules.isEmpty()) {
            INSTANCE.villagerRules = new ArrayList<>();
            INSTANCE.villagerRules.add(RerollRule.enchantment("minecraft:mending", 1, 20));
        }
        save();
    }

    public static void save() {
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            Files.writeString(CONFIG_PATH, GSON.toJson(INSTANCE), StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.error("Failed to write better_drehmal_client.json", e);
        }
    }

    public boolean shouldShowFoundCoordinates() {
        return "FOUND_ONLY".equalsIgnoreCase(coordinateDisplayMode);
    }

    public SpoilerMode getSpoilerMode() {
        if ("HINT".equalsIgnoreCase(uncompletedSpoilerMode)) return SpoilerMode.HINT;
        if ("GUIDE".equalsIgnoreCase(uncompletedSpoilerMode)) return SpoilerMode.GUIDE;
        return SpoilerMode.NONE;
    }

    public enum SpoilerMode {
        NONE, HINT, GUIDE
    }
}
