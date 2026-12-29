package dev.wayfareratlas.codex.client;

import dev.wayfareratlas.WayfarerAtlasClientMod;
import dev.wayfareratlas.config.WayfarerClientConfig;
import dev.wayfareratlas.config.WayfarerServerConfig;
import dev.wayfareratlas.net.WayfarerPackets;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Celestial bronze-and-slate categorized configuration screen for Better Atlas.
 * Groups options into 3 clean cards with hover tooltips and live server-config sync.
 */
public class WayfarerConfigScreen extends Screen {
    private final Screen parent;

    private String spoilerMode;
    private boolean revealLockedIcons;
    private String coordMode;
    private boolean showLocation;
    private boolean showInvBtn;
    private boolean showPauseBtn;

    private boolean srvCodex;
    private boolean srvRadar;
    private boolean srvReroll;
    private boolean canEditServer;

    // Layout bounds
    private int winX, winY, winW, winH;
    private int card1Y, card2Y, card3Y;
    private int cardX, cardW;

    public WayfarerConfigScreen(Screen parent) {
        super(Component.translatable("config.wayfarer_atlas.title"));
        this.parent = parent;
        WayfarerClientConfig cc = WayfarerClientConfig.get();
        this.spoilerMode = cc.uncompletedSpoilerMode;
        this.revealLockedIcons = cc.revealLockedIcons;
        this.coordMode = cc.coordinateDisplayMode;
        this.showLocation = cc.showFoundLocation;
        this.showInvBtn = cc.showInventoryButton;
        this.showPauseBtn = cc.showPauseMenuButton;

        if (WayfarerAtlasClientMod.isInWorld() && WayfarerAtlasClientMod.isServerHasMod()) {
            this.srvCodex = WayfarerAtlasClientMod.isServerCodexEnabled();
            this.srvRadar = WayfarerAtlasClientMod.isServerLoreRadarEnabled();
            this.srvReroll = WayfarerAtlasClientMod.isServerTradeRerollEnabled();
            this.canEditServer = WayfarerAtlasClientMod.canEditServerConfig();
        } else {
            WayfarerServerConfig sc = WayfarerServerConfig.get();
            this.srvCodex = sc.codex.enabled;
            this.srvRadar = sc.loreRadar.enabled;
            this.srvReroll = sc.villagerReroll.enabled;
            this.canEditServer = !WayfarerAtlasClientMod.isInWorld();
        }
    }

    @Override
    protected void init() {
        clearWidgets();
        this.winW = Math.min(344, this.width - 20);
        this.winH = Math.min(248, this.height - 12);
        this.winX = (this.width - this.winW) / 2;
        this.winY = (this.height - this.winH) / 2;
        this.cardX = winX + 10;
        this.cardW = winW - 20;
        this.card1Y = winY + 25;
        this.card2Y = card1Y + 87;
        this.card3Y = card2Y + 41;
    }

    @Override
    public void render(GuiGraphics ctx, int mouseX, int mouseY, float delta) {
        renderBackground(ctx);

        // Outer celestial bronze-and-slate frame
        UiStyle.drawOrnateCard(ctx, winX, winY, winW, winH, 0xFF131B2A, 0xFF0A0F19, 0xFFC8A054, 0xFF7BE8FF);
        // Header strip
        ctx.fillGradient(winX + 2, winY + 2, winX + winW - 2, winY + 21, 0xFF1D2C40, 0xFF121C2B);
        ctx.fill(winX + 2, winY + 21, winX + winW - 2, winY + 22, 0x88C8A054);
        ctx.drawCenteredString(font, "✦ " + this.title.getString(), winX + winW / 2, winY + 8, 0xFFFCE8A6);

        String hoveredTipKey = null;

        // ============================================================
        // CARD 1: Spoiler & Exploration Hints (4 rows)
        // ============================================================
        UiStyle.drawOrnateCard(ctx, cardX, card1Y, cardW, 83, 0xFF141D2D, 0xFF0D1420, 0xFF6B5434, 0xFFE2BC6C);
        ctx.drawString(font, "◈ 防剧透与探索提示", cardX + 8, card1Y + 5, 0xFF7BE8FF, true);
        ctx.fill(cardX + 7, card1Y + 15, cardX + cardW - 7, card1Y + 16, 0x446B5434);

        int r1y = card1Y + 19;
        if (drawOptionRow(ctx, cardX + 8, r1y, cardW - 16, 14,
                Component.translatable("config.wayfarer_atlas.spoiler_mode").getString(),
                spoilerShortValue(), !"NONE".equals(spoilerMode), true, mouseX, mouseY)) {
            hoveredTipKey = "config.wayfarer_atlas.tooltip.spoiler_mode";
        }
        if (drawOptionRow(ctx, cardX + 8, r1y + 16, cardW - 16, 14,
                Component.translatable("config.wayfarer_atlas.reveal_locked_icons").getString(),
                boolShort(revealLockedIcons), revealLockedIcons, true, mouseX, mouseY)) {
            hoveredTipKey = "config.wayfarer_atlas.tooltip.reveal_locked_icons";
        }
        if (drawOptionRow(ctx, cardX + 8, r1y + 32, cardW - 16, 14,
                Component.translatable("config.wayfarer_atlas.coord_mode").getString(),
                coordShortValue(), !"HIDDEN".equals(coordMode), true, mouseX, mouseY)) {
            hoveredTipKey = "config.wayfarer_atlas.tooltip.coord_mode";
        }
        if (drawOptionRow(ctx, cardX + 8, r1y + 48, cardW - 16, 14,
                Component.translatable("config.wayfarer_atlas.show_location").getString(),
                boolShort(showLocation), showLocation, true, mouseX, mouseY)) {
            hoveredTipKey = "config.wayfarer_atlas.tooltip.show_location";
        }

        // ============================================================
        // CARD 2: UI Shortcut Buttons (2-column compact row)
        // ============================================================
        UiStyle.drawOrnateCard(ctx, cardX, card2Y, cardW, 37, 0xFF141D2D, 0xFF0D1420, 0xFF6B5434, 0xFFE2BC6C);
        ctx.drawString(font, "◈ 界面快捷入口", cardX + 8, card2Y + 5, 0xFF7BE8FF, true);
        ctx.fill(cardX + 7, card2Y + 15, cardX + cardW - 7, card2Y + 16, 0x446B5434);

        int halfW = (cardW - 22) / 2;
        int r2y = card2Y + 19;
        if (drawCompactToggle(ctx, cardX + 8, r2y, halfW, 14,
                Component.translatable("config.wayfarer_atlas.show_inv_btn").getString(), showInvBtn, true, mouseX, mouseY)) {
            hoveredTipKey = "config.wayfarer_atlas.tooltip.show_inv_btn";
        }
        if (drawCompactToggle(ctx, cardX + 8 + halfW + 6, r2y, halfW, 14,
                Component.translatable("config.wayfarer_atlas.show_pause_btn").getString(), showPauseBtn, true, mouseX, mouseY)) {
            hoveredTipKey = "config.wayfarer_atlas.tooltip.show_pause_btn";
        }

        // ============================================================
        // CARD 3: Server Module Switches (3 rows)
        // ============================================================
        UiStyle.drawOrnateCard(ctx, cardX, card3Y, cardW, 67, 0xFF141D2D, 0xFF0D1420, 0xFF6B5434, 0xFFE2BC6C);
        ctx.drawString(font, "◈ 服务端模块开关", cardX + 8, card3Y + 5, 0xFFFCE8A6, true);
        if (!canEditServer) {
            Component ro = Component.translatable("config.wayfarer_atlas.server_readonly");
            ctx.drawString(font, ro, cardX + cardW - 8 - font.width(ro), card3Y + 5, 0xFF9AA8BE, true);
        }
        ctx.fill(cardX + 7, card3Y + 15, cardX + cardW - 7, card3Y + 16, 0x446B5434);

        int r3y = card3Y + 19;
        if (drawOptionRow(ctx, cardX + 8, r3y, cardW - 16, 14,
                Component.translatable("config.wayfarer_atlas.server.codex").getString(),
                boolShort(srvCodex), srvCodex, canEditServer, mouseX, mouseY)) {
            hoveredTipKey = "config.wayfarer_atlas.tooltip.server.codex";
        }
        if (drawOptionRow(ctx, cardX + 8, r3y + 16, cardW - 16, 14,
                Component.translatable("config.wayfarer_atlas.server.radar").getString(),
                boolShort(srvRadar), srvRadar, canEditServer, mouseX, mouseY)) {
            hoveredTipKey = "config.wayfarer_atlas.tooltip.server.radar";
        }
        if (drawOptionRow(ctx, cardX + 8, r3y + 32, cardW - 16, 14,
                Component.translatable("config.wayfarer_atlas.server.reroll").getString(),
                boolShort(srvReroll), srvReroll, canEditServer, mouseX, mouseY)) {
            hoveredTipKey = "config.wayfarer_atlas.tooltip.server.reroll";
        }

        // Bottom Save & Cancel buttons
        int btnY = winY + winH - 22;
        int btnW = 88;
        int saveX = winX + winW / 2 - btnW - 6;
        int cancelX = winX + winW / 2 + 6;
        drawActionButton(ctx, saveX, btnY, btnW, 16, Component.translatable("config.wayfarer_atlas.save").getString(), true, mouseX, mouseY);
        drawActionButton(ctx, cancelX, btnY, btnW, 16, Component.translatable("config.wayfarer_atlas.cancel").getString(), false, mouseX, mouseY);

        super.render(ctx, mouseX, mouseY, delta);

        // Hover tooltip
        if (hoveredTipKey != null) {
            List<FormattedCharSequence> wrapped = new ArrayList<>();
            String raw = Component.translatable(hoveredTipKey).getString();
            for (String line : raw.split("\n")) {
                wrapped.addAll(font.split(Component.literal(line), 210));
            }
            ctx.renderTooltip(font, wrapped, mouseX, mouseY);
        }
    }

    private boolean drawOptionRow(GuiGraphics ctx, int x, int y, int w, int h,
                                  String label, String value, boolean on, boolean editable, int mx, int my) {
        boolean hov = inBox(mx, my, x, y, w, h);
        ctx.fill(x, y, x + w, y + h, hov ? 0xFF1C273A : 0xFF101724);
        ctx.renderOutline(x, y, w, h, hov ? 0x88C8A054 : 0x334A5568);
        ctx.drawString(font, label, x + 6, y + (h - 8) / 2, editable ? 0xFFE8DEC8 : 0xFF7D8A9E, true);

        int pillW = Math.max(54, font.width(value) + 12);
        int pillX = x + w - pillW - 2;
        int pillY = y + 1;
        int pillH = h - 2;
        UiStyle.drawMiniButton(ctx, pillX, pillY, pillW, pillH, on && editable, hov && editable, false);
        int valCol = !editable ? 0xFF7A879C : (on ? 0xFF7BE8FF : 0xFFB8C4D4);
        ctx.drawCenteredString(font, value, pillX + pillW / 2, pillY + (pillH - 8) / 2, valCol);
        return hov;
    }

    private boolean drawCompactToggle(GuiGraphics ctx, int x, int y, int w, int h,
                                      String label, boolean on, boolean editable, int mx, int my) {
        boolean hov = inBox(mx, my, x, y, w, h);
        UiStyle.drawMiniButton(ctx, x, y, w, h, on && editable, hov && editable, false);
        String txt = font.plainSubstrByWidth(label + ": " + boolShort(on), w - 8);
        ctx.drawCenteredString(font, txt, x + w / 2, y + (h - 8) / 2, on ? 0xFFFCE8A6 : 0xFFC8D2E0);
        return hov;
    }

    private void drawActionButton(GuiGraphics ctx, int x, int y, int w, int h, String label, boolean primary, int mx, int my) {
        boolean hov = inBox(mx, my, x, y, w, h);
        UiStyle.drawMiniButton(ctx, x, y, w, h, primary, hov, false);
        ctx.drawCenteredString(font, label, x + w / 2, y + (h - 8) / 2, primary ? 0xFFFCE8A6 : 0xFFE6EDF5);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (super.mouseClicked(mx, my, button)) return true;

        int r1y = card1Y + 19;
        if (inBox(mx, my, cardX + 8, r1y, cardW - 16, 14)) {
            spoilerMode = switch (spoilerMode) {
                case "NONE" -> "HINT";
                case "HINT" -> "GUIDE";
                default -> "NONE";
            };
            return true;
        }
        if (inBox(mx, my, cardX + 8, r1y + 16, cardW - 16, 14)) {
            revealLockedIcons = !revealLockedIcons;
            return true;
        }
        if (inBox(mx, my, cardX + 8, r1y + 32, cardW - 16, 14)) {
            coordMode = "HIDDEN".equals(coordMode) ? "FOUND_ONLY" : "HIDDEN";
            return true;
        }
        if (inBox(mx, my, cardX + 8, r1y + 48, cardW - 16, 14)) {
            showLocation = !showLocation;
            return true;
        }

        int halfW = (cardW - 22) / 2;
        int r2y = card2Y + 19;
        if (inBox(mx, my, cardX + 8, r2y, halfW, 14)) {
            showInvBtn = !showInvBtn;
            return true;
        }
        if (inBox(mx, my, cardX + 8 + halfW + 6, r2y, halfW, 14)) {
            showPauseBtn = !showPauseBtn;
            return true;
        }

        if (canEditServer) {
            int r3y = card3Y + 19;
            if (inBox(mx, my, cardX + 8, r3y, cardW - 16, 14)) { srvCodex = !srvCodex; return true; }
            if (inBox(mx, my, cardX + 8, r3y + 16, cardW - 16, 14)) { srvRadar = !srvRadar; return true; }
            if (inBox(mx, my, cardX + 8, r3y + 32, cardW - 16, 14)) { srvReroll = !srvReroll; return true; }
        }

        int btnY = winY + winH - 22;
        int btnW = 88;
        int saveX = winX + winW / 2 - btnW - 6;
        int cancelX = winX + winW / 2 + 6;
        if (inBox(mx, my, saveX, btnY, btnW, 16)) {
            saveAndClose();
            return true;
        }
        if (inBox(mx, my, cancelX, btnY, btnW, 16)) {
            if (this.minecraft != null) this.minecraft.setScreen(parent);
            return true;
        }
        return false;
    }

    private void saveAndClose() {
        WayfarerClientConfig cc = WayfarerClientConfig.get();
        cc.uncompletedSpoilerMode = spoilerMode;
        cc.revealLockedIcons = revealLockedIcons;
        cc.coordinateDisplayMode = coordMode;
        cc.showFoundLocation = showLocation;
        cc.showInventoryButton = showInvBtn;
        cc.showPauseMenuButton = showPauseBtn;
        WayfarerClientConfig.save();

        if (canEditServer) {
            if (WayfarerAtlasClientMod.isInWorld() && WayfarerAtlasClientMod.isServerHasMod()) {
                FriendlyByteBuf buf = PacketByteBufs.create();
                buf.writeBoolean(srvCodex);
                buf.writeBoolean(srvRadar);
                buf.writeBoolean(srvReroll);
                ClientPlayNetworking.send(WayfarerPackets.C2S_UPDATE_SERVER_CONFIG, buf);
            } else {
                WayfarerServerConfig sc = WayfarerServerConfig.get();
                sc.codex.enabled = srvCodex;
                sc.loreRadar.enabled = srvRadar;
                sc.villagerReroll.enabled = srvReroll;
                WayfarerServerConfig.save();
            }
        }
        if (this.minecraft != null) this.minecraft.setScreen(parent);
    }

    private String spoilerShortValue() {
        String key = switch (spoilerMode) {
            case "HINT" -> "config.wayfarer_atlas.spoiler.hint";
            case "GUIDE" -> "config.wayfarer_atlas.spoiler.guide";
            default -> "config.wayfarer_atlas.spoiler.none";
        };
        return Component.translatable(key).getString();
    }

    private String coordShortValue() {
        String key = "FOUND_ONLY".equals(coordMode)
                ? "config.wayfarer_atlas.coord.found_only"
                : "config.wayfarer_atlas.coord.hidden";
        return Component.translatable(key).getString();
    }

    private String boolShort(boolean val) {
        return Component.translatable(val ? "config.wayfarer_atlas.on" : "config.wayfarer_atlas.off").getString();
    }

    private boolean inBox(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }

    @Override
    public void onClose() {
        if (this.minecraft != null) this.minecraft.setScreen(parent);
    }
}
