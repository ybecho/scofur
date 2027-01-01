package dev.wayfareratlas.backend.diorama.mixin;

import dev.diorama.MapMenu;
import dev.diorama.MapScreen;
import dev.diorama.bake.TileKey;
import dev.diorama.drawing.Drawing;
import dev.diorama.render.MapLevel;
import dev.wayfareratlas.backend.diorama.DioramaMapBackend;
import dev.wayfareratlas.cinematic.MapRevealOverlayRenderer;
import dev.wayfareratlas.cinematic.UnlockCinematicController;
import dev.wayfareratlas.config.WayfarerClientConfig;
import dev.wayfareratlas.legend.LegendLayersScreen;
import dev.wayfareratlas.legend.MapLayerConfig;
import dev.wayfareratlas.region.ExploredChunkStore;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Enhances Diorama's fullscreen {@link MapScreen} with:
 * <ol>
 *   <li>A Diorama-styled 20x20 icon-only Legend &amp; Layers button in the bottom-right control
 *       cluster (no text label, hover tooltip only, zero top-bar clutter).</li>
 *   <li>Real multi-stratum Z-ordered rendering + radial tower fog-retreat animation.</li>
 *   <li>Clean hover tooltips: suppresses Diorama's ground coordinate tooltip while hovering a
 *       Wayfarer legend pin so the two tooltips never overlap.</li>
 *   <li>Full native right-click context menu on any legend icon (unlocked or locked) using the
 *       icon's exact world coordinates.</li>
 * </ol>
 */
@Mixin(MapScreen.class)
public abstract class MapScreenMixin extends Screen {
    @Shadow(remap = false)
    private double centerU;

    @Shadow(remap = false)
    private double centerV;

    @Shadow(remap = false)
    private double zoom;

    @Shadow(remap = false)
    private boolean following;

    @Shadow(remap = false)
    private String otherDimension;

    @Shadow(remap = false)
    private int layer;

    @Shadow(remap = false)
    private Button export;

    @Shadow(remap = false)
    private Button zoomIn;

    @Shadow(remap = false)
    private Button zoomOut;

    @Shadow(remap = false)
    private Button recenter;

    @Shadow(remap = false)
    private Button dimensionButton;

    @Shadow(remap = false)
    private Button drawButton;

    @Shadow(remap = false)
    private Button facingButton;

    @Shadow(remap = false)
    private Button dayNightButton;

    @Shadow(remap = false)
    private Button goButton;

    @Shadow(remap = false)
    private EditBox goBox;

    @Shadow(remap = false)
    private MapMenu menu;

    @Shadow(remap = false)
    private Drawing drawingUnder(double screenX, double screenY) {
        throw new AssertionError();
    }

    @Shadow(remap = false)
    private List<MapMenu.Item> spotMenu(Drawing drawing, MapLevel.Spot found, BlockPos rough) {
        throw new AssertionError();
    }

    @Unique
    private Button der$legendButton;

    @Unique
    private boolean der$renderedStrata;

    @Unique
    private boolean der$inBackfillSpotMenu;

    protected MapScreenMixin(Component title) {
        super(title);
    }

    @Unique
    private String der$currentDimension() {
        if (this.otherDimension != null) {
            return this.otherDimension;
        }
        Minecraft mc = Minecraft.getInstance();
        return mc.level != null ? mc.level.dimension().location().toString() : null;
    }

    @Inject(method = "init", at = @At("TAIL"), require = 0)
    private void der$addLegendButton(CallbackInfo ci) {
        MapLayerConfig.get().syncFromExternalSettings();
        this.der$legendButton = this.addRenderableWidget(
            Button.builder(
                Component.empty(),
                b -> {
                    this.menu = null;
                    Minecraft.getInstance().setScreen(new LegendLayersScreen(this));
                }
            )
            .size(20, 20)
            .tooltip(Tooltip.create(Component.literal("图例与图层")))
            .createNarration(n -> Component.translatable("diorama.map.legend"))
            .build()
        );
        this.der$positionLegendButton();
    }

    @Inject(method = "placeControls()V", at = @At("TAIL"), remap = false, require = 0)
    private void der$repositionLegendButton(CallbackInfo ci) {
        this.der$positionLegendButton();
    }

    @Unique
    private void der$positionLegendButton() {
        WayfarerClientConfig cfg = WayfarerClientConfig.get();
        if (!cfg.customMapButtonLayout) {
            if (this.der$legendButton != null) {
                this.der$legendButton.visible = true;
                if (this.zoomIn != null) {
                    this.der$legendButton.setPosition(this.zoomIn.getX() - 22, this.zoomIn.getY());
                } else {
                    this.der$legendButton.setPosition(this.width - 48, this.height - 90);
                }
            }
            return;
        }

        // Adaptive bottom-left & bottom-right 2-column grid layout with automatic compaction
        List<String> rightIds = new ArrayList<>();
        List<String> leftIds = new ArrayList<>();

        for (String id : WayfarerClientConfig.MAP_BUTTON_IDS) {
            Button btn = this.der$buttonById(id);
            if (btn == null) {
                continue;
            }
            WayfarerClientConfig.MapButtonSlot slot = cfg.buttonSlot(id);
            if (!slot.visible) {
                btn.visible = false;
                // Move offscreen so Diorama's hardcoded recenter/draw icons never float when hidden
                btn.setPosition(-1000, -1000);
                continue;
            }
            // Respect Diorama's own contextual hiding (e.g. single-dimension hides dimensionButton)
            if (!btn.visible && !"legend".equals(id)) {
                continue;
            }
            if ("legend".equals(id)) {
                btn.visible = true;
            }
            if ("LEFT".equals(slot.corner)) {
                leftIds.add(id);
            } else {
                rightIds.add(id);
            }
        }

        rightIds.sort(Comparator.comparingInt(id -> cfg.buttonSlot(id).order));
        leftIds.sort(Comparator.comparingInt(id -> cfg.buttonSlot(id).order));

        boolean caves = this.layer != TileKey.SURFACE;
        int baseRightX = this.width - (caves ? 56 : 26);
        int baseLeftX = 6;
        int baseBottomY = this.height - 42;
        int step = 22;

        for (int i = 0; i < rightIds.size(); i++) {
            Button btn = this.der$buttonById(rightIds.get(i));
            if (btn != null) {
                btn.setPosition(baseRightX - (i % 2) * step, baseBottomY - (i / 2) * step);
            }
        }
        for (int i = 0; i < leftIds.size(); i++) {
            Button btn = this.der$buttonById(leftIds.get(i));
            if (btn != null) {
                btn.setPosition(baseLeftX + (i % 2) * step, baseBottomY - (i / 2) * step);
            }
        }

        // Keep the Go-To search EditBox cleanly anchored beside goButton (flips left if docked right)
        if (this.goButton != null && this.goBox != null) {
            if (!this.goButton.visible) {
                this.goBox.setVisible(false);
            } else if (this.goButton.getX() > this.width / 2) {
                this.goBox.setPosition(this.goButton.getX() - this.goBox.getWidth() - 4, this.goButton.getY());
            } else {
                this.goBox.setPosition(this.goButton.getX() + 22, this.goButton.getY());
            }
        }
    }

    @Unique
    private Button der$buttonById(String id) {
        return switch (id) {
            case "recenter" -> this.recenter;
            case "facing" -> this.facingButton;
            case "zoomOut" -> this.zoomOut;
            case "dayNight" -> this.dayNightButton;
            case "zoomIn" -> this.zoomIn;
            case "legend" -> this.der$legendButton;
            case "draw" -> this.drawButton;
            case "export" -> this.export;
            case "dimension" -> this.dimensionButton;
            case "go" -> this.goButton;
            default -> null;
        };
    }

    /** Suppress Diorama's ground coordinate tooltip when hovering a legend pin or the legend button. */
    @Inject(method = "spotTooltip(II)Ljava/util/List;", at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void der$suppressGroundTooltipOverPin(int mouseX, int mouseY, CallbackInfoReturnable<List<FormattedCharSequence>> cir) {
        if (MapRevealOverlayRenderer.hasHoveredPin()) {
            cir.setReturnValue(null);
            return;
        }
        if (this.der$legendButton != null && this.der$legendButton.visible && this.der$legendButton.isMouseOver(mouseX, mouseY)) {
            cir.setReturnValue(null);
        }
    }

    /**
     * Right-clicking any legend icon (unlocked or locked) opens Diorama's full native spot menu
     * anchored at the icon's exact world coordinates (teleport, add waypoint, copy coords, etc.).
     */
    @Inject(
        method = "spotMenu(Ldev/diorama/data/Drawing;Ldev/diorama/render/MapLevel$Spot;Lnet/minecraft/core/BlockPos;)Ljava/util/List;",
        at = @At("HEAD"),
        cancellable = true,
        remap = false,
        require = 0
    )
    private void wa$backfillSpotHeightFromPack(
        Drawing drawing,
        MapLevel.Spot found,
        BlockPos rough,
        CallbackInfoReturnable<List<MapMenu.Item>> cir
    ) {
        if (this.der$inBackfillSpotMenu || found != null || rough == null) {
            return;
        }
        String dim = this.der$currentDimension();
        if (dim == null) {
            return;
        }
        if (!dev.wayfareratlas.backend.diorama.AtlasTilePolicy.isFogDisabled()) {
            dev.wayfareratlas.region.ExploredChunkStore exp = dev.wayfareratlas.region.ExploredChunkStore.active();
            boolean allowed = false;
            if (exp != null) {
                if (exp.isExplored(rough.getX() >> 4, rough.getZ() >> 4)) {
                    allowed = true;
                } else {
                    dev.wayfareratlas.region.RegionGridIndex idx = dev.wayfareratlas.region.RegionRegistry.indexFor(dim);
                    if (!idx.isEmpty()) {
                        dev.wayfareratlas.region.RegionGridIndex.CompiledRegion reg = idx.regionAtBlock(rough.getX(), rough.getZ());
                        if (reg != null && exp.isRegionUnlocked(reg.definition().id)) {
                            allowed = true;
                        }
                    }
                }
            }
            if (!allowed) {
                return;
            }
        }

        // Iterative oblique-projection refinement so clicking steep mountains resolves exact peak (x, y, z)
        double u = dev.diorama.Projection.u(rough.getX() + 0.5, rough.getZ() + 0.5);
        double v = dev.diorama.Projection.v(rough.getX() + 0.5, rough.getY(), rough.getZ() + 0.5);
        dev.diorama.Facing facing = dev.diorama.Projection.facing();
        int tx = (int) Math.floor(u);
        int wx = rough.getX();
        int wz = rough.getZ();
        Integer sampledY = null;
        for (int iter = 0; iter < 3; iter++) {
            Integer hy = dev.wayfareratlas.region.MapHeightmapRegistry.sampleSurfaceY(dim, wx, wz);
            if (hy == null) {
                break;
            }
            sampledY = hy;
            int tz = (int) Math.floor(dev.diorama.Projection.zAt(v, hy));
            int nwx = facing.worldBlockX(tx, tz);
            int nwz = facing.worldBlockZ(tx, tz);
            if (Math.abs(nwx - wx) <= 2 && Math.abs(nwz - wz) <= 2) {
                wx = nwx;
                wz = nwz;
                break;
            }
            wx = nwx;
            wz = nwz;
        }
        if (sampledY == null) {
            return;
        }
        Integer finalY = dev.wayfareratlas.region.MapHeightmapRegistry.sampleSurfaceY(dim, wx, wz);
        int sy = finalY != null ? finalY : sampledY;
        BlockPos exactPos = new BlockPos(wx, sy, wz);
        MapLevel.Spot filledSpot = new MapLevel.Spot(exactPos, false);
        this.der$inBackfillSpotMenu = true;
        try {
            cir.setReturnValue(this.spotMenu(drawing, filledSpot, exactPos));
        } finally {
            this.der$inBackfillSpotMenu = false;
        }
    }

    @Inject(method = "openMenu(DD)V", at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void der$openFullSpotMenuOnLegendPin(double screenX, double screenY, CallbackInfo ci) {
        boolean hoveringNav = MapRevealOverlayRenderer.isHoveringNavMarker();
        BlockPos pinPos = MapRevealOverlayRenderer.hoveredPinPos();
        if (pinPos == null) {
            return;
        }
        Drawing drawing = this.drawingUnder(screenX, screenY);
        MapLevel.Spot spot = new MapLevel.Spot(pinPos, false);
        List<MapMenu.Item> items = this.spotMenu(drawing, spot, pinPos);
        List<MapMenu.Item> combined = items != null ? new java.util.ArrayList<>(items) : new java.util.ArrayList<>();
        if (hoveringNav) {
            MapMenu.Item cancelItem = der$createMenuItem("✕ 取消全息导航", () -> {
                dev.wayfareratlas.WayfarerAtlasClientMod.clearNavigationTarget();
                dev.wayfareratlas.WayfarerAtlasClientMod.showToast("已取消全息导航");
            });
            if (cancelItem != null) {
                combined.add(0, cancelItem);
            }
        }
        if (!combined.isEmpty()) {
            this.menu = new MapMenu(combined, this.font, screenX, screenY, this.width, this.height);
            ci.cancel();
        }
    }

    @Unique
    private static MapMenu.Item der$createMenuItem(String label, Runnable action) {
        try {
            Component comp = Component.literal(label);
            for (java.lang.reflect.Constructor<?> ctor : MapMenu.Item.class.getDeclaredConstructors()) {
                Class<?>[] pt = ctor.getParameterTypes();
                ctor.setAccessible(true);
                if (pt.length == 2 && pt[1] == Runnable.class) {
                    if (pt[0] == Component.class) return (MapMenu.Item) ctor.newInstance(comp, action);
                    if (pt[0] == String.class) return (MapMenu.Item) ctor.newInstance(label, action);
                } else if (pt.length == 3) {
                    if (pt[0] == Component.class && pt[1] == Runnable.class && pt[2] == boolean.class) {
                        return (MapMenu.Item) ctor.newInstance(comp, action, false);
                    }
                    if (pt[0] == String.class && pt[1] == Runnable.class && pt[2] == boolean.class) {
                        return (MapMenu.Item) ctor.newInstance(label, action, false);
                    }
                    if (pt[0] == Component.class && pt[1] == boolean.class && pt[2] == Runnable.class) {
                        return (MapMenu.Item) ctor.newInstance(comp, false, action);
                    }
                    if (pt[0] == String.class && pt[1] == boolean.class && pt[2] == Runnable.class) {
                        return (MapMenu.Item) ctor.newInstance(label, false, action);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    @Inject(method = "render", at = @At("HEAD"), require = 0)
    private void der$beginFrameAndCinematicFraming(GuiGraphics graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        MapRevealOverlayRenderer.beginFrame();
        this.der$renderedStrata = false;
        double[] focus = DioramaMapBackend.consumePendingFocus();
        if (focus != null) {
            this.following = false;
            this.centerU = focus[0];
            this.centerV = focus[1];
            this.zoom = focus[2];
        }
        if (!UnlockCinematicController.isMapPhaseActive()) {
            return;
        }
        double[] framing = UnlockCinematicController.consumeInitialMapFraming(this.width, this.height);
        if (framing != null) {
            this.following = false;
            this.centerU = framing[0];
            this.centerV = framing[1];
            this.zoom = framing[2];
        }
    }

    @Inject(
        method = "render",
        at = @At(
            value = "INVOKE",
            target = "Ldev/diorama/render/MapViewport;draw(Lnet/minecraft/client/gui/GuiGraphics;Ldev/diorama/render/MapLevel;Ldev/diorama/render/MapViewport$View;IZZLjava/lang/Runnable;)V",
            shift = At.Shift.AFTER
        ),
        require = 0
    )
    private void der$renderUnderMarkersStratum(GuiGraphics graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        String dim = this.der$currentDimension();
        if (dim != null) {
            MapRevealOverlayRenderer.renderStratum(
                graphics, MapLayerConfig.RenderStratum.UNDER_MARKERS, dim,
                this.centerU, this.centerV, this.zoom, this.width, this.height, mouseX, mouseY
            );
        }
    }

    @Inject(
        method = "render",
        at = @At(
            value = "INVOKE",
            target = "Ldev/diorama/waypoint/WaypointOverlay;draw(Lnet/minecraft/client/gui/GuiGraphics;Ldev/diorama/render/MapViewport$View;Ljava/util/List;ZLdev/diorama/waypoint/WaypointOverlay$Pin;)V",
            shift = At.Shift.BEFORE
        ),
        require = 0
    )
    private void der$renderMidMarkersStratum(GuiGraphics graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        String dim = this.der$currentDimension();
        if (dim != null) {
            MapRevealOverlayRenderer.renderStratum(
                graphics, MapLayerConfig.RenderStratum.MID_MARKERS, dim,
                this.centerU, this.centerV, this.zoom, this.width, this.height, mouseX, mouseY
            );
        }
    }

    @Inject(
        method = "render",
        at = @At(
            value = "INVOKE",
            target = "Ldev/diorama/render/Markers;player(Lnet/minecraft/client/gui/GuiGraphics;FFFF)V",
            ordinal = 0,
            shift = At.Shift.AFTER
        ),
        require = 0
    )
    private void der$renderAboveMarkersStratum(GuiGraphics graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        String dim = this.der$currentDimension();
        if (dim != null) {
            MapRevealOverlayRenderer.renderStratum(
                graphics, MapLayerConfig.RenderStratum.ABOVE_MARKERS, dim,
                this.centerU, this.centerV, this.zoom, this.width, this.height, mouseX, mouseY
            );
            MapRevealOverlayRenderer.renderNavigationMarker(
                graphics, dim, this.centerU, this.centerV, this.zoom, this.width, this.height, mouseX, mouseY
            );
            MapRevealOverlayRenderer.renderCinematicOverlay(
                graphics, dim, this.centerU, this.centerV, this.zoom, this.width, this.height
            );
            this.der$renderedStrata = true;
        }
    }

    @Inject(method = "render", at = @At("TAIL"), require = 0)
    private void der$renderFallbackIconAndTooltip(GuiGraphics graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        String dim = this.der$currentDimension();
        if (dim != null && !this.der$renderedStrata) {
            MapRevealOverlayRenderer.renderAllFallback(
                graphics, dim, this.centerU, this.centerV, this.zoom, this.width, this.height, mouseX, mouseY
            );
            MapRevealOverlayRenderer.renderNavigationMarker(
                graphics, dim, this.centerU, this.centerV, this.zoom, this.width, this.height, mouseX, mouseY
            );
        }
        // Draw crisp Diorama-matched pixel-art layers glyph centered on our 20x20 square button
        if (this.der$legendButton != null && this.der$legendButton.visible) {
            this.der$drawLegendGlyph(graphics, this.der$legendButton.getX(), this.der$legendButton.getY());
        }
        // Only draw legend hover card when right-click menu is closed
        if (this.menu == null) {
            MapRevealOverlayRenderer.renderHoverTooltip(graphics, mouseX, mouseY, this.width, this.height);
        }
    }

    /** Crisp 12x12 white layered-diamond icon matching Diorama's bottom-right square icon buttons. */
    @Unique
    private void der$drawLegendGlyph(GuiGraphics g, int bx, int by) {
        int cx = bx + 10;
        int top = by + 4;
        int c = 0xFFFFFFFF;
        int dim = 0xFFD0D8E4;
        // Top diamond (solid)
        g.fill(cx - 1, top, cx + 1, top + 1, c);
        g.fill(cx - 3, top + 1, cx + 3, top + 2, c);
        g.fill(cx - 5, top + 2, cx + 5, top + 3, c);
        g.fill(cx - 3, top + 3, cx + 3, top + 4, c);
        g.fill(cx - 1, top + 4, cx + 1, top + 5, c);
        // Middle layer chevron
        g.fill(cx - 5, top + 6, cx - 2, top + 7, dim);
        g.fill(cx + 2, top + 6, cx + 5, top + 7, dim);
        g.fill(cx - 3, top + 7, cx + 3, top + 8, dim);
        g.fill(cx - 1, top + 8, cx + 1, top + 9, dim);
        // Bottom layer chevron
        g.fill(cx - 5, top + 9, cx - 2, top + 10, dim);
        g.fill(cx + 2, top + 9, cx + 5, top + 10, dim);
        g.fill(cx - 3, top + 10, cx + 3, top + 11, dim);
        g.fill(cx - 1, top + 11, cx + 1, top + 12, dim);
    }

    @Inject(method = "withClaim(Ljava/util/List;II)Ljava/util/List;", at = @At("RETURN"), cancellable = true, remap = false, require = 0)
    private static void der$appendDwellTooltip(
        List<FormattedCharSequence> lines,
        int x,
        int z,
        CallbackInfoReturnable<List<FormattedCharSequence>> cir
    ) {
        if (!WayfarerClientConfig.get().heatmapEnabled) {
            return;
        }
        ExploredChunkStore store = ExploredChunkStore.active();
        if (store == null) {
            return;
        }
        int seconds = store.dwellSeconds(x >> 4, z >> 4);
        if (seconds <= 0) {
            return;
        }

        Component line;
        int totalMinutes = seconds / 60;
        if (totalMinutes < 1) {
            line = Component.translatable("diorama.map.dwell_less_min");
        } else if (totalMinutes < 60) {
            line = Component.translatable("diorama.map.dwell_min", totalMinutes);
        } else {
            int hours = totalMinutes / 60;
            int mins = totalMinutes % 60;
            line = Component.translatable("diorama.map.dwell_hour_min", hours, mins);
        }

        List<FormattedCharSequence> existing = cir.getReturnValue();
        List<FormattedCharSequence> updated = new ArrayList<>(existing);
        updated.add(line.copy().withStyle(ChatFormatting.GOLD).getVisualOrderText());
        cir.setReturnValue(updated);
    }
}
