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
    public static final float RING_START_SEC = 4.95F;
    public static final float WORLD_DURATION_SEC = 6.00F;
    public static final float MAP_DURATION_SEC = 3.80F;
    public static final float PULLBACK_END_SEC = 1.45F;
    public static final float ORBIT_END_SEC = 5.35F;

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
    /** Tracks distant unlocked tower IDs that already pulsed/chimed during this 360-degree sweep. */
    private static final java.util.Map<String, Long> RESONATED_TOWERS = new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile float oscilloscopeBoost = 0.0F;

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
        RESONATED_TOWERS.clear();
        oscilloscopeBoost = 0.0F;

        BlockPos chosenAnchor = customAnchor;
        if (chosenAnchor == null) {
            BlockPos regionAnchor = region.effectiveCinematicAnchor();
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
        RESONATED_TOWERS.clear();
        oscilloscopeBoost = 0.0F;
    }

    /** Records a distant tower resonance flash + crystalline chime (once per tower per 360-degree sweep). */
    public static float queryOrTriggerTowerResonance(String regionId, boolean alignedNow) {
        long now = System.nanoTime();
        Long prev = RESONATED_TOWERS.get(regionId);
        if (prev == null && alignedNow) {
            RESONATED_TOWERS.put(regionId, now);
            oscilloscopeBoost = 1.0F;
            Minecraft mc = Minecraft.getInstance();
            if (mc != null) {
                mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.AMETHYST_BLOCK_CHIME, 1.32F, 0.72F));
            }
            prev = now;
        }
        if (prev == null) {
            return 0.0F;
        }
        float elapsed = (now - prev) / 1_000_000_000.0F;
        if (elapsed >= 1.05F) {
            return 0.0F;
        }
        // Quick attack (0..0.14s) then smooth decay (0.14..1.05s)
        if (elapsed < 0.14F) {
            return easeOutCubic(elapsed / 0.14F);
        }
        return 1.0F - easeOutCubic((elapsed - 0.14F) / 0.91F);
    }

    public static float oscilloscopeBoost() {
        oscilloscopeBoost = Math.max(0.0F, oscilloscopeBoost - 0.018F);
        return oscilloscopeBoost;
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
     * Computes the smooth 360-degree tower-axis bird's-eye camera pose:
     * <ol>
     *   <li><b>Pullback (0.00..1.45s)</b>: smoothly pulls back from player view onto the high
     *       bird's-eye orbit circle with focus locked onto the tower's vertical center axis,
     *       framing the entire tower in the lower-center with sky occupying &le; 2/3 of the screen.</li>
     *   <li><b>360° Bird's-Eye Orbit (1.45..5.35s)</b>: smoothly rotates a full 360° around the
     *       tower's vertical center axis while the sky-piercing beam rises and distant unlocked
     *       towers resonate as the camera faces them.</li>
     *   <li><b>Settle &amp; Map Transition (5.35..6.00s)</b>: gentle elevation drift before crossfading
     *       into the fullscreen map cloud-retreat sequence.</li>
     * </ol>
     *
     * @return {@code double[]{camX, camY, camZ, yaw, pitch}}
     */
    public static double[] computeWorldCameraPose() {
        float t = phaseElapsedSeconds();
        CinematicThemeConfig theme = CinematicThemeConfig.get();

        // Phase A (0.00..1.45s): smooth pullback from player view to tower-axis bird's-eye orbit
        float pullT = Mth.clamp(t / PULLBACK_END_SEC, 0.0F, 1.0F);
        float pullEase = easeInOutCubic(pullT);

        // Phase B (1.45..5.35s): full 360-degree bird's-eye orbit around the tower's vertical axis
        float orbitDur = Math.max(1.2F, ORBIT_END_SEC - PULLBACK_END_SEC);
        float orbitT = Mth.clamp((t - PULLBACK_END_SEC) / orbitDur, 0.0F, 1.0F);
        float orbitEase = easeInOutSine(orbitT);

        // Phase C (5.35..end): subtle final rise before opening the map
        float settleT = Mth.clamp((t - ORBIT_END_SEC) / Math.max(0.25F, theme.worldDurationSeconds - ORBIT_END_SEC), 0.0F, 1.0F);
        float settleEase = easeOutCubic(settleT);

        double orbitRad = Math.toRadians(360.0) * orbitEase;
        double orbitAngle = orbitBaseAngle + orbitRad;

        double targetRadius = Math.max(20.0, theme.cameraPullbackRadius);
        double targetHeight = Math.max(18.0, theme.cameraPeakHeight);
        double radius = targetRadius + settleEase * 2.5;
        double height = targetHeight + settleEase * 3.5;

        double orbitX = worldAnchor.x + Math.cos(orbitAngle) * radius;
        double orbitZ = worldAnchor.z + Math.sin(orbitAngle) * radius;
        double orbitY = worldAnchor.y + height;

        double cx = Mth.lerp(pullEase, startCamPos.x, orbitX);
        double cy = Mth.lerp(pullEase, startCamPos.y, orbitY);
        double cz = Mth.lerp(pullEase, startCamPos.z, orbitZ);

        // Focus strictly on the tower's vertical center axis so:
        // - entire tower sits dead-center in the lower half of the screen
        // - camera pitches gently downward (~11-13 deg), keeping sky strictly <= 2/3 of viewport!
        double axisFocusY = worldAnchor.y + Math.max(11.0, targetHeight * 0.72);
        double dx = worldAnchor.x - cx;
        double dy = axisFocusY - cy;
        double dz = worldAnchor.z - cz;
        double horiz = Math.max(0.001, Math.hypot(dx, dz));
        float desiredYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float desiredPitch = Mth.clamp((float) (-Math.toDegrees(Math.atan2(dy, horiz))), 6.0F, 24.0F);

        float orientBlend = easeOutCubic(Mth.clamp(t / 0.85F, 0.0F, 1.0F));
        float yaw = lerpAngle(startYaw, desiredYaw, orientBlend);
        float pitch = Mth.lerp(orientBlend, startPitch, desiredPitch);
        return new double[] {cx, cy, cz, yaw, pitch};
    }

    public static float easeInOutSine(float t) {
        return (float) (-(Math.cos(Math.PI * t) - 1.0) * 0.5);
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
        double anchorY = activeRegion.effectiveCinematicAnchor().getY();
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
