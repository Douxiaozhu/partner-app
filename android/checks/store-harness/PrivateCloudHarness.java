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
        // Welcome login can leave a valid session with no profile cached yet.
        JSONObject current=AccountDetails.create("User A","123456",null).wire();
        reject(()->new PrivateCloud(app,()->true));
        reject(()->new PrivateCloud(app,()->false,token->{throw new AssertionError("background profile lookup");}));
        String original=SharedSecureStore.raw;
        reject(()->new PrivateCloud(app,()->true,token->{
            SharedSecureStore.raw=original.replace("user_a","user_b");return current;
        }));
        SharedSecureStore.raw=original;
        check(SharedSecureStore.profile==null&&PrivateBackupTransport.attempts==0);
        int[] requests={0};
        PrivateCloud.ProfileLookup read=token->{check(token.equals("a".repeat(64)));requests[0]++;return current;};
        check(new PrivateCloud(app,()->true,read).number.equals("123456"));
        check(!new PrivateCloud(app,()->true,read).active()&&requests[0]==1);
        check(PrivateCloud.issue(new SyncPilot.Problem(429,"slow_down"))==429);
        check(PrivateBackupTransport.attempts==0&&PrivateBackupTransport.reads==0);
        DiaryStore disk=new DiaryStore(app);
        DiaryModel model=new DiaryModel();
        String journal=id(),second=id(),key=PrivateBackup.generate();
        model.save("journals",object("id",journal,"title","test-private","when",1709164800000L));
        disk.write(model);
        String pair=UUID.randomUUID().toString();
        DiaryStore mirror=new DiaryStore(app,"user_a",pair),other=new DiaryStore(app,"user_b",pair);
        String mine=id(),theirs=id(),shared=id();
        DiaryModel local=new DiaryModel(),partner=new DiaryModel();
        byte[] jpeg={(byte)255,(byte)216,1,7,(byte)255,(byte)217};
        String photo=mirror.savePhoto(jpeg);
        local.save("journals",object("id",mine,"title","legacy capsule","when",1709164800000L,"unlock",1959000000000L));
        local.addPhotos("journals",mine,List.of(photo));
        local.save("journals",object("id",shared,"title","shared note","when",1709164800000L));
        partner.save("journals",object("id",theirs,"title","other capsule","when",1709164800000L,"unlock",1959000000000L));
        mirror.write(local);other.write(partner);
        DiaryStore.Capsules onlyMine=disk.privateCapsules("user_a");
        check(onlyMine.entries.keySet().equals(Set.of(mine))&&onlyMine.pictures.keySet().equals(Set.of(photo)));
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
        local.get("journals",shared).put("title","edited shared note");mirror.write(local);
        check(disk.privateCapsules("user_a").revision().equals(onlyMine.revision()));
        check(disk.load().get("journals",mine)==null);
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
            check(prepared.staged.model.get("journals",mine)!=null&&prepared.staged.model.usedMedia().contains(photo));
            check(prepared.staged.model.get("journals",theirs)==null&&prepared.staged.model.get("journals",shared)==null);
        }
        check(DateFootprintStore.saved.isEmpty()&&disk.load().get("journals",second)!=null);
        try(PrivateCloud.Prepared prepared=first.download(key)){
            String login=SharedSecureStore.raw;
            SharedSecureStore.raw=login.replace("user_a","user_b");
            reject(prepared::apply);
            SharedSecureStore.raw=login;
        }
        check(disk.load().get("journals",second)!=null&&disk.privateCapsules("user_a").entries.containsKey(mine));
        try(PrivateCloud.Prepared prepared=first.download(key)){
            // An intervening change in the legacy mirror makes the prepared restore stale.
            local.get("journals",mine).put("title","edit during restore");mirror.write(local);
            reject(prepared::apply);
            check(!DiaryStore.retiredCapsule(disk.load(),"user_a",mine));
            local.get("journals",mine).put("title","legacy capsule");mirror.write(local);
        }
        try(PrivateCloud.Prepared prepared=first.download(key)){prepared.apply();}
        check(!new PrivateCloud(app,()->true).active());
        check(DiaryStore.retiredCapsule(disk.load(),"user_a",mine));
        check(!DiaryStore.retiredCapsule(disk.load(),"user_b",mine)&&!DiaryStore.retiredCapsule(disk.load(),"user_a",shared));
        check(disk.privateCapsules("user_a").entries.isEmpty()&&disk.privateCapsules("user_b").entries.containsKey(theirs));
        check(Arrays.equals(jpeg,disk.syncPhoto(photo))&&mirror.load().get("journals",shared)!=null);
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
        // A restored personal record remains authoritative even after editing or deleting
        // it. Exercise disk reload, re-upload, decryption and a subsequent restore.
        DiaryStore reopened=new DiaryStore(app);
        DiaryModel personal=reopened.load().copy();
        personal.get("journals",mine).put("title","edited personal capsule");
        reopened.write(personal);
        first.upload();
        check(PrivateBackupTransport.uploads==3);
        try(PrivateCloud.Prepared edited=first.download(key)){
            check("edited personal capsule".equals(str(edited.staged.model.get("journals",mine),"title")));
            check(edited.staged.model.usedMedia().contains(photo));
            check(!DiaryStore.retiredCapsule(edited.staged.model,"user_a",mine));
        }
        personal=reopened.load().copy();
        personal.remove("journals",mine);
        reopened.write(personal);
        check(DiaryStore.retiredCapsule(new DiaryStore(app).load(),"user_a",mine));
        check(reopened.privateCapsules("user_a").entries.isEmpty());
        first.upload();
        check(PrivateBackupTransport.uploads==4);
        try(PrivateCloud.Prepared deleted=first.download(key)){
            check(deleted.staged.model.get("journals",mine)==null&&!deleted.staged.model.usedMedia().contains(photo));
            deleted.apply();
        }
        check(DiaryStore.retiredCapsule(reopened.load(),"user_a",mine));
        check(reopened.privateCapsules("user_a").entries.isEmpty());
        check(Arrays.equals(jpeg,mirror.syncPhoto(photo))&&mirror.load().get("journals",mine)!=null);
        check("edited shared note".equals(str(mirror.load().get("journals",shared),"title")));
        first.consent(true,null);
        first.upload();
        check(PrivateBackupTransport.uploads==4);
        ByteArrayOutputStream portable=new ByteArrayOutputStream();
        reopened.writeBackup(reopened.load(),portable,null);
        check(!portable.toString(java.nio.charset.StandardCharsets.UTF_8).contains("_retiredMirrorCapsules"));
        try(DiaryStore.Imported copy=reopened.readBackup(new ByteArrayInputStream(portable.toByteArray()),null)){
            check(!DiaryStore.retiredCapsule(copy.model,"user_a",mine));
            copy.apply();
        }
        check(DiaryStore.retiredCapsule(reopened.load(),"user_a",mine)&&reopened.privateCapsules("user_a").entries.isEmpty());
        PrivateBackupTransport.rev="\"newer\"";
        DiaryModel changed=disk.load().copy();
        changed.save("journals",object("id",second,"title","more","when",1709164801000L));
        disk.write(changed);
        reject(first::upload);check(first.state.conflict);
        first.upload();check(PrivateBackupTransport.uploads==4);
        check(Files.list(app.getCacheDir().toPath()).noneMatch(f->f.toString().endsWith(".sealed")));
        System.out.println("PASS private cloud opt-in, authenticated recovery, legacy capsule edit/delete without resurrection, cross-owner and shared exclusion, deduplication, route-only change, conditional conflict");
    }
}
final class SharedSecureStore {
    static String raw="{\"name\":\"user_a\",\"token\":\""+"a".repeat(64)+"\"}";
    static String state,profile;
    SharedSecureStore(Context app){}
    String get(String name){
        return switch(name){
            case "last_session" -> raw;
            case "private-backup:user_a" -> state;
            case "profile:user_a" -> profile;
            default -> throw new AssertionError();
        };
    }
    String cacheMissingProfile(String expected,String owner,AccountDetails value)throws Exception{
        PrivateCloudHarness.check(raw.equals(expected)&&"user_a".equals(owner)&&value.complete()&&profile==null);
        return profile=value.wire().toString();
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
    static class Problem extends IOException {final int status;Problem(int status,String code){this.status=status;}}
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
