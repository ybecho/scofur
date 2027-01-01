package dev.wayfareratlas.codex.client;

import dev.wayfareratlas.WayfarerAtlasClientMod;
import dev.wayfareratlas.codex.WayfarerCodexItem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;

/**
 * Client-side animation state machine for the handheld Wayfarer Holo-Pad.
 *
 * <p>Coordinates four distinct transitions cleanly:
 * <ol>
 *   <li><b>Switch-In (Hotbar Equip)</b>: crisp 260ms wrist-flick raise when switching to the Holo-Pad.</li>
 *   <li><b>Switch-Out (Hotbar Holster)</b>: immediate state cleanup + fold-down tilt when switching away,
 *       guaranteeing zero leftover transform on any other item (sword, pickaxe, block, etc.).</li>
 *   <li><b>Open (Unfold)</b>: 240ms lift-to-center holographic projection synced with {@link CodexScreen}.</li>
 *   <li><b>Retract (Close)</b>: 180ms smooth collapse back to relaxed handheld pose when closing {@link CodexScreen}.</li>
 * </ol>
 */
public final class HoloPadAnimState {
    public static final long OPEN_DURATION_NS = 240_000_000L;
    public static final long CLOSE_DURATION_NS = 180_000_000L;
    public static final long EQUIP_IN_DURATION_NS = 260_000_000L;

    private static boolean screenOpenTarget = false;
    private static long screenTransitionStartNs = 0L;
    private static float screenTransitionFrom = 0.0f;

    private static int lastHotbarSlot = -1;
    private static boolean wasHoldingMain = false;
    private static boolean wasHoldingOff = false;
    private static long equipMainStartNs = 0L;
    private static long equipOffStartNs = 0L;

    private HoloPadAnimState() {}

    public static boolean isHoloPadItem(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        return stack.getItem() instanceof WayfarerCodexItem || WayfarerAtlasClientMod.isCodexTriggerBook(stack);
    }

    /** Called by CodexScreen when it opens. */
    public static void onScreenOpened() {
        screenTransitionFrom = currentOpenProgress();
        screenOpenTarget = true;
        screenTransitionStartNs = System.nanoTime();
    }

    /** Called by CodexScreen when it starts its retract animation. */
    public static void onScreenClosing() {
        screenTransitionFrom = currentOpenProgress();
        screenOpenTarget = false;
        screenTransitionStartNs = System.nanoTime();
    }

    /** Called by CodexScreen on final removal/close. */
    public static void onScreenClosed() {
        screenOpenTarget = false;
        screenTransitionFrom = 0.0f;
        screenTransitionStartNs = 0L;
    }

    /**
     * Polled during first-person hand rendering to track hotbar slot switches cleanly.
     * Detects switch-in (starts raise spring) and switch-out (resets open state immediately).
     */
    public static void syncHeldState(Minecraft mc) {
        if (mc == null || mc.player == null) {
            lastHotbarSlot = -1;
            wasHoldingMain = false;
            wasHoldingOff = false;
            return;
        }
        LocalPlayer p = mc.player;
        int slot = p.getInventory().selected;
        boolean holdingMain = isHoloPadItem(p.getMainHandItem());
        boolean holdingOff = isHoloPadItem(p.getOffhandItem());
        long now = System.nanoTime();

        if (holdingMain && (!wasHoldingMain || slot != lastHotbarSlot)) {
            equipMainStartNs = now;
            if (!(mc.screen instanceof CodexScreen)) {
                mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.AMETHYST_BLOCK_CHIME, 1.55f, 0.22f));
            }
        }
        if (holdingOff && !wasHoldingOff) {
            equipOffStartNs = now;
        }

        // If player switched completely away from Holo-Pad while screen is not open, snap open progress to 0
        if (!holdingMain && !holdingOff && !(mc.screen instanceof CodexScreen)) {
            screenOpenTarget = false;
            screenTransitionFrom = 0.0f;
            screenTransitionStartNs = 0L;
        }

        lastHotbarSlot = slot;
        wasHoldingMain = holdingMain;
        wasHoldingOff = holdingOff;
    }

    /** Smooth eased progress [0..1] for screen open/retract projection. */
    public static float currentOpenProgress() {
        if (screenTransitionStartNs == 0L) {
            return screenOpenTarget ? 1.0f : 0.0f;
        }
        long dur = screenOpenTarget ? OPEN_DURATION_NS : CLOSE_DURATION_NS;
        float t = Math.max(0.0f, Math.min(1.0f, (System.nanoTime() - screenTransitionStartNs) / (float) dur));
        float eased = screenOpenTarget ? easeOutCubic(t) : easeInOutQuad(t);
        float target = screenOpenTarget ? 1.0f : 0.0f;
        return screenTransitionFrom + (target - screenTransitionFrom) * eased;
    }

    /** Smooth eased progress [0..1] for hotbar switch-in equip spring (1.0 = fully settled). */
    public static float equipInEase(InteractionHand hand) {
        long start = hand == InteractionHand.MAIN_HAND ? equipMainStartNs : equipOffStartNs;
        if (start == 0L) return 1.0f;
        float t = Math.max(0.0f, Math.min(1.0f, (System.nanoTime() - start) / (float) EQUIP_IN_DURATION_NS));
        return easeOutCubic(t);
    }

    public static float easeOutCubic(float t) {
        float inv = 1.0f - t;
        return 1.0f - inv * inv * inv;
    }

    public static float easeInOutQuad(float t) {
        return t < 0.5f ? 2.0f * t * t : 1.0f - (-2.0f * t + 2.0f) * (-2.0f * t + 2.0f) / 2.0f;
    }
}
