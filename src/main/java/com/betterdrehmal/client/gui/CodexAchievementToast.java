package com.betterdrehmal.client.gui;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.toast.Toast;
import net.minecraft.client.toast.ToastManager;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

public class CodexAchievementToast implements Toast {
    private final String title;
    private final String frame;
    private final ItemStack iconStack;

    public CodexAchievementToast(String title, String frame, String iconId) {
        this.title = title;
        this.frame = frame == null ? "TASK" : frame;
        Identifier id = Identifier.tryParse(iconId == null ? "minecraft:book" : iconId);
        Item item = (id != null && Registries.ITEM.containsId(id)) ? Registries.ITEM.get(id) : Items.BOOK;
        this.iconStack = new ItemStack(item);
    }

    @Override
    public Visibility draw(DrawContext context, ToastManager manager, long startTime) {
        context.drawTexture(TEXTURE, 0, 0, 0, 0, this.getWidth(), this.getHeight());
        int headerColor = "CHALLENGE".equalsIgnoreCase(frame) ? 0xFFFF55FF : 0xFFFFFF00;
        String header = "CHALLENGE".equalsIgnoreCase(frame) ? "挑战已完成！" :
                ("GOAL".equalsIgnoreCase(frame) ? "目标已达成！" : "成就已达成！");
        context.drawItem(iconStack, 8, 8);
        context.drawText(manager.getClient().textRenderer, Text.literal(header), 30, 7, headerColor, false);
        context.drawText(manager.getClient().textRenderer, Text.literal(title), 30, 18, 0xFFFFFFFF, false);
        return startTime >= 5000L ? Visibility.HIDE : Visibility.SHOW;
    }
}
