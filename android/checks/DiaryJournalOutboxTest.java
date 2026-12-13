package app.betweenus.diary;
import java.nio.file.*;
import java.io.IOException;
import java.util.*;
import org.json.*;

public final class DiaryJournalOutboxTest {
    public static void main(String[] unused)throws Exception {
        Path tmp=Files.createTempDirectory("journal-outbox");
        try{
            String scope="11111111-1111-4111-8111-111111111111";
            String id=String.join("",Collections.nCopies(64,"a"));
            JSONObject op=DiaryModel.object("space",scope,"id",id,"base",0,"cipher",String.join("",Collections.nCopies(40,"b")),"deleted",false);
            DiaryJournalOutbox first=new DiaryJournalOutbox(tmp.toFile(),"alice",scope);
            first.hold(op);first.hold(op);
            DiaryJournalOutbox restored=new DiaryJournalOutbox(tmp.toFile(),"alice",scope);
            assertThat(restored.pending().size()==1);
            assertThat(new DiaryJournalOutbox(tmp.toFile(),"bobby",scope).pending().isEmpty());
            JSONObject newer=new JSONObject(op.toString()).put("cipher",String.join("",Collections.nCopies(40,"c")));
            try{restored.hold(newer);throw new AssertionError("overwrote an uncertain push");}catch(IOException expected){}
            assertThat(!restored.acknowledge(newer,id,1));
            assertThat(!restored.acknowledge(op,id,2));
            assertThat(restored.pending().size()==1&&restored.acknowledge(op,id,1));
            assertThat(restored.pending().isEmpty());
            restored.hold(op);
            restored.quarantine(op);
            assertThat(first.pending().isEmpty());
            try(java.util.stream.Stream<Path> files=Files.walk(tmp)){
                Path saved=files.filter(f->f.getFileName().toString().contains(".private-")).findFirst().orElseThrow(AssertionError::new);
                JSONObject protectedOperation=new JSONObject(new String(Files.readAllBytes(saved),java.nio.charset.StandardCharsets.UTF_8));
                assertThat(protectedOperation.getString("cipher").equals(op.getString("cipher")));
            }
            System.out.println("PASS: Android sealed private legacy operation retained locally without replay");
            System.out.println("PASS: Android outbox survives reopen, never changes uncertain cipher, isolates accounts, matches ack");
        }finally{
            try(java.util.stream.Stream<Path> all=Files.walk(tmp)){
                for(Path f:all.sorted(Comparator.reverseOrder()).toArray(Path[]::new))Files.deleteIfExists(f);
            }
        }
    }
    static void assertThat(boolean ok) {if(!ok)throw new AssertionError();}
}
