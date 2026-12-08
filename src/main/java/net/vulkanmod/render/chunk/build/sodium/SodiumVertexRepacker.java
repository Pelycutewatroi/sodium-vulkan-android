package net.vulkanmod.render.chunk.build.sodium;

import org.lwjgl.system.MemoryUtil;

import static net.vulkanmod.render.chunk.build.sodium.SodiumVertexMath.*;

/**
 * Memory-level wrapper around {@link SodiumVertexMath}. Reads Sodium CompactChunkVertex
 * data from {@code src} and writes VulkanMod COMPRESSED_TERRAIN data to {@code dst}.
 * Source and destination must not overlap.
 */
public final class SodiumVertexRepacker {
    private SodiumVertexRepacker() {
    }

    public static void repackVertex(long src, long dst) {
        int hi = MemoryUtil.memGetInt(src);
        int lo = MemoryUtil.memGetInt(src + 4);
        int color = MemoryUtil.memGetInt(src + 8);
        int tex = MemoryUtil.memGetInt(src + 12);
        int light = MemoryUtil.memGetInt(src + 16);

        MemoryUtil.memPutShort(dst, positionToShort(axis20(hi, lo, 0)));
        MemoryUtil.memPutShort(dst + 2, positionToShort(axis20(hi, lo, 10)));
        MemoryUtil.memPutShort(dst + 4, positionToShort(axis20(hi, lo, 20)));
        MemoryUtil.memPutShort(dst + 6, lightToShort(light));
        MemoryUtil.memPutShort(dst + 8, uvToShort(tex & 0xFFFF));
        MemoryUtil.memPutShort(dst + 10, uvToShort((tex >>> 16) & 0xFFFF));
        MemoryUtil.memPutInt(dst + 12, color);
    }

    public static void repackVertices(long src, long dst, int count) {
        for (int i = 0; i < count; i++) {
            repackVertex(src + (long) i * SRC_STRIDE, dst + (long) i * DST_STRIDE);
        }
    }
}
