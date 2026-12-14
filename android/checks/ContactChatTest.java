package app.betweenus.diary;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import org.json.JSONArray;
import org.json.JSONObject;

public class ContactChatTest {
    interface Attempt { void go() throws Exception; }
    private static void check(boolean condition) { if (!condition) throw new AssertionError(); }
    private static void expect(String code, Attempt a) throws Exception {
        try { a.go(); } catch (ContactChat.Problem e) { check(e.code.equals(code)); return; }
        throw new AssertionError("expected rejection");
    }
    public static void main(String[] args) throws Exception {
        JSONObject v=new JSONObject(new String(Files.readAllBytes(Paths.get(args[0])), StandardCharsets.UTF_8));
        String circle=v.getString("circle"),space=v.getString("space"),a=v.getString("a"),b=v.getString("b"),id=v.getString("id");
        String referenceChat=v.getString("chat"), referenceLocation=v.getString("location");
        byte[] source=ContactChat.open(ContactChat.Kind.LOCATION,circle,space,b,id,13,referenceLocation);
        check(new JSONObject(new String(source,StandardCharsets.UTF_8)).getDouble("lat")==3.25);
        expect("invalid_cipher",() -> ContactChat.open(ContactChat.Kind.LOCATION,circle,space,b,id,14,referenceLocation));
        expect("invalid_cipher",() -> ContactChat.open(ContactChat.Kind.LOCATION,circle,space,b,id,1,referenceChat));
        expect("invalid_cipher",() -> ContactChat.open(ContactChat.Kind.CHAT,circle,space,a,id,0,referenceChat));
        expect("bad_scope",() -> ContactChat.open(ContactChat.Kind.CHAT,circle,space,b,id,1,referenceChat));
        ContactChat.Scope scope=new ContactChat.Scope(space,a,b,circle);
        int[] sends={0}; JSONObject[] posted={null}; boolean[] revoked={false};
        ContactChat.Client client=new ContactChat.Client(scope,(path,body)->{
            if(revoked[0])return new ContactChat.HTTP(403,new JSONObject().put("error","pair_required"));
            check(body.getString("space").equals(space));
            if(path.equals("/v6/contact/chat/send")){
                check(body.length()==3 && body.has("id") && body.has("cipher"));
                check(!body.toString().contains("到了"));
                if(sends[0]++==0)posted[0]=body;
                else check(posted[0].toString().equals(body.toString()));
                return new ContactChat.HTTP(200,new JSONObject().put("space",space).put("id",body.getString("id")).put("seq",6).put("sent",501));
            }
            check(path.equals("/v6/contact/chat/poll") && body.length()==2);
            long after=body.getLong("after");
            JSONArray rows=new JSONArray();
            if(after<5)rows.put(new JSONObject().put("seq",5).put("id",id).put("cipher",referenceChat).put("sender",b).put("sent",500));
            return new ContactChat.HTTP(200,new JSONObject().put("space",space).put("rows",rows).put("cursor",Math.max(after,5)).put("more",false));
        });
        expect("empty", () -> client.prepare(" \n "));
        expect("too_long", () -> client.prepare(String.join("",java.util.Collections.nCopies(2000,"京"))));
        check(ContactChat.wireBytes("字".repeat(1328))<4000);
        check(ContactChat.wireBytes(ContactChat.quoted("字".repeat(1328),"包含引用会变得更长"))>4000);
        check(new ContactChat.Problem(409,"chat_full").definitiveSendFailure());
        check(!new ContactChat.Problem(429,"rate_limited").definitiveSendFailure());
        check(!new ContactChat.Problem(502,"bad_response").definitiveSendFailure());
        ContactChat.Pending pending = client.prepare("到了");
        check(ContactChat.isDelivery(pending,new ContactChat.Message(pending.id,6,pending.sender,"到了",1000)));
        check(!ContactChat.isDelivery(pending,new ContactChat.Message(pending.id,6,b,"到了",1000)));
        ContactChat.Pending decoded = ContactChat.Pending.fromJSON(pending.toJSON());
        check(client.send(pending).seq==6 && client.send(decoded).seq==6 && sends[0]==2);
        ContactChat.Page page=client.poll(0);
        check(page.messages.size()==1 && page.cursor==5 && page.messages.get(0).text.equals("南门见😀\n19:00"));
        check(client.poll(page.cursor).messages.isEmpty());
        revoked[0]=true;
        try { client.poll(5); throw new AssertionError("revocation ignored"); }
        catch (ContactChat.Problem p){ check(p.invalidatesScope()); }
        ContactChat.Client bad=new ContactChat.Client(scope,(path,body)->new ContactChat.HTTP(200,
            new JSONObject().put("space",space).put("rows",new JSONArray()).put("cursor",99).put("more",false)));
        expect("bad_response",()->bad.poll(0));
        ContactChat.Client receipts=new ContactChat.Client(scope,(path,body)->{
            check(path.equals("/v6/contact/chat/receipts")&&body.length()==3);
            check(body.getJSONArray("seen").getLong(0)==5 && body.getJSONArray("watch").getLong(0)==6);
            return new ContactChat.HTTP(200,new JSONObject().put("space",space).put("read",new JSONArray().put(6)));
        });
        check(receipts.readReceipts(java.util.Collections.singletonList(5L),java.util.Collections.singletonList(6L)).contains(6L));
        expect("bad_response",()->receipts.readReceipts(java.util.Arrays.asList(5L,5L),java.util.Collections.singletonList(6L)));
        ContactChat.Client alien=new ContactChat.Client(scope,(path,body)->new ContactChat.HTTP(200,
            new JSONObject().put("space",space).put("read",new JSONArray().put(7))));
        expect("bad_response",()->alien.readReceipts(java.util.Collections.emptyList(),java.util.Collections.singletonList(6L)));
        String loc=ContactChat.seal(ContactChat.Kind.LOCATION,circle,space,a,id,7,"{\"lat\":1.5}".getBytes(StandardCharsets.UTF_8));
        JSONObject out=new JSONObject().put("id",pending.id).put("cipher",pending.cipher).put("location",loc);
        Files.write(Paths.get(args[1]), out.toString().getBytes(StandardCharsets.UTF_8));
        System.out.println("PASS Java 8 chat client: decoding UTF-8, exact sealed retry, cursor validation, wrong actor/domain/tick, revoke");
    }
}
