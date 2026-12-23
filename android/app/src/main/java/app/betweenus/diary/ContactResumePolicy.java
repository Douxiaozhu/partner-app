package app.betweenus.diary;

import java.io.IOException;
import org.json.JSONObject;

/** Local state policies. No storage, transport, or Android lifecycle dependencies. */
final class ContactResumePolicy {
    static boolean limited(Exception failure){
        return failure instanceof SyncPilot.Problem&&(((SyncPilot.Problem)failure).status==429||
                "slow_down".equals(((SyncPilot.Problem)failure).code))||
            failure instanceof ContactChat.Problem&&(((ContactChat.Problem)failure).status==429||
                "slow_down".equals(((ContactChat.Problem)failure).code));
    }
    static final class RecheckingAccess extends IOException {}
    static boolean recoverable(Exception failure){
        if(failure instanceof RecheckingAccess)return true;
        if(failure instanceof SyncPilot.Problem){
            SyncPilot.Problem p=(SyncPilot.Problem)failure;
            return p.status==408||p.status==429||p.status>=500&&p.status<=599||
                p.status==409&&"upload_pending".equals(p.code);
        }
        if(failure instanceof ContactChat.Problem){
            ContactChat.Problem p=(ContactChat.Problem)failure;
            return p.status==408||p.status==429||p.status>=500&&p.status<=599;
        }
        return failure instanceof IOException&&SyncPilot.canRetryRead((IOException)failure);
    }
    /** One object per explicitly submitted, immutable operation. Never arm a plain draft. */
    static final class Retry {
        private final long created;
        private final boolean manualOnly;
        private long next=Long.MAX_VALUE;
        private int retries;
        private boolean limited;
        Retry(long now){this(now,null);}
        Retry(long now,String body){created=now;manualOnly=fixedPlace(body);}
        static boolean fixedPlace(String body){
            return body!=null&&ChatLocation.parse(ContactChat.splitQuote(body).body)!=null;
        }
        void failed(Exception error,long now){
            if(manualOnly||!recoverable(error)){next=Long.MAX_VALUE;return;}
            limited=limited(error);
            next=now+(limited?70_000L:2_000L<<retries);
        }
        void interrupted(long now){if(!manualOnly&&!limited)next=now;}
        void connected(long now){if(!manualOnly&&!limited&&next!=Long.MAX_VALUE)next=now;}
        long limitedUntil(){return limited&&next!=Long.MAX_VALUE?next:0;}
        long delay(long now){
            if(manualOnly||retries>=4||now<created||now-created>=OneDraft.TTL||next==Long.MAX_VALUE)return -1;
            return Math.max(0,next-now);
        }
        boolean take(long now){
            if(delay(now)!=0)return false;
            retries++;next=Long.MAX_VALUE;limited=false;return true;
        }
    }
    /** Foreground only, outside the conversation. Each pass is bounded to one
     * authenticated poll page and at most one resend. Never marks anything read. */
    interface Foreground {
        void verifyPair()throws Exception;
        void check()throws Exception;
        void persist(boolean complete)throws Exception;
        void upload()throws Exception;
    }
    static long deliver(Submission entry,ContactChat.Client client,ContactChat.HistoryDisk history,
                        Object diskLock,Foreground foreground,java.util.function.LongSupplier clock)throws Exception{
        if(entry==null||entry.retry==null)return -1;
        Retry retry=entry.retry;
        long wait=retry.delay(clock.getAsLong());
        if(wait!=0)return wait;
        boolean resending=false;
        try{
            foreground.check();
            foreground.verifyPair();
            java.util.List<ContactChat.Message> cached;
            synchronized(diskLock){
                foreground.check();
                cached=history.read(client.scope);
                history.requireCursor(client.scope,ContactChat.historyCursor(cached));
            }
            long after=ContactChat.historyCursor(cached);
            foreground.check();
            ContactChat.Page page=client.poll(after);
            synchronized(diskLock){
                foreground.check();
                if(!page.messages.isEmpty())cached=history.append(client.scope,page,after);
            }
            for(ContactChat.Message row:cached)if(ContactChat.isDelivery(entry.packet,row)){
                if(!entry.preview.equals(row.text))throw new IOException("conflicting message");
                foreground.persist(true);
                return -1;
            }
            if(page.more)return 2_000L;
            long now=clock.getAsLong();
            if(!retry.take(now))return -1;
            retry.interrupted(now);
            foreground.persist(false); // Consume one attempt before any potentially ambiguous write.
            resending=true;
            if(entry.attachment){foreground.check();foreground.upload();}
            foreground.check();
            client.send(entry.packet);
            foreground.persist(true);
            return -1;
        }catch(java.io.InterruptedIOException stopped){
            if(!(stopped instanceof java.net.SocketTimeoutException))return -1;
            return retryLater(retry,stopped,resending,foreground,clock.getAsLong());
        }catch(Exception failure){
            return retryLater(retry,failure,resending,foreground,clock.getAsLong());
        }
    }
    private static long retryLater(Retry retry,Exception failure,boolean resending,Foreground foreground,long now)throws Exception{
        if(Thread.currentThread().isInterrupted())return -1;
        foreground.check();
        retry.failed(failure,now);
        // Avoid sustained polling while offline. Connectivity callbacks can wake
        // this earlier, except when the service has requested a cooldown.
        if(!resending&&retry.delay(now)>=0&&!retry.limited)retry.next=now+30_000L;
        foreground.persist(false);
        return retry.delay(now);
    }

    /** One explicit submission per conversation. The encrypted vault binds this
     * object to the local account, pair, actors and circle key. Never store drafts. */
    static final class Submission {
        final ContactChat.Pending packet;
        final String preview;
        final Retry retry;
        final boolean attachment;
        private Submission(ContactChat.Pending packet,String preview,Retry retry,boolean attachment){
            this.packet=packet;this.preview=preview;this.retry=retry;this.attachment=attachment;
        }
        static String save(ContactChat.Pending packet,Retry retry,String session,long elapsed,long wall)throws Exception{
            return save(packet,retry,session,elapsed,wall,false);
        }
        static String save(ContactChat.Pending packet,Retry retry,String session,long elapsed,long wall,boolean attachment)throws Exception{
            long age=elapsed-retry.created;
            boolean armed=retry.delay(elapsed)>=0;
            return new JSONObject().put("packet",packet.toJSON()).put("session",ContactChat.fingerprint(session)).put("attachment",attachment)
                .put("created",wall-age).put("saved",wall).put("tries",retry.retries)
                .put("after",armed?wall+Math.max(0L,retry.next-elapsed):0L).put("limited",retry.limited).toString();
        }
        static boolean matches(String previous,ContactChat.Pending target)throws Exception{
            if(previous==null)return false;
            ContactChat.Pending packet=ContactChat.Pending.fromJSON(new JSONObject(previous).getJSONObject("packet"));
            return packet.id.equals(target.id)&&packet.cipher.equals(target.cipher)
                &&packet.sender.equals(target.sender)&&packet.space.equals(target.space);
        }
        static Submission restore(String saved,ContactChat.Client client,String session,long elapsed,long wall)throws Exception{
            if(saved==null)return null;
            JSONObject item=new JSONObject(saved);
            ContactChat.Pending packet=ContactChat.Pending.fromJSON(item.getJSONObject("packet"));
            String preview=client.preview(packet); // authenticate sender, target, UUID and ciphertext
            long created=item.getLong("created"),recorded=item.getLong("saved"),next=item.getLong("after");
            int attempts=item.getInt("tries");
            Retry retry=null;
            // Offline elapsedRealtime does not survive reboot. Wall time is used only
            // to shorten the remaining window. Rollback or a new login requires a tap.
            // Inspect the authenticated body even for older queues that allowed a
            // place to resume. Keep the exact packet for explicit retry or matching.
            if(!Retry.fixedPlace(preview)&&ContactChat.fingerprint(session).equals(item.optString("session"))&&created>0&&created<=recorded
                &&recorded<=wall&&wall-created<OneDraft.TTL&&attempts>=0&&attempts<4
                &&next>=recorded&&next-recorded<=70_000L){
                retry=new Retry(elapsed-(wall-created));
                retry.retries=attempts;
                retry.next=elapsed+Math.max(0L,next-wall);
                retry.limited=item.getBoolean("limited");
            }
            return new Submission(packet,preview,retry,item.getBoolean("attachment"));
        }
    }
    static final class Network {
        private Object current;
        private boolean validated;
        boolean observe(Object link,boolean internet,boolean verified){
            if(!internet){if(link.equals(current))current=null;return false;}
            boolean changed=!link.equals(current)||verified&&!validated;
            current=link;validated=verified;return changed;
        }
    }
    static final class OneDraft<T>{
        static final long TTL=15L*60*1000;
        private String scope;
        private T value;
        private long saved;
        synchronized void hold(String key,T draft,long now){scope=key;value=draft;saved=now;}
        synchronized T takeVerified(String key,long now){
            T result=key!=null&&key.equals(scope)&&now>=saved&&now-saved<TTL?value:null;
            clear();
            return result;
        }
        synchronized void expire(long now){if(now<saved||now-saved>=TTL)clear();}
        synchronized void clearIf(java.util.function.Predicate<T> match){if(value!=null&&match.test(value))clear();}
        synchronized void clear(){scope=null;value=null;saved=0;}
    }
    static final class FixRetry {
        private static final int LIMIT=5;
        static final long BACKOFF_MILLIS=6000;
        private int failures;
        private long retryAt;
        void reset(){failures=0;retryAt=0;}
        boolean ready(long now,long expires){return now>=retryAt&&now<expires;}
        boolean recover(Exception error,long now,long expires){
            if(!transientFailure(error)||now>=expires||++failures>=LIMIT)return false;
            retryAt=now+BACKOFF_MILLIS;
            return retryAt<expires;
        }
    }
    static boolean transientFailure(Exception error){
        if(error instanceof SyncPilot.Problem){
            SyncPilot.Problem p=(SyncPilot.Problem)error;
            return p.status==408||p.status==429||(p.status>=500&&p.status<=599);
        }
        return error instanceof java.net.SocketTimeoutException||error instanceof java.net.SocketException||
            error instanceof java.net.UnknownHostException||error instanceof java.io.InterruptedIOException;
    }
    static <T> java.util.ArrayList<T> nextReceipts(java.util.Collection<T> pending){
        java.util.ArrayList<T> batch=new java.util.ArrayList<>(32);
        for(T item:pending){batch.add(item);if(batch.size()==32)break;}
        return batch;
    }
}
