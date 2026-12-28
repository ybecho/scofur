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
    private final VillagerRerollPanel betterdrehmal$panel = new VillagerRerollPanel();

    protected MerchantScreenMixin(MerchantScreenHandler handler, PlayerInventory inventory, Text title) {
        super(handler, inventory, title);
    }

    @Inject(method = "init", at = @At("TAIL"))
    private void betterdrehmal$onInit(CallbackInfo ci) {
        if (BetterDrehmalClient.isServerTradeRerollEnabled()) {
            betterdrehmal$panel.init(this.textRenderer, this.x, this.y, this.backgroundWidth, this.backgroundHeight, this.width);
        }
    }

    @Inject(method = "render", at = @At("TAIL"))
    private void betterdrehmal$onRender(DrawContext context, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        if (BetterDrehmalClient.isServerTradeRerollEnabled()) {
            betterdrehmal$panel.render(context, this.textRenderer, mouseX, mouseY, delta);
        }
    }

    @Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
    private void betterdrehmal$onMouseClicked(double mouseX, double mouseY, int button, CallbackInfoReturnable<Boolean> cir) {
        if (BetterDrehmalClient.isServerTradeRerollEnabled() && betterdrehmal$panel.mouseClicked(mouseX, mouseY, button)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "mouseScrolled", at = @At("HEAD"), cancellable = true)
    private void betterdrehmal$onMouseScrolled(double mouseX, double mouseY, double amount, CallbackInfoReturnable<Boolean> cir) {
        if (BetterDrehmalClient.isServerTradeRerollEnabled() && betterdrehmal$panel.mouseScrolled(mouseX, mouseY, amount)) {
            cir.setReturnValue(true);
        }
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (BetterDrehmalClient.isServerTradeRerollEnabled() && betterdrehmal$panel.isTextFocused()) {
            if (betterdrehmal$panel.keyPressed(keyCode, scanCode, modifiers)) {
                return true;
            }
            // Prevent 'E' inventory key from closing screen while typing keyword
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char chr, int modifiers) {
        if (BetterDrehmalClient.isServerTradeRerollEnabled() && betterdrehmal$panel.charTyped(chr, modifiers)) {
            return true;
        }
        return super.charTyped(chr, modifiers);
    }
}
