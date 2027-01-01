package dev.wayfareratlas.backend.diorama.mixin;

import dev.diorama.Projection;
import dev.diorama.bake.TileImage;
import dev.diorama.bake.TileKey;
import dev.diorama.data.TileStore;
import dev.wayfareratlas.backend.diorama.AtlasTilePolicy;
import dev.wayfareratlas.backend.diorama.NativePrebakePacker;
import java.nio.file.Path;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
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

    /**
     * Read-Only Pack Base Map Protection:
     * For the active {@code baseLod} surface tier, if the loaded map pack contains the pristine
     * pre-baked {@code .omt} tile, ALWAYS serve it directly from the read-only pack zip!
     * This makes the base map 100% immune to Diorama overwriting disk {@code lod3/*.omt} tiles
     * with partial walked-on tiles. Locked/unexplored areas remain strictly sealed by the
     * independent logical cloud mask in {@code MapViewportMixin}.
     */
    @Inject(
        method = "readSaved(Ldev/diorama/bake/TileKey;)Ldev/diorama/data/TileStore$Saved;",
        at = @At("HEAD"),
        cancellable = true,
        remap = false
    )
    private void wa$serveReadOnlyPackBaseTile(
        TileKey key,
        CallbackInfoReturnable<TileStore.Saved> cir
    ) {
        if (NativePrebakePacker.isTempPackerStore(this.folder)) {
            return;
        }
        if (key == null || key.isCave() || key.lod() != AtlasTilePolicy.overviewBaseLod()) {
            return;
        }
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        String dim = (mc != null && mc.level != null) ? mc.level.dimension().location().toString() : "minecraft:overworld";
        if (!NativePrebakePacker.hasPackBaseTile(dim, key.lod(), key.tileU(), key.tileV())) {
            return;
        }
        java.nio.file.Path worldDir = (mc != null && mc.getSingleplayerServer() != null)
            ? mc.getSingleplayerServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
            : null;
        TileStore.Saved fromPack = NativePrebakePacker.readPackTileCached(worldDir, dim, key);
        if (fromPack != null && fromPack.pixels() != null) {
            cir.setReturnValue(fromPack);
        }
    }

    /**
     * Composites the parent {@code baseLod} pack tile into every transparent ({@code alpha == 0})
     * pixel of a loaded {@code LOD 0} tile so Diorama's opaque tile shader NEVER renders grey
     * rectangular cutouts around walked chunks.
     */
    @Inject(
        method = "readSaved(Ldev/diorama/bake/TileKey;)Ldev/diorama/data/TileStore$Saved;",
        at = @At("RETURN"),
        remap = false
    )
    private void wa$compositeBaseIntoLoadedLod0(
        TileKey key,
        CallbackInfoReturnable<TileStore.Saved> cir
    ) {
        if (NativePrebakePacker.isTempPackerStore(this.folder) || key == null || key.isCave() || key.lod() != 0) {
            return;
        }
        TileStore.Saved saved = cir.getReturnValue();
        if (saved == null || saved.pixels() == null) {
            return;
        }
        wa$fillTransparentFromPackBase(key, saved.pixels());
    }

    /**
     * Also composites the parent {@code baseLod} pack tile into freshly-baked {@code LOD 0} tiles
     * in-place before Diorama persists/uploads them, guaranteeing zero grey squares on live walking!
     */
    @Inject(
        method = "baked(Ldev/diorama/bake/TileImage;)V",
        at = @At("HEAD"),
        remap = false,
        require = 0
    )
    private void wa$compositeBaseIntoBakedLod0(TileImage image, CallbackInfo ci) {
        if (NativePrebakePacker.isTempPackerStore(this.folder) || image == null || !image.isFull()) {
            return;
        }
        TileKey key = image.key();
        if (key == null || key.isCave() || key.lod() != 0) {
            return;
        }
        int[][] mips = image.mips();
        if (mips != null && mips.length > 0 && mips[0] != null) {
            wa$fillTransparentFromPackBase(key, mips[0]);
        }
    }

    @Unique
    private static void wa$fillTransparentFromPackBase(TileKey key0, int[] pixels0) {
        int baseLod = AtlasTilePolicy.overviewBaseLod();
        if (baseLod <= 0 || pixels0 == null) {
            return;
        }
        int size = Projection.TILE_PIXELS;
        if (pixels0.length < size * size) {
            return;
        }
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        String dim = (mc != null && mc.level != null) ? mc.level.dimension().location().toString() : "minecraft:overworld";
        int ptu = key0.tileU() >> baseLod;
        int ptv = key0.tileV() >> baseLod;
        if (!NativePrebakePacker.hasPackBaseTile(dim, baseLod, ptu, ptv)) {
            return;
        }
        java.nio.file.Path worldDir = (mc != null && mc.getSingleplayerServer() != null)
            ? mc.getSingleplayerServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
            : null;
        TileKey parentKey = new TileKey(TileKey.SURFACE, ptu, ptv, baseLod);
        TileStore.Saved base = NativePrebakePacker.readPackTileCached(worldDir, dim, parentKey);
        if (base == null || base.pixels() == null || base.pixels().length < size * size) {
            return;
        }
        int[] basePixels = base.pixels();
        int scale = 1 << baseLod;
        int subU = key0.tileU() & (scale - 1);
        int subV = key0.tileV() & (scale - 1);
        int baseOffU = subU * size;
        int baseOffV = subV * size;
        for (int py = 0; py < size; py++) {
            int bpy = (baseOffV + py) / scale;
            int row0 = py * size;
            int rowB = bpy * size;
            for (int px = 0; px < size; px++) {
                int idx = row0 + px;
                if ((pixels0[idx] >>> 24) == 0) {
                    int bp = basePixels[rowB + ((baseOffU + px) / scale)];
                    if ((bp >>> 24) != 0) {
                        pixels0[idx] = bp;
                    }
                }
            }
        }
    }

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
        // Hard Lock: NEVER allow Diorama's real-time shrink to overwrite any base-map tile (lod >= baseLod)
        // that already exists in the loaded map pack OR inside an unlocked region!
        if (key != null && !key.isCave() && key.lod() >= AtlasTilePolicy.overviewBaseLod()) {
            net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
            String dim = (mc != null && mc.level != null) ? mc.level.dimension().location().toString() : "minecraft:overworld";
            boolean protectedPackTile = NativePrebakePacker.hasPackBaseTile(dim, key.lod(), key.tileU(), key.tileV());
            if (protectedPackTile || AtlasTilePolicy.shouldSkipShrinkForUnlockedBase(key)) {
                TileStore.Saved existing = this.readSaved(key);
                if (existing != null && existing.pixels() != null) {
                    cir.setReturnValue(existing);
                    return;
                }
                if (protectedPackTile) {
                    java.nio.file.Path worldDir = (mc != null && mc.getSingleplayerServer() != null)
                        ? mc.getSingleplayerServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                        : null;
                    TileStore.Saved fromPack = NativePrebakePacker.readPackTile(worldDir, dim, key);
                    if (fromPack != null && fromPack.pixels() != null) {
                        cir.setReturnValue(fromPack);
                        return;
                    }
                }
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
