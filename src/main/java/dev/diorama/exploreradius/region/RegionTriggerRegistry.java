package dev.diorama.exploreradius.region;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Dynamic function injection & built-in condition registry for region unlock triggers.
 *
 * <p>Supports:
 * <ul>
 *   <li><b>Inline dynamic code expressions</b> ({@code type: "expr"} / {@code "expression"}):
 *       write arbitrary boolean/math/scoreboard/advancement/spatial code directly in JSON!</li>
 *   <li><b>Built-in structured conditions</b>: {@code score}, {@code advancement}, {@code distance},
 *       {@code in_region}, {@code has_tag}, {@code has_item}, {@code manual_only}.</li>
 *   <li><b>Built-in Drehmal handlers</b>: {@code drehmal:terminus_tower_unlocked},
 *       {@code drehmal:region_discovered}.</li>
 *   <li><b>Dynamic Java SPI injection</b>: {@link #register(String, RegionCondition.Factory)} and
 *       {@link #registerCustomHandler(String, RegionCondition.Factory)}.</li>
 * </ul>
 */
public final class RegionTriggerRegistry {
    private static final Logger LOGGER = LoggerFactory.getLogger("diorama-explore-radius");

    private static final Map<String, RegionCondition.Factory> CONDITION_TYPES = new ConcurrentHashMap<>();
    private static final Map<String, RegionCondition.Factory> CUSTOM_HANDLERS = new ConcurrentHashMap<>();
    private static final Set<String> LOGGED_MISSING = ConcurrentHashMap.newKeySet();

    static {
        // 1. Manual-only placeholder (unlocked exclusively via command or RegionUnlockApi)
        CONDITION_TYPES.put("manual_only", (region, params) -> ctx -> false);

        // 2. Dynamic inline expression engine: {"type": "expr", "expr": "score('akhlo_rohma', 'towers') >= 1"}
        RegionCondition.Factory exprFactory = (region, params) -> {
            String code = "";
            if (params != null) {
                if (params.has("expr")) {
                    code = params.get("expr").getAsString();
                } else if (params.has("expression")) {
                    code = params.get("expression").getAsString();
                } else if (params.has("code")) {
                    code = params.get("code").getAsString();
                }
            }
            TriggerExpressionEngine.CompiledExpr compiled = TriggerExpressionEngine.compile(code);
            return compiled::evalBoolean;
        };
        CONDITION_TYPES.put("expr", exprFactory);
        CONDITION_TYPES.put("expression", exprFactory);

        // 3. Structured built-in conditions
        CONDITION_TYPES.put("score", (region, params) -> {
            String holder = params != null && params.has("holder") ? params.get("holder").getAsString() : "";
            String objective = params != null && params.has("objective") ? params.get("objective").getAsString() : "towers";
            int min = params != null && params.has("min") ? params.get("min").getAsInt() : 1;
            return ctx -> {
                String h = holder.isEmpty() && ctx.player() != null ? ctx.player().getScoreboardName() : holder;
                return TriggerExpressionEngine.readScore(ctx, h, objective) >= min;
            };
        });

        CONDITION_TYPES.put("advancement", (region, params) -> {
            String id = params != null && params.has("id") ? params.get("id").getAsString() : "";
            return ctx -> TriggerExpressionEngine.hasAdvancement(ctx, id);
        });

        CONDITION_TYPES.put("in_region", (region, params) -> {
            String targetId = params != null && params.has("regionId") ? params.get("regionId").getAsString() : region.id;
            return ctx -> {
                if (ctx.player() == null || ctx.level() == null) {
                    return false;
                }
                String dim = ctx.level().dimension().location().toString();
                RegionGridIndex idx = RegionRegistry.indexFor(dim);
                RegionGridIndex.CompiledRegion cr = idx.get(targetId);
                if (cr == null) {
                    return false;
                }
                return idx.containsChunk(cr, ctx.player().blockPosition().getX() >> 4, ctx.player().blockPosition().getZ() >> 4);
            };
        });

        CONDITION_TYPES.put("distance", (region, params) -> {
            double tx = params != null && params.has("x") ? params.get("x").getAsDouble()
                : (region.anchor != null ? region.anchor.getX() + 0.5 : 0.0);
            double tz = params != null && params.has("z") ? params.get("z").getAsDouble()
                : (region.anchor != null ? region.anchor.getZ() + 0.5 : 0.0);
            double radius = params != null && params.has("radius") ? params.get("radius").getAsDouble() : 16.0;
            double rSq = radius * radius;
            return ctx -> {
                if (ctx.player() == null) {
                    return false;
                }
                double dx = ctx.player().getX() - tx;
                double dz = ctx.player().getZ() - tz;
                return (dx * dx + dz * dz) <= rSq;
            };
        });

        CONDITION_TYPES.put("has_tag", (region, params) -> {
            String tag = params != null && params.has("tag") ? params.get("tag").getAsString() : "";
            return ctx -> ctx.player() != null && !tag.isEmpty() && ctx.player().getTags().contains(tag);
        });

        CONDITION_TYPES.put("has_item", (region, params) -> {
            String item = params != null && params.has("item") ? params.get("item").getAsString() : "";
            int count = params != null && params.has("count") ? Math.max(1, params.get("count").getAsInt()) : 1;
            return ctx -> ctx.player() != null && TriggerExpressionEngine.countItem(ctx.player(), item) >= count;
        });

        // 4. Built-in custom dispatcher (late-binding so external mods can register anytime)
        CONDITION_TYPES.put("custom", (region, params) -> {
            String handlerId = params != null && params.has("handler") ? params.get("handler").getAsString() : "";
            return ctx -> {
                RegionCondition.Factory factory = CUSTOM_HANDLERS.get(handlerId);
                if (factory == null) {
                    if (!handlerId.isEmpty() && LOGGED_MISSING.add("custom:" + handlerId)) {
                        LOGGER.debug("[Diorama Explore] Custom trigger handler '{}' is not registered yet", handlerId);
                    }
                    return false;
                }
                RegionCondition cond = factory.create(region, params == null ? new JsonObject() : params);
                return cond != null && cond.evaluate(ctx);
            };
        });

        // 5. Built-in Drehmal: APOTHEOSIS official handlers
        registerCustomHandler("drehmal:terminus_tower_unlocked", (region, params) -> {
            String towerScore = params.has("towerScore") ? params.get("towerScore").getAsString() : region.id;
            String objective = params.has("objective") ? params.get("objective").getAsString() : "towers";
            int min = params.has("min") ? params.get("min").getAsInt() : 1;
            return ctx -> TriggerExpressionEngine.readScore(ctx, towerScore, objective) >= min;
        });

        registerCustomHandler("drehmal:region_discovered", (region, params) -> {
            String targetId = params.has("regionId") ? params.get("regionId").getAsString() : region.id;
            return ctx -> {
                if (ctx.player() == null || ctx.level() == null) {
                    return false;
                }
                String dim = ctx.level().dimension().location().toString();
                RegionGridIndex idx = RegionRegistry.indexFor(dim);
                RegionGridIndex.CompiledRegion cr = idx.get(targetId);
                return cr != null && idx.containsChunk(cr, ctx.player().blockPosition().getX() >> 4, ctx.player().blockPosition().getZ() >> 4);
            };
        });
    }

    private RegionTriggerRegistry() {}

    /** Registers or replaces a condition {@code type}. */
    public static void register(String typeId, RegionCondition.Factory factory) {
        if (typeId == null || typeId.isBlank() || factory == null) {
            return;
        }
        CONDITION_TYPES.put(typeId.trim(), factory);
        RegionTriggerFramework.rebuildEvaluators();
    }

    /** Registers a dynamic handler referenced by {@code type: "custom", handler: "<handlerId>"}. */
    public static void registerCustomHandler(String handlerId, RegionCondition.Factory factory) {
        if (handlerId == null || handlerId.isBlank() || factory == null) {
            return;
        }
        CUSTOM_HANDLERS.put(handlerId.trim(), factory);
    }

    public static boolean hasType(String typeId) {
        return typeId != null && CONDITION_TYPES.containsKey(typeId);
    }

    public static boolean hasCustomHandler(String handlerId) {
        return handlerId != null && CUSTOM_HANDLERS.containsKey(handlerId);
    }

    /** Compiles a declarative {@link RegionDefinition.TriggerSpec} tree into an executable condition. */
    public static RegionCondition compile(RegionDefinition region, RegionDefinition.TriggerSpec spec) {
        if (spec == null) {
            return ctx -> false;
        }
        if (spec.composite()) {
            List<RegionCondition> children = new ArrayList<>(spec.children().size());
            for (RegionDefinition.TriggerSpec child : spec.children()) {
                children.add(compile(region, child));
            }
            if (children.isEmpty()) {
                return ctx -> false;
            }
            return switch (spec.mode()) {
                case ALL -> ctx -> {
                    for (RegionCondition c : children) {
                        if (!c.evaluate(ctx)) {
                            return false;
                        }
                    }
                    return true;
                };
                case ANY -> ctx -> {
                    for (RegionCondition c : children) {
                        if (c.evaluate(ctx)) {
                            return true;
                        }
                    }
                    return false;
                };
                case NOT -> ctx -> !children.get(0).evaluate(ctx);
            };
        }

        String type = spec.type() == null ? "manual_only" : spec.type();
        JsonObject params = spec.params() == null ? new JsonObject() : spec.params().deepCopy();
        if ("custom".equals(type) && spec.handler() != null && !params.has("handler")) {
            params.addProperty("handler", spec.handler());
        }

        RegionCondition.Factory factory = CONDITION_TYPES.get(type);
        if (factory == null) {
            if (LOGGED_MISSING.add("type:" + type)) {
                LOGGER.debug("[Diorama Explore] Trigger condition type '{}' has no registered implementation yet", type);
            }
            return ctx -> {
                RegionCondition.Factory late = CONDITION_TYPES.get(type);
                if (late == null) {
                    return false;
                }
                RegionCondition built = late.create(region, params);
                return built != null && built.evaluate(ctx);
            };
        }
        RegionCondition compiled = factory.create(region, params);
        return compiled != null ? compiled : ctx -> false;
    }
}
