import net.vulkanmod.render.chunk.build.sodium.SodiumVertexMath;
import java.util.Random;

/**
 * Checks SodiumVertexMath against replicas of Sodium's CompactChunkVertex encoder.
 * Build and run: see tools/vertex-harness/run.sh
 */
public class VertexMathHarness {
    static int failures = 0;

    static void check(boolean ok, String msg) {
        if (!ok) {
            failures++;
            System.out.println("FAIL: " + msg);
        }
    }

    // --- replicas of Sodium's encoder (CompactChunkVertex.getEncoder) ---
    static int sodiumQuantizePos(float v) {
        float normalized = (8.0f + v) / 32.0f;
        return ((int) (normalized * (1 << 20))) & 0xFFFFF;
    }

    static int sodiumPackHi(int x, int y, int z) {
        return ((x >>> 10) & 0x3FF) | (((y >>> 10) & 0x3FF) << 10) | (((z >>> 10) & 0x3FF) << 20);
    }

    static int sodiumPackLo(int x, int y, int z) {
        return (x & 0x3FF) | ((y & 0x3FF) << 10) | ((z & 0x3FF) << 20);
    }

    static int sodiumEncodeTexture(float center, float x) {
        int bias = (x < center) ? 1 : -1;
        int quantized = Math.round(x * 32768f) + bias;
        return (quantized & 0x7FFF) | ((bias >>> 31) << 15);
    }

    static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    static int sodiumEncodeLight(int raw) {
        int sky = clamp(((raw >>> 16) & 0xFF) + 8, 8, 248);
        int block = clamp((raw & 0xFF) + 8, 8, 248);
        return (block << 0) | (sky << 8);
    }

    public static void main(String[] args) {
        Random rnd = new Random(1);

        // 1. Position: round trip and VulkanMod encoding within 2 units
        for (int i = 0; i < 200000; i++) {
            float v = -8f + rnd.nextFloat() * 28f; // local range covered by Sodium's 32-block window
            int x = sodiumQuantizePos(v);
            int y = sodiumQuantizePos(-8f + rnd.nextFloat() * 28f);
            int z = sodiumQuantizePos(-8f + rnd.nextFloat() * 28f);
            int hi = sodiumPackHi(x, y, z);
            int lo = sodiumPackLo(x, y, z);
            check(SodiumVertexMath.axis20(hi, lo, 0) == x, "axis20 x round trip");
            check(SodiumVertexMath.axis20(hi, lo, 10) == y, "axis20 y round trip");
            check(SodiumVertexMath.axis20(hi, lo, 20) == z, "axis20 z round trip");

            double local = (double) x * 32.0 / (1 << 20) - 8.0;
            if (local <= 20.0) {
                double expected = (local - 4.0) * 2048.0;
                int got = SodiumVertexMath.positionToShort(x);
                check(Math.abs(got - expected) <= 2.0, "position mismatch local=" + local + " got=" + got + " exp=" + expected);
            }
        }
        check(SodiumVertexMath.positionToShort(0xFFFFF) == Short.MAX_VALUE, "position saturates at high end");
        check(SodiumVertexMath.positionToShort(0) == (short) -24576, "position at local=-8 is -24576");

        // 2. Light: nibbles the VulkanMod shader reads (sky = bits 12-15, block = bits 4-7)
        for (int raw = 0; raw < 256 * 256; raw += 37) {
            int light16 = sodiumEncodeLight(raw);
            short s = SodiumVertexMath.lightToShort(light16);
            int block = light16 & 0xFF;
            int sky = (light16 >>> 8) & 0xFF;
            check(((s >>> 4) & 0xF) == (block >>> 4), "block nibble raw=" + raw);
            check(((s >>> 12) & 0xF) == (sky >>> 4), "sky nibble raw=" + raw);
        }

        // 3. Texture: 15-bit value with sign dropped stays within 1 unit of x * 32768
        for (int i = 0; i <= 100000; i++) {
            float x = i / 100000f;
            float center = 0.5f;
            int packed = sodiumEncodeTexture(center, x);
            short s = SodiumVertexMath.uvToShort(packed & 0xFFFF);
            check((s & 0xFFFF) < 32768, "uv must fit 15 bits");
            check(Math.abs((s & 0xFFFF) - x * 32768f) <= 1.5f, "uv mismatch x=" + x + " got=" + (s & 0xFFFF));
        }

        System.out.println(failures == 0 ? "ALL CHECKS PASSED" : ("FAILURES: " + failures));
        System.exit(failures == 0 ? 0 : 1);
    }
}
