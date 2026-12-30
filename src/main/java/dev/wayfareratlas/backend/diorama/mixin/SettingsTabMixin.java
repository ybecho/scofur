package dev.wayfareratlas.backend.diorama.mixin;

import dev.diorama.MapSession;
import dev.diorama.SettingsScreen;
import dev.wayfareratlas.backend.diorama.HardwareProfiler;
import dev.wayfareratlas.backend.diorama.MapLevelBridge;
import dev.wayfareratlas.codex.client.WayfarerConfigScreen;
import dev.wayfareratlas.config.WayfarerClientConfig;
import dev.wayfareratlas.legend.LegendLayersScreen;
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
 * Clean, uncluttered "探索渲染" ({@code diorama.settings.explore_render}) tab inside Diorama's
 * {@link SettingsScreen}: keeps only the most-used quick controls on the top page and routes
 * detailed settings, Legend Layers, Codex/Server toggles, and Developer LOD Testing to clean
 * secondary sub-screens ({@link WayfarerConfigScreen} &amp; {@link LegendLayersScreen}).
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

    @Inject(method = "<init>", at = @At("TAIL"), remap = false, require = 0)
    private void der$populateExploreRenderTab(SettingsScreen outer, String key, CallbackInfo ci) {
        if (!"diorama.settings.explore_render".equals(key)) {
            return;
        }

        WayfarerClientConfig cfg = WayfarerClientConfig.get();
        HardwareProfiler.probe();
        Font font = Minecraft.getInstance().font;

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

        // --- Quick sliders ---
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

        int lodCount = WayfarerClientConfig.MAX_PINNED_LOD - WayfarerClientConfig.MIN_PINNED_LOD + 1;
        this.slider(
            "explore_pinned_lod",
            WayfarerClientConfig.MAX_PINNED_LOD - cfg.pinnedMinLod,
            lodCount,
            i -> {
                cfg.pinnedMinLod = WayfarerClientConfig.MAX_PINNED_LOD - i;
                HardwareProfiler.enforceSafety(cfg);
                WayfarerClientConfig.save();
                this.der$refreshStatusText();
                this.der$applyCacheSettingsNow();
            },
            i -> Component.literal("LOD " + (WayfarerClientConfig.MAX_PINNED_LOD - i) + "~11")
        );
        this.lastTwoSideBySide();

        // Compact live VRAM/Dev summary line
        this.der$vramStatusLine = new StringWidget(Component.empty(), font);
        this.wide.add(this.der$vramStatusLine);
        this.headings.add(this.der$vramStatusLine);
        this.der$refreshStatusText();

        // --- Clean Secondary Sub-Menus ---
        this.heading("explore_section_submenus");

        this.open(
            "explore_open_lod",
            Component.translatable("diorama.settings.explore_open_lod.btn"),
            () -> Minecraft.getInstance().setScreen(new WayfarerConfigScreen(outer, WayfarerConfigScreen.TAB_LOD))
        );
        this.open(
            "explore_open_region",
            Component.translatable("diorama.settings.explore_open_region.btn"),
            () -> Minecraft.getInstance().setScreen(new WayfarerConfigScreen(outer, WayfarerConfigScreen.TAB_REGION))
        );
        this.lastTwoSideBySide();

        this.open(
            "explore_open_legend",
            Component.translatable("diorama.settings.explore_open_legend.btn"),
            () -> Minecraft.getInstance().setScreen(new LegendLayersScreen(outer))
        );
        this.open(
            "explore_open_codex",
            Component.translatable("diorama.settings.explore_open_codex.btn"),
            () -> Minecraft.getInstance().setScreen(new WayfarerConfigScreen(outer, WayfarerConfigScreen.TAB_CODEX))
        );
        this.lastTwoSideBySide();

        this.open(
            "explore_open_buttons",
            Component.translatable("diorama.settings.explore_open_buttons.btn"),
            () -> Minecraft.getInstance().setScreen(new WayfarerConfigScreen(outer, WayfarerConfigScreen.TAB_BUTTONS))
        );
        this.open(
            "explore_open_dev",
            Component.translatable("diorama.settings.explore_open_dev.btn"),
            () -> Minecraft.getInstance().setScreen(new WayfarerConfigScreen(outer, WayfarerConfigScreen.TAB_DEV))
        );
        this.lastTwoSideBySide();
    }

    @Unique
    private void der$refreshStatusText() {
        if (this.der$vramStatusLine == null) {
            return;
        }
        WayfarerClientConfig cfg = WayfarerClientConfig.get();
        HardwareProfiler.UsageEstimate est = HardwareProfiler.estimate(cfg);
        String devTag = "";
        if (cfg.devForcedLod >= 0) {
            devTag += " | [DEV 仅LOD " + cfg.devForcedLod + "]";
        }
        if (cfg.devDisableFog) {
            devTag += " | [DEV 无迷雾]";
        }
        ChatFormatting col = switch (est.risk()) {
            case SAFE -> ChatFormatting.GREEN;
            case CAUTION -> ChatFormatting.YELLOW;
            case DANGER -> ChatFormatting.RED;
        };
        this.der$vramStatusLine.setMessage(Component.literal(String.format(
            "12K 预估显存: %.0f MB [%s]%s",
            est.totalVramMb(), est.risk(), devTag
        )).withStyle(col));
    }

    @Unique
    private void der$applyCacheSettingsNow() {
        MapSession session = MapSession.get();
        if (session != null && (Object) session.map() instanceof MapLevelBridge bridge) {
            bridge.der$applyCacheSettingsNow();
        }
    }
}
