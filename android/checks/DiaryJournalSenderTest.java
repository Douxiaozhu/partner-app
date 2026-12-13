package app.betweenus.diary;
import java.nio.file.*;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.atomic.*;
import org.json.*;

public final class DiaryJournalSenderTest {
    public static void main(String[] unused)throws Exception {
        Path tmp=Files.createTempDirectory("journal-sender");
        try{
            String scope="11111111-1111-4111-8111-111111111111";
            String circle=String.join("",Collections.nCopies(64,"a"));
            AtomicBoolean lease=new AtomicBoolean(true);
            AtomicReference<JSONObject> accepted=new AtomicReference<>();
            AtomicInteger requests=new AtomicInteger(0);
            AtomicReference<DiaryJournalInbox.Entry> cloud=new AtomicReference<>();
            DiaryJournalSender.Transport fake=op->{
                int count=requests.incrementAndGet();
                if(count==1){
                    accepted.set(op);
                    String id=op.getString("id");
                    JSONObject saved=new JSONObject(DiaryJournalCipher.open(circle,scope,id,1,op.getString("cipher")));
                    cloud.set(new DiaryJournalInbox.Entry(id,"dates","fixture-id",saved.getJSONObject("value"),1,7,false));
                    throw new IOException("synthetic response loss after acceptance");
                }
                check(op.getString("cipher").equals(accepted.get().getString("cipher")));
                JSONObject proof=DiaryJournalSender.acknowledgedInInbox(scope,circle,op,cloud.get());
                if(proof==null)throw new IOException("synthetic HTTP 409");
                return proof;
            };
            DiaryJournalOutbox box=new DiaryJournalOutbox(tmp.toFile(),"alice",scope);
            DiaryJournalSender first=new DiaryJournalSender(scope,circle,box,fake,lease::get);
            DiaryJournalProjection.Row row=new DiaryJournalProjection.Row("dates","fixture-id",DiaryModel.object("id","fixture-id","title","夹具"));
            first.enqueue(row,0,false);first.enqueue(row,0,false);

            try{first.flush(1);throw new AssertionError("expected synthetic time-out");}catch(IOException expected){}
            check(box.pending().size()==1);
            lease.set(false);
            DiaryJournalOutbox reopened=new DiaryJournalOutbox(tmp.toFile(),"alice",scope);
            DiaryJournalSender again=new DiaryJournalSender(scope,circle,reopened,fake,lease::get);
            try{again.flush(1);throw new AssertionError("old account wrote");}catch(IOException expected){}
            check(requests.get()==1&&reopened.pending().size()==1);
            lease.set(true);
            DiaryJournalInbox.Entry server=cloud.get();
            check(DiaryJournalSender.acknowledgedInInbox(scope,circle,accepted.get(),
                new DiaryJournalInbox.Entry(server.id,server.collection,server.stable,DiaryModel.object("id",server.stable,"title","另一个版本"),1,7,false))==null);
            check(DiaryJournalSender.acknowledgedInInbox(scope,circle,accepted.get(),
                new DiaryJournalInbox.Entry(server.id,server.collection,server.stable,server.value,2,8,false))==null);
            check(again.flush(1)==1&&requests.get()==2&&reopened.pending().isEmpty());
            System.out.println("PASS: Android sender authenticates an already-written row after a lost reply; rejects divergent or newer rows and stale accounts");
        }finally{
            try(java.util.stream.Stream<Path> all=Files.walk(tmp)){
                for(Path f:all.sorted(Comparator.reverseOrder()).toArray(Path[]::new))Files.deleteIfExists(f);
            }
        }
    }
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
}
