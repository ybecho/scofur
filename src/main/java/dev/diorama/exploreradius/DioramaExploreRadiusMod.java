package dev.diorama.exploreradius;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import dev.diorama.MapSession;
import dev.diorama.exploreradius.cinematic.UnlockCinematicController;
import dev.diorama.exploreradius.cinematic.WorldBeamRenderer;
import dev.diorama.exploreradius.net.ClientNetworkState;
import dev.diorama.exploreradius.region.ClientRegionUnlockHandler;
import dev.diorama.exploreradius.region.RegionGridIndex;
import dev.diorama.exploreradius.region.RegionRegistry;
import dev.diorama.exploreradius.region.RegionUnlockApi;
import dev.diorama.exploreradius.region.SilentPrebakeManager;
import java.util.stream.Collectors;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/**
 * Client entrypoint for Diorama Explore Radius & Region Reveal v2.0.
 */
public final class DioramaExploreRadiusMod implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        ExploreConfig.load();
        ExploredChunkStore.setChunkDwellListener(HeatmapCache::invalidateChunk);
        RegionUnlockApi.registerClientHandler(ClientRegionUnlockHandler::unlock);
        RegionRegistry.reload(null);

        ClientNetworkState.registerClientReceivers();
        WorldRenderEvents.AFTER_TRANSLUCENT.register(WorldBeamRenderer::render);
        ClientTickEvents.END_CLIENT_TICK.register(client -> UnlockCinematicController.tickClient());
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> UnlockCinematicController.cancel());

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
            dispatcher.register(ClientCommandManager.literal("dioramaexplore")
                .executes(ctx -> {
                    ExploreConfig cfg = ExploreConfig.get();
                    HardwareProfiler.HardwareInfo hw = HardwareProfiler.current();
                    HardwareProfiler.UsageEstimate est = HardwareProfiler.estimate(cfg);
                    SilentPrebakeManager pre = SilentPrebakeManager.active();
                    String preInfo = pre != null
                        ? (pre.bakedCount() + "/" + pre.totalPlannedCount())
                        : "off";
                    String netInfo = ClientNetworkState.isConnectedToModdedServer()
                        ? ("moddedServer(minLod=" + ClientNetworkState.serverSyncMinLod() + ",mode=" + ClientNetworkState.serverShareMode() + ")")
                        : "local/vanilla";
                    ctx.getSource().sendFeedback(Component.literal(String.format(
                        "[Diorama Explore v2] enabled=%s, radius=%dc (%dm, %s), pinLOD=%d..11, streamCap=%d, est12K=%.0fMB[%s], DXT5=%s(%s), safety=%s, prebake=%s, net=%s",
                        cfg.enabled, cfg.radiusChunks, cfg.radiusChunks * 16, cfg.circular ? "circle" : "square",
                        cfg.pinnedMinLod, cfg.maxStreamingTiles, est.totalVramMb(), est.risk(),
                        cfg.gpuTextureCompression, hw.compressionSupported() ? "ok" : "unsupported",
                        cfg.autoSafetyGuard, preInfo, netInfo
                    )));
                    return 1;
                })
                .then(ClientCommandManager.literal("on").executes(ctx -> {
                    ExploreConfig.get().enabled = true;
                    ExploreConfig.save();
                    ctx.getSource().sendFeedback(Component.literal("[Diorama Explore] 已开启自定义探索绘制距离"));
                    return 1;
                }))
                .then(ClientCommandManager.literal("off").executes(ctx -> {
                    ExploreConfig.get().enabled = false;
                    ExploreConfig.save();
                    ctx.getSource().sendFeedback(Component.literal("[Diorama Explore] 已关闭自定义探索绘制距离"));
                    return 1;
                }))
                .then(ClientCommandManager.literal("radius")
                    .then(ClientCommandManager.argument("chunks",
                            IntegerArgumentType.integer(ExploreConfig.MIN_RADIUS_CHUNKS, ExploreConfig.MAX_RADIUS_CHUNKS))
                        .executes(ctx -> {
                            int r = IntegerArgumentType.getInteger(ctx, "chunks");
                            ExploreConfig.get().radiusChunks = r;
                            ExploreConfig.save();
                            ctx.getSource().sendFeedback(Component.literal(
                                "[Diorama Explore] 探索半径已设为 " + r + " 区块 (" + (r * 16) + " 格)"));
                            return 1;
                        })))
                .then(ClientCommandManager.literal("shape")
                    .then(ClientCommandManager.literal("circle").executes(ctx -> {
                        ExploreConfig.get().circular = true;
                        ExploreConfig.save();
                        ctx.getSource().sendFeedback(Component.literal("[Diorama Explore] 探索范围形状: 圆形"));
                        return 1;
                    }))
                    .then(ClientCommandManager.literal("square").executes(ctx -> {
                        ExploreConfig.get().circular = false;
                        ExploreConfig.save();
                        ctx.getSource().sendFeedback(Component.literal("[Diorama Explore] 探索范围形状: 方形"));
                        return 1;
                    })))
                .then(ClientCommandManager.literal("updateseen")
                    .then(ClientCommandManager.literal("on").executes(ctx -> {
                        ExploreConfig.get().allowExploredUpdates = true;
                        ExploreConfig.save();
                        ctx.getSource().sendFeedback(Component.literal("[Diorama Explore] 已探索区块实时刷新: 开启"));
                        return 1;
                    }))
                    .then(ClientCommandManager.literal("off").executes(ctx -> {
                        ExploreConfig.get().allowExploredUpdates = false;
                        ExploreConfig.save();
                        ctx.getSource().sendFeedback(Component.literal("[Diorama Explore] 已探索区块实时刷新: 关闭"));
                        return 1;
                    })))
                .then(ClientCommandManager.literal("lod")
                    .then(ClientCommandManager.argument("minLod",
                            IntegerArgumentType.integer(ExploreConfig.MIN_PINNED_LOD, ExploreConfig.MAX_PINNED_LOD))
                        .executes(ctx -> {
                            int lod = IntegerArgumentType.getInteger(ctx, "minLod");
                            ExploreConfig cfg = ExploreConfig.get();
                            cfg.pinnedMinLod = lod;
                            HardwareProfiler.enforceSafety(cfg);
                            ExploreConfig.save();
                            applyCacheReset();
                            HardwareProfiler.UsageEstimate est = HardwareProfiler.estimate(cfg);
                            ctx.getSource().sendFeedback(Component.literal(String.format(
                                "[Diorama Explore] 常驻底图已设为 LOD %d~11（12K预估总显存 %.0f MB [%s]）",
                                cfg.pinnedMinLod, est.totalVramMb(), est.risk()
                            )));
                            return 1;
                        })))
                .then(ClientCommandManager.literal("compress")
                    .then(ClientCommandManager.literal("on").executes(ctx -> {
                        ExploreConfig cfg = ExploreConfig.get();
                        if (!CompressedTileTextures.probeSupportOnRenderThread()) {
                            ctx.getSource().sendFeedback(Component.literal("[Diorama Explore] 当前显卡驱动不支持 DXT5 纹理压缩: " + CompressedTileTextures.statusText()));
                            return 0;
                        }
                        cfg.gpuTextureCompression = true;
                        ExploreConfig.save();
                        applyCacheReset();
                        ctx.getSource().sendFeedback(Component.literal("[Diorama Explore] 已开启 GPU DXT5 瓦片纹理压缩（显存约降 75%）"));
                        return 1;
                    }))
                    .then(ClientCommandManager.literal("off").executes(ctx -> {
                        ExploreConfig.get().gpuTextureCompression = false;
                        ExploreConfig.save();
                        applyCacheReset();
                        ctx.getSource().sendFeedback(Component.literal("[Diorama Explore] 已关闭 GPU 纹理压缩"));
                        return 1;
                    })))
                .then(ClientCommandManager.literal("recommend").executes(ctx -> {
                    HardwareProfiler.probe();
                    HardwareProfiler.RecommendedSettings rec = HardwareProfiler.applyRecommended(ExploreConfig.get());
                    applyCacheReset();
                    ctx.getSource().sendFeedback(Component.literal(
                        "[Diorama Explore] 已应用推荐配置: " + rec.reason()
                    ));
                    return 1;
                }))
                .then(ClientCommandManager.literal("heatmap")
                    .then(ClientCommandManager.literal("on").executes(ctx -> {
                        ExploreConfig.get().heatmapEnabled = true;
                        ExploreConfig.save();
                        ctx.getSource().sendFeedback(Component.literal("[Diorama Explore] 已开启停留热力图叠加层"));
                        return 1;
                    }))
                    .then(ClientCommandManager.literal("off").executes(ctx -> {
                        ExploreConfig.get().heatmapEnabled = false;
                        ExploreConfig.save();
                        HeatmapCache.clear();
                        ctx.getSource().sendFeedback(Component.literal("[Diorama Explore] 已关闭停留热力图叠加层"));
                        return 1;
                    }))
                    .then(ClientCommandManager.literal("opacity")
                        .then(ClientCommandManager.argument("percent",
                                IntegerArgumentType.integer(ExploreConfig.MIN_HEATMAP_OPACITY, ExploreConfig.MAX_HEATMAP_OPACITY))
                            .executes(ctx -> {
                                int p = IntegerArgumentType.getInteger(ctx, "percent");
                                ExploreConfig.get().heatmapOpacity = p;
                                ExploreConfig.save();
                                ctx.getSource().sendFeedback(Component.literal("[Diorama Explore] 热力图不透明度已设为 " + p + "%"));
                                return 1;
                            })))
                    .then(ClientCommandManager.literal("reset").executes(ctx -> {
                        ExploredChunkStore store = ExploredChunkStore.active();
                        if (store != null) {
                            store.resetDwellTimes();
                            HeatmapCache.clear();
                            ctx.getSource().sendFeedback(Component.literal("[Diorama Explore] 已清空当前维度的区块停留计时"));
                        }
                        return 1;
                    })))
                .then(ClientCommandManager.literal("cache")
                    .then(ClientCommandManager.literal("on").executes(ctx -> {
                        ExploreConfig.get().cacheOptimizeEnabled = true;
                        ExploreConfig.save();
                        applyCacheReset();
                        ctx.getSource().sendFeedback(Component.literal("[Diorama Explore] 已开启分级瓦片缓存优化"));
                        return 1;
                    }))
                    .then(ClientCommandManager.literal("off").executes(ctx -> {
                        ExploreConfig.get().cacheOptimizeEnabled = false;
                        ExploreConfig.save();
                        ctx.getSource().sendFeedback(Component.literal("[Diorama Explore] 已恢复 Diorama 默认瓦片淘汰策略"));
                        return 1;
                    }))
                    .then(ClientCommandManager.literal("limit")
                        .then(ClientCommandManager.argument("tiles",
                                IntegerArgumentType.integer(ExploreConfig.MIN_STREAMING_TILES, ExploreConfig.MAX_STREAMING_TILES))
                            .executes(ctx -> {
                                int n = IntegerArgumentType.getInteger(ctx, "tiles");
                                ExploreConfig cfg = ExploreConfig.get();
                                cfg.maxStreamingTiles = n;
                                HardwareProfiler.enforceSafety(cfg);
                                ExploreConfig.save();
                                ctx.getSource().sendFeedback(Component.literal("[Diorama Explore] 流式瓦片缓存上限已设为 " + cfg.maxStreamingTiles));
                                return 1;
                            }))))
                .then(ClientCommandManager.literal("region")
                    .then(ClientCommandManager.literal("reload").executes(ctx -> {
                        RegionRegistry.reloadLast();
                        ctx.getSource().sendFeedback(Component.literal("[Diorama Explore] 已重新加载静态区域配置文件"));
                        return 1;
                    }))
                    .then(ClientCommandManager.literal("list").executes(ctx -> {
                        Minecraft mc = Minecraft.getInstance();
                        if (mc.level == null) {
                            return 0;
                        }
                        String dim = mc.level.dimension().location().toString();
                        RegionGridIndex idx = RegionRegistry.indexFor(dim);
                        ExploredChunkStore store = ExploredChunkStore.active();
                        if (idx.isEmpty()) {
                            ctx.getSource().sendFeedback(Component.literal("[Diorama Explore] 当前维度未配置任何静态区域"));
                            return 1;
                        }
                        String summary = idx.regions().stream()
                            .map(r -> r.definition().id + "(" + r.definition().name + ":"
                                + (store != null && store.isRegionUnlocked(r.definition().id) ? "已开放" : "未开放") + ")")
                            .collect(Collectors.joining(", "));
                        ctx.getSource().sendFeedback(Component.literal("[Diorama Explore] 区域列表: " + summary));
                        return 1;
                    }))
                    .then(ClientCommandManager.literal("unlock")
                        .then(ClientCommandManager.argument("regionId", StringArgumentType.word()).executes(ctx -> {
                            Minecraft mc = Minecraft.getInstance();
                            if (mc.level == null) {
                                return 0;
                            }
                            String dim = mc.level.dimension().location().toString();
                            String id = StringArgumentType.getString(ctx, "regionId");
                            boolean ok = RegionUnlockApi.unlockRegionClient(dim, id, null, true);
                            ctx.getSource().sendFeedback(Component.literal(
                                ok ? "[Diorama Explore] 已触发区域全开放: " + id
                                   : "[Diorama Explore] 未找到区域 ID: " + id
                            ));
                            return ok ? 1 : 0;
                        }))))
                .then(ClientCommandManager.literal("cinematic")
                    .then(ClientCommandManager.literal("cancel").executes(ctx -> {
                        UnlockCinematicController.cancel();
                        ctx.getSource().sendFeedback(Component.literal("[Diorama Explore] 已停止解锁演出动画"));
                        return 1;
                    }))))
        );
    }

    private static void applyCacheReset() {
        MapSession session = MapSession.get();
        if (session != null && (Object) session.map() instanceof MapLevelBridge bridge) {
            bridge.der$applyCacheSettingsNow();
        }
    }
}
