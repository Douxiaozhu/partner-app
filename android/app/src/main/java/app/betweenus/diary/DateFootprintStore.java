package app.betweenus.diary;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONArray;
import org.json.JSONObject;

/** Device-encrypted samples. Only an explicitly enabled personal backup may export the current owner. */
final class DateFootprintStore {
    private static final String KEY="Partner-DateFootprint-v1";
    private final AtomicFile file;
    private final String scope;

    DateFootprintStore(Context host,UUID date,String owner)throws IOException{
        if(!"offline".equals(owner)&&!owner.matches("[a-z][a-z0-9_]{3,23}"))throw new IOException("invalid owner");
        File folder=new File(new File(host.getNoBackupFilesDir(),"private-date-footprints-v1"),owner);
        if(!folder.isDirectory()&&!folder.mkdirs())throw new IOException("private store unavailable");
        scope=owner+":"+date;
        file=new AtomicFile(new File(folder,date.toString()+".bin"));
    }
    private static synchronized SecretKey key()throws Exception{
        KeyStore store=KeyStore.getInstance("AndroidKeyStore");store.load(null);
        if(store.containsAlias(KEY))return (SecretKey)store.getKey(KEY,null);
        KeyGenerator generator=KeyGenerator.getInstance("AES","AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(KEY,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build());
        return generator.generateKey();
    }
    private void setScope(Cipher cipher){cipher.updateAAD(scope.getBytes(StandardCharsets.UTF_8));}

    private static final Object LOCK=new Object();
    List<DateFootprintSampler.Point> read()throws Exception{
        synchronized(LOCK){return readLocked();}
    }
    private List<DateFootprintSampler.Point> readLocked()throws Exception{
        byte[] sealed;
        try(java.io.FileInputStream in=file.openRead()){
            sealed=new byte[32_769];
            int used=0,n;
            while(used<sealed.length && (n=in.read(sealed,used,sealed.length-used))!=-1)used+=n;
            if(used<29||used>=sealed.length)throw new IOException("invalid private samples");
            sealed=Arrays.copyOf(sealed,used);
        }catch(FileNotFoundException missing){return new ArrayList<>();}
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,sealed,0,12));
        setScope(c);
        JSONArray rows=new JSONArray(new String(c.doFinal(sealed,12,sealed.length-12),StandardCharsets.UTF_8));
        if(rows.length()>DateFootprintSampler.MAX_POINTS)throw new IOException("invalid private samples");
        ArrayList<DateFootprintSampler.Point> safe=new ArrayList<>();
        long previous=0;
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.getJSONObject(i);
            double lat=row.getDouble("lat"),lon=row.getDouble("lon"),accuracy=row.getDouble("accuracy");
            long measured=row.getLong("measured");
            if(!ContactLocationWire.validFix(lat,lon,accuracy,measured)||measured<=previous)throw new IOException("invalid private sample");
            safe.add(new DateFootprintSampler.Point(lat,lon,accuracy,measured));previous=measured;
        }
        return safe;
    }
    void append(DateFootprintSampler.Point point)throws Exception{
        synchronized(LOCK){
            List<DateFootprintSampler.Point> saved=readLocked();
            if(saved.size()>=DateFootprintSampler.MAX_POINTS||
                    (!saved.isEmpty()&&saved.get(saved.size()-1).measured>=point.measured))
                throw new IOException("sample not newer or full");
            saved.add(point);
            replace(saved);
        }
    }
    private void replace(List<DateFootprintSampler.Point> saved)throws Exception{
        JSONArray payload=new JSONArray();
        for(DateFootprintSampler.Point p:saved)payload.put(new JSONObject().put("lat",p.lat)
             .put("lon",p.lon).put("accuracy",p.accuracy).put("measured",p.measured));
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.ENCRYPT_MODE,key());setScope(c);
        byte[] iv=c.getIV();if(iv.length!=12)throw new IOException("invalid nonce");
        byte[] tail=c.doFinal(payload.toString().getBytes(StandardCharsets.UTF_8));
        FileOutputStream out=file.startWrite();
        try{out.write(iv);out.write(tail);file.finishWrite(out);}
        catch(IOException e){file.failWrite(out);throw e;}
    }
    void clear(){synchronized(LOCK){file.delete();}}

    private static void requireOwner(String owner)throws IOException{
        if(owner==null||"offline".equals(owner)||!owner.matches("[a-z][a-z0-9_]{3,23}"))
            throw new IOException("invalid track owner");
    }
    static PrivateBackup.Tracks snapshot(Context host,String owner)throws Exception{
        requireOwner(owner);
        synchronized(LOCK){
            PrivateBackup.Tracks result=new PrivateBackup.Tracks();
            File folder=new File(new File(host.getNoBackupFilesDir(),"private-date-footprints-v1"),owner);
            if(!folder.exists())return result;
            if(java.nio.file.Files.isSymbolicLink(folder.toPath()))throw new IOException("invalid track folder");
            String[] entries=folder.list();
            if(entries==null)throw new IOException("unavailable tracks");
            int total=0;
            for(String entry:entries){
                if(entry.endsWith(".bin.bak"))entry=entry.substring(0,entry.length()-4);
                if(!entry.endsWith(".bin"))continue;
                UUID id=UUID.fromString(entry.substring(0,entry.length()-4));
                if(!(id+".bin").equals(entry))throw new IOException("invalid track name");
                if(result.containsKey(id))continue;
                List<DateFootprintSampler.Point> points=new DateFootprintStore(host,id,owner).readLocked();
                if(points.isEmpty())throw new IOException("missing private track");
                if(result.size()>=PrivateBackup.MAX_TRACKS||(total+=points.size())>PrivateBackup.MAX_POINTS)
                    throw new PrivateBackup.TooLarge();
                result.put(id,points);
            }
            return result;
        }
    }
    interface Commit {void run()throws Exception;}
    static void restore(Context host,String owner,PrivateBackup.Tracks incoming,Commit commit)throws Exception{
        requireOwner(owner);
        synchronized(LOCK){
            // Re-seal with THIS device's key and scope. Preserve unrelated dates.
            PrivateBackup.Tracks old=snapshot(host,owner);
            List<UUID> touched=new ArrayList<>();
            try{
                for(UUID id:incoming.keySet()){
                    DateFootprintStore target=new DateFootprintStore(host,id,owner);
                    touched.add(id);
                    target.replace(incoming.get(id));
                    List<DateFootprintSampler.Point> current=target.readLocked();
                    if(current.size()!=incoming.get(id).size())throw new IOException("missing private track");
                    for(int i=0;i<current.size();i++){
                        DateFootprintSampler.Point a=current.get(i),b=incoming.get(id).get(i);
                        if(a.measured!=b.measured||a.lat!=b.lat||a.lon!=b.lon||a.accuracy!=b.accuracy)
                            throw new IOException("changed private track");
                    }
                }
                commit.run();
            }catch(Exception | OutOfMemoryError error){
                for(UUID id:touched)try{
                    DateFootprintStore target=new DateFootprintStore(host,id,owner);
                    if(old.containsKey(id))target.replace(old.get(id));else target.clear();
                }catch(Exception rollback){error.addSuppressed(rollback);}
                throw error;
            }
        }
    }
}
