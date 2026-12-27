package com.betterdrehmal.feature.tradereroll;

import com.betterdrehmal.data.CodexPersistentState;
import com.betterdrehmal.data.PlayerCodexData;
import com.betterdrehmal.feature.progression.AchievementManager;
import com.betterdrehmal.mixin.MerchantEntityInvoker;
import com.betterdrehmal.mixin.MerchantScreenHandlerAccessor;
import net.minecraft.entity.passive.VillagerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.MerchantScreenHandler;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.village.Merchant;
import net.minecraft.village.TradeOffer;
import net.minecraft.village.TradeOfferList;

import java.util.List;

public class VillagerRerollService {
    public record RerollOutcome(boolean success, boolean matched, int matchedIndex, boolean autoBought, String message) {}

    public static RerollOutcome executeReroll(ServerPlayerEntity player, int syncId, List<RerollRule> rules, boolean autoBuy) {
        if (!(player.currentScreenHandler instanceof MerchantScreenHandler handler) || handler.syncId != syncId) {
            return new RerollOutcome(false, false, -1, false, "未处于有效交易界面");
        }
        Merchant merchant = ((MerchantScreenHandlerAccessor) handler).betterDrehmal$getMerchant();
        VillagerProtection.CheckResult check = VillagerProtection.check(merchant);
        if (!check.allowed()) {
            return new RerollOutcome(false, false, -1, false, check.reason());
        }

        VillagerEntity villager = (VillagerEntity) merchant;
        TradeOfferList offers = villager.getOffers();
        offers.clear();
        ((MerchantEntityInvoker) villager).betterDrehmal$fillRecipes();

        int matchedIndex = -1;
        if (rules != null && !rules.isEmpty()) {
            for (int i = 0; i < offers.size(); i++) {
                TradeOffer offer = offers.get(i);
                for (RerollRule rule : rules) {
                    if (rule != null && rule.matches(offer)) {
                        matchedIndex = i;
                        break;
                    }
                }
                if (matchedIndex >= 0) break;
            }
        }

        boolean autoBought = false;
        String msg = matchedIndex >= 0 ? "已命中目标并锁定" : "已刷新";

        if (matchedIndex >= 0) {
            CodexPersistentState state = CodexPersistentState.get(player.getServer());
            PlayerCodexData data = state.getOrCreate(player.getUuid());
            data.rerollLocks++;

            if (autoBuy) {
                TradeOffer hit = offers.get(matchedIndex);
                if (tryAutoPurchase(player, villager, hit)) {
                    autoBought = true;
                    data.rerollAutoBuys++;
                    msg = "已命中并自动购买 1 次永久锁死";
                } else {
                    msg = "已命中目标（材料不足，仅锁定界面）";
                }
            }
            state.markDirty();
            AchievementManager.evaluateAndNotify(player, data);
        }

        player.sendTradeOffers(
                handler.syncId,
                villager.getOffers(),
                villager.getVillagerData().getLevel(),
                villager.getExperience(),
                villager.isLeveledMerchant(),
                villager.canRefreshTrades()
        );

        return new RerollOutcome(true, matchedIndex >= 0, matchedIndex, autoBought, msg);
    }

    private static boolean tryAutoPurchase(ServerPlayerEntity player, VillagerEntity villager, TradeOffer offer) {
        ItemStack buy1 = offer.getAdjustedFirstBuyItem();
        ItemStack buy2 = offer.getSecondBuyItem();
        if (!hasEnough(player, buy1) || !hasEnough(player, buy2)) return false;
        consume(player, buy1);
        consume(player, buy2);
        ItemStack sell = offer.copySellItem();
        if (!player.getInventory().insertStack(sell)) {
            player.dropItem(sell, false);
        }
        villager.trade(offer);
        return true;
    }

    private static boolean hasEnough(ServerPlayerEntity player, ItemStack req) {
        if (req == null || req.isEmpty()) return true;
        int found = 0;
        for (int i = 0; i < player.getInventory().size(); i++) {
            ItemStack s = player.getInventory().getStack(i);
            if (!s.isEmpty() && ItemStack.canCombine(s, req)) {
                found += s.getCount();
                if (found >= req.getCount()) return true;
            }
        }
        return false;
    }

    private static void consume(ServerPlayerEntity player, ItemStack req) {
        if (req == null || req.isEmpty()) return;
        int left = req.getCount();
        for (int i = 0; i < player.getInventory().size() && left > 0; i++) {
            ItemStack s = player.getInventory().getStack(i);
            if (!s.isEmpty() && ItemStack.canCombine(s, req)) {
                int take = Math.min(left, s.getCount());
                s.decrement(take);
                left -= take;
            }
        }
    }
}
