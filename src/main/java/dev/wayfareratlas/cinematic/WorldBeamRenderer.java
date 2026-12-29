package dev.wayfareratlas.cinematic;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.wayfareratlas.region.RegionGridIndex;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * Renders the upgraded 3D world unlock sequence anchored directly at the Terminus Tower coordinate:
 * <ol>
 *   <li>Rotating golden-themed runic activation circle at the tower base.</li>
 *   <li>Triple-layer volumetric sky-piercing light pillar (white-gold core + theme column + breathing outer halo).</li>
 *   <li>Counter-rotating double-helix luminous ribbons &amp; ascending horizontal halo rings climbing the shaft.</li>
 *   <li>Dual harmonic expanding 3D shockwave rings + translucent rising energy dome sweeping past the horizon.</li>
 * </ol>
 */
public final class WorldBeamRenderer {
    private static final int BEAM_SEGMENTS = 20;
    private static final int RING_SEGMENTS = 72;
    private static final int HELIX_STEPS = 44;

    private WorldBeamRenderer() {}

    public static void render(WorldRenderContext context) {
        if (!UnlockCinematicController.isWorldPhaseActive()) {
            return;
        }
        RegionGridIndex.CompiledRegion region = UnlockCinematicController.activeRegion();
        if (region == null) {
            return;
        }

        Vec3 cam = context.camera().getPosition();
        Vec3 anchor = UnlockCinematicController.worldAnchor();
        PoseStack pose = context.matrixStack();

        float elapsed = UnlockCinematicController.phaseElapsedSeconds();
        float ignition = UnlockCinematicController.ignitionProgress();
        float height = UnlockCinematicController.beamHeight();
        float ringRadius = UnlockCinematicController.shockwaveRadius();
        float echoRadius = UnlockCinematicController.echoRingRadius();
        float ringProgress = UnlockCinematicController.shockwaveProgress();

        int rgb = region.definition().themeColorRgb;
        float tr = ((rgb >> 16) & 0xFF) / 255.0F;
        float tg = ((rgb >> 8) & 0xFF) / 255.0F;
        float tb = (rgb & 0xFF) / 255.0F;

        // Warm golden highlight accent
        float gr = 1.0F;
        float gg = 0.90F;
        float gb = 0.56F;

        pose.pushPose();
        pose.translate(anchor.x - cam.x, anchor.y - cam.y, anchor.z - cam.z);

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.depthMask(false);
        RenderSystem.setShader(GameRenderer::getPositionColorShader);

        try {
            Matrix4f mat = pose.last().pose();
            float spin = elapsed * 2.1F;
            float fadeTail = 1.0F - ringProgress * 0.42F;

            // 1. Runic activation circle around the exact tower base (ignites immediately at t=0)
            float circleEase = UnlockCinematicController.easeOutCubic(ignition);
            float baseRadius = 1.2F + circleEase * 2.8F;
            float baseAlpha = Math.min(0.88F, ignition * 1.4F) * fadeTail;
            drawShockwaveRing(mat, baseRadius, 0.55F, 0.18F, gr, gg, gb, baseAlpha);
            drawShockwaveRing(mat, baseRadius * 0.72F, 0.35F, 0.22F, tr, tg, tb, baseAlpha * 0.85F);
            // Rotating 8-point runic star ticks on the tower plinth
            drawRunicSpokes(mat, baseRadius * 0.95F, 0.20F, spin * 0.8F, gr, gg, gb, baseAlpha * 0.75F);

            // 2. Sky-piercing triple-layer volumetric light pillar (launches at t=0.55s)
            if (height > 0.1F) {
                float beamAge = Math.max(0.0F, elapsed - dev.wayfareratlas.config.CinematicThemeConfig.get().beamStartSeconds);
                float ramp = Math.min(1.0F, beamAge * 2.4F);

                // 2a. Incandescent pure-white core
                drawBeamCylinder(mat, 0.30F, height, spin, 1.0F, 1.0F, 1.0F, 0.94F * ramp * fadeTail, 0.10F * fadeTail);
                // 2b. Saturated theme-colored inner shaft
                float midR = 0.72F + (float) Math.sin(elapsed * 6.5F) * 0.06F;
                drawBeamCylinder(mat, midR, height, -spin * 0.7F, tr, tg, tb, 0.62F * ramp * fadeTail, 0.04F * fadeTail);
                // 2c. Soft atmospheric outer halo
                float haloR = 1.42F + (float) Math.sin(elapsed * 4.2F) * 0.12F;
                drawBeamCylinder(mat, haloR, height * 0.92F, spin * 0.35F, gr * 0.45F + tr * 0.55F, gg * 0.45F + tg * 0.55F, gb * 0.45F + tb * 0.55F, 0.30F * ramp * fadeTail, 0.0F);

                // 2d. Double-helix rising luminous energy ribbons spiraling up around the tower beam
                float helixHeight = Math.min(height, 68.0F);
                drawHelixRibbon(mat, 1.25F, helixHeight, spin * 1.65F, 0.34F, gr, gg, gb, 0.78F * ramp * fadeTail);
                drawHelixRibbon(mat, 1.25F, helixHeight, spin * 1.65F + (float) Math.PI, 0.34F, tr, tg, tb, 0.72F * ramp * fadeTail);

                // 2e. Three climbing horizontal halo rings pulsing up the beam shaft
                for (int k = 0; k < 3; k++) {
                    float cycle = (beamAge * 0.85F + k / 3.0F) % 1.0F;
                    float ry = cycle * Math.min(height, 44.0F);
                    float rRad = 1.1F + cycle * 2.4F;
                    float rAlpha = (float) Math.sin(cycle * Math.PI) * 0.68F * ramp * fadeTail;
                    drawShockwaveRing(mat, rRad, 0.42F, ry, k == 0 ? 1.0F : tr, k == 0 ? 0.95F : tg, k == 0 ? 0.80F : tb, rAlpha);
                }
            }

            // 3. Dual harmonic 3D shockwave rings & rising translucent energy wall
            if (ringRadius > 0.5F) {
                float bandWidth = Math.max(2.6F, ringRadius * 0.15F);
                float ringAlpha = (1.0F - ringProgress * 0.52F) * 0.90F;
                drawShockwaveRing(mat, ringRadius, bandWidth, 0.30F, tr, tg, tb, ringAlpha);
                drawShockwaveRing(mat, ringRadius * 0.97F, bandWidth * 0.38F, 0.42F, 1.0F, 0.98F, 0.88F, ringAlpha * 0.85F);

                // Vertical luminous curtain lip rising slightly along the advancing shockwave front
                float wallH = Math.max(1.2F, Math.min(9.0F, ringRadius * 0.14F));
                drawBeamCylinder(mat, ringRadius, wallH, 0.0F, tr, tg, tb, ringAlpha * 0.34F, 0.0F);
            }
            if (echoRadius > 0.5F) {
                float echoP = Mth.clamp(echoRadius / 135.0F, 0.0F, 1.0F);
                float echoWidth = Math.max(1.8F, echoRadius * 0.12F);
                float echoAlpha = (1.0F - echoP * 0.65F) * 0.68F;
                drawShockwaveRing(mat, echoRadius, echoWidth, 0.55F, gr, gg, gb, echoAlpha);
            }
        } finally {
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
            pose.popPose();
        }
    }

    private static void drawRunicSpokes(
        Matrix4f mat,
        float radius,
        float y,
        float angleOffset,
        float r,
        float g,
        float b,
        float alpha
    ) {
        if (alpha <= 0.01F) {
            return;
        }
        BufferBuilder buf = Tesselator.getInstance().getBuilder();
        buf.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        float halfW = 0.09F;
        for (int i = 0; i < 8; i++) {
            double ang = angleOffset + (Math.PI * 0.25 * i);
            float cx = (float) Math.cos(ang);
            float cz = (float) Math.sin(ang);
            float px = -cz * halfW;
            float pz = cx * halfW;
            float inner = radius * 0.38F;
            buf.vertex(mat, cx * inner - px, y, cz * inner - pz).color(r, g, b, alpha * 0.25F).endVertex();
            buf.vertex(mat, cx * inner + px, y, cz * inner + pz).color(r, g, b, alpha * 0.25F).endVertex();
            buf.vertex(mat, cx * radius + px, y, cz * radius + pz).color(r, g, b, alpha).endVertex();
            buf.vertex(mat, cx * radius - px, y, cz * radius - pz).color(r, g, b, alpha).endVertex();
        }
        BufferUploader.drawWithShader(buf.end());
    }

    private static void drawHelixRibbon(
        Matrix4f mat,
        float radius,
        float height,
        float startAngle,
        float ribbonHalfH,
        float r,
        float g,
        float b,
        float alpha
    ) {
        if (height <= 0.5F || alpha <= 0.01F) {
            return;
        }
        BufferBuilder buf = Tesselator.getInstance().getBuilder();
        buf.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        float turns = 3.5F;
        for (int i = 0; i < HELIX_STEPS; i++) {
            float f0 = (float) i / HELIX_STEPS;
            float f1 = (float) (i + 1) / HELIX_STEPS;
            double a0 = startAngle + f0 * turns * Math.PI * 2.0;
            double a1 = startAngle + f1 * turns * Math.PI * 2.0;
            float rad0 = radius * (1.0F + f0 * 0.35F);
            float rad1 = radius * (1.0F + f1 * 0.35F);
            float y0 = f0 * height;
            float y1 = f1 * height;
            float alpha0 = alpha * (1.0F - f0 * 0.85F);
            float alpha1 = alpha * (1.0F - f1 * 0.85F);

            float x0 = (float) Math.cos(a0) * rad0;
            float z0 = (float) Math.sin(a0) * rad0;
            float x1 = (float) Math.cos(a1) * rad1;
            float z1 = (float) Math.sin(a1) * rad1;

            buf.vertex(mat, x0, y0 - ribbonHalfH, z0).color(r, g, b, alpha0).endVertex();
            buf.vertex(mat, x1, y1 - ribbonHalfH, z1).color(r, g, b, alpha1).endVertex();
            buf.vertex(mat, x1, y1 + ribbonHalfH, z1).color(r, g, b, alpha1).endVertex();
            buf.vertex(mat, x0, y0 + ribbonHalfH, z0).color(r, g, b, alpha0).endVertex();
        }
        BufferUploader.drawWithShader(buf.end());
    }

    private static void drawBeamCylinder(
        Matrix4f mat,
        float radius,
        float height,
        float angleOffset,
        float r,
        float g,
        float b,
        float bottomAlpha,
        float topAlpha
    ) {
        if (height <= 0.05F || (bottomAlpha <= 0.008F && topAlpha <= 0.008F)) {
            return;
        }
        BufferBuilder buf = Tesselator.getInstance().getBuilder();
        buf.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        for (int i = 0; i < BEAM_SEGMENTS; i++) {
            double a0 = angleOffset + (Math.PI * 2.0 * i) / BEAM_SEGMENTS;
            double a1 = angleOffset + (Math.PI * 2.0 * (i + 1)) / BEAM_SEGMENTS;
            float x0 = (float) (Math.cos(a0) * radius);
            float z0 = (float) (Math.sin(a0) * radius);
            float x1 = (float) (Math.cos(a1) * radius);
            float z1 = (float) (Math.sin(a1) * radius);

            buf.vertex(mat, x0, 0.0F, z0).color(r, g, b, bottomAlpha).endVertex();
            buf.vertex(mat, x1, 0.0F, z1).color(r, g, b, bottomAlpha).endVertex();
            buf.vertex(mat, x1, height, z1).color(r, g, b, topAlpha).endVertex();
            buf.vertex(mat, x0, height, z0).color(r, g, b, topAlpha).endVertex();
        }
        BufferUploader.drawWithShader(buf.end());
    }

    private static void drawShockwaveRing(
        Matrix4f mat,
        float outerRadius,
        float width,
        float y,
        float r,
        float g,
        float b,
        float alpha
    ) {
        if (outerRadius <= 0.05F || alpha <= 0.008F) {
            return;
        }
        float innerRadius = Math.max(0.05F, outerRadius - width);
        BufferBuilder buf = Tesselator.getInstance().getBuilder();
        buf.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        for (int i = 0; i < RING_SEGMENTS; i++) {
            double a0 = (Math.PI * 2.0 * i) / RING_SEGMENTS;
            double a1 = (Math.PI * 2.0 * (i + 1)) / RING_SEGMENTS;
            float c0 = (float) Math.cos(a0);
            float s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1);
            float s1 = (float) Math.sin(a1);

            buf.vertex(mat, c0 * innerRadius, y, s0 * innerRadius).color(r, g, b, 0.0F).endVertex();
            buf.vertex(mat, c1 * innerRadius, y, s1 * innerRadius).color(r, g, b, 0.0F).endVertex();
            buf.vertex(mat, c1 * outerRadius, y + 0.16F, s1 * outerRadius).color(r, g, b, alpha).endVertex();
            buf.vertex(mat, c0 * outerRadius, y + 0.16F, s0 * outerRadius).color(r, g, b, alpha).endVertex();
        }
        BufferUploader.drawWithShader(buf.end());
    }
}
