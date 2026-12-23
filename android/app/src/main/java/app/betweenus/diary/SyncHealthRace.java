package app.betweenus.diary;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import org.json.JSONObject;

/**
 * Only for fixed, anonymous health GETs. Android resolves each HTTPS name through
 * its usual system resolver. No IP is saved or substituted for the requested host.
 * A slow name lookup must not consume the entire window for the other two routes.
 */
final class SyncHealthRace {
    private SyncHealthRace() {}
    // An OEM resolver can ignore interruption. Bound both workers and the waiting
    // caller. No queue of stale calls can run after a Wi-Fi/cellular handoff.
    private static final ThreadPoolExecutor WORK = new ThreadPoolExecutor(0, 9, 20,
        TimeUnit.SECONDS, new SynchronousQueue<Runnable>(), r -> {
            Thread t=new Thread(r,"Partner-health");
            t.setDaemon(true);
            return t;
        });

    static final class Reply {
        final SyncPilot.Route route;
        final JSONObject body;
        final IOException error;
        Reply(SyncPilot.Route route,JSONObject body,IOException error){
            this.route=route;this.body=body;this.error=error;
        }
    }
    interface Failed { void record(SyncPilot.Route route,boolean rejected); }

    static Reply first(SyncPilot.Route[] choices, SyncPilot.Exchange<JSONObject> anonymous,
                       Failed failed, BooleanSupplier current, long staggerMs, long timeoutMs) throws Exception {
        ExecutorCompletionService<Reply> completed=new ExecutorCompletionService<>(WORK);
        Map<Future<Reply>,SyncPilot.Route> pending=new HashMap<>();
        long start=System.nanoTime(), deadline=start+TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        long next=start;
        int issued=0;
        IOException last=null;
        int stopAt=choices.length;
        IOException refusal=null;
        try {
            for(;;){
                if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
                if(!current.getAsBoolean())throw new java.net.SocketException("network_changed");
                long now=System.nanoTime();
                // Process an already completed 429, TLS failure or valid response
                // before starting a delayed alternative, even if the caller was suspended.
                Future<Reply> done=completed.poll();
                if(done==null){
                    if(now-deadline>=0){
                        for(SyncPilot.Route slow:pending.values())failed.record(slow,false);
                        if(refusal!=null)throw refusal;
                        throw new SocketTimeoutException(issued==0?"health_busy":"health_timeout");
                    }
                    if(issued<stopAt&&now-next>=0){
                        SyncPilot.Route route=choices[issued];
                        try{
                            pending.put(completed.submit(()->{
                                if(Thread.currentThread().isInterrupted()||!current.getAsBoolean())
                                    throw new InterruptedIOException();
                                try{return new Reply(route,anonymous.run(route),null);}
                                catch(IOException error){return new Reply(route,null,error);}
                            }),route);
                            issued++;
                            next=now+TimeUnit.MILLISECONDS.toNanos(staggerMs);
                        }catch(RejectedExecutionException saturated){
                            // No worker accepted this route. Retry the same slot
                            // under the original deadline and network-generation guard.
                            next=now+TimeUnit.MILLISECONDS.toNanos(50);
                        }
                        continue;
                    }
                    if(pending.isEmpty()&&issued>=stopAt){
                        if(refusal!=null)throw refusal;
                        throw last!=null?last:new SocketTimeoutException();
                    }
                    long wait=Math.min(deadline-now,TimeUnit.MILLISECONDS.toNanos(200));
                    if(issued<stopAt)wait=Math.min(wait,next-now);
                    done=completed.poll(wait,TimeUnit.NANOSECONDS);
                    if(done==null)continue;
                }
                if(pending.remove(done)==null)continue;
                Reply result=done.get();
                if(!current.getAsBoolean())throw new java.net.SocketException("network_changed");
                if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
                if(result.error==null)return result;
                if(!result.route.retryable(result.error)){
                    // A rejected speculative fallback cannot invalidate a slower
                    // primary. No new probes after a terminal response. Never
                    // proceed past rate limits, a cancellation or a failed primary.
                    if(result.route.attempt==0||result.route.limited(result.error)
                        ||result.error instanceof InterruptedIOException)throw result.error;
                    failed.record(result.route,true);
                    stopAt=result.route.attempt;
                    refusal=result.error;
                    java.util.Iterator<Map.Entry<Future<Reply>,SyncPilot.Route>> it=pending.entrySet().iterator();
                    while(it.hasNext()){
                        Map.Entry<Future<Reply>,SyncPilot.Route> other=it.next();
                        if(other.getValue().attempt>stopAt){other.getKey().cancel(true);it.remove();}
                    }
                    if(pending.isEmpty())throw refusal;
                    continue;
                }
                last=result.error;
                failed.record(result.route,false);
                // A reset or failed resolution should start the next host now.
                next=System.nanoTime();
            }
        }catch(InterruptedException cancelled){
            Thread.currentThread().interrupt();
            throw new InterruptedIOException();
        }catch(ExecutionException wrapped){
            Throwable cause=wrapped.getCause();
            if(cause instanceof Exception)throw (Exception)cause;
            if(cause instanceof Error)throw (Error)cause;
            throw new IOException("probe_error",cause);
        }finally{
            for(Future<?> future:pending.keySet())future.cancel(true);
        }
    }
}
