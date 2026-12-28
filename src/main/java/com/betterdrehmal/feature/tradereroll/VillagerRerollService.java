package com.betterdrehmal.feature.tradereroll;

import com.betterdrehmal.config.CommonConfig;
import com.betterdrehmal.mixin.MerchantEntityInvoker;
import com.betterdrehmal.mixin.MerchantScreenHandlerAccessor;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.entity.passive.VillagerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.screen.MerchantScreenHandler;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Identifier;
import net.minecraft.village.Merchant;
import net.minecraft.village.TradeOffer;
import net.minecraft.village.TradeOfferList;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class VillagerRerollService {
    public record RerollOutcome(boolean success, boolean matched, int attempts, String message) {}

    private static final Map<UUID, Long> LAST_REROLL_MS = new ConcurrentHashMap<>();

    private VillagerRerollService() {}

    public static RerollOutcome handleReroll(ServerPlayerEntity player, boolean autoMode,
                                             String targetEnchantId, int minLevel,
                                             String keyword, int maxEmeralds) {
        CommonConfig.VillagerRerollSettings cfg = CommonConfig.get().villagerReroll;
        if (!cfg.enabled) {
            return new RerollOutcome(false, false, 0, "服务端已关闭村民刷新模块");
        }

        long now = System.currentTimeMillis();
        long prev = LAST_REROLL_MS.getOrDefault(player.getUuid(), 0L);
        int cd = Math.max(50, cfg.cooldownMs);
        if ((now - prev) < cd) {
            return new RerollOutcome(false, false, 0, "操作过快，请稍候...");
        }
        LAST_REROLL_MS.put(player.getUuid(), now);

        if (!(player.currentScreenHandler instanceof MerchantScreenHandler handler)) {
            return new RerollOutcome(false, false, 0, "请先打开村民交易界面");
        }
        Merchant merchant = ((MerchantScreenHandlerAccessor) handler).betterdrehmal$getMerchant();
        if (!(merchant instanceof VillagerEntity villager)) {
            return new RerollOutcome(false, false, 0, "仅支持普通原版村民刷新");
        }

        VillagerProtection.CheckResult check = VillagerProtection.canReroll(villager);
        if (!check.allowed()) {
            return new RerollOutcome(false, false, 0, "⚠ " + check.reason());
        }

        Enchantment targetEnchant = null;
        if (targetEnchantId != null && !targetEnchantId.isBlank()) {
            Identifier eid = Identifier.tryParse(targetEnchantId.trim());
            if (eid != null && Registries.ENCHANTMENT.containsId(eid)) {
                targetEnchant = Registries.ENCHANTMENT.get(eid);
            }
        }
        String cleanKw = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        boolean hasFilter = (targetEnchant != null) || !cleanKw.isEmpty() || (maxEmeralds > 0);

        int maxTries = (autoMode && hasFilter) ? Math.max(1, Math.min(256, cfg.maxAutoAttempts)) : 1;
        int attempts = 0;
        boolean matched = false;
        TradeOffer matchedOffer = null;

        for (int i = 0; i < maxTries; i++) {
            attempts++;
            villager.getOffers().clear();
            ((MerchantEntityInvoker) villager).betterdrehmal$invokeFillRecipes();
            if (!hasFilter) {
                matched = true;
                break;
            }
            matchedOffer = findMatchingOffer(villager.getOffers(), targetEnchant, Math.max(1, minLevel), cleanKw, maxEmeralds);
            if (matchedOffer != null) {
                matched = true;
                break;
            }
        }

        // Push updated trade list immediately to the player's open MerchantScreen
        player.sendTradeOffers(
                handler.syncId,
                villager.getOffers(),
                villager.getVillagerData().getLevel(),
                villager.getExperience(),
                villager.isLeveledMerchant(),
                villager.canRefreshTrades()
        );

        if (!hasFilter) {
            return new RerollOutcome(true, true, attempts, "✦ 已刷新交易列表");
        }
        if (matched && matchedOffer != null) {
            int cost = getEmeraldCost(matchedOffer);
            String costStr = cost > 0 ? (" (" + cost + " 绿宝石)") : "";
            return new RerollOutcome(true, true, attempts, "✦ 第 " + attempts + " 次命中" + costStr);
        }
        return new RerollOutcome(true, false, attempts, "已刷 " + attempts + " 次未命中，可继续点击");
    }

    private static TradeOffer findMatchingOffer(TradeOfferList offers, Enchantment targetEnchant, int minLevel, String kw, int maxEmeralds) {
        for (TradeOffer offer : offers) {
            if (offer == null) continue;
            ItemStack sell = offer.getSellItem();
            if (sell.isEmpty()) continue;

            if (maxEmeralds > 0) {
                int cost = getEmeraldCost(offer);
                if (cost <= 0 || cost > maxEmeralds) continue;
            }

            Map<Enchantment, Integer> enchants = EnchantmentHelper.get(sell);
            if (targetEnchant != null) {
                int lv = enchants.getOrDefault(targetEnchant, 0);
                if (lv < minLevel) continue;
            }

            if (!kw.isEmpty()) {
                if (!matchesKeyword(sell, enchants, kw)) continue;
            }
            return offer;
        }
        return null;
    }

    private static boolean matchesKeyword(ItemStack sell, Map<Enchantment, Integer> enchants, String kw) {
        Identifier itemId = Registries.ITEM.getId(sell.getItem());
        if (itemId.toString().toLowerCase(Locale.ROOT).contains(kw)) return true;
        if (itemId.getPath().toLowerCase(Locale.ROOT).contains(kw)) return true;
        if (sell.getName().getString().toLowerCase(Locale.ROOT).contains(kw)) return true;
        for (Map.Entry<Enchantment, Integer> e : enchants.entrySet()) {
            Identifier eid = Registries.ENCHANTMENT.getId(e.getKey());
            if (eid != null && eid.toString().toLowerCase(Locale.ROOT).contains(kw)) return true;
            if (e.getKey().getName(e.getValue()).getString().toLowerCase(Locale.ROOT).contains(kw)) return true;
        }
        return false;
    }

    private static int getEmeraldCost(TradeOffer offer) {
        int total = 0;
        ItemStack b1 = offer.getOriginalFirstBuyItem();
        ItemStack b2 = offer.getSecondBuyItem();
        if (b1.isOf(Items.EMERALD)) total += b1.getCount();
        if (b2.isOf(Items.EMERALD)) total += b2.getCount();
        return total;
    }
}
