package dev.diorama.exploreradius.region;

import dev.diorama.exploreradius.ExploredChunkStore;
import dev.diorama.exploreradius.net.ServerRegionManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.advancements.Advancement;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.Scoreboard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Zero-dependency, sandboxed, AST-compiled dynamic expression engine for region unlock triggers.
 *
 * <p>Allows writing dynamic unlock logic directly inside region JSON files (e.g.
 * {@code "expr": "score('akhlo_rohma', 'towers') >= 1"} or
 * {@code "expr": "hasAdvancement('advancements:discoveries/avsal') && dist2d(559, 1177) <= 32"})
 * with zero recompilation and instant {@code /dioramaexplore region reload} hot-reloading.
 *
 * <p>Supported syntax:
 * <ul>
 *   <li>Literals: numbers ({@code 1}, {@code -32.5}), strings ({@code 'foo'} or {@code "foo"}),
 *       booleans ({@code true}, {@code false})</li>
 *   <li>Logic: {@code ||}, {@code &&}, {@code !}, parentheses {@code (...)}</li>
 *   <li>Comparisons: {@code ==}, {@code !=}, {@code >=}, {@code <=}, {@code >}, {@code <}</li>
 *   <li>Arithmetic: {@code +}, {@code -}, {@code *}, {@code /}, unary {@code -}</li>
 *   <li>Functions: {@code score}, {@code playerScore}, {@code hasAdvancement}, {@code hasTag},
 *       {@code hasItem}, {@code itemCount}, {@code dist2d}, {@code dist3d}, {@code inBox},
 *       {@code inRegion}, {@code regionUnlocked}, {@code biome}, {@code playerX}, {@code playerY},
 *       {@code playerZ}, {@code dayTime}, {@code isRaining}, {@code isThundering},
 *       plus any custom function registered via {@link #registerFunction(String, ExprFunction)}.</li>
 * </ul>
 */
public final class TriggerExpressionEngine {
    private static final Logger LOGGER = LoggerFactory.getLogger("diorama-explore-radius");

    @FunctionalInterface
    public interface ExprFunction {
        Object invoke(RegionCondition.TriggerContext ctx, List<Object> args);
    }

    @FunctionalInterface
    public interface CompiledExpr {
        Object eval(RegionCondition.TriggerContext ctx);

        default boolean evalBoolean(RegionCondition.TriggerContext ctx) {
            return toBool(this.eval(ctx));
        }
    }

    private static final Map<String, ExprFunction> FUNCTIONS = new ConcurrentHashMap<>();

    static {
        // --- Scoreboard ---
        // score('akhlo_rohma', 'towers') -> integer score (0 if missing)
        registerFunction("score", (ctx, args) -> {
            if (args.size() < 2) {
                return 0.0;
            }
            return (double) readScore(ctx, toStr(args.get(0)), toStr(args.get(1)));
        });

        // playerScore('objective') -> current player's score in objective
        registerFunction("playerscore", (ctx, args) -> {
            if (args.isEmpty() || ctx.player() == null) {
                return 0.0;
            }
            return (double) readScore(ctx, ctx.player().getScoreboardName(), toStr(args.get(0)));
        });

        // --- Advancements (authoritative on integrated & dedicated server) ---
        registerFunction("hasadvancement", (ctx, args) -> {
            if (args.isEmpty()) {
                return false;
            }
            return hasAdvancement(ctx, toStr(args.get(0)));
        });

        // --- Entity tags ---
        registerFunction("hastag", (ctx, args) -> {
            if (args.isEmpty() || ctx.player() == null) {
                return false;
            }
            return ctx.player().getTags().contains(toStr(args.get(0)));
        });

        // --- Inventory ---
        registerFunction("hasitem", (ctx, args) -> {
            if (args.isEmpty() || ctx.player() == null) {
                return false;
            }
            int minCount = args.size() >= 2 ? (int) Math.round(toNum(args.get(1))) : 1;
            return countItem(ctx.player(), toStr(args.get(0))) >= Math.max(1, minCount);
        });

        registerFunction("itemcount", (ctx, args) -> {
            if (args.isEmpty() || ctx.player() == null) {
                return 0.0;
            }
            return (double) countItem(ctx.player(), toStr(args.get(0)));
        });

        // --- Spatial / Distance / Region ---
        registerFunction("dist2d", (ctx, args) -> {
            if (args.size() < 2 || ctx.player() == null) {
                return Double.POSITIVE_INFINITY;
            }
            double dx = ctx.player().getX() - toNum(args.get(0));
            double dz = ctx.player().getZ() - toNum(args.get(1));
            return Math.hypot(dx, dz);
        });

        registerFunction("dist3d", (ctx, args) -> {
            if (args.size() < 3 || ctx.player() == null) {
                return Double.POSITIVE_INFINITY;
            }
            double dx = ctx.player().getX() - toNum(args.get(0));
            double dy = ctx.player().getY() - toNum(args.get(1));
            double dz = ctx.player().getZ() - toNum(args.get(2));
            return Math.sqrt(dx * dx + dy * dy + dz * dz);
        });

        registerFunction("inbox", (ctx, args) -> {
            if (args.size() < 6 || ctx.player() == null) {
                return false;
            }
            double x0 = toNum(args.get(0)), y0 = toNum(args.get(1)), z0 = toNum(args.get(2));
            double x1 = toNum(args.get(3)), y1 = toNum(args.get(4)), z1 = toNum(args.get(5));
            double px = ctx.player().getX(), py = ctx.player().getY(), pz = ctx.player().getZ();
            return px >= Math.min(x0, x1) && px <= Math.max(x0, x1)
                && py >= Math.min(y0, y1) && py <= Math.max(y0, y1)
                && pz >= Math.min(z0, z1) && pz <= Math.max(z0, z1);
        });

        registerFunction("inregion", (ctx, args) -> {
            if (ctx.player() == null || ctx.level() == null) {
                return false;
            }
            String dim = ctx.level().dimension().location().toString();
            String regionId = !args.isEmpty() ? toStr(args.get(0)) : (ctx.region() != null ? ctx.region().id : "");
            RegionGridIndex idx = RegionRegistry.indexFor(dim);
            RegionGridIndex.CompiledRegion cr = idx.get(regionId);
            if (cr == null) {
                return false;
            }
            int cx = ctx.player().blockPosition().getX() >> 4;
            int cz = ctx.player().blockPosition().getZ() >> 4;
            return idx.containsChunk(cr, cx, cz);
        });

        registerFunction("regionunlocked", (ctx, args) -> {
            if (args.isEmpty() || ctx.level() == null) {
                return false;
            }
            String regionId = toStr(args.get(0));
            String dim = args.size() >= 2 ? toStr(args.get(1)) : ctx.level().dimension().location().toString();
            if (ctx.serverSide() && ctx.player() instanceof ServerPlayer sp) {
                ServerRegionManager mgr = ServerRegionManager.get();
                return mgr != null && mgr.isUnlockedFor(sp, dim, regionId);
            }
            ExploredChunkStore store = ExploredChunkStore.active();
            return store != null && store.isRegionUnlocked(regionId);
        });

        // --- Player & World getters ---
        registerFunction("playerx", (ctx, args) -> ctx.player() == null ? 0.0 : ctx.player().getX());
        registerFunction("playery", (ctx, args) -> ctx.player() == null ? 0.0 : ctx.player().getY());
        registerFunction("ylevel", (ctx, args) -> ctx.player() == null ? 0.0 : ctx.player().getY());
        registerFunction("playerz", (ctx, args) -> ctx.player() == null ? 0.0 : ctx.player().getZ());
        registerFunction("daytime", (ctx, args) -> ctx.level() == null ? 0.0 : (double) ctx.level().getDayTime());
        registerFunction("israining", (ctx, args) -> ctx.level() != null && ctx.level().isRaining());
        registerFunction("isthundering", (ctx, args) -> ctx.level() != null && ctx.level().isThundering());
        registerFunction("biome", (ctx, args) -> {
            if (ctx.player() == null || ctx.level() == null) {
                return "";
            }
            return ctx.level().getBiome(ctx.player().blockPosition())
                .unwrapKey()
                .map(k -> k.location().toString())
                .orElse("");
        });
        registerFunction("dimension", (ctx, args) ->
            ctx.level() == null ? "" : ctx.level().dimension().location().toString());
    }

    private TriggerExpressionEngine() {}

    /** Registers a custom callable function usable inside any JSON {@code expr} string (case-insensitive). */
    public static void registerFunction(String name, ExprFunction fn) {
        if (name != null && !name.isBlank() && fn != null) {
            FUNCTIONS.put(name.trim().toLowerCase(Locale.ROOT), fn);
        }
    }

    /** Compiles an expression string into a fast reusable AST node. Never throws; logs & returns false on syntax error. */
    public static CompiledExpr compile(String source) {
        if (source == null || source.isBlank()) {
            return ctx -> Boolean.FALSE;
        }
        try {
            List<Token> tokens = tokenize(source);
            Parser parser = new Parser(tokens, source);
            CompiledExpr expr = parser.parseExpression();
            if (!parser.isAtEnd()) {
                throw new IllegalArgumentException("Unexpected trailing token: " + parser.peek().text);
            }
            return expr;
        } catch (Exception e) {
            LOGGER.error("[Diorama Explore] Failed to compile trigger expression '{}': {}", source, e.getMessage());
            return ctx -> Boolean.FALSE;
        }
    }

    /** Reads a vanilla scoreboard value (uses authoritative server scoreboard when available). */
    public static int readScore(RegionCondition.TriggerContext ctx, String holder, String objectiveName) {
        if (holder == null || holder.isEmpty() || objectiveName == null || objectiveName.isEmpty()) {
            return 0;
        }
        Scoreboard sb = ctx.server() != null
            ? ctx.server().getScoreboard()
            : (ctx.level() != null ? ctx.level().getScoreboard() : null);
        if (sb == null) {
            return 0;
        }
        Objective obj = sb.getObjective(objectiveName);
        if (obj == null || !sb.hasPlayerScore(holder, obj)) {
            return 0;
        }
        return sb.getOrCreatePlayerScore(holder, obj).getScore();
    }

    /** Checks whether the player has completed an advancement (1.20.1 Mojang mappings). */
    public static boolean hasAdvancement(RegionCondition.TriggerContext ctx, String advancementId) {
        if (advancementId == null || advancementId.isEmpty()) {
            return false;
        }
        if (ctx.server() != null && ctx.player() instanceof ServerPlayer sp) {
            ResourceLocation loc = ResourceLocation.tryParse(advancementId);
            if (loc == null) {
                return false;
            }
            Advancement adv = ctx.server().getAdvancements().getAdvancement(loc);
            return adv != null && sp.getAdvancements().getOrStartProgress(adv).isDone();
        }
        return false;
    }

    public static int countItem(Player player, String itemId) {
        ResourceLocation loc = ResourceLocation.tryParse(itemId);
        if (loc == null || !BuiltInRegistries.ITEM.containsKey(loc)) {
            return 0;
        }
        Item target = BuiltInRegistries.ITEM.get(loc);
        int total = 0;
        for (ItemStack st : player.getInventory().items) {
            if (!st.isEmpty() && st.is(target)) {
                total += st.getCount();
            }
        }
        for (ItemStack st : player.getInventory().offhand) {
            if (!st.isEmpty() && st.is(target)) {
                total += st.getCount();
            }
        }
        for (ItemStack st : player.getInventory().armor) {
            if (!st.isEmpty() && st.is(target)) {
                total += st.getCount();
            }
        }
        return total;
    }

    public static boolean toBool(Object v) {
        if (v == null) return false;
        if (v instanceof Boolean b) return b;
        if (v instanceof Number n) return n.doubleValue() != 0.0;
        if (v instanceof String s) return !s.isEmpty() && !"false".equalsIgnoreCase(s) && !"0".equals(s);
        return true;
    }

    public static double toNum(Object v) {
        if (v == null) return 0.0;
        if (v instanceof Number n) return n.doubleValue();
        if (v instanceof Boolean b) return b ? 1.0 : 0.0;
        try {
            return Double.parseDouble(v.toString());
        } catch (NumberFormatException e) {
            return 0.0;
        }
    }

    public static String toStr(Object v) {
        return v == null ? "" : v.toString();
    }

    private static boolean equalsVal(Object a, Object b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        if (a instanceof Number && b instanceof Number) {
            return Math.abs(((Number) a).doubleValue() - ((Number) b).doubleValue()) < 1e-9;
        }
        if (a instanceof Boolean || b instanceof Boolean) {
            return toBool(a) == toBool(b);
        }
        return a.toString().equals(b.toString());
    }

    // ==================== Lexer ====================

    private enum TokType {
        IDENT, NUMBER, STRING,
        LPAREN, RPAREN, COMMA,
        OR, AND, NOT,
        EQ, NEQ, GT, GE, LT, LE,
        PLUS, MINUS, STAR, SLASH,
        EOF
    }

    private record Token(TokType type, String text) {}

    private static List<Token> tokenize(String s) {
        List<Token> out = new ArrayList<>();
        int i = 0;
        int n = s.length();
        while (i < n) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
                continue;
            }
            if (c == '\'' || c == '"') {
                char quote = c;
                StringBuilder sb = new StringBuilder();
                i++;
                while (i < n && s.charAt(i) != quote) {
                    if (s.charAt(i) == '\\' && i + 1 < n) {
                        i++;
                    }
                    sb.append(s.charAt(i++));
                }
                if (i >= n) {
                    throw new IllegalArgumentException("Unterminated string literal");
                }
                i++; // consume closing quote
                out.add(new Token(TokType.STRING, sb.toString()));
                continue;
            }
            if (Character.isDigit(c)) {
                int start = i;
                while (i < n && (Character.isDigit(s.charAt(i)) || s.charAt(i) == '.')) {
                    i++;
                }
                out.add(new Token(TokType.NUMBER, s.substring(start, i)));
                continue;
            }
            if (Character.isLetter(c) || c == '_') {
                int start = i;
                while (i < n && (Character.isLetterOrDigit(s.charAt(i)) || s.charAt(i) == '_')) {
                    i++;
                }
                out.add(new Token(TokType.IDENT, s.substring(start, i)));
                continue;
            }
            String two = i + 1 < n ? s.substring(i, i + 2) : "";
            switch (two) {
                case "||" -> { out.add(new Token(TokType.OR, "||")); i += 2; continue; }
                case "&&" -> { out.add(new Token(TokType.AND, "&&")); i += 2; continue; }
                case "==" -> { out.add(new Token(TokType.EQ, "==")); i += 2; continue; }
                case "!=" -> { out.add(new Token(TokType.NEQ, "!=")); i += 2; continue; }
                case ">=" -> { out.add(new Token(TokType.GE, ">=")); i += 2; continue; }
                case "<=" -> { out.add(new Token(TokType.LE, "<=")); i += 2; continue; }
            }
            switch (c) {
                case '(' -> out.add(new Token(TokType.LPAREN, "("));
                case ')' -> out.add(new Token(TokType.RPAREN, ")"));
                case ',' -> out.add(new Token(TokType.COMMA, ","));
                case '!' -> out.add(new Token(TokType.NOT, "!"));
                case '>' -> out.add(new Token(TokType.GT, ">"));
                case '<' -> out.add(new Token(TokType.LT, "<"));
                case '+' -> out.add(new Token(TokType.PLUS, "+"));
                case '-' -> out.add(new Token(TokType.MINUS, "-"));
                case '*' -> out.add(new Token(TokType.STAR, "*"));
                case '/' -> out.add(new Token(TokType.SLASH, "/"));
                default -> throw new IllegalArgumentException("Unexpected character '" + c + "' at index " + i);
            }
            i++;
        }
        out.add(new Token(TokType.EOF, ""));
        return out;
    }

    // ==================== Recursive Descent Parser ====================

    private static final class Parser {
        private final List<Token> tokens;
        private final String raw;
        private int pos;

        Parser(List<Token> tokens, String raw) {
            this.tokens = tokens;
            this.raw = raw;
        }

        Token peek() {
            return this.tokens.get(this.pos);
        }

        boolean isAtEnd() {
            return this.peek().type == TokType.EOF;
        }

        Token advance() {
            return this.tokens.get(this.pos++);
        }

        boolean match(TokType type) {
            if (this.peek().type == type) {
                this.pos++;
                return true;
            }
            return false;
        }

        void expect(TokType type, String msg) {
            if (!this.match(type)) {
                throw new IllegalArgumentException(msg + " (got '" + this.peek().text + "' in '" + this.raw + "')");
            }
        }

        CompiledExpr parseExpression() {
            return this.parseOr();
        }

        private CompiledExpr parseOr() {
            CompiledExpr left = this.parseAnd();
            while (this.match(TokType.OR)) {
                CompiledExpr a = left;
                CompiledExpr b = this.parseAnd();
                left = ctx -> toBool(a.eval(ctx)) || toBool(b.eval(ctx));
            }
            return left;
        }

        private CompiledExpr parseAnd() {
            CompiledExpr left = this.parseEquality();
            while (this.match(TokType.AND)) {
                CompiledExpr a = left;
                CompiledExpr b = this.parseEquality();
                left = ctx -> toBool(a.eval(ctx)) && toBool(b.eval(ctx));
            }
            return left;
        }

        private CompiledExpr parseEquality() {
            CompiledExpr left = this.parseComparison();
            while (true) {
                if (this.match(TokType.EQ)) {
                    CompiledExpr a = left;
                    CompiledExpr b = this.parseComparison();
                    left = ctx -> equalsVal(a.eval(ctx), b.eval(ctx));
                } else if (this.match(TokType.NEQ)) {
                    CompiledExpr a = left;
                    CompiledExpr b = this.parseComparison();
                    left = ctx -> !equalsVal(a.eval(ctx), b.eval(ctx));
                } else {
                    break;
                }
            }
            return left;
        }

        private CompiledExpr parseComparison() {
            CompiledExpr left = this.parseTerm();
            while (true) {
                if (this.match(TokType.GE)) {
                    CompiledExpr a = left;
                    CompiledExpr b = this.parseTerm();
                    left = ctx -> toNum(a.eval(ctx)) >= toNum(b.eval(ctx));
                } else if (this.match(TokType.LE)) {
                    CompiledExpr a = left;
                    CompiledExpr b = this.parseTerm();
                    left = ctx -> toNum(a.eval(ctx)) <= toNum(b.eval(ctx));
                } else if (this.match(TokType.GT)) {
                    CompiledExpr a = left;
                    CompiledExpr b = this.parseTerm();
                    left = ctx -> toNum(a.eval(ctx)) > toNum(b.eval(ctx));
                } else if (this.match(TokType.LT)) {
                    CompiledExpr a = left;
                    CompiledExpr b = this.parseTerm();
                    left = ctx -> toNum(a.eval(ctx)) < toNum(b.eval(ctx));
                } else {
                    break;
                }
            }
            return left;
        }

        private CompiledExpr parseTerm() {
            CompiledExpr left = this.parseFactor();
            while (true) {
                if (this.match(TokType.PLUS)) {
                    CompiledExpr a = left;
                    CompiledExpr b = this.parseFactor();
                    left = ctx -> toNum(a.eval(ctx)) + toNum(b.eval(ctx));
                } else if (this.match(TokType.MINUS)) {
                    CompiledExpr a = left;
                    CompiledExpr b = this.parseFactor();
                    left = ctx -> toNum(a.eval(ctx)) - toNum(b.eval(ctx));
                } else {
                    break;
                }
            }
            return left;
        }

        private CompiledExpr parseFactor() {
            CompiledExpr left = this.parseUnary();
            while (true) {
                if (this.match(TokType.STAR)) {
                    CompiledExpr a = left;
                    CompiledExpr b = this.parseUnary();
                    left = ctx -> toNum(a.eval(ctx)) * toNum(b.eval(ctx));
                } else if (this.match(TokType.SLASH)) {
                    CompiledExpr a = left;
                    CompiledExpr b = this.parseUnary();
                    left = ctx -> {
                        double d = toNum(b.eval(ctx));
                        return Math.abs(d) < 1e-12 ? 0.0 : toNum(a.eval(ctx)) / d;
                    };
                } else {
                    break;
                }
            }
            return left;
        }

        private CompiledExpr parseUnary() {
            if (this.match(TokType.NOT)) {
                CompiledExpr inner = this.parseUnary();
                return ctx -> !toBool(inner.eval(ctx));
            }
            if (this.match(TokType.MINUS)) {
                CompiledExpr inner = this.parseUnary();
                return ctx -> -toNum(inner.eval(ctx));
            }
            return this.parsePrimary();
        }

        private CompiledExpr parsePrimary() {
            Token t = this.peek();
            if (this.match(TokType.NUMBER)) {
                double val = Double.parseDouble(t.text);
                return ctx -> val;
            }
            if (this.match(TokType.STRING)) {
                String val = t.text;
                return ctx -> val;
            }
            if (this.match(TokType.LPAREN)) {
                CompiledExpr inner = this.parseExpression();
                this.expect(TokType.RPAREN, "Expected ')'");
                return inner;
            }
            if (this.match(TokType.IDENT)) {
                String name = t.text;
                String lower = name.toLowerCase(Locale.ROOT);
                if ("true".equals(lower)) {
                    return ctx -> Boolean.TRUE;
                }
                if ("false".equals(lower)) {
                    return ctx -> Boolean.FALSE;
                }
                if (this.match(TokType.LPAREN)) {
                    List<CompiledExpr> argExprs = new ArrayList<>();
                    if (this.peek().type != TokType.RPAREN) {
                        do {
                            argExprs.add(this.parseExpression());
                        } while (this.match(TokType.COMMA));
                    }
                    this.expect(TokType.RPAREN, "Expected ')' after arguments of " + name);
                    return ctx -> {
                        ExprFunction fn = FUNCTIONS.get(lower);
                        if (fn == null) {
                            return Boolean.FALSE;
                        }
                        List<Object> evaled = new ArrayList<>(argExprs.size());
                        for (CompiledExpr ae : argExprs) {
                            evaled.add(ae.eval(ctx));
                        }
                        return fn.invoke(ctx, evaled);
                    };
                }
                // Bare identifier resolves as 0-arg function if registered (e.g. playerX, isRaining)
                return ctx -> {
                    ExprFunction fn = FUNCTIONS.get(lower);
                    return fn == null ? Boolean.FALSE : fn.invoke(ctx, List.of());
                };
            }
            throw new IllegalArgumentException("Unexpected token '" + t.text + "' in '" + this.raw + "'");
        }
    }
}
