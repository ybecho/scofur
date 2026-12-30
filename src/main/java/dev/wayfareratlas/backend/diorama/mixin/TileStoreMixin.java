package dev.wayfareratlas.backend.diorama.mixin;

import dev.diorama.bake.TileKey;
import dev.diorama.data.TileStore;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Protects Top-Down pre-baked overview tiles during Diorama's Bottom-Up overview rebuilds:
 * when a player explores a small patch (producing partial LOD 0..2 children), {@code shrinkChildren}
 * normally leaves the remaining quadrants transparent. This mixin preserves any existing overview
 * pixels wherever the shrunk child pixel is transparent, so HD exploration smoothly upgrades the
 * overview without ever erasing surrounding pre-baked terrain.
 */
@Mixin(TileStore.class)
public abstract class TileStoreMixin {
    @Shadow(remap = false)
    public abstract TileStore.Saved readSaved(TileKey key);

    @Inject(
        method = "shrinkChildren(Ldev/diorama/bake/TileKey;)Ldev/diorama/data/TileStore$Saved;",
        at = @At("RETURN"),
        cancellable = true,
        remap = false,
        require = 0
    )
    private void wa$preserveOverviewBaseUnderPartialChildren(
        TileKey key,
        CallbackInfoReturnable<TileStore.Saved> cir
    ) {
        TileStore.Saved shrunk = cir.getReturnValue();
        if (shrunk == null || shrunk.pixels() == null || key == null || key.lod() <= 0) {
            return;
        }
        TileStore.Saved existing = this.readSaved(key);
        if (existing == null || existing.pixels() == null) {
            return;
        }
        int[] dst = shrunk.pixels();
        int[] base = existing.pixels();
        int len = Math.min(dst.length, base.length);
        for (int i = 0; i < len; i++) {
            if ((dst[i] >>> 24) == 0 && (base[i] >>> 24) != 0) {
                dst[i] = base[i];
            }
        }
    }
}
