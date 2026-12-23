package app.betweenus.diary;

import android.content.Context;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.json.*;
import static app.betweenus.diary.DiaryModel.*;

/** Exercise actual diary/outbox I/O. The transport double checks the supplied
 * gate at both ends of a simulated probe or DNS handoff, before any request. */
public final class JournalForegroundHarness {
    static final String USER="alice",TOKEN="a".repeat(64),CIRCLE="b".repeat(64);
    static final String SPACE="11111111-1111-4111-8111-111111111111";
    static final String ENABLED="journal-enabled:"+USER,AGREE=JournalBinding.agreement(USER,SPACE);
    static final String KEY="circle:"+USER+":"+SPACE;
    static final Map<String,String> vault=new HashMap<>();
    static boolean foreground;
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    private static void authorize(){
        foreground=true;
        vault.put("last_session",object("name",USER,"token",TOKEN).toString());
        vault.put(ENABLED,"yes-v1");vault.put(AGREE,"yes-v1");vault.put(KEY,CIRCLE);
    }
    private static void blocked(Context app,String stage,Runnable revoke)throws Exception{
        authorize();
        SyncPilot.target=stage;SyncPilot.revoke=revoke;
        try{
            new DiaryJournalForeground(app,()->foreground).step(null,null);
            throw new AssertionError("missing gate for "+stage);
        }catch(IOException expected){
            if(SyncPilot.revoke!=null)throw new AssertionError("did not reach "+stage,expected);
        }finally{SyncPilot.target=null;}
    }
    private static String queued(Context app,String folder)throws Exception{
        DiaryJournalOutbox box=new DiaryJournalOutbox(new File(app.getNoBackupFilesDir(),folder),USER,SPACE);
        check(box.pending().size()==1);
        return box.pending().values().iterator().next().getString("cipher");
    }
    public static void main(String[] args)throws Exception{
        Context app=new Context(Files.createDirectories(Paths.get(args[0],"diary")).toFile());
        DiaryModel seed=new DiaryModel();
        seed.save("journals",object("id",id(),"title","seed","when",1709164800000L));
        new DiaryStore(app).write(seed);
        blocked(app,"me",()->foreground=false);
        blocked(app,"me",()->vault.remove(ENABLED));
        blocked(app,"me",()->vault.put("last_session",object("name",USER,"token","c".repeat(64)).toString()));
        blocked(app,"status",()->vault.remove(AGREE));
        blocked(app,"consent",()->foreground=false);
        blocked(app,"consent",()->vault.remove(ENABLED));
        blocked(app,"consent",()->vault.remove(KEY));
        check(!SyncPilot.consented);
        blocked(app,"push",()->foreground=false);
        String first=queued(app,"journal-bootstrap");
        check(SyncPilot.consented&&SyncPilot.sent.isEmpty());
        blocked(app,"push",()->vault.remove(AGREE));
        check(first.equals(queued(app,"journal-bootstrap"))&&SyncPilot.sent.isEmpty());
        blocked(app,"finish",()->vault.put(KEY,"d".repeat(64)));
        check(!SyncPilot.imported&&SyncPilot.sent.equals(List.of(first)));
        authorize();
        new DiaryJournalForeground(app,()->foreground).step(null,null);
        check(SyncPilot.imported&&SyncPilot.sent.equals(List.of(first)));

        SyncPilot.live=true;
        DiaryStore mirror=new DiaryStore(app,USER,SPACE);
        DiaryModel live=new DiaryModel();
        live.save("journals",object("id",id(),"title","updated","when",1709164801000L));
        mirror.installMirror(live,Collections.emptyMap(),"empty",object("schema",4,"cursor",0,"records",new JSONObject()));
        blocked(app,"pull",()->foreground=false);
        blocked(app,"push",()->vault.put("last_session",object("name","bob","token",TOKEN).toString()));
        String second=queued(app,"journal-live");
        check(SyncPilot.sent.equals(List.of(first)));
        authorize();
        new DiaryJournalForeground(app,()->foreground).step(null,null);
        check(SyncPilot.sent.equals(List.of(first,second)));
        System.out.println("PASS journal foreground checks after probe and handoff, revocation, consent, import, live and bootstrap queue recovery");
    }
}
final class SharedSecureStore {
    SharedSecureStore(Context context){}
    String get(String name){return JournalForegroundHarness.vault.get(name);}
    void put(String name,String value){
        if(value==null)JournalForegroundHarness.vault.remove(name);else JournalForegroundHarness.vault.put(name,value);
    }
}
final class SyncPilot {
    static final String SPACE=JournalForegroundHarness.SPACE;
    static final List<String> sent=new ArrayList<>();
    static boolean consented,imported,live;
    static String target;
    static Runnable revoke;
    static final class Problem extends IOException {
        final int status;final String code;
        Problem(int status,String code){this.status=status;this.code=code;}
        boolean endsJournalSession(){return false;}
    }
    interface ContactGate {void check()throws Exception;}
    private static void before(String stage,ContactGate gate)throws Exception{
        gate.check();
        if(stage.equals(target)){revoke.run();revoke=null;}
        gate.check();
        if(stage.equals(target))throw new AssertionError("sent without current permission: "+stage);
    }
    private static JSONObject state(){
        return object("space",SPACE,"consented",consented,"ready",true,"imported",imported,"live",live);
    }
    static JSONObject sharedCall(String path,JSONObject data,String token,ContactGate gate)throws Exception{
        before("me",gate);return object("bound",true,"space",SPACE);
    }
    static JSONObject journalStatus(String token,ContactGate gate)throws Exception{
        before("status",gate);return state();
    }
    static JSONObject journalConsent(String token,String space,ContactGate gate)throws Exception{
        before("consent",gate);consented=true;return state();
    }
    static JSONObject journalFinishImport(String token,String space,ContactGate gate)throws Exception{
        before("finish",gate);imported=true;return state();
    }
    static JSONObject journalPush(String token,String space,String id,int base,String cipher,boolean deleted,ContactGate gate)throws Exception{
        before("push",gate);sent.add(cipher);return object("id",id,"version",base+1,"seq",sent.size());
    }
    static JSONObject journalPull(String token,String space,long after,ContactGate gate)throws Exception{
        before("pull",gate);return object("space",space,"cursor",after,"rows",new JSONArray(),"more",false);
    }
}
