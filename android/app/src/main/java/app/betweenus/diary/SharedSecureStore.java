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
    private static final Object VAULT_WRITE=new Object();
    private static final String ALIAS="Partner-SharedLocal-v1";
    private final SharedPreferences prefs;
    private final Context app;
    SharedSecureStore(Context c){app=c.getApplicationContext();prefs=c.getSharedPreferences("partner_shared_secure_v1",Context.MODE_PRIVATE);}
    private static synchronized SecretKey key() throws Exception {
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
        if(!"last_session".equals(name)){synchronized(VAULT_WRITE){store(name,value);}return;}
        synchronized(ReminderReceiver.class){
            String prior;try{prior=get(name);}catch(Exception damaged){prior="invalid";}
            if(!java.util.Objects.equals(prior,value)) {
                // Session replacement invalidates mirror selection before the new account may see any data.
                ReminderReceiver.detach(app,null,value==null);
            }
            synchronized(VAULT_WRITE){store(name,value);}
        }
    }
    // Resolve the owner from the active device session, never from an intent, binding or diary.
    private String cycleSlot() throws Exception {
        String raw = get("last_session");
        if (raw == null) return "cycle-v1:device-only";
        String user = new org.json.JSONObject(raw).getString("name");
        if (!user.equals(SharedCipher.username(user))) throw new java.io.IOException();
        return "cycle-v1:" + user;
    }
    static final class CycleVersion {
        final String slot, json;
        CycleVersion(String slot, String json) { this.slot = slot; this.json = json; }
    }
    CycleVersion loadCycle() throws Exception {
        synchronized (VAULT_WRITE) {
            String slot = cycleSlot();
            return new CycleVersion(slot, get(slot));
        }
    }
    CycleVersion replaceCycle(CycleVersion prior, String json) throws Exception {
        synchronized (VAULT_WRITE) {
            String slot = cycleSlot();
            if (!prior.slot.equals(slot) || !java.util.Objects.equals(get(slot), prior.json))
                throw new java.io.InterruptedIOException();
            store(slot, json);
            return new CycleVersion(slot, json);
        }
    }
    void putBackup(String expectedSession,String owner,String value)throws Exception{
        synchronized(VAULT_WRITE){
            if(expectedSession==null||!expectedSession.equals(get("last_session"))||
                !owner.equals(new org.json.JSONObject(expectedSession).getString("name")))
                throw new java.io.InterruptedIOException();
            store("private-backup:"+owner,value);
        }
    }
    String cacheMissingProfile(String expectedSession,String owner,AccountDetails profile)throws Exception{
        synchronized(VAULT_WRITE){
            if(expectedSession==null||!expectedSession.equals(get("last_session"))||
                !owner.equals(new org.json.JSONObject(expectedSession).getString("name"))||!profile.complete())
                throw new java.io.InterruptedIOException();
            String key="profile:"+owner;
            String current=get(key);
            if(current!=null)return current;
            String encoded=profile.wire().toString();
            store(key,encoded);
            return encoded;
        }
    }
    boolean hasSubmission(){
        for(String key:prefs.getAll().keySet())if(key.startsWith("chat-pending:"))return true;
        return false;
    }
    void saveSubmission(String key,String owner,String token,String circle,ContactChat.Pending packet,
                        String value,boolean insert)throws Exception{
        synchronized(VAULT_WRITE){
            if(!key.startsWith("chat-pending:"+owner+":"))throw new IllegalArgumentException();
            String prior=get(key);
            if(prior==null&&!insert)return;
            if(prior!=null&&!ContactResumePolicy.Submission.matches(prior,packet)){
                if(insert)throw new java.io.IOException("pending submission changed");
                return; // A delayed acknowledgment must never clear a later submission.
            }
            if(value!=null){
                String raw=get("last_session");
                if(raw==null)throw new java.io.InterruptedIOException();
                org.json.JSONObject session=new org.json.JSONObject(raw);
                if(!owner.equals(session.optString("name"))||!token.equals(session.optString("token"))
                    ||!circle.equals(get("circle:"+owner+":"+packet.space)))throw new java.io.InterruptedIOException();
            }
            store(key,value);
        }
    }
    private void store(String name,String value) throws Exception {
        if(value==null){if(!prefs.edit().remove(name).commit())throw new IllegalStateException();return;}
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.ENCRYPT_MODE,key());
        c.updateAAD(name.getBytes(StandardCharsets.UTF_8));byte[] nonce=c.getIV(),tail=c.doFinal(value.getBytes(StandardCharsets.UTF_8));
        if(nonce.length!=12)throw new IllegalStateException();
        byte[] buffer=Arrays.copyOf(nonce,nonce.length+tail.length);System.arraycopy(tail,0,buffer,nonce.length,tail.length);
        if(!prefs.edit().putString(name,Base64.getEncoder().encodeToString(buffer)).commit())throw new IllegalStateException();
    }
    void forgetAccount(String user) throws Exception {
        if(!user.equals(SharedCipher.username(user)))throw new java.io.IOException("device cleanup was not confirmed");
        java.util.Set<String> chatFiles=new java.util.HashSet<>();
        java.util.Set<String> existing=prefs.getAll().keySet();
        String cachePrefix="chat-cache:"+user+":";
        for(String k:existing)if(k.startsWith(cachePrefix)&&AccountLocalCleanup.knownHash(k.substring(cachePrefix.length())))
            chatFiles.add(k.substring(cachePrefix.length()));
        boolean failed=false;
        try{
            String raw=get("chat-scope:"+user);
            if(raw!=null){
                org.json.JSONObject chat=new org.json.JSONObject(raw);
                String hash=AccountLocalCleanup.chatHash(chat.optString("space"),chat.optString("actor"),chat.optString("peer"));
                if(hash==null)failed=true;else chatFiles.add(hash);
            }
        }catch(Exception unknownLegacy){failed=true;}
        synchronized(ReminderReceiver.class){
            // Clear a session only if it belongs to the account actually deleted.
            try{
                String raw=get("last_session");
                if(raw!=null&&user.equals(new org.json.JSONObject(raw).optString("name")))put("last_session",null);
            }catch(Exception unreadable){failed=true;}
            ReminderReceiver.detach(app,user,true);
        }
        boolean filesCleared=true;
        try{DiaryStore.removeAccountCaches(app,user);}
        catch(Exception failure){failed=true;filesCleared=false;}
        try {
            synchronized(PartnerContactActivity.HISTORY_IO){AccountLocalCleanup.chat(app.getNoBackupFilesDir().toPath(),chatFiles);}
        }catch(Exception failure){failed=true;filesCleared=false;}
        synchronized(VAULT_WRITE){
            SharedPreferences.Editor edit=prefs.edit();
            for(String k:prefs.getAll().keySet())if(AccountLocalCleanup.key(k,user)){
                // Retain only the known hashed cleanup registry on a failed filesystem pass.
                if(!filesCleared&&(k.equals("chat-scope:"+user)||k.startsWith(cachePrefix)))continue;
                edit.remove(k);
            }
            if(!edit.commit()||failed)throw new java.io.IOException("device cleanup was not confirmed");
        }
    }
}
