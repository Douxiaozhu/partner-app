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
    static void durable(ContactChat.Scope scope,ContactChat.Scope wrongKey)throws Exception{
        String grant="e".repeat(64),text="sent offline, not the current draft";
        ContactChat.Client client=new ContactChat.Client(scope,(path,json)->{throw new AssertionError("unexpected post");});
        ContactChat.Pending submitted=client.prepare(text);
        ContactResumePolicy.Retry state=new ContactResumePolicy.Retry(10);
        state.interrupted(10);
        long wall=1_800_000_000_000L;
        String saved=ContactResumePolicy.Submission.save(submitted,state,grant,10,wall);
        check(!saved.contains(text)&&!saved.contains(grant),"no plaintext body or session stored");
        ContactResumePolicy.Submission recovered=ContactResumePolicy.Submission.restore(saved,client,grant,1_000,wall+30_000);
        check(recovered.preview.equals(text)&&recovered.packet.id.equals(submitted.id)
                &&recovered.packet.cipher.equals(submitted.cipher),"reboot preserves exact submitted packet");
        check(recovered.retry.take(1_000)&&!recovered.retry.take(1_001),"restored submission can be tried once per wake");
        check(ContactResumePolicy.Submission.matches(saved,recovered.packet)&&
            !ContactResumePolicy.Submission.matches(saved,client.prepare(text)),"old ACK cannot remove newer identical text");
        check(ContactResumePolicy.Submission.restore(saved,client,"f".repeat(64),1_000,wall+2).retry==null,"re-login requires manual retry");
        check(ContactResumePolicy.Submission.restore(saved,client,grant,1_000,wall-1).retry==null,"clock rollback disarms auto send");
        check(ContactResumePolicy.Submission.restore(saved,client,grant,1_000,wall+900_000L).retry==null,"TTL disarms auto send");
        try{
            ContactResumePolicy.Submission.restore(saved,new ContactChat.Client(wrongKey,null),grant,1_000,wall+2);
            throw new AssertionError("wrong key opened pending message");
        }catch(Exception expected){}
        JSONObject changed=new JSONObject(saved);
        changed.getJSONObject("packet").put("sender",scope.peer);
        try{
            ContactResumePolicy.Submission.restore(changed.toString(),client,grant,1_000,wall+2);
            throw new AssertionError("wrong sender accepted");
        }catch(ContactChat.Problem expected){check(expected.getMessage().equals("bad_scope"),"wrong sender rejected");}
        state.failed(new SyncPilot.Problem(429,"slow_down"),100);
        saved=ContactResumePolicy.Submission.save(submitted,state,grant,100,wall);
        recovered=ContactResumePolicy.Submission.restore(saved,client,grant,20,wall+10_000);
        recovered.retry.connected(30);
        check(!recovered.retry.take(60_019)&&recovered.retry.take(60_020),"relaunch preserves server backoff");
        state.failed(new SyncPilot.Problem(403,"pair_required"),200);
        saved=ContactResumePolicy.Submission.save(submitted,state,grant,200,wall+100);
        check(ContactResumePolicy.Submission.restore(saved,client,grant,300,wall+200).retry==null,"terminal failures stay manual");
        state=new ContactResumePolicy.Retry(0);
        for(int attempt=1;attempt<=4;attempt++){
            state.interrupted(attempt);
            saved=ContactResumePolicy.Submission.save(submitted,state,grant,attempt,wall+attempt);
            state=ContactResumePolicy.Submission.restore(saved,client,grant,attempt,wall+attempt).retry;
            check(state.take(attempt),"retry permitted until budget is exhausted");
        }
        state.interrupted(5);
        saved=ContactResumePolicy.Submission.save(submitted,state,grant,5,wall+5);
        check(ContactResumePolicy.Submission.restore(saved,client,grant,6,wall+6).retry==null,"relaunch cannot reset retry budget");
        check(AccountLocalCleanup.key("chat-pending:alice:scope","alice")&&!AccountLocalCleanup.key("chat-pending:alice_2:scope","alice"),
            "account cleanup is scoped");
    }
    static void manualPlace(ContactChat.Scope scope)throws Exception{
        String token="a".repeat(64);
        for(String body:new String[]{ChatLocation.encode(1.25,-2.5,"test"),
                ContactChat.quoted(ChatLocation.encode(1.25,-2.5,"test"),"reply")}){
            ContactChat.Pending original=new ContactChat.Client(scope,null).prepare(body);
            int[] sends={0};
            ContactChat.Client client=new ContactChat.Client(scope,(path,message)->{
                check(path.endsWith("/send")&&original.id.equals(message.getString("id"))&&
                    original.cipher.equals(message.getString("cipher")),"manual retry retains exact place ciphertext and ID");
                if(++sends[0]==1)throw new java.net.SocketException("lost ACK");
                return new ContactChat.HTTP(200,new JSONObject().put("space",scope.space).put("id",original.id)
                    .put("seq",1).put("sent",123));
            });
            ContactResumePolicy.Retry retry=new ContactResumePolicy.Retry(10,body);
            retry.interrupted(10);
            try{client.send(original);throw new AssertionError("missing simulated reset");}
            catch(java.net.SocketException lost){retry.failed(lost,20);}
            retry.connected(30);retry.interrupted(40);
            check(!retry.take(60_000),"fixed location cannot auto-send on reconnect or resume");
            String saved=ContactResumePolicy.Submission.save(original,retry,token,40,1_800_000L);
            check(new JSONObject(saved).getLong("after")==0&&!saved.contains("1.250000"),"place queue is sealed and never armed");
            // Also cover older persisted envelopes that had a live retry deadline.
            String legacy=new JSONObject(saved).put("after",1_800_001L).toString();
            ContactResumePolicy.Submission restored=ContactResumePolicy.Submission.restore(legacy,client,token,100,1_800_005L);
            check(restored.retry==null&&ContactResumePolicy.deliver(restored,client,null,null,null,()->100L)<0&&sends[0]==1,
                "legacy place remains manual after restart even with a retry deadline");
            client.send(restored.packet);
            check(sends[0]==2,"explicit retry remains available");
        }
    }
    static void foreground(ContactChat.Scope scope,Path root)throws Exception{
        String token="c".repeat(64);
        ContactChat.Pending packet=new ContactChat.Client(scope,null).prepare("exact immutable submission");
        ContactChat.HistoryDisk disk=new ContactChat.HistoryDisk(root);
        long[] now={100L};
        class Gate implements ContactResumePolicy.Foreground {
            boolean active=true,bound=true,verified,offline,upload,stopOnUpload;
            int completions,persisted,posts,polls;
            @Override public void check()throws Exception{if(!active)throw new java.io.InterruptedIOException();}
            @Override public void verifyPair()throws Exception{
                if(!bound)throw new SyncPilot.Problem(409,"space_changed");
                if(offline)throw new java.net.UnknownHostException();
                verified=true;
            }
            @Override public void upload(){upload=true;if(stopOnUpload)active=false;}
            @Override public void persist(boolean complete){if(complete)completions++;else persisted++;}
        }
        Gate gate=new Gate();
        ContactChat.Client client=new ContactChat.Client(scope,(path,json)->{
            check(gate.active&&gate.verified,"must verify pair before delivery");
            if(path.endsWith("/poll")){
                gate.polls++;
                JSONArray rows=new JSONArray();
                if(gate.posts>0)rows.put(new JSONObject().put("sender",packet.sender).put("id",packet.id)
                    .put("seq",1).put("cipher",packet.cipher).put("sent",1234));
                return new ContactChat.HTTP(200,new JSONObject().put("space",scope.space).put("rows",rows)
                    .put("cursor",rows.length()).put("more",false));
            }
            check(path.endsWith("/send")&&packet.id.equals(json.getString("id"))&&packet.cipher.equals(json.getString("cipher")),
                "only exact submission, never a read receipt");
            check(gate.persisted>0&&gate.polls>0,"catch-up and persist attempt before writing");
            gate.posts++;throw new java.net.SocketException("lost acknowledgement");
        });
        ContactResumePolicy.Retry initial=new ContactResumePolicy.Retry(100);
        initial.interrupted(100);
        String raw=ContactResumePolicy.Submission.save(packet,initial,token,100,2000);
        ContactResumePolicy.Submission entry=ContactResumePolicy.Submission.restore(raw,client,token,100,2000);
        check(ContactResumePolicy.deliver(entry,client,disk,disk,gate,()->now[0])==4_000&&gate.posts==1&&gate.completions==0,
            "lost send response keeps immutable pending record");
        check(ContactResumePolicy.deliver(entry,client,disk,disk,gate,()->now[0])==4_000&&gate.polls==1,"defer until retry due");
        now[0]+=4_000;
        check(ContactResumePolicy.deliver(entry,client,disk,disk,gate,()->now[0])<0&&gate.completions==1&&
            gate.posts==1&&gate.polls==2&&disk.read(scope).size()==1,"authenticated poll resolves lost response without replay");
        disk.remove(scope);gate.posts=gate.polls=0;gate.bound=false;
        entry=ContactResumePolicy.Submission.restore(raw,client,token,100,2000);
        check(ContactResumePolicy.deliver(entry,client,disk,disk,gate,()->now[0])<0&&gate.posts==0&&gate.polls==0,
            "changed pair blocks foreground history and send");
        gate.bound=true;gate.offline=true;
        entry=ContactResumePolicy.Submission.restore(raw,client,token,100,2000);
        check(ContactResumePolicy.deliver(entry,client,disk,disk,gate,()->now[0])==30_000&&gate.polls==0,
            "offline verification backs off");
        gate.offline=false;gate.stopOnUpload=true;
        String attachment=ContactResumePolicy.Submission.save(packet,initial,token,100,2000,true);
        entry=ContactResumePolicy.Submission.restore(attachment,client,token,100,2000);
        check(ContactResumePolicy.deliver(entry,client,disk,disk,gate,()->now[0])<0&&gate.upload&&gate.posts==0,
            "locking during media upload prevents message POST");
        gate.active=true;gate.verified=false;
        entry=ContactResumePolicy.Submission.restore(raw,client,"b".repeat(64),100,2000);
        check(ContactResumePolicy.deliver(entry,client,disk,disk,gate,()->now[0])<0&&!gate.verified,"new session makes no requests");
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
        drafts.hold("pair-a","edited",1000);drafts.clearIf("sent"::equals);
        check("edited".equals(drafts.takeVerified("pair-a",2000)),"confirmed send preserves an edited draft");
        drafts.hold("pair-a","sent",1000);drafts.clearIf("sent"::equals);
        check(drafts.takeVerified("pair-a",2000)==null,"confirmed send does not restore a stale draft");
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
        durable(scope,wrongKey);
        manualPlace(scope);
        Path root=Files.createTempDirectory("partner-chat-frames-");
        try{
            foreground(scope,root);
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
        System.out.println("PASS "+count+" Android bounded chat cache recovery, durable submission, draft privacy, receipt batching and lease retry checks");
    }
}
