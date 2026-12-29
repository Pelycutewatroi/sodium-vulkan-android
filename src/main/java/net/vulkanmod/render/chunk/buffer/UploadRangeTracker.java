package net.vulkanmod.render.chunk.buffer;

/** Conservative bounds of reads/writes since the last transfer memory dependency.
 * Distinct handles must have non-aliasing backing allocations. Only used on a single queue.
 * Bounding intervals may produce unnecessary barriers, never omit an intersecting access.
 */
public final class UploadRangeTracker {
    private static final int CAPACITY = 64;
    private final long[] handles = new long[CAPACITY];
    private final long[] readLo = new long[CAPACITY], readHi = new long[CAPACITY];
    private final long[] writeLo = new long[CAPACITY], writeHi = new long[CAPACITY];
    private int count;

    public boolean beforeCopy(long src, long srcOffset, long dst, long dstOffset, long size) {
        if (srcOffset < 0 || dstOffset < 0 || size <= 0 || srcOffset > Long.MAX_VALUE - size || dstOffset > Long.MAX_VALUE - size)
            throw new IllegalArgumentException("Invalid transfer range");
        long srcEnd = srcOffset + size, dstEnd = dstOffset + size;
        int si = -1, di = -1;
        for (int i = 0; i < count; i++) {
            long h = handles[i];
            if (h == src) si = i;
            if (h == dst) di = i;
            if (si >= 0 && di >= 0) break;
        }
        boolean barrier = (si >= 0 && overlaps(srcOffset, srcEnd, writeLo[si], writeHi[si]))
                || (di >= 0 && (overlaps(dstOffset, dstEnd, readLo[di], readHi[di])
                        || overlaps(dstOffset, dstEnd, writeLo[di], writeHi[di])))
                || count + (si < 0 ? 1 : 0) + (di < 0 && src != dst ? 1 : 0) > CAPACITY;
        if (barrier) {
            clear();
            si = di = -1;
        }
        if (si < 0) si = add(src);
        if (di < 0) di = src == dst ? si : add(dst);
        if (readHi[si] == 0) { readLo[si] = srcOffset; readHi[si] = srcEnd; }
        else { readLo[si] = Math.min(readLo[si], srcOffset); readHi[si] = Math.max(readHi[si], srcEnd); }
        if (writeHi[di] == 0) { writeLo[di] = dstOffset; writeHi[di] = dstEnd; }
        else { writeLo[di] = Math.min(writeLo[di], dstOffset); writeHi[di] = Math.max(writeHi[di], dstEnd); }
        return barrier;
    }
    private static boolean overlaps(long lo, long hi, long oldLo, long oldHi) {
        return oldHi != 0 && lo < oldHi && oldLo < hi;
    }
    private int add(long h) {
        int i = count++;
        handles[i] = h;
        readHi[i] = writeHi[i] = 0;
        return i;
    }
    public void clear() { count = 0; }
}
