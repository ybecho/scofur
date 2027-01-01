package dev.wayfareratlas;

import com.google.gson.Gson;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import dev.wayfareratlas.codex.BookFingerprint;
import dev.wayfareratlas.codex.CatalogLoader;
import dev.wayfareratlas.codex.CodexExpressionFunctions;
import dev.wayfareratlas.codex.HolotextDetector;
import dev.wayfareratlas.codex.LoreRadarScanner;
import dev.wayfareratlas.codex.PlayerCodexData;
import dev.wayfareratlas.codex.PrivateCodexStorage;
import dev.wayfareratlas.codex.ProgressionManager;
import dev.wayfareratlas.codex.VillagerRerollService;
import dev.wayfareratlas.codex.WayfarerCodexItem;
import dev.wayfareratlas.config.WayfarerServerConfig;
import dev.wayfareratlas.net.ServerRegionManager;
import dev.wayfareratlas.net.WayfarerPackets;
import dev.wayfareratlas.region.FunctionInterceptorRegistry;
import dev.wayfareratlas.region.RegionCondition;
import dev.wayfareratlas.region.RegionRegistry;
import dev.wayfareratlas.region.RegionTriggerFramework;
import dev.wayfareratlas.region.RegionUnlockApi;
import dev.wayfareratlas.region.TriggerExpressionEngine;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.LecternBlockEntity;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Unified common entrypoint for Wayfarer Atlas loaded on both dedicated servers and clients.
 * Strictly server-safe: never references client-only or map-backend classes.
 */
public final class WayfarerAtlasCommonMod implements ModInitializer {
    public static final String MOD_ID = "wayfarer_atlas";
    public static final String MOD_VERSION = "1.0.5";
    public static final Logger LOGGER = LoggerFactory.getLogger("wayfarer-atlas");

    public static final Item WAYFARER_CODEX_ITEM = new WayfarerCodexItem(
        new Item.Properties().stacksTo(1).rarity(Rarity.RARE)
    );

    private static final Gson GSON = new Gson();
    private static long serverTickCounter = 0L;

    @Override
    public void onInitialize() {
        Registry.register(BuiltInRegistries.ITEM, new ResourceLocation(MOD_ID, "wayfarer_codex"), WAYFARER_CODEX_ITEM);
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.TOOLS_AND_UTILITIES)
            .register(entries -> entries.accept(WAYFARER_CODEX_ITEM));

        WayfarerServerConfig.load();
        CatalogLoader.loadAll(null);
        FunctionInterceptorRegistry.reload(null);
        CodexExpressionFunctions.initCommon();

        registerLifecycle();
        registerWorldInteractions();
        registerC2SHandlers();
        registerServerTick();
        registerCommands();

        LOGGER.info("Wayfarer Atlas v{} common engine initialized (Map-Agnostic Dual-Side Architecture).", MOD_VERSION);
    }

    private void registerLifecycle() {
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            Path worldRoot = server.getWorldPath(LevelResource.ROOT);
            ServerRegionManager.start(server);
            FunctionInterceptorRegistry.reload(worldRoot);
            CatalogLoader.loadAll(worldRoot);
            PrivateCodexStorage.init(server);
            ProgressionManager.clearAllCaches();
        });

        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            ProgressionManager.clearAllCaches();
            PrivateCodexStorage.shutdown();
            ServerRegionManager.stop();
        });

        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            ServerPlayer player = handler.getPlayer();
            ServerRegionManager mgr = ServerRegionManager.get();
            if (mgr != null) {
                mgr.onPlayerJoin(player);
            }

            sendCodexHandshake(player);
            PlayerCodexData data = PrivateCodexStorage.get(player.getUUID());
            if (WayfarerServerConfig.get().codex.enabled && !data.codexItemGranted) {
                boolean alreadyHasCodex = false;
                for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
                    if (player.getInventory().getItem(i).is(WAYFARER_CODEX_ITEM)) {
                        alreadyHasCodex = true;
                        break;
                    }
                }
                if (!alreadyHasCodex) {
                    ItemStack codex = new ItemStack(WAYFARER_CODEX_ITEM);
                    if (!player.getInventory().add(codex)) {
                        player.drop(codex, false);
                    }
                }
                data.codexItemGranted = true;
                PrivateCodexStorage.markDirty(player.getUUID());
                PrivateCodexStorage.saveIfDirty(player.getUUID());
            }
            ProgressionManager.updateExplorationAndDiscoveries(player, data);
            syncCatalogsToPlayer(player, data);
            syncSummaryToPlayer(player, data);
        });

        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            ServerPlayer player = handler.getPlayer();
            ServerRegionManager mgr = ServerRegionManager.get();
            if (mgr != null) {
                mgr.onPlayerDisconnect(player);
            }
            ProgressionManager.clearPlayerCache(player.getUUID());
            PrivateCodexStorage.unloadPlayer(player.getUUID());
        });
    }

    private void registerWorldInteractions() {
        UseBlockCallback.EVENT.register((player, level, hand, hitResult) -> {
            if (!level.isClientSide && player instanceof ServerPlayer sp
                && WayfarerServerConfig.get().codex.archiveLecternsAndFrames) {
                BlockEntity be = level.getBlockEntity(hitResult.getBlockPos());
                if (be instanceof LecternBlockEntity lectern && lectern.hasBook()) {
                    ItemStack book = lectern.getBook();
                    CatalogLoader.LoreIndexEntry added = ProgressionManager.archiveWorldBook(sp, book);
                    if (added != null) {
                        PlayerCodexData data = PrivateCodexStorage.get(sp.getUUID());
                        sendEntryBody(sp, added);
                        sendToast(sp, "hud.wayfarer_atlas.book_archived", BookFingerprint.resolveDisplayTitle(added));
                        List<CatalogLoader.AdvancementNode> unlocked = ProgressionManager.evaluateAdvancements(sp, data);
                        notifyUnlocked(sp, unlocked);
                        syncSummaryToPlayer(sp, data);
                    }
                }
            }
            return InteractionResult.PASS;
        });

        UseEntityCallback.EVENT.register((player, level, hand, entity, hitResult) -> {
            if (!level.isClientSide && player instanceof ServerPlayer sp
                && WayfarerServerConfig.get().codex.archiveLecternsAndFrames
                && entity instanceof ItemFrame frame) {
                ItemStack held = frame.getItem();
                CatalogLoader.LoreIndexEntry added = ProgressionManager.archiveWorldBook(sp, held);
                if (added != null) {
                    PlayerCodexData data = PrivateCodexStorage.get(sp.getUUID());
                    sendEntryBody(sp, added);
                    sendToast(sp, "hud.wayfarer_atlas.book_archived", BookFingerprint.resolveDisplayTitle(added));
                    List<CatalogLoader.AdvancementNode> unlocked = ProgressionManager.evaluateAdvancements(sp, data);
                    notifyUnlocked(sp, unlocked);
                    syncSummaryToPlayer(sp, data);
                }
            }
            return InteractionResult.PASS;
        });
    }

    private void registerC2SHandlers() {
        ServerPlayNetworking.registerGlobalReceiver(WayfarerPackets.TILE_REQUEST, (server, player, handler, buf, sender) -> {
            String dim = buf.readUtf();
            String regionId = buf.readUtf();
            server.execute(() -> {
                ServerRegionManager mgr = ServerRegionManager.get();
                if (mgr != null) {
                    mgr.handleTileRequest(player, dim, regionId);
                }
            });
        });

        ServerPlayNetworking.registerGlobalReceiver(WayfarerPackets.C2S_ABSORB_LIGHT_ORB, (server, player, handler, buf, sender) -> {
            String dim = buf.readUtf(128);
            String regionId = buf.readUtf(128);
            server.execute(() -> {
                ServerRegionManager mgr = ServerRegionManager.get();
                if (mgr == null || player == null) return;
                if (!player.level().dimension().location().toString().equals(dim)) return;
                dev.wayfareratlas.region.RegionGridIndex.CompiledRegion cr = dev.wayfareratlas.region.RegionRegistry.region(dim, regionId);
                if (cr == null) return;
                net.minecraft.core.BlockPos orbPos = cr.effectiveOrbPos();
                if (orbPos != null && player.distanceToSqr(orbPos.getX() + 0.5, orbPos.getY() + 2.0, orbPos.getZ() + 0.5) > 576.0) {
                    return; // Anti-spoof distance check (24 blocks)
                }
                mgr.unlockRegion(server, player, dim, regionId, cr.effectiveCinematicAnchor(), true);
            });
        });

        ServerPlayNetworking.registerGlobalReceiver(WayfarerPackets.C2S_OPEN_CODEX, (server, player, handler, buf, sender) -> {
            server.execute(() -> {
                if (!WayfarerServerConfig.get().codex.enabled) return;
                PlayerCodexData data = PrivateCodexStorage.get(player.getUUID());
                if (!data.codexOpened) {
                    data.codexOpened = true;
                    PrivateCodexStorage.markDirty(player.getUUID());
                }
                ProgressionManager.updateExplorationAndDiscoveries(player, data);
                List<CatalogLoader.AdvancementNode> unlocked = ProgressionManager.evaluateAdvancements(player, data);
                notifyUnlocked(player, unlocked);
                syncSummaryToPlayer(player, data);
            });
        });

        ServerPlayNetworking.registerGlobalReceiver(WayfarerPackets.C2S_REQ_ENTRY_BODY, (server, player, handler, buf, sender) -> {
            String entryId = buf.readUtf(128);
            server.execute(() -> {
                PlayerCodexData data = PrivateCodexStorage.get(player.getUUID());
                if (!data.unlockedEntries.containsKey(entryId)) return;
                CatalogLoader.LoreIndexEntry master = CatalogLoader.findLoreById(entryId);
                if (master == null) return;
                sendEntryBody(player, master);
            });
        });

        ServerPlayNetworking.registerGlobalReceiver(WayfarerPackets.C2S_TOGGLE_ENTRY_FLAG, (server, player, handler, buf, sender) -> {
            String entryId = buf.readUtf(128);
            String flag = buf.readUtf(32);
            boolean val = buf.readBoolean();
            server.execute(() -> {
                PlayerCodexData data = PrivateCodexStorage.get(player.getUUID());
                PlayerCodexData.EntryState state = data.unlockedEntries.get(entryId);
                if (state == null) return;
                switch (flag) {
                    case "read" -> state.read = val;
                    case "favorite" -> state.favorite = val;
                    case "hidden" -> state.hidden = val;
                    default -> {
                        return;
                    }
                }
                PrivateCodexStorage.markDirty(player.getUUID());
                PrivateCodexStorage.saveIfDirty(player.getUUID());
                syncSummaryToPlayer(player, data);
            });
        });

        ServerPlayNetworking.registerGlobalReceiver(WayfarerPackets.C2S_DELETE_ENTRY, (server, player, handler, buf, sender) -> {
            String entryId = buf.readUtf(128);
            server.execute(() -> {
                if (PrivateCodexStorage.deleteEntry(player.getUUID(), entryId)) {
                    syncSummaryToPlayer(player, PrivateCodexStorage.get(player.getUUID()));
                }
            });
        });

        ServerPlayNetworking.registerGlobalReceiver(WayfarerPackets.C2S_SCAN_INVENTORY, (server, player, handler, buf, sender) -> {
            server.execute(() -> {
                PlayerCodexData data = PrivateCodexStorage.get(player.getUUID());
                int prevCollectibles = data.collectedCollectibles.size();
                boolean changed = ProgressionManager.updateExplorationAndDiscoveries(player, data);
                List<CatalogLoader.LoreIndexEntry> newlyUnlockedLore = new ArrayList<>();
                int added = ProgressionManager.scanInventory(player, player.getInventory(), data, newlyUnlockedLore);
                for (CatalogLoader.LoreIndexEntry entry : newlyUnlockedLore) {
                    sendEntryBody(player, entry);
                }
                List<CatalogLoader.AdvancementNode> unlocked = ProgressionManager.evaluateAdvancements(player, data);
                notifyUnlocked(player, unlocked);
                if (changed || added > 0 || !unlocked.isEmpty()) {
                    PrivateCodexStorage.saveIfDirty(player.getUUID());
                }
                if (data.collectedCollectibles.size() > prevCollectibles) {
                    syncCatalogsToPlayer(player, data);
                    broadcastSharedCollectiblesIfNew(server, player, data);
                }
                syncSummaryToPlayer(player, data);
            });
        });

        ServerPlayNetworking.registerGlobalReceiver(WayfarerPackets.C2S_UPDATE_SERVER_CONFIG, (server, player, handler, buf, sender) -> {
            boolean codexOn = buf.readBoolean();
            boolean radarOn = buf.readBoolean();
            boolean rerollOn = buf.readBoolean();
            server.execute(() -> {
                if (!server.isSingleplayer() && !player.hasPermissions(2)) return;
                WayfarerServerConfig cfg = WayfarerServerConfig.get();
                cfg.codex.enabled = codexOn;
                cfg.loreRadar.enabled = radarOn;
                cfg.villagerReroll.enabled = rerollOn;
                WayfarerServerConfig.save();
                for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                    sendCodexHandshake(p);
                }
            });
        });

        ServerPlayNetworking.registerGlobalReceiver(WayfarerPackets.C2S_REROLL_TRADES, (server, player, handler, buf, sender) -> {
            boolean autoMode = buf.readBoolean();
            String targetEnchantId = buf.readUtf(128);
            int minLevel = buf.readInt();
            String keyword = buf.readUtf(64);
            int maxEmeralds = buf.readInt();
            server.execute(() -> {
                VillagerRerollService.RerollOutcome res = VillagerRerollService.handleReroll(
                    player, autoMode, targetEnchantId, minLevel, keyword, maxEmeralds
                );
                FriendlyByteBuf out = PacketByteBufs.create();
                out.writeBoolean(res.success());
                out.writeBoolean(res.matched());
                out.writeInt(res.attempts());
                out.writeUtf(res.message(), 128);
                ServerPlayNetworking.send(player, WayfarerPackets.S2C_REROLL_RESULT, out);
            });
        });
    }

    private void registerServerTick() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            serverTickCounter++;

            ServerRegionManager mgr = ServerRegionManager.get();
            if (mgr != null) {
                mgr.tickTransfers();
            }
            // Disabled in v1.9.1: region unlocks are now triggered exclusively via Light Orb absorption
            // RegionTriggerFramework.tickServer(server);

            if (serverTickCounter % 600 == 0) {
                PrivateCodexStorage.saveAllDirty();
            }

            if (serverTickCounter % 40 == 0) {
                for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                    PlayerCodexData data = PrivateCodexStorage.get(player.getUUID());
                    int prevCollectibles = data.collectedCollectibles.size();
                    boolean changed = ProgressionManager.updateLightweightExploration(player, data);
                    List<CatalogLoader.LoreIndexEntry> newlyUnlockedLore = new ArrayList<>();
                    int added = ProgressionManager.scanInventoryIfChanged(player, data, newlyUnlockedLore);
                    for (CatalogLoader.LoreIndexEntry entry : newlyUnlockedLore) {
                        sendEntryBody(player, entry);
                        sendToast(player, "hud.wayfarer_atlas.book_archived", BookFingerprint.resolveDisplayTitle(entry));
                    }
                    if (changed || added > 0) {
                        List<CatalogLoader.AdvancementNode> unlocked = ProgressionManager.evaluateAdvancements(player, data);
                        notifyUnlocked(player, unlocked);
                        if (data.collectedCollectibles.size() > prevCollectibles) {
                            syncCatalogsToPlayer(player, data);
                            broadcastSharedCollectiblesIfNew(server, player, data);
                        }
                        syncSummaryToPlayer(player, data);
                    }
                }
            }

            if (serverTickCounter % 10 == 0 && WayfarerServerConfig.get().codex.archiveDecodedHolotexts) {
                for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                    PlayerCodexData data = PrivateCodexStorage.get(player.getUUID());
                    List<CatalogLoader.LoreIndexEntry> addedHolotexts = HolotextDetector.scanTriggers(player, data);
                    if (addedHolotexts.isEmpty()) continue;
                    for (CatalogLoader.LoreIndexEntry entry : addedHolotexts) {
                        sendEntryBody(player, entry);
                        sendToast(player, "hud.wayfarer_atlas.book_archived", BookFingerprint.resolveDisplayTitle(entry));
                    }
                    List<CatalogLoader.AdvancementNode> unlocked = ProgressionManager.evaluateAdvancements(player, data);
                    notifyUnlocked(player, unlocked);
                    syncSummaryToPlayer(player, data);
                }
            }

            WayfarerServerConfig.LoreRadarSettings radarCfg = WayfarerServerConfig.get().loreRadar;
            int interval = Math.max(20, radarCfg.scanIntervalTicks);
            if (radarCfg.enabled && serverTickCounter % interval == 0) {
                for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                    PlayerCodexData data = PrivateCodexStorage.get(player.getUUID());
                    LoreRadarScanner.RadarHit hit = LoreRadarScanner.scan(player, data);
                    FriendlyByteBuf buf = PacketByteBufs.create();
                    buf.writeBoolean(hit.found());
                    buf.writeDouble(hit.distance());
                    buf.writeInt(hit.dy());
                    buf.writeUtf(hit.label(), 64);
                    buf.writeFloat(hit.dirX());
                    buf.writeFloat(hit.dirY());
                    buf.writeFloat(hit.dirZ());
                    buf.writeInt(hit.targetX());
                    buf.writeInt(hit.targetY());
                    buf.writeInt(hit.targetZ());
                    ServerPlayNetworking.send(player, WayfarerPackets.S2C_RADAR_PULSE, buf);
                }
            }
        });
    }

    private void registerCommands() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
            dispatcher.register(Commands.literal("wayfarer_server")
                .then(Commands.literal("status")
                    .requires(src -> src.hasPermission(2))
                    .executes(ctx -> {
                        WayfarerServerConfig cfg = WayfarerServerConfig.get();
                        double estMb = WayfarerServerConfig.estimateFull12kTrafficMb(cfg.serverSyncMinLod);
                        ctx.getSource().sendSuccess(() -> Component.literal(String.format(
                            "[Wayfarer Atlas Server v%s] shareMode=%s, syncMinLod=%d (12K ~%.1f MB/player), rateCap=%d KB/s, interceptors=%d, lore=%d, collectibles=%d, waypoints=%d",
                            MOD_VERSION, cfg.shareMode, cfg.serverSyncMinLod, estMb, cfg.maxKilobytesPerSecondPerPlayer,
                            FunctionInterceptorRegistry.allRules().size(),
                            CatalogLoader.getLoreIndex().size(),
                            CatalogLoader.getCollectibles().size(),
                            CatalogLoader.getWaypoints().size()
                        )), false);
                        return 1;
                    }))
                .then(Commands.literal("synclod")
                    .requires(src -> src.hasPermission(2))
                    .then(Commands.argument("lod", IntegerArgumentType.integer(-1, 11)).executes(ctx -> {
                        int lod = IntegerArgumentType.getInteger(ctx, "lod");
                        WayfarerServerConfig.get().serverSyncMinLod = lod;
                        WayfarerServerConfig.save();
                        double estMb = WayfarerServerConfig.estimateFull12kTrafficMb(lod);
                        ctx.getSource().sendSuccess(() -> Component.literal(String.format(
                            "[Wayfarer Atlas Server] Sync min LOD set to %d (12K est %.1f MB/player; -1 disables tile sync)",
                            lod, estMb
                        )), true);
                        return 1;
                    })))
                .then(Commands.literal("rate")
                    .requires(src -> src.hasPermission(2))
                    .then(Commands.argument("kbps", IntegerArgumentType.integer(10, 2048)).executes(ctx -> {
                        int kbps = IntegerArgumentType.getInteger(ctx, "kbps");
                        WayfarerServerConfig.get().maxKilobytesPerSecondPerPlayer = kbps;
                        WayfarerServerConfig.save();
                        ctx.getSource().sendSuccess(() -> Component.literal(
                            "[Wayfarer Atlas Server] Per-player sync bandwidth cap set to " + kbps + " KB/s"
                        ), true);
                        return 1;
                    })))
                .then(Commands.literal("sharemode")
                    .requires(src -> src.hasPermission(2))
                    .then(Commands.literal("global").executes(ctx -> setShareMode(ctx.getSource(), WayfarerServerConfig.ShareMode.GLOBAL)))
                    .then(Commands.literal("team").executes(ctx -> setShareMode(ctx.getSource(), WayfarerServerConfig.ShareMode.TEAM)))
                    .then(Commands.literal("player").executes(ctx -> setShareMode(ctx.getSource(), WayfarerServerConfig.ShareMode.PLAYER))))
                .then(Commands.literal("expr")
                    .requires(src -> src.hasPermission(2))
                    .then(Commands.argument("code", StringArgumentType.greedyString()).executes(ctx -> {
                        String code = StringArgumentType.getString(ctx, "code");
                        ServerPlayer p = ctx.getSource().getPlayer();
                        RegionCondition.TriggerContext tc = new RegionCondition.TriggerContext(
                            ctx.getSource().getServer(), ctx.getSource().getLevel(), p, null, true
                        );
                        Object res = TriggerExpressionEngine.compile(code).eval(tc);
                        ctx.getSource().sendSuccess(() -> Component.literal(
                            "[Wayfarer Atlas Expr] " + code + " => " + res + " (bool=" + TriggerExpressionEngine.toBool(res) + ")"
                        ), false);
                        return 1;
                    })))
                .then(Commands.literal("reload")
                    .executes(ctx -> {
                        MinecraftServer server = ctx.getSource().getServer();
                        if (!server.isSingleplayer() && !ctx.getSource().hasPermission(2)) {
                            ctx.getSource().sendFailure(Component.translatable("command.wayfarer_atlas.no_permission"));
                            return 0;
                        }
                        Path worldRoot = server.getWorldPath(LevelResource.ROOT);
                        WayfarerServerConfig.load();
                        RegionRegistry.reload(worldRoot);
                        FunctionInterceptorRegistry.reload(worldRoot);
                        CatalogLoader.loadAll(worldRoot);
                        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                            PlayerCodexData data = PrivateCodexStorage.get(p.getUUID());
                            sendCodexHandshake(p);
                            syncCatalogsToPlayer(p, data);
                            syncSummaryToPlayer(p, data);
                        }
                        ctx.getSource().sendSuccess(() -> Component.translatable(
                            "command.wayfarer_atlas.reloaded",
                            CatalogLoader.getCollectibles().size(),
                            CatalogLoader.getAdvancements().size(),
                            CatalogLoader.getLoreIndex().size()
                        ), true);
                        return 1;
                    }))
                .then(Commands.literal("region")
                    .requires(src -> src.hasPermission(2))
                    .then(Commands.literal("unlock")
                        .then(Commands.argument("regionId", StringArgumentType.word())
                            .executes(ctx -> {
                                String id = StringArgumentType.getString(ctx, "regionId");
                                String dim = ctx.getSource().getLevel().dimension().location().toString();
                                ServerPlayer p = ctx.getSource().getPlayer();
                                boolean ok = RegionUnlockApi.unlockRegionServer(ctx.getSource().getServer(), p, dim, id, null, true);
                                ctx.getSource().sendSuccess(() -> Component.literal(
                                    ok ? "[Wayfarer Atlas Server] Unlocked region: " + id : "[Wayfarer Atlas Server] Unknown region: " + id
                                ), true);
                                return ok ? 1 : 0;
                            })
                            .then(Commands.argument("target", EntityArgument.player()).executes(ctx -> {
                                String id = StringArgumentType.getString(ctx, "regionId");
                                ServerPlayer target = EntityArgument.getPlayer(ctx, "target");
                                String dim = target.level().dimension().location().toString();
                                boolean ok = RegionUnlockApi.unlockRegionServer(ctx.getSource().getServer(), target, dim, id, null, true);
                                ctx.getSource().sendSuccess(() -> Component.literal(
                                    ok ? "[Wayfarer Atlas Server] Unlocked region " + id + " for " + target.getScoreboardName()
                                       : "[Wayfarer Atlas Server] Unknown region: " + id
                                ), true);
                                return ok ? 1 : 0;
                            })))))
                .then(Commands.literal("waypoints")
                    .executes(ctx -> {
                        ServerPlayer sp = ctx.getSource().getPlayer();
                        if (sp == null) return 0;
                        PlayerCodexData data = PrivateCodexStorage.get(sp.getUUID());
                        ProgressionManager.updateExplorationAndDiscoveries(sp, data);
                        syncSummaryToPlayer(sp, data);
                        String diag = ProgressionManager.describeWaypointDiagnostics(sp, data);
                        ctx.getSource().sendSuccess(() -> Component.literal("✦ Waypoints | " + diag), false);
                        return 1;
                    })
                    .then(Commands.literal("sync").executes(ctx -> {
                        MinecraftServer server = ctx.getSource().getServer();
                        if (!server.isSingleplayer() && !ctx.getSource().hasPermission(2)) {
                            ctx.getSource().sendFailure(Component.translatable("command.wayfarer_atlas.no_permission"));
                            return 0;
                        }
                        int synced = 0;
                        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                            PlayerCodexData data = PrivateCodexStorage.get(p.getUUID());
                            ProgressionManager.updateExplorationAndDiscoveries(p, data);
                            List<CatalogLoader.AdvancementNode> unlocked = ProgressionManager.evaluateAdvancements(p, data);
                            notifyUnlocked(p, unlocked);
                            PrivateCodexStorage.saveIfDirty(p.getUUID());
                            syncSummaryToPlayer(p, data);
                            synced++;
                        }
                        int count = synced;
                        ctx.getSource().sendSuccess(() -> Component.literal("✦ Synced waypoint progression for " + count + " online player(s)."), true);
                        return 1;
                    }))
                    .then(Commands.literal("set")
                        .then(Commands.argument("count", IntegerArgumentType.integer(0, 128)).executes(ctx -> {
                            MinecraftServer server = ctx.getSource().getServer();
                            if (!server.isSingleplayer() && !ctx.getSource().hasPermission(2)) {
                                ctx.getSource().sendFailure(Component.translatable("command.wayfarer_atlas.no_permission"));
                                return 0;
                            }
                            ServerPlayer sp = ctx.getSource().getPlayer();
                            if (sp == null) return 0;
                            int total = CatalogLoader.getTotalWaypoints();
                            int val = Math.max(0, Math.min(total, IntegerArgumentType.getInteger(ctx, "count")));
                            PlayerCodexData data = PrivateCodexStorage.get(sp.getUUID());
                            data.towersActivated = val;
                            PrivateCodexStorage.markDirty(sp.getUUID());
                            List<CatalogLoader.AdvancementNode> unlocked = ProgressionManager.evaluateAdvancements(sp, data);
                            notifyUnlocked(sp, unlocked);
                            PrivateCodexStorage.saveIfDirty(sp.getUUID());
                            syncSummaryToPlayer(sp, data);
                            ctx.getSource().sendSuccess(() -> Component.literal("✦ Calibrated waypoint progress to " + val + " / " + total), true);
                            return 1;
                        }))))
                .then(Commands.literal("give")
                    .executes(ctx -> {
                        ServerPlayer sp = ctx.getSource().getPlayer();
                        if (sp == null) return 0;
                        ItemStack codex = new ItemStack(WAYFARER_CODEX_ITEM);
                        if (!sp.getInventory().add(codex)) {
                            sp.drop(codex, false);
                        }
                        ctx.getSource().sendSuccess(() -> Component.translatable("command.wayfarer_atlas.gave_codex"), false);
                        return 1;
                    })))
        );
    }

    private static int setShareMode(CommandSourceStack src, WayfarerServerConfig.ShareMode mode) {
        WayfarerServerConfig.get().shareMode = mode;
        WayfarerServerConfig.save();
        src.sendSuccess(() -> Component.literal("[Wayfarer Atlas Server] Share mode set to: " + mode), true);
        return 1;
    }

    public static void sendCodexHandshake(ServerPlayer player) {
        WayfarerServerConfig cfg = WayfarerServerConfig.get();
        MinecraftServer server = player.getServer();
        boolean canEdit = server != null && (server.isSingleplayer() || player.hasPermissions(2));

        FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeInt(WayfarerPackets.CODEX_PROTOCOL_VERSION);
        buf.writeBoolean(cfg.codex.enabled);
        buf.writeBoolean(cfg.loreRadar.enabled);
        buf.writeUtf(cfg.loreRadar.mode == null ? "VERTICAL" : cfg.loreRadar.mode, 32);
        buf.writeBoolean(canEdit);
        buf.writeBoolean(cfg.villagerReroll.enabled);
        ServerPlayNetworking.send(player, WayfarerPackets.S2C_CODEX_HANDSHAKE, buf);
    }

    public static void syncCatalogsToPlayer(ServerPlayer player, PlayerCodexData data) {
        byte[] gz = CatalogLoader.encodeServerCatalogPayload(data == null ? Set.of() : data.collectedCollectibles);
        FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeByteArray(gz);
        ServerPlayNetworking.send(player, WayfarerPackets.S2C_SYNC_CATALOGS, buf);
    }

    public static void sendEntryBody(ServerPlayer player, CatalogLoader.LoreIndexEntry entry) {
        if (entry == null || entry.id == null) return;
        FriendlyByteBuf out = PacketByteBufs.create();
        out.writeUtf(entry.id, 128);
        out.writeUtf(CatalogLoader.getLoreCatalogHash(), 64);
        int count = entry.pages == null ? 0 : entry.pages.size();
        out.writeInt(count);
        if (entry.pages != null) {
            for (String p : entry.pages) {
                out.writeUtf(p == null ? "" : p, 32767);
            }
        }
        ServerPlayNetworking.send(player, WayfarerPackets.S2C_ENTRY_BODY, out);
    }

    public static void broadcastSharedCollectiblesIfNew(MinecraftServer server, ServerPlayer finder, PlayerCodexData finderData) {
        if (finderData == null) return;
        Set<String> newlyShared = PrivateCodexStorage.mergeIntoSharedCollectibles(finderData.collectedCollectibles);
        if (newlyShared.isEmpty() || server == null) return;
        String finderName = finder != null ? finder.getName().getString() : "旅者";
        for (ServerPlayer other : server.getPlayerList().getPlayers()) {
            if (finder != null && other.getUUID().equals(finder.getUUID())) continue;
            PlayerCodexData otherData = PrivateCodexStorage.get(other.getUUID());
            PrivateCodexStorage.syncSharedInto(otherData);
            PrivateCodexStorage.markDirty(other.getUUID());
            syncCatalogsToPlayer(other, otherData);
            syncSummaryToPlayer(other, otherData);
            other.displayClientMessage(
                Component.literal("§b✦ §f" + finderName + " §7收录了 §e" + newlyShared.size() + " §7件新收集物（已全服共享同步）"),
                false
            );
        }
    }

    public static void syncSummaryToPlayer(ServerPlayer player, PlayerCodexData data) {
        PrivateCodexStorage.syncSharedInto(data);
        FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeUtf(GSON.toJson(data.toClientSummary()), 262144);
        ServerPlayNetworking.send(player, WayfarerPackets.S2C_SYNC_SUMMARY, buf);
    }

    private static void notifyUnlocked(ServerPlayer player, List<CatalogLoader.AdvancementNode> unlocked) {
        for (CatalogLoader.AdvancementNode node : unlocked) {
            sendToast(player, "advancement.wayfarer_atlas.toast_unlocked", node.title);
        }
    }

    private static void sendToast(ServerPlayer player, String key, String arg) {
        FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeUtf(key, 128);
        buf.writeUtf(arg == null ? "" : arg, 128);
        ServerPlayNetworking.send(player, WayfarerPackets.S2C_TOAST, buf);
    }
}
