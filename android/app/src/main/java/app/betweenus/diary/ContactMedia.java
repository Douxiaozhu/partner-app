package app.betweenus.diary;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.json.JSONArray;
import org.json.JSONObject;

final class ContactMedia {
    static final String PROTOCOL="partner-contact-media-v1", PREFIX="[partner:media:v1]\n";
    static final int MAX_PHOTOS=3, MAX_VOICE_MS=60_000, MAX_PACKET=8*1024*1024, OVERHEAD=28;
    private static final SecureRandom RANDOM=new SecureRandom();
    private ContactMedia(){}
    static final class Caps {
        final int photos,voiceMs,packet;
        Caps(int photos,int voiceMs,int packet){this.photos=photos;this.voiceMs=voiceMs;this.packet=packet;}
    }
    static Caps capabilities(JSONObject value)throws IOException{
        if(value==null||!PROTOCOL.equals(value.opt("protocol")))throw invalid();
        return new Caps(integer(value,"maxPhotos",1,MAX_PHOTOS),integer(value,"maxVoiceMs",1,MAX_VOICE_MS),
            integer(value,"maxObjectBytes",OVERHEAD+1,MAX_PACKET));
    }
    static final class Ref {
        final String id,digest;
        final int bytes;
        Ref(String id,int bytes,String digest)throws IOException{
            if(!SharedCipher.isID(id)||bytes<1||bytes>MAX_PACKET-OVERHEAD||digest==null||!digest.matches("[a-f0-9]{64}"))throw invalid();
            this.id=id;this.bytes=bytes;this.digest=digest;
        }
    }
    static final class Message {
        final List<Ref> items;
        final int durationMs;
        boolean voice(){return durationMs>0;}
        Message(List<Ref> refs,int ms)throws IOException{
            if(refs==null||refs.isEmpty()||refs.size()>MAX_PHOTOS||ms<0||ms>MAX_VOICE_MS||ms>0&&refs.size()!=1)throw invalid();
            HashSet<String> ids=new HashSet<>();
            for(Ref ref:refs)if(ref==null||!ids.add(ref.id))throw invalid();
            this.items=Collections.unmodifiableList(new ArrayList<>(refs));durationMs=ms;
        }
        String body()throws Exception{
            JSONArray rows=new JSONArray();
            for(Ref ref:items)rows.put(new JSONObject().put("id",ref.id).put("bytes",ref.bytes).put("sha256",ref.digest));
            JSONObject msg=new JSONObject().put("type",voice()?"voice":"photos").put("items",rows);
            if(voice())msg.put("durationMs",durationMs);
            return PREFIX+msg;
        }
    }
    static Message parse(String text){
        if(text==null||text.length()>2048||!text.startsWith(PREFIX))return null;
        try{
            org.json.JSONTokener tokens=new org.json.JSONTokener(text.substring(PREFIX.length()));
            Object root=tokens.nextValue();
            if(!(root instanceof JSONObject)||tokens.nextClean()!=0)return null;
            JSONObject content=(JSONObject)root;
            boolean voice="voice".equals(content.opt("type"));
            if((!voice&&!"photos".equals(content.opt("type")))||content.length()!=(voice?3:2))return null;
            int ms=voice?integer(content,"durationMs",1,MAX_VOICE_MS):0;
            JSONArray data=content.optJSONArray("items");
            if(data==null||data.length()<1||data.length()>MAX_PHOTOS||voice&&data.length()!=1)return null;
            ArrayList<Ref> refs=new ArrayList<>(data.length());
            for(int i=0;i<data.length();i++){
                JSONObject row=data.optJSONObject(i);
                if(row==null||row.length()!=3||!(row.opt("id") instanceof String)||!(row.opt("sha256") instanceof String))return null;
                refs.add(new Ref(row.getString("id"),integer(row,"bytes",1,MAX_PACKET-OVERHEAD),row.getString("sha256")));
            }
            return new Message(refs,ms);
        }catch(Exception invalid){return null;}
    }
    static final class Part {
        final Ref ref;
        private final byte[] packet;
        private Part(Ref ref,byte[] packet){this.ref=ref;this.packet=packet;}
        byte[] copyPacket(){return packet.clone();}
    }
    static final class Batch {
        final List<Part> files;
        final Message message;
        Batch(List<Part> parts,int ms)throws IOException{
            ArrayList<Ref> metadata=new ArrayList<>();
            for(Part part:parts)metadata.add(part.ref);
            message=new Message(metadata,ms);files=Collections.unmodifiableList(new ArrayList<>(parts));
        }
        // Only the existing ciphertext packets are staged. Their exact lengths,
        // IDs and digests come from the authenticated message in the local vault.
        void stage(java.nio.file.Path output)throws Exception{
            java.nio.file.Files.createDirectories(output.getParent());
            java.nio.file.Path temp=output.resolveSibling(output.getFileName()+".tmp");
            java.nio.file.Files.deleteIfExists(temp);
            try{
                try(java.io.FileOutputStream out=new java.io.FileOutputStream(temp.toFile())){
                    for(Part part:files)out.write(part.packet);
                    out.getFD().sync();
                }
                java.nio.file.Files.move(temp,output,java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }finally{java.nio.file.Files.deleteIfExists(temp);}
        }
        static void deliver(java.nio.file.Path file,Message message,Client client,boolean recovering)throws Exception{
            if(message==null||!java.nio.file.Files.isRegularFile(file,java.nio.file.LinkOption.NOFOLLOW_LINKS)
                ||message.durationMs>client.caps.voiceMs||!message.voice()&&message.items.size()>client.caps.photos)throw invalid();
            long bytes=0;
            for(Ref ref:message.items){
                if(ref.bytes+OVERHEAD>client.caps.packet)throw invalid();
                bytes+=ref.bytes+OVERHEAD;
            }
            if(java.nio.file.Files.size(file)!=bytes)throw invalid();
            // Keep at most one file in memory. After an interruption every part
            // is verified remotely before a missing object can be posted again.
            try(java.io.DataInputStream in=new java.io.DataInputStream(java.nio.file.Files.newInputStream(file))){
                for(Ref ref:message.items){
                    byte[] bytesForPart=new byte[ref.bytes+OVERHEAD];
                    in.readFully(bytesForPart);
                    if(!ref.digest.equals(sha256(bytesForPart)))throw invalid();
                    Part part=new Part(ref,bytesForPart);
                    if(recovering)client.resumeUpload(part);else client.upload(part);
                }
                if(in.read()!=-1)throw invalid();
            }
        }
    }
    static final class Reply {
        final int status;
        final byte[] bytes;
        final String contentType,digest;
        Reply(int status,byte[] bytes,String type,String digest){this.status=status;this.bytes=bytes;contentType=type;this.digest=digest;}
    }
    interface Transport {
        Reply request(String method,String path,byte[] ciphertext,int responseLimit)throws Exception;
    }
    static final class Client {
        final Caps caps;
        private final Transport transport;
        Client(Caps caps,Transport transport){this.caps=caps;this.transport=transport;}
        void upload(Part pending)throws Exception{
            Ref ref=pending.ref;
            if(pending.packet.length>caps.packet)throw invalid();
            Reply reply=transport.request("POST","media/"+ref.id,pending.copyPacket(),8192);
            status(reply);
            if(reply.status!=200&&reply.status!=201)throw invalid();
            JSONObject ack=json(reply);
            if(!ref.id.equals(ack.opt("id"))||!ref.digest.equals(ack.opt("sha256"))||
                integer(ack,"bytes",OVERHEAD+1,caps.packet)!=pending.packet.length||
                !integral(ack.opt("expiresAt"))||((Number)ack.opt("expiresAt")).longValue()<=0)throw invalid();
        }
        // A committed upload can lose its response. Only an explicit "not_found"
        // for this authenticated object permits another POST of its original bytes.
        void resumeUpload(Part pending)throws Exception{
            if(pending.packet.length>caps.packet)throw invalid();
            Reply reply=transport.request("GET","media/"+pending.ref.id,null,pending.packet.length);
            try{status(reply);}
            catch(SyncPilot.Problem missing){
                if(missing.status!=404||!"not_found".equals(missing.code))throw missing;
                upload(pending);return;
            }
            if(reply.status!=200||!"application/octet-stream".equals(mediaType(reply.contentType))||
                !pending.ref.digest.equals(reply.digest)||!Arrays.equals(reply.bytes,pending.packet))throw invalid();
        }
        byte[] download(String circle,String space,String sender,Ref ref)throws Exception{
            if((long)ref.bytes+OVERHEAD>caps.packet)throw invalid();
            Reply reply=transport.request("GET","media/"+ref.id,null,ref.bytes+OVERHEAD);
            status(reply);
            if(reply.status!=200||!"application/octet-stream".equals(mediaType(reply.contentType))||reply.bytes==null||
                !ref.digest.equals(reply.digest))throw invalid();
            return open(circle,space,sender,ref,reply.bytes);
        }
    }
    static Caps probe(Transport transport)throws Exception{
        return capabilities(json(transport.request("GET","media/capabilities",null,8192)));
    }
    static Part seal(String circle,String space,String sender,String id,byte[] clear,int allowed)throws Exception{
        byte[] nonce=new byte[12];RANDOM.nextBytes(nonce);
        return sealWithNonce(circle,space,sender,id,clear,allowed,nonce);
    }
    static Part sealWithNonce(String circle,String space,String sender,String id,byte[] clear,int allowed,byte[] nonce)throws Exception{
        if(nonce==null||nonce.length!=12||clear==null||clear.length==0||allowed>MAX_PACKET||
            (long)clear.length+OVERHEAD>allowed)throw invalid();
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        byte[] key=derive(circle,space);
        try {
            cipher.init(Cipher.ENCRYPT_MODE,new SecretKeySpec(key,"AES"),new GCMParameterSpec(128,nonce));
            cipher.updateAAD(aad(space,sender,id));byte[] sealed=cipher.doFinal(clear);
            byte[] packet=Arrays.copyOf(nonce,nonce.length+sealed.length);
            System.arraycopy(sealed,0,packet,nonce.length,sealed.length);Arrays.fill(sealed,(byte)0);
            return new Part(new Ref(id,clear.length,sha256(packet)),packet);
        }finally{Arrays.fill(key,(byte)0);}
    }
    static byte[] open(String circle,String space,String sender,Ref expected,byte[] packet)throws Exception{
        if(packet==null||packet.length!=expected.bytes+OVERHEAD||!MessageDigest.isEqual(
            expected.digest.getBytes(StandardCharsets.US_ASCII),sha256(packet).getBytes(StandardCharsets.US_ASCII)))throw invalid();
        byte[] key=derive(circle,space);
        try{
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE,new SecretKeySpec(key,"AES"),new GCMParameterSpec(128,packet,0,12));
            cipher.updateAAD(aad(space,sender,expected.id));
            return cipher.doFinal(packet,12,packet.length-12);
        }finally{Arrays.fill(key,(byte)0);}
    }
    private static byte[] aad(String space,String sender,String id)throws IOException{
        if(!SharedCipher.isID(space)||!SharedCipher.isID(sender)||!SharedCipher.isID(id))throw invalid();
        return ("partner-contact-v1/media\n"+space+"\n"+sender+"\n"+id).getBytes(StandardCharsets.UTF_8);
    }
    private static byte[] derive(String circle,String space)throws Exception{
        if(!SharedCipher.isID(space)||!SharedCipher.key(circle).equals(circle))throw invalid();
        byte[] key=new byte[32],prk=null;
        for(int i=0;i<key.length;i++)key[i]=(byte)Integer.parseInt(circle.substring(i*2,i*2+2),16);
        try{
            Mac hkdf=Mac.getInstance("HmacSHA256");
            hkdf.init(new SecretKeySpec(space.getBytes(StandardCharsets.UTF_8),"HmacSHA256"));
            prk=hkdf.doFinal(key);
            hkdf.init(new SecretKeySpec(prk,"HmacSHA256"));
            hkdf.update("partner-contact-v1/media".getBytes(StandardCharsets.UTF_8));
            hkdf.update((byte)1);return hkdf.doFinal();
        }finally{Arrays.fill(key,(byte)0);if(prk!=null)Arrays.fill(prk,(byte)0);}
    }
    static String sha256(byte[] body)throws Exception{
        byte[] value=MessageDigest.getInstance("SHA-256").digest(body);
        StringBuilder hex=new StringBuilder(64);
        for(byte b:value){hex.append(Character.forDigit((b&255)>>>4,16));hex.append(Character.forDigit(b&15,16));}
        return hex.toString();
    }
    static String mediaType(String raw){return raw==null?"":raw.split(";",2)[0].trim().toLowerCase(java.util.Locale.ROOT);}
    static void status(Reply result)throws IOException{
        if(result==null)throw invalid();
        if(result.status<200||result.status>=300){
            String code="media_unavailable";
            try{
                if("application/json".equals(mediaType(result.contentType))&&result.bytes!=null&&result.bytes.length<=8192){
                    String candidate=new JSONObject(new String(result.bytes,StandardCharsets.UTF_8)).optString("error");
                    if(candidate.matches("[a-z_]{2,40}"))code=candidate;
                }
            }catch(Exception ignored){}
            throw new SyncPilot.Problem(result.status,code);
        }
    }
    private static JSONObject json(Reply reply)throws Exception{
        status(reply);
        if(!"application/json".equals(mediaType(reply.contentType))||reply.bytes==null||reply.bytes.length>8192)throw invalid();
        return new JSONObject(new String(reply.bytes,StandardCharsets.UTF_8));
    }
    private static boolean integral(Object n){return n instanceof Integer||n instanceof Long;}
    private static int integer(JSONObject row,String key,int min,int max)throws IOException{
        Object n=row.opt(key);
        if(!integral(n)||((Number)n).longValue()<min||((Number)n).longValue()>max)throw invalid();
        return ((Number)n).intValue();
    }
    private static IOException invalid(){return new IOException("invalid_media");}
}
