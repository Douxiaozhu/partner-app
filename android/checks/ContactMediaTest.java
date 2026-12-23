package app.betweenus.diary;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.json.JSONObject;

public final class ContactMediaTest {
    private static int count;
    private static void check(boolean ok,String description){
        count++;
        if(!ok)throw new AssertionError(description);
    }
    private interface Throws{void go()throws Exception;}
    private static void reject(Throws block,String problem)throws Exception{
        try{block.go();}catch(Exception expected){check(true,problem);return;}
        throw new AssertionError(problem);
    }
    private static void restart(String circle,String space,String actor,ContactMedia.Caps caps)throws Exception{
        java.nio.file.Path dir=Files.createTempDirectory("partner-media-stage-");
        String peer=java.util.UUID.randomUUID().toString();
        String hash=AccountLocalCleanup.chatHash(space,actor,peer);
        java.nio.file.Path file=dir.resolve("encrypted-chat-v1").resolve(hash+".upload");
        java.nio.file.Path temp=file.resolveSibling(file.getFileName()+".tmp");
        try{
            ContactChat.Client chat=new ContactChat.Client(new ContactChat.Scope(space,actor,peer,circle),null);
            for(boolean voice:new boolean[]{false,true}){
                List<ContactMedia.Part> parts=new ArrayList<>();
                for(int i=0;i<(voice?1:3);i++){
                    byte[] clear=("local only content "+i).getBytes(StandardCharsets.UTF_8);
                    parts.add(ContactMedia.seal(circle,space,actor,java.util.UUID.randomUUID().toString(),clear,caps.packet));
                }
                ContactMedia.Batch batch=new ContactMedia.Batch(parts,voice?1_000:0);
                ContactChat.Pending packet=chat.prepare(batch.message.body());
                ContactResumePolicy.Retry retry=new ContactResumePolicy.Retry(100);
                retry.interrupted(100);
                String saved=ContactResumePolicy.Submission.save(packet,retry,"session",100,100_000,true);
                batch.stage(file);
                check(!new String(Files.readAllBytes(file),StandardCharsets.ISO_8859_1).contains("local only content")&&
                    !Files.exists(temp),"only sealed bytes staged");
                java.util.Map<String,byte[]> remote=new java.util.HashMap<>();
                int[] posts={0},reads={0};
                ContactMedia.Client media=new ContactMedia.Client(caps,(method,path,body,limit)->{
                    String id=path.substring("media/".length());
                    if("GET".equals(method)){
                        reads[0]++;
                        byte[] prior=remote.get(id);
                        return prior==null?json(404,new JSONObject().put("error","not_found")):
                            new ContactMedia.Reply(200,prior,"application/octet-stream",ContactMedia.sha256(prior));
                    }
                    check(remote.putIfAbsent(id,body)==null,"already committed ciphertext is never posted again");
                    if(++posts[0]==1)throw new java.net.SocketException("lost reply");
                    return json(201,new JSONObject().put("id",id).put("bytes",body.length)
                        .put("sha256",ContactMedia.sha256(body)).put("expiresAt",1_865_000_000_000L));
                });
                reject(()->ContactMedia.Batch.deliver(file,batch.message,media,false),"ambiguous media upload");
                ContactResumePolicy.Submission reopened=ContactResumePolicy.Submission.restore(saved,chat,"session",1,120_000);
                check(reopened.attachment&&reopened.packet.id.equals(packet.id)&&reopened.packet.cipher.equals(packet.cipher),
                    "same encrypted chat identity after restart");
                ContactMedia.Message msg=ContactMedia.parse(reopened.preview);
                ContactMedia.Batch.deliver(file,msg,media,true);
                ContactMedia.Batch.deliver(file,msg,media,true);
                check(reads[0]==parts.size()*2&&posts[0]==parts.size()&&remote.size()==parts.size(),"restart recovers partial batch without duplicates");
                byte[] changed=Files.readAllBytes(file);changed[0]^=1;
                Files.write(file,changed);
                reject(()->ContactMedia.Batch.deliver(file,msg,media,true),"damaged stage rejected");
                check(reads[0]==parts.size()*2,"wrong packet digest rejected before network");
                Files.write(file,Arrays.copyOf(changed,changed.length-1));
                reject(()->ContactMedia.Batch.deliver(file,msg,media,true),"truncated stage rejected");
                Files.write(temp,new byte[]{1});
                AccountLocalCleanup.chat(dir,Collections.singleton(hash));
                check(!Files.exists(file)&&!Files.exists(temp),"scoped deletion clears staged uploads");
            }
        }finally{
            Files.deleteIfExists(file);Files.deleteIfExists(temp);Files.deleteIfExists(file.getParent());Files.deleteIfExists(dir);
        }
    }
    public static void main(String[] args)throws Exception{
        JSONObject v=new JSONObject(new String(Files.readAllBytes(Paths.get("checks/contact-media-vector.json")),StandardCharsets.UTF_8));
        String key=v.getString("circle"),space=v.getString("pair"),actor=v.getString("sender"),id=v.getString("id");
        byte[] clear=decode(v.getString("plaintext")),packet=decode(v.getString("packet")),nonce=decode(v.getString("nonce"));
        ContactMedia.Part part=ContactMedia.sealWithNonce(key,space,actor,id,clear,ContactMedia.MAX_PACKET,nonce);
        check(Arrays.equals(part.copyPacket(),packet)&&part.ref.digest.equals(v.getString("sha256")),"cross-client HKDF, AEAD and digest vector");
        check(Arrays.equals(clear,ContactMedia.open(key,space,actor,part.ref,packet)),"vector can be opened");
        reject(()->ContactMedia.open(key,space,id,part.ref,packet),"AAD actor isolation");
        reject(()->ContactMedia.open(key,actor,space,part.ref,packet),"pair isolation");
        reject(()->ContactMedia.open(key,space,actor,new ContactMedia.Ref(actor,part.ref.bytes,part.ref.digest),packet),"object ID isolated");
        reject(()->ContactMedia.open(key.replace("13","14"),space,actor,part.ref,packet),"pair key isolation");
        byte[] damaged=packet.clone();damaged[20]^=1;
        reject(()->ContactMedia.open(key,space,actor,part.ref,damaged),"packet checksum");
        reject(()->ContactMedia.open(key,space,actor,new ContactMedia.Ref(id,clear.length,ContactMedia.sha256(damaged)),damaged),"even recomputed checksum cannot replace AEAD verification");
        reject(()->ContactMedia.seal(key,space,actor,id,clear,clear.length+27),"packet bytes include overhead");
        ContactMedia.Message image=new ContactMedia.Message(Collections.singletonList(part.ref),0);
        ContactMedia.Message voice=new ContactMedia.Message(Collections.singletonList(part.ref),60_000);
        check(!ContactMedia.parse(image.body()).voice()&&ContactMedia.parse(voice.body()).durationMs==60_000,"typed text manifests round trip");
        check(ContactMedia.parse("regular text")==null&&ContactMedia.parse(voice.body()+"{}")==null,"legacy text unchanged; malformed tail rejected");
        check(ContactMedia.parse(voice.body().replace("60000","60000.5"))==null,"a fraction is not a valid duration");
        check(ContactMedia.parse(voice.body().replace("60000","60001"))==null,"one-minute cap");
        reject(()->new ContactMedia.Message(Arrays.asList(part.ref,part.ref),0),"duplicate photos rejected");
        check(!image.body().contains("filename")&&!image.body().contains("caption"),"minimal media manifest");
        JSONObject config=new JSONObject().put("protocol",ContactMedia.PROTOCOL).put("maxPhotos",3)
            .put("maxVoiceMs",60_000).put("maxObjectBytes",8*1024*1024);
        ContactMedia.Caps caps=ContactMedia.probe((method,path,body,limit)->{
            check("GET".equals(method)&&"media/capabilities".equals(path)&&body==null&&limit==8192,"capabilities require fixed path");
            return json(200,config);
        });
        reject(()->ContactMedia.capabilities(new JSONObject(config.toString()).put("maxPhotos",4)),"reject incompatible cap");
        reject(()->ContactMedia.capabilities(new JSONObject(config.toString()).put("protocol","spoof")),"reject unrecognized service");
        List<byte[]> attempts=new ArrayList<>();
        ContactMedia.Client client=new ContactMedia.Client(caps,(method,path,body,limit)->{
            if("GET".equals(method))return new ContactMedia.Reply(200,packet,"application/octet-stream",part.ref.digest);
            check(("media/"+id).equals(path)&&"POST".equals(method)&&!Arrays.equals(body,clear),"only fixed-route ciphertext upload");
            attempts.add(body);
            if(attempts.size()==1)throw new java.net.SocketTimeoutException();
            return json(200,new JSONObject().put("id",id).put("bytes",packet.length).put("sha256",part.ref.digest).put("expiresAt",1_865_000_000_000L));
        });
        reject(()->client.upload(part),"uncertain upload remains retryable");
        client.resumeUpload(part);
        check(attempts.size()==1,"exact remote object resolves timeout without a duplicate POST");
        reject(()->new ContactMedia.Client(caps,(m,p,b,l)->{
            check("GET".equals(m),"bad digest forbids replay");
            return new ContactMedia.Reply(200,packet,"application/octet-stream","wrong");
        }).resumeUpload(part),"remote mismatch never overwritten");
        reject(()->new ContactMedia.Client(caps,(m,p,b,l)->{
            check("GET".equals(m),"gateway errors cannot trigger a resend");
            return json(404,new JSONObject().put("error","unknown_route"));
        }).resumeUpload(part),"only storage not_found is retryable");
        new ContactMedia.Client(caps,(m,p,b,l)->{
            if("GET".equals(m))return json(404,new JSONObject().put("error","not_found"));
            check(("media/"+id).equals(p)&&"POST".equals(m),"missing media retries original ID");
            attempts.add(b);
            return json(201,new JSONObject().put("id",id).put("bytes",packet.length)
                .put("sha256",part.ref.digest).put("expiresAt",1_865_000_000_000L));
        }).resumeUpload(part);
        check(attempts.size()==2&&Arrays.equals(attempts.get(0),attempts.get(1)),"same exact encrypted bytes retry");
        check(Arrays.equals(clear,client.download(key,space,actor,part.ref)),"receive verified packet");
        reject(()->new ContactMedia.Client(caps,(m,p,b,l)->new ContactMedia.Reply(200,packet,"application/octet-stream","wrong"))
            .download(key,space,actor,part.ref),"server tag must match manifest");
        reject(()->new ContactMedia.Client(caps,(m,p,b,l)->json(201,new JSONObject().put("id",id).put("bytes",clear.length)
            .put("sha256",part.ref.digest).put("expiresAt",1_865_000_000_000L))).upload(part),"upload ACK checks packet byte count");
        restart(key,space,actor,caps);
        System.out.println("PASS "+count+" Android encrypted media, synthetic vector, strict capabilities, durable photo/voice restart and exact retries");
    }
    private static ContactMedia.Reply json(int status,JSONObject value){
        return new ContactMedia.Reply(status,value.toString().getBytes(StandardCharsets.UTF_8),"application/json",null);
    }
    private static byte[] decode(String hex){
        byte[] out=new byte[hex.length()/2];
        for(int i=0;i<out.length;i++)out[i]=(byte)Integer.parseInt(hex.substring(i*2,i*2+2),16);
        return out;
    }
}
