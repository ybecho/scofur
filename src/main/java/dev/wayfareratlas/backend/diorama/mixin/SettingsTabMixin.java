package dev.wayfareratlas.backend.diorama.mixin;

import dev.diorama.MapSession;
import dev.diorama.SettingsScreen;
import dev.wayfareratlas.backend.diorama.MapLevelBridge;
import dev.wayfareratlas.codex.client.WayfarerConfigScreen;
import dev.wayfareratlas.config.WayfarerClientConfig;
import dev.wayfareratlas.legend.LegendLayersScreen;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Clean, uncluttered "探索渲染" ({@code diorama.settings.explore_render}) tab inside Diorama's
 * {@link SettingsScreen}: keeps only quick exploration controls on the top page and routes
 * detailed settings, Legend Layers, and (when unlocked via {@code /wayfarer dev on}) Dev Tools
 * to {@link WayfarerConfigScreen} &amp; {@link LegendLayersScreen}.
 */
@Mixin(targets = "dev.diorama.SettingsScreen$SettingsTab", remap = false)
public abstract class SettingsTabMixin {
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

    @Inject(method = "<init>", at = @At("TAIL"), remap = false, require = 0)
    private void der$populateExploreRenderTab(SettingsScreen outer, String key, CallbackInfo ci) {
        if (!"diorama.settings.explore_render".equals(key)) {
            return;
        }

        WayfarerClientConfig cfg = WayfarerClientConfig.get();

        // --- Quick core toggles ---
        this.toggle("explore_enabled", () -> cfg.enabled, v -> {
            cfg.enabled = v;
            WayfarerClientConfig.save();
            this.der$applyCacheSettingsNow();
        });

        this.toggle("explore_circular", () -> cfg.circular, v -> {
            cfg.circular = v;
            WayfarerClientConfig.save();
        });

        // --- Quick radius slider ---
        int radiusCount = WayfarerClientConfig.MAX_RADIUS_CHUNKS - WayfarerClientConfig.MIN_RADIUS_CHUNKS + 1;
        this.slider(
            "explore_radius",
            cfg.radiusChunks - WayfarerClientConfig.MIN_RADIUS_CHUNKS,
            radiusCount,
            i -> {
                cfg.radiusChunks = WayfarerClientConfig.MIN_RADIUS_CHUNKS + i;
                WayfarerClientConfig.save();
            },
            i -> {
                int chunks = WayfarerClientConfig.MIN_RADIUS_CHUNKS + i;
                return Component.literal(chunks + " 区块 (" + (chunks * 16) + "格)");
            }
        );

        // --- Clean Secondary Sub-Menus ---
        this.heading("explore_section_submenus");

        this.open(
            "explore_open_explore",
            Component.translatable("diorama.settings.explore_open_explore.btn"),
            () -> Minecraft.getInstance().setScreen(new WayfarerConfigScreen(outer, WayfarerConfigScreen.TAB_EXPLORE))
        );
        this.open(
            "explore_open_ui",
            Component.translatable("diorama.settings.explore_open_ui.btn"),
            () -> Minecraft.getInstance().setScreen(new WayfarerConfigScreen(outer, WayfarerConfigScreen.TAB_UI))
        );
        this.lastTwoSideBySide();

        this.open(
            "explore_open_legend",
            Component.translatable("diorama.settings.explore_open_legend.btn"),
            () -> Minecraft.getInstance().setScreen(new LegendLayersScreen(outer))
        );
        if (cfg.devModeEnabled) {
            this.open(
                "explore_open_dev",
                Component.translatable("diorama.settings.explore_open_dev.btn"),
                () -> Minecraft.getInstance().setScreen(new WayfarerConfigScreen(outer, WayfarerConfigScreen.TAB_DEV))
            );
            this.lastTwoSideBySide();
        }
    }

    @Unique
    private void der$applyCacheSettingsNow() {
        MapSession session = MapSession.get();
        if (session != null && (Object) session.map() instanceof MapLevelBridge bridge) {
            bridge.der$applyCacheSettingsNow();
        }
    }
}
