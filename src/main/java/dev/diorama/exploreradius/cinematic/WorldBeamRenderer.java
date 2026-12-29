package dev.diorama.exploreradius.cinematic;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.diorama.exploreradius.region.RegionGridIndex;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * Renders the 3D translucent light pillar and expanding glowing shockwave ring in the world
 * during {@link UnlockCinematicController.Phase#WORLD_SEQUENCE}.
 */
public final class WorldBeamRenderer {
    private static final int BEAM_SEGMENTS = 16;
    private static final int RING_SEGMENTS = 64;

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
        float height = UnlockCinematicController.beamHeight();
        float ringRadius = UnlockCinematicController.shockwaveRadius();
        float ringProgress = UnlockCinematicController.shockwaveProgress();

        int rgb = region.definition().themeColorRgb;
        float tr = ((rgb >> 16) & 0xFF) / 255.0F;
        float tg = ((rgb >> 8) & 0xFF) / 255.0F;
        float tb = (rgb & 0xFF) / 255.0F;

        pose.pushPose();
        pose.translate(anchor.x - cam.x, anchor.y - cam.y, anchor.z - cam.z);

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.depthMask(false);
        RenderSystem.setShader(GameRenderer::getPositionColorShader);

        try {
            Matrix4f mat = pose.last().pose();
            float spin = elapsed * 2.2F;

            // 1. Inner pure-white glowing core pillar
            float coreAlpha = Math.min(0.92F, elapsed * 1.4F) * (1.0F - ringProgress * 0.35F);
            drawBeamCylinder(mat, 0.36F, height, spin, 1.0F, 1.0F, 1.0F, coreAlpha, 0.08F);

            // 2. Outer themed-color radiant aura pillar
            float outerRadius = 0.85F + (float) Math.sin(elapsed * 5.0F) * 0.08F;
            float outerAlpha = Math.min(0.55F, elapsed * 0.9F) * (1.0F - ringProgress * 0.45F);
            drawBeamCylinder(mat, outerRadius, height, -spin * 0.65F, tr, tg, tb, outerAlpha, 0.02F);

            // 3. Expanding 3D luminous ground shockwave ring (bursts outward past screen edges)
            if (ringRadius > 0.5F) {
                float bandWidth = Math.max(2.2F, ringRadius * 0.16F);
                float ringAlpha = (1.0F - ringProgress * 0.55F) * 0.88F;
                drawShockwaveRing(mat, ringRadius, bandWidth, 0.25F, tr, tg, tb, ringAlpha);
                drawShockwaveRing(mat, ringRadius * 0.96F, bandWidth * 0.40F, 0.35F, 1.0F, 1.0F, 1.0F, ringAlpha * 0.75F);
            }
        } finally {
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
            pose.popPose();
        }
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
        if (height <= 0.05F || bottomAlpha <= 0.01F) {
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
            buf.vertex(mat, c1 * outerRadius, y + 0.15F, s1 * outerRadius).color(r, g, b, alpha).endVertex();
            buf.vertex(mat, c0 * outerRadius, y + 0.15F, s0 * outerRadius).color(r, g, b, alpha).endVertex();
        }
        BufferUploader.drawWithShader(buf.end());
    }
}
