package app.betweenus.diary;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Process-only one-use passes, bound to this task and the explicit destination. */
final class AppLockTrips {
    static final AppLockTrips PROCESS=new AppLockTrips();
    static final class Pass {
        final String token=UUID.randomUUID().toString(), target;
        final int task;
        final long generation;
        final Pass ancestor;
        boolean entered, returned, cancelled;
        Pass(int task,String target,long generation,Pass ancestor) {
            this.task=task;this.target=target;this.generation=generation;this.ancestor=ancestor;
        }
    }
    private final Map<String,Pass> waiting=new HashMap<>();
    private long generation;
    synchronized long generation(){return generation;}
    synchronized Pass issue(int task,String target,Pass ancestor){
        if(ancestor!=null&&!valid(ancestor))return null;
        Pass pass=new Pass(task,target,generation,ancestor); waiting.put(pass.token,pass);return pass;
    }
    synchronized Pass enter(String token,int task,String target){
        Pass p=waiting.get(token);
        if(!valid(p)||p.task!=task||!p.target.equals(target))return null;
        waiting.remove(token);p.entered=true;return p;
    }
    synchronized boolean valid(Pass p){
        return p!=null&&generation==p.generation&&!p.cancelled&&(p.ancestor==null||valid(p.ancestor));
    }
    synchronized void depart(Pass p){if(valid(p)&&p.entered)p.returned=true;}
    synchronized boolean consumeReturn(Pass p){
        if(!valid(p)||!p.returned)return false;
        p.returned=false;return true;
    }
    synchronized void revoke(Pass p){if(p!=null){p.cancelled=true;waiting.remove(p.token);}}
    synchronized void screenOff(){generation++;waiting.clear();}
}
