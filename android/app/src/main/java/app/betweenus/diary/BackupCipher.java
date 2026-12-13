package app.betweenus.diary;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * PRTBKP01, an authenticated stream of bounded-size AES-GCM frames.
 * KDF: PBKDF2-HMAC-SHA256 (600,000 iterations, independent 128-bit salt).
 * Each frame authenticates the fixed header, its sequential 32-bit index and
 * its length. A separately authenticated empty frame terminates the document.
 * Plaintext may be staged by a reader; no result is committed before EOF has
 * authenticated that final marker.
 */
final class BackupCipher {
    static final int FRAME=64 * 1024, TAG=16, ITERATIONS=600_000;
    private static final byte[] MAGIC={'P','R','T','B','K','P','0','1'};
    static final int MAGIC_SIZE=MAGIC.length;
    private static final int HEADER_SIZE=MAGIC.length+16+8;
    private static final SecureRandom RANDOM=new SecureRandom();

    static boolean recognizes(byte[] head){return Arrays.equals(MAGIC,head);}

    static OutputStream encrypt(OutputStream target,char[] password) throws Exception {
        byte[] salt=new byte[16],prefix=new byte[8];
        RANDOM.nextBytes(salt); RANDOM.nextBytes(prefix);
        byte[] header=ByteBuffer.allocate(HEADER_SIZE).put(MAGIC).put(salt).put(prefix).array();
        SecretKeySpec key=key(password,salt);
        target.write(header);
        return new OutputStream() {
            final DataOutputStream wire=new DataOutputStream(target);
            final byte[] buf=new byte[FRAME];
            int used=0;
            long index=0;
            boolean finished;
            void frame(int n) throws IOException {
                byte[] encrypted=crypt(Cipher.ENCRYPT_MODE,key,header,index++,n,buf,n);
                wire.writeInt(n);wire.write(encrypted);
            }
            @Override public void write(int b) throws IOException {
                if(finished)throw new IOException("加密备份已关闭。");
                buf[used++]=(byte)b;
                if(used==buf.length){frame(used);used=0;}
            }
            @Override public void write(byte[] b,int off,int len) throws IOException {
                if(finished)throw new IOException("加密备份已关闭。");
                while(len>0){
                    int count=Math.min(len,buf.length-used);
                    System.arraycopy(b,off,buf,used,count);
                    used+=count;off+=count;len-=count;
                    if(used==buf.length){frame(used);used=0;}
                }
            }
            @Override public void flush() throws IOException {wire.flush();}
            @Override public void close() throws IOException {
                if(finished)return;
                finished=true;
                try {
                    if(used>0)frame(used);
                    frame(0);wire.flush();
                } finally{Arrays.fill(buf,(byte)0);}
            }
        };
    }
    static InputStream decrypt(InputStream input,char[] password) throws Exception {
        DataInputStream wire=new DataInputStream(input);
        byte[] header=new byte[HEADER_SIZE];
        wire.readFully(header);
        if(!recognizes(Arrays.copyOf(header,MAGIC_SIZE)))throw new IOException("不支持这种加密备份。");
        SecretKeySpec key=key(password,Arrays.copyOfRange(header,MAGIC_SIZE,MAGIC_SIZE+16));
        return new InputStream(){
            byte[] plain=new byte[0];
            int pos=0;
            long index=0;
            boolean finalSeen;
            boolean data() throws IOException {
                if(pos<plain.length)return true;
                if(finalSeen)return false;
                try {
                    int n=wire.readInt();
                    if(n<0 || n>FRAME)throw new IOException("加密备份格式损坏。");
                    byte[] encrypted=new byte[n+TAG];
                    wire.readFully(encrypted);
                    Arrays.fill(plain,(byte)0);
                    plain=crypt(Cipher.DECRYPT_MODE,key,header,index++,n,encrypted,encrypted.length);
                    pos=0;
                    if(n==0){
                        if(wire.read()!=-1)throw new IOException("加密备份结尾无效。");
                        finalSeen=true;return false;
                    }
                    return true;
                }catch(EOFException e){throw new IOException("加密备份不完整。");}
            }
            @Override public int read() throws IOException {return data()?(plain[pos++]&255):-1;}
            @Override public int read(byte[] b,int off,int len) throws IOException {
                if(len==0)return 0;
                if(!data())return -1;
                int n=Math.min(len,plain.length-pos);
                System.arraycopy(plain,pos,b,off,n);pos+=n;return n;
            }
            @Override public void close(){Arrays.fill(plain,(byte)0);}
        };
    }

    private static SecretKeySpec key(char[] password,byte[] salt) throws Exception {
        if(password==null || password.length==0 || password.length>1024)throw new IOException("请输入有效备份口令。");
        PBEKeySpec spec=new PBEKeySpec(password,salt,ITERATIONS,256);
        byte[] raw=null;
        try {
            raw=SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            return new SecretKeySpec(raw,"AES");
        }finally{spec.clearPassword();if(raw!=null)Arrays.fill(raw,(byte)0);}
    }
    private static byte[] crypt(int mode,SecretKeySpec key,byte[] header,long index,int n,byte[] data,int size) throws IOException {
        if(index>0xffffffffL)throw new IOException("加密备份太大。");
        byte[] nonce=ByteBuffer.allocate(12).put(header,HEADER_SIZE-8,8).putInt((int)index).array();
        try{
            Cipher aes=Cipher.getInstance("AES/GCM/NoPadding");
            aes.init(mode,key,new GCMParameterSpec(128,nonce));
            aes.updateAAD(header);
            aes.updateAAD(ByteBuffer.allocate(8).putInt((int)index).putInt(n).array());
            return aes.doFinal(data,0,size);
        }catch(GeneralSecurityException e){throw new IOException("口令错误，或加密备份已损坏。");}
    }
}
