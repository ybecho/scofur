package com.betterdrehmal.client.gui;

import com.betterdrehmal.BetterDrehmalClient;
import com.betterdrehmal.config.ClientConfig;
import com.betterdrehmal.network.ModPackets;
import com.google.gson.Gson;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.sound.SoundEvents;

public class VillagerRerollPanel {
    private static final Gson GSON = new Gson();

    private final int syncId;
    private final int x, y, w, h;

    private boolean allowed = true;
    private boolean autoRunning = false;
    private boolean locked = false;
    private int rerollCount = 0;
    private int tickCooldown = 0;
    private String statusText = "等待操作";

    public VillagerRerollPanel(int syncId, int x, int y, int w, int h) {
        this.syncId = syncId;
        this.x = x;
        this.y = y;
        this.w = w;
        this.h = h;
        requestStatus();
    }

    private void requestStatus() {
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeInt(syncId);
        ClientPlayNetworking.send(ModPackets.C2S_MERCHANT_STATUS_REQ, buf);
    }

    public void tick() {
        if (!autoRunning || locked || !allowed) return;
        if (tickCooldown > 0) {
            tickCooldown--;
            return;
        }
        if (rerollCount >= BetterDrehmalClient.getServerMaxRerolls()) {
            autoRunning = false;
            statusText = "已达刷新上限";
            return;
        }
        sendReroll();
        tickCooldown = Math.max(2, BetterDrehmalClient.getServerRerollInterval());
    }

    private void sendReroll() {
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeInt(syncId);
        buf.writeBoolean(ClientConfig.get().autoBuyToLock);
        buf.writeString(GSON.toJson(ClientConfig.get().villagerRules), 65536);
        ClientPlayNetworking.send(ModPackets.C2S_REROLL_REQUEST, buf);
    }

    public void onServerResult(boolean success, boolean matched, int matchedIndex, boolean autoBought, String message) {
        this.statusText = message;
        if (!success) {
            this.allowed = false;
            this.autoRunning = false;
            return;
        }
        this.allowed = true;
        if (!"可刷新".equals(message)) {
            this.rerollCount++;
        }
        if (matched) {
            this.autoRunning = false;
            this.locked = true;
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc.player != null) {
                mc.player.playSound(SoundEvents.ENTITY_PLAYER_LEVELUP, 0.8f, 1.2f);
            }
        }
    }

    public void render(DrawContext context, TextRenderer tr, int mouseX, int mouseY) {
        context.fill(x, y, x + w, y + h, 0xFFC6C6C6);
        context.drawBorder(x, y, w, h, 0xFF373737);
        context.fill(x + 2, y + 2, x + w - 2, y + 20, 0xFF8B8B8B);
        context.drawCenteredTextWithShadow(tr, "交易刷新", x + w / 2, y + 7, 0xFFFFFFFF);

        String info = allowed ? ("已刷 " + rerollCount + " 次") : "固定商人已保护";
        context.drawText(tr, info, x + 8, y + 26, allowed ? 0xFF3F3F3F : 0xFFAA2222, false);

        int btn1Y = y + 40;
        int btn1Color = locked ? 0xFFB8860B : (autoRunning ? 0xFF993333 : 0xFF6B6B6B);
        String btn1Label = locked ? "已锁定 (点击解锁)" : (autoRunning ? "停止自动刷新" : "开始自动刷新");
        drawMiniButton(context, tr, x + 6, btn1Y, w - 12, 20, btn1Label, btn1Color, allowed, mouseX, mouseY);

        int btn2Y = y + 66;
        drawMiniButton(context, tr, x + 6, btn2Y, w - 12, 20, "单次刷新", 0xFF6B6B6B, allowed && !locked, mouseX, mouseY);

        int cbY = y + 94;
        boolean autoBuy = ClientConfig.get().autoBuyToLock;
        context.fill(x + 8, cbY, x + 18, cbY + 10, 0xFF2B2B2B);
        context.drawBorder(x + 8, cbY, 10, 10, 0xFF555555);
        if (autoBuy) {
            context.fill(x + 10, cbY + 2, x + 16, cbY + 8, 0xFF55CC55);
        }
        context.drawText(tr, "自动买1次锁死", x + 22, cbY + 1, 0xFF2B2B2B, false);

        int ruleY = y + 114;
        context.fill(x + 6, ruleY, x + w - 6, ruleY + 22, 0xFF9E9E9E);
        String ruleText = ClientConfig.get().villagerRules.isEmpty()
                ? "未配置规则"
                : ClientConfig.get().villagerRules.get(0).summaryLabel();
        if (tr.getWidth(ruleText) > w - 18) {
            ruleText = tr.trimToWidth(ruleText, w - 22) + "..";
        }
        context.drawText(tr, ruleText, x + 10, ruleY + 7, 0xFF1F1F1F, false);

        String st = tr.trimToWidth(statusText, w - 14);
        context.drawText(tr, st, x + 7, y + h - 16, 0xFF333333, false);
    }

    private void drawMiniButton(DrawContext ctx, TextRenderer tr, int bx, int by, int bw, int bh, String label, int bg, boolean enabled, int mx, int my) {
        boolean hover = enabled && mx >= bx && mx <= bx + bw && my >= by && my <= by + bh;
        int fill = !enabled ? 0xFF4A4A4A : (hover ? bg + 0x00151515 : bg);
        ctx.fill(bx, by, bx + bw, by + bh, fill);
        ctx.drawBorder(bx, by, bw, bh, 0xFF222222);
        ctx.drawCenteredTextWithShadow(tr, label, bx + bw / 2, by + 6, enabled ? 0xFFFFFFFF : 0xFF999999);
    }

    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button != 0) return false;
        if (mouseX < x || mouseX > x + w || mouseY < y || mouseY > y + h) return false;

        if (allowed && inRect(mouseX, mouseY, x + 6, y + 40, w - 12, 20)) {
            if (locked) {
                locked = false;
                statusText = "已解锁";
            } else {
                autoRunning = !autoRunning;
                statusText = autoRunning ? "自动刷新中..." : "已暂停";
            }
            return true;
        }
        if (allowed && !locked && inRect(mouseX, mouseY, x + 6, y + 66, w - 12, 20)) {
            autoRunning = false;
            sendReroll();
            return true;
        }
        if (inRect(mouseX, mouseY, x + 6, y + 92, w - 12, 14)) {
            ClientConfig.get().autoBuyToLock = !ClientConfig.get().autoBuyToLock;
            ClientConfig.save();
            return true;
        }
        return true;
    }

    private boolean inRect(double mx, double my, int rx, int ry, int rw, int rh) {
        return mx >= rx && mx <= rx + rw && my >= ry && my <= ry + rh;
    }
}
