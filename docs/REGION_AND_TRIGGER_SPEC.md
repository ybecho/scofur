# 静态区域划分与触发条件格式规范（Schema v1）

本文档定义 **Diorama Explore Radius & Region Reveal v2.0** 的静态区域配置文件标准、不连片/空洞几何规范、触发条件声明与动态函数注入接口，以及单人暗烘与多人联机同步规范。

---

## 一、文件存放路径与加载优先级

模组启动及进入世界时，会按以下顺序扫描 `.json` 区域清单文件（同 `dimension` 内可拆分多个文件，同 `id` 后加载覆盖先加载）：

1. **全局配置目录**（整合包/服务器通用）：
   `config/diorama-explore-radius/regions/*.json`
2. **世界存档目录**（单人存档或服务器主世界专属，可选，优先级更高）：
   `<world_save>/diorama_explore/regions/*.json`

> 若使用 PNG 颜色掩码图（`grid.maskImage`），图片路径相对于当前 `.json` 文件所在目录解析。
> 修改文件后，可在游戏内执行 `/dioramaexplore region reload`（或服务端 `/dioramaexplore_server region reload`）热重载。

---

## 二、静态区域文件 JSON 结构规范

### 2.1 顶层结构

```json
{
  "schemaVersion": 1,
  "dimension": "minecraft:overworld",
  "grid": {
    "maskImage": "overworld_regions.png",
    "originBlockX": -6000,
    "originBlockZ": -6000,
    "blocksPerPixel": 16
  },
  "regions": [
    { ... }
  ]
}
```

| 字段 | 类型 | 必填 | 说明 |
| :--- | :--- | :--- | :--- |
| `schemaVersion` | `int` | 是 | 固定填 `1` |
| `dimension` | `string` | 是 | 维度 ID，例如 `"minecraft:overworld"`、`"minecraft:the_nether"` |
| `grid` | `object` | 否 | 可选 PNG 颜色掩码图定义；不使用 PNG 时可省略 |
| `grid.maskImage` | `string` | 若有 `grid` 则必填 | 相对路径 PNG 文件名（建议使用无损 RGB/RGBA PNG，不要开启抗锯齿） |
| `grid.originBlockX` | `int` | 是 | 图片左上角像素 `(0, 0)` 对应的世界最小方块 X 坐标 |
| `grid.originBlockZ` | `int` | 是 | 图片左上角像素 `(0, 0)` 对应的世界最小方块 Z 坐标 |
| `grid.blocksPerPixel` | `int` | 否 | 每个像素代表的方块边长，默认 `16`（即 1 像素 = 1 区块；12000×12000 仅需 `750×750` 像素） |
| `regions` | `array` | 是 | 区域定义数组 |

---

### 2.2 单个区域对象（`RegionDefinition`）

```json
{
  "id": "emerald_valley",
  "name": "翡翠山谷",
  "subtitle": "风起之原",
  "color": "#3CE8B5",
  "icon": "statue",
  "anchor": [256, 72, -128],
  "maskColor": "#2ECC71",
  "shapes": [ ... ],
  "trigger": { ... }
}
```

| 字段 | 类型 | 必填 | 说明 |
| :--- | :--- | :--- | :--- |
| `id` | `string` | 是 | 维度内唯一标识符（建议小写字母+数字+下划线，如 `region_north_01`），用于持久化解锁记录与网络同步 |
| `name` | `string` | 是 | 显示名称（支持直接中文或翻译键，将在解锁横幅与地图提示中展示） |
| `subtitle` | `string` | 否 | 可选副标题，解锁演出横幅下方的小字 |
| `color` | `string` | 否 | 区域主题色（`#RRGGBB`），用于解锁光柱、粒子光环、地图揭示波纹与解锁后图标颜色；默认 `#55E6FF` |
| `icon` | `string` | 否 | 触发点地标图标样式：`"statue"`（默认菱形神像）、`"tower"`（高塔）、`"obelisk"`（方尖碑）、`"star"`（星标） |
| `anchor` | `[int, int, int]` | 否 | 触发点/神像的世界方块坐标 `[x, y, z]`；用于地图图标定位、解锁后地图自动居中缩放及光柱/波纹中心。省略时：地图图标自动取区域几何中心，世界内光柱在玩家前方 1 格升起 |
| `maskColor` | `string` | 否 | 若启用了 `grid.maskImage`，此区域对应的 `#RRGGBB` 像素颜色（精确匹配，不区分大小写） |
| `shapes` | `array` | 否 | 矢量几何列表（可与 `maskColor` 混用，先合并 PNG 掩码再叠加 `shapes`） |
| `trigger` | `object` | 否 | 触发条件定义（见第三节）；省略表示仅通过指令 / API / 动态函数手动解锁 |

---

### 2.3 矢量几何规范（支持不连片、空洞与交界重叠）

- **坐标系**：所有坐标均采用**世界方块坐标 `(blockX, blockZ)`**（`chunks` 类型除外，直接填区块坐标 `(chunkX, chunkZ)`）。
- **交界重叠规则**：**允许不同区域在交界处重叠归属**。同一个区块可以同时属于多个区域；任一所属区域被解锁，该区块即视为已开放并永久标记为已探索（不回撤）。
- **不连片与空洞的表达方式**：
  1. **不连片（飞地/多岛）**：在同一个区域的 `shapes` 数组中放入多个 `op: "include"` 的几何对象即可。
  2. **空洞（镂空）**：支持两种方式（可混用）：
     - 在 `polygon` 对象内直接写 `"holes": [ [[x,z], ...], ... ]`；
     - 在 `shapes` 数组后方追加 `"op": "exclude"` 的任意几何对象（`polygon` / `rect` / `circle` / `chunks`），按数组顺序依次执行并集（`include`）与差集（`exclude`）。
- **栅格化精度**：编译加载时，每个区块以区块中心点 `(cx * 16 + 8, cz * 16 + 8)` 做判定并光栅化写入 32×32 Region 查表，运行时 O(1) 零多边形开销。

#### 支持的 4 种几何类型

1. **多边形（`polygon`，支持自带空洞 `holes`）**：
   ```json
   {
     "op": "include",
     "type": "polygon",
     "outer": [[-1000, -1000], [500, -1000], [800, 400], [-600, 600]],
     "holes": [
       [[-200, -200], [100, -200], [100, 100], [-200, 100]]
     ]
   }
   ```
   > 顶点顺序顺时针或逆时针均可，至少 3 个点，首尾无需手动重复闭合。

2. **矩形（`rect`）**：
   ```json
   { "op": "include", "type": "rect", "minX": -512, "minZ": -512, "maxX": 512, "maxZ": 512 }
   ```

3. **圆形（`circle`）**：
   ```json
   { "op": "exclude", "type": "circle", "centerX": 0, "centerZ": 0, "radius": 160 }
   ```

4. **离散区块列表（`chunks`，用于精确微调单块边角或孤立区块）**：
   ```json
   { "op": "include", "type": "chunks", "list": [[10, -4], [10, -5], [11, -5]] }
   ```

---

## 三、触发条件声明与动态表达式引擎（零重编译热修改）

模组内置零依赖、沙箱化的 AST 动态表达式引擎（`TriggerExpressionEngine`），你可以直接把触发逻辑写在区域 JSON 里，改完后游戏内 `/dioramaexplore region reload` 即刻生效，**完全不需要重新编译模组**。

### 3.1 动态表达式写法（最推荐）

支持以下三种等价写法（可自由混用）：

```json
// 写法 A：完整对象（可自定义检查周期 intervalTicks，默认 20 tick = 1 秒）
"trigger": {
  "type": "expr",
  "intervalTicks": 20,
  "expr": "score('akhlo_rohma', 'towers') >= 1"
}

// 写法 B：极简字符串简写（默认 20 tick）
"trigger": "score('capital_valley', 'towers') >= 1 || score('av_sal', 'towers') >= 1"

// 写法 C：复合条件树（与传统条件混用）
"trigger": {
  "mode": "all",
  "intervalTicks": 20,
  "conditions": [
    { "type": "expr", "expr": "hasAdvancement('advancements:discoveries/avsal')" },
    { "type": "expr", "expr": "dist2d(559, 1177) <= 32 || hasItem('minecraft:compass')" }
  ]
}
```

### 3.2 动态表达式语法与内置函数速查表

- **运算符**：逻辑 `&&`、`||`、`!`、括号 `(...)`；比较 `==`、`!=`、`>=`、`<=`、`>`、` <`；四则运算 `+`、`-`、`*`、`/`。
- **字面量**：数字（`1`、`-128.5`）、单/双引号字符串（`'towers'`）、布尔值（`true`、`false`）。
- **游戏内实时调试**：执行 `/dioramaexplore_server expr score('capital_valley', 'towers') >= 1` 可直接查看当前表达式的实时求值结果。

| 内置函数 | 说明 | 示例 |
| :--- | :--- | :--- |
| `score(holder, objective)` | 读取记分板分数（单人内置服与专有服均直接读权威记分板，支持隐藏记分板） | `score('akhlo_rohma', 'towers') >= 1` |
| `playerScore(objective)` | 读取当前玩家自己在指定记分板的分数 | `playerScore('quest_step') >= 3` |
| `hasAdvancement(id)` | 玩家是否已完成指定进度 | `hasAdvancement('advancements:discoveries/yavhlixdiscovery')` |
| `hasTag(tag)` | 玩家是否拥有指定实体标签 | `hasTag('statue_north_lit')` |
| `hasItem(itemId[, minCount])` | 背包/副手/装备栏是否持有指定物品 | `hasItem('minecraft:ender_eye', 2)` |
| `itemCount(itemId)` | 统计玩家持有某物品的总数量 | `itemCount('minecraft:emerald') >= 16` |
| `dist2d(x, z)` / `dist3d(x, y, z)` | 玩家到某坐标的水平/三维欧氏距离 | `dist2d(559, 1177) <= 24` |
| `inBox(x1,y1,z1,x2,y2,z2)` | 玩家是否处于指定三维区域盒内 | `inBox(540,100,1160, 580,150,1195)` |
| `inRegion([regionId])` | 玩家是否正身处当前区域（或指定区域）内 | `inRegion()` / `inRegion('crimson_gorge')` |
| `regionUnlocked(regionId)` | 某个前置区域是否已开放（支持区域链式解锁） | `regionUnlocked('capital_valley')` |
| `biome()` / `dimension()` | 当前群系 ID / 维度 ID 字符串 | `biome() == 'minecraft:crimson_forest'` |
| `playerX()` / `playerY()` / `playerZ()` | 玩家当前坐标 | `playerY() >= 120` |
| `dayTime()` / `isRaining()` / `isThundering()` | 世界时间与天气状态 | `dayTime() > 13000` |

### 3.3 传统结构化条件 & Java 动态函数注入 SPI

除 `expr` 外，仍内置了结构化条件（`score`、`advancement`、`distance`、`in_region`、`has_tag`、`has_item`、`manual_only`、`drehmal:terminus_tower_unlocked`、`drehmal:region_discovered`），同时开放 Java 扩展接口：

```java
// 1. 往 JSON 动态表达式引擎注册新的自定义函数（如 myTowerLit('north_01')）
TriggerExpressionEngine.registerFunction("mytowerlit", (ctx, args) -> {
    String id = TriggerExpressionEngine.toStr(args.get(0));
    return MyMod.isTowerLit(ctx.level(), id);
});

// 2. 动态注入自定义条件类型或 custom handler
RegionTriggerRegistry.register("mypack:tower_activated", (region, params) -> ctx -> false);
RegionTriggerRegistry.registerCustomHandler("mypack:my_check", (region, params) -> ctx -> false);

// 3. 事件驱动直接触发解锁
RegionUnlockApi.unlockRegionServer(server, player, dimensionId, "emerald_valley", anchorPos, true);
```

---

## 四、单人暗烘与多人联机配置说明

### 4.1 单人暗烘目录与进度
- 默认存放在 `<world_save>/diorama_explore/prebaked/<diorama_style_folder>/`（可在“探索渲染”设置页切换为存放在 Diorama 默认目录）。
- 进度文件：`prebaked_progress.bin`（按区块记录已暗烘标记，重进世界自动断点续烘，绝不二次重复烘焙）。
- 解锁进度文件：`unlocked_regions.json`。

### 4.2 独立服务端配置（`config/diorama-explore-radius-server.json`）

```json
{
  "shareMode": "GLOBAL",
  "serverSyncMinLod": 3,
  "maxKilobytesPerSecondPerPlayer": 150,
  "allowClientTileUpload": false,
  "serverPrebakedTilesDir": "world/diorama_explore/prebaked"
}
```

| 字段 | 可选值 | 说明 |
| :--- | :--- | :--- |
| `shareMode` | `"GLOBAL"` / `"TEAM"` / `"PLAYER"` | 进度共享策略：全服共享 / 原版队伍共享 / 个人独立 |
| `serverSyncMinLod` | `-1` 或 `0` ~ `11` | 服务端向客户端下发的最高精细瓦片层级（默认 `3`，`-1` 表示只同步解锁状态不传瓦片） |
| `maxKilobytesPerSecondPerPlayer` | `10` ~ `2048` | 每位玩家的瓦片同步带宽上限（KB/s，默认 `150`） |
| `allowClientTileUpload` | `true` / `false` | 是否允许客户端将自己渲染好的高层概览瓦片上传给服务端共享（默认 `false`） |
| `serverPrebakedTilesDir` | 路径字符串 | 服务端预置 `.omt` 瓦片根目录 |
