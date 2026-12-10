import java.lang.management.ManagementFactory;
import java.util.Random;
public class AllocationCheck {
    public static void main(String[] args) {
        var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        if(!bean.isThreadAllocatedMemorySupported()) {System.out.println("ALLOCATION_MEASUREMENT_UNAVAILABLE");return;}
        bean.setThreadAllocatedMemoryEnabled(true);
        long tid=Thread.currentThread().threadId();
        for (int n : new int[]{2048,4096,8192}) for (String shape:new String[]{"random","ordered"}) {
            float[] d=HybridSortBench.distances(n,shape,new Random(1234));
            int[] p=new int[n];
            for(int i=0;i<200;i++){HybridSortBench.sort(false,p,d);HybridSortBench.sort(true,p,d);}
            long[] alloc=new long[2];
            for(int variant=0;variant<2;variant++){
                long before=bean.getThreadAllocatedBytes(tid);
                for(int i=0;i<300;i++)HybridSortBench.sort(variant==1,p,d);
                alloc[variant]=(bean.getThreadAllocatedBytes(tid)-before)/300;
            }
            System.out.printf("%d,%s,baseline=%d,hybrid=%d,extra=%d bytes%n",n,shape,alloc[0],alloc[1],alloc[1]-alloc[0]);
        }
    }
}
