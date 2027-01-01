package dev.wayfareratlas.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.wayfareratlas.codex.client.HoloPadAnimState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Adds smooth sci-fi equip/switch-in, switch-out fold-down, idle hover breath, and
 * open/retract projection motion for the first-person handheld Wayfarer Holo-Pad.
 *
 * <p>Strictly gated to {@link HoloPadAnimState#isHoloPadItem(ItemStack)} so switching to
 * any other item (sword, pickaxe, food, block) is 100% unaffected.
 */
@Mixin(ItemInHandRenderer.class)
public abstract class ItemInHandRendererMixin {

    @Unique
    private boolean wa$renderingHoloPad;

    @Inject(
        method = "renderArmWithItem",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/ItemInHandRenderer;renderItem(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;ZLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V"
        )
    )
    private void wayfarer$animateHoloPadInHand(
        AbstractClientPlayer player,
        float partialTick,
        float pitch,
        InteractionHand hand,
        float swingProgress,
        ItemStack stack,
        float equipProgress,
        PoseStack poseStack,
        MultiBufferSource buffer,
        int combinedLight,
        CallbackInfo ci
    ) {
        Minecraft mc = Minecraft.getInstance();
        HoloPadAnimState.syncHeldState(mc);
        this.wa$renderingHoloPad = HoloPadAnimState.isHoloPadItem(stack);
        if (!this.wa$renderingHoloPad) {
            return;
        }

        boolean rightHand = (hand == InteractionHand.MAIN_HAND)
            ? (player.getMainArm() == HumanoidArm.RIGHT)
            : (player.getMainArm() == HumanoidArm.LEFT);
        float side = rightHand ? 1.0f : -1.0f;

        // 1. Hotbar Switch-In / Switch-Out motion:
        //    equipProgress > 0 occurs during vanilla raise/lower; combine with our spring ease.
        float equipEase = HoloPadAnimState.equipInEase(hand);
        float raiseRemain = 1.0f - equipEase;
        float holsterFactor = Math.max(0.0f, Math.min(1.0f, equipProgress));

        // 2. Open / Retract projection progress (0 = held at side, 1 = raised projecting Holo-Pad UI)
        float openP = HoloPadAnimState.currentOpenProgress();

        // 3. Subtle zero-G holographic floating breath while held idle
        double sec = System.nanoTime() / 1_000_000_000.0;
        float idleBob = (float) Math.sin(sec * 2.4) * 0.012f * (1.0f - openP * 0.6f);
        float idleTilt = (float) Math.cos(sec * 1.7) * 1.4f * (1.0f - openP * 0.7f);

        // Apply smooth transforms in local item space
        float tx = -side * (0.14f * openP) + side * (0.06f * raiseRemain);
        float ty = 0.09f * openP + idleBob - 0.10f * raiseRemain - 0.06f * holsterFactor;
        float tz = -0.10f * openP + 0.05f * raiseRemain;
        poseStack.translate(tx, ty, tz);

        // Wrist-flick on switch-in, fold-away tilt on switch-out, flat reading angle on open
        float rotX = -22.0f * openP + 26.0f * raiseRemain + 20.0f * holsterFactor + idleTilt;
        float rotY = side * (16.0f * openP - 24.0f * raiseRemain - 18.0f * holsterFactor);
        float rotZ = side * (-6.0f * openP + 10.0f * raiseRemain);
        poseStack.mulPose(Axis.XP.rotationDegrees(rotX));
        poseStack.mulPose(Axis.YP.rotationDegrees(rotY));
        poseStack.mulPose(Axis.ZP.rotationDegrees(rotZ));
    }

    /**
     * Emissive screen self-illumination: renders the handheld Holo-Pad at full shader brightness
     * even in pitch-black caves/night without emitting world light or triggering dynamic lights.
     */
    @ModifyArg(
        method = "renderArmWithItem",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/ItemInHandRenderer;renderItem(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;ZLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V"
        ),
        index = 6
    )
    private int wayfarer$makeHoloPadFullBright(int combinedLight) {
        if (this.wa$renderingHoloPad) {
            this.wa$renderingHoloPad = false;
            return LightTexture.FULL_BRIGHT;
        }
        return combinedLight;
    }
}
