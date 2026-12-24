package app.betweenus.diary;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.util.AtomicFile;
import android.system.Os;
import android.system.OsConstants;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static app.betweenus.diary.DiaryModel.*;

final class DiaryStore {
    // One default process, Activity worker and upgrade receiver share this lock.
    private static final Object IO = new Object();
    private static final byte[] LOCAL_PREFIX="{\"format\":\"between-us-android-local\"".getBytes(StandardCharsets.UTF_8);
    private static final String SYNC_CHECKPOINT="_journalCheckpoint";
    private static final int CHECKPOINT_MAX=2*1024*1024;
    private static final long ORPHAN_GRACE=86_400_000L;
    private static final Set<File> ACTIVE_STAGING=new HashSet<>();
    private static final Map<String,Long> ACTIVE_PHOTOS=new HashMap<>();
    private final Context app;
    private final String owner, mirror;
    private final File privateRoot;
    private final File base, media, legacyMedia, rootDir;
    private final AtomicFile legacyReader;
    private Set<String> previousPhotos=new HashSet<>();
    private long lastSweep=Long.MIN_VALUE;

    DiaryStore(Context context) { this(context,null,null); }

    DiaryStore(Context context,String account,String space) {
        if((account==null)!=(space==null)||(account!=null&&
            (!SharedCipher.username(account).equals(account)||!SharedCipher.isID(space))))
            throw new IllegalArgumentException("共同手帐范围无效。");
        owner=account; mirror=space;
        app=context.getApplicationContext();
        privateRoot=context.getNoBackupFilesDir();
        rootDir=space==null?privateRoot:new File(new File(new File(privateRoot,"paired-journal-v4"),account),space);
        base=new File(rootDir,"between-us.json");
        legacyReader=new AtomicFile(base);
        media=space==null?new File(context.getFilesDir(),"media"):new File(rootDir,"media");
        legacyMedia=space==null?new File(rootDir,"media"):media;
    }
    boolean isMirror(){return mirror!=null;}
    File reminderBase(){return base;}
    String reminderTag(){return isMirror()?ReminderAuthority.mirrorTag(owner,mirror):ReminderAuthority.LOCAL;}
    String reminderOwner(){return owner;}
    String reminderSpace(){return mirror;}
    String scope(){return isMirror()?owner+"/"+mirror:null;}
    private void ensureMirrorRoot()throws IOException {
        if(!isMirror()||rootDir.isDirectory())return;
        if(!rootDir.mkdirs()&&!rootDir.isDirectory())throw new IOException("无法建立共同手帐本机目录。");
        for(File d=rootDir.getParentFile();d!=null;d=d.getParentFile()){
            if(!syncDirectory(d))throw new IOException("无法安全建立共同手帐本机目录。");
            if(d.equals(privateRoot))break;
        }
    }

    DiaryModel load() throws Exception {return load(false);}

    /** Read only the original, atomically committed local book. Photo IDs are
     * immutable. Do the expensive encoding outside IO and recheck the revision
     * before uploading, so an edit never waits for the network or the KDF. */
    void writePrivateStream(OutputStream stream)throws Exception{
        if(isMirror())throw new IOException("paired book");
        DiaryModel snapshot=load(true);
        DiaryBackup.write(snapshot,stream,key->new FileInputStream(photo(key)));
    }

    private DiaryModel load(boolean snapshot) throws Exception {
        synchronized(IO){
            ensureMirrorRoot();
            DiaryModel result;
            boolean migrated=false;
            try(BufferedInputStream in=new BufferedInputStream(legacyReader.openRead(),64 * 1024)){
                if(prefix(in,LOCAL_PREFIX)){
                    JSONObject json=new JSONObject(new String(readBounded(in,METADATA_LIMIT),StandardCharsets.UTF_8));
                    put(json,"format",FORMAT);
                    result=DiaryModel.readModel(json,false);
                    result.validateReferences();
                    if(!snapshot)migrateLegacyMedia(result.usedMedia());
                    requireFiles(result.usedMedia());
                }else{
                    if(snapshot)throw new IOException("not migrated");
                    try(Imported converted=readBackup(in,null)){
                        converted.apply();
                        result=converted.model;
                        migrated=true;
                    }
                }
            }catch(FileNotFoundException e){
                if(base.exists() || new File(base.getPath()+".bak").exists())throw e;
                result=new DiaryModel();
            }
            if(snapshot)return result;
            previousPhotos=result.usedMedia();
            cleanOldOrphans(previousPhotos);
            if(!migrated) ReminderReceiver.refresh(app,this,result);
            return result;
        }
    }

    void write(DiaryModel next) throws Exception {
        synchronized(IO){
            ensureMirrorRoot();
            next.validateReferences();
            Set<String> used=next.usedMedia();
            Set<String> added=new HashSet<>(used);
            added.removeAll(previousPhotos);
            requireFiles(added);
            JSONObject local=object("version",next.root.optInt("version"),"snapshot",next.diary,"media",next.media);
            if(isMirror()&&!next.root.isNull(SYNC_CHECKPOINT)){
                JSONObject checkpoint=next.root.getJSONObject(SYNC_CHECKPOINT);
                if(checkpoint.toString().getBytes(StandardCharsets.UTF_8).length>CHECKPOINT_MAX)throw new IOException("同步检查点过大。");
                put(local,SYNC_CHECKPOINT,checkpoint);
            }
            String tail=local.toString();
            byte[] bytes=tail.substring(1).getBytes(StandardCharsets.UTF_8);
            if((long)LOCAL_PREFIX.length+1+bytes.length>METADATA_LIMIT)
                throw new IOException("手帐文字记录超过 24 MiB 上限。照片不计入此上限。");
            File tmp=File.createTempFile("diary-",".commit",rootDir);
            boolean durable;
            try{
                try(FileOutputStream out=new FileOutputStream(tmp)){
                    out.write(LOCAL_PREFIX);out.write(',');out.write(bytes);
                    // A single durable metadata commit on the serial worker; never UI-thread fsync.
                    out.getFD().sync();
                }
                synchronized(ReminderReceiver.class){
                    Files.move(tmp.toPath(),base.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                    durable=syncDirectory(rootDir);
                    ReminderReceiver.refresh(app,this,next);
                }
            }finally{tmp.delete();}
            // On a filesystem unable to fsync a directory, preserve old references for rollback/recovery.
            if(durable)for(String key:previousPhotos)if(!used.contains(key))photo(key).delete();
            previousPhotos=used;
            for(String key:added)ACTIVE_PHOTOS.remove(photo(key).getPath());
            cleanOldOrphans(used);
        }
    }

    void activateReminders(String token,String circle)throws Exception{
        synchronized(IO){
            ReminderReceiver.activate(app,this,this::load,token,circle);
        }
    }

    static void removeAccountCaches(Context app,String owner)throws IOException{
        synchronized(IO){
            File root=app.getNoBackupFilesDir();
            File spaces=new File(new File(root,"paired-journal-v4"),owner);
            java.nio.file.Path folder=spaces.toPath();
            if(!Files.isSymbolicLink(folder)&&!Files.isSymbolicLink(folder.getParent()))
                for(File child:java.util.Optional.ofNullable(spaces.listFiles()).orElseGet(()->new File[0]))
                    if(SharedCipher.isID(child.getName()))ReminderReceiver.forgetDelivery(app,owner,child.getName());
            AccountLocalCleanup.diary(root.toPath(),owner);
        }
    }

    static final class MirrorRead {
        final DiaryModel model; final String stamp;
        final JSONObject checkpoint;
        MirrorRead(DiaryModel model,String stamp)throws Exception {
            this.model=model;this.stamp=stamp;
            JSONObject saved=model.root.optJSONObject(SYNC_CHECKPOINT);
            this.checkpoint=saved==null?null:new JSONObject(saved.toString());
        }
    }
    private String mirrorStamp() throws Exception {
        if(!isMirror())throw new IllegalStateException("仅共同手帐允许合并。");
        if(!base.exists())return "empty";
        java.security.MessageDigest hash=java.security.MessageDigest.getInstance("SHA-256");
        try(FileInputStream in=new FileInputStream(base)){
            byte[] bytes=new byte[32*1024];int n;long total=0;
            while((n=in.read(bytes))!=-1){total+=n;if(total>METADATA_LIMIT)throw new IOException("共同手帐记录过大。");hash.update(bytes,0,n);}
        }
        return java.util.Base64.getEncoder().encodeToString(hash.digest());
    }
    MirrorRead readMirror() throws Exception {
        synchronized(IO){
            if(!isMirror())throw new IllegalStateException("不是共同手帐。");
            return new MirrorRead(load(),mirrorStamp());
        }
    }
    /** Staged files are produced by the authenticated local coordinator, not remote paths. */
    String installMirror(DiaryModel candidate,Map<String,File> incoming,String expected) throws Exception {
        return installMirror(candidate,incoming,expected,null);
    }
    String installMirror(DiaryModel candidate,Map<String,File> incoming,String expected,JSONObject checkpoint) throws Exception {
        synchronized(IO){
            if(!isMirror()||expected==null)throw new IllegalStateException("共同手帐范围未确认。");
            ensureMirrorRoot();
            if(!mirrorStamp().equals(expected))throw new IOException("共同手帐已有较新改动，本次合并未写入。");
            if(candidate==null||incoming==null)throw new IllegalArgumentException("缺少待合并的数据。");
            DiaryModel checked=candidate.copy();
            if(checkpoint!=null)put(checked.root,SYNC_CHECKPOINT,new JSONObject(checkpoint.toString()));
            else if(base.exists()){
                // A normal local edit keeps the exact applied checkpoint from the same matching stamp.
                try(BufferedInputStream input=new BufferedInputStream(legacyReader.openRead(),64*1024)){
                    JSONObject previous=new JSONObject(new String(readBounded(input,METADATA_LIMIT),StandardCharsets.UTF_8));
                    put(checked.root,SYNC_CHECKPOINT,previous.optJSONObject(SYNC_CHECKPOINT));
                }
            }else put(checked.root,SYNC_CHECKPOINT,null);
            checked.validateReferences();Set<String> used=checked.usedMedia();
            Set<String> canonical=new HashSet<>();
            for(String key:used)if(!canonical.add(canonicalMediaID(key)))throw new IOException("共同照片编号重复。");
            for(String key:incoming.keySet())if(!used.contains(key))throw new IOException("待合并照片不属于这份手帐。");
            List<File> moved=new ArrayList<>();List<File> temp=new ArrayList<>();
            try {
                if(!used.isEmpty())ensureMedia();
                for(String key:used){
                    File target=photo(key), received=incoming.get(key);
                    if(received==null){if(!target.isFile())throw new IOException("共同手帐还缺照片，未写入。");continue;}
                    File next=new File(media,"merge-"+id()+".tmp");temp.add(next);
                    try(FileInputStream in=new FileInputStream(received)){writePhoto(in,next);}
                    validateBackupPhoto(next);
                    if(target.exists()){
                        if(!sameBytes(target,next))throw new IOException("同一照片编号下内容不同，本次合并未写入。");
                    }else{Files.move(next.toPath(),target.toPath(),StandardCopyOption.ATOMIC_MOVE);moved.add(target);}
                }
                if(!moved.isEmpty()&&!syncDirectory(media))throw new IOException("无法安全保存共同照片。");
                write(checked);
                return mirrorStamp();
            } catch(Exception fail) {
                try{if(mirrorStamp().equals(expected))for(File file:moved)file.delete();}catch(Exception uncertain){}
                throw fail;
            } finally {for(File file:temp)file.delete();}
        }
    }

    java.nio.file.attribute.BasicFileAttributes syncPhotoStamp(String storedID)throws IOException{
        synchronized(IO){
            // Media UUIDs are immutable: import and save write a new inode, not an in-place update.
            return Files.readAttributes(photo(storedID).toPath(),java.nio.file.attribute.BasicFileAttributes.class,
                java.nio.file.LinkOption.NOFOLLOW_LINKS);
        }
    }

    byte[] syncPhoto(String storedID)throws Exception {
        synchronized(IO){
            try(FileInputStream input=new FileInputStream(photo(storedID))){return readBounded(input,MAX_IMAGE);}
        }
    }

    private void requireFiles(Set<String> ids) throws IOException {
        for(String key:ids)if(!photo(key).isFile())
            throw new IOException("手帐缺少本地照片，未改动已有数据。");
    }

    private File photo(String key) {
        if(key==null || !mediaID(key))throw new IllegalArgumentException("照片编号无效。");
        return new File(media,key+".jpg");
    }

    private void ensureMedia() throws IOException {
        ensureMirrorRoot();
        if(!media.isDirectory()){
            if(!media.mkdir() && !media.isDirectory())throw new IOException("无法创建本地照片目录。");
            if(!syncDirectory(media.getParentFile()))throw new IOException("无法安全保存本地照片目录。");
        }
    }

    // Copy every referenced legacy photo without deleting the old copy until the new directory is durable.
    // A stopped migration can simply resume. Do not overwrite previously written UUIDs.
    private void migrateLegacyMedia(Set<String> used) throws IOException {
        if(!legacyMedia.isDirectory() || media.equals(legacyMedia) || used.isEmpty())return;
        List<File> migrated=new ArrayList<>();
        for(String key:used){
            File source=new File(legacyMedia,key+".jpg");
            if(!source.isFile())continue;
            ensureMedia();
            File destination=photo(key);
            if(destination.exists()){
                if(!sameBytes(source,destination))throw new IOException("迁移时发现同一照片编号的内容不同。未覆盖本地照片。");
            }else{
                File tmp=File.createTempFile("migrate-",".tmp",media);
                try(FileInputStream in=new FileInputStream(source);FileOutputStream out=new FileOutputStream(tmp)){
                    DiaryBackup.copyPhoto(in,out);
                    out.getFD().sync();
                    Files.move(tmp.toPath(),destination.toPath(),StandardCopyOption.ATOMIC_MOVE);
                }finally{tmp.delete();}
            }
            migrated.add(source);
        }
        if(!migrated.isEmpty()){
            requireFiles(used);
            if(!syncDirectory(media)||!syncDirectory(media.getParentFile()))throw new IOException("无法安全迁移本地照片。");
            for(File source:migrated)source.delete();
            syncDirectory(legacyMedia);
        }
    }

    private static boolean sameBytes(File first,File second) throws IOException {
        if(!first.isFile() || !second.isFile() || first.length()!=second.length())return false;
        try(InputStream a=new FileInputStream(first);InputStream b=new FileInputStream(second)){
            byte[] left=new byte[32 * 1024],right=new byte[left.length];
            for(;;){
                int n=block(a,left), m=block(b,right);
                if(n!=m)return false;
                if(n==0)return true;
                for(int i=0;i<n;i++)if(left[i]!=right[i])return false;
            }
        }
    }

    private static int block(InputStream in,byte[] bytes) throws IOException {
        int n=0;
        while(n<bytes.length){
            int count=in.read(bytes,n,bytes.length-n);
            if(count<0)break;
            n+=count;
        }
        return n;
    }

    String savePhoto(byte[] jpeg) throws Exception {
        synchronized(IO){
            ensureMedia();
            String key=id();
            File target=photo(key);
            try(InputStream in=new ByteArrayInputStream(jpeg)){
                writePhoto(in,target);
                if(!syncDirectory(media)){
                    target.delete();
                    throw new IOException("无法安全保存本地照片。");
                }
                ACTIVE_PHOTOS.put(photo(key).getPath(),System.nanoTime());
                return key;
            }
        }
    }

    void discardPhoto(String key) {
        synchronized(IO){
            if(key!=null && mediaID(key) && ACTIVE_PHOTOS.remove(photo(key).getPath())!=null && !previousPhotos.contains(key))photo(key).delete();
        }
    }

    Bitmap bitmap(String key,int max) {
        try{
            File source=photo(key);
            BitmapFactory.Options opt=new BitmapFactory.Options();opt.inJustDecodeBounds=true;
            BitmapFactory.decodeFile(source.toString(),opt);
            if(opt.outWidth<1 || opt.outHeight<1)return null;
            int sample=1;
            while(Math.max(opt.outHeight,opt.outWidth)/sample>Math.max(1,max))sample*=2;
            opt.inSampleSize=sample;opt.inJustDecodeBounds=false;
            return BitmapFactory.decodeFile(source.toString(),opt);
        }catch(Exception e){return null;}
    }

    interface Progress { void changed(int completedPhotos,int totalPhotos); }
    private static final Progress SILENT=(completed,total)->{};

    long mediaBytes(DiaryModel model) {
        synchronized(IO){
            long total=0;
            for(String key:model.usedMedia())total+=photo(key).length();
            return total;
        }
    }
    void writeBackup(DiaryModel model,OutputStream out,char[] password) throws Exception {
        writeBackup(model,out,password,SILENT);
    }
    void writeBackup(DiaryModel model,OutputStream out,char[] password,Progress progress) throws Exception {
        if(out==null)throw new IOException("无法写入文件。");
        synchronized(IO){
            long estimate=256L+model.diary.toString().getBytes(StandardCharsets.UTF_8).length;
            for(String key:model.usedMedia()){
                File f=photo(key);
                long size=f.length();
                if(size<4 || size>MAX_IMAGE)throw new IOException("有一张照片缺失或不支持备份。");
                estimate+=4L*((size+2)/3)+key.length()+16L;
                if(estimate>BACKUP_LIMIT)throw new IOException("备份超过当前 4 GiB 格式上限。");
            }
            if(password==null)DiaryBackup.write(model,out,key->new FileInputStream(photo(key)),progress::changed);
            else try(OutputStream enc=BackupCipher.encrypt(out,password)){
                DiaryBackup.write(model,enc,key->new FileInputStream(photo(key)),progress::changed);
            }
        }
    }

    static final class PasswordRequired extends IOException {
        private static final long serialVersionUID=1L;
        PasswordRequired(){super("这是一份加密备份，请输入口令。");}
    }

    Imported readBackup(InputStream input,char[] password) throws Exception {
        return readBackup(input,password,SILENT);
    }
    Imported readBackup(InputStream input,char[] password,Progress progress) throws Exception {
        if(input==null)throw new IOException("文件无法打开。");
        synchronized(IO){
            ensureMirrorRoot();
            BufferedInputStream in=new BufferedInputStream(input,64 * 1024);
            boolean encrypted=encryptedBackup(in);
            if(encrypted && password==null)throw new PasswordRequired();
            if(!encrypted && password!=null)throw new IOException("文件不是受支持的加密备份。");
            File staging=new File(rootDir,".restore-"+id());
            if(!staging.mkdir())throw new IOException("无法暂存备份照片。");
            ACTIVE_STAGING.add(staging);
            try{
                DiaryModel decoded;
                if(encrypted)try(InputStream plaintext=BackupCipher.decrypt(in,password)){
                    decoded=unpack(plaintext,staging,progress);
                }else decoded=unpack(in,staging,progress);
                checkConflicts(decoded,staging);
                return new Imported(decoded,staging);
            }catch(Exception | OutOfMemoryError e){dropStaging(staging);throw e;}
        }
    }

    private DiaryModel unpack(InputStream in,File staging,Progress progress) throws Exception {
        int[] completed={0};
        progress.changed(0,-1);
        DiaryModel model=DiaryBackup.read(in,(old,bytes)->{
            String key=canonicalMediaID(old);
            File staged=new File(staging,key+".jpg");
            writePhoto(bytes,staged);
            validateBackupPhoto(staged);
            progress.changed(++completed[0],-1);
            return key;
        });
        model.validateReferences();
        return model;
    }

    private void checkConflicts(DiaryModel model,File staging) throws IOException {
        for(String key:model.usedMedia()){
            File existing=photo(key), incoming=new File(staging,key+".jpg");
            if(existing.exists()&&!sameBytes(existing,incoming))
                throw new IOException("同一照片编号对应的内容不同。备份未恢复。");
        }
    }

    private static void validateBackupPhoto(File staged) throws IOException {
        // An Android decoder may display part of a truncated JPEG; require the final JPEG marker too.
        try(RandomAccessFile file=new RandomAccessFile(staged,"r")){
            if(file.length()<4)throw new IOException("照片数据不完整。");
            file.seek(file.length()-2);
            if(file.readUnsignedByte()!=0xff || file.readUnsignedByte()!=0xd9)
                throw new IOException("照片数据不完整。");
        }
        BitmapFactory.Options bounds=new BitmapFactory.Options();bounds.inJustDecodeBounds=true;
        BitmapFactory.decodeFile(staged.getPath(),bounds);
        int edge=Math.max(bounds.outWidth,bounds.outHeight);
        if(!"image/jpeg".equals(bounds.outMimeType) || bounds.outWidth<1 || bounds.outHeight<1
                || edge>8192 || (long)bounds.outWidth*bounds.outHeight>40_000_000L)
            throw new IOException("备份照片的尺寸无效。");
        BitmapFactory.Options thumb=new BitmapFactory.Options();int sample=1;
        while((edge+sample-1)/sample>64)sample*=2;
        thumb.inSampleSize=sample;
        Bitmap probe=BitmapFactory.decodeFile(staged.getPath(),thumb);
        if(probe==null)throw new IOException("备份照片无法解码。");
        probe.recycle();
    }

    final class Imported implements AutoCloseable {
        final DiaryModel model;
        private final File staging;
        private boolean closed;
        Imported(DiaryModel model,File staging){this.model=model;this.staging=staging;}
        void apply() throws Exception { apply(SILENT); }
        void apply(Progress progress) throws Exception {
            synchronized(IO){
                if(closed)throw new IOException("这次导入已关闭。");
                List<File> moved=new ArrayList<>();
                try{
                    Set<String> photos=model.usedMedia();
                    progress.changed(0,photos.size());
                    checkConflicts(model,staging);
                    if(!photos.isEmpty())ensureMedia();
                    int completed=0;
                    for(String key:photos){
                        File target=photo(key);
                        if(!target.exists()){
                            Files.move(new File(staging,key+".jpg").toPath(),target.toPath(),StandardCopyOption.ATOMIC_MOVE);
                            moved.add(target);
                        }
                        progress.changed(++completed,photos.size());
                    }
                    if(!moved.isEmpty() && !syncDirectory(media))throw new IOException("无法安全恢复本地照片。");
                    write(model);
                }catch(Exception e){
                    for(File f:moved)f.delete();
                    throw e;
                }finally{close();}
            }
        }
        @Override public void close(){synchronized(IO){if(!closed){closed=true;dropStaging(staging);}}}
    }

    private static void writePhoto(InputStream in,File file) throws Exception {
        if(!file.createNewFile())throw new IOException("照片文件与已有数据冲突。");
        try(FileOutputStream out=new FileOutputStream(file)){
            DiaryBackup.copyPhoto(in,out);
            out.getFD().sync();
        }catch(Exception | OutOfMemoryError e){file.delete();throw e;}
    }

    private void cleanOldOrphans(Set<String> used) {
        long now=System.currentTimeMillis();
        if(lastSweep>now-3_600_000L && lastSweep<=now)return;
        lastSweep=now;
        long cutoff=now-ORPHAN_GRACE;
        long monotonicNow=System.nanoTime();
        ACTIVE_PHOTOS.values().removeIf(added->monotonicNow-added>86_400_000_000_000L);
        File[] files=media.listFiles();
        if(files!=null)for(File file:files){
            String name=file.getName();
            String key=name.endsWith(".jpg")?name.substring(0,name.length()-4):"";
            if(file.lastModified()<cutoff && ((name.startsWith("migrate-")||name.startsWith("merge-"))&&name.endsWith(".tmp")
                    || mediaID(key) && !used.contains(key) && !ACTIVE_PHOTOS.containsKey(file.getPath())))file.delete();
        }
        File[] pending=rootDir.listFiles();
        if(pending!=null)for(File f:pending)if(f.lastModified()<cutoff && !ACTIVE_STAGING.contains(f)){
            if(f.getName().startsWith(".restore-"))dropStaging(f);
            else if(f.getName().startsWith("diary-") && f.getName().endsWith(".commit"))f.delete();
        }
    }

    private static void dropStaging(File folder) {
        File[] entries=folder.listFiles();
        if(entries!=null)for(File path:entries)path.delete();
        folder.delete();ACTIVE_STAGING.remove(folder);
    }

    private static boolean syncDirectory(File directory) {
        try {
            java.io.FileDescriptor fd=Os.open(directory.getPath(),OsConstants.O_RDONLY,0);
            try{Os.fsync(fd);return true;}finally{Os.close(fd);}
        }catch(Exception ignored){return false;}
    }

    private static byte[] head(BufferedInputStream in,int size) throws IOException {
        in.mark(size);
        byte[] bytes=new byte[size];
        int offset=0;
        while(offset<size){
            int read=in.read(bytes,offset,size-offset);
            if(read==-1)break;offset+=read;
        }
        in.reset();
        return offset<size?Arrays.copyOf(bytes,offset):bytes;
    }

    private static boolean prefix(BufferedInputStream in,byte[] want) throws IOException {
        return Arrays.equals(want,head(in,want.length));
    }
    private static boolean encryptedBackup(BufferedInputStream in) throws IOException {
        return BackupCipher.recognizes(head(in,BackupCipher.MAGIC_SIZE));
    }

    static byte[] readBounded(InputStream in,int limit) throws Exception {
        if (in==null) throw new IllegalArgumentException("文件无法打开。");
        try (ByteArrayOutputStream data=new ByteArrayOutputStream()) {
            byte[] buf=new byte[8192]; int n;
            while ((n=in.read(buf))!=-1) {
                if (n>limit-data.size()) throw new IllegalArgumentException("文件超过此版本支持的大小。");
                data.write(buf,0,n);
            }
            return data.toByteArray();
        }
    }
    static byte[] picture(Context context, Uri uri) throws Exception {
        BitmapFactory.Options bounds=new BitmapFactory.Options();bounds.inJustDecodeBounds=true;
        try(InputStream in=context.getContentResolver().openInputStream(uri)){
            if(in==null)throw new IllegalArgumentException("文件无法打开。");
            BitmapFactory.decodeStream(in,null,bounds);
        }
        if(bounds.outWidth<1||bounds.outHeight<1)throw new IllegalArgumentException("系统不能读取这张图片。");
        int orientation=1;
        try(InputStream exif=context.getContentResolver().openInputStream(uri)){
            if(exif!=null)orientation=new ExifInterface(exif).getAttributeInt(ExifInterface.TAG_ORIENTATION,1);
        }catch(Exception ignored){/* Missing or unsupported EXIF is not a decode failure. */}
        BitmapFactory.Options options=new BitmapFactory.Options();
        options.inSampleSize=PhotoSizing.sample(bounds.outWidth,bounds.outHeight);
        Bitmap pic;
        try(InputStream in=context.getContentResolver().openInputStream(uri)){
            if(in==null)throw new IllegalArgumentException("文件无法打开。");
            pic=BitmapFactory.decodeStream(in,null,options);
        }
        if(pic==null)throw new IllegalArgumentException("照片无法解码。");
        try {
            // Keep enough detail from the coarse sample; resize from at least 2200 px when possible.
            int width=pic.getWidth(),height=pic.getHeight(),longEdge=Math.max(width,height);
            if(longEdge>PhotoSizing.LONG_EDGE){
                Bitmap scaled=Bitmap.createScaledBitmap(pic,PhotoSizing.fit(width,longEdge),PhotoSizing.fit(height,longEdge),true);
                if(scaled!=pic)pic.recycle();
                pic=scaled;
            }
            Matrix matrix=new Matrix();
            switch(orientation) {
                case 2: matrix.setScale(-1,1); break;
                case 3: matrix.setRotate(180); break;
                case 4: matrix.setScale(1,-1); break;
                case 5: matrix.setRotate(90); matrix.postScale(-1,1); break;
                case 6: matrix.setRotate(90); break;
                case 7: matrix.setRotate(-90); matrix.postScale(-1,1); break;
                case 8: matrix.setRotate(-90); break;
                default: break;
            }
            if (!matrix.isIdentity()) {
                Bitmap rotate=Bitmap.createBitmap(pic,0,0,pic.getWidth(),pic.getHeight(),matrix,true);
                if (rotate!=pic) pic.recycle(); pic=rotate;
            }
            return encodeJpeg(pic);
        } finally { pic.recycle(); }
    }
    static byte[] encodeJpeg(Bitmap pic) throws Exception {
        Bitmap source=pic;
        try(ByteArrayOutputStream jpeg=new ByteArrayOutputStream()){
            if(pic.hasAlpha()){
                source=Bitmap.createBitmap(pic.getWidth(),pic.getHeight(),Bitmap.Config.ARGB_8888);
                Canvas canvas=new Canvas(source);
                canvas.drawColor(Color.WHITE);
                canvas.drawBitmap(pic,0f,0f,null);
                source.setHasAlpha(false);
            }
            if(!source.compress(Bitmap.CompressFormat.JPEG,82,jpeg)||jpeg.size()>DiaryModel.MAX_IMAGE)
                throw new IllegalArgumentException("无法保存照片。");
            return jpeg.toByteArray();
        }finally{if(source!=pic)source.recycle();}
    }
}
