package app.betweenus.diary;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** AES-GCM interoperable with CryptoKit. No shared-circle key goes into any API payload. */
final class SharedCipher {
    static final String HOST = "https://partner-sync.shidoudou.ccwu.cc";
    private static final SecureRandom random = new SecureRandom();
    private static final String HEX = "[0-9a-f]{64}";
    static String newKey() {
        byte[] v=new byte[32];random.nextBytes(v);StringBuilder s=new StringBuilder();
        for(byte b:v){s.append(Character.forDigit((b&255)>>>4,16));s.append(Character.forDigit(b&15,16));}
        return s.toString();
    }
    static String key(String raw) {
        String s=raw.trim();if(!s.matches(HEX))throw new IllegalArgumentException("请填写完整的同步密钥。");return s;
    }
    static String username(String raw) {
        String s=raw.trim().toLowerCase(java.util.Locale.ROOT);
        if(!s.matches("[a-z][a-z0-9_]{3,23}"))throw new IllegalArgumentException("用户名用 4–24 位英文字母、数字或下划线，开头必须是字母。");return s;
    }
    static boolean isID(String id){return id!=null&&id.matches("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");}
    static String bundle(String space,String invite,String spaceKey){
        if(!isID(space))throw new IllegalArgumentException("共同空间编号无效。");
        return "partner3."+space+"."+key(invite)+"."+key(spaceKey);
    }
    static String[] invite(String text) {
        if(text==null||text.length()>4096||text.getBytes(StandardCharsets.UTF_8).length>4096)
            throw new IllegalArgumentException("请复制完整的绑定码。");
        // Accept the shared message, but never guess between two invitations.
        String code=null;
        for(String line:text.split("[\\r\\n\\u000B\\f\\u0085\\u2028\\u2029]")){
            String candidate=line.replaceAll("^[\\t\\p{Zs}]+|[\\t\\p{Zs}]+$","");
            if(!candidate.startsWith("partner3."))continue;
            if(code!=null)throw new IllegalArgumentException("请复制完整的绑定码。");
            code=candidate;
        }
        String[] parts=code==null?new String[0]:code.split("\\.",-1);
        if(parts.length!=4||!isID(parts[1])||!parts[2].matches(HEX)||!parts[3].matches(HEX))
            throw new IllegalArgumentException("请复制完整的绑定码。");
        return new String[]{parts[1],parts[2],parts[3]};
    }
    static byte[] bytes(String raw) {
        String s=key(raw);byte[] b=new byte[32];for(int i=0;i<b.length;i++)b[i]=(byte)Integer.parseInt(s.substring(i*2,i*2+2),16);
        return b;
    }
    private static byte[] aad(String space,String id) {
        String re="[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}";
        if(!space.matches(re)||!id.matches(re))throw new IllegalArgumentException("同步记录编号无效。");
        return ("partner-shared-v3\n"+space+"\n"+id).getBytes(StandardCharsets.UTF_8);
    }
    static String seal(String space,String id,String key,String clear)throws Exception {
        byte[] plain=clear.getBytes(StandardCharsets.UTF_8);
        if(plain.length>6000)throw new IllegalArgumentException("这条记录太长，缩短文字后再保存。");
        byte[] nonce=new byte[12];random.nextBytes(nonce);
        Cipher aes=Cipher.getInstance("AES/GCM/NoPadding");
        aes.init(Cipher.ENCRYPT_MODE,new SecretKeySpec(bytes(key),"AES"),new GCMParameterSpec(128,nonce));
        aes.updateAAD(aad(space,id));
        byte[] cipher=aes.doFinal(plain);
        byte[] all=new byte[nonce.length+cipher.length];
        System.arraycopy(nonce,0,all,0,nonce.length);System.arraycopy(cipher,0,all,nonce.length,cipher.length);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(all);
    }
    static String open(String space,String id,String key,String encoded)throws Exception {
        if(!encoded.matches("[A-Za-z0-9_-]{39,8200}"))throw new IllegalArgumentException("共享密文格式无效。");
        byte[] all=Base64.getUrlDecoder().decode(encoded);
        if(all.length<29)throw new IllegalArgumentException("共享密文已损坏。");
        Cipher aes=Cipher.getInstance("AES/GCM/NoPadding");
        aes.init(Cipher.DECRYPT_MODE,new SecretKeySpec(bytes(key),"AES"),new GCMParameterSpec(128,all,0,12));
        aes.updateAAD(aad(space,id));
        return new String(aes.doFinal(all,12,all.length-12),StandardCharsets.UTF_8);
    }
}
