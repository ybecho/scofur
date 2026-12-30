package dev.wayfareratlas.mixin;

import dev.wayfareratlas.cinematic.CinematicHudRenderer;
import dev.wayfareratlas.cinematic.UnlockCinematicController;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Cleanly hides the vanilla HUD (hotbar, hearts, crosshair, chat) during the world unlock
 * cinematic without modifying {@code options.hideGui}, delegating the oscilloscope filter,
 * distant unlocked tower beacons, letterbox bars, and map crossfade to {@link CinematicHudRenderer}.
 */
@Mixin(Gui.class)
public abstract class GuiMixin {
    @Shadow
    @Final
    private Minecraft minecraft;

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void wa$renderCinematicFraming(GuiGraphics graphics, float partialTick, CallbackInfo ci) {
        if (!UnlockCinematicController.isWorldPhaseActive()) {
            return;
        }
        CinematicHudRenderer.renderWorldCinematicOverlay(this.minecraft, graphics, partialTick);
        ci.cancel();
    }
}
