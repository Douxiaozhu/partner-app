package app.betweenus.diary;

import org.json.JSONObject;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.SSLHandshakeException;

/** No network or credentials. Exercise ordering, deadlines and network generations. */
public final class SyncHealthRaceTest {
    private static final String FIRST=SyncPilot.BACKUP_ORIGIN;
    private static final String SECOND=SyncPilot.DEDICATED;
    private static SyncPilot.Routes routes(){
        return new SyncPilot.Routes(true,true,System::nanoTime,FIRST,SyncPilot.SECONDARY);
    }
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    static void await(CountDownLatch latch)throws InterruptedException{
        check(latch.await(3,TimeUnit.SECONDS));
    }
    static void fastAndStuck()throws Exception{
        SyncPilot.Routes fast=routes();
        AtomicInteger hits=new AtomicInteger();
        JSONObject good=new JSONObject();
        check(fast.checkPublic(r->{hits.incrementAndGet();return good;},null,500,2000)==good);
        check(hits.get()==1&&!fast.needsProbe());
        fast.prepare("account",()->{throw new AssertionError("redundant probe");});
        SyncPilot.Routes stuck=routes();
        CountDownLatch late=new CountDownLatch(1),release=new CountDownLatch(1),finished=new CountDownLatch(1);
        int[] attempts={0};
        try{
            check(stuck.checkPublic(r->{
                if(r.attempt==0){
                    late.countDown();
                    try{await(release);}catch(InterruptedException ignored){await(release);}
                    finished.countDown();
                    return new JSONObject();
                }
                await(late);
                return good;
            },attempts,60,2000)==good);
        }finally{release.countDown();}
        await(finished);
        check(attempts[0]==1&&SECOND.equals(stuck.preferred()));
        stuck.recheck();
        check(FIRST.equals(stuck.preferred())&&stuck.needsProbe());
    }
    static void slowPrimary()throws Exception{
        for(IOException error:new IOException[]{new SSLHandshakeException("certificate"),
                new SyncPilot.Problem(403,"unexpected_response"),new SyncPilot.Problem(200,"unexpected_response")}){
            SyncPilot.Routes slow=routes();
            CountDownLatch denied=new CountDownLatch(1);
            AtomicInteger hits=new AtomicInteger();
            JSONObject good=new JSONObject();
            check(slow.checkPublic(route->{
                hits.incrementAndGet();
                if(route.attempt==0){await(denied);Thread.sleep(30);return good;}
                denied.countDown();
                throw error;
            },null,50,2500)==good);
            check(FIRST.equals(slow.preferred())&&hits.get()==2);
            check(java.util.Arrays.equals(slow.candidates(),new String[]{FIRST,SyncPilot.SECONDARY}));
            try{slow.checkPublic(r->{throw new UnknownHostException();},null);throw new AssertionError();}
            catch(UnknownHostException expected){check(slow.candidates().length==1);}
            // Manual recovery may include both cooling routes but never the rejected second host.
            check(slow.checkPublic(r->{
                if(FIRST.equals(r.origin()))throw new UnknownHostException();
                check(SyncPilot.SECONDARY.equals(r.origin()));
                return good;
            },null,"account")==good);
            slow.recheck();
            check(slow.candidates().length==3);
        }
        SyncPilot.Routes slow=routes();
        CountDownLatch failed=new CountDownLatch(2);
        slow.checkPublic(route->{
            if(route.attempt==0){await(failed);return new JSONObject();}
            failed.countDown();
            if(route.attempt==1)throw new UnknownHostException();
            throw new SocketException("reset");
        },null,30,2000);
        check(FIRST.equals(slow.preferred()));
    }
    static void stop()throws Exception{
        for(IOException stop:new IOException[]{new SSLHandshakeException("certificate"),
            new SyncPilot.Problem(401,"login_required"),new SyncPilot.Problem(429,"slow_down"),
            new SyncPilot.Problem(302,"unexpected_response"),new InterruptedIOException()}){
            AtomicInteger hits=new AtomicInteger();
            try{
                routes().checkPublic(r->{hits.incrementAndGet();throw stop;},null,1000,2500);
                throw new AssertionError();
            }catch(IOException e){check(e==stop&&hits.get()==1);}
        }
        SyncPilot.Routes slow=routes();
        CountDownLatch blocked=new CountDownLatch(1),stopped=new CountDownLatch(1);
        try{
            slow.checkPublic(r->{
                if(r.attempt==0){try{await(blocked);}finally{stopped.countDown();}}
                throw new SyncPilot.Problem(429,"slow_down");
            },null,40,2000);
            throw new AssertionError();
        }catch(SyncPilot.Problem p){check(p.status==429);}
        await(stopped);
        check(slow.needsProbe());
    }
    static void deadlineAndHandoff()throws Exception{
        SyncPilot.Routes slow=routes();
        CountDownLatch never=new CountDownLatch(1);
        try{slow.checkPublic(r->{await(never);return new JSONObject();},null,40,450);throw new AssertionError();}
        catch(SocketTimeoutException expected){check(slow.candidates().length==1);}
        slow.recheck();
        check(slow.candidates().length==3);
        for(boolean change:new boolean[]{true,false}){
            CountDownLatch entered=new CountDownLatch(1);
            FutureTask<JSONObject> old=new FutureTask<>(()->slow.checkPublic(r->{
                entered.countDown();await(never);return new JSONObject();
            },null,1800,4000));
            Thread thread=new Thread(old);
            thread.start();await(entered);
            if(change)slow.recheck();else thread.interrupt();
            try{old.get(2,TimeUnit.SECONDS);throw new AssertionError();}
            catch(ExecutionException failed){
                check(change?failed.getCause() instanceof SocketException:failed.getCause() instanceof InterruptedIOException);
            }
            check(slow.needsProbe()&&FIRST.equals(slow.preferred()));
        }
    }
    static void sharedFailure()throws Exception{
        long[] clock={0};
        SyncPilot.Routes routes=new SyncPilot.Routes(true,true,()->clock[0]);
        CountDownLatch pending=new CountDownLatch(1),release=new CountDownLatch(1);
        AtomicInteger hits=new AtomicInteger();
        SyncPilot.ContactGate gate=()->{hits.incrementAndGet();pending.countDown();await(release);throw new UnknownHostException();};
        FutureTask<Void> first=new FutureTask<>(()->{routes.prepare("pair",gate);return null;});
        FutureTask<Void> second=new FutureTask<>(()->{routes.prepare("pair",gate);return null;});
        new Thread(first).start();await(pending);
        Thread waiter=new Thread(second);
        waiter.start();
        try{
            long start=System.nanoTime();
            while(waiter.getState()!=Thread.State.WAITING&&System.nanoTime()-start<1_000_000_000L)Thread.sleep(1);
            check(waiter.getState()==Thread.State.WAITING);
        }finally{release.countDown();}
        for(FutureTask<Void> job:java.util.List.of(first,second)){
            try{job.get(2,TimeUnit.SECONDS);throw new AssertionError();}
            catch(ExecutionException failed){check(failed.getCause() instanceof UnknownHostException);}
        }
        check(hits.get()==1);
        SyncPilot.ContactGate limited=()->{hits.incrementAndGet();throw new SyncPilot.Problem(429,"slow_down");};
        for(long secondMark:new long[]{0,69,70}){
            routes.recheck();
            clock[0]=secondMark*1_000_000_000L;
            try{routes.prepare("pair",limited);throw new AssertionError();}
            catch(SyncPilot.Problem p){check(p.status==429);}
            check(hits.get()==(secondMark<70?2:3));
        }
    }
    static void manualCooldown()throws Exception{
        long[] now={0};
        SyncPilot.Routes routes=new SyncPilot.Routes(true,true,()->now[0],FIRST,SyncPilot.SECONDARY);
        AtomicInteger calls=new AtomicInteger();
        for(long seconds:new long[]{0,69,70}){
            now[0]=seconds*1_000_000_000L;
            try{
                routes.checkPublic(r->{calls.incrementAndGet();throw new SyncPilot.Problem(429,"slow_down");},null,"account");
                throw new AssertionError();
            }catch(SyncPilot.Problem expected){check(expected.status==429);}
            // Checking while blocked must neither send another GET nor prolong the block.
            check(calls.get()==(seconds<70?1:2));
            routes.recheck();
        }
        routes.checkPublic(r->new JSONObject(),null,"journal");
        try{routes.prepare("account",()->{throw new AssertionError();});throw new AssertionError();}
        catch(SyncPilot.Problem expected){check(expected.status==429);}
    }
    static void poolRecovery(boolean pendingPrimary)throws Exception{
        // Fill all nine slots, once before launch and once with the primary still pending.
        CountDownLatch busy=new CountDownLatch(pendingPrimary?8:9),release=new CountDownLatch(1);
        CountDownLatch primary=new CountDownLatch(1),hang=new CountDownLatch(1);
        java.util.List<FutureTask<JSONObject>> old=new java.util.ArrayList<>();
        AtomicInteger calls=new AtomicInteger();
        FutureTask<JSONObject> fresh=new FutureTask<>(()->routes().checkPublic(r->{
            if(pendingPrimary&&r.attempt==0){primary.countDown();await(hang);throw new AssertionError();}
            check(r.attempt==(pendingPrimary?1:0));
            calls.incrementAndGet();
            return new JSONObject();
        },null,60,2500));
        try{
            for(int i=0;i<3;i++){
                SyncPilot.Routes group=pendingPrimary&&i==2?new SyncPilot.Routes(true,true,System::nanoTime):routes();
                FutureTask<JSONObject> task=new FutureTask<>(()->group.checkPublic(r->{
                    busy.countDown();await(release);return new JSONObject();
                },null,0,4000));
                old.add(task);new Thread(task).start();
            }
            await(busy);
            new Thread(fresh).start();
            if(pendingPrimary)await(primary);
            try{fresh.get(150,TimeUnit.MILLISECONDS);throw new AssertionError();}
            catch(java.util.concurrent.TimeoutException expected){check(calls.get()==0);}
        }finally{release.countDown();}
        for(FutureTask<JSONObject> task:old)task.get(3,TimeUnit.SECONDS);
        fresh.get(3,TimeUnit.SECONDS);
        check(calls.get()==1);
    }
    public static void main(String[] args)throws Exception{
        fastAndStuck();slowPrimary();stop();deadlineAndHandoff();sharedFailure();manualCooldown();
        poolRecovery(false);poolRecovery(true);
        if("1".equals(System.getenv("PARTNER_TEST_SLOW_ROUTE"))){
            SyncPilot.Routes cold=routes();
            AtomicInteger attempts=new AtomicInteger();
            JSONObject good=new JSONObject();
            JSONObject result=cold.checkPublic(r->{
                attempts.incrementAndGet();
                if(r.attempt!=0)throw new SocketException("reset");
                Thread.sleep(12_700);
                return good;
            },null);
            check(result==good&&attempts.get()==3&&FIRST.equals(cold.preferred()));
            System.out.println("PASS: preferred system path recovered at 12.7 s after both fallback resets");
        }
        System.out.println("PASS: anonymous selection, no stale route, deadline, terminal rejection, cancellation, manual cooldown and pool recovery");
    }
}
