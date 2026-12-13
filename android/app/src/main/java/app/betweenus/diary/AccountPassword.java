package app.betweenus.diary;

import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.text.Normalizer;
import java.util.Arrays;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** Shared with iOS and the server: UTF-8 NFC, raw 16-byte salt, 600000 PBKDF2-HMAC-SHA256 rounds. */
final class AccountPassword {
    static final int ROUNDS=600000, MIN_CHARACTERS=6, MAX_UTF8=256;
    private static final SecureRandom RANDOM=new SecureRandom();
    private AccountPassword() {}

    private static String normalized(char[] text) {
        String value=Normalizer.normalize(CharBuffer.wrap(text),Normalizer.Form.NFC);
        int n=value.codePointCount(0,value.length());
        byte[] test=value.getBytes(StandardCharsets.UTF_8);
        int bytes=test.length;
        Arrays.fill(test,(byte)0);
        if(n<MIN_CHARACTERS || bytes>MAX_UTF8 || value.codePoints().anyMatch(cp->cp>=0xd800 && cp<=0xdfff))
            throw new IllegalArgumentException("密码至少 6 个字符，最多 256 字节。");
        return value;
    }
    static void validate(char[] value) { normalized(value); }
    static void confirm(char[] first,char[] second) {
        if(!normalized(first).equals(normalized(second)))throw new IllegalArgumentException("两次输入的密码不一致。");
    }
    static String salt(String s) {
        if(s==null || !s.matches("[0-9a-f]{32}"))throw new IllegalArgumentException("账户验证参数无效，请重试。");
        return s;
    }
    static String newSalt() {
        byte[] bytes=new byte[16];
        RANDOM.nextBytes(bytes);
        return hex(bytes);
    }
    static String proof(char[] password,String salt) throws Exception {
        byte[] bytes=new byte[16];
        String parsed=salt(salt);
        for(int i=0;i<bytes.length;i++)bytes[i]=(byte)Integer.parseInt(parsed.substring(i*2,i*2+2),16);
        char[] prepared=normalized(password).toCharArray();
        PBEKeySpec spec=new PBEKeySpec(prepared,bytes,ROUNDS,256);
        byte[] output=null;
        try {
            output=SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            if(output==null||output.length!=32)throw new IllegalStateException("Password proof unavailable.");
            return hex(output);
        } finally {
            spec.clearPassword();
            clear(prepared);
            Arrays.fill(bytes,(byte)0);
            if(output!=null)Arrays.fill(output,(byte)0);
        }
    }
    static void clear(char[] secret){if(secret!=null)Arrays.fill(secret,'\0');}
    private static String hex(byte[] raw) {
        StringBuilder out=new StringBuilder(raw.length*2);
        for(byte b:raw)out.append(Character.forDigit((b&255)>>>4,16)).append(Character.forDigit(b&15,16));
        return out.toString();
    }
}
