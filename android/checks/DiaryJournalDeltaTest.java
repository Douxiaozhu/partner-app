package app.betweenus.diary;

public final class DiaryJournalDeltaTest {
    public static void main(String[] args)throws Exception {
        using(DiaryJournalDelta.Next.REMOTE,1,"base",2,false,"base",false);
        using(DiaryJournalDelta.Next.PUSH,2,"base",2,false,"local",false);
        using(DiaryJournalDelta.Next.DELETE,2,"base",2,false,null,false);
        using(DiaryJournalDelta.Next.CONFLICT,2,"base",3,false,"local",false);
        using(DiaryJournalDelta.Next.CONFLICT,1,null,2,true,"from stale backup",false);
        using(DiaryJournalDelta.Next.CONFLICT,2,"base",1,false,"base",true);
        using(DiaryJournalDelta.Next.NOTHING,2,"base",3,false,"matches server",true);
        using(DiaryJournalDelta.Next.PUSH,0,null,0,false,"new",false);
        org.json.JSONObject applied=DiaryModel.object("a",DiaryModel.object("version",2,"digest","base"));
        java.util.Map<String,String> clean=java.util.Collections.singletonMap("a","base");
        java.util.Map<String,Integer> recent=java.util.Collections.singletonMap("a",3);
        if(DiaryJournalDelta.receiveGate(applied,clean,recent)!=DiaryJournalDelta.ReceiveGate.ALLOW||
           DiaryJournalDelta.receiveGate(applied,java.util.Collections.singletonMap("a","edit"),recent)!=DiaryJournalDelta.ReceiveGate.PENDING_LOCAL||
           DiaryJournalDelta.receiveGate(applied,java.util.Collections.emptyMap(),recent)!=DiaryJournalDelta.ReceiveGate.PENDING_LOCAL||
           DiaryJournalDelta.receiveGate(applied,clean,java.util.Collections.emptyMap())!=DiaryJournalDelta.ReceiveGate.INCOMPLETE)
            throw new AssertionError("receive-only local/remote checks");
        String id=DiaryModel.id();
        DiaryJournalProjection.Row a=new DiaryJournalProjection.Row("dates",id,DiaryModel.object("id",id,"title","示例"));
        DiaryJournalProjection.Row b=new DiaryJournalProjection.Row("dates",id,DiaryModel.object("title","示例","id",id));
        if(!DiaryJournalDelta.digest(a).equals(DiaryJournalDelta.digest(b)))throw new AssertionError();
        System.out.println("PASS: Android sync diff protects offline edits and compares unordered fields");
    }
    static void using(DiaryJournalDelta.Next expected,int base,String baseLocal,int remote,boolean deleted,String local,boolean same){
        if(DiaryJournalDelta.plan(base,baseLocal,remote,deleted,local,same)!=expected)throw new AssertionError(expected);
    }
}
