package dev.reckless.dualtester;

import java.util.ArrayDeque;
import java.util.Locale;

/** Measures the wired HID input stream using the DualSense report sequence byte. */
public final class UsbLinkMonitor {
    private static final long STALL_MS=45;
    private static final int WINDOW=10;
    private final ArrayDeque<Long> intervals=new ArrayDeque<>();
    private long lastAt,windowStart,worstGap;
    private int lastSequence=-1,total,lost,stalls;
    private double mean,jitter;
    private final long[] history=new long[90];
    private int historyCount,historyIndex;
    private long bucketStart,bucketWorst;

    public synchronized void reset(long now){
        intervals.clear();lastAt=0;windowStart=now;worstGap=0;lastSequence=-1;total=lost=stalls=0;mean=jitter=0;
        java.util.Arrays.fill(history,0);historyCount=historyIndex=0;bucketStart=now;bucketWorst=0;
    }

    public synchronized void report(long now,int sequence){
        if(bucketStart==0)bucketStart=now;
        while(now-bucketStart>=1000){
            pushHistory(bucketWorst);bucketWorst=0;bucketStart+=1000;
            if(now-bucketStart>90000)bucketStart=now;
        }
        total++;
        if(lastAt>0){
            long gap=now-lastAt;
            bucketWorst=Math.max(bucketWorst,gap);
            intervals.addLast(gap);
            while(intervals.size()>100)intervals.removeFirst();
            mean+=(gap-mean)*0.02;
            jitter+=(Math.abs(gap-mean)-jitter)*0.02;
            worstGap=Math.max(worstGap,gap);
            if(gap>STALL_MS)stalls++;
        }
        if(sequence>=0){
            if(lastSequence>=0){
                int delta=(sequence-lastSequence+256)&255;
                if(delta>1&&delta<128)lost+=delta-1;
            }
            lastSequence=sequence;
        }
        lastAt=now;
    }

    private void pushHistory(long value){
        history[historyIndex]=value;historyIndex=(historyIndex+1)%history.length;
        if(historyCount<history.length)historyCount++;
    }
    public synchronized long[] history(){
        long[] out=new long[historyCount];
        int start=(historyIndex-historyCount+history.length)%history.length;
        for(int i=0;i<historyCount;i++)out[i]=history[(start+i)%history.length];
        return out;
    }
    public synchronized String summary(long now){
        long silent=lastAt==0?0:Math.max(0,now-lastAt);
        long sampleWindow=Math.max(1,now-windowStart);
        int rate=(int)Math.round(total*1000.0/sampleWindow);
        double loss=lost*100.0/Math.max(1,total+lost);
        String grade=total<20?"MEASURING":silent>400||stalls>=4||loss>3||worstGap>250?"POOR":stalls>0||loss>0.5?"FAIR":"GOOD";
        return String.format(Locale.US,"QUALITY  %s\nREPORT RATE  %d reports/s\nAVERAGE INTERVAL  %.2f ms\nJITTER  %.2f ms\nWORST GAP  %d ms\nMISSING REPORTS  %d  (%.2f%%)\nCURRENT SILENCE  %d ms",
                grade,rate,mean,jitter,worstGap,lost,loss,silent);
    }
}
