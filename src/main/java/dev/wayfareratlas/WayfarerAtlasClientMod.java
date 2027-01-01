package dev.wayfareratlas;

import com.google.gson.Gson;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import dev.wayfareratlas.api.MapBackend;
import dev.wayfareratlas.api.MapBackendRegistry;
import dev.wayfareratlas.cinematic.RegionOrbController;
import dev.wayfareratlas.cinematic.UnlockCinematicController;
import dev.wayfareratlas.cinematic.WorldBeamRenderer;
import dev.wayfareratlas.codex.CatalogLoader;
import dev.wayfareratlas.codex.ClientCodexCache;
import dev.wayfareratlas.codex.CodexMapPinProvider;
import dev.wayfareratlas.codex.PlayerCodexData;
import dev.wayfareratlas.codex.client.CodexScreen;
import dev.wayfareratlas.codex.client.HoloGyroCompass;
import dev.wayfareratlas.codex.client.VillagerRerollPanel;
import dev.wayfareratlas.codex.client.WayfarerConfigScreen;
import dev.wayfareratlas.config.CinematicThemeConfig;
import dev.wayfareratlas.config.WayfarerClientConfig;
import dev.wayfareratlas.legend.LegendLayersScreen;
import dev.wayfareratlas.legend.MapLayerConfig;
import dev.wayfareratlas.net.ClientNetworkState;
import dev.wayfareratlas.net.WayfarerPackets;
import dev.wayfareratlas.pins.ExternalIconLoader;
import dev.wayfareratlas.pins.JsonPinRegistry;
import dev.wayfareratlas.region.ClientRegionUnlockHandler;
import dev.wayfareratlas.region.ExploredChunkStore;
import dev.wayfareratlas.region.RegionGridIndex;
import dev.wayfareratlas.region.RegionRegistry;
import dev.wayfareratlas.region.RegionUnlockApi;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.renderer.item.ItemProperties;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.LevelResource;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Unified client entrypoint for Wayfarer Atlas.
 *
 * <p>100% decoupled from any specific map mod: optional map backends (such as Diorama) are
 * discovered and registered dynamically via {@link MapBackendRegistry}. When no map mod is
 * installed, the Chronicle Codex, Star-Map, Lore Radar, Villager Reroll, and World Unlock
 * Cinematic continue functioning cleanly with zero crashes.
 */
public final class WayfarerAtlasClientMod implements ClientModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("wayfarer-atlas");
    private static final Gson GSON = new Gson();

    private static KeyMapping openCodexKey;

    private static boolean serverHasMod = false;
    private static boolean serverCodexEnabled = false;
    private static boolean serverLoreRadarEnabled = false;
    private static boolean serverTradeRerollEnabled = false;
    private static String serverLoreRadarMode = "VERTICAL";
    private static boolean canEditServerConfig = false;

    private static boolean radarActive = false;
    private static double radarDist = 0.0;
    private static int radarDy = 0;
    private static String radarLabel = "";
    private static float radarDirX = 0f;
    private static float radarDirY = 0f;
    private static float radarDirZ = 0f;
    private static boolean radarHasPos = false;
    private static int radarTargetX = 0, radarTargetY = 0, radarTargetZ = 0;

    private static boolean navActive = false;
    private static String navTargetId = "";
    private static String navLabel = "";
    private static String navDimension = "minecraft:overworld";
    private static int navX = 0, navY = 0, navZ = 0;

    private static Component toastText = null;
    private static long toastExpireMs = 0L;

    @Override
    public void onInitializeClient() {
        WayfarerClientConfig.load();
        registerOptionalMapBackends();
        MapLayerConfig.load();

        RegionUnlockApi.registerClientHandler(ClientRegionUnlockHandler::unlock);
        RegionRegistry.reload(null);
        CinematicThemeConfig.reload(null);
        CodexMapPinProvider.initClient();
        JsonPinRegistry.initClient();
        JsonPinRegistry.reload(null);
        ExternalIconLoader.reload(null);

        openCodexKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
            "key.wayfarer_atlas.open_codex",
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_K,
            "key.categories.wayfarer_atlas"
        ));

        ClientNetworkState.registerClientReceivers();
        registerCodexS2CHandlers();
        registerClientEvents();
        registerModelPredicates();
        registerHud();
        registerScreens();
        registerCommands();

        LOGGER.info("Wayfarer Atlas v{} client initialized (active map backend: {}).",
            WayfarerAtlasCommonMod.MOD_VERSION, MapBackendRegistry.active().id());
    }

    /**
     * Dynamically activates optional map-mod backends without referencing their classes at
     * verification time if the map mod is absent.
     */
    private static void registerOptionalMapBackends() {
        if (FabricLoader.getInstance().isModLoaded("diorama")) {
            try {
                Class<?> cls = Class.forName("dev.wayfareratlas.backend.diorama.DioramaMapBackend");
                cls.getMethod("registerIfPresent").invoke(null);
            } catch (Throwable t) {
                LOGGER.warn("Failed to register optional Diorama map backend: {}", t.getMessage());
            }
        }
    }

    private void registerModelPredicates() {
        ItemProperties.register(
            Items.BOOK,
            new ResourceLocation(WayfarerAtlasCommonMod.MOD_ID, "codex_pad"),
            (stack, level, entity, seed) -> isCodexTriggerBook(stack) ? 1.0f : 0.0f
        );
    }

    public static boolean isCodexTriggerBook(ItemStack stack) {
        if (stack == null || !stack.is(Items.BOOK) || !stack.hasCustomHoverName()) return false;
        String raw = ChatFormatting.stripFormatting(stack.getHoverName().getString());
        if (raw == null) return false;
        String name = raw.trim();
        for (String trigger : WayfarerClientConfig.get().codexBookNames) {
            if (trigger != null && !trigger.isBlank() && name.equalsIgnoreCase(trigger.trim())) {
                return true;
            }
        }
        return false;
    }

    private void registerCodexS2CHandlers() {
        ClientPlayNetworking.registerGlobalReceiver(WayfarerPackets.S2C_CODEX_HANDSHAKE, (client, handler, buf, sender) -> {
            int proto = buf.readInt();
            boolean codexOn = buf.readBoolean();
            boolean radarOn = buf.readBoolean();
            String radarMode = buf.readUtf(32);
            boolean canEdit = buf.readBoolean();
            boolean rerollOn = buf.readBoolean();
            client.execute(() -> {
                serverHasMod = (proto == WayfarerPackets.CODEX_PROTOCOL_VERSION);
                serverCodexEnabled = serverHasMod && codexOn;
                serverLoreRadarEnabled = serverHasMod && radarOn;
                serverTradeRerollEnabled = serverHasMod && rerollOn;
                serverLoreRadarMode = radarMode;
                canEditServerConfig = serverHasMod && canEdit;
                if (!serverLoreRadarEnabled) radarActive = false;
            });
        });

        ClientPlayNetworking.registerGlobalReceiver(WayfarerPackets.S2C_SYNC_CATALOGS, (client, handler, buf, sender) -> {
            byte[] compressed = buf.readByteArray(1048576);
            CatalogLoader.ClientCatalogPayload decoded = CatalogLoader.decodeServerCatalogPayload(compressed);
            client.execute(() -> ClientCodexCache.replaceCatalog(decoded));
        });

        ClientPlayNetworking.registerGlobalReceiver(WayfarerPackets.S2C_SYNC_SUMMARY, (client, handler, buf, sender) -> {
            String json = buf.readUtf(262144);
            client.execute(() -> {
                ClientCodexCache.ensureLoaded(client);
                PlayerCodexData.ClientSummaryPayload summary = GSON.fromJson(json, PlayerCodexData.ClientSummaryPayload.class);
                ClientCodexCache.replaceSummary(summary);
            });
        });

        ClientPlayNetworking.registerGlobalReceiver(WayfarerPackets.S2C_ENTRY_BODY, (client, handler, buf, sender) -> {
            String entryId = buf.readUtf(128);
            buf.readUtf(64); // catalogHash (tracked via summary sync)
            int count = buf.readInt();
            List<String> pages = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                pages.add(buf.readUtf(32767));
            }
            client.execute(() -> {
                ClientCodexCache.ensureLoaded(client);
                ClientCodexCache.putBody(entryId, pages);
            });
        });

        ClientPlayNetworking.registerGlobalReceiver(WayfarerPackets.S2C_RADAR_PULSE, (client, handler, buf, sender) -> {
            boolean found = buf.readBoolean();
            double dist = buf.readDouble();
            int dy = buf.readInt();
            String label = buf.readUtf(64);
            float dx = buf.readableBytes() >= 12 ? buf.readFloat() : 0f;
            float dyDir = buf.readableBytes() >= 8 ? buf.readFloat() : 0f;
            float dz = buf.readableBytes() >= 4 ? buf.readFloat() : 0f;
            boolean hasPos = buf.readableBytes() >= 12;
            int rtx = hasPos ? buf.readInt() : 0;
            int rty = hasPos ? buf.readInt() : 0;
            int rtz = hasPos ? buf.readInt() : 0;
            client.execute(() -> {
                radarActive = found;
                radarDist = dist;
                radarDy = dy;
                radarLabel = label;
                radarDirX = dx;
                radarDirY = dyDir;
                radarDirZ = dz;
                radarHasPos = found && hasPos;
                radarTargetX = rtx;
                radarTargetY = rty;
                radarTargetZ = rtz;
            });
        });

        ClientPlayNetworking.registerGlobalReceiver(WayfarerPackets.S2C_TOAST, (client, handler, buf, sender) -> {
            String key = buf.readUtf(128);
            String arg = buf.readUtf(128);
            client.execute(() -> {
                toastText = arg.isEmpty() ? Component.translatable(key) : Component.translatable(key, arg);
                toastExpireMs = System.currentTimeMillis() + 3600L;
            });
        });

        ClientPlayNetworking.registerGlobalReceiver(WayfarerPackets.S2C_REROLL_RESULT, (client, handler, buf, sender) -> {
            boolean success = buf.readBoolean();
            boolean matched = buf.readBoolean();
            int attempts = buf.readInt();
            String msg = buf.readUtf(128);
            client.execute(() -> VillagerRerollPanel.onServerResult(success, matched, attempts, msg));
        });
    }

    private void registerClientEvents() {
        WorldRenderEvents.AFTER_TRANSLUCENT.register(WorldBeamRenderer::render);
        WorldRenderEvents.AFTER_TRANSLUCENT.register(RegionOrbController::renderWorld);
        WorldRenderEvents.AFTER_TRANSLUCENT.register(HoloGyroCompass::renderWorld);

        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) ->
            client.execute(() -> {
                // Clear any stale navigation or radar state from a previous world/save
                navActive = false;
                navTargetId = "";
                navLabel = "";
                radarActive = false;
                radarHasPos = false;
                ClientCodexCache.loadLocalCache(client);
                Path worldDir = resolveClientWorldRoot(client);
                CinematicThemeConfig.reload(worldDir);
                JsonPinRegistry.reload(worldDir);
                ExternalIconLoader.reload(worldDir);
            })
        );

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            UnlockCinematicController.cancel();
            RegionOrbController.cancel();
            serverHasMod = false;
            serverCodexEnabled = false;
            serverLoreRadarEnabled = false;
            serverTradeRerollEnabled = false;
            canEditServerConfig = false;
            radarActive = false;
            navActive = false;
            navTargetId = "";
            toastText = null;
            ClientCodexCache.clearSession();
            dev.wayfareratlas.region.MapHeightmapRegistry.clearCache();
        });

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            UnlockCinematicController.tickClient();
            RegionOrbController.tickClient(client);
            while (openCodexKey.consumeClick()) {
                openCodex(client);
            }
            tickNavigationArrival(client);
        });

        UseBlockCallback.EVENT.register((player, level, hand, hitResult) -> {
            if (level.isClientSide && RegionOrbController.tryInteractRightClick(Minecraft.getInstance())) {
                return net.minecraft.world.InteractionResult.SUCCESS;
            }
            return net.minecraft.world.InteractionResult.PASS;
        });

        UseItemCallback.EVENT.register((player, level, hand) -> {
            if (level.isClientSide) {
                if (RegionOrbController.tryInteractRightClick(Minecraft.getInstance())) {
                    return InteractionResultHolder.success(player.getItemInHand(hand));
                }
                if (serverCodexEnabled) {
                    ItemStack stack = player.getItemInHand(hand);
                    if (stack.is(WayfarerAtlasCommonMod.WAYFARER_CODEX_ITEM) || isCodexTriggerBook(stack)) {
                        openCodex(Minecraft.getInstance());
                        return InteractionResultHolder.success(stack);
                    }
                }
            }
            return InteractionResultHolder.pass(player.getItemInHand(hand));
        });
    }

    private void registerHud() {
        HudRenderCallback.EVENT.register((ctx, tickDelta) -> {
            Minecraft client = Minecraft.getInstance();
            if (client.player == null || client.options.hideGui) return;
            RegionOrbController.renderHudPrompt(ctx, client);

            // Unified floating Holographic Gyroscope Compass (auto-appears on nav target OR radar signal)
            HoloGyroCompass.renderHud(ctx, client);

            int screenW = client.getWindow().getGuiScaledWidth();
            if (toastText != null && System.currentTimeMillis() < toastExpireMs) {
                int w = client.font.width(toastText) + 16;
                int x = (screenW - w) / 2;
                int y = 42;
                ctx.fill(x, y, x + w, y + 18, 0xDD131B26);
                ctx.renderOutline(x, y, w, 18, 0xFFD9B25A);
                ctx.drawString(client.font, toastText, x + 8, y + 5, 0xFFFFF0C2, true);
            }
        });
    }

    private void registerScreens() {
        ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) -> {
            if (serverCodexEnabled && screen instanceof InventoryScreen && WayfarerClientConfig.get().showInventoryButton) {
                Screens.getButtons(screen).add(Button.builder(
                    Component.translatable("screen.wayfarer_atlas.title"),
                    b -> openCodex(client)
                ).bounds(6, scaledHeight - 24, 92, 18).build());
            }
            if (serverCodexEnabled && screen instanceof PauseScreen && WayfarerClientConfig.get().showPauseMenuButton) {
                Screens.getButtons(screen).add(Button.builder(
                    Component.translatable("screen.wayfarer_atlas.title"),
                    b -> openCodex(client)
                ).bounds(6, scaledHeight - 24, 92, 18).build());
            }
        });
    }

    private void registerCommands() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
            dispatcher.register(ClientCommandManager.literal("wayfarer")
                .executes(ctx -> {
                    WayfarerClientConfig cfg = WayfarerClientConfig.get();
                    MapBackend backend = MapBackendRegistry.active();
                    String netInfo = ClientNetworkState.isConnectedToModdedServer()
                        ? ("moddedServer(minLod=" + ClientNetworkState.serverSyncMinLod() + ",mode=" + ClientNetworkState.serverShareMode() + ")")
                        : "local/vanilla";
                    ctx.getSource().sendFeedback(Component.literal(String.format(
                        "[Wayfarer Atlas v%s] backend=%s, radius=%dc(%s), codex=%s, net=%s",
                        WayfarerAtlasCommonMod.MOD_VERSION, backend.statusSummary(),
                        cfg.radiusChunks, cfg.circular ? "circle" : "square",
                        serverCodexEnabled ? "online" : "offline", netInfo
                    )));
                    return 1;
                })
                .then(ClientCommandManager.literal("codex").executes(ctx -> {
                    openCodex(Minecraft.getInstance());
                    return 1;
                }))
                .then(ClientCommandManager.literal("config").executes(ctx -> {
                    Minecraft mc = Minecraft.getInstance();
                    mc.setScreen(new WayfarerConfigScreen(mc.screen, WayfarerConfigScreen.TAB_EXPLORE));
                    return 1;
                }))
                .then(ClientCommandManager.literal("dev")
                    .executes(ctx -> {
                        WayfarerClientConfig cfg = WayfarerClientConfig.get();
                        if (!cfg.devModeEnabled) {
                            ctx.getSource().sendFeedback(Component.literal("§e[Wayfarer Atlas] 开发调试选项当前已隐藏，请输入 §b/wayfarer dev on §e开启。"));
                            return 1;
                        }
                        Minecraft mc = Minecraft.getInstance();
                        mc.setScreen(new WayfarerConfigScreen(mc.screen, WayfarerConfigScreen.TAB_DEV));
                        return 1;
                    })
                    .then(ClientCommandManager.literal("on").executes(ctx -> {
                        WayfarerClientConfig cfg = WayfarerClientConfig.get();
                        cfg.devModeEnabled = true;
                        WayfarerClientConfig.save();
                        ctx.getSource().sendFeedback(Component.literal("§a[Wayfarer Atlas] 已开启开发调试选项（设置页将显示「开发调试」栏，也可输入 /wayfarer dev 直达）。"));
                        return 1;
                    }))
                    .then(ClientCommandManager.literal("off").executes(ctx -> {
                        WayfarerClientConfig cfg = WayfarerClientConfig.get();
                        cfg.devModeEnabled = false;
                        cfg.devDisableFog = false;
                        WayfarerClientConfig.save();
                        MapBackendRegistry.active().applyCacheSettingsNow();
                        ctx.getSource().sendFeedback(Component.literal("§7[Wayfarer Atlas] 已隐藏开发调试选项并恢复正常迷雾。"));
                        return 1;
                    })))
                .then(ClientCommandManager.literal("legend").executes(ctx -> {
                    Minecraft mc = Minecraft.getInstance();
                    mc.setScreen(new LegendLayersScreen(mc.screen));
                    return 1;
                }))
                .then(ClientCommandManager.literal("on").executes(ctx -> {
                    WayfarerClientConfig.get().enabled = true;
                    WayfarerClientConfig.save();
                    ctx.getSource().sendFeedback(Component.literal("[Wayfarer Atlas] Custom exploration radius enabled."));
                    return 1;
                }))
                .then(ClientCommandManager.literal("off").executes(ctx -> {
                    WayfarerClientConfig.get().enabled = false;
                    WayfarerClientConfig.save();
                    ctx.getSource().sendFeedback(Component.literal("[Wayfarer Atlas] Custom exploration radius disabled."));
                    return 1;
                }))
                .then(ClientCommandManager.literal("radius")
                    .then(ClientCommandManager.argument("chunks",
                            IntegerArgumentType.integer(WayfarerClientConfig.MIN_RADIUS_CHUNKS, WayfarerClientConfig.MAX_RADIUS_CHUNKS))
                        .executes(ctx -> {
                            int r = IntegerArgumentType.getInteger(ctx, "chunks");
                            WayfarerClientConfig.get().radiusChunks = r;
                            WayfarerClientConfig.save();
                            ctx.getSource().sendFeedback(Component.literal(
                                "[Wayfarer Atlas] Exploration radius set to " + r + " chunks (" + (r * 16) + " blocks)."
                            ));
                            return 1;
                        })))
                .then(ClientCommandManager.literal("shape")
                    .then(ClientCommandManager.literal("circle").executes(ctx -> {
                        WayfarerClientConfig.get().circular = true;
                        WayfarerClientConfig.save();
                        ctx.getSource().sendFeedback(Component.literal("[Wayfarer Atlas] Exploration shape: circle"));
                        return 1;
                    }))
                    .then(ClientCommandManager.literal("square").executes(ctx -> {
                        WayfarerClientConfig.get().circular = false;
                        WayfarerClientConfig.save();
                        ctx.getSource().sendFeedback(Component.literal("[Wayfarer Atlas] Exploration shape: square"));
                        return 1;
                    })))
                .then(ClientCommandManager.literal("lod")
                    .then(ClientCommandManager.argument("baseLod",
                            IntegerArgumentType.integer(1, 3))
                        .executes(ctx -> {
                            int lod = IntegerArgumentType.getInteger(ctx, "baseLod");
                            WayfarerClientConfig.get().packBaseMapLod = lod;
                            WayfarerClientConfig.save();
                            MapBackendRegistry.active().applyCacheSettingsNow();
                            ctx.getSource().sendFeedback(Component.literal("[Wayfarer Atlas] Base map LOD set to LOD " + lod));
                            return 1;
                        })))
                .then(ClientCommandManager.literal("heatmap")
                    .then(ClientCommandManager.literal("on").executes(ctx -> {
                        WayfarerClientConfig.get().heatmapEnabled = true;
                        WayfarerClientConfig.save();
                        MapLayerConfig.get().syncFromExternalSettings();
                        ctx.getSource().sendFeedback(Component.literal("[Wayfarer Atlas] Dwell heatmap enabled."));
                        return 1;
                    }))
                    .then(ClientCommandManager.literal("off").executes(ctx -> {
                        WayfarerClientConfig.get().heatmapEnabled = false;
                        WayfarerClientConfig.save();
                        MapLayerConfig.get().syncFromExternalSettings();
                        MapBackendRegistry.active().clearHeatmap();
                        ctx.getSource().sendFeedback(Component.literal("[Wayfarer Atlas] Dwell heatmap disabled."));
                        return 1;
                    }))
                    .then(ClientCommandManager.literal("opacity")
                        .then(ClientCommandManager.argument("percent",
                                IntegerArgumentType.integer(WayfarerClientConfig.MIN_HEATMAP_OPACITY, WayfarerClientConfig.MAX_HEATMAP_OPACITY))
                            .executes(ctx -> {
                                int p = IntegerArgumentType.getInteger(ctx, "percent");
                                WayfarerClientConfig.get().heatmapOpacity = p;
                                WayfarerClientConfig.save();
                                MapLayerConfig.get().syncFromExternalSettings();
                                ctx.getSource().sendFeedback(Component.literal("[Wayfarer Atlas] Heatmap opacity set to " + p + "%"));
                                return 1;
                            })))
                    .then(ClientCommandManager.literal("reset").executes(ctx -> {
                        ExploredChunkStore store = ExploredChunkStore.active();
                        if (store != null) {
                            store.resetDwellTimes();
                            MapBackendRegistry.active().clearHeatmap();
                            ctx.getSource().sendFeedback(Component.literal("[Wayfarer Atlas] Cleared dwell timers for current dimension."));
                        }
                        return 1;
                    })))
                .then(ClientCommandManager.literal("pack")
                    .then(ClientCommandManager.literal("reload").executes(ctx -> {
                        Path worldDir = resolveClientWorldRoot(Minecraft.getInstance());
                        RegionRegistry.reload(worldDir);
                        CinematicThemeConfig.reload(worldDir);
                        JsonPinRegistry.reload(worldDir);
                        ExternalIconLoader.reload(worldDir);
                        ctx.getSource().sendFeedback(Component.literal("[Wayfarer Atlas] Reloaded client map-pack regions, pins, icons & cinematic theme."));
                        return 1;
                    })))
                .then(ClientCommandManager.literal("region")
                    .then(ClientCommandManager.literal("list").executes(ctx -> {
                        Minecraft mc = Minecraft.getInstance();
                        if (mc.level == null) return 0;
                        String dim = mc.level.dimension().location().toString();
                        RegionGridIndex idx = RegionRegistry.indexFor(dim);
                        ExploredChunkStore store = ExploredChunkStore.active();
                        if (idx.isEmpty()) {
                            ctx.getSource().sendFeedback(Component.literal("[Wayfarer Atlas] No static regions loaded for " + dim));
                            return 1;
                        }
                        String summary = idx.regions().stream()
                            .map(r -> r.definition().id + "(" + r.definition().name + ":"
                                + (store != null && store.isRegionUnlocked(r.definition().id) ? "unlocked" : "locked") + ")")
                            .collect(Collectors.joining(", "));
                        ctx.getSource().sendFeedback(Component.literal("[Wayfarer Atlas] Regions: " + summary));
                        return 1;
                    }))
                    .then(ClientCommandManager.literal("unlock")
                        .then(ClientCommandManager.argument("regionId", StringArgumentType.word()).executes(ctx -> {
                            Minecraft mc = Minecraft.getInstance();
                            if (mc.level == null) return 0;
                            String dim = mc.level.dimension().location().toString();
                            String id = StringArgumentType.getString(ctx, "regionId");
                            boolean ok = RegionUnlockApi.unlockRegionClient(dim, id, null, true);
                            ctx.getSource().sendFeedback(Component.literal(
                                ok ? "[Wayfarer Atlas] Unlocked region locally: " + id
                                   : "[Wayfarer Atlas] Region not found: " + id
                            ));
                            return ok ? 1 : 0;
                        }))))
                .then(ClientCommandManager.literal("cinematic")
                    .then(ClientCommandManager.literal("cancel").executes(ctx -> {
                        UnlockCinematicController.cancel();
                        ctx.getSource().sendFeedback(Component.literal("[Wayfarer Atlas] Cancelled unlock cinematic."));
                        return 1;
                    }))))
        );
    }

    private static Path resolveClientWorldRoot(Minecraft client) {
        if (client != null && client.isLocalServer() && client.getSingleplayerServer() != null) {
            return client.getSingleplayerServer().getWorldPath(LevelResource.ROOT);
        }
        return null;
    }

    public static boolean toggleNavigationTarget(String id, String label, String dimension, int x, int y, int z) {
        if (navActive && id != null && id.equals(navTargetId)) {
            clearNavigationTarget();
            return false;
        }
        navActive = true;
        navTargetId = id == null ? "" : id;
        navLabel = (label == null || label.isBlank()) ? "Target" : label;
        navDimension = (dimension == null || dimension.isBlank()) ? "minecraft:overworld" : dimension;
        navX = x;
        navY = y;
        navZ = z;
        return true;
    }

    public static void clearNavigationTarget() {
        navActive = false;
        navTargetId = "";
        navLabel = "";
    }

    public static boolean isNavigatingTo(String id) {
        return navActive && id != null && id.equals(navTargetId);
    }

    public static void showToast(String message) {
        if (message == null || message.isBlank()) return;
        toastText = Component.literal(message);
        toastExpireMs = System.currentTimeMillis() + 3000L;
    }

    public static boolean isNavActive() { return navActive; }
    public static String getNavTargetId() { return navTargetId; }
    public static String getNavLabel() { return navLabel; }
    public static String getNavDimension() { return navDimension; }
    public static int getNavX() { return navX; }
    public static int getNavY() { return navY; }
    public static int getNavZ() { return navZ; }

    public static boolean isRadarVisible() { return serverLoreRadarEnabled && radarActive; }
    public static String getRadarLabel() { return radarLabel; }
    public static double getRadarDist() { return radarDist; }
    public static float getRadarDirX() { return radarDirX; }
    public static float getRadarDirY() { return radarDirY; }
    public static float getRadarDirZ() { return radarDirZ; }
    public static boolean hasRadarTargetPos() { return radarHasPos; }
    public static int getRadarTargetX() { return radarTargetX; }
    public static int getRadarTargetY() { return radarTargetY; }
    public static int getRadarTargetZ() { return radarTargetZ; }

    private static void tickNavigationArrival(Minecraft client) {
        if (!navActive || client == null || client.player == null || client.level == null || client.isPaused()) {
            return;
        }
        String curDim = client.level.dimension().location().toString();
        if (navDimension != null && !navDimension.isBlank() && !navDimension.equals(curDim)) {
            return;
        }
        double dx = (navX + 0.5) - client.player.getX();
        double dy = (navY + 0.5) - (client.player.getY() + 1.0);
        double dz = (navZ + 0.5) - client.player.getZ();
        if (dx * dx + dy * dy + dz * dz <= 3.5 * 3.5) {
            String arrived = navLabel;
            clearNavigationTarget();
            showToast("✦ 已抵达目标: " + arrived);
        }
    }

    public static void openCodex(Minecraft client) {
        if (client == null || client.player == null) return;
        if (serverCodexEnabled && ClientPlayNetworking.canSend(WayfarerPackets.C2S_OPEN_CODEX)) {
            ClientPlayNetworking.send(WayfarerPackets.C2S_OPEN_CODEX, PacketByteBufs.empty());
        }
        client.setScreen(new CodexScreen());
    }

    public static boolean isInWorld() {
        return Minecraft.getInstance().level != null;
    }

    public static boolean isServerHasMod() { return serverHasMod; }
    public static boolean isServerCodexEnabled() { return serverCodexEnabled; }
    public static boolean isServerLoreRadarEnabled() { return serverLoreRadarEnabled; }
    public static boolean isServerTradeRerollEnabled() { return serverTradeRerollEnabled; }
    public static boolean canEditServerConfig() { return canEditServerConfig; }
}
