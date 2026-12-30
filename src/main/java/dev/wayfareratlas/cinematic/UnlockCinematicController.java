package dev.wayfareratlas.cinematic;

import dev.wayfareratlas.api.MapBackendRegistry;
import dev.wayfareratlas.config.CinematicThemeConfig;
import dev.wayfareratlas.region.RegionGridIndex;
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
 * Coordinates the multi-stage tower-anchored Genshin-style region unlock cinematic:
 * <ol>
 *   <li><b>Ignition Charge (0.00s – 0.60s)</b>: Runic ground circle ignites around the exact
 *       Terminus Tower coordinate while camera smoothly frames the tower spire.</li>
 *   <li><b>Sky-Piercing Pillar &amp; Orbital Crane (0.55s – 2.65s)</b>: Triple-layer volumetric
 *       light pillar + counter-rotating double-helix energy ribbons + climbing halo rings launch
 *       straight upward from the tower coordinate as the camera gracefully orbits and ascends.</li>
 *   <li><b>Resonance Shockwave Dome (2.65s – 4.75s)</b>: Dual harmonic shockwave rings and energy
 *       dome sweep past the screen edges with particle crown and soft luminous crossfade.</li>
 *   <li><b>Map Reveal Sequence (4.75s – 8.55s)</b>: Opens Diorama's fullscreen {@link MapScreen}
 *       framed on the region, ignites the textured emblem from weathered stone to radiant gold,
 *       sweeps fog away in a double-ring wave, and animates a sleek unlock banner.</li>
 * </ol>
 */
public final class UnlockCinematicController {
    public enum Phase {
        IDLE,
        WORLD_SEQUENCE,
        MAP_SEQUENCE
    }

    public static float beamStartSec() { return CinematicThemeConfig.get().beamStartSeconds; }
    public static final float RING_START_SEC = 2.65F;
    public static final float WORLD_DURATION_SEC = 4.75F;
    public static final float MAP_DURATION_SEC = 3.80F;

    private static volatile Phase phase = Phase.IDLE;
    private static RegionGridIndex.CompiledRegion activeRegion;
    private static long phaseStartNanos;

    // World phase tower anchor & camera snapshot
    private static Vec3 worldAnchor = Vec3.ZERO;
    private static Vec3 startCamPos = Vec3.ZERO;
    private static float startYaw;
    private static float startPitch;
    private static double orbitBaseAngle;
    private static boolean beamSoundPlayed;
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

    /**
     * Starts the unlock cinematic anchored directly at the tower coordinate
     * ({@code customAnchor}, else {@code region.effectiveAnchor()} if nearby, else player block pos).
     */
    public static void start(RegionGridIndex.CompiledRegion region, BlockPos customAnchor) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (region == null || player == null || mc.level == null) {
            return;
        }

        activeRegion = region;
        beamSoundPlayed = false;
        ringSoundPlayed = false;
        mapSoundPlayed = false;
        mapFramed = false;
        particleTickCounter = 0;

        BlockPos chosenAnchor = customAnchor;
        if (chosenAnchor == null) {
            BlockPos regionAnchor = region.effectiveAnchor();
            if (regionAnchor != null && regionAnchor.distSqr(player.blockPosition()) <= 160.0 * 160.0) {
                chosenAnchor = regionAnchor;
            } else {
                chosenAnchor = player.blockPosition();
            }
        }
        worldAnchor = new Vec3(chosenAnchor.getX() + 0.5, chosenAnchor.getY(), chosenAnchor.getZ() + 0.5);

        Camera cam = mc.gameRenderer.getMainCamera();
        Vec3 rawCam = cam.getPosition();
        startYaw = player.getYRot();
        startPitch = player.getXRot();

        // Compute initial azimuth from tower -> player so orbital crane sweeps smoothly without snapping
        double dx = rawCam.x - worldAnchor.x;
        double dz = rawCam.z - worldAnchor.z;
        if (dx * dx + dz * dz < 1.5) {
            double rad = Math.toRadians(startYaw);
            orbitBaseAngle = Math.atan2(-Math.cos(rad), Math.sin(rad));
        } else {
            orbitBaseAngle = Math.atan2(dz, dx);
        }

        // Start cleanly behind & slightly above the player (outside player's hitbox so head/body never clips camera!)
        double backRad = Math.toRadians(startYaw);
        double backX = Math.sin(backRad);
        double backZ = -Math.cos(backRad);
        double sideX = Math.cos(backRad);
        double sideZ = Math.sin(backRad);
        startCamPos = new Vec3(
            rawCam.x + backX * 3.8 + sideX * 1.1,
            rawCam.y + 1.45,
            rawCam.z + backZ * 3.8 + sideZ * 1.1
        );

        phase = Phase.WORLD_SEQUENCE;
        phaseStartNanos = System.nanoTime();
        // Stage 0 ignition sound: resonant crystal charge
        mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.AMETHYST_CLUSTER_BREAK, 0.85F, 0.85F));
        mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.BEACON_AMBIENT, 1.15F, 0.75F));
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
            if (!beamSoundPlayed && t >= CinematicThemeConfig.get().beamStartSeconds) {
                beamSoundPlayed = true;
                mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.BEACON_ACTIVATE, 1.10F, 0.95F));
                mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.END_PORTAL_FRAME_FILL, 0.92F, 0.70F));
            }
            if (!ringSoundPlayed && t >= CinematicThemeConfig.get().ringStartSeconds) {
                ringSoundPlayed = true;
                mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.AMETHYST_BLOCK_CHIME, 1.22F, 1.0F));
                mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.BEACON_POWER_SELECT, 0.92F, 0.90F));
            }
            if (t >= CinematicThemeConfig.get().worldDurationSeconds) {
                transitionToMapPhase(mc);
            }
        } else if (phase == Phase.MAP_SEQUENCE) {
            if (!mapSoundPlayed && t >= 0.40F) {
                mapSoundPlayed = true;
                mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 1.15F, 0.65F));
            }
            if (!MapBackendRegistry.active().isMapScreenOpen() && t > 0.35F) {
                cancel();
                return;
            }
            if (t >= CinematicThemeConfig.get().mapDurationSeconds) {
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
        if (MapBackendRegistry.hasMapBackend()) { MapBackendRegistry.active().openMapScreen(); } else { cancel(); }
    }

    /**
     * Computes the smooth orbital crane camera pose centered on the tower coordinate:
     * frames the tower during ignition, then glides smoothly upward along a gentle 28-degree arc
     * overlooking the illuminated tower, sky-piercing beam, and expanding shockwave.
     *
     * @return {@code double[]{camX, camY, camZ, yaw, pitch}}
     */
    public static double[] computeWorldCameraPose() {
        float t = phaseElapsedSeconds();

        // Phase A (0.00..0.60s): gentle focus turn toward the tower
        float focusEase = easeInOutCubic(Mth.clamp(t / 0.60F, 0.0F, 1.0F));

        // Phase B (0.45..3.15s): graceful orbital crane ascent around the tower
        float climbT = Mth.clamp((t - 0.45F) / 2.70F, 0.0F, 1.0F);
        float climbEase = easeInOutCubic(climbT);

        // Phase C (3.15..4.75s): subtle high-altitude floating drift while shockwave sweeps out
        float driftT = Mth.clamp((t - 3.15F) / 1.60F, 0.0F, 1.0F);
        float driftEase = easeOutCubic(driftT);

        double orbitAngle = orbitBaseAngle + Math.toRadians(CinematicThemeConfig.get().cameraOrbitDegrees) * climbEase + Math.toRadians(8.0) * driftEase;
        double desiredRadius = Mth.lerp(climbEase, 5.5, CinematicThemeConfig.get().cameraPullbackRadius) + driftEase * 3.5;
        double desiredHeight = Mth.lerp(climbEase, 2.2, CinematicThemeConfig.get().cameraPeakHeight) + driftEase * 7.0;

        double craneX = worldAnchor.x + Math.cos(orbitAngle) * desiredRadius;
        double craneZ = worldAnchor.z + Math.sin(orbitAngle) * desiredRadius;
        double craneY = worldAnchor.y + desiredHeight;

        double cx = Mth.lerp(climbEase, startCamPos.x, craneX);
        double cy = Mth.lerp(climbEase, startCamPos.y, craneY);
        double cz = Mth.lerp(climbEase, startCamPos.z, craneZ);

        // Look target climbs gently up the illuminated tower shaft, then tilts down to watch shockwave
        double lookYOffset = Mth.lerp(climbEase, 2.2, 4.5) - driftEase * 2.5;
        double dx = worldAnchor.x - cx;
        double dy = (worldAnchor.y + lookYOffset) - cy;
        double dz = worldAnchor.z - cz;
        double horiz = Math.max(0.001, Math.hypot(dx, dz));
        float desiredYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float desiredPitch = (float) (-Math.toDegrees(Math.atan2(dy, horiz)));

        float blendOrient = Math.max(focusEase, climbEase);
        float yaw = lerpAngle(startYaw, desiredYaw, blendOrient);
        float pitch = Mth.lerp(blendOrient, startPitch, Mth.clamp(desiredPitch, -82.0F, 76.0F));
        return new double[] {cx, cy, cz, yaw, pitch};
    }

    /** Dynamic cinematic FOV multiplier for breathing depth feel (100% shader & Sodium compatible). */
    public static double computeFovMultiplier() {
        if (!isWorldPhaseActive()) {
            return 1.0;
        }
        float t = phaseElapsedSeconds();
        float beamStart = CinematicThemeConfig.get().beamStartSeconds;
        float ringStart = CinematicThemeConfig.get().ringStartSeconds;
        float worldDur = CinematicThemeConfig.get().worldDurationSeconds;
        if (t < beamStart) {
            float p = easeInOutCubic(Mth.clamp(t / Math.max(0.1F, beamStart), 0.0F, 1.0F));
            return Mth.lerp(p, 1.0, 0.94);
        }
        if (t < ringStart) {
            float p = easeInOutCubic(Mth.clamp((t - beamStart) / Math.max(0.2F, ringStart - beamStart), 0.0F, 1.0F));
            return Mth.lerp(p, 0.94, 1.12);
        }
        float p = easeOutCubic(Mth.clamp((t - ringStart) / Math.max(0.2F, worldDur - ringStart), 0.0F, 1.0F));
        return Mth.lerp(p, 1.12, 1.17);
    }

    /** Smooth 0..1 intensity for cinema letterbox bars & soft peripheral vignette during world phase. */
    public static float letterboxIntensity() {
        if (!isWorldPhaseActive()) {
            return 0.0F;
        }
        float t = phaseElapsedSeconds();
        float dur = CinematicThemeConfig.get().worldDurationSeconds;
        float fadeIn = easeOutCubic(Mth.clamp(t / 0.45F, 0.0F, 1.0F));
        float fadeOut = easeOutCubic(Mth.clamp((dur - t) / 0.35F, 0.0F, 1.0F));
        return fadeIn * fadeOut;
    }

    /** 0..1 ignition charge progress around the tower base before the beam fires. */
    public static float ignitionProgress() {
        return Mth.clamp(phaseElapsedSeconds() / CinematicThemeConfig.get().beamStartSeconds, 0.0F, 1.0F);
    }

    /** Returns beam height in blocks launched from the tower coordinate (0 -> 140). */
    public static float beamHeight() {
        float t = phaseElapsedSeconds();
        if (t < CinematicThemeConfig.get().beamStartSeconds) {
            return 0.0F;
        }
        float grow = Mth.clamp((t - CinematicThemeConfig.get().beamStartSeconds) / 1.15F, 0.0F, 1.0F);
        return easeOutCubic(grow) * CinematicThemeConfig.get().beamMaxHeight;
    }

    /** Returns primary expanding shockwave ring radius in blocks (0 before burst, up to 175 blocks). */
    public static float shockwaveRadius() {
        float t = phaseElapsedSeconds();
        if (t < CinematicThemeConfig.get().ringStartSeconds) {
            return 0.0F;
        }
        float p = Mth.clamp((t - RING_START_SEC) / (Math.max(0.2F, CinematicThemeConfig.get().worldDurationSeconds - CinematicThemeConfig.get().ringStartSeconds)), 0.0F, 1.0F);
        return 1.2F + easeOutQuart(p) * CinematicThemeConfig.get().shockwaveMaxRadius;
    }

    /** Returns 0..1 normalized progress of the expanding ground shockwave ring. */
    public static float shockwaveProgress() {
        float t = phaseElapsedSeconds();
        if (t < CinematicThemeConfig.get().ringStartSeconds) {
            return 0.0F;
        }
        return Mth.clamp((t - RING_START_SEC) / (Math.max(0.2F, CinematicThemeConfig.get().worldDurationSeconds - CinematicThemeConfig.get().ringStartSeconds)), 0.0F, 1.0F);
    }

    /** Returns secondary harmonic echo ring radius (0.28s behind primary wave). */
    public static float echoRingRadius() {
        float t = phaseElapsedSeconds();
        float start = CinematicThemeConfig.get().ringStartSeconds + 0.28F;
        if (t < start) {
            return 0.0F;
        }
        float p = Mth.clamp((t - start) / (Math.max(0.2F, CinematicThemeConfig.get().worldDurationSeconds - start)), 0.0F, 1.0F);
        return 0.8F + easeOutQuart(p) * 135.0F;
    }

    /**
     * Called once on the first frame after {@link MapScreen} opens in {@link Phase#MAP_SEQUENCE}
     * to compute the target {@code (centerU, centerV, zoom)} framing the unlocked region cleanly.
     */
    public static double[] consumeInitialMapFraming(int screenWidth, int screenHeight) {
        if (phase != Phase.MAP_SEQUENCE || activeRegion == null || mapFramed) {
            return null;
        }
        mapFramed = true;

        double cx = activeRegion.centerBlockX();
        double cz = activeRegion.centerBlockZ();
        double anchorY = activeRegion.effectiveAnchor().getY();
        double centerU = MapBackendRegistry.active().projectU(cx, cz);
        double centerV = MapBackendRegistry.active().projectV(cx, anchorY, cz);

        // Frame the unlocked region cleanly with ~26% breathing room (~68% viewport fill),
        // accounting for Diorama's oblique ~50° vertical pitch compression.
        double spanU = Math.max(256.0, activeRegion.spanBlocksX() * 1.48);
        double spanV = Math.max(256.0, activeRegion.spanBlocksZ() * 0.78 * 1.48);
        double zoomX = Math.max(120, screenWidth) / spanU;
        double zoomY = Math.max(120, screenHeight) / spanV;
        double zoom = Mth.clamp(Math.min(zoomX, zoomY), 0.05, 1.0);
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
        DustParticleOptions themedDust = new DustParticleOptions(new Vector3f(r, g, b), 1.75F);
        DustParticleOptions goldDust = new DustParticleOptions(new Vector3f(1.0F, 0.92F, 0.62F), 1.45F);

        if (t < CinematicThemeConfig.get().beamStartSeconds) {
            // Inward-spiraling ignition motes converging onto the tower coordinate
            float p = t / CinematicThemeConfig.get().beamStartSeconds;
            double radius = Mth.lerp(p, 5.2, 0.9);
            for (int i = 0; i < 6; i++) {
                double ang = (particleTickCounter * 0.45) + (i * Math.PI / 3.0);
                double px = worldAnchor.x + Math.cos(ang) * radius;
                double pz = worldAnchor.z + Math.sin(ang) * radius;
                double py = worldAnchor.y + 0.35 + (i % 3) * 0.35;
                level.addParticle(i % 2 == 0 ? themedDust : goldDust, px, py, pz, -Math.cos(ang) * 0.14, 0.08, -Math.sin(ang) * 0.14);
            }
            return;
        }

        // Spiraling upward light motes around the tower pillar
        for (int i = 0; i < 5; i++) {
            double ang = (particleTickCounter * 0.40) + (i * Math.PI * 0.4);
            double rad = 0.85 + (i % 2) * 0.55;
            double px = worldAnchor.x + Math.cos(ang) * rad;
            double pz = worldAnchor.z + Math.sin(ang) * rad;
            double py = worldAnchor.y + 0.5 + ((particleTickCounter * 0.9 + i * 2.2) % 28.0);
            level.addParticle(ParticleTypes.END_ROD, px, py, pz, 0.0, 0.24, 0.0);
            if (i < 3) {
                level.addParticle(i == 0 ? goldDust : themedDust, px, py, pz, 0.0, 0.16, 0.0);
            }
        }

        // Expanding shockwave ring burst + rising starlit particle crown
        float ringR = shockwaveRadius();
        if (ringR > 1.0F && ringR < 110.0F) {
            int count = Math.min(44, 18 + (int) (ringR * 0.55F));
            for (int i = 0; i < count; i++) {
                double ang = (Math.PI * 2.0 * i) / count + particleTickCounter * 0.05;
                double px = worldAnchor.x + Math.cos(ang) * ringR;
                double pz = worldAnchor.z + Math.sin(ang) * ringR;
                double py = worldAnchor.y + 0.45 + Math.sin(ang * 3.0 + t * 5.0) * 0.35;
                level.addParticle(i % 3 == 0 ? ParticleTypes.END_ROD : (i % 2 == 0 ? themedDust : goldDust), px, py, pz, 0.0, 0.10, 0.0);
            }
        }
    }

    public static float easeOutCubic(float t) {
        float inv = 1.0F - Mth.clamp(t, 0.0F, 1.0F);
        return 1.0F - inv * inv * inv;
    }

    public static float easeInOutCubic(float t) {
        t = Mth.clamp(t, 0.0F, 1.0F);
        return t < 0.5F ? 4.0F * t * t * t : 1.0F - (float) Math.pow(-2.0 * t + 2.0, 3.0) / 2.0F;
    }

    public static float easeOutQuart(float t) {
        float inv = 1.0F - Mth.clamp(t, 0.0F, 1.0F);
        return 1.0F - inv * inv * inv * inv;
    }

    private static float lerpAngle(float from, float to, float t) {
        float diff = Mth.wrapDegrees(to - from);
        return from + diff * t;
    }
}
