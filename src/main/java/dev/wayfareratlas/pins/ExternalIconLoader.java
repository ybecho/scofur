package dev.wayfareratlas.pins;

import com.mojang.blaze3d.platform.NativeImage;
import dev.wayfareratlas.util.MapPackLoader;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Dynamic runtime loader for custom RPG map-pack PNG icons from zip map packs or loose folders
 * ({@code icons/*.png}).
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
            List<MapPackLoader.PackEntry> entries = MapPackLoader.listFiles(worldSaveDir, "icons", ".png");
            for (MapPackLoader.PackEntry entry : entries) {
                registerPng(mc, entry);
            }
        };
        if (mc.isSameThread()) {
            task.run();
        } else {
            mc.execute(task);
        }
    }

    private static void registerPng(Minecraft mc, MapPackLoader.PackEntry entry) {
        String fname = entry.fileName();
        if (fname.length() <= 4) return;
        String key = fname.substring(0, fname.length() - 4).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_.-]", "_");
        if (key.isEmpty()) return;
        try (InputStream in = new ByteArrayInputStream(entry.bytes())) {
            NativeImage img = NativeImage.read(in);
            DynamicTexture tex = new DynamicTexture(img);
            ResourceLocation id = new ResourceLocation("wayfarer_atlas", "external_icon/" + key);
            mc.getTextureManager().register(id, tex);
            LOADED.put(key, id);
        } catch (Throwable t) {
            LOGGER.warn("Failed to load external icon {}: {}", entry.sourceLabel(), t.getMessage());
        }
    }
}
