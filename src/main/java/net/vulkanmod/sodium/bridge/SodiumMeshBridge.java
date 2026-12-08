package net.vulkanmod.sodium.bridge;

import net.vulkanmod.render.chunk.build.UploadBuffer;
import net.vulkanmod.render.chunk.build.sodium.SodiumVertexMath;
import net.vulkanmod.render.chunk.build.sodium.SodiumVertexRepacker;
import net.vulkanmod.render.chunk.cull.QuadFacing;
import net.vulkanmod.render.vertex.TerrainRenderType;
import net.vulkanmod.sodium.client.model.quad.properties.ModelQuadFacing;
import net.vulkanmod.sodium.client.render.chunk.compile.ChunkBuildOutput;
import net.vulkanmod.sodium.client.render.chunk.data.BuiltSectionMeshParts;
import net.vulkanmod.sodium.client.render.chunk.terrain.DefaultTerrainRenderPasses;
import net.vulkanmod.sodium.client.render.chunk.terrain.TerrainRenderPass;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.EnumMap;
import java.util.Map;

/**
 * Turns Sodium's finished chunk meshes into VulkanMod's UploadBuffer layout.
 *
 * Vertex data is copied into new memory and repacked from Sodium's 20-byte format to VulkanMod's
 * 16-byte format. The Sodium output is not needed after conversion, so the caller should destroy it
 * right away (ChunkBuildOutput.destroy frees the source NativeBuffers).
 *
 * Layout assumption (checked against ChunkBuildBuffers.createMesh): vertex segments are pairs of
 * (count, facing), and their order matches the order of the vertices in memory.
 */
public final class SodiumMeshBridge {
    private SodiumMeshBridge() {
    }

    public static EnumMap<TerrainRenderType, UploadBuffer> toUploads(ChunkBuildOutput output) {
        var result = new EnumMap<TerrainRenderType, UploadBuffer>(TerrainRenderType.class);

        for (Map.Entry<TerrainRenderPass, BuiltSectionMeshParts> entry : output.meshes.entrySet()) {
            result.put(toRenderType(entry.getKey()), toUpload(entry.getValue()));
        }

        return result;
    }

    public static UploadBuffer toUpload(BuiltSectionMeshParts parts) {
        ByteBuffer[] vertexBuffers = new ByteBuffer[QuadFacing.COUNT];
        int[] segments = parts.getVertexSegments();
        long srcBase = MemoryUtil.memAddress(parts.getVertexData().getDirectBuffer());

        int srcVertex = 0;
        int totalVertices = 0;

        for (int i = 0; i < segments.length; i += 2) {
            int count = segments[i];
            if (count == 0) {
                continue;
            }

            QuadFacing target = toQuadFacing(ModelQuadFacing.VALUES[segments[i + 1]]);
            if (vertexBuffers[target.ordinal()] != null) {
                throw new IllegalStateException("Sodium mesh has two segments for facing " + target);
            }

            ByteBuffer dst = MemoryUtil.memAlloc(count * SodiumVertexMath.DST_STRIDE);
            SodiumVertexRepacker.repackVertices(
                    srcBase + (long) srcVertex * SodiumVertexMath.SRC_STRIDE,
                    MemoryUtil.memAddress(dst),
                    count);

            vertexBuffers[target.ordinal()] = dst;
            srcVertex += count;
            totalVertices += count;
        }

        // Quads only: 4 vertices per quad, 6 indices per quad (auto index buffer).
        int indexCount = (totalVertices / 4) * 6;
        return new UploadBuffer(indexCount, vertexBuffers);
    }

    public static TerrainRenderType toRenderType(TerrainRenderPass pass) {
        if (pass == DefaultTerrainRenderPasses.SOLID) {
            return TerrainRenderType.SOLID;
        }
        if (pass == DefaultTerrainRenderPasses.CUTOUT) {
            return TerrainRenderType.CUTOUT;
        }
        if (pass == DefaultTerrainRenderPasses.TRANSLUCENT) {
            return TerrainRenderType.TRANSLUCENT;
        }
        throw new IllegalArgumentException("No VulkanMod render type for pass " + pass);
    }

    /** Sodium's unassigned quads (not aligned to an axis) go to VulkanMod's UNDEFINED bucket. */
    public static QuadFacing toQuadFacing(ModelQuadFacing facing) {
        return switch (facing) {
            case POS_X -> QuadFacing.X_POS;
            case POS_Y -> QuadFacing.Y_POS;
            case POS_Z -> QuadFacing.Z_POS;
            case NEG_X -> QuadFacing.X_NEG;
            case NEG_Y -> QuadFacing.Y_NEG;
            case NEG_Z -> QuadFacing.Z_NEG;
            case UNASSIGNED -> QuadFacing.UNDEFINED;
        };
    }
}
