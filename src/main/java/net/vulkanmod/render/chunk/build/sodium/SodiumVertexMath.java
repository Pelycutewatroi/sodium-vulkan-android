package net.vulkanmod.render.chunk.build.sodium;

/**
 * Pure integer math that converts one Sodium CompactChunkVertex (20 bytes)
 * into one VulkanMod COMPRESSED_TERRAIN vertex (16 bytes).
 *
 * No LWJGL or Minecraft dependency, so the conversion can be checked on its own.
 *
 * Source layout (Sodium CompactChunkVertex, STRIDE 20):
 *   +0  int  position hi: 10 high bits of x, y, z (bits 0-9, 10-19, 20-29)
 *   +4  int  position lo: 10 low bits of x, y, z  (bits 0-9, 10-19, 20-29)
 *   +8  int  color (4 unorm bytes, read by the shader as RGBA)
 *   +12 int  texture: u in bits 0-15, v in bits 16-31; each is 15 bits + sign bit 15
 *   +16 int  light (block bits 0-7, sky bits 8-15) | material (16-23) | section (24-31)
 *
 * Destination layout (VulkanMod COMPRESSED_TERRAIN, 16 bytes):
 *   +0  short x, +2 short y, +4 short z   value = (local - 4) * 2048
 *   +6  short light                       sky in bits 8-15, block in bits 0-7
 *   +8  short u, +10 short v              unsigned, texcoord = value / 32768
 *   +12 int   color                       passed through unchanged
 *
 * Material and section bits are dropped: the VulkanMod terrain shader does not read them.
 */
public final class SodiumVertexMath {
    public static final int SRC_STRIDE = 20;
    public static final int DST_STRIDE = 16;

    private SodiumVertexMath() {
    }

    /**
     * Reads one 20-bit position axis. {@code shift} is 0 for x, 10 for y, 20 for z.
     */
    public static int axis20(int hi, int lo, int shift) {
        return (((hi >>> shift) & 0x3FF) << 10) | ((lo >>> shift) & 0x3FF);
    }

    /**
     * Converts a 20-bit Sodium position to VulkanMod's int16 position.
     *
     * Sodium: local = pos20 * 32 / 2^20 - 8
     * VulkanMod: value = local * 2048 - 8192 = pos20 / 16 - 24576
     *
     * Values outside the int16 range saturate. That happens only when local > 20 blocks,
     * which is far outside a section.
     */
    public static short positionToShort(int pos20) {
        int value = ((pos20 & 0xFFFFF) >>> 4) - 24576;
        return (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, value));
    }

    /**
     * Converts one 16-bit half of Sodium's texture word (15-bit value + sign bit) to VulkanMod's
     * unsigned short. The sign bit is dropped. The 15-bit value already contains Sodium's
     * 1-unit inward bias, so no decode is needed.
     */
    public static short uvToShort(int halfWord) {
        return (short) (halfWord & 0x7FFF);
    }

    /**
     * Passes Sodium's packed light through. Sodium's low 16 bits already match VulkanMod's
     * layout: block in bits 0-7 and sky in bits 8-15. The shader reads the high nibble of
     * each byte.
     */
    public static short lightToShort(int lightWord) {
        return (short) (lightWord & 0xFFFF);
    }
}
