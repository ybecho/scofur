package dev.wayfareratlas.backend.diorama;

import dev.wayfareratlas.config.WayfarerClientConfig;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.TextureUtil;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.diorama.Projection;
import java.nio.ByteBuffer;
import org.lwjgl.opengl.EXTTextureCompressionS3TC;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Safe OpenGL DXT5 (BC3 / {@code GL_COMPRESSED_RGBA_S3TC_DXT5_EXT}) compression coordinator for
 * Diorama map tiles. Performs an actual 16x16 OpenGL upload probe before ever enabling compression,
 * and ensures only map tile textures (never fog FBOs, fog masks, light maps, or overlays) are compressed.
 */
public final class CompressedTileTextures {
    private static final Logger LOGGER = LoggerFactory.getLogger("wayfarer-atlas");
    public static final int GL_COMPRESSED_RGBA_S3TC_DXT5 = EXTTextureCompressionS3TC.GL_COMPRESSED_RGBA_S3TC_DXT5_EXT;

    private static final ThreadLocal<String> PENDING_LABEL = new ThreadLocal<>();

    private static volatile boolean probed;
    private static volatile boolean supported;
    private static volatile String probeStatus = "未检测";

    private CompressedTileTextures() {}

    public static void setNextLabel(String label) {
        PENDING_LABEL.set(label);
    }

    public static void clearNextLabel() {
        PENDING_LABEL.remove();
    }

    /** Returns {@code true} if the texture currently being allocated is a Diorama map tile (not fog/mask/light). */
    public static boolean isPendingMapTile() {
        String lbl = PENDING_LABEL.get();
        return lbl != null && (lbl.startsWith("diorama/tile") || lbl.contains("tile"));
    }

    public static boolean isSupported() {
        return supported;
    }

    public static boolean isProbed() {
        return probed;
    }

    public static String statusText() {
        return probeStatus;
    }

    /**
     * Runs a real 16x16 DXT5 allocation + upload + GL_TEXTURE_COMPRESSED check on the render thread.
     * Any OpenGL error or driver refusal permanently disables compression for this session.
     */
    public static boolean probeSupportOnRenderThread() {
        if (probed) {
            return supported;
        }
        if (!RenderSystem.isOnRenderThread()) {
            return false;
        }
        probed = true;
        try {
            GLCapabilities caps = GL.getCapabilities();
            if (!caps.GL_EXT_texture_compression_s3tc) {
                supported = false;
                probeStatus = "不支持 (缺少 EXT_texture_compression_s3tc)";
                return false;
            }

            // Clear pre-existing GL errors
            while (GL11.glGetError() != GL11.GL_NO_ERROR) {
                // drain
            }

            int testId = TextureUtil.generateTextureId();
            ByteBuffer pixels = MemoryUtil.memCalloc(16 * 16 * 4);
            try {
                GlStateManager._bindTexture(testId);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_BASE_LEVEL, 0);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 0);
                GL11.glTexImage2D(
                    GL11.GL_TEXTURE_2D,
                    0,
                    GL_COMPRESSED_RGBA_S3TC_DXT5,
                    16,
                    16,
                    0,
                    GL11.GL_RGBA,
                    GL11.GL_UNSIGNED_BYTE,
                    (ByteBuffer) null
                );
                int allocErr = GL11.glGetError();
                if (allocErr != GL11.GL_NO_ERROR) {
                    supported = false;
                    probeStatus = "不支持 (驱动分配失败 GL=0x" + Integer.toHexString(allocErr) + ")";
                    return false;
                }

                GL11.glTexSubImage2D(
                    GL11.GL_TEXTURE_2D,
                    0,
                    0,
                    0,
                    16,
                    16,
                    GL11.GL_RGBA,
                    GL11.GL_UNSIGNED_BYTE,
                    pixels
                );
                int uploadErr = GL11.glGetError();
                int isCompressed = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL13.GL_TEXTURE_COMPRESSED);
                if (uploadErr != GL11.GL_NO_ERROR || isCompressed != GL11.GL_TRUE) {
                    supported = false;
                    probeStatus = "不支持 (驱动未实际启用压缩)";
                    return false;
                }

                supported = true;
                probeStatus = "支持 (DXT5/BC3，省 75% 显存)";
                LOGGER.info("[Wayfarer Atlas] GPU DXT5 tile texture compression probe PASSED.");
                return true;
            } finally {
                MemoryUtil.memFree(pixels);
                TextureUtil.releaseTextureId(testId);
            }
        } catch (Throwable t) {
            supported = false;
            probeStatus = "不支持 (探针异常)";
            LOGGER.warn("[Wayfarer Atlas] GPU DXT5 probe failed, falling back to RGBA8", t);
            return false;
        }
    }

    /**
     * Decides whether the GlIdTexture currently being constructed should be allocated with DXT5 compression.
     * Always consumes and clears {@link #PENDING_LABEL}.
     */
    public static boolean consumeShouldCompress(int size, int levels) {
        String label = PENDING_LABEL.get();
        PENDING_LABEL.remove();

        if (label == null || !label.startsWith("diorama tile ")) {
            return false;
        }
        if (size != Projection.TILE_PIXELS || levels < 1) {
            return false;
        }
        WayfarerClientConfig cfg = WayfarerClientConfig.get();
        if (!cfg.gpuTextureCompression) {
            return false;
        }
        if (!probeSupportOnRenderThread()) {
            return false;
        }
        if (cfg.gpuCompressOverviewOnly) {
            int lod = parseLodFromLabel(label);
            return lod >= 1;
        }
        return true;
    }

    /**
     * Allocates all mip levels of a square DXT5 texture in OpenGL.
     * Returns true on success; on GL error, caller must fall back to standard RGBA8 allocation.
     */
    public static boolean allocateCompressedMipChain(int textureId, int size, int levels) {
        try {
            while (GL11.glGetError() != GL11.GL_NO_ERROR) {
                // drain
            }
            GlStateManager._bindTexture(textureId);
            int maxLevel = Math.max(0, levels - 1);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_BASE_LEVEL, 0);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, maxLevel);
            GL11.glTexParameterf(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MIN_LOD, 0.0F);
            GL11.glTexParameterf(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LOD, (float) maxLevel);

            for (int level = 0; level <= maxLevel; level++) {
                int dim = Math.max(1, size >> level);
                GL11.glTexImage2D(
                    GL11.GL_TEXTURE_2D,
                    level,
                    GL_COMPRESSED_RGBA_S3TC_DXT5,
                    dim,
                    dim,
                    0,
                    GL11.GL_RGBA,
                    GL11.GL_UNSIGNED_BYTE,
                    (ByteBuffer) null
                );
            }
            int err = GL11.glGetError();
            if (err != GL11.GL_NO_ERROR) {
                LOGGER.warn("[Wayfarer Atlas] DXT5 allocation failed (GL=0x{}), disabling GPU compression", Integer.toHexString(err));
                supported = false;
                probeStatus = "运行时回退 (GL=0x" + Integer.toHexString(err) + ")";
                return false;
            }
            return true;
        } catch (Throwable t) {
            LOGGER.warn("[Wayfarer Atlas] DXT5 allocation threw, disabling GPU compression", t);
            supported = false;
            probeStatus = "运行时回退 (异常)";
            return false;
        }
    }

    /** Parses {@code lod=N} from {@code "diorama tile TileKey[layer=..., tileU=..., tileV=..., lod=N]"}. */
    private static int parseLodFromLabel(String label) {
        int idx = label.indexOf("lod=");
        if (idx < 0) {
            return 0;
        }
        int start = idx + 4;
        int end = start;
        while (end < label.length() && Character.isDigit(label.charAt(end))) {
            end++;
        }
        if (end == start) {
            return 0;
        }
        try {
            return Integer.parseInt(label.substring(start, end));
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
