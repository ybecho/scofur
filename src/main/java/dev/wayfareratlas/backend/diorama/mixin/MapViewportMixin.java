package dev.wayfareratlas.backend.diorama.mixin;

import dev.diorama.Projection;
import dev.diorama.bake.TileKey;
import dev.wayfareratlas.config.WayfarerClientConfig;
import dev.wayfareratlas.backend.diorama.HeatmapCache;
import dev.diorama.render.Circle;
import dev.diorama.render.MapLevel;
import dev.diorama.render.MapTile;
import dev.diorama.render.MapViewport;
import dev.diorama.render.gpu.MapCanvas;
import dev.diorama.render.gpu.MapTexture;
import dev.diorama.render.gpu.Sampling;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Draws the 3D terrain-hugging chunk dwell-time heatmap overlay on top of visible Diorama tiles
 * for both the fullscreen map and minimap (including round and rotated minimaps).
 */
@Mixin(MapViewport.class)
public abstract class MapViewportMixin {
    @Shadow(remap = false)
    private float opacity;

    @Inject(method = "lodFor(Ldev/diorama/render/MapLevel;Ldev/diorama/render/MapViewport$View;)I", at = @At("HEAD"), cancellable = true, remap = false)
    private static void der$devForceSingleLod(MapLevel level, MapViewport.View view, CallbackInfoReturnable<Integer> cir) {
        int forced = WayfarerClientConfig.get().devForcedLod;
        if (forced >= 0 && view.layer() == TileKey.SURFACE) {
            cir.setReturnValue(Mth.clamp(forced, 0, TileKey.MAX_LOD));
        }
    }

    @Inject(method = "drawFog", at = @At("HEAD"), cancellable = true, require = 0)
    private void der$devDisableFogOverlay(
        GuiGraphics graphics,
        MapLevel level,
        MapViewport.View view,
        MapViewport.View frame,
        float night,
        CallbackInfo ci
    ) {
        if (WayfarerClientConfig.get().devDisableFog) {
            ci.cancel();
        }
    }

    @Inject(method = "drawTiles", at = @At("TAIL"))
    private void der$drawHeatmapOverlay(
        GuiGraphics graphics,
        MapLevel level,
        MapViewport.View view,
        MapViewport.View frame,
        int overlays,
        boolean claims,
        boolean serverOverlays,
        Runnable lit,
        float night,
        CallbackInfo ci
    ) {
        if (!WayfarerClientConfig.get().heatmapEnabled) {
            return;
        }
        HeatmapCache.pollUploads();

        int lod = MapViewport.lodFor(level, view);
        double units = (double) Projection.TILE_UNITS * (1 << lod);
        double u0 = view.minU();
        double v0 = view.minV();
        double u1 = u0 + view.width() / view.zoom();
        double v1 = v0 + view.height() / view.zoom();
        int tu0 = (int) Math.floor(u0 / units);
        int tv0 = (int) Math.floor(v0 / units);
        int tu1 = (int) Math.floor(u1 / units);
        int tv1 = (int) Math.floor(v1 / units);

        Sampling sampling = MapViewport.sampling(view);
        MapCanvas canvas = view.canvas(graphics);
        float size = (float) (units * view.zoom());
        Circle circle = view.round() ? Circle.in(view) : null;
        int tint = Math.round(this.opacity * 255) << 24 | 0xFFFFFF;

        for (int tu = tu0; tu <= tu1; tu++) {
            for (int tv = tv0; tv <= tv1; tv++) {
                TileKey key = new TileKey(view.layer(), tu, tv, lod);
                MapTile tile = level.standIn(key);
                if (tile == null || tile.texture() == null) {
                    continue;
                }
                MapTexture heat = HeatmapCache.getOrRequest(level, key);
                if (heat == null) {
                    continue;
                }
                float sx = view.screenX(tu * units);
                float sy = view.screenY(tv * units);
                if (circle != null) {
                    Circle.Quads inside = circle.clip(sx, sy, sx + size, sy + size, 0, 0, 1, 1);
                    if (inside != null) {
                        canvas.quad(heat, sampling, inside.corners(), inside.uvs(), tint);
                    }
                } else {
                    canvas.rect(heat, sampling, sx, sy, sx + size, sy + size, 0, 0, 1, 1, tint);
                }
            }
        }
    }
}
