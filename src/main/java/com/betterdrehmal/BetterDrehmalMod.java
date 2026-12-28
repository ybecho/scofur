package com.betterdrehmal;

import com.betterdrehmal.config.CommonConfig;
import com.betterdrehmal.data.CatalogLoader;
import com.betterdrehmal.data.PlayerCodexData;
import com.betterdrehmal.data.PrivateCodexStorage;
import com.betterdrehmal.feature.lore.BookFingerprint;
import com.betterdrehmal.feature.lore.HolotextDetector;
import com.betterdrehmal.feature.lore.LoreRadarScanner;
import com.betterdrehmal.feature.progression.ProgressionManager;
import com.betterdrehmal.feature.tradereroll.VillagerRerollService;
import com.betterdrehmal.item.TravelerCodexItem;
import com.betterdrehmal.network.ModPackets;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.google.gson.Gson;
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
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.LecternBlockEntity;
import net.minecraft.entity.decoration.ItemFrameEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemGroups;
import net.minecraft.item.ItemStack;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Identifier;
import net.minecraft.util.Rarity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public class BetterDrehmalMod implements ModInitializer {
    public static final String MOD_ID = "better_drehmal";
    public static final String MOD_VERSION = "2.2.1";
    public static final Logger LOGGER = LoggerFactory.getLogger("BetterDrehmal");
    public static final Item TRAVELER_CODEX_ITEM = new TravelerCodexItem(new Item.Settings().maxCount(1).rarity(Rarity.RARE));
    private static final Gson GSON = new Gson();
    private static long serverTickCounter = 0L;

    @Override
    public void onInitialize() {
        Registry.register(Registries.ITEM, new Identifier(MOD_ID, "traveler_codex"), TRAVELER_CODEX_ITEM);
        ItemGroupEvents.modifyEntriesEvent(ItemGroups.TOOLS).register(entries -> entries.add(TRAVELER_CODEX_ITEM));

        CommonConfig.load();
        CatalogLoader.loadAll();

        registerCommands();
        registerLifecycle();
        registerWorldInteractions();
        registerC2SHandlers();
        registerServerTick();

        LOGGER.info("Better Drehmal v{} initialized (Dual-Side Authoritative + Celestial UI).", MOD_VERSION);
    }

    private void registerCommands() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            dispatcher.register(CommandManager.literal("betterdrehmal")
                    .then(CommandManager.literal("reload")
                            .executes(ctx -> {
                                MinecraftServer server = ctx.getSource().getServer();
                                boolean allowed = server.isSingleplayer() || ctx.getSource().hasPermissionLevel(2);
                                if (!allowed) {
                                    ctx.getSource().sendError(Text.translatable("command.better_drehmal.no_permission"));
                                    return 0;
                                }
                                CommonConfig.load();
                                CatalogLoader.loadAll();
                                for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
                                    PlayerCodexData data = PrivateCodexStorage.get(p.getUuid());
                                    sendHandshake(p);
                                    syncCatalogsToPlayer(p, data);
                                    syncSummaryToPlayer(p, data);
                                }
                                ctx.getSource().sendFeedback(() -> Text.translatable(
                                        "command.better_drehmal.reloaded",
                                        CatalogLoader.getCollectibles().size(),
                                        CatalogLoader.getAdvancements().size(),
                                        CatalogLoader.getLoreIndex().size()
                                ), true);
                                return 1;
                            }))
                    .then(CommandManager.literal("towers")
                            .executes(ctx -> {
                                ServerPlayerEntity sp = ctx.getSource().getPlayer();
                                if (sp == null) return 0;
                                PlayerCodexData data = PrivateCodexStorage.get(sp.getUuid());
                                ProgressionManager.updateExplorationAndDiscoveries(sp, data);
                                syncSummaryToPlayer(sp, data);
                                String diag = ProgressionManager.describeTowerDiagnostics(sp, data);
                                ctx.getSource().sendFeedback(() -> Text.literal("✦ 传送塔状态 | " + diag), false);
                                return 1;
                            })
                            .then(CommandManager.literal("sync")
                                    .executes(ctx -> {
                                        MinecraftServer server = ctx.getSource().getServer();
                                        boolean allowed = server.isSingleplayer() || ctx.getSource().hasPermissionLevel(2);
                                        if (!allowed) {
                                            ctx.getSource().sendError(Text.translatable("command.better_drehmal.no_permission"));
                                            return 0;
                                        }
                                        int synced = 0;
                                        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
                                            PlayerCodexData data = PrivateCodexStorage.get(p.getUuid());
                                            ProgressionManager.updateExplorationAndDiscoveries(p, data);
                                            List<CatalogLoader.AdvancementNode> unlocked = ProgressionManager.evaluateAdvancements(p, data);
                                            notifyUnlocked(p, unlocked);
                                            PrivateCodexStorage.saveIfDirty(p.getUuid());
                                            syncSummaryToPlayer(p, data);
                                            synced++;
                                        }
                                        int count = synced;
                                        ctx.getSource().sendFeedback(() -> Text.literal("✦ 已为 " + count + " 名在线玩家重新同步传送塔进度"), true);
                                        return 1;
                                    }))
                            .then(CommandManager.literal("set")
                                    .then(CommandManager.argument("count", IntegerArgumentType.integer(0, 64))
                                            .executes(ctx -> {
                                                MinecraftServer server = ctx.getSource().getServer();
                                                boolean allowed = server.isSingleplayer() || ctx.getSource().hasPermissionLevel(2);
                                                if (!allowed) {
                                                    ctx.getSource().sendError(Text.translatable("command.better_drehmal.no_permission"));
                                                    return 0;
                                                }
                                                ServerPlayerEntity sp = ctx.getSource().getPlayer();
                                                if (sp == null) return 0;
                                                int total = CatalogLoader.getTotalTowers();
                                                int val = Math.max(0, Math.min(total, IntegerArgumentType.getInteger(ctx, "count")));
                                                PlayerCodexData data = PrivateCodexStorage.get(sp.getUuid());
                                                data.towersActivated = val;
                                                PrivateCodexStorage.markDirty(sp.getUuid());
                                                List<CatalogLoader.AdvancementNode> unlocked = ProgressionManager.evaluateAdvancements(sp, data);
                                                notifyUnlocked(sp, unlocked);
                                                PrivateCodexStorage.saveIfDirty(sp.getUuid());
                                                syncSummaryToPlayer(sp, data);
                                                ctx.getSource().sendFeedback(() -> Text.literal("✦ 已将你的传送塔进度校准为 " + val + " / " + total), true);
                                                return 1;
                                            }))))
                    .then(CommandManager.literal("give")
                            .executes(ctx -> {
                                ServerPlayerEntity sp = ctx.getSource().getPlayer();
                                if (sp == null) return 0;
                                ItemStack pad = new ItemStack(TRAVELER_CODEX_ITEM);
                                if (!sp.getInventory().insertStack(pad)) {
                                    sp.dropItem(pad, false);
                                }
                                ctx.getSource().sendFeedback(() -> Text.literal("✦ 已发放德雷马尔行者石板（手持 Pad）"), false);
                                return 1;
                            }))
            );
        });
    }

    public static void syncCatalogsToPlayer(ServerPlayerEntity player, PlayerCodexData data) {
        byte[] gz = CatalogLoader.encodeServerCatalogPayload(data == null ? Set.of() : data.collectedCollectibles);
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeByteArray(gz);
        ServerPlayNetworking.send(player, ModPackets.S2C_SYNC_CATALOGS, buf);
    }

    private void registerLifecycle() {
        ServerLifecycleEvents.SERVER_STARTED.register(PrivateCodexStorage::init);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            ProgressionManager.clearAllCaches();
            PrivateCodexStorage.shutdown();
        });

        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            ServerPlayerEntity player = handler.getPlayer();
            sendHandshake(player);
            PlayerCodexData data = PrivateCodexStorage.get(player.getUuid());
            if (CommonConfig.get().codex.enabled && !data.codexItemGranted) {
                boolean alreadyHasPad = false;
                for (int i = 0; i < player.getInventory().size(); i++) {
                    if (player.getInventory().getStack(i).isOf(TRAVELER_CODEX_ITEM)) {
                        alreadyHasPad = true;
                        break;
                    }
                }
                if (!alreadyHasPad) {
                    ItemStack pad = new ItemStack(TRAVELER_CODEX_ITEM);
                    if (!player.getInventory().insertStack(pad)) {
                        player.dropItem(pad, false);
                    }
                }
                data.codexItemGranted = true;
                PrivateCodexStorage.markDirty(player.getUuid());
                PrivateCodexStorage.saveIfDirty(player.getUuid());
            }
            ProgressionManager.updateExplorationAndDiscoveries(player, data);
            syncCatalogsToPlayer(player, data);
            syncSummaryToPlayer(player, data);
        });

        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            ProgressionManager.clearPlayerCache(handler.getPlayer().getUuid());
            PrivateCodexStorage.unloadPlayer(handler.getPlayer().getUuid());
        });
    }

    private void registerWorldInteractions() {
        UseBlockCallback.EVENT.register((player, world, hand, hitResult) -> {
            if (!world.isClient && player instanceof ServerPlayerEntity sp) {
                BlockEntity be = world.getBlockEntity(hitResult.getBlockPos());
                if (be instanceof LecternBlockEntity lectern && lectern.hasBook()) {
                    ItemStack book = lectern.getBook();
                    CatalogLoader.LoreIndexEntry added = ProgressionManager.archiveWorldBook(sp, book);
                    if (added != null) {
                        PlayerCodexData data = PrivateCodexStorage.get(sp.getUuid());
                        sendEntryBody(sp, added);
                        sendToast(sp, "hud.better_drehmal.book_archived", BookFingerprint.resolveDisplayTitle(added));
                        List<CatalogLoader.AdvancementNode> unlocked = ProgressionManager.evaluateAdvancements(sp, data);
                        notifyUnlocked(sp, unlocked);
                        syncSummaryToPlayer(sp, data);
                    }
                }
            }
            return ActionResult.PASS;
        });

        UseEntityCallback.EVENT.register((player, world, hand, entity, hitResult) -> {
            if (!world.isClient && player instanceof ServerPlayerEntity sp && entity instanceof ItemFrameEntity frame) {
                ItemStack held = frame.getHeldItemStack();
                CatalogLoader.LoreIndexEntry added = ProgressionManager.archiveWorldBook(sp, held);
                if (added != null) {
                    PlayerCodexData data = PrivateCodexStorage.get(sp.getUuid());
                    sendEntryBody(sp, added);
                    sendToast(sp, "hud.better_drehmal.book_archived", BookFingerprint.resolveDisplayTitle(added));
                    List<CatalogLoader.AdvancementNode> unlocked = ProgressionManager.evaluateAdvancements(sp, data);
                    notifyUnlocked(sp, unlocked);
                    syncSummaryToPlayer(sp, data);
                }
            }
            return ActionResult.PASS;
        });
    }

    private void registerC2SHandlers() {
        ServerPlayNetworking.registerGlobalReceiver(ModPackets.C2S_OPEN_CODEX, (server, player, handler, buf, sender) -> {
            server.execute(() -> {
                if (!CommonConfig.get().codex.enabled) return;
                PlayerCodexData data = PrivateCodexStorage.get(player.getUuid());
                if (!data.codexOpened) {
                    data.codexOpened = true;
                    PrivateCodexStorage.markDirty(player.getUuid());
                }
                ProgressionManager.updateExplorationAndDiscoveries(player, data);
                List<CatalogLoader.AdvancementNode> unlocked = ProgressionManager.evaluateAdvancements(player, data);
                notifyUnlocked(player, unlocked);
                syncSummaryToPlayer(player, data);
            });
        });

        ServerPlayNetworking.registerGlobalReceiver(ModPackets.C2S_REQ_ENTRY_BODY, (server, player, handler, buf, sender) -> {
            String entryId = buf.readString(128);
            server.execute(() -> {
                PlayerCodexData data = PrivateCodexStorage.get(player.getUuid());
                // Strict spoiler security: only send static text if this player has unlocked entryId
                if (!data.unlockedEntries.containsKey(entryId)) return;
                CatalogLoader.LoreIndexEntry master = CatalogLoader.findLoreById(entryId);
                if (master == null) return;
                sendEntryBody(player, master);
            });
        });

        ServerPlayNetworking.registerGlobalReceiver(ModPackets.C2S_TOGGLE_ENTRY_FLAG, (server, player, handler, buf, sender) -> {
            String entryId = buf.readString(128);
            String flag = buf.readString(32);
            boolean val = buf.readBoolean();
            server.execute(() -> {
                PlayerCodexData data = PrivateCodexStorage.get(player.getUuid());
                PlayerCodexData.EntryState state = data.unlockedEntries.get(entryId);
                if (state == null) return;
                switch (flag) {
                    case "read" -> state.read = val;
                    case "favorite" -> state.favorite = val;
                    case "hidden" -> state.hidden = val;
                    default -> { return; }
                }
                PrivateCodexStorage.markDirty(player.getUuid());
                PrivateCodexStorage.saveIfDirty(player.getUuid());
                syncSummaryToPlayer(player, data);
            });
        });

        ServerPlayNetworking.registerGlobalReceiver(ModPackets.C2S_DELETE_ENTRY, (server, player, handler, buf, sender) -> {
            String entryId = buf.readString(128);
            server.execute(() -> {
                if (PrivateCodexStorage.deleteEntry(player.getUuid(), entryId)) {
                    syncSummaryToPlayer(player, PrivateCodexStorage.get(player.getUuid()));
                }
            });
        });

        ServerPlayNetworking.registerGlobalReceiver(ModPackets.C2S_SCAN_INVENTORY, (server, player, handler, buf, sender) -> {
            server.execute(() -> {
                PlayerCodexData data = PrivateCodexStorage.get(player.getUuid());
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
                    PrivateCodexStorage.saveIfDirty(player.getUuid());
                }
                if (data.collectedCollectibles.size() > prevCollectibles) {
                    syncCatalogsToPlayer(player, data);
                }
                syncSummaryToPlayer(player, data);
            });
        });

        ServerPlayNetworking.registerGlobalReceiver(ModPackets.C2S_UPDATE_SERVER_CONFIG, (server, player, handler, buf, sender) -> {
            boolean codexOn = buf.readBoolean();
            boolean radarOn = buf.readBoolean();
            boolean rerollOn = buf.readBoolean();
            server.execute(() -> {
                if (!server.isSingleplayer() && !player.hasPermissionLevel(2)) return;
                CommonConfig cfg = CommonConfig.get();
                cfg.codex.enabled = codexOn;
                cfg.loreRadar.enabled = radarOn;
                cfg.villagerReroll.enabled = rerollOn;
                CommonConfig.save();
                for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
                    sendHandshake(p);
                }
            });
        });

        ServerPlayNetworking.registerGlobalReceiver(ModPackets.C2S_REROLL_TRADES, (server, player, handler, buf, sender) -> {
            boolean autoMode = buf.readBoolean();
            String targetEnchantId = buf.readString(128);
            int minLevel = buf.readInt();
            String keyword = buf.readString(64);
            int maxEmeralds = buf.readInt();
            server.execute(() -> {
                VillagerRerollService.RerollOutcome res = VillagerRerollService.handleReroll(
                        player, autoMode, targetEnchantId, minLevel, keyword, maxEmeralds
                );
                PacketByteBuf out = PacketByteBufs.create();
                out.writeBoolean(res.success());
                out.writeBoolean(res.matched());
                out.writeInt(res.attempts());
                out.writeString(res.message(), 128);
                ServerPlayNetworking.send(player, ModPackets.S2C_REROLL_RESULT, out);
            });
        });
    }

    private void registerServerTick() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            serverTickCounter++;

            if (serverTickCounter % 600 == 0) {
                PrivateCodexStorage.saveAllDirty();
            }

            // Lightweight periodic check: O(1) cell/region tracking + inventory-change-gated scan.
            // Heavy scoreboard/storage/tower/deity/advancement syncs are triggered on-demand
            // (on JOIN, opening Codex, manual scan, or /betterdrehmal towers) to prevent tick spikes.
            if (serverTickCounter % 40 == 0) {
                for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
                    PlayerCodexData data = PrivateCodexStorage.get(player.getUuid());
                    int prevCollectibles = data.collectedCollectibles.size();
                    boolean changed = ProgressionManager.updateLightweightExploration(player, data);
                    List<CatalogLoader.LoreIndexEntry> newlyUnlockedLore = new ArrayList<>();
                    int added = ProgressionManager.scanInventoryIfChanged(player, data, newlyUnlockedLore);
                    for (CatalogLoader.LoreIndexEntry entry : newlyUnlockedLore) {
                        sendEntryBody(player, entry);
                        sendToast(player, "hud.better_drehmal.book_archived", BookFingerprint.resolveDisplayTitle(entry));
                    }
                    if (changed || added > 0) {
                        List<CatalogLoader.AdvancementNode> unlocked = ProgressionManager.evaluateAdvancements(player, data);
                        notifyUnlocked(player, unlocked);
                        if (data.collectedCollectibles.size() > prevCollectibles) {
                            syncCatalogsToPlayer(player, data);
                        }
                        syncSummaryToPlayer(player, data);
                    }
                }
            }

            // Holotext activation is checked from a 64x64 spatial grid (O(1) per player).
            if (serverTickCounter % 10 == 0) {
                for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
                    PlayerCodexData data = PrivateCodexStorage.get(player.getUuid());
                    List<CatalogLoader.LoreIndexEntry> addedHolotexts = HolotextDetector.scanTriggers(player, data);
                    if (addedHolotexts.isEmpty()) continue;
                    for (CatalogLoader.LoreIndexEntry entry : addedHolotexts) {
                        sendEntryBody(player, entry);
                        sendToast(player, "hud.better_drehmal.book_archived", BookFingerprint.resolveDisplayTitle(entry));
                    }
                    List<CatalogLoader.AdvancementNode> unlocked = ProgressionManager.evaluateAdvancements(player, data);
                    notifyUnlocked(player, unlocked);
                    syncSummaryToPlayer(player, data);
                }
            }

            CommonConfig.LoreRadarSettings radarCfg = CommonConfig.get().loreRadar;
            int interval = Math.max(20, radarCfg.scanIntervalTicks);
            if (radarCfg.enabled && serverTickCounter % interval == 0) {
                for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
                    PlayerCodexData data = PrivateCodexStorage.get(player.getUuid());
                    LoreRadarScanner.RadarHit hit = LoreRadarScanner.scan(player, data);
                    PacketByteBuf buf = PacketByteBufs.create();
                    buf.writeBoolean(hit.found());
                    buf.writeDouble(hit.distance());
                    buf.writeInt(hit.dy());
                    buf.writeString(hit.label(), 64);
                    buf.writeFloat(hit.dirX());
                    buf.writeFloat(hit.dirY());
                    buf.writeFloat(hit.dirZ());
                    ServerPlayNetworking.send(player, ModPackets.S2C_RADAR_PULSE, buf);
                }
            }
        });
    }

    public static void handleServerMessageToPlayer(ServerPlayerEntity player, Text message, boolean overlay) {
        // Holotext bodies are archived from exact datapack trigger boxes in the
        // server tick; arbitrary chat / generic "archive updated" messages must
        // not become terminal entries.
    }

    public static void sendHandshake(ServerPlayerEntity player) {
        CommonConfig cfg = CommonConfig.get();
        MinecraftServer server = player.getServer();
        boolean canEdit = server != null && (server.isSingleplayer() || player.hasPermissionLevel(2));

        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeInt(ModPackets.PROTOCOL_VERSION);
        buf.writeBoolean(cfg.codex.enabled);
        buf.writeBoolean(cfg.loreRadar.enabled);
        buf.writeString(cfg.loreRadar.mode == null ? "VERTICAL" : cfg.loreRadar.mode, 32);
        buf.writeBoolean(canEdit);
        buf.writeBoolean(cfg.villagerReroll.enabled);
        ServerPlayNetworking.send(player, ModPackets.S2C_HANDSHAKE, buf);
    }

    public static void sendEntryBody(ServerPlayerEntity player, CatalogLoader.LoreIndexEntry entry) {
        if (entry == null || entry.id == null) return;
        PacketByteBuf out = PacketByteBufs.create();
        out.writeString(entry.id, 128);
        out.writeString(CatalogLoader.getLoreCatalogHash(), 64);
        int count = entry.pages == null ? 0 : entry.pages.size();
        out.writeInt(count);
        if (entry.pages != null) {
            for (String p : entry.pages) {
                out.writeString(p == null ? "" : p, 32767);
            }
        }
        ServerPlayNetworking.send(player, ModPackets.S2C_ENTRY_BODY, out);
    }

    public static void syncSummaryToPlayer(ServerPlayerEntity player, PlayerCodexData data) {
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeString(GSON.toJson(data.toClientSummary()), 262144);
        ServerPlayNetworking.send(player, ModPackets.S2C_SYNC_SUMMARY, buf);
    }

    private static void notifyUnlocked(ServerPlayerEntity player, List<CatalogLoader.AdvancementNode> unlocked) {
        for (CatalogLoader.AdvancementNode node : unlocked) {
            sendToast(player, "advancement.better_drehmal.toast_unlocked", node.title);
        }
    }

    private static void sendToast(ServerPlayerEntity player, String key, String arg) {
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeString(key, 128);
        buf.writeString(arg == null ? "" : arg, 128);
        ServerPlayNetworking.send(player, ModPackets.S2C_TOAST, buf);
    }
}
