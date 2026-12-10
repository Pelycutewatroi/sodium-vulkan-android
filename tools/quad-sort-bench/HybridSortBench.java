import java.util.*;
import net.vulkanmod.render.util.SortUtil;
public class HybridSortBench {
    static volatile long sink;
    static final String[] SHAPES={"random","grid-near","grid-far","water-plane","ties","ordered","reverse","mostly-ordered","runs","clusters","sparse-noise"};
    static float[] distances(int n,String kind,Random r) {
        float[] ds=new float[n];
        float cx=kind.equals("grid-far")?64+r.nextFloat()*64:r.nextFloat()*16;
        float cy=kind.equals("grid-far")?40+r.nextFloat()*32:r.nextFloat()*16;
        float cz=kind.equals("grid-far")?-64-r.nextFloat()*64:r.nextFloat()*16;
        for(int i=0;i<n;i++) {
            if(kind.equals("random")) {ds[i]=r.nextFloat()*1000;continue;}
            if(kind.equals("ties")) {ds[i]=r.nextInt(24);continue;}
            float x=(i%16)+0.5f,y=((i/256)%16)+0.5f,z=((i/16)%16)+0.5f;
            if(kind.equals("water-plane")) {y=8;z=(i/16)%16+0.5f;if(i%3==0)x+=0.25f;}
            if(i>=4096){y+=0.25f*(i/4096);x+=0.125f*(i/4096);}
            float dx=x-cx,dy=y-cy,dz=z-cz;ds[i]=dx*dx+dy*dy+dz*dz;
        }
        if(kind.equals("ordered")||kind.equals("reverse")||kind.equals("mostly-ordered")||kind.equals("sparse-noise")) {Arrays.sort(ds);if(!kind.equals("reverse"))for(int i=0;i<n/2;i++){float tmp=ds[i];ds[i]=ds[n-i-1];ds[n-i-1]=tmp;}}
        if(kind.equals("mostly-ordered")||kind.equals("sparse-noise")){int swaps=kind.equals("mostly-ordered")?Math.max(1,n/100):Math.max(1,n/1000);for(int i=0;i<swaps;i++){int x=r.nextInt(n),y=r.nextInt(n);float t=ds[x];ds[x]=ds[y];ds[y]=t;}}
        if(kind.equals("runs")){for(int i=0;i<n;i+=128){int end=Math.min(i+128,n);Arrays.sort(ds,i,end);if((i/128)%2==0)for(int k=i;k<(i+end)/2;k++){int q=end-1-(k-i);float t=ds[k];ds[k]=ds[q];ds[q]=t;}}}
        if(kind.equals("clusters")){for(int i=0;i<n;i++)ds[i]=(i/64)*100+r.nextFloat();}
        return ds;
    }
    static void reset(int[] p){for(int i=0;i<p.length;i++)p[i]=i;}
    static void sort(boolean radix,int[] p,float[] ds) {reset(p);if(radix)SortUtil.mergeSort(p,ds);else SortUtil.mergeSort(p,ds,0,p.length,null);}
    static void check(float[] ds) {int[] a=new int[ds.length],b=new int[ds.length];sort(false,a,ds);sort(true,b,ds);if(!Arrays.equals(a,b))throw new AssertionError("sort mismatch n="+ds.length);}
    static long sample(boolean rad,int[] p,float[][] data,long minNs) {
        long start=System.nanoTime();int ops=0;long sum=0;
        do {for(float[] d:data){sort(rad,p,d);sum+=p[p.length/2];ops++;}}while(System.nanoTime()-start<minNs);
        long elapsed=System.nanoTime()-start;sink+=sum;return elapsed/ops;
    }
    static long median(long[] a){Arrays.sort(a);return a[a.length/2];}
    public static void main(String[] args){
        long seed=Long.parseLong(args[0]);Random r=new Random(seed);int[] ns={64,512,1024,2048,4096,8192};
        long checks=0;
        for(int n:ns)for(String s:SHAPES)for(int k=0;k<32;k++){check(distances(n,s,r));checks++;}
        for(int i=0;i<1000;i++){int n=r.nextInt(3000);float[] ds=distances(n,"random",r);if(n>5){ds[0]=Float.NaN;ds[1]=Float.POSITIVE_INFINITY;ds[2]=0f;ds[3]=-0f;ds[4]=-1f;}check(ds);checks++;}
        for(int i=0;i<1000;i++){int n=2048+r.nextInt(2048);float[] ds=distances(n,"ties",r);int[] a=new int[n],b=new int[n];reset(a);for(int j=n-1;j>0;j--){int k=r.nextInt(j+1);int t=a[j];a[j]=a[k];a[k]=t;}System.arraycopy(a,0,b,0,n);SortUtil.mergeSort(a,ds,0,n,null);SortUtil.mergeSort(b,ds);if(!Arrays.equals(a,b))throw new AssertionError("arbitrary permutation mismatch");checks++;}
        System.out.println("CORRECTNESS_CASES="+checks+" PASS");
        if(args.length > 1 && args[1].equals("--check-only")) return;
        for(int k=0;k<5;k++){float[][] ds=new float[16][];for(int j=0;j<ds.length;j++)ds[j]=distances(2048,"random",r);int[] p=new int[2048];sample(false,p,ds,100_000_000L);sample(true,p,ds,100_000_000L);}
        System.out.println("n,shape,merge_ns,hybrid_ns,ratio");
        for(int n:ns){for(String s:SHAPES){int[] p=new int[n];float[][] ds=new float[12][];for(int j=0;j<ds.length;j++)ds[j]=distances(n,s,r);long[] a=new long[5],b=new long[5];for(int k=0;k<5;k++){if((k&1)==0){a[k]=sample(false,p,ds,10_000_000L);b[k]=sample(true,p,ds,10_000_000L);}else{b[k]=sample(true,p,ds,10_000_000L);a[k]=sample(false,p,ds,10_000_000L);}}long aa=median(a),bb=median(b);System.out.printf(Locale.ROOT,"%d,%s,%d,%d,%.4f%n",n,s,aa,bb,(double)aa/bb);}}
        System.out.println("SINK="+sink);
    }
}
