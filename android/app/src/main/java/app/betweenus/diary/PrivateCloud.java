package app.betweenus.diary;

import android.content.Context;
import java.io.*;
import java.security.MessageDigest;
import java.security.DigestOutputStream;
import java.util.Arrays;
import java.util.function.BooleanSupplier;
import org.json.JSONObject;

/** One authenticated personal-backup session. All work is on a serial worker.
 * Holding a user's local key alone never authorizes a new upload or a restore. */
final class PrivateCloud {
    static final class SignedOut extends IOException {}
    static final class Obsolete extends IOException {}
    final String number;
    private final String raw,owner,token,grant;
    private final SharedSecureStore vault;
    private String original;
    private final Context app;
    private final BooleanSupplier foreground;
    PrivateBackup.State state;

    interface ProfileLookup { JSONObject read(String token)throws Exception; }
    PrivateCloud(Context app,BooleanSupplier foreground)throws Exception{
        this(app,foreground,null);
    }
    PrivateCloud(Context app,BooleanSupplier foreground,ProfileLookup explicitLookup)throws Exception{
        this.app=app.getApplicationContext();this.foreground=foreground;
        vault=new SharedSecureStore(this.app);
        raw=vault.get("last_session");
        if(raw==null)throw new SignedOut();
        JSONObject login=new JSONObject(raw);
        owner=SharedCipher.username(login.getString("name"));
        token=SharedCipher.key(login.getString("token"));
        grant=ContactChat.fingerprint(token);
        String profile=vault.get("profile:"+owner);
        // Welcome sign-in deliberately finishes without a profile round trip.
        // Only an explicit visit to backup settings may fill that missing cache.
        if(profile==null&&explicitLookup!=null){
            if(!foreground.getAsBoolean()||!raw.equals(vault.get("last_session")))throw new Obsolete();
            AccountDetails result=AccountDetails.read(explicitLookup.read(token));
            if(!foreground.getAsBoolean()||!raw.equals(vault.get("last_session")))throw new Obsolete();
            if(!result.complete())throw new SignedOut();
            profile=vault.cacheMissingProfile(raw,owner,result);
        }
        if(profile==null)throw new SignedOut();
        number=AccountDetails.read(new JSONObject(profile)).number;
        if(number==null)throw new SignedOut();
        original=vault.get("private-backup:"+owner);
        state=PrivateBackup.State.read(number,original);
    }
    boolean active(){return state!=null&&state.active(grant);}
    private void requireCurrent()throws Exception{
        if(!foreground.getAsBoolean()||!raw.equals(vault.get("last_session"))||
            !java.util.Objects.equals(original,vault.get("private-backup:"+owner)))throw new Obsolete();
        String profile=vault.get("profile:"+owner);
        if(profile==null||!number.equals(AccountDetails.read(new JSONObject(profile)).number))throw new SignedOut();
    }
    private void save()throws Exception{
        String text=state.encode();
        vault.putBackup(raw,owner,text);
        original=text;
    }
    void consent(boolean enabled,String generated)throws Exception{
        requireCurrent();
        if(state==null)state=new PrivateBackup.State(number,generated);
        if(enabled&&state.conflict)throw new PrivateBackupTransport.Problem(412);
        state.grant=enabled?grant:null;
        save();
    }
    static int issue(Exception failure){
        if(failure instanceof PrivateBackupTransport.Problem)return ((PrivateBackupTransport.Problem)failure).status;
        if(failure instanceof SyncPilot.Problem){
            int status=((SyncPilot.Problem)failure).status;
            if(status==401||status==403||status==429)return status;
        }
        if(failure instanceof SignedOut)return 401;
        if(failure instanceof PrivateBackup.TooLarge)return 413;
        if(failure instanceof Obsolete)return 409;
        return -1;
    }
    private String currentStamp(DiaryStore disk)throws Exception{
        return PrivateBackup.stamp(disk.reminderBase(),number,DateFootprintStore.snapshot(app,owner),disk.privateCapsules(owner).revision());
    }
    // A previous PUT can commit even if its reply never reaches the phone.
    // Accept that revision only after authenticating the entire downloaded
    // document, including its final encrypted frame, and comparing every byte
    // of the portable content by digest. This branch never issues another PUT.
    private String reconcile(byte[] expected,PrivateBackupTransport.Problem conflict)throws Exception{
        requireCurrent();
        File copy=File.createTempFile("personal-",".sealed",app.getCacheDir());
        char[] password=state.key.toCharArray();
        byte[] buffer=new byte[32*1024];
        try{
            String revision;
            try{revision=PrivateBackupTransport.download(token,number,PrivateBackup.vault(state.key),copy);}
            catch(PrivateBackupTransport.Problem problem){
                if(problem.status==404)throw conflict;
                throw problem;
            }
            requireCurrent();
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            try(InputStream input=new FileInputStream(copy);InputStream clear=BackupCipher.decrypt(input,password)){
                int n;while((n=clear.read(buffer))!=-1)digest.update(buffer,0,n);
            }catch(Exception invalid){throw conflict;}
            if(!MessageDigest.isEqual(expected,digest.digest()))throw conflict;
            requireCurrent();
            return revision;
        }finally{Arrays.fill(password,'\0');Arrays.fill(buffer,(byte)0);copy.delete();}
    }
    void upload()throws Exception{
        if(!active()||state.conflict)return;
        requireCurrent();
        File temporary=null;
        try{
            DiaryStore disk=new DiaryStore(app);
            PrivateBackup.Tracks tracks=DateFootprintStore.snapshot(app,owner);
            DiaryStore.Capsules capsules=disk.privateCapsules(owner);
            if(!disk.reminderBase().isFile()&&tracks.isEmpty()&&capsules.entries.isEmpty())return;
            String before=PrivateBackup.stamp(disk.reminderBase(),number,tracks,capsules.revision());
            if(!state.due(grant,before)){
                if(state.issue!=0){state.issue=0;save();}
                return;
            }
            temporary=File.createTempFile("personal-",".sealed",app.getCacheDir());
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            char[] password=state.key.toCharArray();
            try(OutputStream out=new FileOutputStream(temporary);
                OutputStream encrypted=BackupCipher.encrypt(PrivateBackup.bounded(out),password)){
                DigestOutputStream stream=new DigestOutputStream(encrypted,digest);
                PrivateBackup.prefix(stream,number,tracks);
                disk.writePrivateStream(stream,capsules);
            }finally{Arrays.fill(password,'\0');}
            if(!before.equals(currentStamp(disk)))throw new Obsolete();
            requireCurrent();
            String revision;
            try{revision=PrivateBackupTransport.upload(token,number,PrivateBackup.vault(state.key),temporary,state.etag);}
            catch(PrivateBackupTransport.Problem problem){
                if(problem.status!=412)throw problem;
                temporary.delete();
                revision=reconcile(digest.digest(),problem);
            }
            // Even if the app stopped during the PUT, persist the acknowledged
            // revision only when the initiating account is still signed in.
            state.accepted(revision,before,System.currentTimeMillis());
            save();
        }catch(Obsolete changed){throw changed;}
        catch(Exception failure){
            state.issue=issue(failure);
            if(state.issue==412)state.conflict=true;
            save();
            throw failure;
        }finally{if(temporary!=null)temporary.delete();}
    }

    final class Prepared implements AutoCloseable {
        final DiaryStore.Imported staged;
        final PrivateBackup.Tracks tracks;
        private final String recovery,revision,before;
        final DiaryStore disk;
        private Prepared(DiaryStore disk,String before,String recovery,String revision,
                         PrivateBackup.Tracks tracks,DiaryStore.Imported staged){
            this.disk=disk;this.before=before;this.recovery=recovery;this.revision=revision;
            this.tracks=tracks;this.staged=staged;
        }
        void apply()throws Exception{
            requireCurrent();
            if(!before.equals(currentStamp(disk)))throw new Obsolete();
            // A confirmed restore never grants permission to upload. Pause any
            // previous consent before touching the local book.
            if(active()){state.grant=null;save();}
            DateFootprintStore.restore(app,owner,tracks,()->{requireCurrent();staged.applyPrivate(owner);});
            try{
                state=new PrivateBackup.State(number,recovery);
                state.accepted(revision,currentStamp(disk),System.currentTimeMillis());save();
            }catch(Exception ignored){/* Local restore succeeded. Upload remains off. */}
        }
        @Override public void close(){staged.close();}
    }
    Prepared download(String recovery)throws Exception{
        requireCurrent();
        DiaryStore disk=new DiaryStore(app);
        String before=currentStamp(disk);
        File destination=File.createTempFile("personal-",".sealed",app.getCacheDir());
        char[] password=recovery.toCharArray();
        DiaryStore.Imported staged=null;
        try{
            String revision=PrivateBackupTransport.download(token,number,PrivateBackup.vault(recovery),destination);
            requireCurrent();
            PrivateBackup.Tracks tracks;
            try(InputStream in=new FileInputStream(destination);InputStream clear=BackupCipher.decrypt(in,password)){
                tracks=PrivateBackup.prefix(clear,number);
                staged=disk.readBackup(clear,null);
                if(clear.read()!=-1)throw new IOException("trailing data");
            }
            requireCurrent();
            Prepared result=new Prepared(disk,before,recovery,revision,tracks,staged);
            staged=null;return result;
        }finally{
            if(staged!=null)staged.close();
            Arrays.fill(password,'\0');destination.delete();
        }
    }
}
