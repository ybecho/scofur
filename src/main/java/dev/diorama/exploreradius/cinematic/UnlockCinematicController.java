package dev.diorama.exploreradius.cinematic;

import dev.diorama.MapScreen;
import dev.diorama.Projection;
import dev.diorama.exploreradius.region.RegionGridIndex;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

/**
 * Coordinates the two-stage Genshin-style region unlock cinematic:
 * <ol>
 *   <li><b>World Phase (~4.4s)</b>: Light pillar rises 1 block in front of player (or at anchor),
 *       camera smoothly detaches and ascends to an overhead view of player & ground, then a luminous
 *       3D shockwave ring + particle burst expands outward past the screen edges.</li>
 *   <li><b>Map Phase (~3.4s)</b>: Opens Diorama's fullscreen {@link MapScreen} framed on the newly
 *       unlocked region, ignites the anchor icon from grey to vibrant theme color, sweeps away fog
 *       in an expanding radial wave, and displays a translucent region unlock banner.</li>
 * </ol>
 */
public final class UnlockCinematicController {
    public enum Phase {
        IDLE,
        WORLD_SEQUENCE,
        MAP_SEQUENCE
    }

    public static final float WORLD_DURATION_SEC = 4.35F;
    public static final float RING_START_SEC = 2.40F;
    public static final float MAP_DURATION_SEC = 3.50F;

    private static volatile Phase phase = Phase.IDLE;
    private static RegionGridIndex.CompiledRegion activeRegion;
    private static long phaseStartNanos;

    // World phase anchor & camera snapshot
    private static Vec3 worldAnchor = Vec3.ZERO;
    private static Vec3 startCamPos = Vec3.ZERO;
    private static float startYaw;
    private static float startPitch;
    private static boolean ringSoundPlayed;
    private static boolean mapSoundPlayed;
    private static boolean mapFramed;
    private static int particleTickCounter;

    private UnlockCinematicController() {}

    public static Phase phase() {
        return phase;
    }

    public static boolean isActive() {
        return phase != Phase.IDLE;
    }

    public static boolean isWorldPhaseActive() {
        return phase == Phase.WORLD_SEQUENCE;
    }

    public static boolean isMapPhaseActive() {
        return phase == Phase.MAP_SEQUENCE;
    }

    public static RegionGridIndex.CompiledRegion activeRegion() {
        return activeRegion;
    }

    public static Vec3 worldAnchor() {
        return worldAnchor;
    }

    public static float phaseElapsedSeconds() {
        if (phase == Phase.IDLE) {
            return 0.0F;
        }
        return Math.max(0.0F, (System.nanoTime() - phaseStartNanos) / 1_000_000_000.0F);
    }

    /** Starts the unlock cinematic for {@code region}. Must be called on the client thread. */
    public static void start(RegionGridIndex.CompiledRegion region, BlockPos customAnchor) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (region == null || player == null || mc.level == null) {
            return;
        }

        activeRegion = region;
        ringSoundPlayed = false;
        mapSoundPlayed = false;
        mapFramed = false;
        particleTickCounter = 0;

        if (customAnchor != null) {
            worldAnchor = new Vec3(customAnchor.getX() + 0.5, customAnchor.getY(), customAnchor.getZ() + 0.5);
        } else {
            // Rise 1 block in front of the player along their horizontal facing direction
            Vec3 look = player.getLookAngle();
            double hx = look.x;
            double hz = look.z;
            double len = Math.hypot(hx, hz);
            if (len < 1e-4) {
                hx = 0.0;
                hz = 1.0;
            } else {
                hx /= len;
                hz /= len;
            }
            worldAnchor = new Vec3(player.getX() + hx * 1.25, player.getY(), player.getZ() + hz * 1.25);
        }

        Camera cam = mc.gameRenderer.getMainCamera();
        startCamPos = cam.getPosition();
        startYaw = player.getYRot();
        startPitch = player.getXRot();

        phase = Phase.WORLD_SEQUENCE;
        phaseStartNanos = System.nanoTime();
        mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.BEACON_ACTIVATE, 1.05F, 0.9F));
    }

    /** Immediately aborts any running cinematic and restores normal camera control. */
    public static void cancel() {
        phase = Phase.IDLE;
        activeRegion = null;
        mapFramed = false;
    }

    /** Called every client tick to drive sound cues, particles, and phase transitions. */
    public static void tickClient() {
        if (phase == Phase.IDLE) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            cancel();
            return;
        }

        float t = phaseElapsedSeconds();
        if (phase == Phase.WORLD_SEQUENCE) {
            spawnWorldParticles(mc.level, t);
            if (!ringSoundPlayed && t >= RING_START_SEC) {
                ringSoundPlayed = true;
                mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.AMETHYST_BLOCK_CHIME, 1.2F, 1.0F));
                mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.BEACON_POWER_SELECT, 0.9F, 0.85F));
            }
            if (t >= WORLD_DURATION_SEC) {
                transitionToMapPhase(mc);
            }
        } else if (phase == Phase.MAP_SEQUENCE) {
            if (!mapSoundPlayed && t >= 0.40F) {
                mapSoundPlayed = true;
                mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 1.15F, 0.65F));
            }
            if (!(mc.screen instanceof MapScreen) && t > 0.35F) {
                // Player closed the map screen early
                cancel();
                return;
            }
            if (t >= MAP_DURATION_SEC) {
                phase = Phase.IDLE;
                activeRegion = null;
                mapFramed = false;
            }
        }
    }

    private static void transitionToMapPhase(Minecraft mc) {
        phase = Phase.MAP_SEQUENCE;
        phaseStartNanos = System.nanoTime();
        mapFramed = false;
        mc.setScreen(new MapScreen());
    }

    /**
     * Computes the smooth cinematic camera pose during {@link Phase#WORLD_SEQUENCE}:
     * rises smoothly alongside the light pillar and pitches downward to overlook player & ground.
     *
     * @return {@code double[]{camX, camY, camZ, yaw, pitch}}
     */
    public static double[] computeWorldCameraPose() {
        float t = phaseElapsedSeconds();
        // Smooth ascent between 0.20s and 2.65s, with gentle high-altitude drift afterward
        float climbT = Mth.clamp((t - 0.20F) / 2.45F, 0.0F, 1.0F);
        float ease = easeInOutCubic(climbT);

        float postDrift = Mth.clamp((t - 2.65F) / 1.70F, 0.0F, 1.0F);
        double extraLift = easeOutCubic(postDrift) * 6.0;

        // Pull back slightly opposite the player's starting horizontal facing
        double rad = Math.toRadians(startYaw);
        double backX = Math.sin(rad);
        double backZ = -Math.cos(rad);

        double targetX = worldAnchor.x + backX * 8.5;
        double targetZ = worldAnchor.z + backZ * 8.5;
        double targetY = worldAnchor.y + 22.0 + extraLift;

        double cx = Mth.lerp(ease, startCamPos.x, targetX);
        double cy = Mth.lerp(ease, startCamPos.y, targetY);
        double cz = Mth.lerp(ease, startCamPos.z, targetZ);

        // Look smoothly toward the base of the beam / player area
        double lookX = Mth.lerp(ease, startCamPos.x - backX * 6.0, worldAnchor.x);
        double lookY = Mth.lerp(ease, startCamPos.y, worldAnchor.y + 1.5);
        double lookZ = Mth.lerp(ease, startCamPos.z - backZ * 6.0, worldAnchor.z);

        double dx = lookX - cx;
        double dy = lookY - cy;
        double dz = lookZ - cz;
        double horiz = Math.max(0.001, Math.hypot(dx, dz));
        float desiredYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float desiredPitch = (float) (-Math.toDegrees(Math.atan2(dy, horiz)));

        float yaw = lerpAngle(startYaw, desiredYaw, ease);
        float pitch = Mth.lerp(ease, startPitch, Mth.clamp(desiredPitch, -85.0F, 78.0F));
        return new double[] {cx, cy, cz, yaw, pitch};
    }

    /** Returns beam height in blocks during world phase (0 -> 96). */
    public static float beamHeight() {
        float t = phaseElapsedSeconds();
        float grow = Mth.clamp(t / 1.35F, 0.0F, 1.0F);
        return easeOutCubic(grow) * 96.0F;
    }

    /** Returns expanding shockwave ring radius in blocks (0 before burst, up to 145 blocks). */
    public static float shockwaveRadius() {
        float t = phaseElapsedSeconds();
        if (t < RING_START_SEC) {
            return 0.0F;
        }
        float p = Mth.clamp((t - RING_START_SEC) / (WORLD_DURATION_SEC - RING_START_SEC), 0.0F, 1.0F);
        return 0.8F + easeOutQuart(p) * 145.0F;
    }

    /** Returns 0..1 normalized progress of the expanding ground shockwave ring. */
    public static float shockwaveProgress() {
        float t = phaseElapsedSeconds();
        if (t < RING_START_SEC) {
            return 0.0F;
        }
        return Mth.clamp((t - RING_START_SEC) / (WORLD_DURATION_SEC - RING_START_SEC), 0.0F, 1.0F);
    }

    /**
     * Computes ideal map framing {@code double[]{centerU, centerV, zoom}} once when {@link MapScreen} opens.
     */
    public static double[] consumeInitialMapFraming(int screenWidth, int screenHeight) {
        if (phase != Phase.MAP_SEQUENCE || activeRegion == null || mapFramed) {
            return null;
        }
        mapFramed = true;
        double cx = activeRegion.centerBlockX();
        double cz = activeRegion.centerBlockZ();
        double cy = activeRegion.effectiveAnchor().getY();
        double centerU = Projection.u(cx, cz);
        double centerV = Projection.v(cx, cy, cz);

        double spanU = Math.max(256.0, activeRegion.spanBlocksX() * 1.45);
        double spanV = Math.max(256.0, activeRegion.spanBlocksZ() * Math.max(0.4, Projection.sin()) * 1.45);
        double zoomX = screenWidth / spanU;
        double zoomY = screenHeight / spanV;
        double zoom = Mth.clamp(Math.min(zoomX, zoomY), 0.06, 2.0);
        return new double[] {centerU, centerV, zoom};
    }

    private static void spawnWorldParticles(ClientLevel level, float t) {
        if (activeRegion == null) {
            return;
        }
        particleTickCounter++;
        int rgb = activeRegion.definition().themeColorRgb;
        float r = ((rgb >> 16) & 0xFF) / 255.0F;
        float g = ((rgb >> 8) & 0xFF) / 255.0F;
        float b = (rgb & 0xFF) / 255.0F;
        DustParticleOptions dust = new DustParticleOptions(new Vector3f(r, g, b), 1.6F);

        // Rising light motes around the beam
        for (int i = 0; i < 6; i++) {
            double ang = (particleTickCounter * 0.45 + i * (Math.PI * 2.0 / 6.0));
            double rad = 0.65 + (i % 2) * 0.35;
            double px = worldAnchor.x + Math.cos(ang) * rad;
            double pz = worldAnchor.z + Math.sin(ang) * rad;
            double py = worldAnchor.y + (t * 14.0 + i * 2.5) % 28.0;
            level.addParticle(ParticleTypes.END_ROD, px, py, pz, 0.0, 0.25, 0.0);
        }

        // Expanding ring perimeter particles during shockwave burst
        float ringR = shockwaveRadius();
        if (ringR > 0.5F && ringR < 80.0F) {
            int count = Math.min(48, Math.max(18, (int) (ringR * 1.6F)));
            for (int i = 0; i < count; i++) {
                double ang = (Math.PI * 2.0 * i) / count + particleTickCounter * 0.08;
                double px = worldAnchor.x + Math.cos(ang) * ringR;
                double pz = worldAnchor.z + Math.sin(ang) * ringR;
                double py = worldAnchor.y + 0.35;
                level.addParticle(dust, px, py, pz, Math.cos(ang) * 0.15, 0.06, Math.sin(ang) * 0.15);
                if ((i & 3) == 0) {
                    level.addParticle(ParticleTypes.END_ROD, px, py + 0.2, pz, 0.0, 0.18, 0.0);
                }
            }
        }
    }

    public static float easeOutCubic(float x) {
        float inv = 1.0F - Mth.clamp(x, 0.0F, 1.0F);
        return 1.0F - inv * inv * inv;
    }

    public static float easeOutQuart(float x) {
        float inv = 1.0F - Mth.clamp(x, 0.0F, 1.0F);
        return 1.0F - inv * inv * inv * inv;
    }

    public static float easeInOutCubic(float x) {
        float v = Mth.clamp(x, 0.0F, 1.0F);
        return v < 0.5F ? 4.0F * v * v * v : 1.0F - (float) Math.pow(-2.0 * v + 2.0, 3.0) / 2.0F;
    }

    private static float lerpAngle(float from, float to, float t) {
        float delta = Mth.wrapDegrees(to - from);
        return from + delta * t;
    }
}
