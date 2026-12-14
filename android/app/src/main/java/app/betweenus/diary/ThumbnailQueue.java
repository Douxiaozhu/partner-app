package app.betweenus.diary;

import java.util.ArrayDeque;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;

/** Bounded latest-first decoding queue. Every dropped wait receives explicit retry notification. */
final class ThumbnailQueue {
    private final Executor executor;
    private final int limit,workers;
    private final ArrayDeque<Job> waiting=new ArrayDeque<>();
    private int inFlight;
    private static final class Job {
        final BooleanSupplier needed;
        final Runnable load, retry;
        Job(BooleanSupplier needed,Runnable load,Runnable retry){this.needed=needed;this.load=load;this.retry=retry;}
    }
    ThumbnailQueue(Executor executor,int limit,int workers){
        if(limit<1||workers<1)throw new IllegalArgumentException();
        this.executor=executor;this.limit=limit;this.workers=workers;
    }
    void offer(BooleanSupplier needed,Runnable load,Runnable retry){
        Job evicted=null;
        boolean start;
        synchronized(this){
            if(waiting.size()==limit)evicted=waiting.removeLast();
            waiting.addFirst(new Job(needed,load,retry));
            start=inFlight<workers;
            if(start)inFlight++;
        }
        if(evicted!=null)evicted.retry.run();
        if(start)executor.execute(this::drain);
    }
    private void drain(){
        while(true){
            final Job next;
            synchronized(this){
                next=waiting.pollFirst();
                if(next==null){inFlight--;return;}
            }
            if(!next.needed.getAsBoolean())continue;
            try{next.load.run();}catch(RuntimeException failure){next.retry.run();}
        }
    }
}
