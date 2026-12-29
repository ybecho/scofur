package dev.diorama.exploreradius.mixin;

import dev.diorama.MapScreen;
import dev.diorama.exploreradius.ExploreConfig;
import dev.diorama.exploreradius.ExploredChunkStore;
import dev.diorama.exploreradius.cinematic.MapRevealOverlayRenderer;
import dev.diorama.exploreradius.cinematic.UnlockCinematicController;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Enhances Diorama's fullscreen {@link MapScreen} with:
 * <ol>
 *   <li>Hover dwell-time tooltip when heatmap is enabled.</li>
 *   <li>Automatic camera framing onto a newly unlocked region during the Genshin-style map reveal cinematic.</li>
 *   <li>Region trigger anchor icons (grey -> vibrant color on unlock), expanding fog-retreat wave, and unlock banner.</li>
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

    protected MapScreenMixin(Component title) {
        super(title);
    }

    @Inject(method = "render", at = @At("HEAD"), require = 0)
    private void der$applyCinematicMapFraming(GuiGraphics graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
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

    @Inject(method = "render", at = @At("TAIL"), require = 0)
    private void der$renderRegionIconsAndRevealWave(GuiGraphics graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        String dim = this.otherDimension != null
            ? this.otherDimension
            : (mc.level != null ? mc.level.dimension().location().toString() : null);
        if (dim == null) {
            return;
        }
        MapRevealOverlayRenderer.renderOnMap(graphics, dim, this.centerU, this.centerV, this.zoom, this.width, this.height);
    }

    @Inject(method = "withClaim(Ljava/util/List;II)Ljava/util/List;", at = @At("RETURN"), cancellable = true, remap = false, require = 0)
    private static void der$appendDwellTooltip(
        List<FormattedCharSequence> lines,
        int x,
        int z,
        CallbackInfoReturnable<List<FormattedCharSequence>> cir
    ) {
        if (!ExploreConfig.get().heatmapEnabled) {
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
