package app.betweenus.diary;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;

import static app.betweenus.diary.DiaryModel.object;

public final class MemoryReportsTest {
    private static int passed;
    public static void main(String[] args){
        DiaryModel d=new DiaryModel();
        ZoneId zone=ZoneId.of("Asia/Shanghai");
        long now=millis("2026-12-04T16:30:00Z");
        long exact=millis("2025-12-04T16:29:00Z");
        long boundary=millis("2025-12-04T15:59:00Z");
        check(MemoryReports.onPreviousYearSameDay(exact,now,zone));
        check(!MemoryReports.onPreviousYearSameDay(boundary,now,zone));
        check(!MemoryReports.onPreviousYearSameDay(now,now,zone));
        check(!MemoryReports.onPreviousYearSameDay(0,now,zone));
        d.save("places",object("id","same-place"));
        d.save("dates",object("id","boundary","when",millis("2025-12-31T16:30:00Z"),"photos",new JSONArray().put("photo-1"),"place","same-place"));
        d.save("dates",object("id","current","when",now,"photos",new JSONArray().put("photo-1").put("photo-2"),"place","same-place"));
        d.save("dates",object("id","historical","when",exact,"place","same-place"));
        d.save("goals",object("id","completed","completedAt",now,"state","已完成"));
        d.save("goals",object("id","legacy","state","已完成"));
        d.save("goals",object("id","active","state","进行中"));
        JSONObject journal=object("id","old","when",exact,"body","private");
        JSONObject capsule=object("id","locked","when",exact,"unlock",now+80000,"body","private");
        JSONObject opened=object("id","opened","when",exact,"unlock",now-10000,"body","private");
        d.save("journals",journal);d.save("journals",capsule);d.save("journals",opened);
        check(MemoryReports.sealed(capsule,now));
        check(!MemoryReports.sealed(capsule,now+80000));
        check(!MemoryReports.sealed(journal,now));
        check(MemoryReports.history(d,now,zone).size()==2);
        check(MemoryReports.history(d,now,zone).stream().noneMatch(x->"locked".equals(DiaryModel.str(x.item,"id"))));
        check(new ArrayList<>(MemoryReports.availableYears(d,zone,2027)).equals(Arrays.asList(2027,2026,2025)));
        MemoryReports.YearStats stats=MemoryReports.year(d,2026,zone);
        check(stats.visits==2&&stats.places==1&&stats.completed==1);
        check(stats.months[0]==1&&stats.months[11]==1&&Arrays.stream(stats.months).sum()==2);
        check(stats.photos.equals(Arrays.asList("photo-1","photo-2")));
        check(MemoryReports.year(d,2028,zone).visits==0);
        check(MemoryReports.year(d,2025,ZoneId.of("UTC")).visits==2);
        MemoryReports.LoveStats card=new MemoryReports.LoveStats(d,now,zone);
        check(card.dates==3&&card.places==1&&card.goals==2&&card.days<0);
        check(Arrays.equals(card.progress(),new long[]{3,3,3,0,0,1}));
        System.out.println(passed+" report and capsule checks passed");
    }
    private static long millis(String text){return Instant.parse(text).toEpochMilli();}
    private static void check(boolean good){if(!good)throw new AssertionError("Report check "+(passed+1));passed++;}
}
