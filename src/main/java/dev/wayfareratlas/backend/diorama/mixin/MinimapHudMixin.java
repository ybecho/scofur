package dev.wayfareratlas.backend.diorama.mixin;

import dev.diorama.MinimapHud;
import dev.wayfareratlas.codex.WayfarerCodexItem;
import dev.wayfareratlas.config.WayfarerClientConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Adds RPG minimap immersion rules inspired by diorama-extras:
 * <ul>
 *   <li>Optionally hides the minimap automatically while the F3 debug screen is open.</li>
 *   <li>Optionally shows the minimap only when the player carries a Wayfarer's Codex item
 *       (or a named book matching {@code codexBookNames}) in their inventory or offhand.</li>
 * </ul>
 */
@Mixin(MinimapHud.class)
public abstract class MinimapHudMixin {
    @Inject(method = "canDraw(Lnet/minecraft/client/Minecraft;)Z", at = @At("RETURN"), cancellable = true, remap = false, require = 0)
    private void wa$applyMinimapImmersionRules(Minecraft mc, CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValue() || mc == null) {
            return;
        }
        WayfarerClientConfig cfg = WayfarerClientConfig.get();
        if (cfg.minimapHideOnF3 && mc.options != null && mc.options.renderDebug) {
            cir.setReturnValue(false);
            return;
        }
        if (cfg.minimapRequireCodex) {
            LocalPlayer player = mc.player;
            if (player == null || !wa$playerCarriesCodex(player, cfg)) {
                cir.setReturnValue(false);
            }
        }
    }

    @Unique
    private static boolean wa$playerCarriesCodex(LocalPlayer player, WayfarerClientConfig cfg) {
        if (wa$isCodexStack(player.getOffhandItem(), cfg)) {
            return true;
        }
        int size = player.getInventory().getContainerSize();
        for (int i = 0; i < size; i++) {
            if (wa$isCodexStack(player.getInventory().getItem(i), cfg)) {
                return true;
            }
        }
        return false;
    }

    @Unique
    private static boolean wa$isCodexStack(ItemStack stack, WayfarerClientConfig cfg) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        if (stack.getItem() instanceof WayfarerCodexItem) {
            return true;
        }
        if (stack.hasCustomHoverName() && cfg.codexBookNames != null) {
            String name = stack.getHoverName().getString();
            for (String target : cfg.codexBookNames) {
                if (target != null && !target.isBlank() && name.contains(target)) {
                    return true;
                }
            }
        }
        return false;
    }
}
