package dev.wayfareratlas.cinematic;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.wayfareratlas.api.MapBackendRegistry;
import dev.wayfareratlas.config.CinematicThemeConfig;
import dev.wayfareratlas.pins.ExternalIconLoader;
import dev.wayfareratlas.config.WayfarerClientConfig;
import dev.wayfareratlas.region.ExploredChunkStore;
import dev.wayfareratlas.api.MapPinProvider;
import dev.wayfareratlas.legend.MapLayerConfig;
import dev.wayfareratlas.region.RegionDefinition;
import dev.wayfareratlas.region.RegionGridIndex;
import dev.wayfareratlas.region.RegionRegistry;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import org.joml.Matrix4f;

/**
 * Layer-aware map overlay renderer for Diorama's fullscreen {@code MapScreen}:
 * <ol>
 *   <li>Renders mod layers strictly according to {@link MapLayerConfig} Z-strata
 *       (below markers, between radar &amp; waypoints, or on top of waypoints).</li>
 *   <li>Draws high-craft 64x64 metallic RPG medallion icons (unlocked radiant &amp; locked stone)
 *       with smooth hover scale, soft selection halo, and sleek RPG tooltip card.</li>
 *   <li>Renders the soft feathered frontier mist mask along locked boundaries.</li>
 *   <li>Renders the Genshin-style map reveal crossfade, double-ring fog wave, icon ignition
 *       starburst, and animated top banner during {@link UnlockCinematicController.Phase#MAP_SEQUENCE}.</li>
 * </ol>
 */
public final class MapRevealOverlayRenderer {
    private static final int SWEEP_SEGMENTS = 64;
    private static final double FRONTIER_REF_Y = 68.0;
    private static final String MOD_ID = "wayfarer_atlas";

    public static final ResourceLocation TEX_TOWER_UNLOCKED = new ResourceLocation(MOD_ID, "textures/gui/icons/tower_unlocked.png");
    public static final ResourceLocation TEX_TOWER_LOCKED = new ResourceLocation(MOD_ID, "textures/gui/icons/tower_locked.png");
    public static final ResourceLocation TEX_STATUE_UNLOCKED = new ResourceLocation(MOD_ID, "textures/gui/icons/statue_unlocked.png");
    public static final ResourceLocation TEX_STATUE_LOCKED = new ResourceLocation(MOD_ID, "textures/gui/icons/statue_locked.png");
    public static final ResourceLocation TEX_OBELISK_UNLOCKED = new ResourceLocation(MOD_ID, "textures/gui/icons/obelisk_unlocked.png");
    public static final ResourceLocation TEX_OBELISK_LOCKED = new ResourceLocation(MOD_ID, "textures/gui/icons/obelisk_locked.png");
    public static final ResourceLocation TEX_STAR_UNLOCKED = new ResourceLocation(MOD_ID, "textures/gui/icons/star_unlocked.png");
    public static final ResourceLocation TEX_STAR_LOCKED = new ResourceLocation(MOD_ID, "textures/gui/icons/star_locked.png");
    public static final ResourceLocation TEX_LORE_BOOK = new ResourceLocation(MOD_ID, "textures/gui/icons/lore_book.png");
    public static final ResourceLocation TEX_HOLOTEXT = new ResourceLocation(MOD_ID, "textures/gui/icons/holotext.png");
    public static final ResourceLocation TEX_COLLECTIBLE = new ResourceLocation(MOD_ID, "textures/gui/icons/collectible.png");

    private static RegionGridIndex.CompiledRegion hoveredRegion;
    private static boolean hoveredRegionUnlocked;
    private static MapPinProvider.MapPin hoveredCustomPin;
    private static boolean hoveredNavMarker;

    /** Active per-region radial fog-retreat animations keyed by region ID. */
    private static final java.util.Map<String, ActiveFogReveal> ACTIVE_REVEALS = new java.util.concurrent.ConcurrentHashMap<>();

    private static final class ActiveFogReveal {
        final String dimension;
        final String regionId;
        final double originX;
        final double originZ;
        final double maxRadius;
        final float holdSec;
        final float sweepSec;
        final float dissolveSec;
        volatile long firstMapFrameNanos;

        ActiveFogReveal(
            String dimension,
            String regionId,
            double originX,
            double originZ,
            double maxRadius,
            float holdSec,
            float sweepSec,
            float dissolveSec
        ) {
            this.dimension = dimension;
            this.regionId = regionId;
            this.originX = originX;
            this.originZ = originZ;
            this.maxRadius = maxRadius;
            this.holdSec = holdSec;
            this.sweepSec = sweepSec;
            this.dissolveSec = dissolveSec;
        }
    }

    private MapRevealOverlayRenderer() {}

    public static void beginFrame() {
        hoveredRegion = null;
        hoveredRegionUnlocked = false;
        hoveredCustomPin = null;
        hoveredNavMarker = false;
    }

    public static boolean hasHoveredPin() {
        return hoveredNavMarker || hoveredRegion != null || hoveredCustomPin != null;
    }

    public static boolean isHoveringNavMarker() {
        return hoveredNavMarker;
    }

    public static boolean hasActiveReveal() {
        return !ACTIVE_REVEALS.isEmpty();
    }

    /**
     * Map-mod-agnostic query returning {@code 0.0..1.0} (0 = full cloud cover, 1 = fully clear)
     * at world coordinates {@code (wx, wz)} during active regional cloud-retreat animations.
     * Used by {@code MapViewportMixin} to drive Diorama's real procedural cloud shader natively.
     */
    public static float sampleCloudClearFactor(String dimension, double wx, double wz) {
        if (ACTIVE_REVEALS.isEmpty() || dimension == null) {
            return 1.0F;
        }
        RegionGridIndex index = RegionRegistry.indexFor(dimension);
        if (index.isEmpty()) {
            return 1.0F;
        }
        long now = System.nanoTime();
        float minClear = 1.0F;
        for (ActiveFogReveal rev : ACTIVE_REVEALS.values()) {
            if (!dimension.equals(rev.dimension)) {
                continue;
            }
            if (rev.firstMapFrameNanos == 0L) {
                rev.firstMapFrameNanos = now;
            }
            float tSec = (now - rev.firstMapFrameNanos) / 1_000_000_000.0F;
            if (tSec >= rev.holdSec + rev.sweepSec) {
                continue;
            }
            RegionGridIndex.CompiledRegion region = index.get(rev.regionId);
            if (region == null) {
                continue;
            }
            if (wx < region.minBlockX() - 40.0 || wx > region.maxBlockX() + 40.0
                || wz < region.minBlockZ() - 40.0 || wz > region.maxBlockZ() + 40.0) {
                continue;
            }
            if (!index.containsBlockExact(region, wx, wz)) {
                continue;
            }
            float sweepT = Mth.clamp((tSec - rev.holdSec) / Math.max(0.1F, rev.sweepSec), 0.0F, 1.0F);
            float eased = UnlockCinematicController.easeOutCubic(sweepT);
            double waveR = eased * (rev.maxRadius + 32.0);
            double feather = Math.max(96.0, rev.maxRadius * 0.16);
            boolean holdFull = tSec < rev.holdSec;
            float cloudFactor = fogRevealAlpha(wx, wz, rev.originX, rev.originZ, waveR, feather, holdFull) / 0.96F;
            minClear = Math.min(minClear, Mth.clamp(1.0F - cloudFactor, 0.0F, 1.0F));
        }
        return minClear;
    }

    public static BlockPos hoveredPinPos() {
        if (hoveredNavMarker && dev.wayfareratlas.WayfarerAtlasClientMod.isNavActive()) {
            return new BlockPos(
                dev.wayfareratlas.WayfarerAtlasClientMod.getNavX(),
                dev.wayfareratlas.WayfarerAtlasClientMod.getNavY(),
                dev.wayfareratlas.WayfarerAtlasClientMod.getNavZ()
            );
        }
        if (hoveredRegion != null) {
            return hoveredRegion.effectiveAnchor();
        }
        if (hoveredCustomPin != null) {
            return new BlockPos(hoveredCustomPin.x(), hoveredCustomPin.y(), hoveredCustomPin.z());
        }
        return null;
    }

    /**
     * Triggers a radial fog-retreat wave emanating from {@code origin} (tower anchor) outward
     * until it reaches the exact outer polygon boundary of {@code region}.
     */
    public static void triggerFogReveal(RegionGridIndex.CompiledRegion region, BlockPos origin, boolean syncedWithCinematic) {
        if (region == null) {
            return;
        }
        BlockPos anchor = origin != null ? origin : region.effectiveAnchor();
        double ox = anchor.getX() + 0.5;
        double oz = anchor.getZ() + 0.5;
        double maxR = 256.0;
        for (RegionDefinition.ShapeSpec shape : region.definition().shapes) {
            if (shape.outer() != null) {
                for (double[] pt : shape.outer()) {
                    if (pt != null && pt.length >= 2) {
                        maxR = Math.max(maxR, Math.hypot(pt[0] - ox, pt[1] - oz));
                    }
                }
            }
        }
        maxR += 64.0;
        // Timer lazy-starts on the first frame the map actually renders this region,
        // so neither silent unlock nor cinematic transitions ever miss the reveal wave!
        ACTIVE_REVEALS.put(
            region.definition().id,
            new ActiveFogReveal(
                region.definition().dimension,
                region.definition().id,
                ox, oz, maxR,
                0.35F, 1.95F, 0.75F
            )
        );
    }

    public static ResourceLocation textureForKind(String kind, boolean unlocked) {
        ResourceLocation ext = ExternalIconLoader.get(kind);
        if (ext != null) return ext;
        if (kind == null) {
            return unlocked ? TEX_TOWER_UNLOCKED : TEX_TOWER_LOCKED;
        }
        return switch (kind) {
            case "lore_book" -> TEX_LORE_BOOK;
            case "holotext" -> TEX_HOLOTEXT;
            case "collectible" -> TEX_COLLECTIBLE;
            case "statue" -> unlocked ? TEX_STATUE_UNLOCKED : TEX_STATUE_LOCKED;
            case "obelisk" -> unlocked ? TEX_OBELISK_UNLOCKED : TEX_OBELISK_LOCKED;
            case "star" -> unlocked ? TEX_STAR_UNLOCKED : TEX_STAR_LOCKED;
            default -> unlocked ? TEX_TOWER_UNLOCKED : TEX_TOWER_LOCKED;
        };
    }

    public static ResourceLocation textureFor(RegionDefinition.IconType icon, boolean unlocked) {
        if (icon == null) {
            return unlocked ? TEX_TOWER_UNLOCKED : TEX_TOWER_LOCKED;
        }
        return switch (icon) {
            case TOWER -> unlocked ? TEX_TOWER_UNLOCKED : TEX_TOWER_LOCKED;
            case STATUE -> unlocked ? TEX_STATUE_UNLOCKED : TEX_STATUE_LOCKED;
            case OBELISK -> unlocked ? TEX_OBELISK_UNLOCKED : TEX_OBELISK_LOCKED;
            case STAR -> unlocked ? TEX_STAR_UNLOCKED : TEX_STAR_LOCKED;
        };
    }

    /**
     * Renders all visible mod layers assigned to {@code stratum} in ascending Z-order.
     */
    public static void renderStratum(
        GuiGraphics graphics,
        MapLayerConfig.RenderStratum stratum,
        String dimension,
        double centerU,
        double centerV,
        double zoom,
        int screenWidth,
        int screenHeight,
        int mouseX,
        int mouseY
    ) {
        if (!WayfarerClientConfig.get().regionSystemEnabled || dimension == null) {
            return;
        }
        MapLayerConfig layerCfg = MapLayerConfig.get();
        List<MapLayerConfig.LayerEntry> entries = layerCfg.atlasLayersForStratum(stratum);
        if (entries.isEmpty()) {
            return;
        }

        RegionGridIndex index = RegionRegistry.indexFor(dimension);
        ExploredChunkStore store = ExploredChunkStore.active();
        boolean mapCinematic = UnlockCinematicController.isMapPhaseActive();
        RegionGridIndex.CompiledRegion revealing = mapCinematic ? UnlockCinematicController.activeRegion() : null;
        float t = mapCinematic ? UnlockCinematicController.phaseElapsedSeconds() : 0.0F;

        // Always render active polygon-clipped radial fog retreats in UNDER_MARKERS (independent of layer toggles)
        if (stratum == MapLayerConfig.RenderStratum.UNDER_MARKERS && !index.isEmpty() && !ACTIVE_REVEALS.isEmpty()) {
            renderRadialFogRetreats(
                graphics, index, dimension, centerU, centerV, zoom, screenWidth, screenHeight
            );
        }

        for (MapLayerConfig.LayerEntry entry : entries) {
            if (!layerCfg.isEffectiveVisible(entry)) {
                continue;
            }
            float opacity = Mth.clamp(entry.opacity / 100.0F, 0.05F, 1.0F);
            if (MapLayerConfig.LAYER_BORDER_MASK.equals(entry.id)) {
                if (!index.isEmpty()) {
                    if (store != null && !WayfarerClientConfig.get().devDisableFog) {
                        List<RegionGridIndex.CompiledRegion> unlockedRegions = new ArrayList<>();
                        for (RegionGridIndex.CompiledRegion region : index.regions()) {
                            if (store.isRegionUnlocked(region.definition().id)) {
                                unlockedRegions.add(region);
                            }
                        }
                        if (!unlockedRegions.isEmpty()) {
                            renderSmoothFrontierMask(
                                graphics, index, unlockedRegions, opacity,
                                centerU, centerV, zoom, screenWidth, screenHeight
                            );
                        }
                    }
                    if (WayfarerClientConfig.get().showRegionBorderLines) {
                        renderLogicalBorderLines(
                            graphics, index, centerU, centerV, zoom, screenWidth, screenHeight
                        );
                    }
                    if (WayfarerClientConfig.get().showRegionNameWatermarks && zoom <= 0.42) {
                        renderRegionNameWatermarks(
                            graphics, index, store, centerU, centerV, zoom, screenWidth, screenHeight
                        );
                    }
                }
            } else if (entry.isRegionIconLayer()) {
                if (!index.isEmpty()) {
                    renderIconLayer(
                        graphics, index, store, entry, opacity, revealing, t,
                        centerU, centerV, zoom, screenWidth, screenHeight, mouseX, mouseY
                    );
                }
            } else if (entry.isExtensionPinLayer()) {
                renderExtensionPinLayer(
                    graphics, dimension, entry, opacity,
                    centerU, centerV, zoom, screenWidth, screenHeight, mouseX, mouseY
                );
            }
        }
    }

    /**
     * Renders the active map reveal cinematic wave, crossfade flash, and animated unlock banner.
     */
    public static void renderCinematicOverlay(
        GuiGraphics graphics,
        String dimension,
        double centerU,
        double centerV,
        double zoom,
        int screenWidth,
        int screenHeight
    ) {
        if (!WayfarerClientConfig.get().regionSystemEnabled || !UnlockCinematicController.isMapPhaseActive()) {
            return;
        }
        RegionGridIndex.CompiledRegion revealing = UnlockCinematicController.activeRegion();
        if (revealing == null || dimension == null || !dimension.equals(revealing.definition().dimension)) {
            return;
        }
        float t = UnlockCinematicController.phaseElapsedSeconds();

        // 1. Soft white-gold crossfade entry glow from the world shockwave (0.00s -> 0.38s)
        if (t < 0.38F) {
            float flashAlpha = (1.0F - UnlockCinematicController.easeOutCubic(t / 0.38F)) * 0.58F;
            int a = Math.round(flashAlpha * 255) << 24;
            graphics.fill(0, 0, screenWidth, screenHeight, a | 0xFFF7E2);
        }

        // 2. Local tower ignition starburst only (the radial fog wave & boundary glow are
        //    strictly clipped inside the region polygon in renderRadialFogRetreats, never full-screen!)
        BlockPos anchor = revealing.effectiveAnchor();
        float ax = toScreenX(MapBackendRegistry.active().projectU(anchor.getX() + 0.5, anchor.getZ() + 0.5), centerU, zoom, screenWidth);
        float ay = toScreenY(MapBackendRegistry.active().projectV(anchor.getX() + 0.5, anchor.getY(), anchor.getZ() + 0.5), centerV, zoom, screenHeight);
        if (t < 0.75F) {
            float ig = UnlockCinematicController.easeOutCubic(Mth.clamp(t / 0.75F, 0.0F, 1.0F));
            float r = 10.0F + ig * 34.0F;
            float a = (1.0F - t / 0.75F) * 0.80F;
            drawAnnulus(graphics, ax, ay, Math.max(0.0F, r - 6.0F), r, 0xFFE8A3, 0.0F, a);
        }

        // 3. Genshin-style top-center unlock banner with animated gold dividers
        if (t >= 0.55F) {
            drawUnlockBanner(graphics, revealing.definition(), t, screenWidth);
        }
    }

    /**
     * Renders ONLY the active manual navigation target marker on the fullscreen map (zero line
     * from player to target). Right-clicking this marker cancels active navigation.
     */
    public static void renderNavigationMarker(
        GuiGraphics graphics,
        String dimension,
        double centerU,
        double centerV,
        double zoom,
        int screenWidth,
        int screenHeight,
        int mouseX,
        int mouseY
    ) {
        if (!dev.wayfareratlas.WayfarerAtlasClientMod.isNavActive() || dimension == null) {
            return;
        }
        String navDim = dev.wayfareratlas.WayfarerAtlasClientMod.getNavDimension();
        if (navDim != null && !navDim.isBlank() && !navDim.equals(dimension)) {
            return;
        }
        int nx = dev.wayfareratlas.WayfarerAtlasClientMod.getNavX();
        int ny = dev.wayfareratlas.WayfarerAtlasClientMod.getNavY();
        int nz = dev.wayfareratlas.WayfarerAtlasClientMod.getNavZ();
        float sx = toScreenX(MapBackendRegistry.active().projectU(nx + 0.5, nz + 0.5), centerU, zoom, screenWidth);
        float sy = toScreenY(MapBackendRegistry.active().projectV(nx + 0.5, ny, nz + 0.5), centerV, zoom, screenHeight);
        if (sx < -24 || sx > screenWidth + 24 || sy < -24 || sy > screenHeight + 24) {
            return;
        }

        double timeSec = System.nanoTime() * 1.0e-9;
        float pulse = (float) ((timeSec * 0.85) % 1.0);
        int accentRgb = dev.wayfareratlas.config.MapThemeStyle.current().accentRgb & 0xFFFFFF;

        // Expanding soft pulse ring around the marker
        float pulseR = 6.0F + pulse * 14.0F;
        float pulseA = (1.0F - pulse) * 0.65F;
        drawAnnulus(graphics, sx, sy, Math.max(0.0F, pulseR - 2.2F), pulseR, accentRgb, 0.0F, pulseA);

        boolean hov = mouseY > 18 && ((mouseX - sx) * (mouseX - sx) + (mouseY - sy) * (mouseY - sy) <= 13.0F * 13.0F);
        if (hov) {
            hoveredNavMarker = true;
        }

        // Crisp holographic diamond target reticle (single GPU StarBatch drawcall)
        dev.wayfareratlas.codex.client.UiStyle.StarBatch b = new dev.wayfareratlas.codex.client.UiStyle.StarBatch(graphics);
        float outerR = hov ? 9.5F : 8.0F;
        float innerR = hov ? 4.8F : 3.8F;
        int rimCol = hov ? 0xFFFDF2A0 : (0xFF000000 | accentRgb);
        int fillCol = hov ? 0xDD1A4862 : 0xCC0D283E;
        int coreCol = 0xFFF8E078;

        b.quad(sx, sy - outerR, sx + outerR, sy, sx, sy + outerR, sx - outerR, sy, fillCol);
        b.line(sx, sy - outerR, sx + outerR, sy, 1.6F, rimCol);
        b.line(sx + outerR, sy, sx, sy + outerR, 1.6F, rimCol);
        b.line(sx, sy + outerR, sx - outerR, sy, 1.6F, rimCol);
        b.line(sx - outerR, sy, sx, sy - outerR, 1.6F, rimCol);
        b.quad(sx, sy - innerR, sx + innerR, sy, sx, sy + innerR, sx - innerR, sy, coreCol);
        // 4 subtle targeting ticks
        float t0 = outerR + 1.8F, t1 = outerR + 4.4F;
        b.line(sx, sy - t0, sx, sy - t1, 1.2F, rimCol);
        b.line(sx, sy + t0, sx, sy + t1, 1.2F, rimCol);
        b.line(sx - t0, sy, sx - t1, sy, 1.2F, rimCol);
        b.line(sx + t0, sy, sx + t1, sy, 1.2F, rimCol);
        b.flush();
    }

    /**
     * Renders a crisp RPG hover tooltip card for whichever region emblem or extension pin is under the cursor.
     */
    public static void renderHoverTooltip(GuiGraphics graphics, int mouseX, int mouseY, int screenWidth, int screenHeight) {
        if (UnlockCinematicController.isMapPhaseActive() || mouseY <= 18) {
            return;
        }
        if (hoveredNavMarker && dev.wayfareratlas.WayfarerAtlasClientMod.isNavActive()) {
            int accent = dev.wayfareratlas.config.MapThemeStyle.current().accentRgb & 0xFFFFFF;
            drawRpgTooltipCard(
                graphics,
                dev.wayfareratlas.WayfarerAtlasClientMod.getNavLabel(),
                "全息导航目标 · 右键可取消导航或传送",
                "▶ 导航中",
                0xFF7AF2CE,
                0xFF000000 | accent,
                0xE67AF2CE,
                dev.wayfareratlas.WayfarerAtlasClientMod.getNavX(),
                dev.wayfareratlas.WayfarerAtlasClientMod.getNavY(),
                dev.wayfareratlas.WayfarerAtlasClientMod.getNavZ(),
                mouseX, mouseY, screenWidth, screenHeight
            );
            return;
        }
        if (hoveredRegion != null) {
            RegionDefinition def = hoveredRegion.definition();
            BlockPos anchor = hoveredRegion.effectiveAnchor();
            drawRpgTooltipCard(
                graphics,
                def.name,
                def.subtitle,
                hoveredRegionUnlocked ? "已点亮" : "未激活",
                hoveredRegionUnlocked ? 0xFF5CF2C4 : 0xFF9EA6B2,
                hoveredRegionUnlocked ? (0xFF000000 | def.themeColorRgb) : 0xFF7B8390,
                hoveredRegionUnlocked ? 0xE6D8B464 : 0xCC5B6370,
                anchor.getX(), anchor.getY(), anchor.getZ(),
                mouseX, mouseY, screenWidth, screenHeight
            );
            return;
        }
        if (hoveredCustomPin != null) {
            MapPinProvider.MapPin p = hoveredCustomPin;
            drawRpgTooltipCard(
                graphics,
                p.title(),
                p.subtitle(),
                p.statusText(),
                0xFF000000 | p.statusColorRgb(),
                0xFF000000 | p.accentColorRgb(),
                0xE6D8B464,
                p.x(), p.y(), p.z(),
                mouseX, mouseY, screenWidth, screenHeight
            );
        }
    }

    private static void drawRpgTooltipCard(
        GuiGraphics graphics,
        String title,
        String subtitle,
        String statusText,
        int statusColor,
        int accentColor,
        int borderColor,
        int bx, int by, int bz,
        int mouseX, int mouseY, int screenWidth, int screenHeight
    ) {
        Font font = Minecraft.getInstance().font;
        String safeTitle = title == null ? "" : title;
        String safeSub = subtitle == null ? "" : subtitle;
        String safeStatus = statusText == null ? "" : statusText;
        String coords = String.format("坐标  X: %d   Y: %d   Z: %d", bx, by, bz);

        int titleW = font.width(safeTitle) + (safeStatus.isEmpty() ? 0 : 12 + font.width(safeStatus));
        int subW = safeSub.isEmpty() ? 0 : font.width(safeSub);
        int coordW = font.width(coords);
        int boxW = Math.max(132, Math.max(titleW, Math.max(subW, coordW)) + 18);
        int boxH = safeSub.isEmpty() ? 34 : 46;

        int x = mouseX + 14;
        int y = mouseY - boxH / 2;
        if (x + boxW > screenWidth - 6) {
            x = mouseX - boxW - 12;
        }
        y = Mth.clamp(y, 20, screenHeight - boxH - 18);

        graphics.fill(x - 1, y - 1, x + boxW + 1, y + boxH + 1, borderColor);
        graphics.fill(x, y, x + boxW, y + boxH, 0xEB121824);
        graphics.fill(x, y, x + 3, y + boxH, accentColor);

        graphics.drawString(font, safeTitle, x + 8, y + 6, 0xFFFDF6E3, true);
        if (!safeStatus.isEmpty()) {
            graphics.drawString(font, safeStatus, x + boxW - font.width(safeStatus) - 7, y + 6, statusColor, false);
        }

        int curY = y + 18;
        if (!safeSub.isEmpty()) {
            graphics.drawString(font, safeSub, x + 8, curY, accentColor, false);
            curY += 12;
        }
        graphics.drawString(font, coords, x + 8, curY, 0xFFA6B4C8, false);
    }

    private static void renderExtensionPinLayer(
        GuiGraphics graphics,
        String dimension,
        MapLayerConfig.LayerEntry entry,
        float opacity,
        double centerU,
        double centerV,
        double zoom,
        int screenWidth,
        int screenHeight,
        int mouseX,
        int mouseY
    ) {
        List<MapPinProvider> providers = MapPinProvider.Registry.all();
        if (providers.isEmpty()) {
            return;
        }
        float baseSize = 17.0F * (entry.iconScale / 100.0F);
        float hitR = baseSize * 0.55F + 2.0F;
        for (int pIdx = 0; pIdx < providers.size(); pIdx++) {
            List<MapPinProvider.MapPin> pins = providers.get(pIdx).pinsFor(dimension, entry.id);
            if (pins == null || pins.isEmpty()) {
                continue;
            }
            for (int i = 0, n = pins.size(); i < n; i++) {
                MapPinProvider.MapPin pin = pins.get(i);
                float sx = toScreenX(MapBackendRegistry.active().projectU(pin.x() + 0.5, pin.z() + 0.5), centerU, zoom, screenWidth);
                float sy = toScreenY(MapBackendRegistry.active().projectV(pin.x() + 0.5, pin.y(), pin.z() + 0.5), centerV, zoom, screenHeight);
                if (sx < -28 || sx > screenWidth + 28 || sy < -28 || sy > screenHeight + 28) {
                    continue;
                }
                float scale = 1.0F;
                boolean hovered = !UnlockCinematicController.isMapPhaseActive()
                    && mouseY > 18
                    && Math.hypot(mouseX - sx, mouseY - sy) <= hitR;
                if (hovered) {
                    hoveredCustomPin = pin;
                    scale = 1.18F;
                    drawAnnulus(graphics, sx, sy, baseSize * 0.50F, baseSize * 0.72F, pin.accentColorRgb(), 0.65F, 0.0F);
                }
                blitMedallion(graphics, textureForKind(pin.iconKind(), pin.unlocked()), sx, sy, baseSize * scale, opacity);
            }
        }
    }

    /** Fallback rendering all strata + cinematic in one call when individual stratum hooks did not fire. */
    public static void renderAllFallback(
        GuiGraphics graphics,
        String dimension,
        double centerU,
        double centerV,
        double zoom,
        int screenWidth,
        int screenHeight,
        int mouseX,
        int mouseY
    ) {
        renderStratum(graphics, MapLayerConfig.RenderStratum.UNDER_MARKERS, dimension, centerU, centerV, zoom, screenWidth, screenHeight, mouseX, mouseY);
        renderStratum(graphics, MapLayerConfig.RenderStratum.MID_MARKERS, dimension, centerU, centerV, zoom, screenWidth, screenHeight, mouseX, mouseY);
        renderStratum(graphics, MapLayerConfig.RenderStratum.ABOVE_MARKERS, dimension, centerU, centerV, zoom, screenWidth, screenHeight, mouseX, mouseY);
        renderCinematicOverlay(graphics, dimension, centerU, centerV, zoom, screenWidth, screenHeight);
    }

    private static void renderIconLayer(
        GuiGraphics graphics,
        RegionGridIndex index,
        ExploredChunkStore store,
        MapLayerConfig.LayerEntry entry,
        float opacity,
        RegionGridIndex.CompiledRegion revealing,
        float cinematicTime,
        double centerU,
        double centerV,
        double zoom,
        int screenWidth,
        int screenHeight,
        int mouseX,
        int mouseY
    ) {
        float baseSize = 20.0F * (entry.iconScale / 100.0F);
        for (RegionGridIndex.CompiledRegion region : index.regions()) {
            if (!matchesIconLayer(entry.id, region.definition().icon)) {
                continue;
            }
            boolean unlocked = store != null && store.isRegionUnlocked(region.definition().id);
            boolean isRevealing = revealing != null && revealing.definition().id.equals(region.definition().id);
            if (!unlocked && !entry.showLocked && !isRevealing) {
                continue;
            }

            BlockPos anchor = region.effectiveAnchor();
            float sx = toScreenX(MapBackendRegistry.active().projectU(anchor.getX() + 0.5, anchor.getZ() + 0.5), centerU, zoom, screenWidth);
            float sy = toScreenY(MapBackendRegistry.active().projectV(anchor.getX() + 0.5, anchor.getY(), anchor.getZ() + 0.5), centerV, zoom, screenHeight);
            if (sx < -32 || sx > screenWidth + 32 || sy < -32 || sy > screenHeight + 32) {
                continue;
            }

            float scale = 1.0F;
            float hitR = baseSize * 0.52F + 2.0F;
            boolean hovered = !UnlockCinematicController.isMapPhaseActive()
                && mouseY > 18
                && Math.hypot(mouseX - sx, mouseY - sy) <= hitR;
            if (hovered) {
                hoveredRegion = region;
                hoveredRegionUnlocked = unlocked;
                scale = 1.18F;
                drawAnnulus(graphics, sx, sy, baseSize * 0.52F, baseSize * 0.72F, unlocked ? region.definition().themeColorRgb : 0xD4DCE8, 0.65F, 0.0F);
            }

            if (isRevealing) {
                // Grey stone -> radiant gold crossfade with elastic pop & rotating starburst rays
                float blend = UnlockCinematicController.easeOutCubic(Mth.clamp((cinematicTime - 0.15F) / 0.65F, 0.0F, 1.0F));
                float bounceT = Mth.clamp((cinematicTime - 0.15F) / 0.75F, 0.0F, 1.0F);
                scale = 1.0F + (float) Math.sin(bounceT * Math.PI) * 0.65F;

                if (cinematicTime >= 0.22F && cinematicTime <= 1.45F) {
                    float p = (cinematicTime - 0.22F) / 1.23F;
                    float pulseR = 10.0F + UnlockCinematicController.easeOutCubic(p) * 42.0F;
                    float pulseA = (1.0F - p) * 0.88F;
                    drawAnnulus(graphics, sx, sy, Math.max(0.0F, pulseR - 4.0F), pulseR, region.definition().themeColorRgb, 0.0F, pulseA);
                    drawStarburst(graphics, sx, sy, 14.0F + p * 22.0F, cinematicTime * 1.4F, 0xFFF4C8, pulseA * 0.75F);
                }

                // Draw locked base then fade unlocked texture over it
                if (blend < 0.99F) {
                    blitMedallion(graphics, textureFor(region.definition().icon, false), sx, sy, baseSize * scale, opacity * (1.0F - blend));
                }
                if (blend > 0.01F) {
                    blitMedallion(graphics, textureFor(region.definition().icon, true), sx, sy, baseSize * scale, opacity * blend);
                }
            } else {
                blitMedallion(graphics, textureFor(region.definition().icon, unlocked), sx, sy, baseSize * scale, opacity);
            }
        }
    }

    private static boolean matchesIconLayer(String layerId, RegionDefinition.IconType icon) {
        RegionDefinition.IconType t = icon == null ? RegionDefinition.IconType.TOWER : icon;
        return switch (layerId) {
            case MapLayerConfig.LAYER_REGION_TOWERS -> t == RegionDefinition.IconType.TOWER;
            case MapLayerConfig.LAYER_REGION_STATUES -> t == RegionDefinition.IconType.STATUE;
            case MapLayerConfig.LAYER_REGION_LANDMARKS -> t == RegionDefinition.IconType.OBELISK || t == RegionDefinition.IconType.STAR;
            default -> false;
        };
    }

    public static void blitMedallion(
        GuiGraphics graphics,
        ResourceLocation texture,
        float cx,
        float cy,
        float size,
        float alpha
    ) {
        if (alpha <= 0.01F || size <= 1.0F) {
            return;
        }
        int drawSize = Math.max(4, Math.round(size));
        int half = drawSize / 2;
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, Mth.clamp(alpha, 0.0F, 1.0F));
        graphics.pose().pushPose();
        graphics.pose().translate(cx, cy, 0.0F);
        graphics.blit(texture, -half, -half, drawSize, drawSize, 0.0F, 0.0F, 64, 64, 64, 64);
        graphics.pose().popPose();
        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
    }

    private static void drawStarburst(
        GuiGraphics graphics,
        float cx,
        float cy,
        float radius,
        float rot,
        int rgb,
        float alpha
    ) {
        if (alpha <= 0.01F) {
            return;
        }
        Matrix4f mat = graphics.pose().last().pose();
        float cr = ((rgb >> 16) & 0xFF) / 255.0F;
        float cg = ((rgb >> 8) & 0xFF) / 255.0F;
        float cb = (rgb & 0xFF) / 255.0F;

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        BufferBuilder buf = Tesselator.getInstance().getBuilder();
        buf.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        for (int i = 0; i < 8; i++) {
            double ang = rot + i * (Math.PI * 0.25);
            float dx = (float) Math.cos(ang);
            float dy = (float) Math.sin(ang);
            float px = -dy * 1.4F;
            float py = dx * 1.4F;
            float len = (i % 2 == 0) ? radius : radius * 0.65F;
            buf.vertex(mat, cx - px, cy - py, 0.0F).color(cr, cg, cb, alpha).endVertex();
            buf.vertex(mat, cx + px, cy + py, 0.0F).color(cr, cg, cb, alpha).endVertex();
            buf.vertex(mat, cx + dx * len + px * 0.1F, cy + dy * len + py * 0.1F, 0.0F).color(cr, cg, cb, 0.0F).endVertex();
            buf.vertex(mat, cx + dx * len - px * 0.1F, cy + dy * len - py * 0.1F, 0.0F).color(cr, cg, cb, 0.0F).endVertex();
        }
        BufferUploader.drawWithShader(buf.end());
        RenderSystem.enableCull();
    }

    /**
     * Renders a soft, cloud-tinted translucent mist ribbon along every unlocked region boundary that
     * borders a locked region, batched into a single GPU draw call.
     */
    private static void renderSmoothFrontierMask(
        GuiGraphics graphics,
        RegionGridIndex index,
        List<RegionGridIndex.CompiledRegion> unlockedRegions,
        float opacityScale,
        double centerU,
        double centerV,
        double zoom,
        int screenWidth,
        int screenHeight
    ) {
        Matrix4f mat = graphics.pose().last().pose();
        float innerMistPx = Mth.clamp((float) (20.0 * zoom), 5.0F, 34.0F);
        float outerMistPx = Mth.clamp((float) (28.0 * zoom), 7.0F, 48.0F);
        float coreGlowPx = Mth.clamp((float) (2.2 * zoom), 1.0F, 3.0F);
        float cullPad = outerMistPx + 40.0F;

        BufferBuilder buf = Tesselator.getInstance().getBuilder();
        boolean[] started = {false};

        for (int rIdx = 0, rCount = unlockedRegions.size(); rIdx < rCount; rIdx++) {
            RegionGridIndex.CompiledRegion region = unlockedRegions.get(rIdx);
            int glowRgb = lerpRgb(0xF0F6FF, region.definition().themeColorRgb, 0.25F);
            for (RegionDefinition.ShapeSpec shape : region.definition().shapes) {
                if (shape.type() != RegionDefinition.ShapeType.POLYGON) {
                    continue;
                }
                if (shape.outer() != null && shape.outer().length >= 3) {
                    emitRingFrontierMask(
                        buf, started, mat, index, unlockedRegions, region, shape.outer(),
                        glowRgb, opacityScale, innerMistPx, outerMistPx, coreGlowPx, cullPad,
                        centerU, centerV, zoom, screenWidth, screenHeight
                    );
                }
                if (shape.holes() != null) {
                    for (double[][] hole : shape.holes()) {
                        if (hole != null && hole.length >= 3) {
                            emitRingFrontierMask(
                                buf, started, mat, index, unlockedRegions, region, hole,
                                glowRgb, opacityScale, innerMistPx, outerMistPx, coreGlowPx, cullPad,
                                centerU, centerV, zoom, screenWidth, screenHeight
                            );
                        }
                    }
                }
            }
        }

        if (started[0]) {
            BufferUploader.drawWithShader(buf.end());
            RenderSystem.enableCull();
        }
    }

    private static void emitRingFrontierMask(
        BufferBuilder buf,
        boolean[] started,
        Matrix4f mat,
        RegionGridIndex index,
        List<RegionGridIndex.CompiledRegion> unlockedRegions,
        RegionGridIndex.CompiledRegion self,
        double[][] ring,
        int glowRgb,
        float opacityScale,
        float innerMistPx,
        float outerMistPx,
        float coreGlowPx,
        float cullPad,
        double centerU,
        double centerV,
        double zoom,
        int screenWidth,
        int screenHeight
    ) {
        int n = ring.length;
        float mr = 0xDC / 255.0F;
        float mg = 0xE6 / 255.0F;
        float mb = 0xF2 / 255.0F;

        float gr = ((glowRgb >> 16) & 0xFF) / 255.0F;
        float gg = ((glowRgb >> 8) & 0xFF) / 255.0F;
        float gb = (glowRgb & 0xFF) / 255.0F;

        float mistPeak = 0.42F * opacityScale;
        float glowPeak = 0.24F * opacityScale;

        for (int i = 0; i < n; i++) {
            double[] p0 = ring[i];
            double[] p1 = ring[(i + 1) % n];
            double wx0 = p0[0], wz0 = p0[1];
            double wx1 = p1[0], wz1 = p1[1];
            double edx = wx1 - wx0;
            double edz = wz1 - wz0;
            double elen = Math.hypot(edx, edz);
            if (elen < 1.0) {
                continue;
            }

            double nx = -edz / elen;
            double nz = edx / elen;
            double mx = (wx0 + wx1) * 0.5;
            double mz = (wz0 + wz1) * 0.5;
            if (index.containsBlockExact(self, mx + nx * 8.0, mz + nz * 8.0)) {
                nx = -nx;
                nz = -nz;
            }

            if (isPointInAnyOtherUnlocked(index, unlockedRegions, self, mx + nx * 24.0, mz + nz * 24.0)) {
                continue;
            }

            float sx0 = toScreenX(MapBackendRegistry.active().projectU(wx0, wz0), centerU, zoom, screenWidth);
            float sy0 = toScreenY(MapBackendRegistry.active().projectV(wx0, FRONTIER_REF_Y, wz0), centerV, zoom, screenHeight);
            float sx1 = toScreenX(MapBackendRegistry.active().projectU(wx1, wz1), centerU, zoom, screenWidth);
            float sy1 = toScreenY(MapBackendRegistry.active().projectV(wx1, FRONTIER_REF_Y, wz1), centerV, zoom, screenHeight);

            float minX = Math.min(sx0, sx1);
            float maxX = Math.max(sx0, sx1);
            float minY = Math.min(sy0, sy1);
            float maxY = Math.max(sy0, sy1);
            if (maxX < -cullPad || minX > screenWidth + cullPad || maxY < -cullPad || minY > screenHeight + cullPad) {
                continue;
            }

            float segDx = sx1 - sx0;
            float segDy = sy1 - sy0;
            float segLen = (float) Math.hypot(segDx, segDy);
            if (segLen < 0.75F) {
                continue;
            }

            float smx = toScreenX(MapBackendRegistry.active().projectU(mx, mz), centerU, zoom, screenWidth);
            float smy = toScreenY(MapBackendRegistry.active().projectV(mx, FRONTIER_REF_Y, mz), centerV, zoom, screenHeight);
            float sox = toScreenX(MapBackendRegistry.active().projectU(mx + nx * 16.0, mz + nz * 16.0), centerU, zoom, screenWidth);
            float soy = toScreenY(MapBackendRegistry.active().projectV(mx + nx * 16.0, FRONTIER_REF_Y, mz + nz * 16.0), centerV, zoom, screenHeight);
            float snx = sox - smx;
            float sny = soy - smy;
            float snLen = (float) Math.hypot(snx, sny);
            if (snLen < 1e-4F) {
                continue;
            }
            snx /= snLen;
            sny /= snLen;

            float tx = segDx / segLen;
            float ty = segDy / segLen;
            float ext = Math.min(innerMistPx * 0.35F, segLen * 0.30F);
            float ax = sx0 - tx * ext;
            float ay = sy0 - ty * ext;
            float bx = sx1 + tx * ext;
            float by = sy1 + ty * ext;

            if (!started[0]) {
                started[0] = true;
                RenderSystem.enableBlend();
                RenderSystem.defaultBlendFunc();
                RenderSystem.disableCull();
                RenderSystem.setShader(GameRenderer::getPositionColorShader);
                buf.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            }

            emitRibbonQuad(buf, mat,
                ax - snx * innerMistPx, ay - sny * innerMistPx,
                bx - snx * innerMistPx, by - sny * innerMistPx,
                bx, by, ax, ay, mr, mg, mb, 0.0F, mistPeak);
            emitRibbonQuad(buf, mat,
                ax, ay, bx, by,
                bx + snx * outerMistPx, by + sny * outerMistPx,
                ax + snx * outerMistPx, ay + sny * outerMistPx,
                mr, mg, mb, mistPeak, 0.0F);
            emitRibbonQuad(buf, mat,
                ax - snx * coreGlowPx, ay - sny * coreGlowPx,
                bx - snx * coreGlowPx, by - sny * coreGlowPx,
                bx, by, ax, ay, gr, gg, gb, 0.0F, glowPeak);
            emitRibbonQuad(buf, mat,
                ax, ay, bx, by,
                bx + snx * coreGlowPx, by + sny * coreGlowPx,
                ax + snx * coreGlowPx, ay + sny * coreGlowPx,
                gr, gg, gb, glowPeak, 0.0F);
        }
    }

    private static boolean isPointInAnyOtherUnlocked(
        RegionGridIndex index,
        List<RegionGridIndex.CompiledRegion> unlockedRegions,
        RegionGridIndex.CompiledRegion self,
        double wx,
        double wz
    ) {
        for (int i = 0, n = unlockedRegions.size(); i < n; i++) {
            RegionGridIndex.CompiledRegion other = unlockedRegions.get(i);
            if (other != self && index.containsBlockExact(other, wx, wz)) {
                return true;
            }
        }
        return false;
    }

    private static void emitRibbonQuad(
        BufferBuilder buf,
        Matrix4f mat,
        float x0, float y0,
        float x1, float y1,
        float x2, float y2,
        float x3, float y3,
        float r, float g, float b,
        float alphaEdge01,
        float alphaEdge23
    ) {
        buf.vertex(mat, x0, y0, 0.0F).color(r, g, b, alphaEdge01).endVertex();
        buf.vertex(mat, x1, y1, 0.0F).color(r, g, b, alphaEdge01).endVertex();
        buf.vertex(mat, x2, y2, 0.0F).color(r, g, b, alphaEdge23).endVertex();
        buf.vertex(mat, x3, y3, 0.0F).color(r, g, b, alphaEdge23).endVertex();
    }

    private static void drawUnlockBanner(GuiGraphics graphics, RegionDefinition def, float t, int screenWidth) {
        float fadeIn = Mth.clamp((t - 0.55F) / 0.45F, 0.0F, 1.0F);
        float fadeOut = Mth.clamp((CinematicThemeConfig.get().mapDurationSeconds - t) / 0.55F, 0.0F, 1.0F);
        float alpha = Math.min(fadeIn, fadeOut);
        if (alpha <= 0.02F) {
            return;
        }

        float lineExpand = UnlockCinematicController.easeOutCubic(Mth.clamp((t - 0.55F) / 0.70F, 0.0F, 1.0F));
        Font font = Minecraft.getInstance().font;
        int centerX = screenWidth / 2;
        int topY = 28;
        int bannerW = 264;
        int bannerH = def.subtitle.isEmpty() ? 38 : 50;
        int x0 = centerX - bannerW / 2;
        int x1 = centerX + bannerW / 2;

        int bgAlpha = Math.round(alpha * 188) << 24;
        int goldAlpha = Math.round(alpha * 235) << 24;
        int textAlpha = Math.round(alpha * 255) << 24;

        graphics.fill(x0, topY, x1, topY + bannerH, bgAlpha | 0x0E131D);
        int halfLine = Math.round((bannerW * 0.46F) * lineExpand);
        graphics.fill(centerX - halfLine, topY + 1, centerX + halfLine, topY + 2, goldAlpha | 0xF0CA72);
        graphics.fill(centerX - halfLine, topY + bannerH - 2, centerX + halfLine, topY + bannerH - 1, goldAlpha | def.themeColorRgb);

        String title = CinematicThemeConfig.get().bannerTitleTemplate.replace("{name}", def.name);
        graphics.drawCenteredString(font, title, centerX, topY + 10, textAlpha | 0xFFF7E0);
        if (!def.subtitle.isEmpty()) {
            graphics.drawCenteredString(font, def.subtitle, centerX, topY + 27, textAlpha | def.themeColorRgb);
        }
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

    private static void renderLogicalBorderLines(
        GuiGraphics graphics,
        RegionGridIndex index,
        double centerU,
        double centerV,
        double zoom,
        int screenWidth,
        int screenHeight
    ) {
        Matrix4f mat = graphics.pose().last().pose();
        BufferBuilder buf = Tesselator.getInstance().getBuilder();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        buf.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        boolean any = false;

        // 1. Optional worldBounds rectangle in gold
        RegionGridIndex.WorldBounds wb = index.worldBounds();
        if (wb != null) {
            double[][] box = {
                {wb.minX(), wb.minZ()},
                {wb.maxX(), wb.minZ()},
                {wb.maxX(), wb.maxZ()},
                {wb.minX(), wb.maxZ()}
            };
            any |= emitThinOutlineRing(buf, mat, box, 1.0F, 0.82F, 0.34F, 0.88F, 1.8F, centerU, centerV, zoom, screenWidth, screenHeight);
        }

        // 2. Logical region polygon borders in crisp cyan
        for (RegionGridIndex.CompiledRegion region : index.regions()) {
            for (RegionDefinition.ShapeSpec shape : region.definition().shapes) {
                if (shape.type() != RegionDefinition.ShapeType.POLYGON) continue;
                if (shape.outer() != null && shape.outer().length >= 3) {
                    any |= emitThinOutlineRing(buf, mat, shape.outer(), 0.35F, 0.92F, 1.0F, 0.72F, 1.2F, centerU, centerV, zoom, screenWidth, screenHeight);
                }
            }
        }
        if (any) {
            BufferUploader.drawWithShader(buf.end());
        } else {
            buf.end().release();
        }
        RenderSystem.enableCull();
    }

    private static boolean emitThinOutlineRing(
        BufferBuilder buf,
        Matrix4f mat,
        double[][] ring,
        float r, float g, float b, float a,
        float halfWidthPx,
        double centerU, double centerV, double zoom,
        int screenW, int screenH
    ) {
        boolean any = false;
        int n = ring.length;
        for (int i = 0; i < n; i++) {
            double[] p0 = ring[i];
            double[] p1 = ring[(i + 1) % n];
            float x0 = toScreenX(MapBackendRegistry.active().projectU(p0[0], p0[1]), centerU, zoom, screenW);
            float y0 = toScreenY(MapBackendRegistry.active().projectV(p0[0], FRONTIER_REF_Y, p0[1]), centerV, zoom, screenH);
            float x1 = toScreenX(MapBackendRegistry.active().projectU(p1[0], p1[1]), centerU, zoom, screenW);
            float y1 = toScreenY(MapBackendRegistry.active().projectV(p1[0], FRONTIER_REF_Y, p1[1]), centerV, zoom, screenH);
            if ((x0 < -40 && x1 < -40) || (x0 > screenW + 40 && x1 > screenW + 40)
                || (y0 < -40 && y1 < -40) || (y0 > screenH + 40 && y1 > screenH + 40)) {
                continue;
            }
            float dx = x1 - x0;
            float dy = y1 - y0;
            float len = (float) Math.hypot(dx, dy);
            if (len < 0.5F) continue;
            float nx = (-dy / len) * halfWidthPx;
            float ny = (dx / len) * halfWidthPx;
            buf.vertex(mat, x0 - nx, y0 - ny, 0.0F).color(r, g, b, a).endVertex();
            buf.vertex(mat, x1 - nx, y1 - ny, 0.0F).color(r, g, b, a).endVertex();
            buf.vertex(mat, x1 + nx, y1 + ny, 0.0F).color(r, g, b, a).endVertex();
            buf.vertex(mat, x0 + nx, y0 + ny, 0.0F).color(r, g, b, a).endVertex();
            any = true;
        }
        return any;
    }

    private static void renderRegionNameWatermarks(
        GuiGraphics graphics,
        RegionGridIndex index,
        ExploredChunkStore store,
        double centerU,
        double centerV,
        double zoom,
        int screenWidth,
        int screenHeight
    ) {
        Font font = Minecraft.getInstance().font;
        boolean showAll = WayfarerClientConfig.get().devDisableFog;
        for (RegionGridIndex.CompiledRegion region : index.regions()) {
            boolean unlocked = showAll || (store != null && store.isRegionUnlocked(region.definition().id));
            if (!unlocked) continue;
            double cx = region.centerBlockX();
            double cz = region.centerBlockZ();
            float sx = toScreenX(MapBackendRegistry.active().projectU(cx, cz), centerU, zoom, screenWidth);
            float sy = toScreenY(MapBackendRegistry.active().projectV(cx, FRONTIER_REF_Y, cz), centerV, zoom, screenHeight);
            if (sx < -60 || sx > screenWidth + 60 || sy < -20 || sy > screenHeight + 20) continue;
            String name = region.definition().name;
            if (name == null || name.isBlank()) continue;
            int tw = font.width(name);
            int ix = Math.round(sx) - tw / 2;
            int iy = Math.round(sy) - 4;
            graphics.fill(ix - 3, iy - 1, ix + tw + 3, iy + 9, 0x660B101A);
            graphics.drawString(font, name, ix, iy, 0xDCEFE6C8, true);
        }
    }

    private static float toScreenX(double u, double centerU, double zoom, int width) {
        return (float) (width * 0.5 + (u - centerU) * zoom);
    }

    /**
     * Renders polygon-clipped radial fog that retreats smoothly from the tower unlock point
     * outward until it reaches the exact boundary of each actively revealing region.
     */
    private static void renderRadialFogRetreats(
        GuiGraphics graphics,
        RegionGridIndex index,
        String dimension,
        double centerU,
        double centerV,
        double zoom,
        int screenWidth,
        int screenHeight
    ) {
        long now = System.nanoTime();
        Matrix4f mat = graphics.pose().last().pose();
        BufferBuilder buf = Tesselator.getInstance().getBuilder();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        buf.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        boolean any = false;

        List<String> finished = new ArrayList<>();
        for (ActiveFogReveal rev : ACTIVE_REVEALS.values()) {
            if (!dimension.equals(rev.dimension)) {
                continue;
            }
            if (rev.firstMapFrameNanos == 0L) {
                rev.firstMapFrameNanos = now;
            }
            float tSec = (now - rev.firstMapFrameNanos) / 1_000_000_000.0F;
            float totalDur = rev.holdSec + rev.sweepSec + rev.dissolveSec;
            if (tSec >= totalDur) {
                finished.add(rev.regionId);
                continue;
            }
            RegionGridIndex.CompiledRegion region = index.get(rev.regionId);
            if (region == null) {
                finished.add(rev.regionId);
                continue;
            }

            float sweepT = Mth.clamp((tSec - rev.holdSec) / Math.max(0.1F, rev.sweepSec), 0.0F, 1.0F);
            float eased = UnlockCinematicController.easeOutCubic(sweepT);
            double waveR = eased * (rev.maxRadius + 32.0);
            double feather = Math.max(96.0, rev.maxRadius * 0.15);
            float dissolveT = Mth.clamp((tSec - (rev.holdSec + rev.sweepSec * 0.85F)) / Math.max(0.1F, rev.dissolveSec), 0.0F, 1.0F);
            float endFade = 1.0F - UnlockCinematicController.easeOutCubic(dissolveT);

            // Compute world bounding box of region polygon
            double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
            double minZ = Double.POSITIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
            for (RegionDefinition.ShapeSpec shape : region.definition().shapes) {
                if (shape.outer() != null) {
                    for (double[] pt : shape.outer()) {
                        if (pt != null && pt.length >= 2) {
                            minX = Math.min(minX, pt[0]);
                            maxX = Math.max(maxX, pt[0]);
                            minZ = Math.min(minZ, pt[1]);
                            maxZ = Math.max(maxZ, pt[1]);
                        }
                    }
                }
            }
            if (!Double.isFinite(minX) || maxX <= minX || maxZ <= minZ) {
                continue;
            }

            // 1. Subtle luminous wavefront rim strictly clipped inside the region polygon
            //    (the actual cloud cover itself is driven natively by Diorama's real cloud shader
            //     via MapViewportMixin -> applyNativeCloudRevealMask, zero fake flat-white quads!)
            int grid = 44;
            double stepX = (maxX - minX) / grid;
            double stepZ = (maxZ - minZ) / grid;
            float wr = 0.78F, wg = 0.96F, wb = 0.90F;

            if (tSec >= rev.holdSec && sweepT < 1.0F) {
                for (int gx = 0; gx < grid; gx++) {
                    double x0 = minX + gx * stepX;
                    double x1 = x0 + stepX;
                    double mx = (x0 + x1) * 0.5;
                    for (int gz = 0; gz < grid; gz++) {
                        double z0 = minZ + gz * stepZ;
                        double z1 = z0 + stepZ;
                        double mz = (z0 + z1) * 0.5;
                        if (!index.containsBlockExact(region, mx, mz)) {
                            continue;
                        }
                        float a00 = fogRevealAlpha(x0, z0, rev.originX, rev.originZ, waveR, feather, false);
                        float a10 = fogRevealAlpha(x1, z0, rev.originX, rev.originZ, waveR, feather, false);
                        float a11 = fogRevealAlpha(x1, z1, rev.originX, rev.originZ, waveR, feather, false);
                        float a01 = fogRevealAlpha(x0, z1, rev.originX, rev.originZ, waveR, feather, false);

                        float rim00 = edgeGlow(a00) * 0.75F;
                        float rim10 = edgeGlow(a10) * 0.75F;
                        float rim11 = edgeGlow(a11) * 0.75F;
                        float rim01 = edgeGlow(a01) * 0.75F;
                        if (rim00 <= 0.01F && rim10 <= 0.01F && rim11 <= 0.01F && rim01 <= 0.01F) {
                            continue;
                        }

                        float sx00 = toScreenX(MapBackendRegistry.active().projectU(x0, z0), centerU, zoom, screenWidth);
                        float sy00 = toScreenY(MapBackendRegistry.active().projectV(x0, FRONTIER_REF_Y, z0), centerV, zoom, screenHeight);
                        float sx10 = toScreenX(MapBackendRegistry.active().projectU(x1, z0), centerU, zoom, screenWidth);
                        float sy10 = toScreenY(MapBackendRegistry.active().projectV(x1, FRONTIER_REF_Y, z0), centerV, zoom, screenHeight);
                        float sx11 = toScreenX(MapBackendRegistry.active().projectU(x1, z1), centerU, zoom, screenWidth);
                        float sy11 = toScreenY(MapBackendRegistry.active().projectV(x1, FRONTIER_REF_Y, z1), centerV, zoom, screenHeight);
                        float sx01 = toScreenX(MapBackendRegistry.active().projectU(x0, z1), centerU, zoom, screenWidth);
                        float sy01 = toScreenY(MapBackendRegistry.active().projectV(x0, FRONTIER_REF_Y, z1), centerV, zoom, screenHeight);

                        buf.vertex(mat, sx00, sy00, 0.0F).color(wr, wg, wb, rim00).endVertex();
                        buf.vertex(mat, sx10, sy10, 0.0F).color(wr, wg, wb, rim10).endVertex();
                        buf.vertex(mat, sx11, sy11, 0.0F).color(wr, wg, wb, rim11).endVertex();
                        buf.vertex(mat, sx01, sy01, 0.0F).color(wr, wg, wb, rim01).endVertex();
                        any = true;
                    }
                }
            }

            // 2. Progressive polygon boundary glow: illuminates ONLY boundary edges already touched
            //    by the wave, then smoothly dissolves into the 32-block feathered mist!
            if (tSec >= rev.holdSec && endFade > 0.01F) {
                for (RegionDefinition.ShapeSpec shape : region.definition().shapes) {
                    if (shape.type() != RegionDefinition.ShapeType.POLYGON || shape.outer() == null || shape.outer().length < 3) {
                        continue;
                    }
                    double[][] ring = shape.outer();
                    int n = ring.length;
                    for (int i = 0; i < n; i++) {
                        double[] p0 = ring[i];
                        double[] p1 = ring[(i + 1) % n];
                        double midX = (p0[0] + p1[0]) * 0.5;
                        double midZ = (p0[1] + p1[1]) * 0.5;
                        double dEdge = Math.hypot(midX - rev.originX, midZ - rev.originZ);
                        float reached = Mth.clamp((float) ((waveR - dEdge + 48.0) / 110.0), 0.0F, 1.0F);
                        float edgeAlpha = reached * endFade;
                        if (edgeAlpha <= 0.01F) {
                            continue;
                        }
                        float x0 = toScreenX(MapBackendRegistry.active().projectU(p0[0], p0[1]), centerU, zoom, screenWidth);
                        float y0 = toScreenY(MapBackendRegistry.active().projectV(p0[0], FRONTIER_REF_Y, p0[1]), centerV, zoom, screenHeight);
                        float x1 = toScreenX(MapBackendRegistry.active().projectU(p1[0], p1[1]), centerU, zoom, screenWidth);
                        float y1 = toScreenY(MapBackendRegistry.active().projectV(p1[0], FRONTIER_REF_Y, p1[1]), centerV, zoom, screenHeight);
                        float dx = x1 - x0;
                        float dy = y1 - y0;
                        float len = (float) Math.hypot(dx, dy);
                        if (len < 0.5F) continue;
                        // Soft outer glow halo + crisp luminous core along the exact boundary
                        float nxHalo = (-dy / len) * 4.5F;
                        float nyHalo = (dx / len) * 4.5F;
                        buf.vertex(mat, x0 - nxHalo, y0 - nyHalo, 0.0F).color(0.76F, 0.94F, 0.98F, edgeAlpha * 0.36F).endVertex();
                        buf.vertex(mat, x1 - nxHalo, y1 - nyHalo, 0.0F).color(0.76F, 0.94F, 0.98F, edgeAlpha * 0.36F).endVertex();
                        buf.vertex(mat, x1 + nxHalo, y1 + nyHalo, 0.0F).color(0.76F, 0.94F, 0.98F, edgeAlpha * 0.36F).endVertex();
                        buf.vertex(mat, x0 + nxHalo, y0 + nyHalo, 0.0F).color(0.76F, 0.94F, 0.98F, edgeAlpha * 0.36F).endVertex();

                        float nxCore = (-dy / len) * 1.6F;
                        float nyCore = (dx / len) * 1.6F;
                        buf.vertex(mat, x0 - nxCore, y0 - nyCore, 0.0F).color(1.0F, 0.95F, 0.78F, edgeAlpha * 0.85F).endVertex();
                        buf.vertex(mat, x1 - nxCore, y1 - nyCore, 0.0F).color(1.0F, 0.95F, 0.78F, edgeAlpha * 0.85F).endVertex();
                        buf.vertex(mat, x1 + nxCore, y1 + nyCore, 0.0F).color(1.0F, 0.95F, 0.78F, edgeAlpha * 0.85F).endVertex();
                        buf.vertex(mat, x0 + nxCore, y0 + nyCore, 0.0F).color(1.0F, 0.95F, 0.78F, edgeAlpha * 0.85F).endVertex();
                        any = true;
                    }
                }
            }
        }
        for (String id : finished) {
            ACTIVE_REVEALS.remove(id);
        }
        if (any) {
            BufferUploader.drawWithShader(buf.end());
        } else {
            buf.end().release();
        }
        RenderSystem.enableCull();
    }

    private static float fogRevealAlpha(double x, double z, double ox, double oz, double waveR, double feather, boolean holdFull) {
        if (holdFull) {
            return 0.96F;
        }
        double dx = x - ox;
        double dz = z - oz;
        double angle = Math.atan2(dz, dx);
        double wisp = (Math.sin(angle * 7.0) * 0.45 + Math.cos(angle * 13.0 + 1.2) * 0.35) * (feather * 0.22);
        double d = Math.hypot(dx, dz) + wisp;
        double inner = waveR - feather;
        if (d <= inner) return 0.0F;
        if (d >= waveR) return 0.96F;
        float t = (float) ((d - inner) / Math.max(1.0, feather));
        return (t * t * (3.0F - 2.0F * t)) * 0.96F;
    }

    private static float edgeGlow(float a) {
        float band = 1.0F - Math.abs(a - 0.45F) / 0.45F;
        return Mth.clamp(band, 0.0F, 1.0F) * 0.55F;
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
