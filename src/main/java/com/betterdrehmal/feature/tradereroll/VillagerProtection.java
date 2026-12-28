package com.betterdrehmal.feature.tradereroll;

import com.betterdrehmal.config.CommonConfig;
import net.minecraft.entity.passive.VillagerEntity;
import net.minecraft.village.VillagerProfession;

/**
 * Protects Drehmal story/quest/custom shopkeeper NPCs and already-traded villagers
 * from ever having their trades overwritten by the reroll tool.
 */
public final class VillagerProtection {
    public record CheckResult(boolean allowed, String reason) {}

    private VillagerProtection() {}

    public static CheckResult canReroll(VillagerEntity villager) {
        if (villager == null || !villager.isAlive()) {
            return new CheckResult(false, "未找到有效村民");
        }
        if (villager.isBaby()) {
            return new CheckResult(false, "幼年村民无法刷新交易");
        }
        VillagerProfession prof = villager.getVillagerData().getProfession();
        if (prof == VillagerProfession.NONE || prof == VillagerProfession.NITWIT) {
            return new CheckResult(false, "无职业/傻子村民无法刷新交易");
        }
        if (villager.getExperience() > 0) {
            return new CheckResult(false, "该村民已交易并锁定，无法刷新");
        }
        if (CommonConfig.get().villagerReroll.protectNamedAndTaggedNpcs) {
            if (villager.hasCustomName()) {
                return new CheckResult(false, "命名 NPC 受保护，禁止刷新");
            }
            if (villager.isAiDisabled() || villager.isInvulnerable() || villager.isSilent()) {
                return new CheckResult(false, "地图剧情/商店 NPC 受保护，禁止刷新");
            }
            if (!villager.getCommandTags().isEmpty()) {
                return new CheckResult(false, "带数据包标签的 NPC 受保护，禁止刷新");
            }
        }
        return new CheckResult(true, "");
    }
}
