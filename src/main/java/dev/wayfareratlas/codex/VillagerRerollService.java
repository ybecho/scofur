package dev.wayfareratlas.codex;

import dev.wayfareratlas.config.WayfarerServerConfig;
import dev.wayfareratlas.mixin.MerchantEntityInvoker;
import dev.wayfareratlas.mixin.MerchantScreenHandlerAccessor;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.trading.Merchant;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;

/**
 * Server-authoritative villager trade reroll service (MC 1.20.1 Official Mojang Mappings).
 */
public final class VillagerRerollService {
    public record RerollOutcome(boolean success, boolean matched, int attempts, String message) {}

    private static final Map<UUID, Long> LAST_REROLL_MS = new ConcurrentHashMap<>();

    private VillagerRerollService() {}

    public static RerollOutcome handleReroll(
        ServerPlayer player, boolean autoMode,
        String targetEnchantId, int minLevel,
        String keyword, int maxEmeralds
    ) {
        WayfarerServerConfig.VillagerRerollSettings cfg = WayfarerServerConfig.get().villagerReroll;
        if (!cfg.enabled) return new RerollOutcome(false, false, 0, "服务端已关闭村民刷新模块");

        long now = System.currentTimeMillis();
        long prev = LAST_REROLL_MS.getOrDefault(player.getUUID(), 0L);
        if ((now - prev) < Math.max(50, cfg.cooldownMs)) {
            return new RerollOutcome(false, false, 0, "操作过快，请稍候...");
        }
        LAST_REROLL_MS.put(player.getUUID(), now);

        if (!(player.containerMenu instanceof MerchantMenu handler)) {
            return new RerollOutcome(false, false, 0, "请先打开村民交易界面");
        }
        Merchant merchant = ((MerchantScreenHandlerAccessor) handler).wa$getTrader();
        if (!(merchant instanceof Villager villager)) {
            return new RerollOutcome(false, false, 0, "仅支持普通原版村民刷新");
        }

        VillagerProtection.CheckResult check = VillagerProtection.canReroll(villager);
        if (!check.allowed()) return new RerollOutcome(false, false, 0, "⚠ " + check.reason());

        Enchantment targetEnchant = null;
        if (targetEnchantId != null && !targetEnchantId.isBlank()) {
            ResourceLocation eid = ResourceLocation.tryParse(targetEnchantId.trim());
            if (eid != null && BuiltInRegistries.ENCHANTMENT.containsKey(eid)) {
                targetEnchant = BuiltInRegistries.ENCHANTMENT.get(eid);
            }
        }
        String cleanKw = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        boolean hasFilter = (targetEnchant != null) || !cleanKw.isEmpty() || (maxEmeralds > 0);
        int maxTries = (autoMode && hasFilter) ? Math.max(1, Math.min(256, cfg.maxAutoAttempts)) : 1;

        int attempts = 0;
        boolean matched = false;
        MerchantOffer matchedOffer = null;

        for (int i = 0; i < maxTries; i++) {
            attempts++;
            villager.getOffers().clear();
            ((MerchantEntityInvoker) villager).wa$invokeUpdateTrades();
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

        player.sendMerchantOffers(
            handler.containerId,
            villager.getOffers(),
            villager.getVillagerData().getLevel(),
            villager.getVillagerXp(),
            villager.showProgressBar(),
            villager.canRestock()
        );

        if (!hasFilter) return new RerollOutcome(true, true, attempts, "✦ 已刷新交易列表");
        if (matched && matchedOffer != null) {
            int cost = getEmeraldCost(matchedOffer);
            return new RerollOutcome(true, true, attempts, "✦ 第 " + attempts + " 次命中" + (cost > 0 ? (" (" + cost + " 绿宝石)") : ""));
        }
        return new RerollOutcome(true, false, attempts, "已刷 " + attempts + " 次未命中，可继续点击");
    }

    private static MerchantOffer findMatchingOffer(MerchantOffers offers, Enchantment targetEnchant, int minLevel, String kw, int maxEmeralds) {
        for (MerchantOffer offer : offers) {
            if (offer == null) continue;
            ItemStack sell = offer.getResult();
            if (sell.isEmpty()) continue;
            if (maxEmeralds > 0) {
                int cost = getEmeraldCost(offer);
                if (cost <= 0 || cost > maxEmeralds) continue;
            }
            Map<Enchantment, Integer> enchants = EnchantmentHelper.getEnchantments(sell);
            if (targetEnchant != null && enchants.getOrDefault(targetEnchant, 0) < minLevel) continue;
            if (!kw.isEmpty() && !matchesKeyword(sell, enchants, kw)) continue;
            return offer;
        }
        return null;
    }

    private static boolean matchesKeyword(ItemStack sell, Map<Enchantment, Integer> enchants, String kw) {
        ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(sell.getItem());
        if (itemId.toString().toLowerCase(Locale.ROOT).contains(kw)) return true;
        if (itemId.getPath().toLowerCase(Locale.ROOT).contains(kw)) return true;
        if (sell.getHoverName().getString().toLowerCase(Locale.ROOT).contains(kw)) return true;
        for (Map.Entry<Enchantment, Integer> e : enchants.entrySet()) {
            ResourceLocation eid = BuiltInRegistries.ENCHANTMENT.getKey(e.getKey());
            if (eid != null && eid.toString().toLowerCase(Locale.ROOT).contains(kw)) return true;
            if (e.getKey().getFullname(e.getValue()).getString().toLowerCase(Locale.ROOT).contains(kw)) return true;
        }
        return false;
    }

    private static int getEmeraldCost(MerchantOffer offer) {
        int total = 0;
        ItemStack b1 = offer.getBaseCostA();
        ItemStack b2 = offer.getCostB();
        if (b1.is(Items.EMERALD)) total += b1.getCount();
        if (b2.is(Items.EMERALD)) total += b2.getCount();
        return total;
    }
}
