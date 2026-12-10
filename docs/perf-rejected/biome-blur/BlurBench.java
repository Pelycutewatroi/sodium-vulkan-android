import net.vulkanmod.render.chunk.build.color.BoxBlur;
import net.vulkanmod.render.chunk.build.color.BaselineBoxBlur;
import java.util.*;
public class BlurBench {
    static volatile long sink;
    static final String[] SHAPES = {"random", "biome-border", "smooth", "stripes", "homogeneous"};
    static int[] create(int dim, String shape, Random r) {
        int[] v = new int[dim*dim];
        int cut = r.nextInt(dim), col0=r.nextInt(1<<24), col1=r.nextInt(1<<24);
        for(int i=0;i<v.length;i++){
            int x=i%dim,z=i/dim;
            int c=switch(shape){
                case "random" -> r.nextInt(1<<24);
                case "biome-border" -> x+z/3>cut ? col0:col1;
                case "smooth" -> ((32+(x*3+z*2)%128)<<16)|((96+(x+z*3)%128)<<8)|(32+(z*4)%160);
                case "stripes" -> ((x/4+z/6)&1)==0?col0:col1;
                default -> col0;
            };v[i]=0xff000000|c;
        }return v;
    }
    static void check(int width,int r,int[] input,int[] scratch){
        int[] a=input.clone(),b=input.clone(),t1=scratch.clone(),t2=scratch.clone();
        BaselineBoxBlur.blur(a,t1,width,r);BoxBlur.blur(b,t2,width,r);
        if(!Arrays.equals(a,b)||!Arrays.equals(t1,t2))throw new AssertionError("Mismatch width="+width+" radius="+r);
    }
    static long run(boolean fast,int[][] data,int[] src,int[] tmp,int width,int radius,long ns){
        long start=System.nanoTime(),sum=0;int n=0;
        do{for(int[] orig:data){System.arraycopy(orig,0,src,0,src.length);
            if(fast)BoxBlur.blur(src,tmp,width,radius);else BaselineBoxBlur.blur(src,tmp,width,radius);
            sum+=src[(radius+width/2)*(width+radius*2)+radius+width/2];n++;
        }}while(System.nanoTime()-start<ns);
        long elapsed=System.nanoTime()-start;sink+=sum;return elapsed/n;
    }
    static long median(long[] a){Arrays.sort(a);return a[a.length/2];}
    public static void main(String[] args){
        Random r=new Random(Long.parseLong(args[0]));long arithmetic=0,arrays=0;
        for(int div=1;div<=255;div++){int mult=((1<<24)+div-1)/div;for(int v=0;v<=255*div;v++){if((v*mult>>>24)!=v/div)throw new AssertionError("arithmetic");arithmetic++;}}
        for(int radius=0;radius<=127;radius++)for(int width:new int[]{1,4,16,31}){
            int dim=width+radius*2;int[] a=new int[dim*dim],tmp=new int[a.length];for(int i=0;i<a.length;i++){a[i]=r.nextInt();tmp[i]=r.nextInt();}check(width,radius,a,tmp);arrays++;
        }
        for(int radius=0;radius<=7;radius++)for(String shape:SHAPES)for(int k=0;k<100;k++){int dim=16+radius*2;int[] a=create(dim,shape,r),tmp=new int[a.length];for(int i=0;i<tmp.length;i++)tmp[i]=r.nextInt();check(16,radius,a,tmp);arrays++;}
        // Out-of-range fallback.
        for(int radius:new int[]{128,200}){int dim=2*radius+1;check(1,radius,create(dim,"random",r),new int[dim*dim]);arrays++;}
        System.out.printf("ARITHMETIC=%d ARRAY_CASES=%d PASS%n",arithmetic,arrays);
        if(args.length>1&&args[1].equals("--check-only"))return;
        for(int k=0;k<4;k++){int[][] data=new int[16][];for(int i=0;i<data.length;i++)data[i]=create(26,"random",r);int[] a=new int[676],b=new int[676];run(false,data,a,b,16,5,100_000_000);run(true,data,a,b,16,5,100_000_000);}
        System.out.println("radius,shape,baseline_ns,candidate_ns,ratio");
        for(int radius=1;radius<=7;radius++)for(String shape:SHAPES){int dim=16+radius*2;int[][] data=new int[24][];for(int i=0;i<data.length;i++)data[i]=create(dim,shape,r);int[] a=new int[dim*dim],b=new int[a.length];long[] x=new long[7],y=new long[7];for(int k=0;k<x.length;k++){if((k&1)==0){x[k]=run(false,data,a,b,16,radius,15_000_000);y[k]=run(true,data,a,b,16,radius,15_000_000);}else{y[k]=run(true,data,a,b,16,radius,15_000_000);x[k]=run(false,data,a,b,16,radius,15_000_000);}}long xx=median(x),yy=median(y);System.out.printf(Locale.ROOT,"%d,%s,%d,%d,%.4f%n",radius,shape,xx,yy,(double)xx/yy);}
        System.out.println("SINK="+sink);
    }
}
