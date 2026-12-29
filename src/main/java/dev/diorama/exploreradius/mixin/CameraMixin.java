package dev.diorama.exploreradius.mixin;

import dev.diorama.exploreradius.cinematic.UnlockCinematicController;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Smoothly overrides the client camera position & pitch during the world phase of the
 * Genshin-style region unlock cinematic so the camera rises with the light beam and overlooks
 * the player and ground. Purely visual (never moves the player entity).
 */
@Mixin(Camera.class)
public abstract class CameraMixin {
    @Shadow
    private boolean detached;

    @Shadow
    protected abstract void setPosition(double x, double y, double z);

    @Shadow
    protected abstract void setRotation(float yRot, float xRot);

    @Inject(method = "setup", at = @At("TAIL"))
    private void der$applyCinematicCamera(
        BlockGetter level,
        Entity entity,
        boolean thirdPerson,
        boolean thirdPersonReverse,
        float partialTick,
        CallbackInfo ci
    ) {
        if (!UnlockCinematicController.isWorldPhaseActive()) {
            return;
        }
        double[] pose = UnlockCinematicController.computeWorldCameraPose();
        this.detached = true;
        this.setPosition(pose[0], pose[1], pose[2]);
        this.setRotation((float) pose[3], (float) pose[4]);
    }
}
