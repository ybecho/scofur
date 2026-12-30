# Wayfarer Atlas — Roadmap & TODO

## [DONE v1.4.0] P1 · 局部区域持久化高清渲染（Per-Region / Local High-Res Pinning）

- **已落地实现**：
  1. **配置驱动（地图包 & 玩家自定义）**：
     - `regions/*.json` 的单个区域支持可选字段 `"persistentPinLod": 0` / `1` / `2`（默认 `-1` 跟随全局）；
     - `client.json` 支持 `persistentHdRegions` 按区域 ID 覆盖持久化高清等级，并可在「显存LOD → 局部持久化高清区 (P1)」界面实时切换。
  2. **统一中枢与显存安全护栏**：
     - 由 `AtlasTilePolicy.pinnedHdTileKeys` / `AtlasTilePolicy.isPinned` 统一计算并缓存局部高清瓦片白名单（硬上限 `MAX_PINNED_HD_TILES = 1200` 防止爆显存）；
     - `HardwareProfiler.estimate` 已将局部高清常驻瓦片纳入实时显存预估与风险分级；
     - `MapLevelMixin` 在进档预热阶段自动低优先级异步预热已探索的局部高清瓦片，且在 LRU 淘汰时给予永久常驻保护。

## [DONE v1.4.0] 极速高颜值 Chunk-Push 概览预烘焙器（OverviewTileBaker）

- 已将 `OverviewTileBaker` 从像素射线拉区块重写为 **Chunk-Push 按区块推像素 + Z-Buffer**，每个区块严格只读 1 次（单线程堆内存恒定 ~2 MB，零 GC 停顿），并补齐悬崖/建筑侧面色（`looks.side`）、西南太阳方向投射长阴影、山谷 AO、水深透射与线性通透色调映射。
