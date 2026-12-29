package net.vulkanmod.render.util;

import java.util.Arrays;

/** Scratch owned exclusively by one terrain builder. Active length is independent of capacity. */
public final class QuadSortWorkspace {
    public static final int MAX_CACHED_QUADS = 4096;
    private float[] distances;
    private int[] order;
    private int[] support;
    private int[] keys;
    private int[] histogram;

    public void prepare(int count) {
        if (count < 0 || count > MAX_CACHED_QUADS) throw new IllegalArgumentException("quad count");
        if (distances == null || distances.length < count) {
            int capacity = Math.max(32, Integer.highestOneBit(Math.max(1, count - 1)) << 1);
            float[] newDistances = new float[capacity];
            int[] newOrder = new int[capacity];
            distances = newDistances;
            order = newOrder;
        }
    }

    public float[] distances() { return distances; }
    public int[] order() { return order; }

    /** Returns merge-sort scratch with capacity for the prepared active range. */
    public int[] support(int count) {
        if (count < 0 || distances == null || count > distances.length) throw new IllegalArgumentException("active quad count");
        if (support == null || support.length < count) support = new int[order.length];
        return support;
    }

    public void sort(int count) {
        if (count < 0 || distances == null || count > distances.length) throw new IllegalArgumentException("active quad count");
        if (count < 16) {
            SortUtil.mergeSort(order, distances, 0, count, null);
            return;
        }
        if (support == null || support.length < count) support = new int[order.length];
        if (count >= SortUtil.SODIUM_RADIX_MIN_QUADS && SortUtil.hasMixedOrder(distances, count) && tryRadix(count)) return;
        System.arraycopy(order, 0, support, 0, count);
        SortUtil.mergeSort(order, distances, 0, count, support);
    }

    private boolean tryRadix(int count) {
        try {
            if (keys == null || keys.length < count) keys = new int[order.length];
            if (histogram == null) histogram = new int[4 * 256];
        } catch (OutOfMemoryError oom) {
            keys = null;
            histogram = null;
            return false;
        }
        // Preserve the preconditions of the existing hybrid radix path, including Float.compare semantics.
        for (int i = 0; i < count; i++) {
            int bits = Float.floatToIntBits(distances[i]);
            if (order[i] != i || bits < 0) return false;
            keys[i] = Integer.MAX_VALUE ^ bits;
        }
        Arrays.fill(histogram, 0);
        for (int i = 0; i < count; i++) {
            int key = keys[i];
            histogram[key & 255]++;
            histogram[256 + ((key >>> 8) & 255)]++;
            histogram[512 + ((key >>> 16) & 255)]++;
            histogram[768 + (key >>> 24)]++;
        }
        for (int digit = 0; digit < 4; digit++) {
            int offset = digit << 8, sum = 0;
            for (int i = offset; i < offset + 256; i++) {
                int frequency = histogram[i];
                histogram[i] = sum;
                sum += frequency;
            }
        }
        int[] current = order, next = support;
        for (int digit = 0; digit < 4; digit++) {
            int offset = digit << 8, shift = digit << 3;
            for (int pos = 0; pos < count; pos++) {
                int index = current[pos];
                int bucket = offset + ((keys[index] >>> shift) & 255);
                next[histogram[bucket]++] = index;
            }
            int[] swap = current;
            current = next;
            next = swap;
        }
        // Four stable passes end in the original order array.
        return true;
    }
}
