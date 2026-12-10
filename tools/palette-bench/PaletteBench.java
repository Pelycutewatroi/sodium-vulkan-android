import net.minecraft.core.IdMapper;
import net.minecraft.world.level.chunk.*;
import net.minecraft.util.BitStorage;
import net.vulkanmod.render.chunk.build.PaletteCopy;
import java.lang.reflect.*;
import java.util.*;

public class PaletteBench {
    static final int EDGE=20;
    static final Field DATA;
    static final Method STORAGE,PALETTE;
    static volatile long sink;
    static final Object[] BLOCKS=new Object[4096];
    static final Strategy<Object> STRATEGY;
    static {
        try {
            DATA=PalettedContainer.class.getDeclaredField("data");DATA.setAccessible(true);
            Class<?> type=DATA.getType();STORAGE=type.getDeclaredMethod("storage");PALETTE=type.getDeclaredMethod("palette");STORAGE.setAccessible(true);PALETTE.setAccessible(true);
            IdMapper<Object> id=new IdMapper<>();for(int i=0;i<BLOCKS.length;i++){BLOCKS[i]=new Object();id.add(BLOCKS[i]);}
            STRATEGY=Strategy.createForBlockStates(id);
        }catch(Exception ex){throw new ExceptionInInitializerError(ex);}
    }
    record Range(int x,int y,int z,int x1,int y1,int z1,int start){}
    static final Range[] RANGES=new Range[27];
    static {for(int sy=0;sy<3;sy++)for(int sz=0;sz<3;sz++)for(int sx=0;sx<3;sx++){
        int x=sx==0?14:0,y=sy==0?14:0,z=sz==0?14:0;
        int x1=sx==2?2:16,y1=sy==2?2:16,z1=sz==2?2:16;
        int dx=sx==0?0:sx==1?2:18,dy=sy==0?0:sy==1?2:18,dz=sz==0?0:sz==1?2:18;
        RANGES[sy*9+sz*3+sx]=new Range(x,y,z,x1,y1,z1,(dy*20+dz)*20+dx);
    }}
    static PalettedContainer<Object> make(int count,String shape,Random r) {
        PalettedContainer<Object> c=new PalettedContainer<>(BLOCKS[0],STRATEGY);
        if(count==1)return c;
        for(int i=0;i<4096;i++){
            int x=i&15,z=(i>>4)&15,y=i>>8;
            int k=switch(shape){case "layers" -> (i/256 + (x+z)%3)%count;case "mostly-solid" -> r.nextInt(20)==0?r.nextInt(count):0;default -> r.nextInt(count);};
            if(i<count)k=i;
            c.set(x,y,z,BLOCKS[k]);
        }
        return c;
    }
    @SuppressWarnings("unchecked") static PalettedContainer<Object>[] fixture(int count,String shape,Random r) {
        var a=(PalettedContainer<Object>[])new PalettedContainer<?>[27];
        for(int i=0;i<a.length;i++){
            if(shape.equals("sparse-neighbors")&&i!=13&&r.nextInt(4)!=0)continue;
            a[i]=make(count,shape,r);
        }return a;
    }
    static void old(PalettedContainer<Object> c,Object[] out,Range q){
        for(int y=q.y;y<q.y1;y++)for(int z=q.z;z<q.z1;z++)for(int x=q.x;x<q.x1;x++)
            out[q.start+(y-q.y)*400+(z-q.z)*20+x-q.x]=c.get(x,y,z);
    }
    @SuppressWarnings("unchecked") static void newer(PalettedContainer<Object> c,Object[] out,Range q){
        try{Object d=DATA.get(c);PaletteCopy.copy((BitStorage)STORAGE.invoke(d),(Palette<Object>)PALETTE.invoke(d),out,q.start,q.x,q.y,q.z,q.x1,q.y1,q.z1);}catch(ReflectiveOperationException ex){throw new RuntimeException(ex);}
    }
    static void region(boolean fast,PalettedContainer<Object>[] input,Object[] out){Arrays.fill(out,BLOCKS[0]);for(int i=0;i<27;i++)if(input[i]!=null){if(fast)newer(input[i],out,RANGES[i]);else old(input[i],out,RANGES[i]);}}
    static void check(PalettedContainer<Object>[] input){Object[] a=new Object[8000],b=new Object[8000];region(false,input,a);region(true,input,b);for(int i=0;i<8000;i++)if(a[i]!=b[i])throw new AssertionError("region mismatch at "+i);}
    static long sample(boolean fast,PalettedContainer<Object>[][] data,Object[] out,boolean center,long dur){long start=System.nanoTime(),sum=0;int n=0;do{for(var a:data){if(center){if(fast)newer(a[13],out,RANGES[13]);else old(a[13],out,RANGES[13]);}else region(fast,a,out);sum+=System.identityHashCode(out[842+(n&15)]);n++;}}while(System.nanoTime()-start<dur);long elapsed=System.nanoTime()-start;sink+=sum;return elapsed/n;}
    static long median(long[] a){Arrays.sort(a);return a[a.length/2];}
    public static void main(String[] args){Random r=new Random(Long.parseLong(args[0]));int checks=0;int[] ns={1,2,8,16,32,128,256,512,1024};String[] shapes={"random","layers","mostly-solid","sparse-neighbors"};
        for(int n:ns)for(String s:shapes)for(int j=0;j<5;j++){check(fixture(n,s,r));checks++;}
        System.out.println("REAL_MC_PALETTE_REGION_CASES="+checks+" PASS");
        if(args.length>1&&args[1].equals("--check-only"))return;
        @SuppressWarnings("unchecked") PalettedContainer<Object>[][] data=new PalettedContainer[6][];Object[] out=new Object[8000];
        for(int j=0;j<data.length;j++)data[j]=fixture(8,"random",r);
        for(int j=0;j<4;j++){sample(false,data,out,false,100_000_000);sample(true,data,out,false,100_000_000);}
        System.out.println("palette,shape,scope,old_ns,new_ns,ratio");
        for(int n:ns)for(String s:shapes){for(int j=0;j<data.length;j++)data[j]=fixture(n,s,r);for(boolean center:new boolean[]{true,false}){long[] a=new long[5],b=new long[5];for(int j=0;j<a.length;j++){if((j&1)==0){a[j]=sample(false,data,out,center,12_000_000);b[j]=sample(true,data,out,center,12_000_000);}else{b[j]=sample(true,data,out,center,12_000_000);a[j]=sample(false,data,out,center,12_000_000);}}long x=median(a),y=median(b);System.out.printf(Locale.ROOT,"%d,%s,%s,%d,%d,%.4f%n",n,s,center?"center":"region",x,y,(double)x/y);}}
        System.out.println("SINK="+sink);
    }
}
