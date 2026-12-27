package com.betterdrehmal;

import com.betterdrehmal.config.CommonConfig;
import com.betterdrehmal.data.CatalogLoader;
import com.betterdrehmal.data.CodexPersistentState;
import com.betterdrehmal.data.PlayerCodexData;
import com.betterdrehmal.feature.codex.CodexItemHelper;
import com.betterdrehmal.feature.lore.BookFingerprint;
import com.betterdrehmal.feature.lore.LoreRadarScanner;
import com.betterdrehmal.feature.progression.AchievementManager;
import com.betterdrehmal.feature.tradereroll.RerollRule;
import com.betterdrehmal.feature.tradereroll.VillagerProtection;
import com.betterdrehmal.feature.tradereroll.VillagerRerollService;
import com.betterdrehmal.mixin.MerchantScreenHandlerAccessor;
import com.betterdrehmal.network.ModPackets;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.LecternBlockEntity;
import net.minecraft.entity.decoration.ItemFrameEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.scoreboard.ScoreboardObjective;
import net.minecraft.screen.MerchantScreenHandler;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.BlockPos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Type;
import java.util.List;

public class BetterDrehmalMod implements ModInitializer {
    public static final String MOD_ID = "better_drehmal";
    public static final Logger LOGGER = LoggerFactory.getLogger("BetterDrehmal");
    private static final Gson GSON = new Gson();
    private static final Type RULE_LIST_TYPE = new TypeToken<List<RerollRule>>() {}.getType();

    private int serverTickCounter = 0;

    @Override
    public void onInitialize() {
        CommonConfig.load();
        CatalogLoader.loadAll();

        registerJoinAndHandshake();
        registerNetworking();
        registerCaptureEvents();
        registerCommands();
        registerServerTick();

        LOGGER.info("Better Drehmal initialized (Codex={}, VillagerReroll={}, LoreRadar={})",
                CommonConfig.get().codex.enabled,
                CommonConfig.get().villagerReroll.enabled,
                CommonConfig.get().loreRadar.enabled);
    }

    private void registerJoinAndHandshake() {
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            ServerPlayerEntity player = handler.getPlayer();
            CodexPersistentState state = CodexPersistentState.get(server);
            PlayerCodexData data = state.getOrCreate(player.getUuid());

            PacketByteBuf hs = PacketByteBufs.create();
            hs.writeInt(ModPackets.PROTOCOL_VERSION);
            hs.writeBoolean(CommonConfig.get().codex.enabled);
            hs.writeBoolean(CommonConfig.get().villagerReroll.enabled);
            hs.writeBoolean(CommonConfig.get().loreRadar.enabled);
            hs.writeString(CommonConfig.get().loreRadar.mode);
            hs.writeInt(CommonConfig.get().villagerReroll.maxAutoRerolls);
            hs.writeInt(CommonConfig.get().villagerReroll.rerollIntervalTicks);
            ServerPlayNetworking.send(player, ModPackets.S2C_HANDSHAKE, hs);

            if (CommonConfig.get().codex.enabled
                    && CommonConfig.get().codex.grantStarterBookOnFirstJoin
                    && !data.starterCodexGranted) {
                ItemStack book = CodexItemHelper.createStarterCodex();
                if (!player.getInventory().insertStack(book)) {
                    player.dropItem(book, false);
                }
                data.starterCodexGranted = true;
                state.markDirty();
                player.sendMessage(
                        Text.literal("已为你发放《" + CommonConfig.get().codex.defaultBookName + "》，右键翻阅。").formatted(Formatting.GOLD),
                        false
                );
            }

            syncCodexToPlayer(player, data);
        });
    }

    private void registerNetworking() {
        ServerPlayNetworking.registerGlobalReceiver(ModPackets.C2S_CODEX_OPENED, (server, player, handler, buf, responseSender) -> {
            server.execute(() -> {
                CodexPersistentState state = CodexPersistentState.get(server);
                PlayerCodexData data = state.getOrCreate(player.getUuid());
                if (!data.codexOpened) {
                    data.codexOpened = true;
                    AchievementManager.evaluateAndNotify(player, data);
                    state.markDirty();
                }
                syncCodexToPlayer(player, data);
            });
        });

        ServerPlayNetworking.registerGlobalReceiver(ModPackets.C2S_SCAN_BACKFILL, (server, player, handler, buf, responseSender) -> {
            server.execute(() -> {
                CodexPersistentState state = CodexPersistentState.get(server);
                PlayerCodexData data = state.getOrCreate(player.getUuid());
                int added = AchievementManager.scanInventory(player, player.getInventory(), "背包", data);
                added += AchievementManager.scanInventory(player, player.getEnderChestInventory(), "末影箱", data);
                AchievementManager.updatePlayerProgressFromWorld(player, data);
                AchievementManager.evaluateAndNotify(player, data);
                state.markDirty();
                syncCodexToPlayer(player, data);
                player.sendMessage(Text.literal("补录扫描完成，新收录 " + added + " 项记录。").formatted(Formatting.GREEN), true);
            });
        });

        ServerPlayNetworking.registerGlobalReceiver(ModPackets.C2S_BOOK_UPDATE, (server, player, handler, buf, responseSender) -> {
            String bookId = buf.readString(128);
            String readState = buf.readString(32);
            int lastPage = buf.readInt();
            boolean favorite = buf.readBoolean();
            boolean hidden = buf.readBoolean();
            server.execute(() -> {
                CodexPersistentState state = CodexPersistentState.get(server);
                PlayerCodexData data = state.getOrCreate(player.getUuid());
                PlayerCodexData.ArchivedEntry entry = data.entries.get(bookId);
                if (entry != null) {
                    entry.readState = readState;
                    entry.lastPage = lastPage;
                    entry.favorite = favorite;
                    entry.hidden = hidden;
                    state.markDirty();
                    syncCodexToPlayer(player, data);
                }
            });
        });

        ServerPlayNetworking.registerGlobalReceiver(ModPackets.C2S_HOLOTEXT_CAPTURE, (server, player, handler, buf, responseSender) -> {
            String text = buf.readString(4096);
            server.execute(() -> {
                CodexPersistentState state = CodexPersistentState.get(server);
                PlayerCodexData data = state.getOrCreate(player.getUuid());
                String dim = player.getServerWorld().getRegistryKey().getValue().toString();
                PlayerCodexData.ArchivedEntry entry = BookFingerprint.buildHolotextEntry(
                        data, text, dim, player.getBlockX(), player.getBlockY(), player.getBlockZ()
                );
                if (!data.entries.containsKey(entry.id)) {
                    data.entries.put(entry.id, entry);
                    state.markDirty();
                    AchievementManager.evaluateAndNotify(player, data);
                    syncCodexToPlayer(player, data);
                }
            });
        });

        ServerPlayNetworking.registerGlobalReceiver(ModPackets.C2S_REROLL_REQUEST, (server, player, handler, buf, responseSender) -> {
            int syncId = buf.readInt();
            boolean autoBuy = buf.readBoolean();
            String rulesJson = buf.readString(65536);
            server.execute(() -> {
                List<RerollRule> rules = GSON.fromJson(rulesJson, RULE_LIST_TYPE);
                VillagerRerollService.RerollOutcome outcome = VillagerRerollService.executeReroll(player, syncId, rules, autoBuy);
                PacketByteBuf res = PacketByteBufs.create();
                res.writeBoolean(outcome.success());
                res.writeBoolean(outcome.matched());
                res.writeInt(outcome.matchedIndex());
                res.writeBoolean(outcome.autoBought());
                res.writeString(outcome.message());
                ServerPlayNetworking.send(player, ModPackets.S2C_REROLL_RESULT, res);
            });
        });

        ServerPlayNetworking.registerGlobalReceiver(ModPackets.C2S_MERCHANT_STATUS_REQ, (server, player, handler, buf, responseSender) -> {
            int syncId = buf.readInt();
            server.execute(() -> {
                boolean allowed = false;
                String reason = "不可刷新";
                if (player.currentScreenHandler instanceof MerchantScreenHandler msh && msh.syncId == syncId) {
                    VillagerProtection.CheckResult check = VillagerProtection.check(((MerchantScreenHandlerAccessor) msh).betterDrehmal$getMerchant());
                    allowed = check.allowed();
                    reason = check.reason();
                }
                PacketByteBuf res = PacketByteBufs.create();
                res.writeBoolean(allowed);
                res.writeBoolean(false);
                res.writeInt(-1);
                res.writeBoolean(false);
                res.writeString(reason);
                ServerPlayNetworking.send(player, ModPackets.S2C_REROLL_RESULT, res);
            });
        });
    }

    private void registerCaptureEvents() {
        UseBlockCallback.EVENT.register((player, world, hand, hitResult) -> {
            if (!world.isClient && player instanceof ServerPlayerEntity sp) {
                BlockPos pos = hitResult.getBlockPos();
                BlockEntity be = world.getBlockEntity(pos);
                if (be instanceof LecternBlockEntity lectern) {
                    ItemStack book = lectern.getBook();
                    if (BookFingerprint.isLoreBook(book)) {
                        archiveBookServer(sp, book, "讲台", pos);
                    }
                }
            }
            return ActionResult.PASS;
        });

        UseEntityCallback.EVENT.register((player, world, hand, entity, hitResult) -> {
            if (!world.isClient && player instanceof ServerPlayerEntity sp && entity instanceof ItemFrameEntity frame) {
                ItemStack held = frame.getHeldItemStack();
                if (BookFingerprint.isLoreBook(held)) {
                    archiveBookServer(sp, held, "展示框", frame.getBlockPos());
                }
            }
            return ActionResult.PASS;
        });
    }

    private void archiveBookServer(ServerPlayerEntity player, ItemStack book, String carrier, BlockPos pos) {
        if (player.getServer() == null) return;
        CodexPersistentState state = CodexPersistentState.get(player.getServer());
        PlayerCodexData data = state.getOrCreate(player.getUuid());
        String dim = player.getServerWorld().getRegistryKey().getValue().toString();
        PlayerCodexData.ArchivedEntry entry = BookFingerprint.buildEntry(data, book, carrier, dim, pos.getX(), pos.getY(), pos.getZ());
        if (!data.entries.containsKey(entry.id)) {
            data.entries.put(entry.id, entry);
            state.markDirty();
            AchievementManager.evaluateAndNotify(player, data);
            syncCodexToPlayer(player, data);
            player.sendMessage(Text.literal("已归档剧情书：《" + entry.title + "》").formatted(Formatting.GOLD), true);
        }
    }

    private void registerCommands() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            dispatcher.register(CommandManager.literal("bd")
                    .then(CommandManager.literal("codex").executes(ctx -> {
                        ServerPlayerEntity player = ctx.getSource().getPlayer();
                        if (player != null) {
                            ItemStack book = CodexItemHelper.createStarterCodex();
                            if (!player.getInventory().insertStack(book)) {
                                player.dropItem(book, false);
                            }
                            player.sendMessage(Text.literal("已补发《" + CommonConfig.get().codex.defaultBookName + "》。").formatted(Formatting.GOLD), false);
                        }
                        return 1;
                    }))
                    .then(CommandManager.literal("debug")
                            .then(CommandManager.literal("inspect-progress").executes(ctx -> {
                                ServerPlayerEntity player = ctx.getSource().getPlayer();
                                if (player != null) {
                                    StringBuilder sb = new StringBuilder("§6[BetterDrehmal 探针]§r 计分板数值: ");
                                    int shown = 0;
                                    for (ScoreboardObjective obj : player.getScoreboard().getObjectives()) {
                                        if (player.getScoreboard().playerHasObjective(player.getEntityName(), obj)) {
                                            int val = player.getScoreboard().getPlayerScore(player.getEntityName(), obj).getScore();
                                            if (val != 0 && shown < 15) {
                                                sb.append(obj.getName()).append("=").append(val).append(" ");
                                                shown++;
                                            }
                                        }
                                    }
                                    player.sendMessage(Text.literal(sb.toString()), false);
                                }
                                return 1;
                            }))
                    )
            );
        });
    }

    private void registerServerTick() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            serverTickCounter++;
            boolean doProgress = (serverTickCounter % 40 == 0);
            int radarInterval = Math.max(20, CommonConfig.get().loreRadar.scanIntervalTicks);
            boolean doRadar = CommonConfig.get().loreRadar.enabled && (serverTickCounter % radarInterval == 0);

            if (!doProgress && !doRadar) return;

            CodexPersistentState state = CodexPersistentState.get(server);
            for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
                PlayerCodexData data = state.getOrCreate(player.getUuid());
                if (doProgress) {
                    int prevBooks = data.entries.size();
                    int prevItems = data.collectedCustomItems.size();
                    int prevCells = data.exploredCells.size();
                    int prevTowers = data.towersActivated;
                    int prevDisc = data.seenDiscoveryIds.size();
                    AchievementManager.updatePlayerProgressFromWorld(player, data);
                    List<CatalogLoader.AdvancementDef> unlocked = AchievementManager.evaluateAndNotify(player, data);
                    if (!unlocked.isEmpty() || data.entries.size() != prevBooks || data.collectedCustomItems.size() != prevItems
                            || data.exploredCells.size() != prevCells || data.towersActivated != prevTowers
                            || data.seenDiscoveryIds.size() != prevDisc) {
                        state.markDirty();
                        syncCodexToPlayer(player, data);
                    }
                }
                if (doRadar) {
                    LoreRadarScanner.RadarHit hit = LoreRadarScanner.scanNearPlayer(player, data);
                    PacketByteBuf buf = PacketByteBufs.create();
                    buf.writeBoolean(hit.found());
                    buf.writeDouble(hit.distance());
                    buf.writeInt(hit.dy());
                    buf.writeString(hit.label());
                    ServerPlayNetworking.send(player, ModPackets.S2C_RADAR_PULSE, buf);
                }
            }
        });
    }

    public static void syncCodexToPlayer(ServerPlayerEntity player, PlayerCodexData data) {
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeString(GSON.toJson(data), 262144);
        ServerPlayNetworking.send(player, ModPackets.S2C_SYNC_CODEX, buf);
    }
}
