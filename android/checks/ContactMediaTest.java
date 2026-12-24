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
        System.out.println("PASS "+count+" Android encrypted media, synthetic vector, strict capabilities, exact retries and bounded manifest checks");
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
