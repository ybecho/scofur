package dev.wayfareratlas.codex;

import dev.wayfareratlas.config.WayfarerServerConfig;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;

/**
 * Protects adventure-map quest/shopkeeper NPCs and already-traded villagers from rerolling.
 */
public final class VillagerProtection {
    public record CheckResult(boolean allowed, String reason) {}

    private VillagerProtection() {}

    public static CheckResult canReroll(Villager villager) {
        if (villager == null || !villager.isAlive()) return new CheckResult(false, "未找到有效村民");
        if (villager.isBaby()) return new CheckResult(false, "幼年村民无法刷新交易");
        VillagerProfession prof = villager.getVillagerData().getProfession();
        if (prof == VillagerProfession.NONE || prof == VillagerProfession.NITWIT) {
            return new CheckResult(false, "无职业/傻子村民无法刷新交易");
        }
        if (villager.getVillagerXp() > 0) return new CheckResult(false, "该村民已交易并锁定，无法刷新");
        if (WayfarerServerConfig.get().villagerReroll.protectNamedAndTaggedNpcs) {
            if (villager.hasCustomName()) return new CheckResult(false, "命名 NPC 受保护，禁止刷新");
            if (villager.isNoAi() || villager.isInvulnerable() || villager.isSilent()) {
                return new CheckResult(false, "地图剧情/商店 NPC 受保护，禁止刷新");
            }
            if (!villager.getTags().isEmpty()) return new CheckResult(false, "带数据包标签的 NPC 受保护，禁止刷新");
        }
        return new CheckResult(true, "");
    }
}
