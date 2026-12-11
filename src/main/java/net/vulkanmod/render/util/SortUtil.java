package net.vulkanmod.render.util;

import it.unimi.dsi.fastutil.ints.IntComparator;
import net.vulkanmod.sodium.client.util.sorting.RadixSort;

public class SortUtil {

    // ARM64 crossover measured against the original stable merge sort. Small or
    // largely monotone inputs stay on the existing algorithm.
    static final int SODIUM_RADIX_MIN_QUADS = 2048;

    public static void mergeSort(int[] a, float[] distances) {
        if (a.length >= SODIUM_RADIX_MIN_QUADS && a.length == distances.length
                && hasMixedOrder(distances) && trySodiumRadix(a, distances)) {
            return;
        }
        mergeSort(a, distances, 0, a.length, null);
    }

    private static boolean hasMixedOrder(float[] distances) {
        return hasMixedOrder(distances, distances.length);
    }

    static boolean hasMixedOrder(float[] distances, int count) {
        // Inspect eight short windows and coarse comparisons. Merge sort exploits
        // ordered runs, so a radix pass is not worthwhile on mostly ordered data.
        int localUp = 0, localDown = 0;
        int coarseUp = 0, coarseDown = 0;
        int stride = (count - 9) / 8;
        for (int block = 0; block < 8; block++) {
            int start = block * stride + stride / 2;
            for (int j = 0; j < 8; j++) {
                float a = distances[start + j];
                float b = distances[start + j + 1];
                if (a < b) localUp++;
                if (a > b) localDown++;
            }
        }
        int step = (count - 1) / 32;
        for (int i = 0; i < 32; i++) {
            float a = distances[i * step];
            float b = distances[(i + 1) * step];
            if (a < b) coarseUp++;
            if (a > b) coarseDown++;
        }
        return localUp >= 8 && localDown >= 8 && coarseUp >= 4 && coarseDown >= 4;
    }

    private static boolean trySodiumRadix(int[] indices, float[] distances) {
        int[] keys;
        try {
            keys = new int[distances.length];
        } catch (OutOfMemoryError oom) {
            return false;
        }
        for (int i = 0; i < keys.length; i++) {
            // QuadSorter supplies the identity permutation and squared distances.
            // Other callers retain the exact stable Float.compare merge semantics.
            int bits = Float.floatToIntBits(distances[i]);
            if (indices[i] != i || bits < 0) return false;
            keys[i] = Integer.MAX_VALUE ^ bits;
        }
        RadixSort.sortIndirect(indices, keys, true);
        return true;
    }

    public static void mergeSort(int[] indices, float[] distances, int from, int to, int[] supp) {
        int len = to - from;
        if (len < 16) {
            insertionSort(indices, distances, from, to);
        } else {
            if (supp == null) {
                supp = java.util.Arrays.copyOf(indices, to);
            }

            int mid = from + to >>> 1;
            mergeSort(supp, distances, from, mid, indices);
            mergeSort(supp, distances, mid, to, indices);

            if (Float.compare(distances[supp[mid]], distances[supp[mid - 1]]) <= 0) {
                System.arraycopy(supp, from, indices, from, len);
            }
            else {
                int i = from;
                int p = from;

                for(int q = mid; i < to; ++i) {
                    if (q < to && (p >= mid || Float.compare(distances[supp[q]],  distances[supp[p]]) > 0)) {
                        indices[i] = supp[q++];
                    } else {
                        indices[i] = supp[p++];
                    }
                }

            }
        }
    }

    public static void quickSort(int[] a, float[] distances) {
        quickSort(a, distances, 0, a.length);
    }

    public static void quickSort(int[] is, float[] distances, int from, int to) {
        int len = to - from;
        if (len < 16) {
//            selectionSort(is, from, to, comp);
            insertionSort(is, distances, from, to);
        } else {
            int m = from + len / 2;
            int l = from;
            int n = to - 1;
            int v;

            int ab = Float.compare(distances[is[l]], distances[is[m]]);
            int ac = Float.compare(distances[is[l]], distances[is[n]]);
            int bc = Float.compare(distances[is[m]], distances[is[n]]);
            m = ab < 0 ? (bc < 0 ? m : (ac < 0 ? n : l)) : (bc > 0 ? m : (ac > 0 ? n : l));

            v = is[m];
            int a = from;
            int b = from;
            int c = to - 1;
            int d = c;

            swap(is, m, d);
            float mValue = distances[v];
            while(true) {

                while(b < c) {
                    if(Float.compare(distances[is[b]], mValue) > 0) {
                        while(b < c) {
                            if(Float.compare(distances[is[c]], mValue) < 0) {
                                swap(is, b, c);
                                b++;
                                c--;
                                break;
                            }
                            else {
                                c--;
                            }
                        }
                    }
                    else {
                        b++;
                    }
                }

                swap(is, d, b);

                if(b - a > 1)
                    quickSort(is, distances, a, b);

                if(d - b > 1)
                    quickSort(is, distances, b, d);

                return;
            }

        }
    }

    private static void insertionSort(int[] is, float[] distances, int from, int to) {
        int i = from;

        while(true) {
            ++i;
            if (i >= to) {
                return;
            }

            int t = is[i];
            int j = i;

            for(int u = is[i - 1]; Float.compare(distances[u], distances[t]) < 0; u = is[j - 1]) {
                is[j] = u;
                if (from == j - 1) {
                    --j;
                    break;
                }

                --j;
            }

            is[j] = t;
        }
    }

    public static void swap(int[] x, int a, int b, int n) {
        for(int i = 0; i < n; ++b, ++i, ++a) {
            swap(x, a, b);
        }

    }

    public static void swap(int[] x, int a, int b) {
        int t = x[a];
        x[a] = x[b];
        x[b] = t;
    }

    private static int med3(int[] x, int a, int b, int c, IntComparator comp) {
        int ab = comp.compare(x[a], x[b]);
        int ac = comp.compare(x[a], x[c]);
        int bc = comp.compare(x[b], x[c]);
        return ab < 0 ? (bc < 0 ? b : (ac < 0 ? c : a)) : (bc > 0 ? b : (ac > 0 ? c : a));
    }
}
