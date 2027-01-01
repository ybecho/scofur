package dev.wayfareratlas.backend.diorama.mixin;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.TextureUtil;
import dev.wayfareratlas.backend.diorama.CompressedTileTextures;
import dev.wayfareratlas.config.MapThemeStyle;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 1. Optionally allocates Diorama map tile textures using OpenGL S3TC/DXT5 (BC3) compression.
 * 2. Applies the active {@link MapThemeStyle} (Vanilla / Skyrim / Elden Ring / Stellar Blade)
 *    to map tile ABGR pixels once at GPU upload time (0 runtime FPS cost, unified across both
 *    prebaked base maps and live LOD 0 exploration).
 */
@Mixin(targets = "dev.diorama.render.gpu.GlIdTexture", remap = false)
public abstract class GlIdTextureMixin {
    @Shadow(remap = false)
    @Final
    private int id;

    @Unique
    private boolean der$compressed;

    @Unique
    private boolean wa$isMapTile;

    @Redirect(
        method = "<init>(II)V",
        remap = false,
        at = @At(
            value = "INVOKE",
            target = "Lcom/mojang/blaze3d/platform/TextureUtil;prepareImage(Lcom/mojang/blaze3d/platform/NativeImage$InternalGlFormat;IIII)V",
            remap = true
        ),
        require = 0
    )
    private void der$allocatePossiblyCompressed(
        NativeImage.InternalGlFormat format,
        int texId,
        int maxLevel,
        int width,
        int height
    ) {
        this.wa$isMapTile = CompressedTileTextures.isPendingMapTile();
        int levels = maxLevel + 1;
        if (width == height && CompressedTileTextures.consumeShouldCompress(width, levels)) {
            if (CompressedTileTextures.allocateCompressedMipChain(texId, width, levels)) {
                this.der$compressed = true;
                return;
            }
        }
        this.der$compressed = false;
        TextureUtil.prepareImage(format, texId, maxLevel, width, height);
    }

    /**
     * Stylizes map tile pixels once on GPU upload when a stylized {@link MapThemeStyle} is active.
     */
    @ModifyVariable(
        method = "write(IIII[I)V",
        at = @At("HEAD"),
        argsOnly = true,
        ordinal = 0,
        remap = false
    )
    private int[] wa$stylizeTilePixels(int[] abgr) {
        if (!this.wa$isMapTile || abgr == null || abgr.length < 64) {
            return abgr;
        }
        MapThemeStyle theme = MapThemeStyle.current();
        if (theme == MapThemeStyle.VANILLA) {
            return abgr;
        }
        int edge = (int) Math.round(Math.sqrt(abgr.length));
        if (edge < 8 || edge * edge != abgr.length) {
            return abgr;
        }
        return theme.stylizeAbgrTile(abgr, edge);
    }

    /**
     * DXT5 (BC3) compresses in 4x4 pixel blocks. Skip unaligned tiny partial sub-patches safely.
     */
    @Inject(method = "write(IIII[I)V", at = @At("HEAD"), cancellable = true, remap = false)
    private void der$guardCompressedSubWrite(int level, int x, int y, int edge, int[] abgr, CallbackInfo ci) {
        if (this.der$compressed && ((x & 3) != 0 || (y & 3) != 0 || (edge & 3) != 0)) {
            ci.cancel();
        }
    }
}
