package app.betweenus.diary;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.*;
import org.json.JSONObject;

public final class DiaryJournalIntegrityTest{
    private static final String PLACE="aaaaaaaa-aaaa-4aaa-aaaa-aaaaaaaaaaaa",
        ALT="bbbbbbbb-bbbb-4bbb-bbbb-bbbbbbbbbbbb",DATE="dddddddd-dddd-4ddd-addd-dddddddddddd";
    private static int count;
    private static void check(boolean pass,String detail){if(!pass)throw new AssertionError(detail);count++;}
    private static DiaryJournalInbox.Entry cloud(String id,String section,String stable,JSONObject value){
        return new DiaryJournalInbox.Entry(id,section,stable,value,1,1,false);
    }
    public static void main(String[] args)throws Exception {
        DiaryJournalInbox.Entry parent=cloud("parent","places",PLACE,DiaryModel.object("id",PLACE,"name","Blue Bottle"));
        DiaryJournalInbox.Entry child=cloud("child","dates",DATE,DiaryModel.object("id",DATE,"place",PLACE));
        DiaryJournalProjection.Row kept=new DiaryJournalProjection.Row("dates",DATE,DiaryModel.object("id",DATE,"place",PLACE,"title","New title"));
        DiaryJournalProjection.Row moved=new DiaryJournalProjection.Row("dates",DATE,DiaryModel.object("id",DATE,"place",ALT));
        DiaryJournalProjection.Row added=new DiaryJournalProjection.Row("dates",ALT,DiaryModel.object("id",ALT,"place",PLACE));
        Set<String> empty=Collections.emptySet();
        List<DiaryJournalInbox.Entry> remote=Arrays.asList(parent,child);
        check(DiaryJournalRelations.wouldOrphan(parent,remote,empty,Collections.emptyMap(),Collections.emptyList()),"cloud child blocks delete");
        check(DiaryJournalRelations.wouldOrphan(parent,remote,empty,Collections.emptyMap(),Collections.singleton(kept)),"updated child must not be skipped");
        check(!DiaryJournalRelations.wouldOrphan(parent,remote,empty,Collections.emptyMap(),Collections.singleton(moved)),"moving child away permits safe delete");
        check(DiaryJournalRelations.wouldOrphan(parent,Collections.singletonList(parent),empty,Collections.emptyMap(),Collections.singleton(added)),"brand-new child blocks delete");
        check(DiaryJournalRelations.wouldOrphan(parent,remote,Collections.singleton("child"),Collections.singletonMap("local",kept),Collections.emptyList()),"frozen local child blocks delete");
        check(!DiaryJournalRelations.wouldOrphan(parent,remote,Collections.singleton("child"),Collections.emptyMap(),Collections.emptyList()),"confirmed child delete permits parent delete");
        DiaryJournalInbox.Entry date=cloud("date","dates",DATE,DiaryModel.object("id",DATE));
        for(String reference:new String[]{"dateID","dateLink"}){
            DiaryJournalProjection.Row dependent=new DiaryJournalProjection.Row("dateID".equals(reference)?"expensesV2":"plans",ALT,DiaryModel.object("id",ALT,reference,DATE));
            check(DiaryJournalRelations.wouldOrphan(date,Collections.singletonList(date),empty,Collections.emptyMap(),Collections.singleton(dependent)),"blocks "+reference);
        }
        JSONObject first=DiaryModel.object("id",PLACE,"name","  Ｂｌｕｅ　 Bottlé ","latitude",31.1234501,"longitude",121.9876501);
        JSONObject proposed=DiaryModel.object("name","Blue\tBottle","latitude",31.1234502,"longitude",121.9876502);
        JSONObject otherBlock=DiaryModel.object("id",ALT,"name","Blue Bottle","latitude",31.12348,"longitude",121.9876502);
        check(DiaryJournalProjection.placeKey(first).equals(DiaryJournalProjection.placeKey(proposed)),"normalize width/accents and collapse whitespace before rounding");
        check(!DiaryJournalProjection.placeKey(otherBlock).equals(DiaryJournalProjection.placeKey(proposed)),"different pin is retained");
        check(PLACE.equals(DiaryJournalProjection.existingPlace(proposed,Arrays.asList(otherBlock,first))),"footprint picks matching established place");
        JSONObject otherAddress=DiaryModel.object("id",ALT,"name","Blue Bottle","latitude",31.1234502,"longitude",121.9876502,"streetAddress","Different branch");
        check(DiaryJournalProjection.existingPlace(proposed,Collections.singletonList(otherAddress))==null,"footprint cannot replace addressed branch from name alone");
        Path d=Files.createTempDirectory("diary-media-stamp-");
        Path a=d.resolve("a.jpg"),b=d.resolve("b.jpg");
        try{
            byte[] bytes={(byte)0xff,(byte)0xd8,0x0a,(byte)0xff,(byte)0xd9};
            Files.write(a,bytes);Files.write(b,bytes);
            FileTime t=FileTime.fromMillis(1_000_000);
            Files.setLastModifiedTime(a,t);Files.setLastModifiedTime(b,t);
            DiaryJournalMediaMemo.Stamp ai=stamp(a),bi=stamp(b);
            check(ai!=null&&bi!=null&&!ai.equals(bi),"same size and mtime cannot impersonate different file");
            DiaryJournalMediaMemo memo=new DiaryJournalMediaMemo();
            List<DiaryJournalProjection.Row> parts=new ArrayList<>();
            DiaryJournalProjection.photoRows(PLACE,bytes,parts::add);
            DiaryJournalProjection.Row piece=parts.get(0);
            Map<String,String> wanted=Collections.singletonMap("row",DiaryJournalDelta.digest(piece));
            DiaryJournalInbox.Entry same=cloud("row","media",piece.stable,piece.value);
            JSONObject altered=new JSONObject(piece.value.toString()).put("data","/9gL/9k=");
            DiaryJournalInbox.Entry wrong=cloud("row","media",piece.stable,altered);
            memo.remember(PLACE,PLACE,ai,ai,wanted);
            check(memo.check(PLACE,PLACE,ai,k->same)==DiaryJournalMediaMemo.Check.COMPLETE,"known file and verified identical chunks hit");
            check(memo.check(PLACE,PLACE,bi,k->same)==DiaryJournalMediaMemo.Check.MISS,"new inode forces local hash and read");
            check(memo.check(PLACE,PLACE,ai,k->wrong)==DiaryJournalMediaMemo.Check.CONFLICT,"mere remote row presence is insufficient");
            check(memo.check(PLACE,PLACE,ai,k->null)==DiaryJournalMediaMemo.Check.MISS,"partial uploads need missing bytes");
            DiaryJournalInbox.Entry tombstone=new DiaryJournalInbox.Entry("row","media",piece.stable,piece.value,2,2,true);
            check(memo.check(PLACE,PLACE,ai,k->tombstone)==DiaryJournalMediaMemo.Check.CONFLICT,"deleted chunk cannot be accepted");
            Files.setLastModifiedTime(a,FileTime.fromMillis(1_000_001));
            check(memo.check(PLACE,PLACE,stamp(a),k->same)==DiaryJournalMediaMemo.Check.MISS,"new mtime invalidates verified file cache");
            memo.clear();
            check(memo.check(PLACE,PLACE,ai,k->same)==DiaryJournalMediaMemo.Check.MISS,"scope eviction forgets prior proof");
        }finally{Files.deleteIfExists(a);Files.deleteIfExists(b);Files.deleteIfExists(d);}
        System.out.println("PASS "+count+" Android relation safety, place equivalence and photo memo integrity checks");
    }
    private static DiaryJournalMediaMemo.Stamp stamp(Path p)throws Exception{
        return DiaryJournalMediaMemo.Stamp.from(Files.readAttributes(p,BasicFileAttributes.class));
    }
}
