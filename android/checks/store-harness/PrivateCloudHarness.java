package app.betweenus.diary;

import android.content.Context;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.json.JSONObject;
import static app.betweenus.diary.DiaryModel.*;

/** Exercise the production private backup coordinator against an in-memory
 * conditional object store and synthetic identity, never a network or phone. */
public final class PrivateCloudHarness {
    interface Work { void run()throws Exception; }
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    static void reject(Work run)throws Exception{
        try{run.run();throw new AssertionError();}catch(IOException expected){}
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createDirectories(Paths.get(args[0],"local"));
        Context app=new Context(root.toFile());
        DiaryStore disk=new DiaryStore(app);
        DiaryModel model=new DiaryModel();
        String journal=id(),second=id(),key=PrivateBackup.generate();
        model.save("journals",object("id",journal,"title","test-private","when",1709164800000L));
        disk.write(model);
        UUID route=UUID.randomUUID();
        DateFootprintStore.saved.put(route,List.of(new DateFootprintSampler.Point(37,55,10,1_700_000_000_000L)));
        boolean[] visible={true};
        PrivateCloud first=new PrivateCloud(app,()->visible[0]);
        first.upload();check(PrivateBackupTransport.uploads==0);
        first.consent(true,key);
        visible[0]=false;reject(first::upload);visible[0]=true;
        check(PrivateBackupTransport.uploads==0);
        first.upload();
        check(PrivateBackupTransport.uploads==1);
        check(!new String(PrivateBackupTransport.cipher,java.nio.charset.StandardCharsets.ISO_8859_1).contains("test-private"));
        new PrivateCloud(app,()->true).upload();
        check(PrivateBackupTransport.uploads==1);
        DateFootprintStore.saved.clear();
        model.save("journals",object("id",second,"title","another","when",1709164801000L));
        disk.write(model);
        PrivateCloud owner=first;
        reject(()->owner.download(PrivateBackup.generate()));
        try(PrivateCloud.Prepared prepared=first.download(key)){
            check(prepared.tracks.containsKey(route)&&disk.load().get("journals",second)!=null);
        }
        check(DateFootprintStore.saved.isEmpty()&&disk.load().get("journals",second)!=null);
        try(PrivateCloud.Prepared prepared=first.download(key)){
            String login=SharedSecureStore.raw;
            SharedSecureStore.raw=login.replace("user_a","user_b");
            reject(prepared::apply);
            SharedSecureStore.raw=login;
        }
        check(disk.load().get("journals",second)!=null);
        try(PrivateCloud.Prepared prepared=first.download(key)){prepared.apply();}
        check(!new PrivateCloud(app,()->true).active());
        check(DateFootprintStore.saved.containsKey(route)&&disk.load().get("journals",second)==null&&disk.load().get("journals",journal)!=null);
        first.consent(true,null);
        first.upload();
        check(PrivateBackupTransport.uploads==1);
        DateFootprintStore.saved.clear();
        PrivateBackupTransport.loseResponse=true;
        reject(first::upload);
        check(PrivateBackupTransport.uploads==2&&!first.state.conflict);
        first=new PrivateCloud(app,()->visible[0]);
        int reads=PrivateBackupTransport.reads;
        first.upload();
        check(PrivateBackupTransport.uploads==2&&PrivateBackupTransport.reads==reads+1&&
            !first.state.conflict&&first.state.etag.equals(PrivateBackupTransport.rev));
        int attempts=PrivateBackupTransport.attempts;
        first.upload();
        check(PrivateBackupTransport.attempts==attempts);
        PrivateBackupTransport.rev="\"newer\"";
        disk.write(model);
        reject(first::upload);check(first.state.conflict);
        first.upload();check(PrivateBackupTransport.uploads==2);
        check(Files.list(app.getCacheDir().toPath()).noneMatch(f->f.toString().endsWith(".sealed")));
        System.out.println("PASS private cloud opt-in, live account, deduplication, authenticated stage/cancel/restore, route-only change, conditional conflict");
    }
}
final class SharedSecureStore {
    static String raw="{\"name\":\"user_a\",\"token\":\""+"a".repeat(64)+"\"}";
    static String state;
    SharedSecureStore(Context app){}
    String get(String name){
        return switch(name){
            case "last_session" -> raw;
            case "private-backup:user_a" -> state;
            case "profile:user_a" -> "{\"displayName\":\"User A\",\"accountNumber\":\"123456\",\"avatar\":null}";
            default -> throw new AssertionError();
        };
    }
    void putBackup(String expected,String owner,String data){
        PrivateCloudHarness.check(raw.equals(expected)&&"user_a".equals(owner));
        state=data;
    }
}
final class DateFootprintStore {
    static PrivateBackup.Tracks saved=new PrivateBackup.Tracks();
    interface Commit {void run()throws Exception;}
    static PrivateBackup.Tracks snapshot(Context app,String owner){
        PrivateCloudHarness.check("user_a".equals(owner));
        return saved;
    }
    static void restore(Context app,String owner,PrivateBackup.Tracks tracks,Commit commit)throws Exception{
        PrivateCloudHarness.check("user_a".equals(owner));
        commit.run();saved=tracks;
    }
}
final class SyncPilot {
    static class Problem extends IOException {Problem(int status,String code){}}
}
final class PrivateBackupTransport {
    static final int MAX_BYTES=64*1024*1024;
    static class Problem extends IOException {final int status;Problem(int status){this.status=status;}}
    static int uploads,reads,attempts;
    static boolean loseResponse;
    static String rev,store;
    static byte[] cipher;
    static boolean validETag(String value){return value!=null&&value.matches("\"[a-z0-9]+\"");}
    static String upload(String token,String number,String vault,File source,String previous)throws Exception{
        PrivateCloudHarness.check(token.equals("a".repeat(64))&&number.equals("123456"));
        attempts++;if(!Objects.equals(rev,previous))throw new Problem(412);
        cipher=Files.readAllBytes(source.toPath());store=vault;
        rev="\"v"+(++uploads)+"\"";
        if(loseResponse){loseResponse=false;throw new java.net.SocketTimeoutException();}
        return rev;
    }
    static String download(String token,String number,String vault,File destination)throws Exception{
        PrivateCloudHarness.check(token.equals("a".repeat(64))&&number.equals("123456"));
        reads++;if(!vault.equals(store))throw new Problem(404);
        Files.write(destination.toPath(),cipher);return rev;
    }
}
