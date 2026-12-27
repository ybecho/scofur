package com.betterdrehmal.feature.tradereroll;

import net.minecraft.enchantment.Enchantment;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.registry.Registries;
import net.minecraft.util.Identifier;
import net.minecraft.village.TradeOffer;

import java.util.Map;

public class RerollRule {
    public String type = "ENCHANTMENT";
    public String targetId = "minecraft:mending";
    public int minLevel = 1;
    public int maxEmeralds = 64;

    public static RerollRule enchantment(String enchId, int minLevel, int maxEmeralds) {
        RerollRule r = new RerollRule();
        r.type = "ENCHANTMENT";
        r.targetId = enchId;
        r.minLevel = minLevel;
        r.maxEmeralds = maxEmeralds;
        return r;
    }

    public boolean matches(TradeOffer offer) {
        if (offer == null || offer.isDisabled()) return false;
        int emeraldCost = countEmeralds(offer.getAdjustedFirstBuyItem()) + countEmeralds(offer.getSecondBuyItem());
        if (emeraldCost > maxEmeralds) return false;

        ItemStack sell = offer.getSellItem();
        if ("ENCHANTMENT".equalsIgnoreCase(type)) {
            if (!sell.isOf(Items.ENCHANTED_BOOK)) return false;
            NbtCompound nbt = sell.getNbt();
            if (nbt == null || !nbt.contains("StoredEnchantments", NbtElement.LIST_TYPE)) return false;
            Map<Enchantment, Integer> map = EnchantmentHelper.fromNbt(nbt.getList("StoredEnchantments", NbtElement.COMPOUND_TYPE));
            for (Map.Entry<Enchantment, Integer> entry : map.entrySet()) {
                Identifier id = Registries.ENCHANTMENT.getId(entry.getKey());
                if (id != null && id.toString().equalsIgnoreCase(targetId) && entry.getValue() >= minLevel) {
                    return true;
                }
            }
            return false;
        } else {
            Identifier itemId = Registries.ITEM.getId(sell.getItem());
            return itemId.toString().equalsIgnoreCase(targetId);
        }
    }

    private int countEmeralds(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return 0;
        return stack.isOf(Items.EMERALD) ? stack.getCount() : 0;
    }

    public String summaryLabel() {
        String shortName = targetId.contains(":") ? targetId.substring(targetId.indexOf(':') + 1) : targetId;
        if ("ENCHANTMENT".equalsIgnoreCase(type)) {
            return shortName + " Lv" + minLevel + " <= " + maxEmeralds;
        }
        return shortName + " <= " + maxEmeralds;
    }
}
