package app.betweenus.diary;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static app.betweenus.diary.DiaryModel.array;
import static app.betweenus.diary.DiaryModel.str;
import static app.betweenus.diary.DiaryModel.time;

/** Offline, civil-date reporting. This helper never sees the media directory or exposes capsule text. */
final class MemoryReports {
    static boolean sealed(JSONObject journal,long now) {
        return time(journal,"unlock")>now;
    }

    static boolean onPreviousYearSameDay(long timestamp,long now,ZoneId zone){
        if(timestamp==0)return false;
        LocalDate earlier=Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate();
        LocalDate today=Instant.ofEpochMilli(now).atZone(zone).toLocalDate();
        return earlier.getYear()<today.getYear()&&earlier.getMonth()==today.getMonth()
            &&earlier.getDayOfMonth()==today.getDayOfMonth();
    }

    static final class HistoryRow {
        final JSONObject item;
        final boolean date;
        HistoryRow(JSONObject item,boolean date){this.item=item;this.date=date;}
    }

    static List<HistoryRow> history(DiaryModel model,long now,ZoneId zone){
        List<HistoryRow> results=new ArrayList<>();
        for(JSONObject journal:model.list("journals"))
            if(!MusicLink.isEntry(journal)&&time(journal,"unlock")==0&&onPreviousYearSameDay(time(journal,"when"),now,zone))
                results.add(new HistoryRow(journal,false));
        for(JSONObject date:model.list("dates"))
            if(onPreviousYearSameDay(time(date,"when"),now,zone))results.add(new HistoryRow(date,true));
        results.sort(Comparator.comparingLong((HistoryRow r)->time(r.item,"when")).reversed());
        return results;
    }

    static final class YearStats {
        final int visits, places, completed;
        final int[] months;
        final List<String> photos;
        YearStats(int visits,int places,int completed,int[] months,List<String> photos){
            this.visits=visits;this.places=places;this.completed=completed;this.months=months;this.photos=photos;
        }
    }

    static Set<Integer> availableYears(DiaryModel model,ZoneId zone,int current){
        Set<Integer> years=new TreeSet<>(Comparator.reverseOrder());years.add(current);
        for(JSONObject date:model.list("dates"))addYear(years,time(date,"when"),zone);
        for(JSONObject goal:model.list("goals"))addYear(years,time(goal,"completedAt"),zone);
        return years;
    }
    private static void addYear(Set<Integer> years,long when,ZoneId zone){
        if(when!=0)years.add(Instant.ofEpochMilli(when).atZone(zone).getYear());
    }

    static YearStats year(DiaryModel model,int year,ZoneId zone){
        int visits=0,completed=0;
        int[] months=new int[12];
        Set<String> places=new LinkedHashSet<>(),photos=new LinkedHashSet<>();
        for(JSONObject date:model.order("dates","when",false)){
            long time=time(date,"when");if(time==0)continue;
            LocalDate civil=Instant.ofEpochMilli(time).atZone(zone).toLocalDate();
            if(civil.getYear()!=year)continue;
            visits++;months[civil.getMonthValue()-1]++;
            String place=str(date,"place");if(!place.isEmpty())places.add(place);
            JSONArray attachments=array(date,"photos");
            for(int i=0;i<attachments.length();i++){
                String id=attachments.optString(i);if(!id.isEmpty())photos.add(id);
            }
        }
        for(JSONObject goal:model.list("goals")){
            long end=time(goal,"completedAt");
            if(end!=0&&Instant.ofEpochMilli(end).atZone(zone).getYear()==year)completed++;
        }
        return new YearStats(visits,places.size(),completed,months,new ArrayList<>(photos));
    }

    static final class LoveStats {
        final long days;
        final int dates,places,goals;
        LoveStats(DiaryModel model,long now,ZoneId zone){
            days=model.days(now,zone);dates=model.list("dates").size();places=model.visited();
            int finished=0;
            for(JSONObject goal:model.list("goals"))if("已完成".equals(str(goal,"state")))finished++;
            goals=finished;
        }
        long[] progress(){return new long[]{dates,dates,dates,Math.max(0,days),Math.max(0,days),places};}
    }

    private MemoryReports() {}
}
