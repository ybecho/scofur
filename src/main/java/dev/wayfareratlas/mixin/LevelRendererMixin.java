package dev.wayfareratlas.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.wayfareratlas.cinematic.UnlockCinematicController;
import net.minecraft.client.renderer.LevelRenderer;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Temporarily suppresses cloud rendering while the unlock cinematic's rising overhead camera
 * is active so clouds never obstruct the aerial reveal of the tower and surrounding landscape.
 */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererMixin {
    @Inject(method = "renderClouds", at = @At("HEAD"), cancellable = true)
    private void wa$hideCloudsDuringCinematic(
        PoseStack poseStack,
        Matrix4f projectionMatrix,
        float partialTick,
        double camX,
        double camY,
        double camZ,
        CallbackInfo ci
    ) {
        if (UnlockCinematicController.isWorldPhaseActive()) {
            ci.cancel();
        }
    }
}
