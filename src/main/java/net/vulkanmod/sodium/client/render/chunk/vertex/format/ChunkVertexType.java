package net.vulkanmod.sodium.client.render.chunk.vertex.format;

/** GL-free contract: bytes per vertex and the encoder. The GL vertex format is not ported. */
public interface ChunkVertexType {
    int getStride();

    ChunkVertexEncoder getEncoder();
}
