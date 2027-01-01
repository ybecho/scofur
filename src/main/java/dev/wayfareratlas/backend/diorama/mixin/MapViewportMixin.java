package dev.wayfareratlas.backend.diorama.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.diorama.Facing;
import dev.diorama.Projection;
import dev.diorama.bake.TileKey;
import dev.wayfareratlas.backend.diorama.AtlasTilePolicy;
import dev.wayfareratlas.backend.diorama.HeatmapCache;
import dev.wayfareratlas.backend.diorama.NativePrebakePacker;
import dev.wayfareratlas.cinematic.MapRevealOverlayRenderer;
import dev.wayfareratlas.config.MapThemeStyle;
import dev.wayfareratlas.config.WayfarerClientConfig;
import dev.wayfareratlas.region.ExploredChunkStore;
import dev.wayfareratlas.region.RegionGridIndex;
import dev.wayfareratlas.region.RegionRegistry;
import dev.diorama.render.Circle;
import dev.diorama.render.MapLevel;
import dev.diorama.render.MapTile;
import dev.diorama.render.MapViewport;
import dev.diorama.render.gpu.MapCanvas;
import dev.diorama.render.gpu.MapTexture;
import dev.diorama.render.gpu.Sampling;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;
import org.spongepowered.asm.mixin.Final;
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

    @Shadow(remap = false)
    @Final
    private int[] maskPixels;

    /**
     * COMPLETELY TAKES OVER Diorama's fog mask ({@code maskPixels[]}) as an independent,
     * LOD-invariant logical layer driven solely by:
     * <ol>
     *   <li>Walked exploration chunks ({@link ExploredChunkStore})</li>
     *   <li>Unlocked region polygons + 32-block smooth feathering (when base map tiles exist in pack or VRAM)</li>
     *   <li>Active tower-unlock radial cloud-retreat cinematic ({@link MapRevealOverlayRenderer})</li>
     * </ol>
     * Because this mask never depends on which LOD tile is loaded at the current zoom level,
     * zooming in/out NEVER causes inconsistent clouds ("cloud here zoomed in, clear zoomed out"),
     * and locked/unexplored areas are 100% sealed even if base tiles or offline LOD 0 exist on disk.
     */
    @Inject(
        method = "buildMask",
        at = @At(
            value = "INVOKE",
            target = "Ldev/diorama/render/MapViewport;finish(Ljava/lang/Runnable;Z)V",
            shift = At.Shift.BEFORE
        ),
        remap = false,
        require = 0
    )
    private void wa$applyIndependentLogicalCloudMask(
        MapLevel level,
        MapViewport.View view,
        double originU,
        double originV,
        double texel,
        int scaleSteps,
        int fraction,
        boolean fast,
        CallbackInfo ci
    ) {
        if (view == null || view.layer() != TileKey.SURFACE || this.maskPixels == null) {
            return;
        }
        WayfarerClientConfig cfg = WayfarerClientConfig.get();
        if (!cfg.enabled || AtlasTilePolicy.isFogDisabled()) {
            return;
        }
        int maskSize = (int) Math.round(Math.sqrt(this.maskPixels.length));
        if (maskSize <= 0 || texel <= 0.0) {
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        String dim = (mc != null && mc.level != null) ? mc.level.dimension().location().toString() : "minecraft:overworld";
        ExploredChunkStore explored = ExploredChunkStore.active();
        RegionGridIndex regionIndex = RegionRegistry.indexFor(dim);
        Facing facing = Projection.facing();

        java.util.List<RegionGridIndex.CompiledRegion> unlockedRegions = java.util.List.of();
        if (cfg.regionSystemEnabled && !regionIndex.isEmpty() && explored != null) {
            java.util.Set<String> ids = explored.unlockedRegionsSnapshot();
            if (!ids.isEmpty()) {
                java.util.ArrayList<RegionGridIndex.CompiledRegion> list = new java.util.ArrayList<>(ids.size());
                for (String id : ids) {
                    RegionGridIndex.CompiledRegion cr = regionIndex.get(id);
                    if (cr != null) list.add(cr);
                }
                unlockedRegions = list;
            }
        }

        boolean hasUnlocked = !unlockedRegions.isEmpty();
        double featherBlocks = cfg.smoothRegionBorderMask
            ? (regionIndex != null ? regionIndex.outwardFeatherBlocks() : 32.0)
            : 0.0;
        int baseLod = AtlasTilePolicy.overviewBaseLod();
        double baseUnits = (double) Projection.TILE_UNITS * (1 << baseLod);
        boolean hasPackBase = !NativePrebakePacker.packBaseTiles(dim, baseLod).isEmpty();
        boolean hasReveal = MapRevealOverlayRenderer.hasActiveReveal();
        double refY = (mc != null && mc.player != null && texel < 8.0) ? mc.player.getY() : 68.0;

        int lastBtu = Integer.MIN_VALUE;
        int lastBtv = Integer.MIN_VALUE;
        boolean lastTileReady = false;

        for (int j = 0; j < maskSize; j++) {
            double v = originV + (j + 0.5) * texel;
            int tz = (int) Math.floor(Projection.zAt(v, refY));
            int btv = (int) Math.floor(v / baseUnits);
            int rowOff = j * maskSize;
            for (int i = 0; i < maskSize; i++) {
                double u = originU + (i + 0.5) * texel;
                int tx = (int) Math.floor(u);
                int wx = facing.worldBlockX(tx, tz);
                int wz = facing.worldBlockZ(tx, tz);

                int known = 0;
                // 1. Walked exploration chunks (always clear regardless of zoom / LOD)
                if (explored != null && explored.isExplored(wx >> 4, wz >> 4)) {
                    known = 255;
                }

                // 2. Unlocked region polygons + 32-block smooth feathering (only where base tile exists -> zero grey canvas!)
                if (known < 255 && hasUnlocked) {
                    double weight = regionIndex.sampleCombinedFeatherWeight(unlockedRegions, wx + 0.5, wz + 0.5, featherBlocks);
                    if (weight > 0.004) {
                        int btu = (int) Math.floor(u / baseUnits);
                        if (btu != lastBtu || btv != lastBtv) {
                            lastBtu = btu;
                            lastBtv = btv;
                            lastTileReady = (hasPackBase && NativePrebakePacker.hasPackBaseTile(dim, baseLod, btu, btv))
                                || level.peek(new TileKey(TileKey.SURFACE, btu, btv, baseLod)) != null;
                        }
                        if (lastTileReady) {
                            int regKnown = weight >= 0.996 ? 255 : (int) Math.round(weight * 255.0);
                            if (regKnown > known) {
                                known = regKnown;
                            }
                        }
                    }
                }

                // 3. Active regional unlock radial cloud-retreat animation
                if (known > 0 && hasReveal) {
                    float clear = MapRevealOverlayRenderer.sampleCloudClearFactor(dim, wx + 0.5, wz + 0.5);
                    if (clear < 0.999F) {
                        known = Math.round(known * clear);
                    }
                }

                this.maskPixels[rowOff + i] = 0xFF000000 | known;
            }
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
        if (AtlasTilePolicy.isFogDisabled()) {
            ci.cancel();
            return;
        }
        MapThemeStyle theme = MapThemeStyle.current();
        if (theme != MapThemeStyle.VANILLA) {
            RenderSystem.setShaderColor(theme.fogR, theme.fogG, theme.fogB, 1.0f);
        }
    }

    @Inject(method = "drawFog", at = @At("TAIL"), require = 0)
    private void wa$resetFogThemeTint(
        GuiGraphics graphics,
        MapLevel level,
        MapViewport.View view,
        MapViewport.View frame,
        float night,
        CallbackInfo ci
    ) {
        if (MapThemeStyle.current() != MapThemeStyle.VANILLA) {
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        }
    }

    /**
     * Locks Diorama's zoom-driven LOD selector to {@link AtlasTilePolicy#overviewBaseLod()} for the
     * surface map so zooming in/out NEVER switches to incomplete real-time LOD 1/2 tiles (which punch
     * grey rectangular holes in the base map) or missing/corrupted LOD 4+ overview tiles.
     * High-res walked LOD 0 tiles are composited cleanly on top via alpha blending in
     * {@link #wa$drawWalkedHdOverlay}.
     */
    @Inject(method = "lodFor", at = @At("RETURN"), cancellable = true, remap = false)
    private static void wa$lockZoomLodToBase(
        MapLevel level,
        MapViewport.View view,
        CallbackInfoReturnable<Integer> cir
    ) {
        if (view == null || view.layer() != TileKey.SURFACE) {
            return;
        }
        if (!WayfarerClientConfig.get().enabled) {
            return;
        }
        cir.setReturnValue(AtlasTilePolicy.overviewBaseLod());
    }

    /**
     * Composites walked real-time {@code LOD 0} high-resolution tiles cleanly ON TOP of the complete
     * {@code baseLod} base map when zoomed in, using explicit alpha blending so unexplored pixels
     * ({@code alpha == 0}) remain 100% transparent and reveal the intact base map underneath with
     * zero grey rectangular cutouts.
     */
    @Inject(method = "drawTiles", at = @At("TAIL"))
    private void wa$drawWalkedHdOverlay(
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
        if (view == null || view.layer() != TileKey.SURFACE || !WayfarerClientConfig.get().enabled) {
            return;
        }
        // Only composite walked LOD 0 detail when zoomed in close enough for HD pixels to matter
        if (view.zoom() < 0.25) {
            return;
        }
        ExploredChunkStore explored = ExploredChunkStore.active();
        if (explored == null || explored.isCompletelyUnexplored()) {
            return;
        }

        double units = (double) Projection.TILE_UNITS; // LOD 0
        double u0 = view.minU();
        double v0 = view.minV();
        double u1 = u0 + view.width() / view.zoom();
        double v1 = v0 + view.height() / view.zoom();
        int tu0 = (int) Math.floor(u0 / units);
        int tv0 = (int) Math.floor(v0 / units);
        int tu1 = (int) Math.floor(u1 / units);
        int tv1 = (int) Math.floor(v1 / units);

        // Safety guard against huge tile loops if zoom is somehow tiny
        if ((long) (tu1 - tu0 + 1) * (long) (tv1 - tv0 + 1) > 400L) {
            return;
        }

        Sampling sampling = MapViewport.sampling(view);
        MapCanvas canvas = view.canvas(graphics);
        float size = (float) (units * view.zoom());
        Circle circle = view.round() ? Circle.in(view) : null;
        int tint = Math.round(this.opacity * 255) << 24 | 0xFFFFFF;
        int minY = level.minY();
        int maxY = level.maxY();

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        for (int tu = tu0; tu <= tu1; tu++) {
            for (int tv = tv0; tv <= tv1; tv++) {
                TileKey key0 = new TileKey(TileKey.SURFACE, tu, tv, 0);
                if (!AtlasTilePolicy.isAllowedByExploration(key0, minY, maxY)) {
                    continue;
                }
                MapTile tile = level.want(key0, 0.0);
                if (tile == null || tile.texture() == null) {
                    continue;
                }
                float sx = view.screenX(tu * units);
                float sy = view.screenY(tv * units);
                if (circle != null) {
                    Circle.Quads inside = circle.clip(sx, sy, sx + size, sy + size, 0, 0, 1, 1);
                    if (inside != null) {
                        canvas.quad(tile.texture(), sampling, inside.corners(), inside.uvs(), tint);
                    }
                } else {
                    canvas.rect(tile.texture(), sampling, sx, sy, sx + size, sy + size, 0, 0, 1, 1, tint);
                }
            }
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
