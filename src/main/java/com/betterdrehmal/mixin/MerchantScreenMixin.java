package com.betterdrehmal.mixin;

import com.betterdrehmal.BetterDrehmalClient;
import com.betterdrehmal.client.gui.VillagerRerollPanel;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.gui.screen.ingame.MerchantScreen;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.screen.MerchantScreenHandler;
import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(MerchantScreen.class)
public abstract class MerchantScreenMixin extends HandledScreen<MerchantScreenHandler> {
    @Unique
    private VillagerRerollPanel betterDrehmal$panel;

    protected MerchantScreenMixin(MerchantScreenHandler handler, PlayerInventory inventory, Text title) {
        super(handler, inventory, title);
    }

    @Inject(method = "init", at = @At("TAIL"))
    private void betterDrehmal$onInit(CallbackInfo ci) {
        if (BetterDrehmalClient.isVillagerRerollAvailable()) {
            this.betterDrehmal$panel = new VillagerRerollPanel(
                    this.handler.syncId,
                    this.x + this.backgroundWidth + 4,
                    this.y,
                    124,
                    this.backgroundHeight
            );
            BetterDrehmalClient.setActiveRerollPanel(this.betterDrehmal$panel);
        } else {
            this.betterDrehmal$panel = null;
            BetterDrehmalClient.setActiveRerollPanel(null);
        }
    }

    @Inject(method = "render", at = @At("TAIL"))
    private void betterDrehmal$onRender(DrawContext context, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        if (this.betterDrehmal$panel != null && BetterDrehmalClient.isVillagerRerollAvailable()) {
            this.betterDrehmal$panel.render(context, this.textRenderer, mouseX, mouseY);
        }
    }

    @Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
    private void betterDrehmal$onMouseClicked(double mouseX, double mouseY, int button, CallbackInfoReturnable<Boolean> cir) {
        if (this.betterDrehmal$panel != null && BetterDrehmalClient.isVillagerRerollAvailable()) {
            if (this.betterDrehmal$panel.mouseClicked(mouseX, mouseY, button)) {
                cir.setReturnValue(true);
            }
        }
    }
}
