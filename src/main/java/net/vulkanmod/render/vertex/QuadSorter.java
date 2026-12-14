package net.vulkanmod.render.vertex;

import com.mojang.blaze3d.vertex.VertexFormat;
import net.vulkanmod.Initializer;
import net.vulkanmod.render.util.QuadSortWorkspace;
import net.vulkanmod.render.util.SortUtil;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryUtil;

public class QuadSorter {

    private static final int COMPACT_MIN_QUADS = 128;
    // Latched at builder construction; Apply rebuilds the terrain workers.
    private final boolean compactEnabled = Initializer.CONFIG != null && Initializer.CONFIG.compactTranslucentSort;
    private CompactQuadSortState compactState;
    private QuadSortWorkspace workspace;
    private Vector3f[] sortingPoints;
    private float sortX = Float.NaN;
    private float sortY = Float.NaN;
    private float sortZ = Float.NaN;
    private boolean indexOnly;

    private VertexFormat format;
    private int vertexCount;
    private int indexCount;

    private float[] distances;
    private int[] sortingPointsIndices;

    public void setQuadSortOrigin(float x, float y, float z) {
        this.sortX = x;
        this.sortY = y;
        this.sortZ = z;
    }

    public SortState getSortState() {
        return new SortState(this.vertexCount, this.sortingPoints, this.distances, this.sortingPointsIndices, this.compactState);
    }

    public void restoreSortState(QuadSorter.SortState sortState) {
        this.vertexCount = sortState.vertexCount;
        this.compactState = sortState.compactState;
        this.sortingPoints = sortState.sortingPoints;
        this.distances = sortState.distances;
        this.sortingPointsIndices = sortState.sortingPointsIndices;

        this.indexOnly = true;
    }

    public void setupQuadSortingPoints(long bufferPtr, int vertexCount, VertexFormat format) {
        this.vertexCount = vertexCount;
        int pointCount = vertexCount / 4;
        if (compactEnabled && pointCount >= COMPACT_MIN_QUADS) {
            this.compactState = CompactQuadSortState.capture(bufferPtr, pointCount, format);
            this.sortingPoints = null;
            this.distances = null;
            this.sortingPointsIndices = null;
            return;
        }
        this.compactState = null;
        Vector3f[] sortingPoints = new Vector3f[pointCount];

        int vertexSize = format.getVertexSize();
        int quadStride = vertexSize * 4;
        int offset = vertexSize * 2;

        if (format == CustomVertexFormat.COMPRESSED_TERRAIN) {
            final float invConv = 1.0f / VertexBuilder.CompressedVertexBuilder.POS_CONV_MUL;
            final float convOffset = -VertexBuilder.CompressedVertexBuilder.POS_OFFSET;

            for (int m = 0; m < pointCount; ++m) {
                long ptr = bufferPtr + (long) m * quadStride;

                short x0 = MemoryUtil.memGetShort(ptr + 0);
                short y0 = MemoryUtil.memGetShort(ptr + 2);
                short z0 = MemoryUtil.memGetShort(ptr + 4);
                short x2 = MemoryUtil.memGetShort(ptr + offset + 0);
                short y2 = MemoryUtil.memGetShort(ptr + offset + 2);
                short z2 = MemoryUtil.memGetShort(ptr + offset + 4);

                float xa = (x0 + x2) * invConv * 0.5f + convOffset;
                float ya = (y0 + y2) * invConv * 0.5f + convOffset;
                float za = (z0 + z2) * invConv * 0.5f + convOffset;
                sortingPoints[m] = new Vector3f(xa, ya, za);
            }
        } else {
            for (int m = 0; m < pointCount; ++m) {
                long ptr = bufferPtr + (long) m * quadStride;

                float x0 = MemoryUtil.memGetFloat(ptr + 0);
                float y0 = MemoryUtil.memGetFloat(ptr + 4);
                float z0 = MemoryUtil.memGetFloat(ptr + 8);
                float x2 = MemoryUtil.memGetFloat(ptr + offset + 0);
                float y2 = MemoryUtil.memGetFloat(ptr + offset + 4);
                float z2 = MemoryUtil.memGetFloat(ptr + offset + 8);

                float q = (x0 + x2) * 0.5f;
                float r = (y0 + y2) * 0.5f;
                float s = (z0 + z2) * 0.5f;
                sortingPoints[m] = new Vector3f(q, r, s);
            }
        }

        this.sortingPoints = sortingPoints;
        this.distances = new float[pointCount];
        this.sortingPointsIndices = new int[pointCount];
    }

    public void putSortedQuadIndices(TerrainBufferBuilder bufferBuilder, VertexFormat.IndexType indexType) {
        if (compactState != null) {
            putCompactIndices(bufferBuilder.getPtr(), indexType);
            return;
        }
        float[] distances = this.distances;
        int[] sortingPointsIndices = this.sortingPointsIndices;
        for (int i = 0; i < this.sortingPoints.length; sortingPointsIndices[i] = i++) {
            float dx = this.sortingPoints[i].x() - this.sortX;
            float dy = this.sortingPoints[i].y() - this.sortY;
            float dz = this.sortingPoints[i].z() - this.sortZ;
            distances[i] = dx * dx + dy * dy + dz * dz;
        }
        SortUtil.mergeSort(sortingPointsIndices, distances);
        writeIndices(bufferBuilder.getPtr(), indexType, sortingPointsIndices, sortingPointsIndices.length);
    }

    public void putSortedQuadIndices(TerrainBuilder bufferBuilder, VertexFormat.IndexType indexType) {
        if (compactState != null) {
            putCompactIndices(bufferBuilder.indexBufferPtr, indexType);
            return;
        }
        int count = this.sortingPoints.length;
        if (count == 0) return;
        boolean reuse = count <= QuadSortWorkspace.MAX_CACHED_QUADS;
        float[] distances;
        int[] order;
        if (reuse) {
            if (workspace == null) workspace = new QuadSortWorkspace();
            workspace.prepare(count);
            distances = workspace.distances();
            order = workspace.order();
        } else {
            distances = new float[count];
            order = new int[count];
        }
        for (int i = 0; i < count; order[i] = i++) {
            float dx = this.sortingPoints[i].x() - this.sortX;
            float dy = this.sortingPoints[i].y() - this.sortY;
            float dz = this.sortingPoints[i].z() - this.sortZ;
            distances[i] = dx * dx + dy * dy + dz * dz;
        }
        if (reuse) workspace.sort(count);
        else SortUtil.mergeSort(order, distances);
        writeIndices(bufferBuilder.indexBufferPtr, indexType, order, count);
    }

    private void putCompactIndices(long ptr, VertexFormat.IndexType indexType) {
        // Representation is determined by the restored state, not the current config.
        CompactQuadSortState compact = this.compactState;
        int count = compact.count;
        float[] d;
        int[] order;
        boolean reuse = count <= QuadSortWorkspace.MAX_CACHED_QUADS;
        if (reuse) {
            if (workspace == null) workspace = new QuadSortWorkspace();
            workspace.prepare(count);
            d = workspace.distances();
            order = workspace.order();
        } else {
            d = new float[count];
            order = new int[count];
        }
        compact.distances(sortX, sortY, sortZ, d, order);
        if (reuse) workspace.sort(count);
        else SortUtil.mergeSort(order, d);
        writeIndices(ptr, indexType, order, count);
    }

    private static void writeIndices(long ptr, VertexFormat.IndexType indexType, int[] order, int count) {
        if (indexType.bytes == Short.BYTES) {
            // The old overlapping int stores wrote two bytes past a tightly sized
            // 16-bit index buffer. Only write the requested index width.
            for (int i = 0; i < count; i++) {
                int v = order[i] * 4;
                MemoryUtil.memPutShort(ptr, (short) v);
                MemoryUtil.memPutShort(ptr + 2, (short) (v + 1));
                MemoryUtil.memPutShort(ptr + 4, (short) (v + 2));
                MemoryUtil.memPutShort(ptr + 6, (short) (v + 2));
                MemoryUtil.memPutShort(ptr + 8, (short) (v + 3));
                MemoryUtil.memPutShort(ptr + 10, (short) v);
                ptr += 12;
            }
        } else if (indexType.bytes == Integer.BYTES) {
            for (int i = 0; i < count; i++) {
                int v = order[i] * 4;
                MemoryUtil.memPutInt(ptr, v);
                MemoryUtil.memPutInt(ptr + 4, v + 1);
                MemoryUtil.memPutInt(ptr + 8, v + 2);
                MemoryUtil.memPutInt(ptr + 12, v + 2);
                MemoryUtil.memPutInt(ptr + 16, v + 3);
                MemoryUtil.memPutInt(ptr + 20, v);
                ptr += 24;
            }
        } else {
            throw new IllegalArgumentException("Unsupported index width: " + indexType.bytes);
        }
    }

    public void reset() {
        this.vertexCount = 0;
    }

    public int getVertexCount() {
        return vertexCount;
    }

    public int getIndexCount() {
        return indexCount;
    }

    public static class SortState {
        final int vertexCount;
        final Vector3f[] sortingPoints;
        final float[] distances;
        final int[] sortingPointsIndices;
        private final CompactQuadSortState compactState;

        SortState(int vertexCount, Vector3f[] sortingPoints, float[] distances, int[] sortingPointsIndices, CompactQuadSortState compactState) {
            this.compactState = compactState;
            this.vertexCount = vertexCount;
            this.sortingPoints = sortingPoints;
            this.distances = distances;
            this.sortingPointsIndices = sortingPointsIndices;
        }
    }
}
