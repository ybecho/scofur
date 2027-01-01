package dev.wayfareratlas.backend.diorama.mixin;

import dev.diorama.bake.TileKey;
import dev.diorama.data.TileStore;
import dev.wayfareratlas.backend.diorama.AtlasTilePolicy;
import dev.wayfareratlas.backend.diorama.NativePrebakePacker;
import java.nio.file.Path;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Enforces the dynamic per-region LOD write cutoff and protects pre-baked base map tiles:
 * <ul>
 *   <li>Inside <b>already-unlocked regions</b>: stops real-time shrinking at {@code baseLod}
 *       (e.g. {@code LOD 3 -> live 0..2}, {@code LOD 2 -> live 0..1}, {@code LOD 1 -> live 0}),
 *       eliminating redundant CPU/disk work and preventing partial exploration from overwriting the base map.</li>
 *   <li>Inside <b>locked regions</b> (walked on foot before unlocking tower): allows normal shrinking
 *       all the way up to LOD 3+ so zooming out never hides on-foot exploration.</li>
 * </ul>
 */
@Mixin(TileStore.class)
public abstract class TileStoreMixin {
    @Shadow(remap = false)
    @Final
    private Path folder;

    @Shadow(remap = false)
    public abstract TileStore.Saved readSaved(TileKey key);

    @Inject(
        method = "shrinkChildren(Ldev/diorama/bake/TileKey;)Ldev/diorama/data/TileStore$Saved;",
        at = @At("HEAD"),
        cancellable = true,
        remap = false,
        require = 0
    )
    private void wa$dynamicCutoffForUnlockedBase(
        TileKey key,
        CallbackInfoReturnable<TileStore.Saved> cir
    ) {
        if (NativePrebakePacker.isTempPackerStore(this.folder)) {
            return;
        }
        if (AtlasTilePolicy.shouldSkipShrinkForUnlockedBase(key)) {
            TileStore.Saved existing = this.readSaved(key);
            if (existing != null && existing.pixels() != null) {
                cir.setReturnValue(existing);
            }
        }
    }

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
        if (NativePrebakePacker.isTempPackerStore(this.folder)) {
            return;
        }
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
