package net.vulkanmod.render.chunk.build;

import net.minecraft.util.BitStorage;
import net.minecraft.util.SimpleBitStorage;
import net.minecraft.util.ZeroBitStorage;
import net.minecraft.world.level.chunk.Palette;
import java.util.Arrays;

/** Sequential palette decoding adapted from Sodium's SimpleBitStorage and ZeroBitStorage unpacking.
 * Writes directly into VulkanMod's existing 20x20x20 worker slice, without a second full section array. */
public final class PaletteCopy {
    private PaletteCopy() {}
    public static <T> void copy(BitStorage storage, Palette<T> palette, T[] out, int dstStart,
                                int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        final int width=20, plane=400;
        int rowLength=maxX-minX;
        if (storage instanceof ZeroBitStorage) {
            T value=palette.valueFor(0);
            for(int y=minY;y<maxY;y++) for(int z=minZ;z<maxZ;z++) {
                int dst=dstStart+(y-minY)*plane+(z-minZ)*width;
                Arrays.fill(out,dst,dst+rowLength,value);
            }
            return;
        }
        if (minX==0 && minY==0 && minZ==0 && maxX==16 && maxY==16 && maxZ==16
                && storage instanceof SimpleBitStorage && storage.getSize()==4096) {
            int bits=storage.getBits();
            int perWord=64/bits;
            long mask=(1L<<bits)-1;
            int idx=0, dst=dstStart;
            for(long packed:storage.getRaw()) {
                for(int j=0;j<perWord;j++) {
                    out[dst++]=palette.valueFor((int)(packed&mask));
                    packed >>>= bits;
                    if(++idx==4096) return;
                    if((idx&15)==0) {
                        dst+=width-16;
                        if((idx&255)==0) dst+=plane-16*width;
                    }
                }
            }
            return;
        }
        // Neighbor halo: no volatile container.data reload per block.
        for(int y=minY;y<maxY;y++) for(int z=minZ;z<maxZ;z++) {
            int src=(y<<8)|(z<<4)|minX;
            int dst=dstStart+(y-minY)*plane+(z-minZ)*width;
            for(int x=minX;x<maxX;x++) out[dst++]=palette.valueFor(storage.get(src++));
        }
    }
}
