package app.betweenus.diary;
import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.security.KeyStore;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class SharedSecureStore {
    private static final String ALIAS="Partner-SharedLocal-v1";
    private final SharedPreferences prefs;
    SharedSecureStore(Context c){prefs=c.getSharedPreferences("partner_shared_secure_v1",Context.MODE_PRIVATE);}
    private SecretKey key() throws Exception {
        KeyStore ks=KeyStore.getInstance("AndroidKeyStore");ks.load(null);
        if(ks.containsAlias(ALIAS))return (SecretKey)ks.getKey(ALIAS,null);
        KeyGenerator kg=KeyGenerator.getInstance("AES","AndroidKeyStore");
        kg.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build());
        return kg.generateKey();
    }
    String get(String name) throws Exception {
        String text=prefs.getString(name,null); if(text==null)return null;
        byte[] payload=Base64.getDecoder().decode(text);if(payload.length<29)throw new IllegalStateException();
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,payload,0,12));
        c.updateAAD(name.getBytes(StandardCharsets.UTF_8));
        return new String(c.doFinal(payload,12,payload.length-12),StandardCharsets.UTF_8);
    }
    void put(String name,String value) throws Exception {
        if(value==null){if(!prefs.edit().remove(name).commit())throw new IllegalStateException();return;}
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.ENCRYPT_MODE,key());
        c.updateAAD(name.getBytes(StandardCharsets.UTF_8));byte[] nonce=c.getIV(),tail=c.doFinal(value.getBytes(StandardCharsets.UTF_8));
        if(nonce.length!=12)throw new IllegalStateException();
        byte[] buffer=Arrays.copyOf(nonce,nonce.length+tail.length);System.arraycopy(tail,0,buffer,nonce.length,tail.length);
        if(!prefs.edit().putString(name,Base64.getEncoder().encodeToString(buffer)).commit())throw new IllegalStateException();
    }
    void forgetAccount(String user) throws Exception {
        SharedPreferences.Editor edit=prefs.edit();
        for(String k:prefs.getAll().keySet()){
            if(k.equals("last_session")||k.equals("chat-scope:"+user)||k.equals("account:"+user)||k.equals("profile:"+user)||k.startsWith("circle:"+user+":")||k.startsWith("edit:"+user+":")||k.startsWith("journal-agree:"+user+":")||k.startsWith("journal-seed:"+user+":")||k.equals("journal-enabled:"+user))
                edit.remove(k);
        }
        if(!edit.commit())throw new java.io.IOException("device cleanup was not confirmed");
    }

}
