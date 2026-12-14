package app.betweenus.diary;

import java.io.IOException;

/** Local state policies. No storage, transport, or Android lifecycle dependencies. */
final class ContactResumePolicy {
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
