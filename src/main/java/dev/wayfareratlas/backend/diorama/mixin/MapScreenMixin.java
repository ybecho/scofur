package dev.wayfareratlas.backend.diorama.mixin;

import dev.diorama.MapScreen;
import dev.wayfareratlas.config.WayfarerClientConfig;
import dev.wayfareratlas.region.ExploredChunkStore;
import dev.wayfareratlas.cinematic.MapRevealOverlayRenderer;
import dev.wayfareratlas.cinematic.UnlockCinematicController;
import dev.wayfareratlas.legend.LegendLayersScreen;
import dev.wayfareratlas.backend.diorama.DioramaMapBackend;
import dev.wayfareratlas.legend.MapLayerConfig;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Enhances Diorama's fullscreen {@link MapScreen} with:
 * <ol>
 *   <li>A dedicated "图例图层" (Legend &amp; Layers) top-bar button opening {@link LegendLayersScreen}.</li>
 *   <li>Real multi-stratum Z-ordered rendering (below markers, between radar &amp; waypoints, or on top
 *       of waypoints, always cleanly below HUD bars and context menus).</li>
 *   <li>Textured 64x64 RPG tower/statue/obelisk/star emblems with hover tooltip cards and dwell tooltip.</li>
 *   <li>Automatic camera framing and reveal wave during the Genshin-style unlock cinematic.</li>
 * </ol>
 */
@Mixin(MapScreen.class)
public abstract class MapScreenMixin extends Screen {
    @Shadow(remap = false)
    private double centerU;

    @Shadow(remap = false)
    private double centerV;

    @Shadow(remap = false)
    private double zoom;

    @Shadow(remap = false)
    private boolean following;

    @Shadow(remap = false)
    private String otherDimension;

    @Unique
    private Button der$legendButton;

    @Unique
    private boolean der$renderedStrata;

    protected MapScreenMixin(Component title) {
        super(title);
    }

    @Unique
    private String der$currentDimension() {
        if (this.otherDimension != null) {
            return this.otherDimension;
        }
        Minecraft mc = Minecraft.getInstance();
        return mc.level != null ? mc.level.dimension().location().toString() : null;
    }

    @Inject(method = "init", at = @At("TAIL"), require = 0)
    private void der$addLegendButton(CallbackInfo ci) {
        MapLayerConfig.get().syncFromExternalSettings();
        int right = this.width;
        for (var child : this.children()) {
            if (child instanceof Button btn && btn.visible && btn.getY() == 0) {
                right = Math.min(right, btn.getX());
            }
        }
        int btnW = 58;
        int btnX = Math.max(8, right - btnW - 2);
        this.der$legendButton = this.addRenderableWidget(
            Button.builder(
                Component.translatable("diorama.map.legend"),
                b -> Minecraft.getInstance().setScreen(new LegendLayersScreen(this))
            ).bounds(btnX, 0, btnW, 16).build()
        );
    }

    @Inject(method = "buttonsStart()I", at = @At("RETURN"), cancellable = true, remap = false, require = 0)
    private void der$includeLegendButtonInStart(CallbackInfoReturnable<Integer> cir) {
        if (this.der$legendButton != null && this.der$legendButton.visible) {
            cir.setReturnValue(Math.min(cir.getReturnValue(), this.der$legendButton.getX()));
        }
    }

    @Inject(method = "render", at = @At("HEAD"), require = 0)
    private void der$beginFrameAndCinematicFraming(GuiGraphics graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        MapRevealOverlayRenderer.beginFrame();
        this.der$renderedStrata = false;
        double[] focus = DioramaMapBackend.consumePendingFocus();
        if (focus != null) {
            this.following = false;
            this.centerU = focus[0];
            this.centerV = focus[1];
            this.zoom = focus[2];
        }
        if (!UnlockCinematicController.isMapPhaseActive()) {
            return;
        }
        double[] framing = UnlockCinematicController.consumeInitialMapFraming(this.width, this.height);
        if (framing != null) {
            this.following = false;
            this.centerU = framing[0];
            this.centerV = framing[1];
            this.zoom = framing[2];
        }
    }

    @Inject(
        method = "render",
        at = @At(
            value = "INVOKE",
            target = "Ldev/diorama/render/MapViewport;draw(Lnet/minecraft/client/gui/GuiGraphics;Ldev/diorama/render/MapLevel;Ldev/diorama/render/MapViewport$View;IZZLjava/lang/Runnable;)V",
            shift = At.Shift.AFTER
        ),
        require = 0
    )
    private void der$renderUnderMarkersStratum(GuiGraphics graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        String dim = this.der$currentDimension();
        if (dim != null) {
            MapRevealOverlayRenderer.renderStratum(
                graphics, MapLayerConfig.RenderStratum.UNDER_MARKERS, dim,
                this.centerU, this.centerV, this.zoom, this.width, this.height, mouseX, mouseY
            );
        }
    }

    @Inject(
        method = "render",
        at = @At(
            value = "INVOKE",
            target = "Ldev/diorama/waypoint/WaypointOverlay;draw(Lnet/minecraft/client/gui/GuiGraphics;Ldev/diorama/render/MapViewport$View;Ljava/util/List;ZLdev/diorama/waypoint/WaypointOverlay$Pin;)V",
            shift = At.Shift.BEFORE
        ),
        require = 0
    )
    private void der$renderMidMarkersStratum(GuiGraphics graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        String dim = this.der$currentDimension();
        if (dim != null) {
            MapRevealOverlayRenderer.renderStratum(
                graphics, MapLayerConfig.RenderStratum.MID_MARKERS, dim,
                this.centerU, this.centerV, this.zoom, this.width, this.height, mouseX, mouseY
            );
        }
    }

    @Inject(
        method = "render",
        at = @At(
            value = "INVOKE",
            target = "Ldev/diorama/render/Markers;player(Lnet/minecraft/client/gui/GuiGraphics;FFFF)V",
            ordinal = 0,
            shift = At.Shift.AFTER
        ),
        require = 0
    )
    private void der$renderAboveMarkersStratum(GuiGraphics graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        String dim = this.der$currentDimension();
        if (dim != null) {
            MapRevealOverlayRenderer.renderStratum(
                graphics, MapLayerConfig.RenderStratum.ABOVE_MARKERS, dim,
                this.centerU, this.centerV, this.zoom, this.width, this.height, mouseX, mouseY
            );
            MapRevealOverlayRenderer.renderCinematicOverlay(
                graphics, dim, this.centerU, this.centerV, this.zoom, this.width, this.height
            );
            this.der$renderedStrata = true;
        }
    }

    @Inject(method = "render", at = @At("TAIL"), require = 0)
    private void der$renderFallbackAndTooltip(GuiGraphics graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        String dim = this.der$currentDimension();
        if (dim != null && !this.der$renderedStrata) {
            MapRevealOverlayRenderer.renderAllFallback(
                graphics, dim, this.centerU, this.centerV, this.zoom, this.width, this.height, mouseX, mouseY
            );
        }
        MapRevealOverlayRenderer.renderHoverTooltip(graphics, mouseX, mouseY, this.width, this.height);
    }

    @Inject(method = "withClaim(Ljava/util/List;II)Ljava/util/List;", at = @At("RETURN"), cancellable = true, remap = false, require = 0)
    private static void der$appendDwellTooltip(
        List<FormattedCharSequence> lines,
        int x,
        int z,
        CallbackInfoReturnable<List<FormattedCharSequence>> cir
    ) {
        if (!WayfarerClientConfig.get().heatmapEnabled) {
            return;
        }
        ExploredChunkStore store = ExploredChunkStore.active();
        if (store == null) {
            return;
        }
        int seconds = store.dwellSeconds(x >> 4, z >> 4);
        if (seconds <= 0) {
            return;
        }

        Component line;
        int totalMinutes = seconds / 60;
        if (totalMinutes < 1) {
            line = Component.translatable("diorama.map.dwell_less_min");
        } else if (totalMinutes < 60) {
            line = Component.translatable("diorama.map.dwell_min", totalMinutes);
        } else {
            int hours = totalMinutes / 60;
            int mins = totalMinutes % 60;
            line = Component.translatable("diorama.map.dwell_hour_min", hours, mins);
        }

        List<FormattedCharSequence> existing = cir.getReturnValue();
        List<FormattedCharSequence> updated = new ArrayList<>(existing);
        updated.add(line.copy().withStyle(ChatFormatting.GOLD).getVisualOrderText());
        cir.setReturnValue(updated);
    }
}
