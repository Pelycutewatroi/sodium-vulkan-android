package net.vulkanmod.render.vertex;

import com.sun.management.ThreadMXBean;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.vulkanmod.render.chunk.cull.QuadFacing;
import net.vulkanmod.render.shader.PipelineManager;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryUtil;

import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.Random;

public final class QuadScratchCheck {
    private static final int[] QUAD_INDICES = {0, 1, 2, 2, 3, 0};
    private static final byte GUARD = (byte) 0xa5;

    public static void main(String[] args) {
        boolean baseline = args.length == 1 && args[0].equals("--baseline");
        if (args.length != 0 && !baseline) throw new IllegalArgumentException("Expected --baseline or no arguments");
        PipelineManager.terrainVertexFormat = CustomVertexFormat.COMPRESSED_TERRAIN;
        int[] counts = {0, 1, 15, 16, 127, 128, 512, 2047, 2048, 4096, 17, 4097, 10922, 10923, 16385, 5};
        TerrainBuilder builder = new TerrainBuilder(400_000, new VertexBuilder.CompressedVertexBuilder());
        try {
            verifyInitialBuild(builder);
            int cases = 0;
            for (long seed : new long[]{41381, 76309, 975121}) {
                Random random = new Random(seed);
                for (int count : counts) {
                    Vector3f[] points = points(count, random);
                    QuadSorter.SortState state = state(points);
                    verifyResort(builder, state, points, 2.5f, 4.0f, 7.5f);
                    verifyResort(builder, state, points, Float.NaN, Float.POSITIVE_INFINITY, 0);
                    cases += 2;
                }
            }
            System.out.printf("Quad scratch correctness: %d restored-state cases and one initial mesh build%n", cases);
            verifyAllocation(builder, baseline);
        } finally {
            builder.free();
        }
    }

    private static void verifyInitialBuild(TerrainBuilder builder) {
        builder.begin();
        TerrainBufferBuilder vertices = builder.getBufferBuilder(QuadFacing.UNDEFINED.ordinal());
        Vector3f[] points = points(257, new Random(19));
        for (Vector3f point : points) {
            vertices.ensureCapacity();
            for (int corner = 0; corner < 4; corner++) {
                vertices.vertex(point.x, point.y, point.z, -1, 0, 0, 0, 0);
            }
        }
        builder.setupQuadSortingPoints();
        builder.setupQuadSorting(1, 2, 3);
        verifyIndices(builder, points, 1, 2, 3);
        builder.clear();
    }

    private static Vector3f[] points(int count, Random random) {
        Vector3f[] points = new Vector3f[count];
        for (int i = 0; i < count; i++) {
            points[i] = i % 4 == 0
                    ? new Vector3f(1, 2, 3)
                    : new Vector3f(random.nextInt(16), random.nextInt(16), random.nextInt(16));
        }
        return points;
    }

    private static QuadSorter.SortState state(Vector3f[] points) {
        return new QuadSorter.SortState(points.length * 4, points, new float[points.length], new int[points.length], null);
    }

    private static void verifyResort(TerrainBuilder builder, QuadSorter.SortState state,
                                     Vector3f[] points, float x, float y, float z) {
        builder.begin();
        builder.restoreSortState(state);
        builder.setupQuadSorting(x, y, z);
        verifyIndices(builder, points, x, y, z);
        builder.reset();
    }

    private static void verifyIndices(TerrainBuilder builder, Vector3f[] points, float x, float y, float z) {
        int indexCount = points.length * QUAD_INDICES.length;
        // VertexFormat.IndexType.least selects from SHORT and INT based on the requested index count.
        int width = VertexFormat.IndexType.least(indexCount).bytes;
        long guardAddress = builder.indexBufferPtr + (long) indexCount * width;
        MemoryUtil.memSet(guardAddress, GUARD, Long.BYTES);
        TerrainBuilder.DrawState draw = builder.endDrawing();
        if (draw.indexCount() != indexCount || draw.indexType().bytes != width || draw.sequentialIndex()) {
            throw new AssertionError("Unexpected draw state at " + points.length + " quads");
        }
        Integer[] expected = new Integer[points.length];
        float[] distances = new float[points.length];
        for (int i = 0; i < points.length; i++) {
            expected[i] = i;
            float dx = points[i].x - x;
            float dy = points[i].y - y;
            float dz = points[i].z - z;
            distances[i] = dx * dx + dy * dy + dz * dz;
        }
        Arrays.sort(expected, (a, b) -> Float.compare(distances[b], distances[a]));
        long pointer = builder.indexBufferPtr;
        for (int quad : expected) {
            for (int vertex : QUAD_INDICES) {
                int actual = width == Short.BYTES
                        ? Short.toUnsignedInt(MemoryUtil.memGetShort(pointer))
                        : MemoryUtil.memGetInt(pointer);
                if (actual != quad * 4 + vertex) {
                    throw new AssertionError("Index mismatch at " + points.length + " quads, quad " + quad);
                }
                pointer += width;
            }
        }
        for (int i = 0; i < Long.BYTES; i++) {
            if (MemoryUtil.memGetByte(guardAddress + i) != GUARD) {
                throw new AssertionError("Index buffer guard overwritten");
            }
        }
    }

    private static void verifyAllocation(TerrainBuilder builder, boolean baseline) {
        ThreadMXBean mxBean = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        mxBean.setThreadAllocatedMemoryEnabled(true);
        long thread = Thread.currentThread().threadId();
        QuadSorter.SortState state = state(points(512, new Random(41381)));
        int iterations = 2000;
        runResorts(builder, state, iterations);
        long start = mxBean.getThreadAllocatedBytes(thread);
        runResorts(builder, state, iterations);
        long bytes = mxBean.getThreadAllocatedBytes(thread) - start;
        if (baseline && bytes < 6144L * iterations) {
            throw new AssertionError("Baseline allocation below three 512-element array payloads: " + bytes);
        }
        if (!baseline && (bytes < 0 || bytes > 256L * iterations)) {
            throw new AssertionError("Candidate exceeds 256 byte/call budget: " + bytes);
        }
        System.out.printf("Quad scratch allocation (%s): %.2f Java bytes per resort over %d calls (512 quads)%n",
                baseline ? "afe5442" : "candidate", (double) bytes / iterations, iterations);
    }

    private static void runResorts(TerrainBuilder builder, QuadSorter.SortState state, int iterations) {
        for (int i = 0; i < iterations; i++) {
            builder.begin();
            builder.restoreSortState(state);
            builder.setupQuadSorting(i % 17, 2, 3);
            builder.endDrawing();
            builder.reset();
        }
    }
}
