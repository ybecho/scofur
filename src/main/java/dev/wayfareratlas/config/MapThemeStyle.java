package dev.wayfareratlas.config;

import java.util.Arrays;
import java.util.Locale;

/**
 * Unified Visual Theme system for Wayfarer Atlas v1.7.0.
 *
 * <p>Drives 3 synchronized visual layers from a single setting ({@link WayfarerClientConfig#mapTheme}):
 * <ol>
 *   <li><b>Map Tiles (GPU-upload pixel stylizer)</b>: transforms both prebaked {@code LOD 1..3} base maps
 *       and live {@code LOD 0} explored tiles with 0 runtime FPS cost.</li>
 *   <li><b>Volumetric Cloud / Fog Tint</b>: adapts Diorama's procedural clouds to match each theme.</li>
 *   <li><b>UI Palette</b>: adapts the Holo-Pad Codex shell, borders, scanlines, and fullscreen map accents.</li>
 * </ol>
 */
public enum MapThemeStyle {
    VANILLA(
        "VANILLA", "原版写实",
        1.00f, 1.00f, 1.00f,
        0x9C071322, 0xE858D8FF, 0x2E4CE0FF, 0x5CE6FF, 0xF5CD5F, 0x760A1626, 0x99387CA0, 0xFFE6F8FF, 0xFF98B8D0, 0x00000000
    ),
    SKYRIM(
        "SKYRIM", "上古卷轴 · 羊皮纸",
        0.84f, 0.76f, 0.61f,
        0xA61C150E, 0xE8D8AE6C, 0x2EC89852, 0xDFB472, 0xC84632, 0x801E1710, 0x99967248, 0xFFF6EAD4, 0xFFC0AA8C, 0x443A2612
    ),
    ELDEN_RING(
        "ELDEN_RING", "艾尔登法环 · 金墨古图",
        0.44f, 0.42f, 0.35f,
        0xA8111410, 0xEAE6C25C, 0x2ED4AF48, 0xE6C25A, 0xF5D878, 0x82151812, 0x99847240, 0xFFF4EDD8, 0xFFB4AE94, 0x55221B0D
    ),
    STELLAR_BLADE(
        "STELLAR_BLADE", "剑星 · 全息蓝图",
        0.14f, 0.34f, 0.46f,
        0x96061220, 0xF066ECFF, 0x385CE6FF, 0x5CE6FF, 0x78F0C3, 0x70081524, 0xAA3A86AE, 0xFFE8FAFF, 0xFF8EB8D2, 0x38041222
    );

    public final String id;
    public final String displayName;
    public final float fogR, fogG, fogB;
    public final int shellBg;
    public final int shellBorder;
    public final int shellGlow;
    public final int accentRgb;
    public final int secondaryRgb;
    public final int panelBg;
    public final int panelBorder;
    public final int textPrimary;
    public final int textMuted;
    public final int mapVignetteArgb;

    MapThemeStyle(
        String id, String displayName,
        float fogR, float fogG, float fogB,
        int shellBg, int shellBorder, int shellGlow,
        int accentRgb, int secondaryRgb,
        int panelBg, int panelBorder,
        int textPrimary, int textMuted,
        int mapVignetteArgb
    ) {
        this.id = id;
        this.displayName = displayName;
        this.fogR = fogR;
        this.fogG = fogG;
        this.fogB = fogB;
        this.shellBg = shellBg;
        this.shellBorder = shellBorder;
        this.shellGlow = shellGlow;
        this.accentRgb = accentRgb;
        this.secondaryRgb = secondaryRgb;
        this.panelBg = panelBg;
        this.panelBorder = panelBorder;
        this.textPrimary = textPrimary;
        this.textMuted = textMuted;
        this.mapVignetteArgb = mapVignetteArgb;
    }

    public static MapThemeStyle current() {
        return fromId(WayfarerClientConfig.get().mapTheme);
    }

    public static MapThemeStyle fromId(String raw) {
        if (raw == null || raw.isBlank()) return VANILLA;
        String up = raw.trim().toUpperCase(Locale.ROOT);
        for (MapThemeStyle s : values()) {
            if (s.id.equals(up)) return s;
        }
        return VANILLA;
    }

    public String id() {
        return this.id;
    }

    public String displayName() {
        return this.displayName;
    }

    public MapThemeStyle prev() {
        MapThemeStyle[] vals = values();
        return vals[(this.ordinal() - 1 + vals.length) % vals.length];
    }

    public MapThemeStyle next() {
        MapThemeStyle[] vals = values();
        return vals[(this.ordinal() + 1) % vals.length];
    }

    /**
     * Stylizes a Diorama tile ABGR pixel buffer ({@code 0xAABBGGRR}) in-place before GPU upload.
     * Runs once per tile upload (0 runtime FPS overhead during pan/zoom).
     *
     * @param abgr  pixel array in OpenGL ABGR format ({@code edge * edge})
     * @param edge  width/height of the square tile or mip level
     * @return a newly allocated stylized buffer (never mutates caller's cached array)
     */
    public int[] stylizeAbgrTile(int[] abgr, int edge) {
        if (this == VANILLA || abgr == null || edge <= 0 || abgr.length < edge * edge) {
            return abgr;
        }
        int n = edge * edge;
        int[] out = new int[abgr.length];
        float[] lum = new float[n];
        boolean[] water = new boolean[n];

        // Pass 1: extract luminance & detect water pixels purely from vanilla ABGR
        for (int i = 0; i < n; i++) {
            int p = abgr[i];
            int a = (p >>> 24) & 0xFF;
            if (a == 0) continue;
            int r = p & 0xFF;
            int g = (p >>> 8) & 0xFF;
            int b = (p >>> 16) & 0xFF;
            lum[i] = (0.299f * r + 0.587f * g + 0.114f * b) / 255.0f;
            water[i] = (b > r * 1.32f && b > g * 1.06f && b > 82);
        }

        // Pass 2: fast 2-sweep Chamfer distance from land into water (0..10 px) for crisp coastline & ripples
        byte[] wdist = new byte[n];
        Arrays.fill(wdist, (byte) 16);
        for (int y = 0; y < edge; y++) {
            int row = y * edge;
            for (int x = 0; x < edge; x++) {
                int idx = row + x;
                if (((abgr[idx] >>> 24) & 0xFF) == 0 || !water[idx]) {
                    wdist[idx] = 0;
                    continue;
                }
                int d = 16;
                if (x > 0) d = Math.min(d, wdist[idx - 1] + 1);
                if (y > 0) d = Math.min(d, wdist[idx - edge] + 1);
                wdist[idx] = (byte) d;
            }
        }
        for (int y = edge - 1; y >= 0; y--) {
            int row = y * edge;
            for (int x = edge - 1; x >= 0; x--) {
                int idx = row + x;
                int d = wdist[idx];
                if (d == 0) continue;
                if (x + 1 < edge) d = Math.min(d, wdist[idx + 1] + 1);
                if (y + 1 < edge) d = Math.min(d, wdist[idx + edge] + 1);
                wdist[idx] = (byte) d;
            }
        }

        // Pass 3: stylize every opaque pixel using Sobel relief + coastline + paper/holo texture
        for (int y = 0; y < edge; y++) {
            int row = y * edge;
            int ym = Math.max(0, y - 1) * edge;
            int yp = Math.min(edge - 1, y + 1) * edge;
            for (int x = 0; x < edge; x++) {
                int idx = row + x;
                int orig = abgr[idx];
                int a = (orig >>> 24) & 0xFF;
                if (a == 0) {
                    out[idx] = 0;
                    continue;
                }

                int xm = Math.max(0, x - 1);
                int xp = Math.min(edge - 1, x + 1);
                float gx = (lum[ym + xp] + 2.0f * lum[row + xp] + lum[yp + xp])
                         - (lum[ym + xm] + 2.0f * lum[row + xm] + lum[yp + xm]);
                float gy = (lum[yp + xm] + 2.0f * lum[yp + x] + lum[yp + xp])
                         - (lum[ym + xm] + 2.0f * lum[ym + x] + lum[ym + xp]);
                float edgeMag = Math.min(1.0f, (float) Math.hypot(gx, gy) * 1.40f);

                int vr = orig & 0xFF;
                int vg = (orig >>> 8) & 0xFF;
                int vb = (orig >>> 16) & 0xFF;
                float l = lum[idx];
                int dc = wdist[idx];
                float grain = (((x * 73856093) ^ (y * 19349663)) & 255) / 255.0f - 0.5f;

                int r, g, b;
                if (this == SKYRIM) {
                    if (water[idx]) {
                        int hatch = ((y % 6 == 0) && ((x + (y / 6) * 7) % 14 < 8)) ? -8 : 0;
                        if (dc == 1) { r = 64; g = 44; b = 26; }
                        else if (dc == 4) { r = 132; g = 112; b = 86; }
                        else if (dc == 8) { r = 158; g = 142; b = 116; }
                        else {
                            int gn = (int) (grain * 18.0f);
                            r = 186 + hatch + gn;
                            g = 171 + hatch + gn;
                            b = 142 + hatch + (int) (grain * 14.0f);
                        }
                    } else {
                        float tone = Math.max(0.0f, Math.min(1.0f, 0.24f + l * 0.84f));
                        float pr = 104.0f + tone * 128.0f + grain * 20.0f;
                        float pg = 78.0f + tone * 122.0f + grain * 18.0f;
                        float pb = 48.0f + tone * 106.0f + grain * 14.0f;
                        if (tone < 0.50f && ((x + y) & 3) == 0) {
                            pr -= 16.0f; pg -= 13.0f; pb -= 10.0f;
                        }
                        float ink = Math.min(0.84f, Math.max(0.0f, (edgeMag - 0.14f) * 1.15f));
                        r = (int) (pr * (1.0f - ink) + 52.0f * ink);
                        g = (int) (pg * (1.0f - ink) + 34.0f * ink);
                        b = (int) (pb * (1.0f - ink) + 20.0f * ink);
                    }
                } else if (this == ELDEN_RING) {
                    if (water[idx]) {
                        int wave = ((y % 7 == 0) && ((x + (y / 7) * 11) % 18 < 9)) ? -6 : 0;
                        if (dc == 1) { r = 70; g = 52; b = 28; }
                        else if (dc == 2) { r = 194; g = 164; b = 96; }
                        else if (dc == 5) { r = 110; g = 114; b = 100; }
                        else if (dc == 10) { r = 92; g = 102; b = 96; }
                        else {
                            int gn = (int) (grain * 14.0f);
                            r = 74 + wave + gn;
                            g = 90 + wave + gn;
                            b = 88 + wave + (int) (grain * 12.0f);
                        }
                    } else {
                        float desatR = vr * 0.34f + l * 255.0f * 0.66f;
                        float desatG = vg * 0.34f + l * 255.0f * 0.66f;
                        float desatB = vb * 0.24f + l * 255.0f * 0.76f;
                        float pr = desatR * 0.85f + 50.0f + grain * 18.0f;
                        float pg = desatG * 0.78f + 40.0f + grain * 16.0f;
                        float pb = desatB * 0.56f + 22.0f + grain * 12.0f;
                        float ink = Math.min(0.82f, Math.max(0.0f, (edgeMag - 0.13f) * 1.18f));
                        r = (int) (pr * (1.0f - ink) + 44.0f * ink);
                        g = (int) (pg * (1.0f - ink) + 32.0f * ink);
                        b = (int) (pb * (1.0f - ink) + 18.0f * ink);
                    }
                } else {
                    // STELLAR_BLADE — Holographic Sci-Fi Tactical Cyan Blueprint
                    boolean grid = (edge >= 64) && ((x % 32 == 0) || (y % 32 == 0));
                    int scan = (edge >= 64 && (y & 3) == 0) ? -5 : 0;
                    if (water[idx]) {
                        if (dc == 1) { r = 122; g = 242; b = 255; }
                        else if (dc == 4) { r = 34; g = 108; b = 138; }
                        else if (dc == 9) { r = 20; g = 62; b = 86; }
                        else {
                            r = (grid ? 14 : 7) + scan;
                            g = (grid ? 34 : 15) + scan;
                            b = (grid ? 50 : 26) + scan;
                        }
                    } else {
                        float pr = 12.0f + l * 38.0f + (grid ? 10.0f : 0.0f);
                        float pg = 36.0f + l * 96.0f + (grid ? 22.0f : 0.0f);
                        float pb = 54.0f + l * 118.0f + (grid ? 30.0f : 0.0f);
                        float wire = Math.min(1.0f, Math.max(0.0f, (edgeMag - 0.12f) * 1.55f));
                        r = (int) (pr * (1.0f - wire) + 145.0f * wire) + scan;
                        g = (int) (pg * (1.0f - wire) + 246.0f * wire) + scan;
                        b = (int) (pb * (1.0f - wire) + 255.0f * wire) + scan;
                    }
                }
                r = clamp255(r);
                g = clamp255(g);
                b = clamp255(b);
                out[idx] = (a << 24) | (b << 16) | (g << 8) | r;
            }
        }
        return out;
    }

    private static int clamp255(int v) {
        return v < 0 ? 0 : (v > 255 ? 255 : v);
    }
}
