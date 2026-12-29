package dev.wayfareratlas.backend.diorama.mixin;

import dev.wayfareratlas.backend.diorama.CompressedTileTextures;
import dev.diorama.render.gpu.MapTexture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Propagates the texture label from {@link MapTexture#create(String, int, int)} to {@code GlIdTexture}
 * so optional GPU DXT5 compression only ever applies to map tiles (never fog FBOs, masks, or lights).
 */
@Mixin(MapTexture.class)
public interface MapTextureMixin {
    @Inject(method = "create(Ljava/lang/String;II)Ldev/diorama/render/gpu/MapTexture;", at = @At("HEAD"), remap = false)
    private static void der$beforeCreate(String label, int size, int levels, CallbackInfoReturnable<MapTexture> cir) {
        CompressedTileTextures.setNextLabel(label);
    }

    @Inject(method = "create(Ljava/lang/String;II)Ldev/diorama/render/gpu/MapTexture;", at = @At("RETURN"), remap = false)
    private static void der$afterCreate(String label, int size, int levels, CallbackInfoReturnable<MapTexture> cir) {
        CompressedTileTextures.clearNextLabel();
    }
}
