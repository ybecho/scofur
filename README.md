# 更好的德雷马尔 (Better Drehmal) v1.0.2 — 1.20.1 Fabric

面向《德雷马尔：神化》(MC 1.20.1 Fabric) 的原版风格探索辅助与进度归档模组。

## 本版新增与主要配置项

- **发现地点 + 坐标组合显示**：阅读器顶部新增独立一行 `发现于: <地点>`（默认优先取玩家刚触发的 76 个中文原生探索地标，其次匹配 Wiki 索引地点名，最后兜底为大区名）。
- **配置文件（全部设置收在 JSON 中，默认仅开启行者手记）**：
  - `config/better_drehmal.json`：
    - `codex.enabled`: 默认 `true`
    - `villagerReroll.enabled`: 默认 `false`
    - `loreRadar.enabled`: 默认 `false`
  - `config/better_drehmal_client.json`：
    - `codexBookNames`: 默认 `["德雷马尔行者手记"]`（仅限原版普通书 `minecraft:book` 改名）
    - `showFoundLocation`: 默认 `true`（仅显示已找到/已归档物品的发现地点）
    - `coordinateDisplayMode`: 默认 `"HIDDEN"`（隐藏全部坐标）；改为 `"FOUND_ONLY"` 时显示 `发现于: <地点> (x, y, z)`，未发现物品的坐标永不显示
    - `uncompletedSpoilerMode`: 默认 `"NONE"`（可选 `"NONE"` / `"HINT"` / `"GUIDE"`；已完成成就仅保留风物介绍）
    - `showInventoryButton` / `showPauseMenuButton`: 默认均为 `false`

## 上传 GitHub 云端一键编译

1. 新建仓库，解压本压缩包并将全部文件上传至仓库根目录。
2. 进入 **Actions** 运行 `Build Better Drehmal (1.20.1 Fabric)`。
3. 完成后在底部 **Artifacts** 可同时下载：
   - `better-drehmal-1.20.1-fabric`（编译好的 `.jar`）
   - `wiki-lore-index-check`（云端实际生成的 `lore_index.json`，可直接打开确认 `entries` 是否成功从 Wiki 拉到地点与坐标）。
