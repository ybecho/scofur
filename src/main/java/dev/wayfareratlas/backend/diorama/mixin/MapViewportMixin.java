package dev.wayfareratlas.backend.diorama.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.diorama.Facing;
import dev.diorama.Projection;
import dev.diorama.bake.TileKey;
import dev.wayfareratlas.backend.diorama.AtlasTilePolicy;
import dev.wayfareratlas.backend.diorama.HeatmapCache;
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
     * Takes over Diorama's native procedural cloud fog mask right before it is finalized &amp;
     * uploaded to the GPU cloud shader, so the REAL volumetric drifting clouds part radially
     * from the unlocked tower outward until they merge smoothly into the exact region boundary!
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
    private void wa$applyNativeCloudRevealMask(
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
        if (AtlasTilePolicy.isFogDisabled()) {
            return;
        }
        int maskSize = (int) Math.round(Math.sqrt(this.maskPixels.length));
        if (maskSize <= 0 || texel <= 0.0) {
            return;
        }

        // 1. Top-Down overview coverage union: when zoomed into LOD 0/1/2, a sparse fine tile
        //    around the player's walked path has coverage=0 outside the walked chunks, which
        //    otherwise makes Diorama paint a white cloud square over the unlocked LOD 3 region.
        //    Unioning with the pinned overview base (LOD 3) keeps terrain and fog 100% in sync!
        int curLod = MapViewport.lodFor(level, view);
        int baseLod = AtlasTilePolicy.overviewBaseLod();
        if (curLod < baseLod && AtlasTilePolicy.forcedLod() < 0) {
            Minecraft mc = Minecraft.getInstance();
            String dim = mc != null && mc.level != null ? mc.level.dimension().location().toString() : "minecraft:overworld";
            RegionGridIndex regionIndex = RegionRegistry.indexFor(dim);
            ExploredChunkStore explored = ExploredChunkStore.active();
            Facing facing = Projection.facing();
            boolean gateRegions = WayfarerClientConfig.get().regionSystemEnabled && !regionIndex.isEmpty() && explored != null;

            double baseUnits = (double) Projection.TILE_UNITS * (1 << baseLod);
            double baseCell = baseUnits / Projection.COVERAGE_CELLS;
            int lastTu = Integer.MIN_VALUE;
            int lastTv = Integer.MIN_VALUE;
            MapTile baseTile = null;
            for (int j = 0; j < maskSize; j++) {
                double v = originV + (j + 0.5) * texel;
                int btv = (int) Math.floor(v / baseUnits);
                int cellY = Math.max(0, Math.min(Projection.COVERAGE_CELLS - 1, (int) ((v - btv * baseUnits) / baseCell)));
                int tz = gateRegions ? (int) Math.floor(Projection.zAt(v, 68.0)) : 0;
                int rowOff = j * maskSize;
                for (int i = 0; i < maskSize; i++) {
                    int idx = rowOff + i;
                    int cur = this.maskPixels[idx] & 0xFF;
                    if (cur >= 255) {
                        continue;
                    }
                    double u = originU + (i + 0.5) * texel;
                    int btu = (int) Math.floor(u / baseUnits);
                    if (btu != lastTu || btv != lastTv) {
                        baseTile = level.peek(new TileKey(TileKey.SURFACE, btu, btv, baseLod));
                        lastTu = btu;
                        lastTv = btv;
                    }
                    if (baseTile != null && baseTile.hasCoverage()) {
                        int cellX = Math.max(0, Math.min(Projection.COVERAGE_CELLS - 1, (int) ((u - btu * baseUnits) / baseCell)));
                        int baseCov = Math.round(baseTile.coverage(cellX, cellY) * 255.0F);
                        if (baseCov > cur) {
                            // Double-lock gate: never leak locked region base tiles if dirty tiles exist on disk
                            if (gateRegions) {
                                int tx = (int) Math.floor(u);
                                int wx = facing.worldBlockX(tx, tz);
                                int wz = facing.worldBlockZ(tx, tz);
                                RegionGridIndex.CompiledRegion reg = regionIndex.regionAtBlock(wx, wz);
                                if (reg != null && !explored.isRegionUnlocked(reg.definition().id)
                                    && !explored.isExplored(wx >> 4, wz >> 4)) {
                                    continue;
                                }
                            }
                            this.maskPixels[idx] = 0xFF000000 | Math.min(255, baseCov);
                        }
                    }
                }
            }
        }

        // 2. Active regional tower cloud-retreat animation modulation
        if (!MapRevealOverlayRenderer.hasActiveReveal()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        String dim = mc != null && mc.level != null ? mc.level.dimension().location().toString() : "minecraft:overworld";
        Facing facing = Projection.facing();
        for (int j = 0; j < maskSize; j++) {
            double v = originV + (j + 0.5) * texel;
            int tz = (int) Math.floor(Projection.zAt(v, 68.0));
            int rowOff = j * maskSize;
            for (int i = 0; i < maskSize; i++) {
                int idx = rowOff + i;
                int cur = this.maskPixels[idx] & 0xFF;
                if (cur == 0) {
                    continue;
                }
                int tx = (int) Math.floor(originU + (i + 0.5) * texel);
                double wx = facing.worldBlockX(tx, tz) + 0.5;
                double wz = facing.worldBlockZ(tx, tz) + 0.5;
                float clear = MapRevealOverlayRenderer.sampleCloudClearFactor(dim, wx, wz);
                if (clear < 0.999F) {
                    this.maskPixels[idx] = 0xFF000000 | Math.round(cur * clear);
                }
            }
        }
    }

    @Inject(method = "lodFor(Ldev/diorama/render/MapLevel;Ldev/diorama/render/MapViewport$View;)I", at = @At("HEAD"), cancellable = true, remap = false)
    private static void der$devForceSingleLod(MapLevel level, MapViewport.View view, CallbackInfoReturnable<Integer> cir) {
        int forced = AtlasTilePolicy.forcedLod();
        if (forced >= 0 && view.layer() == TileKey.SURFACE) {
            cir.setReturnValue(forced);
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
     * Under Top-Down rendering, a partially-explored LOD 0/1/2 tile has transparent pixels around
     * the player's walked path, which normally exposes the empty grey canvas because Diorama stops
     * climbing to parent LODs once any finer tile exists. Drawing the pinned overview base (e.g.
     * LOD 3) first as an underlay ensures HD exploration seamlessly overlays the overview with
     * zero grey rectangular cutouts.
     */
    @Inject(method = "drawTiles", at = @At("HEAD"))
    private void wa$drawOverviewBaseUnderlay(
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
        if (view == null || view.layer() != TileKey.SURFACE || AtlasTilePolicy.forcedLod() >= 0) {
            return;
        }
        int lod = MapViewport.lodFor(level, view);
        int baseLod = AtlasTilePolicy.overviewBaseLod();
        if (lod >= baseLod) {
            return;
        }

        double units = (double) Projection.TILE_UNITS * (1 << baseLod);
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
                TileKey key = new TileKey(TileKey.SURFACE, tu, tv, baseLod);
                MapTile tile = level.standIn(key);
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
