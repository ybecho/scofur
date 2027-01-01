package dev.wayfareratlas.region;

import com.google.gson.JsonObject;
import java.util.Collections;
import java.util.List;
import net.minecraft.core.BlockPos;

/**
 * Immutable static definition of a revealable map region (analogous to a Genshin Statue of the Seven zone).
 * Supports disconnected shapes, arbitrary polygonal/circular/rectangular holes, overlapping borders across
 * regions, optional PNG color-mask membership, map icon metadata, and a declarative trigger tree.
 */
public final class RegionDefinition {
    public enum Op {
        INCLUDE,
        EXCLUDE
    }

    public enum ShapeType {
        POLYGON,
        RECT,
        CIRCLE,
        CHUNKS
    }

    public enum IconType {
        STATUE,
        TOWER,
        OBELISK,
        STAR;

        public static IconType parse(String raw) {
            if (raw == null) {
                return STATUE;
            }
            return switch (raw.trim().toLowerCase()) {
                case "tower" -> TOWER;
                case "obelisk" -> OBELISK;
                case "star" -> STAR;
                default -> STATUE;
            };
        }
    }

    public enum LogicMode {
        ALL,
        ANY,
        NOT;

        public static LogicMode parse(String raw) {
            if (raw == null) {
                return ALL;
            }
            return switch (raw.trim().toLowerCase()) {
                case "any" -> ANY;
                case "not" -> NOT;
                default -> ALL;
            };
        }
    }

    /** One geometric primitive contributing to (INCLUDE) or carved out of (EXCLUDE) a region. */
    public record ShapeSpec(
        Op op,
        ShapeType type,
        double[][] outer,
        List<double[][]> holes,
        double minX,
        double minZ,
        double maxX,
        double maxZ,
        double centerX,
        double centerZ,
        double radius,
        List<int[]> chunks
    ) {
        public boolean containsBlockPoint(double bx, double bz) {
            return switch (this.type) {
                case RECT -> bx >= this.minX && bx <= this.maxX && bz >= this.minZ && bz <= this.maxZ;
                case CIRCLE -> {
                    double dx = bx - this.centerX;
                    double dz = bz - this.centerZ;
                    yield (dx * dx + dz * dz) <= (this.radius * this.radius);
                }
                case POLYGON -> {
                    if (this.outer == null || this.outer.length < 3 || !pointInPolygon(bx, bz, this.outer)) {
                        yield false;
                    }
                    if (this.holes != null) {
                        for (double[][] hole : this.holes) {
                            if (hole != null && hole.length >= 3 && pointInPolygon(bx, bz, hole)) {
                                yield false;
                            }
                        }
                    }
                    yield true;
                }
                case CHUNKS -> {
                    int cx = ((int) Math.floor(bx)) >> 4;
                    int cz = ((int) Math.floor(bz)) >> 4;
                    if (this.chunks != null) {
                        for (int[] c : this.chunks) {
                            if (c.length >= 2 && c[0] == cx && c[1] == cz) {
                                yield true;
                            }
                        }
                    }
                    yield false;
                }
            };
        }

        /** Even-odd ray casting point-in-polygon test in block XZ plane. */
        public static boolean pointInPolygon(double x, double z, double[][] ring) {
            boolean inside = false;
            int n = ring.length;
            for (int i = 0, j = n - 1; i < n; j = i++) {
                double xi = ring[i][0], zi = ring[i][1];
                double xj = ring[j][0], zj = ring[j][1];
                boolean intersect = ((zi > z) != (zj > z))
                    && (x < (xj - xi) * (z - zi) / ((zj - zi) == 0.0 ? 1e-12 : (zj - zi)) + xi);
                if (intersect) {
                    inside = !inside;
                }
            }
            return inside;
        }

        /**
         * Exact signed distance in blocks from {@code (bx, bz)} to this shape's boundary:
         * positive inside, negative outside, zero on the edge.
         */
        public double signedDistanceToEdge(double bx, double bz) {
            return switch (this.type) {
                case RECT -> {
                    double x0 = Math.min(this.minX, this.maxX);
                    double x1 = Math.max(this.minX, this.maxX);
                    double z0 = Math.min(this.minZ, this.maxZ);
                    double z1 = Math.max(this.minZ, this.maxZ);
                    if (bx >= x0 && bx <= x1 && bz >= z0 && bz <= z1) {
                        yield Math.min(Math.min(bx - x0, x1 - bx), Math.min(bz - z0, z1 - bz));
                    }
                    double dx = bx < x0 ? (x0 - bx) : (bx > x1 ? (bx - x1) : 0.0);
                    double dz = bz < z0 ? (z0 - bz) : (bz > z1 ? (bz - z1) : 0.0);
                    yield -Math.hypot(dx, dz);
                }
                case CIRCLE -> this.radius - Math.hypot(bx - this.centerX, bz - this.centerZ);
                case POLYGON -> {
                    if (this.outer == null || this.outer.length < 3) {
                        yield Double.NEGATIVE_INFINITY;
                    }
                    double minDistSq = minDistanceSqToRing(bx, bz, this.outer);
                    if (this.holes != null) {
                        for (double[][] hole : this.holes) {
                            if (hole != null && hole.length >= 3) {
                                double hd = minDistanceSqToRing(bx, bz, hole);
                                if (hd < minDistSq) {
                                    minDistSq = hd;
                                }
                            }
                        }
                    }
                    double dist = Math.sqrt(minDistSq);
                    yield this.containsBlockPoint(bx, bz) ? dist : -dist;
                }
                case CHUNKS -> this.containsBlockPoint(bx, bz) ? 8.0 : -8.0;
            };
        }

        private static double minDistanceSqToRing(double px, double pz, double[][] ring) {
            double best = Double.POSITIVE_INFINITY;
            int n = ring.length;
            for (int i = 0, j = n - 1; i < n; j = i++) {
                double d = pointToSegmentDistSq(px, pz, ring[j][0], ring[j][1], ring[i][0], ring[i][1]);
                if (d < best) {
                    best = d;
                }
            }
            return best;
        }

        private static double pointToSegmentDistSq(
            double px, double pz, double ax, double az, double bx, double bz
        ) {
            double vx = bx - ax;
            double vz = bz - az;
            double wx = px - ax;
            double wz = pz - az;
            double lenSq = vx * vx + vz * vz;
            if (lenSq <= 1e-9) {
                return wx * wx + wz * wz;
            }
            double t = (wx * vx + wz * vz) / lenSq;
            if (t < 0.0) {
                t = 0.0;
            } else if (t > 1.0) {
                t = 1.0;
            }
            double dx = px - (ax + t * vx);
            double dz = pz - (az + t * vz);
            return dx * dx + dz * dz;
        }
    }

    /** Declarative trigger condition tree node (either a composite logic node or a leaf condition). */
    public record TriggerSpec(
        boolean composite,
        LogicMode mode,
        int intervalTicks,
        String type,
        String handler,
        JsonObject params,
        List<TriggerSpec> children
    ) {}

    public final String id;
    public final String name;
    public final String subtitle;
    public final String dimension;
    public final int themeColorRgb;
    public final IconType icon;
    public final BlockPos anchor;
    /** Optional interaction / light-orb trigger position (defaults to {@code anchor} if omitted). */
    public final BlockPos orbPos;
    /** Optional 3D unlock cinematic beam &amp; orbit center (defaults to {@code anchor} if omitted). */
    public final BlockPos cinematicAnchor;
    /** When true, spawns an interactive world Light Orb at {@code orbPos} decoupled from buttons. */
    public final boolean useLightOrb;
    public final Integer maskColorRgb;
    public final List<ShapeSpec> shapes;
    public final TriggerSpec trigger;

    public RegionDefinition(
        String id,
        String name,
        String subtitle,
        String dimension,
        int themeColorRgb,
        IconType icon,
        BlockPos anchor,
        Integer maskColorRgb,
        List<ShapeSpec> shapes,
        TriggerSpec trigger
    ) {
        this(id, name, subtitle, dimension, themeColorRgb, icon, anchor, anchor, anchor, false, maskColorRgb, shapes, trigger);
    }

    public RegionDefinition(
        String id,
        String name,
        String subtitle,
        String dimension,
        int themeColorRgb,
        IconType icon,
        BlockPos anchor,
        BlockPos orbPos,
        BlockPos cinematicAnchor,
        boolean useLightOrb,
        Integer maskColorRgb,
        List<ShapeSpec> shapes,
        TriggerSpec trigger
    ) {
        this.id = id;
        this.name = name != null && !name.isEmpty() ? name : id;
        this.subtitle = subtitle == null ? "" : subtitle;
        this.dimension = dimension;
        this.themeColorRgb = themeColorRgb & 0x00FFFFFF;
        this.icon = icon == null ? IconType.STATUE : icon;
        this.anchor = anchor;
        this.orbPos = orbPos != null ? orbPos : anchor;
        this.cinematicAnchor = cinematicAnchor != null ? cinematicAnchor : anchor;
        this.useLightOrb = useLightOrb;
        this.maskColorRgb = maskColorRgb;
        this.shapes = shapes == null ? Collections.emptyList() : Collections.unmodifiableList(shapes);
        this.trigger = trigger;
    }

    public int themeArgb(int alpha) {
        return ((alpha & 0xFF) << 24) | this.themeColorRgb;
    }

    public static Integer parseHexRgb(String hex) {
        if (hex == null || hex.isBlank()) {
            return null;
        }
        String s = hex.trim();
        if (s.startsWith("#")) {
            s = s.substring(1);
        } else if (s.startsWith("0x") || s.startsWith("0X")) {
            s = s.substring(2);
        }
        if (s.length() == 8) {
            s = s.substring(2); // strip leading alpha if #AARRGGBB
        }
        if (s.length() != 6) {
            return null;
        }
        try {
            return Integer.parseInt(s, 16) & 0x00FFFFFF;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
