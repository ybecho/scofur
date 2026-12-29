package dev.wayfareratlas.backend.diorama.mixin;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.TextureUtil;
import dev.wayfareratlas.backend.diorama.CompressedTileTextures;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Optionally allocates Diorama map tile textures using OpenGL S3TC/DXT5 (BC3) compression
 * (75% VRAM reduction) when enabled and verified compatible by {@link CompressedTileTextures}.
 * Falls back cleanly to standard RGBA8 on any unsupported driver or allocation error.
 */
@Mixin(targets = "dev.diorama.render.gpu.GlIdTexture", remap = false)
public abstract class GlIdTextureMixin {
    @Shadow(remap = false)
    @Final
    private int id;

    @Unique
    private boolean der$compressed;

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
     * DXT5 (BC3) compresses in 4x4 pixel blocks. Full tile uploads (512..16 across mips 0..5)
     * are always 4-aligned, whereas tiny 2x2 / 1x1 partial sub-patch updates on mip levels 4-5
     * violate OpenGL's 4x4 block alignment rule. Skip those unaligned sub-patches safely.
     */
    @Inject(method = "write(IIII[I)V", at = @At("HEAD"), cancellable = true, remap = false)
    private void der$guardCompressedSubWrite(int level, int x, int y, int edge, int[] abgr, CallbackInfo ci) {
        if (this.der$compressed && ((x & 3) != 0 || (y & 3) != 0 || (edge & 3) != 0)) {
            ci.cancel();
        }
    }
}
