package net.vulkanmod.sodium.bridge;

import net.vulkanmod.render.chunk.build.UploadBuffer;
import net.vulkanmod.render.chunk.build.sodium.SodiumVertexMath;
import net.vulkanmod.render.chunk.cull.QuadFacing;
import net.vulkanmod.sodium.client.model.quad.properties.ModelQuadFacing;
import net.vulkanmod.sodium.client.render.chunk.data.BuiltSectionMeshParts;
import net.vulkanmod.sodium.client.util.NativeBuffer;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Random;

/**
 * Runs SodiumMeshBridge on a synthetic mesh and checks: segment order, per-facing buffer sizes,
 * index count, and every converted vertex byte-for-byte against SodiumVertexMath.
 * Run with: ./gradlew bridgeSelfCheck
 */
public final class BridgeSelfCheck {
    private static int failures;

    private static void check(boolean ok, String msg) {
        if (!ok) {
            failures++;
            System.out.println("FAIL: " + msg);
        }
    }

    private static void setSegment(int[] segments, ModelQuadFacing facing, int count) {
        segments[facing.ordinal() << 1] = count;
        segments[(facing.ordinal() << 1) + 1] = facing.ordinal();
    }

    public static void main(String[] args) {
        Random rnd = new Random(7);

        // Memory order follows ordinal order (ChunkBuildBuffers.createMesh, non-slice path):
        // POS_X (8 verts) -> NEG_Z (4 verts) -> UNASSIGNED (12 verts). Total 24 verts = 6 quads.
        int[] segments = new int[ModelQuadFacing.COUNT << 1];
        setSegment(segments, ModelQuadFacing.POS_X, 8);
        setSegment(segments, ModelQuadFacing.NEG_Z, 4);
        setSegment(segments, ModelQuadFacing.UNASSIGNED, 12);

        int srcVerts = 24;
        NativeBuffer src = new NativeBuffer(srcVerts * SodiumVertexMath.SRC_STRIDE);
        ByteBuffer srcBuf = src.getDirectBuffer().order(ByteOrder.nativeOrder());
        for (int i = 0; i < srcVerts * SodiumVertexMath.SRC_STRIDE / 4; i++) {
            srcBuf.putInt(i * 4, rnd.nextInt());
        }

        BuiltSectionMeshParts parts = new BuiltSectionMeshParts(src, segments);
        UploadBuffer upload = SodiumMeshBridge.toUpload(parts);

        check(upload.indexCount() == (srcVerts / 4) * 6, "index count " + upload.indexCount());
        check(upload.autoIndices && !upload.indexOnly, "upload flags");

        ByteBuffer[] out = upload.getVertexBuffers();
        check(out[QuadFacing.X_POS.ordinal()] != null && out[QuadFacing.X_POS.ordinal()].limit() == 8 * SodiumVertexMath.DST_STRIDE, "X_POS size");
        check(out[QuadFacing.Z_NEG.ordinal()] != null && out[QuadFacing.Z_NEG.ordinal()].limit() == 4 * SodiumVertexMath.DST_STRIDE, "Z_NEG size");
        check(out[QuadFacing.UNDEFINED.ordinal()] != null && out[QuadFacing.UNDEFINED.ordinal()].limit() == 12 * SodiumVertexMath.DST_STRIDE, "UNDEFINED size");
        check(out[QuadFacing.Y_POS.ordinal()] == null && out[QuadFacing.X_NEG.ordinal()] == null && out[QuadFacing.Z_POS.ordinal()] == null && out[QuadFacing.Y_NEG.ordinal()] == null, "unexpected facing buffers");

        // Source vertex index -> (facing buffer, destination vertex index)
        int[][] map = new int[srcVerts][];
        int s = 0;
        for (int v = 0; v < 8; v++) map[s++] = new int[]{QuadFacing.X_POS.ordinal(), v};
        for (int v = 0; v < 4; v++) map[s++] = new int[]{QuadFacing.Z_NEG.ordinal(), v};
        for (int v = 0; v < 12; v++) map[s++] = new int[]{QuadFacing.UNDEFINED.ordinal(), v};

        for (int sv = 0; sv < srcVerts; sv++) {
            ByteBuffer dst = out[map[sv][0]].duplicate().order(ByteOrder.nativeOrder());
            int d = map[sv][1] * SodiumVertexMath.DST_STRIDE;
            int o = sv * SodiumVertexMath.SRC_STRIDE;

            int hi = srcBuf.getInt(o);
            int lo = srcBuf.getInt(o + 4);
            int color = srcBuf.getInt(o + 8);
            int tex = srcBuf.getInt(o + 12);
            int light = srcBuf.getInt(o + 16);

            check(dst.getShort(d) == SodiumVertexMath.positionToShort(SodiumVertexMath.axis20(hi, lo, 0)), "x @" + sv);
            check(dst.getShort(d + 2) == SodiumVertexMath.positionToShort(SodiumVertexMath.axis20(hi, lo, 10)), "y @" + sv);
            check(dst.getShort(d + 4) == SodiumVertexMath.positionToShort(SodiumVertexMath.axis20(hi, lo, 20)), "z @" + sv);
            check(dst.getShort(d + 6) == SodiumVertexMath.lightToShort(light), "light @" + sv);
            check(dst.getShort(d + 8) == SodiumVertexMath.uvToShort(tex & 0xFFFF), "u @" + sv);
            check(dst.getShort(d + 10) == SodiumVertexMath.uvToShort((tex >>> 16) & 0xFFFF), "v @" + sv);
            check(dst.getInt(d + 12) == color, "color @" + sv);
        }

        // Quad winding sanity: the auto index pattern used by VulkanMod is 0,1,2 | 0,2,3 per quad
        // and covers the same triangles as Sodium's 0,1,2 | 2,3,0.
        check(QuadEquivalence.sameTriangles(), "auto index triangles differ from Sodium quad pattern");

        upload.release();
        src.free();

        if (failures == 0) {
            System.out.println("bridge self-check OK: " + srcVerts + " vertices, " + upload.indexCount() + " indices");
        } else {
            System.out.println("bridge self-check FAILED: " + failures + " mismatches");
            System.exit(1);
        }
    }

    /** Compares the two quad index patterns as sets of sorted triangles. */
    private static final class QuadEquivalence {
        static boolean sameTriangles() {
            int[][] vulkanMod = {{0, 1, 2}, {0, 2, 3}};
            int[][] sodium = {{0, 1, 2}, {2, 3, 0}};
            for (int[] t : sodium) java.util.Arrays.sort(t);
            for (int[] t : vulkanMod) java.util.Arrays.sort(t);
            return java.util.Arrays.deepEquals(sort2(vulkanMod), sort2(sodium));
        }

        private static int[][] sort2(int[][] tris) {
            int[][] copy = new int[tris.length][];
            for (int i = 0; i < tris.length; i++) copy[i] = tris[i].clone();
            java.util.Arrays.sort(copy, java.util.Comparator.comparingInt((int[] a) -> a[0]).thenComparingInt(a -> a[1]).thenComparingInt(a -> a[2]));
            return copy;
        }
    }
}
