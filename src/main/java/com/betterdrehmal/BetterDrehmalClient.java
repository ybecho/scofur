package com.betterdrehmal;

import com.betterdrehmal.client.ClientCodexCache;
import com.betterdrehmal.client.gui.CodexScreen;
import com.betterdrehmal.client.gui.VillagerRerollPanel;
import com.betterdrehmal.config.ClientConfig;
import com.betterdrehmal.data.CatalogLoader;
import com.betterdrehmal.data.PlayerCodexData;
import com.betterdrehmal.network.ModPackets;
import com.google.gson.Gson;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.GameMenuScreen;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.item.ModelPredicateProviderRegistry;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.particle.DustParticleEffect;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import net.minecraft.util.TypedActionResult;
import net.minecraft.util.math.BlockPos;
import org.joml.Vector3f;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

public class BetterDrehmalClient implements ClientModInitializer {
    private static final Gson GSON = new Gson();
    private static KeyBinding openCodexKey;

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
    private static int radarParticleTick = 0;
    private static final DustParticleEffect RADAR_CYAN_DUST = new DustParticleEffect(new Vector3f(0.42f, 0.89f, 1.0f), 0.72f);
    private static final DustParticleEffect RADAR_GOLD_DUST = new DustParticleEffect(new Vector3f(0.96f, 0.82f, 0.44f), 0.86f);
    private static final DustParticleEffect NAV_GOLD_DUST   = new DustParticleEffect(new Vector3f(1.0f, 0.84f, 0.36f), 0.80f);
    private static final DustParticleEffect NAV_CYAN_DUST   = new DustParticleEffect(new Vector3f(0.45f, 0.95f, 1.0f), 0.90f);

    // Client-side manual right-click particle navigation waypoint
    private static boolean navActive = false;
    private static String navTargetId = "";
    private static String navLabel = "";
    private static String navDimension = "minecraft:overworld";
    private static int navX = 0, navY = 0, navZ = 0;

    private static Text toastText = null;
    private static long toastExpireMs = 0L;

    @Override
    public void onInitializeClient() {
        ClientConfig.load();

        openCodexKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.better_drehmal.open_codex",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_K,
                "key.categories.better_drehmal"
        ));

        registerS2CHandlers();
        registerClientEvents();
        registerModelPredicates();
        registerHud();
        registerScreens();
    }

    private void registerModelPredicates() {
        ModelPredicateProviderRegistry.register(
                Items.BOOK,
                new Identifier(BetterDrehmalMod.MOD_ID, "codex_pad"),
                (stack, world, entity, seed) -> isCodexTriggerBook(stack) ? 1.0f : 0.0f
        );
    }

    public static boolean isCodexTriggerBook(ItemStack stack) {
        if (stack == null || !stack.isOf(Items.BOOK) || !stack.hasCustomName()) return false;
        String raw = Formatting.strip(stack.getName().getString());
        if (raw == null) return false;
        String name = raw.trim();
        if (name.equalsIgnoreCase("德雷马尔行者石板") || name.equalsIgnoreCase("Drehmal Traveler's Pad")) {
            return true;
        }
        for (String trigger : ClientConfig.get().codexBookNames) {
            if (trigger != null && name.equalsIgnoreCase(trigger.trim())) {
                return true;
            }
        }
        return false;
    }

    private void registerS2CHandlers() {
        ClientPlayNetworking.registerGlobalReceiver(ModPackets.S2C_HANDSHAKE, (client, handler, buf, sender) -> {
            int proto = buf.readInt();
            boolean codexOn = buf.readBoolean();
            boolean radarOn = buf.readBoolean();
            String radarMode = buf.readString(32);
            boolean canEdit = buf.readBoolean();
            boolean rerollOn = buf.readBoolean();
            client.execute(() -> {
                serverHasMod = (proto == ModPackets.PROTOCOL_VERSION);
                serverCodexEnabled = serverHasMod && codexOn;
                serverLoreRadarEnabled = serverHasMod && radarOn;
                serverTradeRerollEnabled = serverHasMod && rerollOn;
                serverLoreRadarMode = radarMode;
                canEditServerConfig = serverHasMod && canEdit;
                if (!serverLoreRadarEnabled) radarActive = false;
            });
        });

        ClientPlayNetworking.registerGlobalReceiver(ModPackets.S2C_SYNC_CATALOGS, (client, handler, buf, sender) -> {
            byte[] compressed = buf.readByteArray(1048576);
            CatalogLoader.ClientCatalogPayload decoded = CatalogLoader.decodeServerCatalogPayload(compressed);
            client.execute(() -> ClientCodexCache.replaceCatalog(decoded));
        });

        ClientPlayNetworking.registerGlobalReceiver(ModPackets.S2C_SYNC_SUMMARY, (client, handler, buf, sender) -> {
            String json = buf.readString(262144);
            client.execute(() -> {
                ClientCodexCache.ensureLoaded(client);
                PlayerCodexData.ClientSummaryPayload summary = GSON.fromJson(json, PlayerCodexData.ClientSummaryPayload.class);
                ClientCodexCache.replaceSummary(summary);
            });
        });

        ClientPlayNetworking.registerGlobalReceiver(ModPackets.S2C_ENTRY_BODY, (client, handler, buf, sender) -> {
            String entryId = buf.readString(128);
            String catalogHash = buf.readString(64);
            int count = buf.readInt();
            List<String> pages = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                pages.add(buf.readString(32767));
            }
            client.execute(() -> {
                ClientCodexCache.ensureLoaded(client);
                ClientCodexCache.putBody(entryId, catalogHash, pages);
            });
        });

        ClientPlayNetworking.registerGlobalReceiver(ModPackets.S2C_RADAR_PULSE, (client, handler, buf, sender) -> {
            boolean found = buf.readBoolean();
            double dist = buf.readDouble();
            int dy = buf.readInt();
            String label = buf.readString(64);
            float dx = buf.readableBytes() >= 12 ? buf.readFloat() : 0f;
            float dyDir = buf.readableBytes() >= 8 ? buf.readFloat() : 0f;
            float dz = buf.readableBytes() >= 4 ? buf.readFloat() : 0f;
            client.execute(() -> {
                radarActive = found;
                radarDist = dist;
                radarDy = dy;
                radarLabel = label;
                radarDirX = dx;
                radarDirY = dyDir;
                radarDirZ = dz;
            });
        });

        ClientPlayNetworking.registerGlobalReceiver(ModPackets.S2C_TOAST, (client, handler, buf, sender) -> {
            String key = buf.readString(128);
            String arg = buf.readString(128);
            client.execute(() -> {
                toastText = arg.isEmpty() ? Text.translatable(key) : Text.translatable(key, arg);
                toastExpireMs = System.currentTimeMillis() + 3600L;
            });
        });

        ClientPlayNetworking.registerGlobalReceiver(ModPackets.S2C_REROLL_RESULT, (client, handler, buf, sender) -> {
            boolean success = buf.readBoolean();
            boolean matched = buf.readBoolean();
            int attempts = buf.readInt();
            String msg = buf.readString(128);
            client.execute(() -> VillagerRerollPanel.onServerResult(success, matched, attempts, msg));
        });
    }

    private void registerClientEvents() {
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            client.execute(() -> ClientCodexCache.loadLocalCache(client));
        });

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            serverHasMod = false;
            serverCodexEnabled = false;
            serverLoreRadarEnabled = false;
            serverTradeRerollEnabled = false;
            canEditServerConfig = false;
            radarActive = false;
            navActive = false;
            navTargetId = "";
            toastText = null;
            ClientCodexCache.clear();
        });

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (openCodexKey.wasPressed()) {
                openCodex(client);
            }
            spawnRadarGuidingParticles(client);
        });

        UseItemCallback.EVENT.register((player, world, hand) -> {
            if (world.isClient && serverCodexEnabled) {
                ItemStack stack = player.getStackInHand(hand);
                if (stack.isOf(BetterDrehmalMod.TRAVELER_CODEX_ITEM) || isCodexTriggerBook(stack)) {
                    openCodex(MinecraftClient.getInstance());
                    return TypedActionResult.success(stack);
                }
            }
            return TypedActionResult.pass(player.getStackInHand(hand));
        });
    }

    private void registerHud() {
        HudRenderCallback.EVENT.register((ctx, tickDelta) -> {
            MinecraftClient client = MinecraftClient.getInstance();
            if (client.player == null || client.options.hudHidden) return;

            int screenW = client.getWindow().getScaledWidth();
            int hudY = 8;

            if (navActive && client.world != null) {
                String curDim = client.world.getRegistryKey().getValue().toString();
                Text navText;
                if (navDimension != null && !navDimension.isBlank() && !navDimension.equals(curDim)) {
                    navText = Text.literal("✦ 导航: " + navLabel + " (目标在其他维度)");
                } else {
                    double dx = (navX + 0.5) - client.player.getX();
                    double dy = (navY + 0.5) - client.player.getY();
                    double dz = (navZ + 0.5) - client.player.getZ();
                    int dist = (int) Math.round(Math.sqrt(dx * dx + dy * dy + dz * dz));
                    String dirStr = dy > 3 ? "上方" : (dy < -3 ? "下方" : "同层");
                    navText = Text.literal("✦ 导航: " + navLabel + " (约" + dist + "m, " + dirStr + ")");
                }
                int w = client.textRenderer.getWidth(navText) + 12;
                int x = screenW - w - 8;
                ctx.fill(x, hudY, x + w, hudY + 18, 0xCC161C28);
                ctx.drawBorder(x, hudY, w, 18, 0xFFF2CF78);
                ctx.drawTextWithShadow(client.textRenderer, navText, x + 6, hudY + 5, 0xFFFCE8A6);
                hudY += 22;
            }

            if (serverLoreRadarEnabled && radarActive) {
                Text text;
                String distStr = String.valueOf((int) Math.round(radarDist));
                if ("VERTICAL".equalsIgnoreCase(serverLoreRadarMode)) {
                    Text dir = radarDy > 3 ? Text.translatable("hud.better_drehmal.radar_above")
                            : (radarDy < -3 ? Text.translatable("hud.better_drehmal.radar_below")
                            : Text.translatable("hud.better_drehmal.radar_level"));
                    text = Text.translatable("hud.better_drehmal.radar_vertical", radarLabel, distStr, dir);
                } else {
                    text = Text.translatable("hud.better_drehmal.radar_simple", radarLabel, distStr);
                }
                int w = client.textRenderer.getWidth(text) + 12;
                int x = screenW - w - 8;
                ctx.fill(x, hudY, x + w, hudY + 18, 0xCC121924);
                ctx.drawBorder(x, hudY, w, 18, 0xFFC8A050);
                ctx.drawTextWithShadow(client.textRenderer, text, x + 6, hudY + 5, 0xFF8CF0FF);
            }

            if (toastText != null && System.currentTimeMillis() < toastExpireMs) {
                int w = client.textRenderer.getWidth(toastText) + 16;
                int x = (screenW - w) / 2;
                int y = 26;
                ctx.fill(x, y, x + w, y + 18, 0xDD131B26);
                ctx.drawBorder(x, y, w, 18, 0xFFD9B25A);
                ctx.drawTextWithShadow(client.textRenderer, toastText, x + 8, y + 5, 0xFFFFF0C2);
            }
        });
    }

    private void registerScreens() {
        ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) -> {
            if (serverCodexEnabled && screen instanceof InventoryScreen && ClientConfig.get().showInventoryButton) {
                Screens.getButtons(screen).add(ButtonWidget.builder(
                        Text.translatable("screen.better_drehmal.title"),
                        b -> openCodex(client)
                ).dimensions(6, scaledHeight - 24, 92, 18).build());
            }
            if (serverCodexEnabled && screen instanceof GameMenuScreen && ClientConfig.get().showPauseMenuButton) {
                Screens.getButtons(screen).add(ButtonWidget.builder(
                        Text.translatable("screen.better_drehmal.title"),
                        b -> openCodex(client)
                ).dimensions(6, scaledHeight - 24, 92, 18).build());
            }
        });
    }

    public static boolean toggleNavigationTarget(String id, String label, String dimension, int x, int y, int z) {
        if (navActive && id != null && id.equals(navTargetId)) {
            clearNavigationTarget();
            return false;
        }
        navActive = true;
        navTargetId = id == null ? "" : id;
        navLabel = (label == null || label.isBlank()) ? "目标点" : label;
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

    private static void spawnRadarGuidingParticles(MinecraftClient client) {
        if (client == null || client.player == null || client.world == null || client.isPaused()) {
            return;
        }
        radarParticleTick++;
        if (radarParticleTick % 4 != 0) {
            return;
        }

        // 1. Priority: manual right-click particle navigation waypoint (terrain-hugging)
        if (navActive) {
            String curDim = client.world.getRegistryKey().getValue().toString();
            if (navDimension == null || navDimension.isBlank() || navDimension.equals(curDim)) {
                double ox = client.player.getX();
                double oy = client.player.getY();
                double oz = client.player.getZ();
                double dx = (navX + 0.5) - ox;
                double dy = (navY + 0.5) - (oy + 0.8);
                double dz = (navZ + 0.5) - oz;
                double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
                if (dist <= 3.0) {
                    String arrived = navLabel;
                    clearNavigationTarget();
                    client.player.sendMessage(Text.literal("§b✦ 已抵达导航目标: §f" + arrived), true);
                } else {
                    spawnTerrainParticleTrail(client.world, ox, oy, oz, dx / dist, dy / dist, dz / dist,
                            dist, 9.5, 10, NAV_GOLD_DUST, NAV_CYAN_DUST);
                }
            }
        }

        // 2. Proximity lore radar guiding particles (terrain-hugging)
        if (serverLoreRadarEnabled && radarActive) {
            float lenSq = radarDirX * radarDirX + radarDirY * radarDirY + radarDirZ * radarDirZ;
            if (lenSq >= 1e-4f && radarDist >= 1.5) {
                spawnTerrainParticleTrail(client.world,
                        client.player.getX(), client.player.getY(), client.player.getZ(),
                        radarDirX, radarDirY, radarDirZ,
                        radarDist, 6.5, 8, RADAR_CYAN_DUST, RADAR_GOLD_DUST);
            }
        }
    }

    /**
     * Spawns a smooth terrain-hugging particle path from the player toward the target direction.
     * Uses only a handful of local ClientWorld block lookups (O(steps), zero allocations, zero server load).
     */
    private static void spawnTerrainParticleTrail(ClientWorld world, double ox, double oy, double oz,
                                                  double dirX, double dirY, double dirZ,
                                                  double totalDist, double maxLen, int steps,
                                                  DustParticleEffect bodyDust, DustParticleEffect headDust) {
        double maxTrail = Math.min(maxLen, Math.max(1.8, totalDist - 0.5));
        double horizLen = Math.hypot(dirX, dirZ);
        int phase = (radarParticleTick / 4) % steps;

        // If target is almost directly above/below, show a clean vertical column
        if (horizLen < 0.15) {
            for (int i = 0; i < steps; i++) {
                double frac = (i + 1) / (double) steps;
                double d = 1.0 + frac * (maxTrail - 1.0);
                double px = ox + dirX * d;
                double py = oy + 1.0 + dirY * d;
                double pz = oz + dirZ * d;
                boolean isHead = (i == phase);
                world.addParticle(isHead ? headDust : bodyDust, px, py, pz, 0.0, dirY * 0.03, 0.0);
                if (isHead) {
                    world.addParticle(ParticleTypes.END_ROD, px, py, pz, 0.0, dirY * 0.04, 0.0);
                }
            }
            return;
        }

        double hx = dirX / horizLen;
        double hz = dirZ / horizLen;
        double trackY = oy + 0.55;
        BlockPos.Mutable probe = new BlockPos.Mutable();
        BlockPos.Mutable above = new BlockPos.Mutable();

        for (int i = 0; i < steps; i++) {
            double frac = (i + 1) / (double) steps;
            double d = 1.2 + frac * (maxTrail - 1.2);
            double px = ox + hx * d;
            double pz = oz + hz * d;
            int bx = (int) Math.floor(px);
            int bz = (int) Math.floor(pz);

            // Probe local vertical window around current trail height to hug terrain / stairs / slopes / water
            int baseY = (int) Math.floor(trackY);
            int bestSurfaceY = Integer.MIN_VALUE;
            int bestDelta = Integer.MAX_VALUE;
            for (int y = baseY + 3; y >= baseY - 4; y--) {
                probe.set(bx, y, bz);
                BlockState st = world.getBlockState(probe);
                boolean solidOrLiquid = !st.getCollisionShape(world, probe).isEmpty() || !st.getFluidState().isEmpty();
                if (!solidOrLiquid) continue;
                above.set(bx, y + 1, bz);
                if (!world.getBlockState(above).getCollisionShape(world, above).isEmpty()) continue;

                int delta = Math.abs((y + 1) - baseY);
                if (delta < bestDelta) {
                    bestDelta = delta;
                    bestSurfaceY = y;
                }
            }

            if (bestSurfaceY != Integer.MIN_VALUE) {
                double desiredY = bestSurfaceY + 1.42;
                trackY = trackY * 0.35 + desiredY * 0.65;
            } else {
                // Over a ravine / flying / mid-air: smoothly follow 3D slope toward target
                double linearY = oy + 0.85 + dirY * d;
                trackY = trackY * 0.4 + linearY * 0.6;
            }

            boolean isHead = (i == phase);
            world.addParticle(
                    isHead ? headDust : bodyDust,
                    px, trackY, pz,
                    hx * 0.025, 0.01, hz * 0.025
            );
            if (isHead) {
                world.addParticle(
                        ParticleTypes.END_ROD,
                        px, trackY + 0.08, pz,
                        hx * 0.035, 0.015, hz * 0.035
                );
            }
        }
    }

    public static void openCodex(MinecraftClient client) {
        if (client == null || client.player == null) return;
        if (serverCodexEnabled) {
            ClientPlayNetworking.send(ModPackets.C2S_OPEN_CODEX, PacketByteBufs.empty());
        }
        client.setScreen(new CodexScreen());
    }

    public static boolean isInWorld() {
        return MinecraftClient.getInstance().world != null;
    }

    public static boolean isServerHasMod() { return serverHasMod; }
    public static boolean isServerCodexEnabled() { return serverCodexEnabled; }
    public static boolean isServerLoreRadarEnabled() { return serverLoreRadarEnabled; }
    public static boolean isServerTradeRerollEnabled() { return serverTradeRerollEnabled; }
    public static boolean canEditServerConfig() { return canEditServerConfig; }
}
