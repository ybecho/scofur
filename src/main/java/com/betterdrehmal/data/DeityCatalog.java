package com.betterdrehmal.data;

import java.util.List;

/**
 * Static registry of the 11 Drehmal: Apotheosis Devotion deities & major Aspects,
 * including their shrine locations, max devotion ranks, and official Liked/Loved/Adored offerings.
 */
public final class DeityCatalog {
    public record DeityDef(
            String id,
            String name,
            String title,
            String shrineLocation,
            int maxLevel,
            int accentColor,
            String likedOfferings,
            String lovedOfferings,
            String adoredOfferings
    ) {}

    public static final List<DeityDef> DEITIES = List.of(
            new DeityDef(
                    "drehmal", "德雷马尔", "界缚之蛇 · 守护与自然",
                    "德雷华神殿（帕利塞德荒原）", 3, 0xFF56C271,
                    "橡树树苗、甜浆果、床、藤蔓",
                    "孢子花、牛奶桶、发光浆果、杜鹃花丛",
                    "草方块、音乐唱片 (Cat)、金苹果"
            ),
            new DeityDef(
                    "virtuo", "维图奥", "秩序之神 · 铸造与法则",
                    "维图奥熔窑（漆黑丛林）", 4, 0xFFE8C85A,
                    "干海带、西瓜、秩序之焰灯笼",
                    "秩序之焰营火、闪烁的西瓜片",
                    "钻石、音乐唱片 (Far)"
            ),
            new DeityDef(
                    "maelihs", "梅里斯", "混沌之神 · 破坏与狂乱",
                    "墓穴祭坛（拉维洛斯 / 猩红峡谷）", 4, 0xFFD94A56,
                    "红石块、金胡萝卜、锁链",
                    "钟、TNT",
                    "重生锚、音乐唱片 (Chirp)"
            ),
            new DeityDef(
                    "khive", "凯弗", "奥术古象 · 知识与秘法",
                    "伊特德阶梯金字塔（中央谷地）", 4, 0xFFB078F0,
                    "末影珍珠、书、雕纹石砖",
                    "青金石块、虚无之眼",
                    "不稳定原初触媒、音乐唱片 (Mellohi)"
            ),
            new DeityDef(
                    "dahr", "达尔", "深渊古象 · 海洋与潮汐",
                    "孤寂港（南部心木林）", 4, 0xFF3AA6D8,
                    "热带鱼、墨囊、海泡菜",
                    "河豚、海晶碎片",
                    "鹦鹉螺壳"
            ),
            new DeityDef(
                    "rihelma", "瑞荷玛", "星升古龙 · 苍穹与星辰",
                    "星升堡垒（黎明岛）", 4, 0xFF7BE8FF,
                    "光灵箭、铜锭、羽毛",
                    "望远镜、时钟",
                    "月长石、音乐唱片 (Stal)"
            ),
            new DeityDef(
                    "taihgel", "泰格尔", "地陨古龙 · 磐石与熔岩",
                    "沃科诺里（大矛峡谷）", 4, 0xFFD98245,
                    "岩浆块、燧石、下界石英",
                    "荧石、黑曜石",
                    "海龟蛋、音乐唱片 (Blocks)"
            ),
            new DeityDef(
                    "vayniklah", "薇妮克拉", "丰饶之象 · 生命与花木",
                    "花枝神殿（马拉扎 / 亚克露洛玛）", 4, 0xFF7AD66B,
                    "向日葵、鸡蛋、仙人掌",
                    "蜜脾、发酵蛛眼",
                    "金苹果、音乐唱片 (Strad)"
            ),
            new DeityDef(
                    "voynahla", "沃纳拉", "凋零之象 · 终末与死亡",
                    "枯竭之井（卡塞）", 4, 0xFF8C7AA8,
                    "枯萎的灌木、腐肉、骨头",
                    "毒马铃薯、幽冥玫瑰",
                    "幽冥骷髅头颅、音乐唱片 (Ward)"
            ),
            new DeityDef(
                    "lai", "莱", "烈焰之象 · 炽热与光明",
                    "永焰神龛（梅瑞乔尔）", 4, 0xFFF07B3F,
                    "灯笼、营火、火药",
                    "南瓜灯、岩浆膏",
                    "熔岩桶、音乐唱片 (Wait)"
            ),
            new DeityDef(
                    "loe", "洛伊", "凛冬之象 · 寒霜与晶石",
                    "晶柱长廊（施隆科 / 法尔西尔）", 4, 0xFF84D4F5,
                    "皮革、发光地衣、玻璃",
                    "兔子脚、神圣寒冰 (蓝冰)",
                    "细雪桶、音乐唱片 (Mall)"
            )
    );

    private DeityCatalog() {}
}
