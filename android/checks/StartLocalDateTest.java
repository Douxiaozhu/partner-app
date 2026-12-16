package app.betweenus.diary;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import static app.betweenus.diary.DiaryModel.*;

public final class StartLocalDateTest {
    private static int checks;
    private static void verify(boolean b){if(!b)throw new AssertionError("Start date case "+(checks+1));checks++;}
    public static void main(String[] args) throws Exception {
        ZoneOffset plus=ZoneOffset.ofHours(9),minus=ZoneOffset.ofHours(-8);
        long now=Instant.parse("2026-12-10T10:00:00Z").toEpochMilli();
        LocalDate day=LocalDate.of(2026,12,5);
        DiaryModel diary=new DiaryModel();
        verify(diary.days(now,plus)==-1);
        diary.setRelationshipStart(day,plus);
        verify(day.toString().equals(str(diary.profile(),"startLocalDate")));
        verify(time(diary.profile(),"start")==Instant.parse("2026-12-05T03:00:00Z").toEpochMilli());
        verify(new HomeSummary.Together(diary,now,plus).days==6);
        verify(new HomeSummary.Together(diary,now,minus).days==6);
        verify(new HomeSummary.Together(diary,now,plus).elapsed.equals(java.time.Period.ofDays(6)));
        verify(new MemoryReports.LoveStats(diary,now,plus).days==6);
        long midnight=day.atStartOfDay(plus).toInstant().toEpochMilli();
        verify(diary.days(midnight-1,plus)==0);
        verify(diary.days(midnight,plus)==1);
        verify(diary.days(midnight+86_399_999L,plus)==1);
        verify(diary.days(midnight+86_400_000L,plus)==2);
        java.time.ZoneId dst=java.time.ZoneId.of("America/New_York");
        DiaryModel dstDiary=new DiaryModel();
        LocalDate spring=LocalDate.of(2026,3,8);
        dstDiary.setRelationshipStart(spring,dst);
        verify(dstDiary.days(spring.plusDays(1).atStartOfDay(dst).toInstant().toEpochMilli(),dst)==2);
        verify(day.equals(new HomeSummary.Together(diary,now,minus).start));
        DiaryModel restored=DiaryModel.read(diary.root.toString());
        verify(restored.days(now,minus)==6 && restored.root.optInt("version")==1);
        restored.profile().remove("startLocalDate");
        verify(restored.days(now,plus)==6 && restored.days(now,minus)==7);
        verify(!restored.profile().has("startLocalDate")); // Reading legacy does not persist it.
        DiaryModel invalid=restored.copy();
        for(Object value:new Object[]{"2026-02-29","2026-1-02","0000-01-01","2026-12-05T00:00:00","",20261205}){
            put(invalid.profile(),"startLocalDate",value);
            boolean rejected=false;
            try { DiaryModel.read(invalid.root.toString()); }
            catch (IllegalArgumentException expected){rejected=true;}
            verify(rejected);
        }
        diary.setRelationshipStart(null,plus);
        verify(diary.relationshipStart(plus)==null&&!diary.profile().has("start")&&!diary.profile().has("startLocalDate"));
        System.out.println(checks+" civil start day checks passed");
    }
}
