package com.betterdrehmal.client.gui;

import com.betterdrehmal.network.ModPackets;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.text.Text;

import java.util.List;

/**
 * Bronze-and-slate side panel attached to the right of MerchantScreen.
 * Lets players pick a Chinese enchantment preset, type a keyword, set a max emerald cap,
 * and reroll once or auto-reroll safely on the server.
 */
public class VillagerRerollPanel {
    public record Preset(String label, String enchantId, int minLevel) {}

    private static final List<Preset> PRESETS = List.of(
            new Preset("不限 (任意物品)", "", 1),
            new Preset("经验修补", "minecraft:mending", 1),
            new Preset("精准采集", "minecraft:silk_touch", 1),
            new Preset("时运 III", "minecraft:fortune", 3),
            new Preset("效率 V", "minecraft:efficiency", 5),
            new Preset("耐久 III", "minecraft:unbreaking", 3),
            new Preset("锋利 V", "minecraft:sharpness", 5),
            new Preset("保护 IV", "minecraft:protection", 4),
            new Preset("抢夺 III", "minecraft:looting", 3),
            new Preset("无限", "minecraft:infinity", 1),
            new Preset("力量 V", "minecraft:power", 5),
            new Preset("摔落保护 IV", "minecraft:feather_falling", 4),
            new Preset("深海探索者 III", "minecraft:depth_strider", 3),
            new Preset("水下呼吸 III", "minecraft:respiration", 3),
            new Preset("水下速掘", "minecraft:aqua_affinity", 1),
            new Preset("横扫之刃 III", "minecraft:sweeping", 3),
            new Preset("引雷", "minecraft:channeling", 1),
            new Preset("激流 III", "minecraft:riptide", 3),
            new Preset("忠诚 III", "minecraft:loyalty", 3),
            new Preset("快速装填 III", "minecraft:quick_charge", 3),
            new Preset("多重射击", "minecraft:multishot", 1)
    );

    private static int selectedPresetIdx = 0;
    private static double presetScrollTarget = 0.0;
    private static double presetScrollPx = 0.0;
    private static long lastRenderNs = 0L;
    private static int maxEmeralds = 0; // 0 = unlimited
    private static String savedKeyword = "";
    private static String statusText = "";
    private static int statusColor = 0xFF8CE2F5;
    private static long statusExpireMs = 0L;

    private int x, y, w, h;
    private TextFieldWidget keywordBox;

    public static void onServerResult(boolean success, boolean matched, int attempts, String msg) {
        statusText = msg == null ? "" : msg;
        statusColor = !success ? 0xFFFF7A7A : (matched ? 0xFF7BE8FF : 0xFFF2D07A);
        statusExpireMs = System.currentTimeMillis() + 5000L;
    }

    public void init(TextRenderer tr, int merchantX, int merchantY, int merchantW, int merchantH, int screenW) {
        this.w = 114;
        this.h = Math.max(158, merchantH);
        this.x = Math.min(screenW - this.w - 4, merchantX + merchantW + 4);
        this.y = merchantY;

        this.keywordBox = new TextFieldWidget(tr, x + 6, y + 84, w - 12, 14, Text.literal("关键词"));
        this.keywordBox.setPlaceholder(Text.literal("关键词(如 钻石/修补)"));
        this.keywordBox.setMaxLength(48);
        this.keywordBox.setText(savedKeyword);
        this.keywordBox.setChangedListener(s -> savedKeyword = s);
    }

    public void render(DrawContext ctx, TextRenderer tr, int mouseX, int mouseY, float delta) {
        // Outer bronze-and-slate panel
        UiStyle.drawInsetPanel(ctx, x, y, w, h, 0xEE101724);
        ctx.drawCenteredTextWithShadow(tr, "✦ 交易刷新助手", x + w / 2, y + 5, 0xFFF5E6C4);
        ctx.fill(x + 6, y + 15, x + w - 6, y + 16, 0x66C29B52);

        // Preset list (4 visible rows, smooth pixel scrolling)
        int listX = x + 6;
        int listY = y + 19;
        int listW = w - 12;
        int rowH = 14;
        int visRows = 4;
        int listH = visRows * rowH + 2;
        double visPx = visRows * rowH;
        double totalPx = PRESETS.size() * (double) rowH;
        double maxScrollPx = Math.max(0.0, totalPx - visPx);
        presetScrollTarget = Math.max(0.0, Math.min(presetScrollTarget, maxScrollPx));

        long nowNs = System.nanoTime();
        double dt = lastRenderNs == 0L ? 0.016 : Math.min(0.05, Math.max(0.001, (nowNs - lastRenderNs) / 1_000_000_000.0));
        lastRenderNs = nowNs;
        double alpha = 1.0 - Math.exp(-16.0 * dt);
        presetScrollPx += (presetScrollTarget - presetScrollPx) * alpha;
        if (Math.abs(presetScrollTarget - presetScrollPx) < 0.2) presetScrollPx = presetScrollTarget;

        ctx.fill(listX, listY, listX + listW, listY + listH, 0xFF0A101A);
        ctx.drawBorder(listX, listY, listW, listH, 0xFF5A4830);

        int sbW = 5;
        int rowW = listW - sbW - 3;
        int firstIdx = Math.max(0, (int) Math.floor(presetScrollPx / rowH));
        int lastIdx = Math.min(PRESETS.size() - 1, (int) Math.ceil((presetScrollPx + visPx) / rowH));
        int scrollOff = (int) Math.round(presetScrollPx);

        ctx.enableScissor(listX + 1, listY + 1, listX + 1 + rowW, listY + listH - 1);
        for (int idx = firstIdx; idx <= lastIdx; idx++) {
            Preset p = PRESETS.get(idx);
            int ry = listY + 1 + idx * rowH - scrollOff;
            boolean sel = (idx == selectedPresetIdx);
            boolean hov = inBox(mouseX, mouseY, listX + 1, ry, rowW, rowH)
                    && mouseY >= listY + 1 && mouseY <= listY + listH - 1;
            ctx.fill(listX + 1, ry, listX + 1 + rowW, ry + rowH - 1, sel ? 0xFF1E445A : (hov ? 0xFF232C3C : 0xFF131A26));
            if (sel) ctx.drawBorder(listX + 1, ry, rowW, rowH - 1, 0xFFE2BC6C);
            ctx.drawTextWithShadow(tr, tr.trimToWidth(p.label(), rowW - 6), listX + 4, ry + 3, sel ? 0xFFFCE8A6 : 0xFFD2DCE8);
        }
        ctx.disableScissor();
        UiStyle.drawBronzeScrollbar(ctx, listX + listW - sbW - 1, listY + 1, sbW, listH - 2,
                presetScrollPx, maxScrollPx, visPx, totalPx, false, false);

        // Keyword search box
        if (keywordBox != null) {
            keywordBox.render(ctx, mouseX, mouseY, delta);
        }

        // Emerald max cost row: [- ]  [上限: 不限 / ≤20绿]  [+]
        int emY = y + 102;
        drawMiniBtn(ctx, tr, x + 6, emY, 16, 14, "-", false, mouseX, mouseY);
        String emLabel = maxEmeralds <= 0 ? "价格: 不限" : ("≤ " + maxEmeralds + " 绿宝石");
        ctx.fill(x + 24, emY, x + w - 24, emY + 14, 0xFF0B111C);
        ctx.drawBorder(x + 24, emY, w - 48, 14, 0xFF5A4830);
        ctx.drawCenteredTextWithShadow(tr, emLabel, x + w / 2, emY + 3, maxEmeralds > 0 ? 0xFF7BE8FF : 0xFFB8C4D4);
        drawMiniBtn(ctx, tr, x + w - 22, emY, 16, 14, "+", false, mouseX, mouseY);

        // Action buttons
        int btn1Y = y + 120;
        drawMiniBtn(ctx, tr, x + 6, btn1Y, w - 12, 15, "刷新一次", false, mouseX, mouseY);
        int btn2Y = y + 138;
        drawMiniBtn(ctx, tr, x + 6, btn2Y, w - 12, 15, "自动刷到目标", true, mouseX, mouseY);

        // Status feedback line at bottom
        if (!statusText.isEmpty() && System.currentTimeMillis() < statusExpireMs) {
            String trimmed = tr.trimToWidth(statusText, w - 10);
            ctx.drawCenteredTextWithShadow(tr, trimmed, x + w / 2, y + h - 11, statusColor);
        }
    }

    private void drawMiniBtn(DrawContext ctx, TextRenderer tr, int bx, int by, int bw, int bh, String label, boolean active, int mx, int my) {
        boolean hov = inBox(mx, my, bx, by, bw, bh);
        UiStyle.drawMiniButton(ctx, bx, by, bw, bh, active, hov, false);
        ctx.drawCenteredTextWithShadow(tr, label, bx + bw / 2, by + (bh - 8) / 2, 0xFFF5F8FC);
    }

    public boolean mouseClicked(double mx, double my, int button) {
        if (keywordBox != null) {
            boolean hitBox = inBox(mx, my, keywordBox.getX(), keywordBox.getY(), keywordBox.getWidth(), keywordBox.getHeight());
            keywordBox.setFocused(hitBox);
            if (hitBox && keywordBox.mouseClicked(mx, my, button)) return true;
        }
        if (!inBox(mx, my, x, y, w, h)) return false;

        int listX = x + 6;
        int listY = y + 19;
        int listW = w - 12;
        int rowH = 14;
        int visRows = 4;
        if (inBox(mx, my, listX + 1, listY + 1, listW - 8, visRows * rowH)) {
            int idx = (int) Math.floor((my - (listY + 1) + presetScrollPx) / rowH);
            if (idx >= 0 && idx < PRESETS.size()) {
                selectedPresetIdx = idx;
                return true;
            }
        }

        int emY = y + 102;
        if (inBox(mx, my, x + 6, emY, 16, 14)) {
            maxEmeralds = (maxEmeralds <= 0) ? 0 : Math.max(0, maxEmeralds - 2);
            return true;
        }
        if (inBox(mx, my, x + w - 22, emY, 16, 14)) {
            maxEmeralds = (maxEmeralds <= 0) ? 16 : Math.min(64, maxEmeralds + 2);
            return true;
        }
        if (inBox(mx, my, x + 24, emY, w - 48, 14)) {
            maxEmeralds = 0; // click center to reset unlimited
            return true;
        }

        if (inBox(mx, my, x + 6, y + 120, w - 12, 15)) {
            sendRerollRequest(false);
            return true;
        }
        if (inBox(mx, my, x + 6, y + 138, w - 12, 15)) {
            sendRerollRequest(true);
            return true;
        }
        return true;
    }

    public boolean mouseScrolled(double mx, double my, double amount) {
        if (inBox(mx, my, x + 6, y + 19, w - 12, 58)) {
            presetScrollTarget -= Math.signum(amount) * 20.0;
            return true;
        }
        return false;
    }

    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keywordBox != null && keywordBox.isFocused()) {
            if (keyCode == 256) { // Esc unfocuses keyword box first
                keywordBox.setFocused(false);
                return true;
            }
            return keywordBox.keyPressed(keyCode, scanCode, modifiers);
        }
        return false;
    }

    public boolean charTyped(char chr, int modifiers) {
        if (keywordBox != null && keywordBox.isFocused()) {
            return keywordBox.charTyped(chr, modifiers);
        }
        return false;
    }

    public boolean isTextFocused() {
        return keywordBox != null && keywordBox.isFocused();
    }

    private void sendRerollRequest(boolean autoMode) {
        if (!ClientPlayNetworking.canSend(ModPackets.C2S_REROLL_TRADES)) return;
        Preset p = PRESETS.get(Math.max(0, Math.min(selectedPresetIdx, PRESETS.size() - 1)));
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeBoolean(autoMode);
        buf.writeString(p.enchantId(), 128);
        buf.writeInt(p.minLevel());
        buf.writeString(keywordBox == null ? "" : keywordBox.getText().trim(), 64);
        buf.writeInt(maxEmeralds);
        ClientPlayNetworking.send(ModPackets.C2S_REROLL_TRADES, buf);
        if (MinecraftClient.getInstance().player != null) {
            statusText = autoMode ? "正在自动刷新..." : "刷新中...";
            statusColor = 0xFFD2C8B4;
            statusExpireMs = System.currentTimeMillis() + 2000L;
        }
    }

    private boolean inBox(double mx, double my, int bx, int by, int bw, int bh) {
        return mx >= bx && mx <= bx + bw && my >= by && my <= by + bh;
    }
}
