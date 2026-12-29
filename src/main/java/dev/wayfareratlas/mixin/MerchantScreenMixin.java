package dev.wayfareratlas.mixin;

import dev.wayfareratlas.WayfarerAtlasClientMod;
import dev.wayfareratlas.codex.client.VillagerRerollPanel;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.MerchantScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MerchantMenu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(MerchantScreen.class)
public abstract class MerchantScreenMixin extends AbstractContainerScreen<MerchantMenu> {
    @Unique
    private final VillagerRerollPanel wa$panel = new VillagerRerollPanel();

    protected MerchantScreenMixin(MerchantMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
    }

    @Inject(method = "init", at = @At("TAIL"))
    private void wa$onInit(CallbackInfo ci) {
        if (WayfarerAtlasClientMod.isServerTradeRerollEnabled()) {
            this.wa$panel.init(this.font, this.leftPos, this.topPos, this.imageWidth, this.imageHeight, this.width);
        }
    }

    @Inject(method = "render", at = @At("TAIL"))
    private void wa$onRender(GuiGraphics graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        if (WayfarerAtlasClientMod.isServerTradeRerollEnabled()) {
            this.wa$panel.render(graphics, this.font, mouseX, mouseY, partialTick);
        }
    }

    @Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
    private void wa$onMouseClicked(double mouseX, double mouseY, int button, CallbackInfoReturnable<Boolean> cir) {
        if (WayfarerAtlasClientMod.isServerTradeRerollEnabled() && this.wa$panel.mouseClicked(mouseX, mouseY, button)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "mouseScrolled", at = @At("HEAD"), cancellable = true)
    private void wa$onMouseScrolled(double mouseX, double mouseY, double amount, CallbackInfoReturnable<Boolean> cir) {
        if (WayfarerAtlasClientMod.isServerTradeRerollEnabled() && this.wa$panel.mouseScrolled(mouseX, mouseY, amount)) {
            cir.setReturnValue(true);
        }
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (WayfarerAtlasClientMod.isServerTradeRerollEnabled() && this.wa$panel.isTextFocused()) {
            this.wa$panel.keyPressed(keyCode, scanCode, modifiers);
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char chr, int modifiers) {
        if (WayfarerAtlasClientMod.isServerTradeRerollEnabled() && this.wa$panel.charTyped(chr, modifiers)) {
            return true;
        }
        return super.charTyped(chr, modifiers);
    }
}
