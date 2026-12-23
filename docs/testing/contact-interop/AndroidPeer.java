package app.betweenus.diary;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.json.JSONObject;

/** Native Java codec and acknowledgement behavior, with local pipe transport only. */
public final class AndroidPeer {
    static final BufferedReader input=new BufferedReader(new InputStreamReader(System.in,StandardCharsets.UTF_8));
    static final String PREFIX="/v6/contact/";
    static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    static ContactMedia.Reply rpc(String method,String path,byte[] bytes) throws Exception {
        var command=new JSONObject().put("method",method).put("path",path);
        if(bytes!=null)command.put("body",Base64.getEncoder().encodeToString(bytes));
        System.out.println(command);System.out.flush();
        var r=new JSONObject(input.readLine());
        if(r.getInt("status")==0)throw new EOFException("Simulated lost acknowledgment");
        return new ContactMedia.Reply(r.getInt("status"),Base64.getDecoder().decode(r.getString("body")),
            r.getString("type"),r.optString("digest",null));
    }
    static ContactChat.HTTP json(String path,JSONObject request)throws Exception {
        var reply=rpc("POST",path,request.toString().getBytes(StandardCharsets.UTF_8));
        return new ContactChat.HTTP(reply.status,new JSONObject(new String(reply.bytes,StandardCharsets.UTF_8)));
    }
    static void generate() throws IOException {
        for(String sender:List.of("ios","android")) {
            BufferedImage img=new BufferedImage(80,48,BufferedImage.TYPE_INT_RGB);
            for(int y=0;y<img.getHeight();y++) for(int x=0;x<img.getWidth();x++)
                img.setRGB(x,y, (x*3<<16) | (y*5<<8) | ("ios".equals(sender)?44:220));
            check(ImageIO.write(img,"jpeg",new File(sender+".jpg")));
        }
    }
    public static void main(String[] args)throws Exception {
        if("generate".equals(args[0])){generate();return;}
        var init=new JSONObject(input.readLine());
        String space=init.getString("space"),circle=init.getString("circle");
        var status=json(PREFIX+"status",new JSONObject().put("space",space));
        check(status.status==200&&space.equals(status.json.getString("space")));
        String actor=status.json.getString("actor"),peer=status.json.getString("peer");
        var client=new ContactChat.Client(new ContactChat.Scope(space,actor,peer,circle),AndroidPeer::json);

        if("confirm".equals(args[0])){
            var page=client.poll(0);
            check(!page.more&&page.messages.size()==6&&client.poll(page.cursor).messages.isEmpty());
            var mine=page.messages.stream().filter(m->m.sender.equals(actor)).map(m->m.seq).toList();
            check(mine.size()==3&&client.readReceipts(List.of(),mine).equals(new HashSet<>(mine)));
            return;
        }
        ContactMedia.Transport transport=(method,path,packet,limit)->{
            var reply=rpc(method,PREFIX+path,packet);
            check(reply.bytes.length<=limit);
            return reply;
        };
        var media=new ContactMedia.Client(ContactMedia.probe(transport),transport);
        check(media.caps.photos>=1&&media.caps.voiceMs>=1000);
        var page=client.poll(0);
        check(!page.more&&page.messages.size()==3&&page.messages.stream().allMatch(m->m.sender.equals(peer)));
        check(page.messages.get(0).text.equals("iPhone → 华为\n到公园见 🌿"));
        for(int i=1;i<=2;i++){
            boolean audio=i==2;
            var msg=ContactMedia.parse(page.messages.get(i).text);
            check(msg!=null&&msg.items.size()==1&&msg.voice()==audio&&msg.durationMs==(audio?1000:0));
            byte[] downloaded=media.download(circle,space,peer,msg.items.get(0));
            check(Arrays.equals(downloaded,Files.readAllBytes(Path.of(audio?"ios.m4a":"ios.jpg"))));
        }
        check(client.readReceipts(page.messages.stream().map(m->m.seq).toList(),List.of()).isEmpty());

        var pending=client.prepare("华为 → iPhone\n照片和语音已收到 ✅");
        try{client.send(pending);throw new AssertionError("missing simulated interruption");}
        catch(EOFException expected){}
        var sent=client.send(ContactChat.Pending.fromJSON(pending.toJSON()));
        check(sent.seq>page.cursor);
        for(boolean audio:List.of(false,true)){
            byte[] clear=Files.readAllBytes(Path.of(audio?"android.m4a":"android.jpg"));
            var object=ContactMedia.seal(circle,space,actor,UUID.randomUUID().toString(),clear,media.caps.packet);
            try{media.upload(object);throw new AssertionError("missing simulated interruption");}
            catch(EOFException expected){}
            media.resumeUpload(object);
            var batch=new ContactMedia.Batch(List.of(object),audio?1000:0);
            client.send(client.prepare(batch.message.body()));
        }
    }
}
