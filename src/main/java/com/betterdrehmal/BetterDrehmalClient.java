package com.betterdrehmal;

import com.betterdrehmal.client.gui.CodexAchievementToast;
import com.betterdrehmal.client.gui.CodexScreen;
import com.betterdrehmal.client.gui.VillagerRerollPanel;
import com.betterdrehmal.config.ClientConfig;
import com.betterdrehmal.data.CatalogLoader;
import com.betterdrehmal.data.ClientProfileStorage;
import com.betterdrehmal.data.PlayerCodexData;
import com.betterdrehmal.feature.codex.CodexItemHelper;
import com.betterdrehmal.feature.lore.BookFingerprint;
import com.betterdrehmal.network.ModPackets;
import com.google.gson.Gson;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.LecternBlockEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.GameMenuScreen;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.client.gui.screen.ingame.MerchantScreen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.entity.decoration.ItemFrameEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.registry.Registries;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Formatting;
import net.minecraft.util.TypedActionResult;
import net.minecraft.util.math.BlockPos;

public class BetterDrehmalClient implements ClientModInitializer {
    private static final Gson GSON = new Gson();

    private static boolean serverHasMod = false;
    private static boolean serverVillagerRerollEnabled = false;
    private static boolean serverLoreRadarEnabled = false;
    private static String serverLoreRadarMode = "PULSE";
    private static int serverMaxRerolls = 500;
    private static int serverRerollInterval = 5;

    private static VillagerRerollPanel activeRerollPanel = null;

    private static boolean radarActive = false;
    private static double radarDist = 0;
    private static int radarDy = 0;
    private static String radarLabel = "";

    private int clientTickCounter = 0;

    @Override
    public void onInitializeClient() {
        ClientConfig.load();
        CatalogLoader.loadAll();

        registerConnectionLifecycle();
        registerS2CHandlers();
        registerCodexInteractions();
        registerHolotextListener();
        registerClientCommands();
        registerOptionalScreenButtons();
        registerRadarHud();
        registerClientTick();
    }

    public static boolean isServerHasMod() { return serverHasMod; }
    public static boolean isVillagerRerollAvailable() { return serverHasMod && serverVillagerRerollEnabled; }
    public static int getServerMaxRerolls() { return serverMaxRerolls; }
    public static int getServerRerollInterval() { return serverRerollInterval; }
    public static void setActiveRerollPanel(VillagerRerollPanel panel) { activeRerollPanel = panel; }

    private void registerConnectionLifecycle() {
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            serverHasMod = false;
            serverVillagerRerollEnabled = false;
            serverLoreRadarEnabled = false;
            radarActive = false;
            client.execute(() -> ClientProfileStorage.loadForCurrentSession(client));
        });

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            if (!serverHasMod) {
                ClientProfileStorage.saveCurrent();
            }
            serverHasMod = false;
            serverVillagerRerollEnabled = false;
            serverLoreRadarEnabled = false;
            radarActive = false;
            activeRerollPanel = null;
            ClientProfileStorage.clearOnDisconnect();
        });
    }

    private void registerS2CHandlers() {
        ClientPlayNetworking.registerGlobalReceiver(ModPackets.S2C_HANDSHAKE, (client, handler, buf, responseSender) -> {
            int proto = buf.readInt();
            boolean codexOn = buf.readBoolean();
            boolean rerollOn = buf.readBoolean();
            boolean radarOn = buf.readBoolean();
            String radarMode = buf.readString(32);
            int maxRerolls = buf.readInt();
            int interval = buf.readInt();
            client.execute(() -> {
                serverHasMod = (proto == ModPackets.PROTOCOL_VERSION) && codexOn;
                serverVillagerRerollEnabled = rerollOn;
                serverLoreRadarEnabled = radarOn;
                serverLoreRadarMode = radarMode;
                serverMaxRerolls = maxRerolls;
                serverRerollInterval = interval;
            });
        });

        ClientPlayNetworking.registerGlobalReceiver(ModPackets.S2C_SYNC_CODEX, (client, handler, buf, responseSender) -> {
            String json = buf.readString(262144);
            client.execute(() -> {
                PlayerCodexData synced = GSON.fromJson(json, PlayerCodexData.class);
                ClientProfileStorage.replaceFromServer(synced);
            });
        });

        ClientPlayNetworking.registerGlobalReceiver(ModPackets.S2C_UNLOCK_TOAST, (client, handler, buf, responseSender) -> {
            String title = buf.readString(128);
            String frame = buf.readString(32);
            String iconId = buf.readString(128);
            client.execute(() -> client.getToastManager().add(new CodexAchievementToast(title, frame, iconId)));
        });

        ClientPlayNetworking.registerGlobalReceiver(ModPackets.S2C_REROLL_RESULT, (client, handler, buf, responseSender) -> {
            boolean success = buf.readBoolean();
            boolean matched = buf.readBoolean();
            int matchedIndex = buf.readInt();
            boolean autoBought = buf.readBoolean();
            String msg = buf.readString(256);
            client.execute(() -> {
                if (activeRerollPanel != null) {
                    activeRerollPanel.onServerResult(success, matched, matchedIndex, autoBought, msg);
                }
            });
        });

        ClientPlayNetworking.registerGlobalReceiver(ModPackets.S2C_RADAR_PULSE, (client, handler, buf, responseSender) -> {
            boolean found = buf.readBoolean();
            double dist = buf.readDouble();
            int dy = buf.readInt();
            String label = buf.readString(64);
            client.execute(() -> {
                radarActive = found;
                radarDist = dist;
                radarDy = dy;
                radarLabel = label;
            });
        });
    }

    private void registerHolotextListener() {
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (overlay) return;
            MinecraftClient client = MinecraftClient.getInstance();
            if (client.player == null || client.world == null) return;
            String raw = message.getString().trim();
            if (raw.length() < 12) return;
            String dim = client.world.getRegistryKey().getValue().toString();
            CatalogLoader.LoreIndexEntry near = CatalogLoader.matchNearEntry(
                    dim, client.player.getBlockX(), client.player.getBlockY(), client.player.getBlockZ(), 8
            );
            boolean isNearHolo = (near != null && "HOLOTEXT".equals(near.type));
            boolean looksLikeHolo = raw.contains("[avSYS]") || raw.contains("【全息") || raw.contains("[HOLOTEXT]");
            if (isNearHolo || looksLikeHolo) {
                if (serverHasMod) {
                    PacketByteBuf buf = PacketByteBufs.create();
                    buf.writeString(raw, 4096);
                    ClientPlayNetworking.send(ModPackets.C2S_HOLOTEXT_CAPTURE, buf);
                } else {
                    PlayerCodexData data = ClientProfileStorage.getData();
                    PlayerCodexData.ArchivedEntry entry = BookFingerprint.buildHolotextEntry(
                            data, raw, dim, client.player.getBlockX(), client.player.getBlockY(), client.player.getBlockZ()
                    );
                    if (!data.entries.containsKey(entry.id)) {
                        data.entries.put(entry.id, entry);
                        evaluateClientOnlyAchievements(client, data);
                        ClientProfileStorage.saveCurrent();
                    }
                }
            }
        });
    }

    private void registerCodexInteractions() {
        UseItemCallback.EVENT.register((player, world, hand) -> {
            if (world.isClient) {
                ItemStack stack = player.getStackInHand(hand);
                if (CodexItemHelper.isClientCodexItem(stack)) {
                    openCodexScreen(MinecraftClient.getInstance());
                    return TypedActionResult.success(stack);
                }
            }
            return TypedActionResult.pass(player.getStackInHand(hand));
        });

        ItemTooltipCallback.EVENT.register((stack, context, lines) -> {
            if (CodexItemHelper.isClientCodexItem(stack)) {
                PlayerCodexData data = ClientProfileStorage.getData();
                lines.add(Text.literal("成就进度：" + data.unlockedAchievements.size() + " / " + CatalogLoader.getAdvancements().size()).formatted(Formatting.GOLD));
                lines.add(Text.literal("剧情书库：" + data.countBooks() + " 本 · 全息档案：" + data.countHolotexts() + " 条").formatted(Formatting.AQUA));
                lines.add(Text.literal("大世界探索度：" + data.getExplorationPercent() + "%").formatted(Formatting.GREEN));
                lines.add(Text.literal("右键翻阅手记").formatted(Formatting.GRAY));
            }
        });

        UseBlockCallback.EVENT.register((player, world, hand, hitResult) -> {
            if (world.isClient && !serverHasMod) {
                BlockPos pos = hitResult.getBlockPos();
                BlockEntity be = world.getBlockEntity(pos);
                if (be instanceof LecternBlockEntity lectern && BookFingerprint.isLoreBook(lectern.getBook())) {
                    captureBookClientOnly(MinecraftClient.getInstance(), lectern.getBook(), "讲台", pos);
                }
            }
            return ActionResult.PASS;
        });

        UseEntityCallback.EVENT.register((player, world, hand, entity, hitResult) -> {
            if (world.isClient && !serverHasMod && entity instanceof ItemFrameEntity frame) {
                if (BookFingerprint.isLoreBook(frame.getHeldItemStack())) {
                    captureBookClientOnly(MinecraftClient.getInstance(), frame.getHeldItemStack(), "展示框", frame.getBlockPos());
                }
            }
            return ActionResult.PASS;
        });
    }

    private void registerClientCommands() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            dispatcher.register(ClientCommandManager.literal("bdc")
                    .executes(ctx -> {
                        MinecraftClient client = MinecraftClient.getInstance();
                        client.execute(() -> openCodexScreen(client));
                        return 1;
                    })
                    .then(ClientCommandManager.literal("reload").executes(ctx -> {
                        ClientConfig.load();
                        ctx.getSource().sendFeedback(Text.literal("已重新加载 better_drehmal_client.json 配置。").formatted(Formatting.GREEN));
                        return 1;
                    }))
            );
        });
    }

    private void registerOptionalScreenButtons() {
        ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) -> {
            if (screen instanceof InventoryScreen && ClientConfig.get().showInventoryButton) {
                Screens.getButtons(screen).add(
                        ButtonWidget.builder(Text.literal("手记"), btn -> openCodexScreen(client))
                                .dimensions(8, 8, 44, 20)
                                .build()
                );
            } else if (screen instanceof GameMenuScreen && ClientConfig.get().showPauseMenuButton) {
                Screens.getButtons(screen).add(
                        ButtonWidget.builder(Text.literal("行者手记"), btn -> openCodexScreen(client))
                                .dimensions(8, 8, 64, 20)
                                .build()
                );
            }
        });
    }

    private void registerRadarHud() {
        HudRenderCallback.EVENT.register((context, tickDelta) -> {
            boolean enabled = serverHasMod ? serverLoreRadarEnabled : ClientConfig.get().clientRadarEnabled;
            if (!enabled || !radarActive) return;
            MinecraftClient client = MinecraftClient.getInstance();
            if (client.player == null || client.options.hudHidden) return;

            String mode = serverHasMod ? serverLoreRadarMode : ClientConfig.get().clientRadarMode;
            if ("OFF".equalsIgnoreCase(mode)) return;

            String text;
            if ("DIRECTION".equalsIgnoreCase(mode)) {
                String vDir = radarDy > 3 ? "偏上" : (radarDy < -3 ? "偏下" : "同层");
                text = String.format("◈ %s · 约%.0fm (%s)", radarLabel, radarDist, vDir);
            } else {
                text = String.format("◈ 附近感应到%s (约%.0fm)", radarLabel, radarDist);
            }
            int w = client.textRenderer.getWidth(text) + 12;
            int x = client.getWindow().getScaledWidth() - w - 8;
            int y = 8;
            context.fill(x, y, x + w, y + 18, 0xAA1E1E24);
            context.drawBorder(x, y, w, 18, 0xFFD9A640);
            context.drawTextWithShadow(client.textRenderer, text, x + 6, y + 5, 0xFFFFE599);
        });
    }

    private void registerClientTick() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.player == null || client.world == null) return;
            clientTickCounter++;

            if (activeRerollPanel != null && client.currentScreen instanceof MerchantScreen) {
                activeRerollPanel.tick();
            }

            if (!serverHasMod && clientTickCounter % 40 == 0) {
                PlayerCodexData data = ClientProfileStorage.getData();
                boolean dirty = false;

                int cellX = Math.floorDiv(client.player.getBlockX(), 128);
                int cellZ = Math.floorDiv(client.player.getBlockZ(), 128);
                if (data.exploredCells.add(cellX + "," + cellZ)) dirty = true;

                CatalogLoader.RegionDef region = CatalogLoader.resolveRegion(client.player.getBlockX(), client.player.getBlockZ());
                if (region != null && data.visitedRegions.add(region.id)) dirty = true;

                dirty |= scanClientInventory(client, data);
                dirty |= evaluateClientOnlyAchievements(client, data);

                if (dirty) {
                    ClientProfileStorage.saveCurrent();
                }
            }
        });
    }

    public static void openCodexScreen(MinecraftClient client) {
        if (client == null || client.player == null) return;
        if (serverHasMod) {
            ClientPlayNetworking.send(ModPackets.C2S_CODEX_OPENED, PacketByteBufs.empty());
        } else {
            PlayerCodexData data = ClientProfileStorage.getData();
            if (!data.codexOpened) {
                data.codexOpened = true;
                evaluateClientOnlyAchievements(client, data);
                ClientProfileStorage.saveCurrent();
            }
        }
        client.setScreen(new CodexScreen());
    }

    public static void triggerBackfillScan(MinecraftClient client) {
        if (serverHasMod) {
            ClientPlayNetworking.send(ModPackets.C2S_SCAN_BACKFILL, PacketByteBufs.empty());
        } else if (client.player != null) {
            PlayerCodexData data = ClientProfileStorage.getData();
            boolean dirty = scanClientInventory(client, data);
            dirty |= evaluateClientOnlyAchievements(client, data);
            if (dirty) ClientProfileStorage.saveCurrent();
            client.player.sendMessage(Text.literal("本地背包补录扫描完成。").formatted(Formatting.GREEN), true);
        }
    }

    public static void syncBookUpdate(PlayerCodexData.ArchivedEntry entry) {
        if (serverHasMod) {
            PacketByteBuf buf = PacketByteBufs.create();
            buf.writeString(entry.id, 128);
            buf.writeString(entry.readState, 32);
            buf.writeInt(entry.lastPage);
            buf.writeBoolean(entry.favorite);
            buf.writeBoolean(entry.hidden);
            ClientPlayNetworking.send(ModPackets.C2S_BOOK_UPDATE, buf);
        } else {
            ClientProfileStorage.saveCurrent();
        }
    }

    private static void captureBookClientOnly(MinecraftClient client, ItemStack book, String carrier, BlockPos pos) {
        if (client.player == null || client.world == null) return;
        PlayerCodexData data = ClientProfileStorage.getData();
        String dim = client.world.getRegistryKey().getValue().toString();
        PlayerCodexData.ArchivedEntry entry = BookFingerprint.buildEntry(data, book, carrier, dim, pos.getX(), pos.getY(), pos.getZ());
        if (!data.entries.containsKey(entry.id)) {
            data.entries.put(entry.id, entry);
            evaluateClientOnlyAchievements(client, data);
            ClientProfileStorage.saveCurrent();
            client.player.sendMessage(Text.literal("已归档剧情书：《" + entry.title + "》").formatted(Formatting.GOLD), true);
        }
    }

    private static boolean scanClientInventory(MinecraftClient client, PlayerCodexData data) {
        if (client.player == null || client.world == null) return false;
        boolean dirty = false;
        String dim = client.world.getRegistryKey().getValue().toString();
        for (int i = 0; i < client.player.getInventory().size(); i++) {
            ItemStack stack = client.player.getInventory().getStack(i);
            if (stack.isEmpty()) continue;

            NbtCompound nbt = stack.getNbt();
            if (nbt != null && nbt.contains("CustomModelData")) {
                int cmd = nbt.getInt("CustomModelData");
                String itemId = Registries.ITEM.getId(stack.getItem()).toString();
                if (CatalogLoader.isKnownCustomItem(itemId, cmd)) {
                    if (data.collectedCustomItems.add(itemId + "#" + cmd)) dirty = true;
                }
            }
            if (BookFingerprint.isLoreBook(stack)) {
                PlayerCodexData.ArchivedEntry entry = BookFingerprint.buildEntry(
                        data, stack, "背包", dim, client.player.getBlockX(), client.player.getBlockY(), client.player.getBlockZ()
                );
                if (!data.entries.containsKey(entry.id)) {
                    data.entries.put(entry.id, entry);
                    dirty = true;
                }
            }
        }
        return dirty;
    }

    private static boolean evaluateClientOnlyAchievements(MinecraftClient client, PlayerCodexData data) {
        boolean dirty = false;
        for (CatalogLoader.AdvancementDef def : CatalogLoader.getAdvancements()) {
            if (data.unlockedAchievements.contains(def.id)) continue;
            boolean met = switch (def.triggerType) {
                case "codex_opened" -> data.codexOpened;
                case "explore_percent" -> data.getExplorationPercent() >= def.targetValue;
                case "books_count" -> data.countBooks() >= def.targetValue;
                case "holo_count" -> data.countHolotexts() >= def.targetValue;
                case "custom_items_count" -> data.collectedCustomItems.size() >= def.targetValue;
                case "secrets_count" -> data.collectedSecrets.size() >= def.targetValue;
                default -> false;
            };
            if (met) {
                data.unlockedAchievements.add(def.id);
                dirty = true;
                client.getToastManager().add(new CodexAchievementToast(def.title, def.frame, def.icon));
            }
        }
        return dirty;
    }
}
