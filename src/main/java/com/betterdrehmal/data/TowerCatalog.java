package com.betterdrehmal.data;

import java.util.ArrayList;
import java.util.List;

/**
 * Static catalog of Drehmal: Apotheosis Overworld Terminus Towers with exact coordinates
 * and spoiler-tiered location hints, grouped by the 4 Terminus wings.
 */
public final class TowerCatalog {
    public record TowerDef(
            String id,
            String regionId,
            String nameZh,
            String nameEn,
            int x,
            int y,
            int z,
            String hint,
            String[] matchKeys
    ) {}

    public static final List<TowerDef> TOWERS = List.of(
            // Central (Green) - 4
            new TowerDef("capital_valley", "central", "中央谷地", "Capital Valley", 559, 129, 1177, "位于中央谷地东侧高地，俯瞰王都大道", new String[]{"capital", "capval", "capital_valley"}),
            new TowerDef("gulf_of_drehmal", "central", "德雷马尔大海湾", "Gulf of Drehmal", 460, 97, -389, "矗立于德雷马尔大海湾沿岸丘陵", new String[]{"gulf", "gulf_of_drehmal"}),
            new TowerDef("palisades_heath", "central", "帕利塞德荒原", "Palisades Heath", -155, 101, 2550, "位于帕利塞德荒原南缘，邻近德雷华神殿", new String[]{"palisades", "heath", "palisades_heath"}),
            new TowerDef("avsal", "central", "阿夫萨尔", "Av'Sal", -255, 119, 1643, "位于中央谷地西部的阿夫萨尔遗迹周边", new String[]{"avsal", "av_sal"}),

            // Western (Red) - 11
            new TowerDef("merijool", "west", "梅瑞乔尔", "Merijool", -1302, 152, -943, "位于梅瑞乔尔炽热岩地的高台之上", new String[]{"merijool"}),
            new TowerDef("casai", "west", "卡塞", "Casai", -2776, 144, -1320, "位于卡塞荒漠与剧场遗迹以北", new String[]{"casai"}),
            new TowerDef("mount_ebonfire", "west", "黑焰山", "Mount Ebonfire", -2846, 179, 213, "坐落于黑焰山火山斜坡高处", new String[]{"ebonfire", "mount_ebonfire"}),
            new TowerDef("ebony_veldt", "west", "乌木草原", "The Ebony Veldt", -2157, 90, 1126, "位于乌木草原开阔平原中央", new String[]{"veldt", "ebony_veldt"}),
            new TowerDef("anyr_nogur", "west", "安尔诺格尔", "Anyr'Nogur", -3351, 217, 2234, "高耸于安尔诺格尔绝壁峰顶", new String[]{"anyr", "anyr_nogur", "nogur"}),
            new TowerDef("nimahj_swamp", "west", "尼马杰沼泽", "Nimahj Swamp", -2244, 214, 2011, "俯瞰尼马杰沼泽的高崖尖塔", new String[]{"nimahj", "swamp"}),
            new TowerDef("north_tharxax", "west", "北塔克萨斯", "North Tharxax", -1356, 210, 1775, "位于北塔克萨斯岩山高地", new String[]{"north_tharxax", "ntharxax"}),
            new TowerDef("south_tharxax", "west", "南塔克萨斯", "South Tharxax", -2453, 94, 3661, "位于南塔克萨斯平原河谷旁", new String[]{"south_tharxax", "stharxax"}),
            new TowerDef("the_carmine", "west", "猩红之地", "The Carmine", -2562, 146, 4839, "矗立于猩红之地赤岩山脊", new String[]{"carmine", "the_carmine"}),
            new TowerDef("hellcrags", "west", "地狱峭壁", "Hellcrags", -4269, 78, 6025, "深藏于西南极境地狱峭壁峡谷中", new String[]{"hellcrags", "hellcrag"}),
            new TowerDef("lorahn_kahl", "west", "罗兰开尔", "Lorahn'Kahl", -1022, 134, 4875, "位于南部罗兰开尔高地", new String[]{"lorahn", "lorahn_kahl", "kahl"}),

            // Eastern (Blue) - 11
            new TowerDef("faehrcyle", "east", "法尔西尔", "Faehrcyle", 2595, 98, -3330, "位于东北法尔西尔冰雪林地", new String[]{"faehrcyle"}),
            new TowerDef("frozen_bite", "east", "冻咬之地", "The Frozen Bite", 5460, 105, -3024, "位于极东北冻咬之地冰原", new String[]{"frozen_bite", "frozenbite"}),
            new TowerDef("akhlo_rohma", "east", "亚克露洛玛", "Akhlo'Rohma", 1898, 161, -1277, "位于亚克露洛玛沙丘高岩之上", new String[]{"akhlo", "rohma", "akhlo_rohma"}),
            new TowerDef("veruhkt_plateau", "east", "维鲁特高原", "Veruhkt Plateau", 3953, 245, -1881, "耸立于维鲁特高原云端峭壁", new String[]{"veruhkt", "veruhkt_plateau"}),
            new TowerDef("highfall_tundra", "east", "高落苔原", "Highfall Tundra", 5423, 154, -1388, "位于东部高落苔原风雪高地", new String[]{"highfall", "tundra"}),
            new TowerDef("grand_pike_canyon", "east", "大矛峡谷", "Grand Pike Canyon", 3855, 120, -673, "位于大矛峡谷险峻崖畔", new String[]{"grand_pike", "pike"}),
            new TowerDef("purity_peaks", "east", "白净山峰", "Purity Peaks", 2040, 116, 609, "坐落于白净山峰雪麓", new String[]{"purity", "purity_peaks"}),
            new TowerDef("spearhead_forest", "east", "尖矛森林", "Spearhead Forest", 4125, 174, 1197, "耸立于尖矛森林巨木冠层之上", new String[]{"spearhead"}),
            new TowerDef("north_heartwood", "east", "心木森林（北部）", "North Heartwood", 1706, 232, 2371, "高踞心木森林北部巨树树冠间", new String[]{"north_heartwood", "nheartwood", "heartwood"}),
            new TowerDef("south_heartwood", "east", "心木森林（南部）", "South Heartwood", 1884, 76, 3733, "位于心木森林南部林地深处", new String[]{"south_heartwood", "sheartwood"}),
            new TowerDef("black_jungle", "east", "漆黑丛林", "The Black Jungle", 4428, 154, 3275, "隐匿于东南漆黑丛林高台", new String[]{"black_jungle", "jungle"}),

            // Outer / Islands (Yellow) - 3
            new TowerDef("island_of_dusk", "outer", "黄昏岛", "Island of Dusk", -2098, 120, -3812, "位于北海西北方向的黄昏岛主峰", new String[]{"dusk", "island_of_dusk"}),
            new TowerDef("island_of_dawn", "outer", "黎明岛", "Island of Dawn", -1006, 136, -4034, "位于北海正北方向的黎明岛高地", new String[]{"dawn", "island_of_dawn"}),
            new TowerDef("sahd", "outer", "萨德岛", "Sahd", 5020, 186, 5626, "位于东南远海萨德岛峭壁之上", new String[]{"sahd"})
    );

    public static List<TowerDef> getByRegion(String regionId) {
        List<TowerDef> out = new ArrayList<>();
        if (regionId == null) return out;
        for (TowerDef t : TOWERS) {
            if (regionId.equals(t.regionId())) out.add(t);
        }
        return out;
    }

    private TowerCatalog() {}
}
