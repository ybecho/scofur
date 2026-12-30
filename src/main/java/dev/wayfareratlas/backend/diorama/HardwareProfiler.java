package dev.wayfareratlas.backend.diorama;

import dev.wayfareratlas.config.WayfarerClientConfig;

import com.mojang.blaze3d.systems.RenderSystem;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Method;
import java.util.Locale;
import org.lwjgl.opengl.ATIMeminfo;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.opengl.NVXGPUMemoryInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Probes JVM heap, system RAM, CPU cores, GPU renderer, VRAM capacity, and DXT5 compression support.
 * Provides live VRAM usage estimation, recommended configuration generation, and automatic safety fallback.
 */
public final class HardwareProfiler {
    private static final Logger LOGGER = LoggerFactory.getLogger("wayfarer-atlas");

    /** Uncompressed 512x512 RGBA8 tile with 6 mip levels ≈ 1.40 MB VRAM. */
    public static final double TILE_MB_RAW = 1.40;
    /** S3TC/DXT5 (BC3) compressed 512x512 tile with 6 mip levels ≈ 0.35 MB VRAM. */
    public static final double TILE_MB_COMPRESSED = 0.35;

    /**
     * Approximate cumulative surface tile count for a 12000x12000 world (50° pitch) from LOD N..11.
     * Index = pinnedMinLod (0..11).
     */
    private static final int[] FULL_12K_PINNED_TILES = {
        9550, // LOD 0..11
        2450, // LOD 1..11
        624,  // LOD 2..11
        168,  // LOD 3..11
        48,   // LOD 4..11
        18,   // LOD 5..11
        9,    // LOD 6..11
        5,    // LOD 7..11
        4,    // LOD 8..11
        3,    // LOD 9..11
        2,    // LOD 10..11
        1     // LOD 11
    };

    public enum RiskLevel {
        SAFE,
        CAUTION,
        DANGER
    }

    public record HardwareInfo(
        long jvmMaxMb,
        long systemTotalMb,
        int cpuCores,
        String gpuRenderer,
        String gpuVendor,
        boolean integratedOrSoftwareGpu,
        long detectedVramMb,
        long safeMapVramBudgetMb,
        boolean compressionSupported
    ) {
        public String shortSummary() {
            String vram = this.detectedVramMb > 0
                ? this.detectedVramMb + " MB"
                : (this.integratedOrSoftwareGpu ? "共享显存" : "未知");
            String gpu = this.gpuRenderer.length() > 26
                ? this.gpuRenderer.substring(0, 25) + "…"
                : this.gpuRenderer;
            return String.format(
                "JVM:%dMB | 物理:%dMB | 显存:%s | %s",
                this.jvmMaxMb,
                this.systemTotalMb > 0 ? this.systemTotalMb : this.jvmMaxMb,
                vram,
                gpu
            );
        }
    }

    public record UsageEstimate(
        int estimatedPinnedTiles,
        int streamingCap,
        double pinnedVramMb,
        double streamingVramMb,
        double totalVramMb,
        RiskLevel risk
    ) {}

    public record RecommendedSettings(
        int pinnedMinLod,
        int maxStreamingTiles,
        boolean gpuTextureCompression,
        boolean gpuCompressOverviewOnly,
        String reason
    ) {}

    private static volatile HardwareInfo cachedInfo;
    private static volatile String lastSafetyNotice = "";

    private HardwareProfiler() {}

    /**
     * Probes current machine hardware. Must be called at least once on the render thread to read OpenGL strings/VRAM.
     */
    public static HardwareInfo probe() {
        if (cachedInfo != null && !cachedInfo.gpuRenderer().equals("Unknown")) {
            return cachedInfo;
        }
        long jvmMaxMb = Runtime.getRuntime().maxMemory() / (1024L * 1024L);
        long sysMb = querySystemTotalRamMb();
        int cores = Math.max(1, Runtime.getRuntime().availableProcessors());

        String renderer = "Unknown";
        String vendor = "Unknown";
        long vramMb = -1L;
        boolean integrated = false;
        boolean compressionOk = false;

        if (RenderSystem.isOnRenderThread()) {
            try {
                String r = GL11.glGetString(GL11.GL_RENDERER);
                String v = GL11.glGetString(GL11.GL_VENDOR);
                if (r != null) {
                    renderer = r;
                }
                if (v != null) {
                    vendor = v;
                }
                integrated = isIntegratedOrSoftware(renderer, vendor);
                vramMb = queryOpenGlVramMb();
                compressionOk = CompressedTileTextures.probeSupportOnRenderThread();
            } catch (Throwable t) {
                LOGGER.warn("Hardware OpenGL probe failed; using conservative defaults", t);
            }
        }

        long safeBudget = computeSafeVramBudgetMb(jvmMaxMb, sysMb, vramMb, integrated);
        HardwareInfo info = new HardwareInfo(
            jvmMaxMb, sysMb, cores, renderer, vendor, integrated, vramMb, safeBudget, compressionOk
        );
        cachedInfo = info;
        LOGGER.info(
            "[Wayfarer Atlas] Hardware probe: JVM={}MB, System={}MB, Cores={}, GPU='{}' (integrated={}), VRAM={}MB, SafeMapBudget={}MB, DXT5={}",
            jvmMaxMb, sysMb, cores, renderer, integrated, vramMb, safeBudget, compressionOk
        );
        return info;
    }

    /** Returns the latest probed hardware info (probing lazily if on render thread). */
    public static HardwareInfo current() {
        if (cachedInfo == null || (cachedInfo.gpuRenderer().equals("Unknown") && RenderSystem.isOnRenderThread())) {
            return probe();
        }
        return cachedInfo;
    }

    public static String lastSafetyNotice() {
        return lastSafetyNotice;
    }

    public static void clearSafetyNotice() {
        lastSafetyNotice = "";
    }

    /**
     * Estimates peak VRAM usage for the given settings assuming a 12000x12000 world (or observed tile count).
     */
    public static UsageEstimate estimate(WayfarerClientConfig cfg) {
        return estimate(cfg.pinnedMinLod, cfg.maxStreamingTiles, cfg.gpuTextureCompression, cfg.gpuCompressOverviewOnly);
    }

    public static UsageEstimate estimate(int pinnedMinLod, int streamingCap, boolean compression, boolean overviewOnly) {
        int lod = Math.max(WayfarerClientConfig.MIN_PINNED_LOD, Math.min(WayfarerClientConfig.MAX_PINNED_LOD, pinnedMinLod));
        int hdPinned = AtlasTilePolicy.pinnedHdTileCount();
        int pinnedTiles = FULL_12K_PINNED_TILES[lod] + hdPinned;

        boolean activeCompress = compression && (cachedInfo == null || cachedInfo.compressionSupported());
        double pinnedPerTile = activeCompress ? TILE_MB_COMPRESSED : TILE_MB_RAW;
        double hdPerTile = (activeCompress && !overviewOnly) ? TILE_MB_COMPRESSED : TILE_MB_RAW;
        // Streaming pool mixes LOD 0 and LOD 1..(pinnedMinLod-1)
        double streamingPerTile = activeCompress && !overviewOnly
            ? TILE_MB_COMPRESSED
            : (activeCompress ? (TILE_MB_RAW * 0.70 + TILE_MB_COMPRESSED * 0.30) : TILE_MB_RAW);

        double pinnedMb = FULL_12K_PINNED_TILES[lod] * pinnedPerTile + hdPinned * hdPerTile;
        double streamingMb = streamingCap * streamingPerTile;
        double totalMb = pinnedMb + streamingMb;

        long budget = current().safeMapVramBudgetMb();
        RiskLevel risk;
        if (totalMb <= budget * 0.75) {
            risk = RiskLevel.SAFE;
        } else if (totalMb <= budget * 1.15) {
            risk = RiskLevel.CAUTION;
        } else {
            risk = RiskLevel.DANGER;
        }
        return new UsageEstimate(pinnedTiles, streamingCap, pinnedMb, streamingMb, totalMb, risk);
    }

    /**
     * Computes recommended settings tailored to the detected hardware profile.
     */
    public static RecommendedSettings recommend() {
        HardwareInfo info = current();
        long budget = info.safeMapVramBudgetMb();
        boolean canCompress = info.compressionSupported();

        // High-end dedicated GPU (>= 8 GB VRAM & >= 6 GB JVM)
        if (!info.integratedOrSoftwareGpu() && info.detectedVramMb() >= 7500 && info.jvmMaxMb() >= 5500) {
            if (canCompress) {
                return new RecommendedSettings(2, 512, true, true, "高配独显+压缩：常驻 LOD 2~11，全局高清且显存低占用");
            }
            return new RecommendedSettings(3, 512, false, true, "高配独显：常驻 LOD 3~11，流式 512 瓦片");
        }

        // Mid-range dedicated GPU or 16GB+ system (budget >= 650 MB)
        if (budget >= 650) {
            if (canCompress) {
                return new RecommendedSettings(3, 384, true, true, "均衡配置+压缩：常驻 LOD 3~11，显存占用 < 500 MB");
            }
            return new RecommendedSettings(3, 256, false, true, "均衡配置：常驻 LOD 3~11，流式 256 瓦片");
        }

        // Standard 8GB RAM machine / 4GB VRAM GPU (budget 350..649 MB)
        if (budget >= 350) {
            if (canCompress) {
                return new RecommendedSettings(3, 256, true, true, "8GB 推荐+压缩：常驻 LOD 3~11（压缩仅 ~60 MB），防变云且省内存");
            }
            return new RecommendedSettings(4, 256, false, true, "8GB 推荐：常驻 LOD 4~11（仅 ~67 MB），流式 256 瓦片");
        }

        // Constrained / Integrated GPU / Low JVM heap (budget < 350 MB)
        if (canCompress) {
            return new RecommendedSettings(4, 192, true, false, "低配/核显安全档+全压缩：总显存压至 ~100 MB 以内");
        }
        return new RecommendedSettings(4, 128, false, true, "低配/核显安全档：常驻 LOD 4~11，流式 128 瓦片");
    }

    /** Applies recommended settings immediately to config and persists. */
    public static RecommendedSettings applyRecommended(WayfarerClientConfig cfg) {
        RecommendedSettings rec = recommend();
        cfg.cacheOptimizeEnabled = true;
        cfg.pinnedMinLod = rec.pinnedMinLod();
        cfg.maxStreamingTiles = rec.maxStreamingTiles();
        cfg.gpuTextureCompression = rec.gpuTextureCompression();
        cfg.gpuCompressOverviewOnly = rec.gpuCompressOverviewOnly();
        cfg.hardwareInitialized = true;
        lastSafetyNotice = "";
        WayfarerClientConfig.save();
        return rec;
    }

    /**
     * Checks whether the current config exceeds safe hardware limits.
     * When {@link WayfarerClientConfig#autoSafetyGuard} is enabled, automatically falls back step-by-step
     * (enabling DXT5 if supported, raising pinnedMinLod, trimming streaming cap) until safe.
     *
     * @return true if config was modified by safety fallback.
     */
    public static boolean enforceSafety(WayfarerClientConfig cfg) {
        HardwareInfo info = current();
        boolean changed = false;

        // Hard compatibility guard: never leave GPU compression active on unsupported drivers.
        if (cfg.gpuTextureCompression && RenderSystem.isOnRenderThread() && !info.compressionSupported()) {
            cfg.gpuTextureCompression = false;
            changed = true;
            lastSafetyNotice = "显卡不支持 DXT5 纹理压缩，已自动回退为标准 RGBA8";
            LOGGER.warn("[Wayfarer Atlas] {}", lastSafetyNotice);
        }

        if (!cfg.autoSafetyGuard || !cfg.cacheOptimizeEnabled) {
            if (changed) {
                WayfarerClientConfig.save();
            }
            return changed;
        }

        UsageEstimate est = estimate(cfg);
        if (est.risk() != RiskLevel.DANGER) {
            if (changed) {
                WayfarerClientConfig.save();
            }
            return changed;
        }

        int origLod = cfg.pinnedMinLod;
        int origCap = cfg.maxStreamingTiles;

        // Step 1: If driver supports DXT5, enable overview compression first to keep visual fidelity.
        if (!cfg.gpuTextureCompression && info.compressionSupported()) {
            cfg.gpuTextureCompression = true;
            cfg.gpuCompressOverviewOnly = true;
            est = estimate(cfg);
        }

        // Step 2: Raise pinnedMinLod step by step (2 -> 3 -> 4 -> 5) until safe.
        while (est.risk() == RiskLevel.DANGER && cfg.pinnedMinLod < 5) {
            cfg.pinnedMinLod++;
            est = estimate(cfg);
        }

        // Step 3: Reduce streaming cap down to a safe floor (128).
        while (est.risk() == RiskLevel.DANGER && cfg.maxStreamingTiles > 128) {
            cfg.maxStreamingTiles = Math.max(128, cfg.maxStreamingTiles - WayfarerClientConfig.STREAMING_TILES_STEP);
            est = estimate(cfg);
        }

        // Step 4: If still dangerous and compression is available, compress LOD 0 as well.
        if (est.risk() == RiskLevel.DANGER && info.compressionSupported() && cfg.gpuCompressOverviewOnly) {
            cfg.gpuCompressOverviewOnly = false;
            est = estimate(cfg);
        }

        changed = true;
        lastSafetyNotice = String.format(
            "检测到设备显存/内存预算紧张，已自动回退：常驻 LOD %d→%d，流式上限 %d→%d（预估 %.0f MB）",
            origLod, cfg.pinnedMinLod, origCap, cfg.maxStreamingTiles, est.totalVramMb()
        );
        LOGGER.warn("[Wayfarer Atlas] {}", lastSafetyNotice);
        WayfarerClientConfig.save();
        return changed;
    }

    /**
     * Runtime JVM heap pressure check. Returns true when used heap exceeds 88% of max heap.
     */
    public static boolean isHeapUnderPressure() {
        Runtime rt = Runtime.getRuntime();
        long max = rt.maxMemory();
        if (max <= 0) {
            return false;
        }
        long used = rt.totalMemory() - rt.freeMemory();
        return (double) used / (double) max > 0.88;
    }

    private static long computeSafeVramBudgetMb(long jvmMaxMb, long sysMb, long vramMb, boolean integrated) {
        long effectiveSys = sysMb > 0 ? sysMb : jvmMaxMb * 2L;
        long byVram;
        if (vramMb > 0) {
            // Allocate at most ~14% of dedicated VRAM to the map cache, capped at 1400 MB.
            byVram = Math.max(220L, Math.min(1400L, (long) (vramMb * 0.14)));
        } else if (integrated) {
            // Shared GPU memory: stay very conservative.
            byVram = effectiveSys <= 8500 ? 320L : (effectiveSys <= 16500 ? 520L : 768L);
        } else {
            // Unknown dedicated GPU: estimate from system RAM.
            byVram = effectiveSys <= 8500 ? 450L : (effectiveSys <= 16500 ? 700L : 1024L);
        }

        // Also bound by JVM heap because tile decompression & staging buffers briefly live on heap/direct memory.
        long byJvm = jvmMaxMb <= 3072 ? 320L : (jvmMaxMb <= 6144 ? 520L : (jvmMaxMb <= 8500 ? 680L : 1200L));
        return Math.min(byVram, byJvm);
    }

    private static boolean isIntegratedOrSoftware(String renderer, String vendor) {
        String s = (renderer + " " + vendor).toLowerCase(Locale.ROOT);
        return s.contains("intel")
            || s.contains("uhd graphics")
            || s.contains("iris")
            || s.contains("vega")
            || s.contains("radeon(tm) graphics")
            || s.contains("radeon graphics")
            || s.contains("llvmpipe")
            || s.contains("swiftshader")
            || s.contains("microsoft basic render")
            || s.contains("apple");
    }

    private static long queryOpenGlVramMb() {
        try {
            GLCapabilities caps = GL.getCapabilities();
            if (caps.GL_NVX_gpu_memory_info) {
                int kb = GL11.glGetInteger(NVXGPUMemoryInfo.GL_GPU_MEMORY_INFO_TOTAL_AVAILABLE_MEMORY_NVX);
                if (kb > 0) {
                    return kb / 1024L;
                }
            }
            if (caps.GL_ATI_meminfo) {
                int[] buf = new int[4];
                GL11.glGetIntegerv(ATIMeminfo.GL_TEXTURE_FREE_MEMORY_ATI, buf);
                if (buf[0] > 0) {
                    return buf[0] / 1024L;
                }
            }
        } catch (Throwable ignored) {
        }
        return -1L;
    }

    private static long querySystemTotalRamMb() {
        try {
            Object osBean = ManagementFactory.getOperatingSystemMXBean();
            Method m = null;
            try {
                m = osBean.getClass().getMethod("getTotalMemorySize");
            } catch (NoSuchMethodException ignored) {
                try {
                    m = osBean.getClass().getMethod("getTotalPhysicalMemorySize");
                } catch (NoSuchMethodException ignored2) {
                }
            }
            if (m != null) {
                m.setAccessible(true);
                Object res = m.invoke(osBean);
                if (res instanceof Long bytes && bytes > 0) {
                    return bytes / (1024L * 1024L);
                }
            }
        } catch (Throwable ignored) {
        }
        return -1L;
    }
}
