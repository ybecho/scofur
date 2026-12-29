package dev.wayfareratlas.pins;

import com.mojang.blaze3d.platform.NativeImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Dynamic runtime loader for custom RPG map-pack PNG icons placed in
 * {@code config/wayfarer_atlas/icons/*.png} or {@code <world>/wayfarer_atlas/icons/*.png}.
 *
 * <p>Allows swapping or adding map emblem artwork without rebuilding the mod JAR or creating
 * a Minecraft resource pack.
 */
public final class ExternalIconLoader {
    private static final Logger LOGGER = LoggerFactory.getLogger("wayfarer-atlas");
    private static final Map<String, ResourceLocation> LOADED = new ConcurrentHashMap<>();

    private ExternalIconLoader() {}

    public static Path globalDir() {
        return FabricLoader.getInstance().getConfigDir().resolve("wayfarer_atlas").resolve("icons");
    }

    /** Looks up a dynamically loaded external icon by key (filename without {@code .png}), or null. */
    public static ResourceLocation get(String iconKey) {
        if (iconKey == null || iconKey.isBlank()) {
            return null;
        }
        return LOADED.get(iconKey.trim().toLowerCase(Locale.ROOT));
    }

    /** Must be called on the Minecraft render thread (or schedules onto it safely). */
    public static void reload(Path worldSaveDir) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return;
        }
        Runnable task = () -> {
            Path gDir = globalDir();
            try {
                Files.createDirectories(gDir);
            } catch (IOException ignored) {
            }
            loadFolder(mc, gDir);
            if (worldSaveDir != null) {
                Path wDir = worldSaveDir.resolve("wayfarer_atlas").resolve("icons");
                if (Files.isDirectory(wDir)) {
                    loadFolder(mc, wDir);
                }
            }
        };
        if (mc.isSameThread()) {
            task.run();
        } else {
            mc.execute(task);
        }
    }

    private static void loadFolder(Minecraft mc, Path dir) {
        if (!Files.isDirectory(dir)) return;
        try (Stream<Path> s = Files.list(dir)) {
            s.filter(p -> Files.isRegularFile(p) && p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".png"))
                .sorted()
                .forEach(p -> registerPng(mc, p));
        } catch (IOException e) {
            LOGGER.warn("Failed to list external icons directory {}", dir, e);
        }
    }

    private static void registerPng(Minecraft mc, Path pngPath) {
        String fname = pngPath.getFileName().toString();
        String key = fname.substring(0, fname.length() - 4).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_.-]", "_");
        if (key.isEmpty()) return;
        try (InputStream in = Files.newInputStream(pngPath)) {
            NativeImage img = NativeImage.read(in);
            DynamicTexture tex = new DynamicTexture(img);
            ResourceLocation id = new ResourceLocation("wayfarer_atlas", "external_icon/" + key);
            mc.getTextureManager().register(id, tex);
            LOADED.put(key, id);
        } catch (Throwable t) {
            LOGGER.warn("Failed to load external icon {}: {}", pngPath, t.getMessage());
        }
    }
}
