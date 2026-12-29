package dev.diorama.exploreradius;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import dev.diorama.exploreradius.net.ExploreNetworkProtocol;
import dev.diorama.exploreradius.net.ServerExploreConfig;
import dev.diorama.exploreradius.net.ServerRegionManager;
import dev.diorama.exploreradius.region.RegionCondition;
import dev.diorama.exploreradius.region.RegionRegistry;
import dev.diorama.exploreradius.region.RegionTriggerFramework;
import dev.diorama.exploreradius.region.RegionUnlockApi;
import dev.diorama.exploreradius.region.TriggerExpressionEngine;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;

/**
 * Common entrypoint loaded on both dedicated servers and clients.
 * Strictly server-safe: never references client-only classes.
 */
public final class DioramaExploreCommonMod implements ModInitializer {
    @Override
    public void onInitialize() {
        ServerExploreConfig.load();

        ServerLifecycleEvents.SERVER_STARTED.register(ServerRegionManager::start);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> ServerRegionManager.stop());

        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            ServerRegionManager mgr = ServerRegionManager.get();
            if (mgr != null) {
                mgr.onPlayerJoin(handler.player);
            }
        });

        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            ServerRegionManager mgr = ServerRegionManager.get();
            if (mgr != null) {
                mgr.onPlayerDisconnect(handler.player);
            }
        });

        ServerTickEvents.END_SERVER_TICK.register(server -> {
            ServerRegionManager mgr = ServerRegionManager.get();
            if (mgr != null) {
                mgr.tickTransfers();
            }
            // Run authoritative trigger evaluation on BOTH integrated server (singleplayer/LAN)
            // and dedicated servers so hidden scoreboards (e.g. Drehmal 'towers') and advancements
            // are always 100% visible without client sync limitations.
            RegionTriggerFramework.tickServer(server);
        });

        ServerPlayNetworking.registerGlobalReceiver(ExploreNetworkProtocol.TILE_REQUEST, (server, player, handler, buf, responseSender) -> {
            String dim = buf.readUtf();
            String regionId = buf.readUtf();
            server.execute(() -> {
                ServerRegionManager mgr = ServerRegionManager.get();
                if (mgr != null) {
                    mgr.handleTileRequest(player, dim, regionId);
                }
            });
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
            dispatcher.register(Commands.literal("dioramaexplore_server")
                .requires(src -> src.hasPermission(2))
                .then(Commands.literal("status").executes(ctx -> {
                    ServerExploreConfig cfg = ServerExploreConfig.get();
                    double estMb = ServerExploreConfig.estimateFull12kTrafficMb(cfg.serverSyncMinLod);
                    ctx.getSource().sendSuccess(() -> Component.literal(String.format(
                        "[Diorama Explore Server] shareMode=%s, syncMinLod=%d (12K全图预估 %.1f MB/人), rateCap=%d KB/s, clientUpload=%s",
                        cfg.shareMode, cfg.serverSyncMinLod, estMb, cfg.maxKilobytesPerSecondPerPlayer, cfg.allowClientTileUpload
                    )), false);
                    return 1;
                }))
                .then(Commands.literal("synclod")
                    .then(Commands.argument("lod", IntegerArgumentType.integer(-1, 11)).executes(ctx -> {
                        int lod = IntegerArgumentType.getInteger(ctx, "lod");
                        ServerExploreConfig.get().serverSyncMinLod = lod;
                        ServerExploreConfig.save();
                        double estMb = ServerExploreConfig.estimateFull12kTrafficMb(lod);
                        ctx.getSource().sendSuccess(() -> Component.literal(String.format(
                            "[Diorama Explore Server] 发包精细下限已设为 LOD %d（12K全图预估 %.1f MB/人；-1 表示关闭瓦片同步）",
                            lod, estMb
                        )), true);
                        return 1;
                    })))
                .then(Commands.literal("rate")
                    .then(Commands.argument("kbps", IntegerArgumentType.integer(10, 2048)).executes(ctx -> {
                        int kbps = IntegerArgumentType.getInteger(ctx, "kbps");
                        ServerExploreConfig.get().maxKilobytesPerSecondPerPlayer = kbps;
                        ServerExploreConfig.save();
                        ctx.getSource().sendSuccess(() -> Component.literal(
                            "[Diorama Explore Server] 单玩家同步带宽上限已设为 " + kbps + " KB/s"
                        ), true);
                        return 1;
                    })))
                .then(Commands.literal("sharemode")
                    .then(Commands.literal("global").executes(ctx -> setShareMode(ctx.getSource(), ServerExploreConfig.ShareMode.GLOBAL)))
                    .then(Commands.literal("team").executes(ctx -> setShareMode(ctx.getSource(), ServerExploreConfig.ShareMode.TEAM)))
                    .then(Commands.literal("player").executes(ctx -> setShareMode(ctx.getSource(), ServerExploreConfig.ShareMode.PLAYER))))
                .then(Commands.literal("expr")
                    .then(Commands.argument("code", StringArgumentType.greedyString()).executes(ctx -> {
                        String code = StringArgumentType.getString(ctx, "code");
                        ServerPlayer p = ctx.getSource().getPlayer();
                        RegionCondition.TriggerContext tc = new RegionCondition.TriggerContext(
                            ctx.getSource().getServer(), ctx.getSource().getLevel(), p, null, true
                        );
                        Object res = TriggerExpressionEngine.compile(code).eval(tc);
                        ctx.getSource().sendSuccess(() -> Component.literal(
                            "[Diorama Explore Expr] " + code + " => " + res + " (bool=" + TriggerExpressionEngine.toBool(res) + ")"
                        ), false);
                        return 1;
                    })))
                .then(Commands.literal("region")
                    .then(Commands.literal("reload").executes(ctx -> {
                        RegionRegistry.reload(ctx.getSource().getServer().getWorldPath(LevelResource.ROOT));
                        ctx.getSource().sendSuccess(() -> Component.literal("[Diorama Explore Server] 已重载服务端静态区域配置"), true);
                        return 1;
                    }))
                    .then(Commands.literal("unlock")
                        .then(Commands.argument("regionId", StringArgumentType.word())
                            .executes(ctx -> {
                                String id = StringArgumentType.getString(ctx, "regionId");
                                String dim = ctx.getSource().getLevel().dimension().location().toString();
                                ServerPlayer p = ctx.getSource().getPlayer();
                                boolean ok = RegionUnlockApi.unlockRegionServer(ctx.getSource().getServer(), p, dim, id, null, true);
                                ctx.getSource().sendSuccess(() -> Component.literal(
                                    ok ? "[Diorama Explore Server] 已开放区域: " + id : "[Diorama Explore Server] 未找到区域: " + id
                                ), true);
                                return ok ? 1 : 0;
                            })
                            .then(Commands.argument("target", EntityArgument.player()).executes(ctx -> {
                                String id = StringArgumentType.getString(ctx, "regionId");
                                ServerPlayer target = EntityArgument.getPlayer(ctx, "target");
                                String dim = target.level().dimension().location().toString();
                                boolean ok = RegionUnlockApi.unlockRegionServer(ctx.getSource().getServer(), target, dim, id, null, true);
                                ctx.getSource().sendSuccess(() -> Component.literal(
                                    ok ? "[Diorama Explore Server] 已为 " + target.getScoreboardName() + " 开放区域: " + id
                                       : "[Diorama Explore Server] 未找到区域: " + id
                                ), true);
                                return ok ? 1 : 0;
                            }))))))
        );
    }

    private static int setShareMode(net.minecraft.commands.CommandSourceStack src, ServerExploreConfig.ShareMode mode) {
        ServerExploreConfig.get().shareMode = mode;
        ServerExploreConfig.save();
        src.sendSuccess(() -> Component.literal("[Diorama Explore Server] 联机进度共享模式已设为: " + mode), true);
        return 1;
    }
}
