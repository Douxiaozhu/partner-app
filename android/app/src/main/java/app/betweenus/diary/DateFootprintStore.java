package app.betweenus.diary;

import android.app.Activity;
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

/** Local encrypted sample file, neither journal media nor synced/backed-up data. */
final class DateFootprintStore {
    private static final String KEY="Partner-DateFootprint-v1";
    private final AtomicFile file;
    private final String scope;

    DateFootprintStore(Activity host,UUID date,String owner)throws IOException{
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

    List<DateFootprintSampler.Point> read()throws Exception{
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
        List<DateFootprintSampler.Point> saved=read();
        if(saved.size()>=DateFootprintSampler.MAX_POINTS||
                (!saved.isEmpty()&&saved.get(saved.size()-1).measured>=point.measured))
            throw new IOException("sample not newer or full");
        saved.add(point);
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
    void clear(){file.delete();}
}
