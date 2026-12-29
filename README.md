# Diorama Explore Radius & Region Reveal (1.20.1 Fabric, v2.0.0)

为最新 [Diorama](https://github.com/SunkenInTime/diorama) (`0.16.0+1.20.1`) 编写的探索渲染、12000×12000 大图低显存优化、区域全开放（七天神像式）与联机同步附属模组。

## 核心功能

1. **独立配置标签页「探索渲染」**
   - 所有配置移入 Diorama 设置界面的独立标签页「探索渲染」，实时显示硬件画像、12000×12000 预估显存占用与三档风险色标（绿/黄/红）。
2. **分级 LOD 显存缓存（LOD 11~2 可调）+ GPU 硬件纹理压缩（DXT5/BC3）**
   - 保护 `LOD >= pinnedMinLod`（默认 `4`）常驻显存永不淘汰，任意缩放拖拽绝不变云；`LOD < pinnedMinLod` 走按视口流式 LRU 淘汰。
   - 可选开启 OpenGL `GL_COMPRESSED_RGBA_S3TC_DXT5_EXT` 硬件纹理压缩（显存直降 ~75%），内置 16×16 真机探针检测，不支持的显卡自动回退 `RGBA8`。
   - 内置 **硬件性能探测 + 性能安全自动回退开关 + 一键推荐配置按钮**。
3. **模组自身内存瘦身**
   - `ExploredChunkStore` 升级为 32×32 Region 分块原始数组（`DER3`，兼容读取旧 `DER1/DER2`），56 万区块仅占 ~2.3 MB 堆内存。
   - `HeatmapCache` 默认降采样至 `128×128`（省 94% 热力图显存）并按脏区块局部刷新。
4. **区域全开放系统 + 后台渐进暗烘 + 动态触发器框架**
   - 完整格式与动态函数注入规范见 [docs/REGION_AND_TRIGGER_SPEC.md](docs/REGION_AND_TRIGGER_SPEC.md)，示例见 [docs/examples/overworld_regions.example.json](docs/examples/overworld_regions.example.json)。
   - 支持不连片多边形、任意空洞、交界重叠归属以及可选 PNG 颜色掩码图。
   - 单人模式下后台低优先级渐进预烘未渲染区域至独立 `prebaked/` 目录（默认随存档保存，绝不二次重复渲染且绝不提前剧透），解锁瞬间按区块精准裁剪合入正式地图。
5. **多人联机双端检测与可配置 LOD 限速同步**
   - 服务端配置文件 `config/diorama-explore-radius-server.json`，支持 `GLOBAL` / `TEAM` / `PLAYER` 三种共享进度模式，可配置服务端瓦片下发精细下限 `serverSyncMinLod`（默认 `LOD 3`）与每玩家 KB/s 带宽上限。
6. **仿原神区域开放演出动画**
   - 解锁区域时在前方一格（或触发点）升起光柱 → 相机平滑拉高俯视地面与玩家 → 触发点炸开粒子与 3D 发光光圈扩散至屏外 → 自动打开全屏地图聚焦区域 → 地标图标由灰变彩并伴随圆形迷雾退散波纹与顶部标题横幅。

## 指令速查

### 客户端指令 `/dioramaexplore`
- `/dioramaexplore` 查看完整状态（含预估显存、硬件压缩、暗烘进度与联机状态）
- `/dioramaexplore lod <2-11>` / `compress on|off` / `recommend` / `cache on|off` / `cache limit <64-2048>`
- `/dioramaexplore on|off` / `radius <1-16>` / `shape circle|square` / `updateseen on|off`
- `/dioramaexplore heatmap on|off` / `opacity <20-90>` / `reset`
- `/dioramaexplore region list` / `region reload` / `region unlock <regionId>` / `cinematic cancel`

### 服务端管理员指令 `/dioramaexplore_server`
- `/dioramaexplore_server status` 查看共享模式、同步 LOD 层级与 12K 流量预估
- `/dioramaexplore_server synclod <-1..11>` / `rate <10..2048>` / `sharemode global|team|player`
- `/dioramaexplore_server region reload` / `region unlock <regionId> [player]`
