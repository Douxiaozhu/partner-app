package app.betweenus.diary;

import org.json.JSONArray;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.WeekFields;
import java.util.Locale;
import java.util.List;
import java.util.Map;
import static app.betweenus.diary.DiaryModel.*;

public final class MemoryInsightsTest {
    private static int assertions;
    private static void check(boolean value,String text){if(!value)throw new AssertionError(text);assertions++;}
    private static long t(String time){return Instant.parse(time).toEpochMilli();}
    public static void main(String[] args){
        ZoneId zone=ZoneId.of("Asia/Shanghai");
        DiaryModel model=new DiaryModel();
        String place1=id(),place2=id();
        model.save("places",object("id",place1,"name","湖边"));
        model.save("places",object("id",place2,"name","山坡"));
        model.save("dates",object("id",id(),"when",t("2026-01-31T16:02:00Z"),"title","甲","place",place1,"kind","散步","rating",5,"photos",new JSONArray().put("A").put("B")));
        model.save("dates",object("id",id(),"when",t("2026-01-31T16:05:00Z"),"title","乙","place",place1,"kind","散步","rating",4,"photos",new JSONArray().put("B").put("C")));
        model.save("dates",object("id",id(),"when",t("2025-03-31T16:05:00Z"),"title","丙","place",place2,"kind","电影","rating",0,"photos",new JSONArray().put("D")));
        long now=t("2026-02-02T08:00:00Z");
        MemoryInsights.Stats stats=new MemoryInsights.Stats(model,now,zone,Locale.GERMANY);
        check(stats.total==3&&stats.week==0&&stats.month==2&&stats.year==2,"local week/month/year");
        check(stats.ratings[4]==1&&stats.ratings[3]==1&&stats.ratings[0]==0,"ratings omit missing");
        check(stats.months[11]==2&&stats.months[1]==1,"12 mo oldest first");
        check(Math.abs(stats.monthlyAverage-3d/11)<1e-8,"average uses calendar months inclusive");
        check(stats.commonKind.equals("散步")&&stats.commonPlace.equals("湖边"),"most common kind/place");
        check(stats.first==t("2025-03-31T16:05:00Z")&&stats.last==t("2026-01-31T16:05:00Z"),"first and last");
        check(MemoryInsights.datesInMonth(model,YearMonth.of(2026,2),zone).get(LocalDate.of(2026,2,1)).size()==2,"cross-time-zone civil date");
        check(MemoryInsights.datesInMonth(model,YearMonth.of(2026,1),ZoneId.of("UTC")).get(LocalDate.of(2026,1,31)).size()==2,"cross-time-zone month");
        check(MemoryInsights.firstOffset(YearMonth.of(2026,2),WeekFields.ISO)==6,"Monday-first offset");
        check(MemoryInsights.firstOffset(YearMonth.of(2026,2),WeekFields.SUNDAY_START)==0,"Sunday-first offset");
        model.save("journals",object("id",id(),"when",now,"unlock",now+1,"photos",new JSONArray().put("HIDDEN")));
        model.save("journals",object("id",id(),"when",now,"unlock",now,"photos",new JSONArray().put("OPEN")));
        model.save("wishes",object("id",id(),"place",place1,"photos",new JSONArray().put("WISH")));
        Map<YearMonth,List<String>> photo=MemoryInsights.album(model,zone,now);
        List<String> feb=photo.get(YearMonth.of(2026,2));
        check(feb.size()==4&&feb.get(0).equals("OPEN")&&!feb.contains("HIDDEN"),"locked capsule hidden, ref deduplication and descending dates");
        check(photo.get(null).contains("WISH"),"undated attachment preserved");
        check(MemoryInsights.recentDatePhotos(model,3).toString().equals("[\"B\",\"C\",\"A\"]"),"first 3 recent date photos with deduplication");
        check(MemoryInsights.recentDatePhotos(model,0).length()==0,"no photo requested");
        check(new MemoryInsights.Stats(new DiaryModel(),now,zone,Locale.US).monthlyAverage==0,"empty stats");
        System.out.println(assertions+" memory and calendar checks passed");
    }
}
