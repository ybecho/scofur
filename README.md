# 更好的德雷马尔 (Better Drehmal) v2.2.1 — 1.20.1 Fabric

面向《德雷马尔：神化》(Minecraft 1.20.1 Fabric) 的**纯双端**星图成就、探索手记与收集物图鉴模组。

## v2.2.1 更新内容

1. **高清原画级 UI 材质内置复刻（`assets/better_drehmal/textures/gui/`）**：
   - `codex_shell.png`（960×660）：完整复刻古铜金雕饰外框、四角发光青色晶体宝石、青色古符文边框、八角星盘标题铭牌（无版本号）与底部状态栏。
   - `codex_close_btn.png` / `codex_close_btn_hover.png`：位于右上角宝石左侧的矩形青铜 `关闭 (Esc)` 按钮。
   - `codex_tab_active.png` / `codex_tab_inactive.png` + `codex_tab_icons.png`：顶部 4 个页签（总览统计 / 星图成就 / 剧情书库 / 收集物）及其高清专属图标。
   - `codex_nodes.png`（512×128）+ `codex_controls.png`：高清圆形发光星图节点环与缩放控制按钮，等比自适应任何分辨率。
2. **纯双端权威架构 + 外置 `config/better_drehmal/` 热重载**：支持 `/betterdrehmal reload`、服务端 GZIP 脱敏同步、UUID 私人池独立落盘可删除、全息防乱码拦截与 Mod Menu 适配（默认严格防剧透）。
