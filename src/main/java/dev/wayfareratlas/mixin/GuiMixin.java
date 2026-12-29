package dev.wayfareratlas.mixin;

import dev.wayfareratlas.cinematic.UnlockCinematicController;
import dev.wayfareratlas.config.CinematicThemeConfig;
import dev.wayfareratlas.region.RegionGridIndex;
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
 * cinematic without modifying {@code options.hideGui}, replacing it with sleek cinema letterbox
 * bars, soft atmospheric vignette, and a subtle warm-gold depth frame.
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
        float intensity = UnlockCinematicController.letterboxIntensity();
        int w = this.minecraft.getWindow().getGuiScaledWidth();
        int h = this.minecraft.getWindow().getGuiScaledHeight();

        // Soft peripheral atmospheric depth vignette (top & bottom + side feathers)
        int vigAlpha = Math.round(intensity * 105.0F);
        if (vigAlpha > 2) {
            int vigCol = (vigAlpha << 24) | 0x050912;
            int band = Math.max(24, h / 5);
            graphics.fillGradient(0, 0, w, band, vigCol, 0x00050912);
            graphics.fillGradient(0, h - band, w, h, 0x00050912, vigCol);
        }

        // Smooth cinema letterbox bars (widescreen framing)
        int barH = Math.round(Math.max(18.0F, h * 0.085F) * intensity);
        if (barH > 0) {
            graphics.fill(0, 0, w, barH, 0xF0050810);
            graphics.fill(0, h - barH, w, h, 0xF0050810);
            int gold = (Math.round(intensity * 130.0F) << 24) | (CinematicThemeConfig.get().goldAccentRgb() & 0x00FFFFFF);
            graphics.fill(0, barH, w, barH + 1, gold);
            graphics.fill(0, h - barH - 1, w, h - barH, gold);
        }

        // Subtle luminous transition flash just before opening the fullscreen map
        float t = UnlockCinematicController.phaseElapsedSeconds();
        float worldDur = CinematicThemeConfig.get().worldDurationSeconds;
        if (t > worldDur - 0.55F) {
            float flashP = Math.max(0.0F, Math.min(1.0F, (t - (worldDur - 0.55F)) / 0.55F));
            int fa = Math.round(flashP * flashP * 145.0F);
            int flashCol = (fa << 24) | 0xFFF4D8;
            graphics.fill(0, 0, w, h, flashCol);
        }

        // Subtle bottom-center region caption during world ascent
        RegionGridIndex.CompiledRegion region = UnlockCinematicController.activeRegion();
        if (region != null && t > 0.75F && t < worldDur - 0.45F && barH > 10) {
            String caption = "✦ " + region.definition().name + " ✦";
            int tw = this.minecraft.font.width(caption);
            int textAlpha = Math.round(intensity * 230.0F);
            int textCol = (Math.max(8, textAlpha) << 24) | (CinematicThemeConfig.get().goldAccentRgb() & 0x00FFFFFF);
            graphics.drawString(this.minecraft.font, caption, (w - tw) / 2, h - barH + Math.max(3, (barH - 8) / 2), textCol, true);
        }

        ci.cancel();
    }
}
