package app.betweenus.diary;

import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Uses the established shared-circle key, with domain and revision bound into AES-GCM AAD. */
final class DiaryJournalCipher {
    private static final SecureRandom RANDOM=new SecureRandom();
    static String identity(String circle,String collection,String stable) throws Exception {
        Mac mac=Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SharedCipher.bytes(circle),"HmacSHA256"));
        byte[] sum=mac.doFinal(("record:"+collection+":"+stable).getBytes(StandardCharsets.UTF_8));
        StringBuilder text=new StringBuilder(sum.length*2);
        for(byte b:sum)text.append(Character.forDigit((b&255)>>>4,16)).append(Character.forDigit(b&15,16));
        return text.toString();
    }
    private static byte[] aad(String space,String id,int version) {
        if(!SharedCipher.isID(space)||!SharedCipher.key(id).equals(id)||version<1||version>1000000000)throw new IllegalArgumentException();
        return ("partner-journal-v4\n"+space+"\n"+id+"\n"+version).getBytes(StandardCharsets.UTF_8);
    }
    static String seal(String circle,String space,String id,int version,byte[] clear) throws Exception {
        if(clear.length==0||clear.length>DiaryJournalProjection.MAX_PLAIN)throw new IllegalArgumentException();
        byte[] nonce=new byte[12];RANDOM.nextBytes(nonce);
        Cipher gcm=Cipher.getInstance("AES/GCM/NoPadding");
        gcm.init(Cipher.ENCRYPT_MODE,new SecretKeySpec(SharedCipher.bytes(circle),"AES"),new GCMParameterSpec(128,nonce));
        gcm.updateAAD(aad(space,id,version));
        byte[] body=gcm.doFinal(clear);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(ByteBuffer.allocate(nonce.length+body.length).put(nonce).put(body).array());
    }
    static String open(String circle,String space,String id,int version,String cipher) throws Exception {
        if(!cipher.matches("[A-Za-z0-9_-]{39,250000}"))throw new IllegalArgumentException();
        byte[] value=Base64.getUrlDecoder().decode(cipher);
        if(value.length<29||value.length>DiaryJournalProjection.MAX_PLAIN+28)throw new IllegalArgumentException();
        Cipher gcm=Cipher.getInstance("AES/GCM/NoPadding");
        gcm.init(Cipher.DECRYPT_MODE,new SecretKeySpec(SharedCipher.bytes(circle),"AES"),new GCMParameterSpec(128,value,0,12));
        gcm.updateAAD(aad(space,id,version));
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(gcm.doFinal(value,12,value.length-12))).toString();
    }
}
