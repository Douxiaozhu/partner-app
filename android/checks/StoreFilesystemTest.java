package app.betweenus.diary;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import static app.betweenus.diary.DiaryModel.*;

/** Exercises real DiaryStore/DiaryBackup/BackupCipher and filesystem I/O with Android services stubbed. */
public final class StoreFilesystemTest {
    private static int checks;
    private static void verify(boolean value,String label){if(!value)throw new AssertionError(label);checks++;}
    private interface Work {void run() throws Exception;}
    private static void rejected(Work work,String label) throws Exception {
        try{work.run();}catch(Exception expected){checks++;return;}throw new AssertionError(label);
    }
    public static void main(String[] args) throws Exception {
        Path dir=Paths.get(args[0]),root=dir.resolve("private");Files.createDirectories(root);
        Path metadata=root.resolve("between-us.json"),photos=dir.resolve("files").resolve("media");
        DiaryStore disk=new DiaryStore(new Context(root.toFile()));
        DiaryModel legacy=new DiaryModel();
        String jid=id(),pid=id();
        byte[] photo={(byte)255,(byte)216,1,7,(byte)255,(byte)217};
        put(legacy.media,pid,Base64.getEncoder().encodeToString(photo));
        legacy.save("journals",object("id",jid,"title","旧照片","when",1709164800000L,"photos",new JSONArray().put(pid)));
        Files.write(metadata,legacy.root.toString().getBytes(StandardCharsets.UTF_8));
        DiaryModel migrated=disk.load();
        String fresh=array(migrated.get("journals",jid),"photos").getString(0);
        verify(pid.equals(fresh),"legacy inline attachment keeps original UUID");
        verify(Arrays.equals(photo,Files.readAllBytes(photos.resolve(fresh+".jpg"))),"migration preserves attachment bytes");
        verify(!Files.readString(metadata).contains(Base64.getEncoder().encodeToString(photo)),"metadata contains no Base64");
        verify(disk.load().usedMedia().contains(fresh),"second load retains migration");
        // Re-create compact local metadata whose photos still live under the earlier private path.
        Path oldMedia=Files.createDirectories(root.resolve("media"));
        Files.move(photos.resolve(fresh+".jpg"),oldMedia.resolve(fresh+".jpg"));
        verify(disk.load().usedMedia().contains(fresh),"compact on-disk upgrade migrates the old private photo location");
        verify(!Files.exists(oldMedia.resolve(fresh+".jpg"))&&Arrays.equals(photo,Files.readAllBytes(photos.resolve(fresh+".jpg"))),
               "legacy media is released only after identical filesDir copy");
        DiaryModel missing=migrated.copy();
        String missingID=id();missing.addPhotos("journals",jid,Collections.singletonList(missingID));
        byte[] before=Files.readAllBytes(metadata);
        rejected(()->disk.write(missing),"cannot commit a non-existent photo");
        verify(Arrays.equals(before,Files.readAllBytes(metadata)),"missing photo leaves metadata untouched");

        char[] password="山水 Test pass 2026".toCharArray();
        ByteArrayOutputStream encrypted=new ByteArrayOutputStream();
        disk.writeBackup(migrated,encrypted,password);
        rejected(()->disk.readBackup(new ByteArrayInputStream(encrypted.toByteArray()),null),"encrypted requires password");
        rejected(()->disk.readBackup(new ByteArrayInputStream(encrypted.toByteArray()),"wrong password".toCharArray()),"wrong password rejected");
        byte[] truncated=Arrays.copyOf(encrypted.toByteArray(),encrypted.size()-1);
        rejected(()->disk.readBackup(new ByteArrayInputStream(truncated),password),"truncated encrypted footer rejected");
        verify(Arrays.equals(before,Files.readAllBytes(metadata)),"failed import leaves metadata untouched");
        try( DiaryStore.Imported peek=disk.readBackup(new ByteArrayInputStream(encrypted.toByteArray()),password)){
            verify(peek.model.usedMedia().size()==1,"encrypted import stages photo");
        }
        verify(Arrays.equals(before,Files.readAllBytes(metadata)),"cancelled restore leaves data unchanged");
        try(DiaryStore.Imported restore=disk.readBackup(new ByteArrayInputStream(encrypted.toByteArray()),password)){restore.apply();}
        DiaryModel after=disk.load();
        verify(after.get("journals",jid)!=null&&after.usedMedia().size()==1,"encrypted restore works across load");
        verify(after.usedMedia().contains(fresh)&&Files.exists(photos.resolve(fresh+".jpg")),
               "identical existing UUID reuses the original photo file");
        byte[] conflict=photo.clone(); conflict[3]=9;
        put(legacy.media,pid,Base64.getEncoder().encodeToString(conflict));
        byte[] beforeConflict=Files.readAllBytes(metadata);
        rejected(()->disk.readBackup(new ByteArrayInputStream(legacy.root.toString().getBytes(StandardCharsets.UTF_8)),null),
                 "same UUID with different bytes rejected before restore confirmation");
        verify(Arrays.equals(beforeConflict,Files.readAllBytes(metadata))&&Arrays.equals(photo,Files.readAllBytes(photos.resolve(fresh+".jpg"))),
               "photo collision leaves both existing diary and media intact");
        put(legacy.media,pid,Base64.getEncoder().encodeToString(Arrays.copyOf(photo,photo.length-1)));
        rejected(()->disk.readBackup(new ByteArrayInputStream(legacy.root.toString().getBytes(StandardCharsets.UTF_8)),null),
                 "decoder never approves an attachment missing its final JPEG marker");
        String key=after.usedMedia().iterator().next();
        after.removePhoto("journals",jid,key);disk.write(after);
        verify(!Files.exists(photos.resolve(key+".jpg")),"removed photo pruned without deleting journal");
        verify(disk.load().get("journals",jid)!=null,"journal retained after single photo removal");

        byte[] large=new byte[7*1024*1024];
        large[0]=(byte)255;large[1]=(byte)216;large[large.length-2]=(byte)255;large[large.length-1]=(byte)217;
        List<String> many=new ArrayList<>();
        for(int i=0;i<10;i++){large[2]=(byte)i;many.add(disk.savePhoto(large));}
        after.addPhotos("journals",jid,many);disk.write(after);
        verify(Files.size(metadata)<2048,"70 MiB photos are not in metadata");
        Path export=dir.resolve("large.json");
        try(OutputStream out=Files.newOutputStream(export)){disk.writeBackup(after,out,null);}
        verify(Files.size(export)>72L*1024*1024,"stream backup exceeds former 72 MiB cap");
        try(InputStream in=Files.newInputStream(export); DiaryStore.Imported restore=disk.readBackup(in,null)){
            verify(restore.model.usedMedia().size()==10,"streaming import stages every attachment");
            restore.apply();
        }
        verify(disk.load().usedMedia().size()==10,"large restore remains valid after restart");
        String scope="11111111-1111-4111-8111-111111111111";
        DiaryStore a=new DiaryStore(new Context(root.toFile()),"alice",scope);
        DiaryStore b=new DiaryStore(new Context(root.toFile()),"bobby",scope);
        byte[] privateBefore=Files.readAllBytes(metadata);
        DiaryStore.MirrorRead blank=a.readMirror();
        verify(blank.model.list("journals").isEmpty(),"mirror does not see private records");
        verify(b.readMirror().model.list("journals").isEmpty(),"second account starts isolated");
        DiaryModel next=new DiaryModel();
        String note=id(),sharedPhoto=id();
        next.save("journals",object("id",note,"title","共同回忆","when",1709164800000L,"photos",new JSONArray().put(sharedPhoto)));
        put(next.media,sharedPhoto,sharedPhoto);
        rejected(()->a.installMirror(next,Collections.emptyMap(),blank.stamp),"mirror install refuses missing photos before modifying anything");
        Path staged=dir.resolve("staged-mirror.jpg");Files.write(staged,photo);
        String stamp=a.installMirror(next,Collections.singletonMap(sharedPhoto,staged.toFile()),blank.stamp);
        verify(a.readMirror().model.get("journals",note)!=null,"shared snapshot and verified attachment written to its mirror");
        verify(b.readMirror().model.get("journals",note)==null,"same pair ID with second account still isolated");
        rejected(()->a.installMirror(next,Collections.emptyMap(),blank.stamp),"stale remote sync cannot overwrite newer local snapshot");
        Files.write(staged,conflict);
        rejected(()->a.installMirror(next,Collections.singletonMap(sharedPhoto,staged.toFile()),stamp),"same attachment UUID with different bytes rejected");
        rejected(()->a.writePrivateStream(new ByteArrayOutputStream()),"shared mirror can never be a private cloud source");
        verify(a.readMirror().stamp.equals(stamp),"failed mirror install preserves committed metadata");
        verify(Arrays.equals(privateBefore,Files.readAllBytes(metadata)),"all shared operations leave original library untouched");
        rejected(()->new DiaryStore(new Context(root.toFile()),"../private",scope),"reject scope path traversal");
        System.out.println(checks+" real filesystem and streaming checks passed");
    }
}
