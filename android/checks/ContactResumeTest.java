package app.betweenus.diary;

import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.crypto.Cipher;
import org.json.JSONArray;
import org.json.JSONObject;

public final class ContactResumeTest{
    static int count;
    static void check(boolean pass,String label){if(!pass)throw new AssertionError(label);count++;}
    static ContactChat.Message msg(int seq,String actor,String text){
        return new ContactChat.Message(UUID.randomUUID().toString(),seq,actor,text,1000+seq);
    }
    static ContactChat.Page page(ContactChat.Message... rows){
        return new ContactChat.Page(Arrays.asList(rows),rows[rows.length-1].seq,false);
    }
    public static void main(String[] args)throws Exception {
        ContactResumePolicy.OneDraft<String> drafts=new ContactResumePolicy.OneDraft<>();
        drafts.hold("pair-a","draft",1000);
        check("draft".equals(drafts.takeVerified("pair-a",5000))&&drafts.takeVerified("pair-a",5001)==null,"one-time same-scope restore");
        drafts.hold("pair-a","private",1000);
        check(drafts.takeVerified("pair-b",5000)==null&&drafts.takeVerified("pair-a",5001)==null,"no cross-account reveal");
        drafts.hold("pair-a","old",1000);
        check(drafts.takeVerified("pair-a",901000)==null,"expired draft is not restored");
        drafts.hold("pair-a","old",1000);drafts.clear();
        check(drafts.takeVerified("pair-a",5000)==null,"unbind clears the transient draft");
        LinkedHashSet<Integer> pending=new LinkedHashSet<>();
        for(int i=0;i<65;i++)pending.add(i);
        List<Integer> first=ContactResumePolicy.nextReceipts(pending);pending.removeAll(first);
        List<Integer> second=ContactResumePolicy.nextReceipts(pending);pending.removeAll(second);
        List<Integer> third=ContactResumePolicy.nextReceipts(pending);pending.removeAll(third);
        check(first.size()==32&&second.size()==32&&third.equals(Collections.singletonList(64))&&pending.isEmpty(),"receipts drain in bounded batches");
        ContactResumePolicy.FixRetry retry=new ContactResumePolicy.FixRetry();
        Exception offline=new java.net.SocketTimeoutException();
        check(ContactResumePolicy.recoverable(new ContactResumePolicy.RecheckingAccess())&&
            !ContactResumePolicy.recoverable(new java.io.IOException("media scope changed")),
            "distinguish a transient network recheck from membership loss");
        ContactResumePolicy.Network links=new ContactResumePolicy.Network();
        check(links.observe("wifi",true,false)&&!links.observe("wifi",true,false)&&
            links.observe("wifi",true,true)&&!links.observe("wifi",true,true),"wake only on first link and validation");
        check(links.observe("cell",true,true)&&!links.observe("wifi",false,false)&&!links.observe("cell",true,true)
            &&!links.observe("cell",false,false)&&links.observe("cell",true,true),"ignore a stale loss, wake on restoration");
        ContactResumePolicy.Retry send=new ContactResumePolicy.Retry(10);
        send.connected(10);
        check(!send.take(20),"draft or unarmed submission is never sent");
        send.failed(offline,30);
        check(!send.take(1000),"bounded delay on ambiguous result");
        send.connected(1000);
        check(send.take(1000)&&!send.take(1001),"one attempt per wake");
        send.failed(new SyncPilot.Problem(429,"slow_down"),2000);
        send.connected(3000);send.interrupted(4000);
        check(!send.take(71_999)&&send.take(72_000),"network switches cannot bypass rate limiting");
        send.failed(new SyncPilot.Problem(409,"space_changed"),72_500);
        send.connected(73_000);
        check(!send.take(80_000),"membership loss cannot restart sending");
        send.failed(new SyncPilot.Problem(409,"upload_pending"),81_000);
        check(send.take(90_000),"resume pending object after a status check");
        send.interrupted(91_000);check(send.take(91_000),"resume interrupted transfer");
        send.interrupted(92_000);check(!send.take(92_000),"automatic retry budget is finite");
        send=new ContactResumePolicy.Retry(1);send.failed(offline,20);
        check(!send.take(900_001),"expired send is never restarted");
        check(retry.ready(0,50_000)&&retry.recover(offline,1000,50_000),"first transient timeout keeps lease");
        check(!retry.ready(6999,50_000)&&retry.ready(7000,50_000),"six-second retry window");
        check(retry.recover(new SyncPilot.Problem(429,"slow_down"),8000,50_000),"rate limit keeps lease");
        check(retry.recover(new SyncPilot.Problem(502,"unexpected_response"),15_000,50_000),"5xx keeps lease");
        check(retry.recover(offline,22_000,50_000)&&!retry.recover(offline,29_000,50_000),"fifth failure stops");
        retry.reset();
        check(!retry.recover(new SyncPilot.Problem(409,"location_lease_inactive"),1000,50_000),"inactive lease stops immediately");
        check(!retry.recover(offline,49_000,50_000)&&!retry.ready(50_000,50_000),"never retry past lease expiry");
        check(new ContactChat.Problem(409,"message_id_conflict").definitiveSendFailure()&&
            !new ContactChat.Problem(403,"unexpected_response").invalidatesScope(),"network 403 is not implicit unpair");

        String space=UUID.randomUUID().toString(), actor=UUID.randomUUID().toString(), peer=UUID.randomUUID().toString();
        ContactChat.Scope scope=new ContactChat.Scope(space,actor,peer,String.join("",Collections.nCopies(64,"a")));
        ContactChat.Scope wrongKey=new ContactChat.Scope(space,actor,peer,String.join("",Collections.nCopies(64,"b")));
        Path root=Files.createTempDirectory("partner-chat-frames-");
        try{
            ContactChat.HistoryDisk disk=new ContactChat.HistoryDisk(root);
            ContactChat.Message legacy=msg(1,peer,"prior legacy fixture");
            java.lang.reflect.Method source=ContactChat.HistoryDisk.class.getDeclaredMethod("file",ContactChat.Scope.class);
            source.setAccessible(true);Path old=(Path)source.invoke(disk,scope);
            java.lang.reflect.Method cipher=ContactChat.HistoryDisk.class.getDeclaredMethod("cipher",int.class,ContactChat.Scope.class,byte[].class);
            cipher.setAccessible(true);byte[] nonce=new byte[12];
            Cipher oldEncoder=(Cipher)cipher.invoke(disk,Cipher.ENCRYPT_MODE,scope,nonce);
            JSONArray initial=new JSONArray().put(new JSONObject().put("id",legacy.id).put("text",legacy.text)
                .put("sender",legacy.sender).put("sent",legacy.sent).put("seq",legacy.seq));
            byte[] sealed=oldEncoder.doFinal(initial.toString().getBytes(StandardCharsets.UTF_8));
            byte[] baseline=new byte[nonce.length+sealed.length];System.arraycopy(nonce,0,baseline,0,12);System.arraycopy(sealed,0,baseline,12,sealed.length);
            Files.write(old,baseline);
            check(disk.read(scope).size()==1&&disk.read(scope).get(0).text.equals(legacy.text),"legacy encrypted history stays readable");
            ContactChat.Message next=msg(5,actor,"one current private fixture");
            check(disk.append(scope,page(next),1).size()==2,"append against old verified cursor");
            Path stream=old.resolveSibling(old.getFileName().toString().replace(".sealed",".appended"));
            long validLength=Files.size(stream);
            check(Arrays.equals(Files.readAllBytes(old),baseline)&&validLength<512,"only a small new frame was written");
            check(!new String(Files.readAllBytes(stream),StandardCharsets.ISO_8859_1).contains(next.text),"frame contains no plaintext");
            check(new ContactChat.HistoryDisk(root).read(wrongKey).isEmpty(),"wrong key authenticates no history");
            ContactChat.Message last=msg(8,peer,"last message");
            Files.write(stream,new byte[]{0,0,1,1,12,13},StandardOpenOption.APPEND);
            ContactChat.HistoryDisk restarted=new ContactChat.HistoryDisk(root);
            check(ContactChat.historyCursor(restarted.read(scope))==5,"interrupted append leaves preceding authenticated history");
            restarted.append(scope,page(last),5);
            check(ContactChat.historyCursor(new ContactChat.HistoryDisk(root).read(scope))==8,"authenticated replacement repairs truncated append");
            try{restarted.requireCursor(scope,9);throw new AssertionError("gap hidden");}
            catch(ContactChat.HistoryDisk.Gap e){check(ContactChat.historyCursor(e.verified)==8,"gap returns safe verified cursor instead of permanent error");}
            Files.delete(stream);Files.delete(old);
            try{restarted.requireCursor(scope,8);throw new AssertionError("deleted cache was trusted");}
            catch(ContactChat.HistoryDisk.Gap e){check(e.verified.isEmpty(),"deleted cache resets a live cursor to zero");}
            restarted.append(scope,page(legacy,next,last),0);
            check(ContactChat.historyCursor(new ContactChat.HistoryDisk(root).read(scope))==8,"server backfill recreates cache");
            try(java.io.RandomAccessFile oversized=new java.io.RandomAccessFile(stream.toFile(),"rw")){
                oversized.setLength(110L*1024*1024+1);
            }
            try{restarted.requireCursor(scope,8);throw new AssertionError("oversize cache was trusted");}
            catch(ContactChat.HistoryDisk.Gap e){check(e.verified.isEmpty(),"oversize cache re-pulls without reading the large file");}
            restarted.append(scope,page(legacy,next,last),0);
            check(Files.size(stream)<2_000&&ContactChat.historyCursor(new ContactChat.HistoryDisk(root).read(scope))==8,
                "oversize unverified tail is removed only on authenticated recovery");
            restarted.remove(scope);
            check(!Files.exists(old)&&!Files.exists(stream),"scoped removal clears both encrypted files");
        }finally{
            try(java.util.stream.Stream<Path> files=Files.walk(root)){
                for(Path f:(Iterable<Path>)files.sorted(Comparator.reverseOrder())::iterator)Files.delete(f);
            }
        }
        System.out.println("PASS "+count+" Android bounded chat cache recovery, draft privacy, receipt batching and lease retry checks");
    }
}
