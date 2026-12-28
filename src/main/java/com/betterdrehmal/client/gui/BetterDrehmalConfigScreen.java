package com.betterdrehmal.client.gui;

import com.betterdrehmal.BetterDrehmalClient;
import com.betterdrehmal.config.ClientConfig;
import com.betterdrehmal.config.CommonConfig;
import com.betterdrehmal.network.ModPackets;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.List;

/**
 * Celestial bronze-and-slate categorized configuration screen for Better Drehmal.
 * Groups options into 3 clean cards with hover tooltips and live server-config sync.
 */
public class BetterDrehmalConfigScreen extends Screen {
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

    public BetterDrehmalConfigScreen(Screen parent) {
        super(Text.translatable("config.better_drehmal.title"));
        this.parent = parent;
        ClientConfig cc = ClientConfig.get();
        this.spoilerMode = cc.uncompletedSpoilerMode;
        this.revealLockedIcons = cc.revealLockedIcons;
        this.coordMode = cc.coordinateDisplayMode;
        this.showLocation = cc.showFoundLocation;
        this.showInvBtn = cc.showInventoryButton;
        this.showPauseBtn = cc.showPauseMenuButton;

        if (BetterDrehmalClient.isInWorld() && BetterDrehmalClient.isServerHasMod()) {
            this.srvCodex = BetterDrehmalClient.isServerCodexEnabled();
            this.srvRadar = BetterDrehmalClient.isServerLoreRadarEnabled();
            this.srvReroll = BetterDrehmalClient.isServerTradeRerollEnabled();
            this.canEditServer = BetterDrehmalClient.canEditServerConfig();
        } else {
            CommonConfig sc = CommonConfig.get();
            this.srvCodex = sc.codex.enabled;
            this.srvRadar = sc.loreRadar.enabled;
            this.srvReroll = sc.villagerReroll.enabled;
            this.canEditServer = !BetterDrehmalClient.isInWorld();
        }
    }

    @Override
    protected void init() {
        clearChildren();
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
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        renderBackground(ctx);

        // Outer celestial bronze-and-slate frame
        UiStyle.drawOrnateCard(ctx, winX, winY, winW, winH, 0xFF131B2A, 0xFF0A0F19, 0xFFC8A054, 0xFF7BE8FF);
        // Header strip
        ctx.fillGradient(winX + 2, winY + 2, winX + winW - 2, winY + 21, 0xFF1D2C40, 0xFF121C2B);
        ctx.fill(winX + 2, winY + 21, winX + winW - 2, winY + 22, 0x88C8A054);
        ctx.drawCenteredTextWithShadow(textRenderer, "✦ " + this.title.getString(), winX + winW / 2, winY + 8, 0xFFFCE8A6);

        String hoveredTipKey = null;

        // ============================================================
        // CARD 1: Spoiler & Exploration Hints (4 rows)
        // ============================================================
        UiStyle.drawOrnateCard(ctx, cardX, card1Y, cardW, 83, 0xFF141D2D, 0xFF0D1420, 0xFF6B5434, 0xFFE2BC6C);
        ctx.drawTextWithShadow(textRenderer, "◈ 防剧透与探索提示", cardX + 8, card1Y + 5, 0xFF7BE8FF);
        ctx.fill(cardX + 7, card1Y + 15, cardX + cardW - 7, card1Y + 16, 0x446B5434);

        int r1y = card1Y + 19;
        if (drawOptionRow(ctx, cardX + 8, r1y, cardW - 16, 14,
                Text.translatable("config.better_drehmal.spoiler_mode").getString(),
                spoilerShortValue(), !"NONE".equals(spoilerMode), true, mouseX, mouseY)) {
            hoveredTipKey = "config.better_drehmal.tooltip.spoiler_mode";
        }
        if (drawOptionRow(ctx, cardX + 8, r1y + 16, cardW - 16, 14,
                Text.translatable("config.better_drehmal.reveal_locked_icons").getString(),
                boolShort(revealLockedIcons), revealLockedIcons, true, mouseX, mouseY)) {
            hoveredTipKey = "config.better_drehmal.tooltip.reveal_locked_icons";
        }
        if (drawOptionRow(ctx, cardX + 8, r1y + 32, cardW - 16, 14,
                Text.translatable("config.better_drehmal.coord_mode").getString(),
                coordShortValue(), !"HIDDEN".equals(coordMode), true, mouseX, mouseY)) {
            hoveredTipKey = "config.better_drehmal.tooltip.coord_mode";
        }
        if (drawOptionRow(ctx, cardX + 8, r1y + 48, cardW - 16, 14,
                Text.translatable("config.better_drehmal.show_location").getString(),
                boolShort(showLocation), showLocation, true, mouseX, mouseY)) {
            hoveredTipKey = "config.better_drehmal.tooltip.show_location";
        }

        // ============================================================
        // CARD 2: UI Shortcut Buttons (2-column compact row)
        // ============================================================
        UiStyle.drawOrnateCard(ctx, cardX, card2Y, cardW, 37, 0xFF141D2D, 0xFF0D1420, 0xFF6B5434, 0xFFE2BC6C);
        ctx.drawTextWithShadow(textRenderer, "◈ 界面快捷入口", cardX + 8, card2Y + 5, 0xFF7BE8FF);
        ctx.fill(cardX + 7, card2Y + 15, cardX + cardW - 7, card2Y + 16, 0x446B5434);

        int halfW = (cardW - 22) / 2;
        int r2y = card2Y + 19;
        if (drawCompactToggle(ctx, cardX + 8, r2y, halfW, 14,
                Text.translatable("config.better_drehmal.show_inv_btn").getString(), showInvBtn, true, mouseX, mouseY)) {
            hoveredTipKey = "config.better_drehmal.tooltip.show_inv_btn";
        }
        if (drawCompactToggle(ctx, cardX + 8 + halfW + 6, r2y, halfW, 14,
                Text.translatable("config.better_drehmal.show_pause_btn").getString(), showPauseBtn, true, mouseX, mouseY)) {
            hoveredTipKey = "config.better_drehmal.tooltip.show_pause_btn";
        }

        // ============================================================
        // CARD 3: Server Module Switches (3 rows)
        // ============================================================
        UiStyle.drawOrnateCard(ctx, cardX, card3Y, cardW, 67, 0xFF141D2D, 0xFF0D1420, 0xFF6B5434, 0xFFE2BC6C);
        ctx.drawTextWithShadow(textRenderer, "◈ 服务端模块开关", cardX + 8, card3Y + 5, 0xFFFCE8A6);
        if (!canEditServer) {
            Text ro = Text.translatable("config.better_drehmal.server_readonly");
            ctx.drawTextWithShadow(textRenderer, ro, cardX + cardW - 8 - textRenderer.getWidth(ro), card3Y + 5, 0xFF9AA8BE);
        }
        ctx.fill(cardX + 7, card3Y + 15, cardX + cardW - 7, card3Y + 16, 0x446B5434);

        int r3y = card3Y + 19;
        if (drawOptionRow(ctx, cardX + 8, r3y, cardW - 16, 14,
                Text.translatable("config.better_drehmal.server.codex").getString(),
                boolShort(srvCodex), srvCodex, canEditServer, mouseX, mouseY)) {
            hoveredTipKey = "config.better_drehmal.tooltip.server.codex";
        }
        if (drawOptionRow(ctx, cardX + 8, r3y + 16, cardW - 16, 14,
                Text.translatable("config.better_drehmal.server.radar").getString(),
                boolShort(srvRadar), srvRadar, canEditServer, mouseX, mouseY)) {
            hoveredTipKey = "config.better_drehmal.tooltip.server.radar";
        }
        if (drawOptionRow(ctx, cardX + 8, r3y + 32, cardW - 16, 14,
                Text.translatable("config.better_drehmal.server.reroll").getString(),
                boolShort(srvReroll), srvReroll, canEditServer, mouseX, mouseY)) {
            hoveredTipKey = "config.better_drehmal.tooltip.server.reroll";
        }

        // Bottom Save & Cancel buttons
        int btnY = winY + winH - 22;
        int btnW = 88;
        int saveX = winX + winW / 2 - btnW - 6;
        int cancelX = winX + winW / 2 + 6;
        drawActionButton(ctx, saveX, btnY, btnW, 16, Text.translatable("config.better_drehmal.save").getString(), true, mouseX, mouseY);
        drawActionButton(ctx, cancelX, btnY, btnW, 16, Text.translatable("config.better_drehmal.cancel").getString(), false, mouseX, mouseY);

        super.render(ctx, mouseX, mouseY, delta);

        // Hover tooltip
        if (hoveredTipKey != null) {
            List<OrderedText> wrapped = new ArrayList<>();
            String raw = Text.translatable(hoveredTipKey).getString();
            for (String line : raw.split("\n")) {
                wrapped.addAll(textRenderer.wrapLines(Text.literal(line), 210));
            }
            ctx.drawOrderedTooltip(textRenderer, wrapped, mouseX, mouseY);
        }
    }

    private boolean drawOptionRow(DrawContext ctx, int x, int y, int w, int h,
                                  String label, String value, boolean on, boolean editable, int mx, int my) {
        boolean hov = inBox(mx, my, x, y, w, h);
        ctx.fill(x, y, x + w, y + h, hov ? 0xFF1C273A : 0xFF101724);
        ctx.drawBorder(x, y, w, h, hov ? 0x88C8A054 : 0x334A5568);
        ctx.drawTextWithShadow(textRenderer, label, x + 6, y + (h - 8) / 2, editable ? 0xFFE8DEC8 : 0xFF7D8A9E);

        int pillW = Math.max(54, textRenderer.getWidth(value) + 12);
        int pillX = x + w - pillW - 2;
        int pillY = y + 1;
        int pillH = h - 2;
        UiStyle.drawMiniButton(ctx, pillX, pillY, pillW, pillH, on && editable, hov && editable, false);
        int valCol = !editable ? 0xFF7A879C : (on ? 0xFF7BE8FF : 0xFFB8C4D4);
        ctx.drawCenteredTextWithShadow(textRenderer, value, pillX + pillW / 2, pillY + (pillH - 8) / 2, valCol);
        return hov;
    }

    private boolean drawCompactToggle(DrawContext ctx, int x, int y, int w, int h,
                                      String label, boolean on, boolean editable, int mx, int my) {
        boolean hov = inBox(mx, my, x, y, w, h);
        UiStyle.drawMiniButton(ctx, x, y, w, h, on && editable, hov && editable, false);
        String txt = textRenderer.trimToWidth(label + ": " + boolShort(on), w - 8);
        ctx.drawCenteredTextWithShadow(textRenderer, txt, x + w / 2, y + (h - 8) / 2, on ? 0xFFFCE8A6 : 0xFFC8D2E0);
        return hov;
    }

    private void drawActionButton(DrawContext ctx, int x, int y, int w, int h, String label, boolean primary, int mx, int my) {
        boolean hov = inBox(mx, my, x, y, w, h);
        UiStyle.drawMiniButton(ctx, x, y, w, h, primary, hov, false);
        ctx.drawCenteredTextWithShadow(textRenderer, label, x + w / 2, y + (h - 8) / 2, primary ? 0xFFFCE8A6 : 0xFFE6EDF5);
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
            if (this.client != null) this.client.setScreen(parent);
            return true;
        }
        return false;
    }

    private void saveAndClose() {
        ClientConfig cc = ClientConfig.get();
        cc.uncompletedSpoilerMode = spoilerMode;
        cc.revealLockedIcons = revealLockedIcons;
        cc.coordinateDisplayMode = coordMode;
        cc.showFoundLocation = showLocation;
        cc.showInventoryButton = showInvBtn;
        cc.showPauseMenuButton = showPauseBtn;
        ClientConfig.save();

        if (canEditServer) {
            if (BetterDrehmalClient.isInWorld() && BetterDrehmalClient.isServerHasMod()) {
                PacketByteBuf buf = PacketByteBufs.create();
                buf.writeBoolean(srvCodex);
                buf.writeBoolean(srvRadar);
                buf.writeBoolean(srvReroll);
                ClientPlayNetworking.send(ModPackets.C2S_UPDATE_SERVER_CONFIG, buf);
            } else {
                CommonConfig sc = CommonConfig.get();
                sc.codex.enabled = srvCodex;
                sc.loreRadar.enabled = srvRadar;
                sc.villagerReroll.enabled = srvReroll;
                CommonConfig.save();
            }
        }
        if (this.client != null) this.client.setScreen(parent);
    }

    private String spoilerShortValue() {
        String key = switch (spoilerMode) {
            case "HINT" -> "config.better_drehmal.spoiler.hint";
            case "GUIDE" -> "config.better_drehmal.spoiler.guide";
            default -> "config.better_drehmal.spoiler.none";
        };
        return Text.translatable(key).getString();
    }

    private String coordShortValue() {
        String key = "FOUND_ONLY".equals(coordMode)
                ? "config.better_drehmal.coord.found_only"
                : "config.better_drehmal.coord.hidden";
        return Text.translatable(key).getString();
    }

    private String boolShort(boolean val) {
        return Text.translatable(val ? "config.better_drehmal.on" : "config.better_drehmal.off").getString();
    }

    private boolean inBox(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }

    @Override
    public void close() {
        if (this.client != null) this.client.setScreen(parent);
    }
}
