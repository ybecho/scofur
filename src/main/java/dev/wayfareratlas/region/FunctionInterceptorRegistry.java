package dev.wayfareratlas.region;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.wayfareratlas.api.ExploreEvents;
import dev.wayfareratlas.config.WayfarerClientConfig;
import dev.wayfareratlas.config.WayfarerServerConfig;
import dev.wayfareratlas.net.ServerRegionManager;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.ToIntBiFunction;
import java.util.stream.Stream;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandFunction;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.Scoreboard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Generic, 100% data-driven server function interceptor registry.
 *
 * <p>Loads declarative rules from {@code config/wayfarer_atlas/interceptors/*.json} and
 * {@code <world>/wayfarer_atlas/interceptors/*.json}. Allows any RPG adventure map to intercept
 * datapack functions (such as first-time fast-travel tower warps, shrine activations, or boss doors),
 * evaluate dynamic {@link TriggerExpressionEngine} conditions, temporarily force-load target chunk
 * boxes, run replacement datapack functions, and trigger region reveals + cinematics purely via JSON.
 */
public final class FunctionInterceptorRegistry {
    private static final Logger LOGGER = LoggerFactory.getLogger("wayfarer-atlas");

    public record ChunkBox(int minCx, int minCz, int maxCx, int maxCz) {}

    public record InterceptorRule(
        String id,
        String matchNamespace,
        String matchPrefix,
        String matchSuffix,
        boolean hasCapture,
        String conditionExprTemplate,
        boolean cancelOriginal,
        String runInsteadTemplate,
        String fallbackScoreObjective,
        String forceLoadDimension,
        List<ChunkBox> forceLoadBoxes,
        Map<String, String> regionMap,
        Map<String, BlockPos> anchorOverrides,
        boolean fallbackPlayerRegion,
        boolean skipIfRegionUnlocked,
        boolean unlockRegion,
        boolean playCinematic,
        String actionbarTemplate,
        String chatTemplate
    ) {
        public String matchAndCapture(ResourceLocation fnId) {
            if (fnId == null || !this.matchNamespace.equals(fnId.getNamespace())) {
                return null;
            }
            String path = fnId.getPath();
            if (!this.hasCapture) {
                return this.matchPrefix.equals(path) ? "" : null;
            }
            if (!path.startsWith(this.matchPrefix) || !path.endsWith(this.matchSuffix)) {
                return null;
            }
            if (path.length() <= this.matchPrefix.length() + this.matchSuffix.length()) {
                return null;
            }
            return path.substring(this.matchPrefix.length(), path.length() - this.matchSuffix.length());
        }
    }

    private static volatile List<InterceptorRule> rules = List.of();

    private FunctionInterceptorRegistry() {}

    public static Path globalDir() {
        return FabricLoader.getInstance().getConfigDir().resolve("wayfarer_atlas").resolve("interceptors");
    }

    public static List<InterceptorRule> allRules() {
        return rules;
    }

    public static void reload(Path worldSaveDir) {
        List<InterceptorRule> loaded = new ArrayList<>();
        Path gDir = globalDir();
        try {
            Files.createDirectories(gDir);
        } catch (IOException ignored) {
        }
        loadFolder(gDir, loaded);
        if (worldSaveDir != null) {
            Path wDir = worldSaveDir.resolve("wayfarer_atlas").resolve("interceptors");
            if (Files.isDirectory(wDir)) {
                loadFolder(wDir, loaded);
            }
        }
        rules = Collections.unmodifiableList(loaded);
        LOGGER.info("[Wayfarer Atlas] Loaded {} declarative function interceptor rules", loaded.size());
    }

    private static void loadFolder(Path dir, List<InterceptorRule> out) {
        if (!Files.isDirectory(dir)) {
            return;
        }
        try (Stream<Path> s = Files.list(dir)) {
            s.filter(p -> Files.isRegularFile(p) && p.getFileName().toString().endsWith(".json"))
                .sorted()
                .forEach(p -> parseFile(p, out));
        } catch (IOException e) {
            LOGGER.warn("Failed to list interceptor dir {}", dir, e);
        }
    }

    private static void parseFile(Path file, List<InterceptorRule> out) {
        try {
            JsonObject root = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            if (!root.has("interceptors") || !root.get("interceptors").isJsonArray()) {
                return;
            }
            for (JsonElement el : root.getAsJsonArray("interceptors")) {
                if (el.isJsonObject()) {
                    InterceptorRule rule = parseRule(el.getAsJsonObject());
                    if (rule != null) {
                        out.add(rule);
                    }
                }
            }
        } catch (Exception e) {
            LOGGER.error("Failed to parse interceptor file {}", file, e);
        }
    }

    private static InterceptorRule parseRule(JsonObject o) {
        String match = o.has("matchFunction") ? o.get("matchFunction").getAsString().trim() : "";
        int colon = match.indexOf(':');
        if (colon <= 0 || colon >= match.length() - 1) {
            return null;
        }
        String ns = match.substring(0, colon);
        String pathPat = match.substring(colon + 1);
        int keyIdx = pathPat.indexOf("{key}");
        boolean hasCapture = keyIdx >= 0;
        String prefix = hasCapture ? pathPat.substring(0, keyIdx) : pathPat;
        String suffix = hasCapture ? pathPat.substring(keyIdx + 5) : "";

        String id = o.has("id") ? o.get("id").getAsString() : match;
        String condExpr = o.has("conditionExpr") ? o.get("conditionExpr").getAsString() : "";
        boolean cancelOrig = !o.has("cancelOriginal") || o.get("cancelOriginal").getAsBoolean();
        String runInstead = o.has("runInstead") ? o.get("runInstead").getAsString() : "";
        String fallbackObj = o.has("fallbackScoreObjective") ? o.get("fallbackScoreObjective").getAsString() : "";
        String forceDim = o.has("forceLoadDimension") ? o.get("forceLoadDimension").getAsString() : "minecraft:overworld";

        List<ChunkBox> boxes = new ArrayList<>();
        if (o.has("forceLoadChunkBoxes") && o.get("forceLoadChunkBoxes").isJsonArray()) {
            for (JsonElement bEl : o.getAsJsonArray("forceLoadChunkBoxes")) {
                if (bEl.isJsonArray() && bEl.getAsJsonArray().size() >= 4) {
                    JsonArray a = bEl.getAsJsonArray();
                    boxes.add(new ChunkBox(a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsInt(), a.get(3).getAsInt()));
                }
            }
        }

        Map<String, String> regionMap = new HashMap<>();
        if (o.has("regionMap") && o.get("regionMap").isJsonObject()) {
            for (var e : o.getAsJsonObject("regionMap").entrySet()) {
                regionMap.put(e.getKey(), e.getValue().getAsString());
            }
        }

        Map<String, BlockPos> anchorOverrides = new HashMap<>();
        if (o.has("anchorOverrides") && o.get("anchorOverrides").isJsonObject()) {
            for (var e : o.getAsJsonObject("anchorOverrides").entrySet()) {
                if (e.getValue().isJsonArray() && e.getValue().getAsJsonArray().size() >= 3) {
                    JsonArray a = e.getValue().getAsJsonArray();
                    anchorOverrides.put(e.getKey(), new BlockPos(a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsInt()));
                }
            }
        }

        boolean fallbackPlayerReg = !o.has("fallbackPlayerRegion") || o.get("fallbackPlayerRegion").getAsBoolean();
        boolean skipUnlocked = !o.has("skipIfRegionUnlocked") || o.get("skipIfRegionUnlocked").getAsBoolean();
        boolean unlockReg = !o.has("unlockRegion") || o.get("unlockRegion").getAsBoolean();
        boolean playCin = !o.has("playCinematic") || o.get("playCinematic").getAsBoolean();
        String actionbar = o.has("actionbarMessage") ? o.get("actionbarMessage").getAsString() : "";
        String chat = o.has("chatMessage") ? o.get("chatMessage").getAsString() : "";

        return new InterceptorRule(
            id, ns, prefix, suffix, hasCapture, condExpr, cancelOrig, runInstead, fallbackObj,
            forceDim, List.copyOf(boxes), Map.copyOf(regionMap), Map.copyOf(anchorOverrides),
            fallbackPlayerReg, skipUnlocked, unlockReg, playCin, actionbar, chat
        );
    }

    /**
     * Evaluates all loaded interceptor rules against an incoming server function invocation.
     *
     * @return {@code true} if a rule intercepted and cancelled the original function.
     */
    public static boolean tryIntercept(
        MinecraftServer server,
        CommandFunction function,
        CommandSourceStack source,
        Function<ResourceLocation, Optional<CommandFunction>> functionLookup,
        ToIntBiFunction<CommandFunction, CommandSourceStack> functionExecutor
    ) {
        List<InterceptorRule> activeRules = rules;
        if (activeRules.isEmpty() || server == null || function == null || source == null) {
            return false;
        }
        if (!WayfarerServerConfig.get().enableFunctionInterceptors) {
            return false;
        }
        if (server.isSingleplayer() && !WayfarerClientConfig.get().interceptFirstFunctionWarp) {
            return false;
        }
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            return false;
        }

        ResourceLocation fnId = function.getId();
        String dim = player.level().dimension().location().toString();

        for (InterceptorRule rule : activeRules) {
            String capturedKey = rule.matchAndCapture(fnId);
            if (capturedKey == null) {
                continue;
            }

            // 1. Evaluate dynamic conditionExpr with {key} substitution
            if (!rule.conditionExprTemplate().isBlank()) {
                String expr = rule.conditionExprTemplate().replace("{key}", capturedKey);
                RegionCondition.TriggerContext ctx = new RegionCondition.TriggerContext(server, player.level(), player, null, true);
                if (!TriggerExpressionEngine.compile(expr).evalBoolean(ctx)) {
                    continue;
                }
            }

            // 2. Resolve optional target region
            RegionGridIndex index = RegionRegistry.indexFor(dim);
            RegionGridIndex.CompiledRegion region = null;
            if (rule.unlockRegion() && !index.isEmpty()) {
                String mappedId = rule.regionMap().getOrDefault(capturedKey, capturedKey);
                region = index.get(mappedId);
                if (region == null && rule.fallbackPlayerRegion()) {
                    List<RegionGridIndex.CompiledRegion> atPlayer = index.regionsAtChunk(
                        player.blockPosition().getX() >> 4,
                        player.blockPosition().getZ() >> 4
                    );
                    if (!atPlayer.isEmpty()) {
                        region = atPlayer.get(0);
                    }
                }
                if (region == null) {
                    continue;
                }
                ServerRegionManager mgr = ServerRegionManager.get();
                if (rule.skipIfRegionUnlocked() && mgr != null && mgr.isUnlockedFor(player, dim, region.definition().id)) {
                    continue;
                }
            }

            // 3. Execute optional replacement function (with temporary chunk force-load if configured)
            if (!rule.runInsteadTemplate().isBlank()) {
                String targetIdStr = rule.runInsteadTemplate().replace("{key}", capturedKey);
                ResourceLocation targetId = ResourceLocation.tryParse(targetIdStr);
                Optional<CommandFunction> replacement = targetId != null ? functionLookup.apply(targetId) : Optional.empty();
                if (replacement.isPresent()) {
                    executeWithForcedChunks(server, rule.forceLoadDimension(), rule.forceLoadBoxes(), replacement.get(), source, functionExecutor);
                } else if (!rule.fallbackScoreObjective().isBlank() && !capturedKey.isEmpty()) {
                    Scoreboard sb = server.getScoreboard();
                    Objective obj = sb.getObjective(rule.fallbackScoreObjective());
                    if (obj != null) {
                        sb.getOrCreatePlayerScore(capturedKey, obj).setScore(1);
                    }
                }
            }

            // 4. Resolve exact beam anchor & unlock region
            BlockPos anchor = rule.anchorOverrides().get(capturedKey);
            if (anchor == null && region != null) {
                anchor = region.effectiveAnchor();
            }
            if (anchor == null || anchor.distSqr(player.blockPosition()) > 128.0 * 128.0) {
                anchor = player.blockPosition();
            }

            if (rule.unlockRegion() && region != null) {
                RegionUnlockApi.unlockRegionServer(server, player, dim, region.definition().id, anchor, rule.playCinematic());
            }
            ExploreEvents.fireServerInterceptorTriggered(server, player, rule.id(), capturedKey, dim, region, anchor);

            String regionName = region != null ? region.definition().name : capturedKey;
            if (!rule.actionbarTemplate().isBlank()) {
                String msg = rule.actionbarTemplate().replace("{region}", regionName).replace("{key}", capturedKey);
                player.displayClientMessage(Component.literal(msg).withStyle(ChatFormatting.AQUA), true);
            }
            if (!rule.chatTemplate().isBlank()) {
                String msg = rule.chatTemplate().replace("{region}", regionName).replace("{key}", capturedKey);
                player.sendSystemMessage(Component.literal(msg).withStyle(ChatFormatting.GOLD));
            }

            LOGGER.info(
                "[Wayfarer Atlas] Interceptor rule '{}' triggered by {} (key='{}', region='{}')",
                rule.id(), player.getGameProfile().getName(), capturedKey, region != null ? region.definition().id : "none"
            );
            return rule.cancelOriginal();
        }
        return false;
    }

    private static void executeWithForcedChunks(
        MinecraftServer server,
        String dimensionId,
        List<ChunkBox> boxes,
        CommandFunction fn,
        CommandSourceStack source,
        ToIntBiFunction<CommandFunction, CommandSourceStack> executor
    ) {
        ServerLevel targetLevel = null;
        if (boxes != null && !boxes.isEmpty()) {
            ResourceLocation dimLoc = ResourceLocation.tryParse(dimensionId);
            if (dimLoc != null) {
                targetLevel = server.getLevel(ResourceKey.create(Registries.DIMENSION, dimLoc));
            }
            if (targetLevel == null) {
                targetLevel = server.overworld();
            }
        }

        LongArrayList tempForced = new LongArrayList();
        if (targetLevel != null && boxes != null) {
            LongSet alreadyForced = targetLevel.getForcedChunks();
            for (ChunkBox box : boxes) {
                for (int cx = box.minCx(); cx <= box.maxCx(); cx++) {
                    for (int cz = box.minCz(); cz <= box.maxCz(); cz++) {
                        long posLong = ChunkPos.asLong(cx, cz);
                        if (!alreadyForced.contains(posLong)) {
                            targetLevel.setChunkForced(cx, cz, true);
                            tempForced.add(posLong);
                        }
                        targetLevel.getChunk(cx, cz);
                    }
                }
            }
        }
        try {
            executor.applyAsInt(fn, source);
        } finally {
            if (targetLevel != null && !tempForced.isEmpty()) {
                for (int i = 0; i < tempForced.size(); i++) {
                    long posLong = tempForced.getLong(i);
                    targetLevel.setChunkForced(ChunkPos.getX(posLong), ChunkPos.getZ(posLong), false);
                }
            }
        }
    }
}
