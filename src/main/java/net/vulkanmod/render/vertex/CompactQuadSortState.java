package net.vulkanmod.render.vertex;

import com.mojang.blaze3d.vertex.VertexFormat;
import org.lwjgl.system.MemoryUtil;

/** Immutable, lossless quad centers shared by build and resort tasks. */
final class CompactQuadSortState {
    private static final float INV_CONV = 1.0f / VertexBuilder.CompressedVertexBuilder.POS_CONV_MUL;
    private static final float CONV_OFFSET = -VertexBuilder.CompressedVertexBuilder.POS_OFFSET;

    final int count;
    private final float[] centers;

    private CompactQuadSortState(int count, float[] centers) {
        this.count = count;
        this.centers = centers;
    }

    static CompactQuadSortState capture(long ptr, int count, VertexFormat format) {
        float[] centers = new float[Math.multiplyExact(count, 3)];
        int stride = format.getVertexSize();
        long opposite = stride * 2L;
        long quadStride = stride * 4L;
        if (format == CustomVertexFormat.COMPRESSED_TERRAIN) {
            for (int i = 0, j = 0; i < count; i++, j += 3, ptr += quadStride) {
                centers[j] = (MemoryUtil.memGetShort(ptr) + MemoryUtil.memGetShort(ptr + opposite)) * INV_CONV * 0.5f + CONV_OFFSET;
                centers[j + 1] = (MemoryUtil.memGetShort(ptr + 2) + MemoryUtil.memGetShort(ptr + opposite + 2)) * INV_CONV * 0.5f + CONV_OFFSET;
                centers[j + 2] = (MemoryUtil.memGetShort(ptr + 4) + MemoryUtil.memGetShort(ptr + opposite + 4)) * INV_CONV * 0.5f + CONV_OFFSET;
            }
        } else {
            for (int i = 0, j = 0; i < count; i++, j += 3, ptr += quadStride) {
                centers[j] = (MemoryUtil.memGetFloat(ptr) + MemoryUtil.memGetFloat(ptr + opposite)) * 0.5f;
                centers[j + 1] = (MemoryUtil.memGetFloat(ptr + 4) + MemoryUtil.memGetFloat(ptr + opposite + 4)) * 0.5f;
                centers[j + 2] = (MemoryUtil.memGetFloat(ptr + 8) + MemoryUtil.memGetFloat(ptr + opposite + 8)) * 0.5f;
            }
        }
        return new CompactQuadSortState(count, centers);
    }

    void distances(float x, float y, float z, float[] out, int[] order) {
        for (int i = 0, j = 0; i < count; i++, j += 3) {
            // Preserve the baseline floating-point operation order and tie behavior.
            float dx = centers[j] - x;
            float dy = centers[j + 1] - y;
            float dz = centers[j + 2] - z;
            out[i] = dx * dx + dy * dy + dz * dz;
            order[i] = i;
        }
    }
}
