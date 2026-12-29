package dev.diorama.exploreradius.mixin;

import dev.diorama.MapSession;
import dev.diorama.SettingsScreen;
import dev.diorama.exploreradius.CompressedTileTextures;
import dev.diorama.exploreradius.ExploreConfig;
import dev.diorama.exploreradius.HardwareProfiler;
import dev.diorama.exploreradius.HeatmapCache;
import dev.diorama.exploreradius.MapLevelBridge;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Populates the dedicated "探索渲染" ({@code diorama.settings.explore_render}) tab inside
 * Diorama's {@link SettingsScreen} with exploration rules, tiered LOD caching (LOD 11..2),
 * live VRAM usage warnings, GPU DXT5 compression toggle + compatibility status, automatic
 * safety guard, one-click hardware recommendation, heatmap, and region-reveal controls.
 */
@Mixin(targets = "dev.diorama.SettingsScreen$SettingsTab", remap = false)
public abstract class SettingsTabMixin {
    @Shadow(remap = false)
    @Final
    private List<AbstractWidget> wide;

    @Shadow(remap = false)
    @Final
    private Set<AbstractWidget> headings;

    @Shadow(remap = false)
    abstract void toggle(String key, BooleanSupplier get, Consumer<Boolean> set);

    @Shadow(remap = false)
    abstract void slider(String key, int index, int count, IntConsumer set, IntFunction<Component> name);

    @Shadow(remap = false)
    abstract void open(String key, Component value, Runnable press);

    @Shadow(remap = false)
    abstract void heading(String key);

    @Shadow(remap = false)
    abstract void lastTwoSideBySide();

    @Unique
    private StringWidget der$vramStatusLine;

    @Unique
    private StringWidget der$hardwareLine;

    @Unique
    private StringWidget der$safetyNoticeLine;

    @Inject(method = "<init>", at = @At("TAIL"), remap = false, require = 0)
    private void der$populateExploreRenderTab(SettingsScreen outer, String key, CallbackInfo ci) {
        if (!"diorama.settings.explore_render".equals(key)) {
            return;
        }

        ExploreConfig cfg = ExploreConfig.get();
        HardwareProfiler.HardwareInfo hw = HardwareProfiler.probe();
        Font font = Minecraft.getInstance().font;

        // --- Top checkboxes (rendered in 2 neat columns by SettingsTab) ---
        this.toggle("explore_enabled", () -> cfg.enabled, v -> {
            cfg.enabled = v;
            ExploreConfig.save();
        });

        this.toggle("explore_circular", () -> cfg.circular, v -> {
            cfg.circular = v;
            ExploreConfig.save();
        });

        this.toggle("explore_update_seen", () -> cfg.allowExploredUpdates, v -> {
            cfg.allowExploredUpdates = v;
            ExploreConfig.save();
        });

        this.toggle("explore_cache_opt", () -> cfg.cacheOptimizeEnabled, v -> {
            cfg.cacheOptimizeEnabled = v;
            ExploreConfig.save();
            der$applyMapCacheReset();
            this.der$refreshStatusWidgets();
        });

        this.toggle("explore_gpu_compression", () -> cfg.gpuTextureCompression && hw.compressionSupported(), v -> {
            if (v && !CompressedTileTextures.probeSupportOnRenderThread()) {
                cfg.gpuTextureCompression = false;
                ExploreConfig.save();
                this.der$refreshStatusWidgets();
                return;
            }
            cfg.gpuTextureCompression = v;
            HardwareProfiler.enforceSafety(cfg);
            ExploreConfig.save();
            der$applyMapCacheReset();
            this.der$refreshStatusWidgets();
        });

        this.toggle("explore_gpu_compress_overview_only", () -> cfg.gpuCompressOverviewOnly, v -> {
            cfg.gpuCompressOverviewOnly = v;
            ExploreConfig.save();
            if (cfg.gpuTextureCompression) {
                der$applyMapCacheReset();
            }
            this.der$refreshStatusWidgets();
        });

        this.toggle("explore_auto_safety", () -> cfg.autoSafetyGuard, v -> {
            cfg.autoSafetyGuard = v;
            boolean fellBack = HardwareProfiler.enforceSafety(cfg);
            ExploreConfig.save();
            if (fellBack) {
                der$applyMapCacheReset();
                der$reinitScreen(outer);
            } else {
                this.der$refreshStatusWidgets();
            }
        });

        this.toggle("explore_heatmap", () -> cfg.heatmapEnabled, v -> {
            cfg.heatmapEnabled = v;
            ExploreConfig.save();
            if (!v) {
                HeatmapCache.clear();
            }
        });

        this.toggle("explore_region_system", () -> cfg.regionSystemEnabled, v -> {
            cfg.regionSystemEnabled = v;
            ExploreConfig.save();
        });

        this.toggle("explore_background_prebake", () -> cfg.backgroundPrebakeEnabled, v -> {
            cfg.backgroundPrebakeEnabled = v;
            ExploreConfig.save();
        });

        this.toggle("explore_prebake_in_save", () -> cfg.prebakeInWorldSave, v -> {
            cfg.prebakeInWorldSave = v;
            ExploreConfig.save();
        });

        this.toggle("explore_unlock_cinematic", () -> cfg.unlockCinematicEnabled, v -> {
            cfg.unlockCinematicEnabled = v;
            ExploreConfig.save();
        });

        // --- Hardware & Live VRAM Estimate Readout ---
        this.heading("explore_section_render");

        this.der$hardwareLine = this.der$addInfoLine(font, Component.literal(hw.shortSummary()).withStyle(ChatFormatting.GRAY));
        this.der$vramStatusLine = this.der$addInfoLine(font, Component.empty());
        this.der$safetyNoticeLine = this.der$addInfoLine(font, Component.empty());
        this.der$refreshStatusWidgets();

        // One-click hardware detection & recommended settings button
        this.open(
            "explore_detect_recommend",
            Component.translatable(
                hw.compressionSupported()
                    ? "diorama.settings.explore_detect_recommend.supported"
                    : "diorama.settings.explore_detect_recommend.fallback"
            ),
            () -> {
                HardwareProfiler.probe();
                HardwareProfiler.applyRecommended(cfg);
                der$applyMapCacheReset();
                der$reinitScreen(outer);
            }
        );

        // Pinned floor LOD slider: index 0 = LOD 11 (safest/smallest) .. index 9 = LOD 2 (finest/heaviest)
        int lodCount = ExploreConfig.MAX_PINNED_LOD - ExploreConfig.MIN_PINNED_LOD + 1; // 10 steps (11..2)
        int currentLodIdx = ExploreConfig.MAX_PINNED_LOD - cfg.pinnedMinLod;
        this.slider(
            "explore_pinned_lod",
            Math.max(0, Math.min(lodCount - 1, currentLodIdx)),
            lodCount,
            idx -> {
                int newLod = ExploreConfig.MAX_PINNED_LOD - idx;
                cfg.pinnedMinLod = newLod;
                boolean fellBack = HardwareProfiler.enforceSafety(cfg);
                ExploreConfig.save();
                der$applyMapCacheReset();
                if (fellBack) {
                    der$reinitScreen(outer);
                } else {
                    this.der$refreshStatusWidgets();
                }
            },
            idx -> {
                int lod = ExploreConfig.MAX_PINNED_LOD - idx;
                HardwareProfiler.UsageEstimate est = HardwareProfiler.estimate(
                    lod, cfg.maxStreamingTiles, cfg.gpuTextureCompression, cfg.gpuCompressOverviewOnly
                );
                ChatFormatting color = switch (est.risk()) {
                    case SAFE -> ChatFormatting.GREEN;
                    case CAUTION -> ChatFormatting.YELLOW;
                    case DANGER -> ChatFormatting.RED;
                };
                return Component.literal(String.format("LOD %d~11 (~%.0f MB)", lod, est.pinnedVramMb()))
                    .withStyle(color);
            }
        );

        // Streaming LRU cap slider (64..2048)
        int streamSteps = (ExploreConfig.MAX_STREAMING_TILES - ExploreConfig.MIN_STREAMING_TILES)
            / ExploreConfig.STREAMING_TILES_STEP + 1;
        int currentStreamIdx = (cfg.maxStreamingTiles - ExploreConfig.MIN_STREAMING_TILES)
            / ExploreConfig.STREAMING_TILES_STEP;
        this.slider(
            "explore_streaming_limit",
            Math.max(0, Math.min(streamSteps - 1, currentStreamIdx)),
            streamSteps,
            idx -> {
                cfg.maxStreamingTiles = ExploreConfig.MIN_STREAMING_TILES + idx * ExploreConfig.STREAMING_TILES_STEP;
                boolean fellBack = HardwareProfiler.enforceSafety(cfg);
                ExploreConfig.save();
                if (fellBack) {
                    der$reinitScreen(outer);
                } else {
                    this.der$refreshStatusWidgets();
                }
            },
            idx -> {
                int cap = ExploreConfig.MIN_STREAMING_TILES + idx * ExploreConfig.STREAMING_TILES_STEP;
                return Component.literal(cap + " tiles");
            }
        );

        // --- Exploration & Heatmap sliders ---
        this.heading("explore_section_radius");

        int radiusCount = ExploreConfig.MAX_RADIUS_CHUNKS - ExploreConfig.MIN_RADIUS_CHUNKS + 1;
        this.slider(
            "explore_radius",
            cfg.radiusChunks - ExploreConfig.MIN_RADIUS_CHUNKS,
            radiusCount,
            idx -> {
                cfg.radiusChunks = ExploreConfig.MIN_RADIUS_CHUNKS + idx;
                ExploreConfig.save();
            },
            idx -> {
                int chunks = ExploreConfig.MIN_RADIUS_CHUNKS + idx;
                return Component.literal(chunks + " chunks (" + (chunks * 16) + "m)");
            }
        );

        int opacitySteps = (ExploreConfig.MAX_HEATMAP_OPACITY - ExploreConfig.MIN_HEATMAP_OPACITY)
            / ExploreConfig.HEATMAP_OPACITY_STEP + 1;
        int currentOpacityIdx = (cfg.heatmapOpacity - ExploreConfig.MIN_HEATMAP_OPACITY)
            / ExploreConfig.HEATMAP_OPACITY_STEP;
        this.slider(
            "explore_heatmap_opacity",
            Math.max(0, Math.min(opacitySteps - 1, currentOpacityIdx)),
            opacitySteps,
            idx -> {
                cfg.heatmapOpacity = ExploreConfig.MIN_HEATMAP_OPACITY + idx * ExploreConfig.HEATMAP_OPACITY_STEP;
                ExploreConfig.save();
            },
            idx -> Component.literal((ExploreConfig.MIN_HEATMAP_OPACITY + idx * ExploreConfig.HEATMAP_OPACITY_STEP) + "%")
        );
        this.lastTwoSideBySide();
    }

    @Unique
    private StringWidget der$addInfoLine(Font font, Component text) {
        StringWidget widget = new StringWidget(text, font);
        this.headings.add(widget);
        this.wide.add(widget);
        return widget;
    }

    @Unique
    private void der$refreshStatusWidgets() {
        if (this.der$vramStatusLine == null) {
            return;
        }
        ExploreConfig cfg = ExploreConfig.get();
        HardwareProfiler.HardwareInfo hw = HardwareProfiler.current();
        HardwareProfiler.UsageEstimate est = HardwareProfiler.estimate(cfg);

        ChatFormatting color = switch (est.risk()) {
            case SAFE -> ChatFormatting.GREEN;
            case CAUTION -> ChatFormatting.YELLOW;
            case DANGER -> ChatFormatting.RED;
        };
        String riskTag = switch (est.risk()) {
            case SAFE -> "安全";
            case CAUTION -> "偏高";
            case DANGER -> "过高!";
        };
        String dxtTag = cfg.gpuTextureCompression && hw.compressionSupported()
            ? "DXT5已开"
            : (hw.compressionSupported() ? "DXT5可用" : "DXT5不支持");

        this.der$vramStatusLine.setMessage(Component.literal(String.format(
            "12K预估显存: %.0f MB [%s] | 预算:%d MB | %s",
            est.totalVramMb(), riskTag, hw.safeMapVramBudgetMb(), dxtTag
        )).withStyle(color));

        String notice = HardwareProfiler.lastSafetyNotice();
        if (notice == null || notice.isEmpty()) {
            this.der$safetyNoticeLine.visible = false;
        } else {
            this.der$safetyNoticeLine.visible = true;
            this.der$safetyNoticeLine.setMessage(Component.literal("⚠ " + notice).withStyle(ChatFormatting.GOLD));
        }
    }

    @Unique
    private static void der$applyMapCacheReset() {
        MapSession session = MapSession.get();
        if (session != null && (Object) session.map() instanceof MapLevelBridge bridge) {
            bridge.der$applyCacheSettingsNow();
        }
    }

    @Unique
    private static void der$reinitScreen(SettingsScreen outer) {
        Minecraft mc = Minecraft.getInstance();
        outer.init(mc, outer.width, outer.height);
    }
}
