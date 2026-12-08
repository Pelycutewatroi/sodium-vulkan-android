package net.vulkanmod.sodium.client.render.chunk.region;

import net.vulkanmod.sodium.client.render.chunk.RenderSection;
import net.vulkanmod.sodium.client.render.chunk.lists.ChunkRenderList;
import net.vulkanmod.sodium.client.render.chunk.terrain.DefaultTerrainRenderPasses;

/**
 * Region coordinates and section slots. The GL buffer arena of the original class is not ported:
 * VulkanMod owns GPU memory. Constants match the original.
 */
public class RenderRegion {
    /** Vertex stride of CompactChunkVertex (Sodium's source format). */
    private static final int SOURCE_VERTEX_STRIDE = 20;

    public static final int SECTION_VERTEX_COUNT_ESTIMATE = 756;
    public static final int SECTION_INDEX_COUNT_ESTIMATE = (SECTION_VERTEX_COUNT_ESTIMATE / DefaultTerrainRenderPasses.ALL.length / 4) * 6;
    public static final int SECTION_BUFFER_ESTIMATE = SECTION_VERTEX_COUNT_ESTIMATE * SOURCE_VERTEX_STRIDE + SECTION_INDEX_COUNT_ESTIMATE * Integer.BYTES;

    public static final int REGION_WIDTH = 8;
    public static final int REGION_HEIGHT = 4;
    public static final int REGION_LENGTH = 8;

    public static final int REGION_WIDTH_M = REGION_WIDTH - 1;
    public static final int REGION_HEIGHT_M = REGION_HEIGHT - 1;
    public static final int REGION_LENGTH_M = REGION_LENGTH - 1;

    public static final int REGION_WIDTH_SH = Integer.bitCount(REGION_WIDTH_M);
    public static final int REGION_HEIGHT_SH = Integer.bitCount(REGION_HEIGHT_M);
    public static final int REGION_LENGTH_SH = Integer.bitCount(REGION_LENGTH_M);

    public static final int REGION_SIZE = REGION_WIDTH * REGION_HEIGHT * REGION_LENGTH;

    private final int x;
    private final int y;
    private final int z;
    private final long creationTime;
    private final RenderSection[] sections = new RenderSection[REGION_SIZE];
    private final ChunkRenderList renderList = new ChunkRenderList(this);

    public RenderRegion(int x, int y, int z) {
        this.x = x;
        this.y = y;
        this.z = z;
        this.creationTime = System.nanoTime();
    }

    public static long key(int x, int y, int z) {
        return ((long) x & 0x3FFFFF) | (((long) y & 0x3FFFFF) << 22) | (((long) z & 0x3FFFFF) << 44);
    }

    public int getX() {
        return this.x;
    }

    public int getY() {
        return this.y;
    }

    public int getZ() {
        return this.z;
    }

    public long getCreationTime() {
        return this.creationTime;
    }

    public int getChunkX() {
        return this.x << REGION_WIDTH_SH;
    }

    public int getChunkY() {
        return this.y << REGION_HEIGHT_SH;
    }

    public int getChunkZ() {
        return this.z << REGION_LENGTH_SH;
    }

    public int getOriginX() {
        return this.getChunkX() << 4;
    }

    public int getOriginY() {
        return this.getChunkY() << 4;
    }

    public int getOriginZ() {
        return this.getChunkZ() << 4;
    }

    public RenderSection[] getSections() {
        return this.sections;
    }

    public ChunkRenderList getRenderList() {
        return this.renderList;
    }

    /** The original cleared cached GL draw batches. Nothing to clear here. */
    public void clearAllCachedBatches() {
    }
}
