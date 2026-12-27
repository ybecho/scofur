package com.betterdrehmal.feature.tradereroll;

import com.betterdrehmal.config.CommonConfig;
import net.minecraft.entity.passive.VillagerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.village.Merchant;
import net.minecraft.village.TradeOffer;
import net.minecraft.village.VillagerProfession;

public class VillagerProtection {
    public record CheckResult(boolean allowed, String reason) {}

    public static CheckResult check(Merchant merchant) {
        CommonConfig.VillagerRerollSettings cfg = CommonConfig.get().villagerReroll;
        if (!cfg.enabled) {
            return new CheckResult(false, "服务端未启用村民刷新功能");
        }
        if (!(merchant instanceof VillagerEntity villager)) {
            return new CheckResult(false, "仅支持普通村民");
        }

        VillagerProfession prof = villager.getVillagerData().getProfession();
        if (prof == VillagerProfession.NONE || prof == VillagerProfession.NITWIT) {
            return new CheckResult(false, "无职业村民无法刷新");
        }
        if (villager.getVillagerData().getLevel() > 1 || villager.getExperience() > 0) {
            return new CheckResult(false, "该村民已交易锁定");
        }
        if (villager.hasCustomName()) {
            return new CheckResult(false, "已命名商人受保护");
        }
        if (villager.isAiDisabled() || villager.isInvulnerable()) {
            return new CheckResult(false, "地图固定商人受保护");
        }
        if (cfg.protectPersistenceRequired && villager.isPersistent()) {
            return new CheckResult(false, "持久化商人受保护");
        }

        if (!villager.getCommandTags().isEmpty()) {
            if (cfg.protectAnyCustomTag) {
                return new CheckResult(false, "带地图标签商人受保护");
            }
            for (String tag : villager.getCommandTags()) {
                if (cfg.protectedTags.contains(tag)) {
                    return new CheckResult(false, "固定商人标签受保护: " + tag);
                }
            }
        }

        for (TradeOffer offer : villager.getOffers()) {
            if (hasCustomMapItemNbt(offer.getSellItem())) {
                return new CheckResult(false, "检测到地图定制商品，已保护");
            }
        }

        return new CheckResult(true, "可刷新");
    }

    private static boolean hasCustomMapItemNbt(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !stack.hasNbt()) return false;
        NbtCompound nbt = stack.getNbt();
        if (nbt == null) return false;
        if (nbt.contains("CustomModelData")) return true;
        if (nbt.contains("AttributeModifiers")) return true;
        if (nbt.contains("display")) {
            NbtCompound display = nbt.getCompound("display");
            if (display.contains("Name") || display.contains("Lore")) {
                return true;
            }
        }
        if (stack.isOf(Items.ENCHANTED_BOOK)) {
            return false;
        }
        return false;
    }
}
