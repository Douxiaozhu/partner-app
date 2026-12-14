package app.betweenus.diary;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import org.json.JSONObject;

public final class DiaryJournalPhaseOneTest {
    private static int checks;
    private static void check(boolean value,String message){
        if(!value)throw new AssertionError(message);
        checks++;
    }
    public static void main(String[] args)throws Exception {
        String key=SharedCipher.newKey(),space="4a111522-a0eb-4a2a-b70d-99faed6000a1",account="fixture";
        String stable="7a111522-a0eb-4a2a-b70d-99faed6000a1";
        String id=DiaryJournalCipher.identity(key,"journals",stable);
        DiaryJournalProjection.Row first=new DiaryJournalProjection.Row("journals",stable,DiaryModel.object("id",stable,"title","one"));
        DiaryJournalProjection.Row next=new DiaryJournalProjection.Row("journals",stable,DiaryModel.object("id",stable,"title","two"));
        Path scratch=Files.createTempDirectory("journal-phase-one-check-");
        try{
            DiaryJournalOutbox queue=new DiaryJournalOutbox(scratch.toFile(),account,space);
            DiaryJournalSender sender=new DiaryJournalSender(space,key,queue,op->
                DiaryModel.object("id",op.getString("id"),"version",op.getInt("base")+1,"seq",19),()->true,true);
            sender.enqueue(first,0,false);sender.flush(1);
            DiaryJournalOutbox reopened=new DiaryJournalOutbox(scratch.toFile(),account,space);
            JSONObject accepted=reopened.accepted().get(id);
            check(reopened.pending().isEmpty()&&accepted!=null,"accepted operation durable independent of pull cursor");
            String base=DiaryJournalSender.operationDigest(space,key,accepted);
            check(DiaryJournalDelta.plan(1,base,1,false,DiaryJournalDelta.digest(next),false)==DiaryJournalDelta.Next.PUSH,"fast second edit truthfully rebased");
            check(DiaryJournalDelta.plan(1,base,1,false,null,false)==DiaryJournalDelta.Next.DELETE,"fast deletion does not revive confirmed creation");
            check(DiaryJournalDelta.plan(1,base,2,false,DiaryJournalDelta.digest(next),false)==DiaryJournalDelta.Next.CONFLICT,"real peer edit not overwritten");
            reopened.pruneAccepted(DiaryModel.object(id,DiaryModel.object("version",1)));
            check(reopened.accepted().isEmpty(),"prune only after checkpoint catches up");
            sender.enqueue(first,0,false);
            JSONObject initial=queue.operation(id);
            sender.replaceUnaccepted(initial,next,false,0);
            JSONObject replacement=queue.operation(id);
            check(!initial.getString("cipher").equals(replacement.getString("cipher")),"unsent row refreshed with fresh ciphertext");
            check(base.equals(DiaryJournalSender.operationDigest(space,key,initial)),"old cipher still verifiable");
            check(queue.superseded().size()==1,"retain exact evidence for timed-out request");
            sender.replaceUnaccepted(replacement,null,false,0);
            check(queue.pending().isEmpty()&&queue.superseded().size()==2,"unconfirmed creation canceled; both potentially accepted sends preserved");
            DiaryJournalInbox.Entry delayed=new DiaryJournalInbox.Entry(id,"journals",stable,first.value,1,8L,false);
            for(DiaryJournalOutbox.Superseded candidate:queue.superseded())queue.finishSuperseded(candidate,
                DiaryJournalSender.acknowledgedInInbox(space,key,candidate.operation,delayed)!=null);
            check(base.equals(DiaryJournalSender.operationDigest(space,key,queue.accepted().get(id)))&&queue.superseded().isEmpty(),"late first write recognized, not mistaken for partner edit");
            JSONObject frozen=DiaryModel.object("cursor",8,"records",DiaryModel.object(id,DiaryModel.object("version",0,"digest",JSONObject.NULL)));
            check(DiaryJournalDelta.checkpointCurrent(frozen,8,Collections.singleton(delayed),Collections.singleton(id)),
                "unchanged unresolved basis does not force disk writes");
            check(!DiaryJournalDelta.checkpointCurrent(frozen,8,Collections.singleton(delayed),Collections.emptySet()),
                "same cursor must still advance the checkpoint once the local copy matches the peer");
            check(DiaryJournalDelta.digest(DiaryJournalDelta.emptyProfile())==null,"legacy-compatible live blank profile equals no local profile");
            check(DiaryJournalDelta.sendOrder(row("places",stable,"A",""),false)<DiaryJournalDelta.sendOrder(first,false),"parents upload before children");
            check(DiaryJournalDelta.sendOrder(row("places",stable,"A",""),true)>DiaryJournalDelta.sendOrder(first,true),"parents delete last");
        }finally{
            try(java.util.stream.Stream<Path> files=Files.walk(scratch)){
                for(Path f:(Iterable<Path>)files.sorted(Comparator.reverseOrder())::iterator)Files.delete(f);
            }
        }
        String lower="1a111522-a0eb-4a2a-b70d-99faed6000a1",
               higher="9a111522-a0eb-4a2a-b70d-99faed6000a1",
               other="5a111522-a0eb-4a2a-b70d-99faed6000a1";
        DiaryJournalProjection.Row child=new DiaryJournalProjection.Row("dates",stable,DiaryModel.object("id",stable,"title","Visit","place",higher,"when",1800000000000L));
        List<DiaryJournalProjection.Row> rows=Arrays.asList(row("places",higher,"Café","First St"),row("places",other,"Cafe","Second St"),child,row("places",lower,"Ｃａｆｅ","First St"));
        DiaryModel local=new DiaryModel();
        DiaryModel normalized=DiaryJournalProjection.candidate(rows,local,Collections.emptySet());
        check(normalized.list("places").size()==2&&normalized.get("places",higher)==null,"smallest UUID wins, retain a different street");
        check(lower.equals(normalized.get("dates",stable).getString("place"))&&higher.equals(child.value.getString("place")),"rewrite links on candidate only");
        Collections.reverse(rows);
        DiaryModel reversed=DiaryJournalProjection.candidate(rows,local,Collections.emptySet());
        check(lower.equals(reversed.get("dates",stable).getString("place")),"merge independent of page order");
        check(local.list("places").isEmpty(),"source not mutated");
        System.out.println("PASS: "+checks+" phase-one journal recovery/checkpoint/topology checks");
    }
    private static DiaryJournalProjection.Row row(String section,String id,String label,String address){
        return new DiaryJournalProjection.Row(section,id,DiaryModel.object("id",id,"name",label,"city","SZ","streetAddress",address,"category","其他"));
    }
}
