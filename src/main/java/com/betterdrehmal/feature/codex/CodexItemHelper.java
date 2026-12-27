package com.betterdrehmal.feature.codex;

import com.betterdrehmal.config.ClientConfig;
import com.betterdrehmal.config.CommonConfig;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

public class CodexItemHelper {
    public static final String NBT_TAG = "BetterDrehmalCodex";

    public static ItemStack createStarterCodex() {
        ItemStack stack = new ItemStack(Items.BOOK);
        NbtCompound nbt = stack.getOrCreateNbt();
        nbt.putBoolean(NBT_TAG, true);
        String name = CommonConfig.get().codex.defaultBookName;
        if (name == null || name.isBlank()) name = "德雷马尔行者手记";
        stack.setCustomName(Text.literal(name).setStyle(Style.EMPTY.withColor(Formatting.GOLD).withItalic(false)));
        return stack;
    }

    public static boolean isServerCodexItem(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !stack.isOf(Items.BOOK)) return false;
        NbtCompound nbt = stack.getNbt();
        return nbt != null && nbt.getBoolean(NBT_TAG);
    }

    public static boolean isClientCodexItem(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !stack.isOf(Items.BOOK)) return false;
        if (isServerCodexItem(stack)) return true;
        if (!stack.hasCustomName()) return false;
        String plain = stack.getName().getString().trim();
        for (String trigger : ClientConfig.get().codexBookNames) {
            if (trigger != null && !trigger.isBlank() && plain.equalsIgnoreCase(trigger.trim())) {
                return true;
            }
        }
        return false;
    }
}
