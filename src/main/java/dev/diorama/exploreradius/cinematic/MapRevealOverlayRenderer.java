package dev.diorama.exploreradius.cinematic;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.diorama.Projection;
import dev.diorama.exploreradius.ExploreConfig;
import dev.diorama.exploreradius.ExploredChunkStore;
import dev.diorama.exploreradius.region.RegionDefinition;
import dev.diorama.exploreradius.region.RegionGridIndex;
import dev.diorama.exploreradius.region.RegionRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import org.joml.Matrix4f;

/**
 * Renders on Diorama's fullscreen map:
 * <ol>
 *   <li>Region trigger/statue anchor icons (grey when locked, vibrant theme color when unlocked,
 *       animated grey-to-color ignition with pulse bounce during unlock cinematic).</li>
 *   <li>Expanding radial fog-retreat wave + luminous sweep ring over the newly unlocked region.</li>
 *   <li>Genshin-style semi-transparent unlock title banner at top-center.</li>
 * </ol>
 */
public final class MapRevealOverlayRenderer {
    private static final int SWEEP_SEGMENTS = 64;

    private MapRevealOverlayRenderer() {}

    /**
     * Draws region anchor icons and active fog-sweep reveal wave in map screen space.
     */
    public static void renderOnMap(
        GuiGraphics graphics,
        String dimension,
        double centerU,
        double centerV,
        double zoom,
        int screenWidth,
        int screenHeight
    ) {
        if (!ExploreConfig.get().regionSystemEnabled) {
            return;
        }
        RegionGridIndex index = RegionRegistry.indexFor(dimension);
        if (index.isEmpty()) {
            return;
        }

        ExploredChunkStore store = ExploredChunkStore.active();
        boolean mapCinematic = UnlockCinematicController.isMapPhaseActive();
        RegionGridIndex.CompiledRegion revealing = mapCinematic ? UnlockCinematicController.activeRegion() : null;
        float t = mapCinematic ? UnlockCinematicController.phaseElapsedSeconds() : 0.0F;

        // 1. Radial fog-retreat veil & luminous sweep wave for the actively unlocking region
        if (revealing != null && dimension.equals(revealing.definition().dimension)) {
            BlockPos anchor = revealing.effectiveAnchor();
            float ax = toScreenX(Projection.u(anchor.getX() + 0.5, anchor.getZ() + 0.5), centerU, zoom, screenWidth);
            float ay = toScreenY(Projection.v(anchor.getX() + 0.5, anchor.getY(), anchor.getZ() + 0.5), centerV, zoom, screenHeight);
            float maxRadius = (float) Math.hypot(screenWidth, screenHeight) * 0.72F;

            // Sweep runs from 0.45s to 2.35s
            float sweepT = Mth.clamp((t - 0.45F) / 1.90F, 0.0F, 1.0F);
            float eased = UnlockCinematicController.easeOutCubic(sweepT);
            float waveR = eased * maxRadius;

            int rgb = revealing.definition().themeColorRgb;
            if (sweepT < 1.0F) {
                // Soft cloud veil outside the expanding reveal circle so terrain visibly uncovers as the wave passes
                float veilAlpha = (1.0F - eased * 0.85F) * 0.78F;
                drawAnnulus(graphics, ax, ay, Math.max(0.0F, waveR), maxRadius * 1.4F, 0x8C99AB, veilAlpha, veilAlpha);

                // Luminous sweep edge ring
                if (sweepT > 0.01F) {
                    float band = Math.max(14.0F, waveR * 0.12F);
                    float glowAlpha = (1.0F - sweepT * 0.65F) * 0.90F;
                    drawAnnulus(graphics, ax, ay, Math.max(0.0F, waveR - band), waveR, rgb, 0.0F, glowAlpha);
                    drawAnnulus(graphics, ax, ay, waveR, waveR + band * 0.35F, 0xFFFFFF, glowAlpha * 0.9F, 0.0F);
                }
            }
        }

        // 2. Draw all region anchor icons (grey when locked, themed color when unlocked)
        for (RegionGridIndex.CompiledRegion region : index.regions()) {
            BlockPos anchor = region.effectiveAnchor();
            float sx = toScreenX(Projection.u(anchor.getX() + 0.5, anchor.getZ() + 0.5), centerU, zoom, screenWidth);
            float sy = toScreenY(Projection.v(anchor.getX() + 0.5, anchor.getY(), anchor.getZ() + 0.5), centerV, zoom, screenHeight);
            if (sx < -24 || sx > screenWidth + 24 || sy < -24 || sy > screenHeight + 24) {
                continue;
            }

            boolean unlocked = store != null && store.isRegionUnlocked(region.definition().id);
            float colorBlend = unlocked ? 1.0F : 0.0F;
            float scale = 1.0F;
            float pulseAlpha = 0.0F;
            float pulseRadius = 0.0F;

            if (revealing != null && revealing.definition().id.equals(region.definition().id)) {
                // Grey -> vibrant color transition between 0.15s and 0.75s with elastic bounce
                colorBlend = UnlockCinematicController.easeOutCubic(Mth.clamp((t - 0.15F) / 0.60F, 0.0F, 1.0F));
                float bounceT = Mth.clamp((t - 0.15F) / 0.75F, 0.0F, 1.0F);
                scale = 1.0F + (float) Math.sin(bounceT * Math.PI) * 0.65F;
                if (t >= 0.25F && t <= 1.20F) {
                    float p = (t - 0.25F) / 0.95F;
                    pulseRadius = 8.0F + UnlockCinematicController.easeOutCubic(p) * 34.0F;
                    pulseAlpha = (1.0F - p) * 0.85F;
                }
            }

            if (pulseAlpha > 0.01F) {
                drawAnnulus(graphics, sx, sy, Math.max(0.0F, pulseRadius - 3.0F), pulseRadius, region.definition().themeColorRgb, 0.0F, pulseAlpha);
            }

            int iconRgb = lerpRgb(0x7B828C, region.definition().themeColorRgb, colorBlend);
            int borderRgb = lerpRgb(0x3B4047, 0xFFF7D6, colorBlend);
            drawRegionIcon(graphics, region.definition().icon, sx, sy, 7.5F * scale, iconRgb, borderRgb);
        }

        // 3. Genshin-style top-center unlock banner during map cinematic
        if (revealing != null && t >= 0.60F) {
            drawUnlockBanner(graphics, revealing.definition(), t, screenWidth);
        }
    }

    private static void drawUnlockBanner(GuiGraphics graphics, RegionDefinition def, float t, int screenWidth) {
        float fadeIn = Mth.clamp((t - 0.60F) / 0.45F, 0.0F, 1.0F);
        float fadeOut = Mth.clamp((UnlockCinematicController.MAP_DURATION_SEC - t) / 0.55F, 0.0F, 1.0F);
        float alpha = Math.min(fadeIn, fadeOut);
        if (alpha <= 0.02F) {
            return;
        }

        Font font = Minecraft.getInstance().font;
        int centerX = screenWidth / 2;
        int topY = 28;
        int bannerW = 240;
        int bannerH = def.subtitle.isEmpty() ? 36 : 48;
        int x0 = centerX - bannerW / 2;
        int x1 = centerX + bannerW / 2;

        int bgAlpha = Math.round(alpha * 175) << 24;
        int lineAlpha = Math.round(alpha * 235) << 24;
        int textAlpha = Math.round(alpha * 255) << 24;

        graphics.fill(x0, topY, x1, topY + bannerH, bgAlpha | 0x10141C);
        graphics.fill(x0 + 10, topY + 1, x1 - 10, topY + 2, lineAlpha | def.themeColorRgb);
        graphics.fill(x0 + 10, topY + bannerH - 2, x1 - 10, topY + bannerH - 1, lineAlpha | def.themeColorRgb);

        String title = "「" + def.name + "」 区域已开放";
        graphics.drawCenteredString(font, title, centerX, topY + 10, textAlpha | 0xFFF5DA);
        if (!def.subtitle.isEmpty()) {
            graphics.drawCenteredString(font, def.subtitle, centerX, topY + 26, textAlpha | def.themeColorRgb);
        }
    }

    private static void drawRegionIcon(
        GuiGraphics graphics,
        RegionDefinition.IconType icon,
        float cx,
        float cy,
        float radius,
        int fillRgb,
        int borderRgb
    ) {
        // Outer border diamond / star silhouette, then inner colored core
        float outer = radius + 1.8F;
        drawDiamond(graphics, cx, cy, outer, borderRgb, 0.95F);
        drawDiamond(graphics, cx, cy, radius, fillRgb, 1.0F);
        if (icon == RegionDefinition.IconType.TOWER || icon == RegionDefinition.IconType.OBELISK) {
            drawDiamond(graphics, cx, cy - radius * 0.25F, radius * 0.42F, 0xFFFFFF, 0.9F);
        } else if (icon == RegionDefinition.IconType.STAR) {
            drawDiamond(graphics, cx, cy, radius * 0.48F, 0xFFFCE0, 0.95F);
        } else {
            // Statue: crisp white glowing core dot
            drawDiamond(graphics, cx, cy, radius * 0.38F, 0xFFFFFF, 0.92F);
        }
    }

    private static void drawDiamond(GuiGraphics graphics, float cx, float cy, float r, int rgb, float alpha) {
        Matrix4f mat = graphics.pose().last().pose();
        float cr = ((rgb >> 16) & 0xFF) / 255.0F;
        float cg = ((rgb >> 8) & 0xFF) / 255.0F;
        float cb = (rgb & 0xFF) / 255.0F;

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        BufferBuilder buf = Tesselator.getInstance().getBuilder();
        buf.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        buf.vertex(mat, cx, cy - r, 0.0F).color(cr, cg, cb, alpha).endVertex();
        buf.vertex(mat, cx - r * 0.78F, cy, 0.0F).color(cr, cg, cb, alpha).endVertex();
        buf.vertex(mat, cx, cy + r, 0.0F).color(cr, cg, cb, alpha).endVertex();
        buf.vertex(mat, cx + r * 0.78F, cy, 0.0F).color(cr, cg, cb, alpha).endVertex();
        BufferUploader.drawWithShader(buf.end());
    }

    private static void drawAnnulus(
        GuiGraphics graphics,
        float cx,
        float cy,
        float innerR,
        float outerR,
        int rgb,
        float innerAlpha,
        float outerAlpha
    ) {
        if (outerR <= innerR || (innerAlpha <= 0.005F && outerAlpha <= 0.005F)) {
            return;
        }
        Matrix4f mat = graphics.pose().last().pose();
        float cr = ((rgb >> 16) & 0xFF) / 255.0F;
        float cg = ((rgb >> 8) & 0xFF) / 255.0F;
        float cb = (rgb & 0xFF) / 255.0F;

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        BufferBuilder buf = Tesselator.getInstance().getBuilder();
        buf.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        for (int i = 0; i < SWEEP_SEGMENTS; i++) {
            double a0 = (Math.PI * 2.0 * i) / SWEEP_SEGMENTS;
            double a1 = (Math.PI * 2.0 * (i + 1)) / SWEEP_SEGMENTS;
            float c0 = (float) Math.cos(a0);
            float s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1);
            float s1 = (float) Math.sin(a1);

            buf.vertex(mat, cx + c0 * innerR, cy + s0 * innerR, 0.0F).color(cr, cg, cb, innerAlpha).endVertex();
            buf.vertex(mat, cx + c1 * innerR, cy + s1 * innerR, 0.0F).color(cr, cg, cb, innerAlpha).endVertex();
            buf.vertex(mat, cx + c1 * outerR, cy + s1 * outerR, 0.0F).color(cr, cg, cb, outerAlpha).endVertex();
            buf.vertex(mat, cx + c0 * outerR, cy + s0 * outerR, 0.0F).color(cr, cg, cb, outerAlpha).endVertex();
        }
        BufferUploader.drawWithShader(buf.end());
    }

    private static float toScreenX(double u, double centerU, double zoom, int width) {
        return (float) (width * 0.5 + (u - centerU) * zoom);
    }

    private static float toScreenY(double v, double centerV, double zoom, int height) {
        return (float) (height * 0.5 + (v - centerV) * zoom);
    }

    private static int lerpRgb(int a, int b, float t) {
        int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        int r = Math.round(Mth.lerp(t, ar, br));
        int g = Math.round(Mth.lerp(t, ag, bg));
        int bl = Math.round(Mth.lerp(t, ab, bb));
        return ((r & 0xFF) << 16) | ((g & 0xFF) << 8) | (bl & 0xFF);
    }
}
