# Wayfarer Atlas — Roadmap & TODO

## P1 · 局部区域持久化高清渲染（Per-Region / Local High-Res Pinning）

- **需求背景**：在保持 12K 全局底图低显存占用（如全局常驻 `LOD 4~11`）的同时，允许对**特定重点区域**（如主城、王都、核心据点或玩家指定的高清区）启用**局部持久化高清渲染（如常驻 `LOD 0` 或 `LOD 1` 不被 LRU 淘汰）**，缩放/拖动回访该区域时零等待、始终清晰。
- **规划设计**：
  1. **配置驱动（地图包 & 玩家自定义）**：
     - 在 `regions/*.json` 的单个区域支持可选字段 `"persistentPinLod": 0`（或 `1`）；
     - 同时支持玩家在游戏内或 `client.json` 自定义局部高清持久化区域（矩形/圆形/选定区域 ID）。
  2. **显存与安全护栏**：
     - 在 `MapLevelMixin` 的分级淘汰（`der$tieredLruEvict`）与预热（`der$tieredPrewarmAndRefresh`）中，为命中的局部高清瓦片集合增加白名单保护（永不被普通流式 LRU 淘汰）；
     - 独立计算局部高清瓦片占用的显存，纳入 `HardwareProfiler` 预估面板并受「性能安全自动回退」保护，防止配置过大导致 OOM/爆显存。
  3. **持久化加载**：
     - 局部高清瓦片落盘后自动在进档时低优先级异步预热进显存（可配合 DXT5 压缩将单张 LOD 0 从 ~1 MB 降至 ~256 KB）。
