package dev.wayfareratlas.cinematic;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.wayfareratlas.config.WayfarerClientConfig;
import dev.wayfareratlas.net.ClientNetworkState;
import dev.wayfareratlas.net.WayfarerPackets;
import dev.wayfareratlas.region.ExploredChunkStore;
import dev.wayfareratlas.region.RegionGridIndex;
import dev.wayfareratlas.region.RegionRegistry;
import dev.wayfareratlas.region.RegionUnlockApi;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * Interactive world Light Orb system for tower-less (or button-decoupled) regions:
 * <ul>
 *   <li>Renders a luminous floating orb with counter-rotating starlight rings at each locked
 *       region's {@code orbPos} (falls back to {@code anchor} if not separately configured).</li>
 *   <li>Right-clicking the orb plays a 1.2s smooth absorption sequence (orb pulls into the player
 *       with trailing particles and crystalline audio), then triggers the region unlock &amp; 3D
 *       cinematic at {@code cinematicAnchor} (falls back to {@code anchor}).</li>
 * </ul>
 */
public final class RegionOrbController {
    private static final double INTERACT_RANGE = 5.5;
    private static final double RENDER_RANGE_SQ = 96.0 * 96.0;
    private static final long ABSORB_DURATION_NS = 1_200_000_000L; // 1.2 seconds

    private static volatile RegionGridIndex.CompiledRegion targetedOrb;
    private static volatile RegionGridIndex.CompiledRegion absorbingRegion;
    private static volatile String absorbingDim = "";
    private static volatile Vec3 absorbStartPos = Vec3.ZERO;
    private static volatile long absorbStartNs = 0L;
    private static volatile int absorbTickCounter = 0;

    private RegionOrbController() {}

    public static void cancel() {
        targetedOrb = null;
        absorbingRegion = null;
        absorbingDim = "";
        absorbStartNs = 0L;
    }

    public static boolean isAbsorbing() {
        return absorbingRegion != null;
    }

    /** Right-click handler called from UseItemCallback / UseBlockCallback. Returns true if an orb was triggered. */
    public static boolean tryInteractRightClick(Minecraft mc) {
        if (mc == null || mc.player == null || mc.level == null) return false;
        if (isAbsorbing() || UnlockCinematicController.isActive()) return false;
        if (!WayfarerClientConfig.get().regionSystemEnabled) return false;

        RegionGridIndex.CompiledRegion hit = findTargetedOrb(mc);
        if (hit == null) return false;

        BlockPos p = hit.effectiveOrbPos();
        absorbingRegion = hit;
        absorbingDim = mc.level.dimension().location().toString();
        absorbStartPos = new Vec3(p.getX() + 0.5, p.getY() + 1.25, p.getZ() + 0.5);
        absorbStartNs = System.nanoTime();
        absorbTickCounter = 0;

        mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.AMETHYST_BLOCK_CHIME, 1.15F, 0.95F));
        mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.BEACON_ACTIVATE, 1.35F, 0.55F));
        return true;
    }

    public static void tickClient(Minecraft mc) {
        if (mc == null || mc.player == null || mc.level == null) {
            targetedOrb = null;
            return;
        }
        if (absorbingRegion != null) {
            targetedOrb = null;
            long elapsed = System.nanoTime() - absorbStartNs;
            float progress = Mth.clamp(elapsed / (float) ABSORB_DURATION_NS, 0.0F, 1.0F);
            Vec3 curPos = sampleAbsorbPosition(mc.player, progress);

            // Spawn trailing convergence sparkles along the absorption arc
            if (++absorbTickCounter % 2 == 0) {
                for (int i = 0; i < 3; i++) {
                    double ox = (mc.level.random.nextDouble() - 0.5) * 0.28;
                    double oy = (mc.level.random.nextDouble() - 0.5) * 0.28;
                    double oz = (mc.level.random.nextDouble() - 0.5) * 0.28;
                    mc.level.addParticle(ParticleTypes.END_ROD, curPos.x + ox, curPos.y + oy, curPos.z + oz, 0.0, 0.02, 0.0);
                }
            }

            if (progress >= 1.0F) {
                RegionGridIndex.CompiledRegion finished = absorbingRegion;
                String dim = absorbingDim;
                absorbingRegion = null;
                absorbingDim = "";

                mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.PLAYER_LEVELUP, 1.25F, 0.75F));
                // Trigger authoritative unlock (server syncs teammates silently, plays cinematic only for triggerer!)
                if (ClientNetworkState.isConnectedToModdedServer()
                    && ClientPlayNetworking.canSend(WayfarerPackets.C2S_ABSORB_LIGHT_ORB)) {
                    FriendlyByteBuf buf = PacketByteBufs.create();
                    buf.writeUtf(dim, 128);
                    buf.writeUtf(finished.definition().id, 128);
                    ClientPlayNetworking.send(WayfarerPackets.C2S_ABSORB_LIGHT_ORB, buf);
                } else {
                    RegionUnlockApi.unlockRegionClient(dim, finished.definition().id, finished.effectiveCinematicAnchor(), true);
                }
            }
            return;
        }

        targetedOrb = findTargetedOrb(mc);
    }

    private static RegionGridIndex.CompiledRegion findTargetedOrb(Minecraft mc) {
        if (!WayfarerClientConfig.get().regionSystemEnabled || UnlockCinematicController.isActive()) {
            return null;
        }
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) return null;
        ExploredChunkStore explored = ExploredChunkStore.active();
        String dim = mc.level.dimension().location().toString();
        RegionGridIndex index = RegionRegistry.indexFor(dim);
        if (index.isEmpty()) return null;

        Vec3 eye = player.getEyePosition(1.0F);
        Vec3 look = player.getViewVector(1.0F).normalize();
        RegionGridIndex.CompiledRegion best = null;
        double bestScore = Double.MAX_VALUE;

        for (RegionGridIndex.CompiledRegion cr : index.regions()) {
            if (!cr.definition().useLightOrb) continue;
            if (explored != null && explored.isRegionUnlocked(cr.definition().id)) continue;
            BlockPos p = cr.effectiveOrbPos();
            if (p == null) continue;

            Vec3 orb = new Vec3(p.getX() + 0.5, p.getY() + 1.25, p.getZ() + 0.5);
            Vec3 toOrb = orb.subtract(eye);
            double dist = toOrb.length();
            if (dist > INTERACT_RANGE) continue;

            double dot = dist > 0.001 ? toOrb.normalize().dot(look) : 1.0;
            // Hit if looking within ~16 degrees OR standing right next to the orb (< 2.2 blocks)
            if (dot >= 0.96 || (dist <= 2.2 && dot >= 0.72)) {
                double score = dist * (1.2 - dot);
                if (score < bestScore) {
                    bestScore = score;
                    best = cr;
                }
            }
        }
        return best;
    }

    private static Vec3 sampleAbsorbPosition(LocalPlayer player, float t) {
        Vec3 target = player.getEyePosition(1.0F).add(0.0, -0.35, 0.0);
        // Smooth ease-in-out cubic with a slight upward arc
        float ease = t < 0.5F ? 4.0F * t * t * t : 1.0F - (float) Math.pow(-2.0F * t + 2.0F, 3.0) / 2.0F;
        double arcY = Math.sin(t * Math.PI) * 0.85;
        return new Vec3(
            Mth.lerp(ease, absorbStartPos.x, target.x),
            Mth.lerp(ease, absorbStartPos.y, target.y) + arcY,
            Mth.lerp(ease, absorbStartPos.z, target.z)
        );
    }

    public static void renderHudPrompt(GuiGraphics ctx, Minecraft mc) {
        if (mc == null || mc.player == null || mc.screen != null) return;
        if (absorbingRegion != null) {
            int sw = mc.getWindow().getGuiScaledWidth();
            int sh = mc.getWindow().getGuiScaledHeight();
            String msg = "✦ 正在吸收星辉光团 · " + absorbingRegion.definition().name + " ✦";
            int tw = mc.font.width(msg);
            int y = sh / 2 + 26;
            ctx.fill(sw / 2 - tw / 2 - 8, y - 3, sw / 2 + tw / 2 + 8, y + 11, 0xAA0A1624);
            ctx.drawCenteredString(mc.font, msg, sw / 2, y, 0xFF7CF4FF);
            return;
        }
        RegionGridIndex.CompiledRegion hit = targetedOrb;
        if (hit == null) return;
        int sw = mc.getWindow().getGuiScaledWidth();
        int sh = mc.getWindow().getGuiScaledHeight();
        String msg = "[右键] 吸收光团 · 解锁「" + hit.definition().name + "」";
        int tw = mc.font.width(msg);
        int y = sh / 2 + 22;
        ctx.fill(sw / 2 - tw / 2 - 8, y - 3, sw / 2 + tw / 2 + 8, y + 11, 0xB8091522);
        ctx.renderOutline(sw / 2 - tw / 2 - 8, y - 3, tw + 16, 14, 0xCC5CE6FF);
        ctx.drawCenteredString(mc.font, msg, sw / 2, y, 0xFFEAF9FF);
    }

    public static void renderWorld(WorldRenderContext context) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || mc.player == null) return;
        if (!WayfarerClientConfig.get().regionSystemEnabled) return;

        String dim = mc.level.dimension().location().toString();
        RegionGridIndex index = RegionRegistry.indexFor(dim);
        if (index.isEmpty() && absorbingRegion == null) return;

        Vec3 cam = context.camera().getPosition();
        PoseStack pose = context.matrixStack();
        double timeSec = System.nanoTime() / 1_000_000_000.0;
        ExploredChunkStore explored = ExploredChunkStore.active();

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.depthMask(false);
        RenderSystem.setShader(GameRenderer::getPositionColorShader);

        try {
            // 1. Render idle floating Light Orbs for locked regions with useLightOrb=true
            for (RegionGridIndex.CompiledRegion cr : index.regions()) {
                if (!cr.definition().useLightOrb) continue;
                if (cr == absorbingRegion) continue;
                if (explored != null && explored.isRegionUnlocked(cr.definition().id)) continue;
                BlockPos p = cr.effectiveOrbPos();
                if (p == null) continue;

                double ox = p.getX() + 0.5;
                double oy = p.getY() + 1.25 + Math.sin(timeSec * 2.2 + cr.index()) * 0.16;
                double oz = p.getZ() + 0.5;
                double dx = ox - cam.x, dy = oy - cam.y, dz = oz - cam.z;
                if (dx * dx + dy * dy + dz * dz > RENDER_RANGE_SQ) continue;

                boolean aimed = (cr == targetedOrb);
                float scale = aimed ? 1.22F : 1.0F;
                drawLightOrb(pose, dx, dy, dz, scale, cr.definition().themeColorRgb, timeSec, aimed ? 1.0F : 0.88F);
            }

            // 2. Render active absorbing orb flying into the player!
            if (absorbingRegion != null) {
                float progress = Mth.clamp((System.nanoTime() - absorbStartNs) / (float) ABSORB_DURATION_NS, 0.0F, 1.0F);
                Vec3 pos = sampleAbsorbPosition(mc.player, progress);
                float shrink = Math.max(0.12F, 1.35F * (1.0F - progress * 0.85F));
                float alpha = Math.max(0.15F, 1.0F - progress * 0.55F);
                drawLightOrb(
                    pose,
                    pos.x - cam.x, pos.y - cam.y, pos.z - cam.z,
                    shrink,
                    absorbingRegion.definition().themeColorRgb,
                    timeSec * 3.0,
                    alpha
                );
            }
        } finally {
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    private static void drawLightOrb(PoseStack pose, double rx, double ry, double rz, float scale,
                                     int themeRgb, double timeSec, float alphaScale) {
        float tr = ((themeRgb >> 16) & 0xFF) / 255.0F;
        float tg = ((themeRgb >> 8) & 0xFF) / 255.0F;
        float tb = (themeRgb & 0xFF) / 255.0F;
        float pulse = 0.88F + 0.14F * (float) Math.sin(timeSec * 4.0);

        pose.pushPose();
        pose.translate(rx, ry, rz);
        Matrix4f mat = pose.last().pose();

        // Outer translucent aura octahedron
        drawOctahedron(mat, 0.52F * scale * pulse, (float) (timeSec * 0.8), tr, tg, tb, 0.30F * alphaScale);
        // Mid glowing crystal
        drawOctahedron(mat, 0.30F * scale, (float) (-timeSec * 1.4),
            Math.min(1.0F, tr * 0.65F + 0.35F), Math.min(1.0F, tg * 0.65F + 0.35F), Math.min(1.0F, tb * 0.65F + 0.35F),
            0.72F * alphaScale);
        // Bright white-gold core
        drawOctahedron(mat, 0.15F * scale, (float) (timeSec * 2.2), 1.0F, 0.98F, 0.90F, 0.96F * alphaScale);

        // Two counter-rotating starlight rings
        drawTiltedRing(mat, 0.64F * scale, 0.035F * scale, 0.55F, (float) (timeSec * 1.6), tr, tg, tb, 0.78F * alphaScale);
        drawTiltedRing(mat, 0.50F * scale, 0.028F * scale, -0.75F, (float) (-timeSec * 2.1), 1.0F, 0.92F, 0.65F, 0.72F * alphaScale);

        pose.popPose();
    }

    private static void drawOctahedron(Matrix4f mat, float r, float yaw, float cr, float cg, float cb, float ca) {
        BufferBuilder buf = Tesselator.getInstance().getBuilder();
        buf.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
        float c0 = Mth.cos(yaw), s0 = Mth.sin(yaw);
        float[] px = {r * c0, -r * s0, -r * c0, r * s0};
        float[] pz = {r * s0, r * c0, -r * s0, -r * c0};
        for (int i = 0; i < 4; i++) {
            int j = (i + 1) & 3;
            // Upper pyramid face
            buf.vertex(mat, 0, r * 1.25F, 0).color(cr, cg, cb, ca).endVertex();
            buf.vertex(mat, px[i], 0, pz[i]).color(cr, cg, cb, ca * 0.85F).endVertex();
            buf.vertex(mat, px[j], 0, pz[j]).color(cr, cg, cb, ca * 0.85F).endVertex();
            // Lower pyramid face
            buf.vertex(mat, 0, -r * 1.25F, 0).color(cr, cg, cb, ca).endVertex();
            buf.vertex(mat, px[j], 0, pz[j]).color(cr, cg, cb, ca * 0.85F).endVertex();
            buf.vertex(mat, px[i], 0, pz[i]).color(cr, cg, cb, ca * 0.85F).endVertex();
        }
        BufferUploader.drawWithShader(buf.end());
    }

    private static void drawTiltedRing(Matrix4f mat, float radius, float halfWidth, float tiltRad, float spinRad,
                                       float cr, float cg, float cb, float ca) {
        int segs = 28;
        float cosT = Mth.cos(tiltRad);
        float sinT = Mth.sin(tiltRad);
        BufferBuilder buf = Tesselator.getInstance().getBuilder();
        buf.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        for (int i = 0; i < segs; i++) {
            float a0 = spinRad + (float) (i * 2.0 * Math.PI / segs);
            float a1 = spinRad + (float) ((i + 1) * 2.0 * Math.PI / segs);
            float rIn = radius - halfWidth;
            float rOut = radius + halfWidth;

            float x0i = Mth.cos(a0) * rIn, z0i = Mth.sin(a0) * rIn;
            float x0o = Mth.cos(a0) * rOut, z0o = Mth.sin(a0) * rOut;
            float x1i = Mth.cos(a1) * rIn, z1i = Mth.sin(a1) * rIn;
            float x1o = Mth.cos(a1) * rOut, z1o = Mth.sin(a1) * rOut;

            // Tilt around X axis
            buf.vertex(mat, x0i, -z0i * sinT, z0i * cosT).color(cr, cg, cb, ca).endVertex();
            buf.vertex(mat, x0o, -z0o * sinT, z0o * cosT).color(cr, cg, cb, ca * 0.45F).endVertex();
            buf.vertex(mat, x1o, -z1o * sinT, z1o * cosT).color(cr, cg, cb, ca * 0.45F).endVertex();
            buf.vertex(mat, x1i, -z1i * sinT, z1i * cosT).color(cr, cg, cb, ca).endVertex();
        }
        BufferUploader.drawWithShader(buf.end());
    }
}
