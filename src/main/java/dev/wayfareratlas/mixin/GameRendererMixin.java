package dev.wayfareratlas.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.wayfareratlas.cinematic.UnlockCinematicController;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Hides first-person held items/hands and applies smooth dynamic cinematic FOV breathing
 * during the world unlock sequence (100% compatible with Sodium and Iris shaders).
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
    @Inject(method = "renderItemInHand", at = @At("HEAD"), cancellable = true)
    private void wa$hideHeldItemDuringCinematic(PoseStack poseStack, Camera camera, float partialTick, CallbackInfo ci) {
        if (UnlockCinematicController.isWorldPhaseActive()) {
            ci.cancel();
        }
    }

    @Inject(method = "getFov", at = @At("RETURN"), cancellable = true)
    private void wa$applyCinematicFov(Camera camera, float partialTick, boolean useFovSetting, CallbackInfoReturnable<Double> cir) {
        if (UnlockCinematicController.isWorldPhaseActive()) {
            double base = cir.getReturnValue();
            double scaled = Math.max(40.0, Math.min(115.0, base * UnlockCinematicController.computeFovMultiplier()));
            cir.setReturnValue(scaled);
        }
    }
}
