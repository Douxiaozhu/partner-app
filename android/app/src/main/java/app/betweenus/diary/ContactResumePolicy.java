package app.betweenus.diary;

import java.io.IOException;

/** Local state policies. No storage, transport, or Android lifecycle dependencies. */
final class ContactResumePolicy {
    static boolean limited(Exception failure){
        return failure instanceof SyncPilot.Problem&&((SyncPilot.Problem)failure).status==429||
            failure instanceof ContactChat.Problem&&((ContactChat.Problem)failure).status==429;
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
        private long next=Long.MAX_VALUE;
        private int retries;
        private boolean limited;
        Retry(long now){created=now;}
        void failed(Exception error,long now){
            if(!recoverable(error)){next=Long.MAX_VALUE;return;}
            limited=limited(error);
            next=now+(limited?70_000L:2_000L<<retries);
        }
        void interrupted(long now){if(!limited)next=now;}
        void connected(long now){if(!limited&&next!=Long.MAX_VALUE)next=now;}
        boolean take(long now){
            if(retries>=4||now<created||now-created>=OneDraft.TTL||now<next)return false;
            retries++;next=Long.MAX_VALUE;limited=false;return true;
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
