package app.betweenus.diary;

import org.json.JSONArray;
import org.json.JSONObject;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.time.temporal.WeekFields;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static app.betweenus.diary.DiaryModel.*;

/** Date and photo grouping, independent of the Android UI. */
final class MemoryInsights {
    private MemoryInsights(){}
    static LocalDate day(long t,ZoneId zone){return Instant.ofEpochMilli(t).atZone(zone).toLocalDate();}
    static int firstOffset(YearMonth month,WeekFields weeks){
        return month.atDay(1).get(weeks.dayOfWeek())-1;
    }
    static Map<LocalDate, List<JSONObject>> datesInMonth(DiaryModel model,YearMonth month,ZoneId zone){
        Map<LocalDate,List<JSONObject>> result=new TreeMap<>();
        for(JSONObject item:model.order("dates","when",false)){
            LocalDate date=day(time(item,"when"),zone);
            if(YearMonth.from(date).equals(month))result.computeIfAbsent(date,k->new ArrayList<>()).add(item);
        }
        return result;
    }
    static final class Stats {
        final int total,week,month,year;
        final long first,last;
        final double monthlyAverage;
        final String commonKind,commonPlace;
        final int[] months;
        final int[] ratings;
        Stats(DiaryModel model,long now,ZoneId zone,Locale locale){
            List<JSONObject> records=model.order("dates","when",true);
            total=records.size();first=records.isEmpty()?0:time(records.get(0),"when");last=records.isEmpty()?0:time(records.get(records.size()-1),"when");
            LocalDate today=day(now,zone);YearMonth current=YearMonth.from(today);
            int offset=today.get(WeekFields.of(locale).dayOfWeek())-1;
            LocalDate firstWeek=today.minusDays(offset),nextWeek=firstWeek.plusDays(7);
            int w=0,m=0,y=0;
            months=new int[12];ratings=new int[5];
            Map<String,Integer> kinds=new TreeMap<>(), places=new TreeMap<>();
            for(JSONObject item:records){
                LocalDate at=day(time(item,"when"),zone);
                if(!at.isBefore(firstWeek)&&at.isBefore(nextWeek))w++;
                YearMonth atMonth=YearMonth.from(at);
                if(current.equals(atMonth))m++;
                if(at.getYear()==today.getYear())y++;
                long chartIndex=11-ChronoUnit.MONTHS.between(atMonth,current);
                if(chartIndex>=0&&chartIndex<12)months[(int)chartIndex]++;
                String kind=str(item,"kind"),place=str(item,"place");
                if(!kind.isEmpty())kinds.merge(kind,1,Integer::sum);
                if(!place.isEmpty())places.merge(place,1,Integer::sum);
                int rating=item.optInt("rating",0);
                if(rating>=1&&rating<=5)ratings[rating-1]++;
            }
            week=w;month=m;year=y;commonKind=maxKey(kinds);commonPlace=model.placeLabel(maxKey(places));
            monthlyAverage=records.isEmpty()?0:total/(double)Math.max(1,ChronoUnit.MONTHS.between(YearMonth.from(day(first,zone)),current)+1);
        }
    }
    private static String maxKey(Map<String,Integer> options){
        String value="";int count=0;
        for(Map.Entry<String,Integer> e:options.entrySet())if(e.getValue()>count){value=e.getKey();count=e.getValue();}
        return value;
    }
    private static final class PhotoRecord {
        final long at;
        final JSONArray photos;
        PhotoRecord(long at,JSONArray photos){this.at=at;this.photos=photos;}
    }

    /** A null year is an undated attachment group, e.g. a wish photograph not linked to a date. */
    static Map<YearMonth,List<String>> album(DiaryModel model,ZoneId zone,long now){
        List<PhotoRecord> records=new ArrayList<>();
        collect(records,model.list("dates"),"when",now,false);
        collect(records,model.list("journals"),"when",now,true);
        collect(records,model.list("expensesV2"),"date",now,false);
        collect(records,model.list("goals"),"completedAt",now,false);
        for(JSONObject item:model.list("wishes")){
            JSONArray photos=array(item,"photos");if(photos.length()==0)continue;
            JSONObject date=model.get("dates",str(item,"dateLink"));
            records.add(new PhotoRecord(time(date,"when"),photos));
        }
        records.sort(Comparator.comparingLong((PhotoRecord x)->x.at).reversed());
        Set<String> seen=new LinkedHashSet<>();
        Map<YearMonth,List<String>> result=new LinkedHashMap<>();
        for(PhotoRecord record:records)for(int i=0;i<record.photos.length();i++){
            String id=record.photos.optString(i);
            if(id.isEmpty()||!seen.add(id))continue;
            YearMonth month=record.at>0?YearMonth.from(day(record.at,zone)):null;
            result.computeIfAbsent(month,k->new ArrayList<>()).add(id);
        }
        return result;
    }
    private static void collect(List<PhotoRecord> result,List<JSONObject> source,String key,long now,boolean respectUnlock){
        for(JSONObject item:source){
            JSONArray photos=array(item,"photos");
            if(photos.length()==0||(respectUnlock&&time(item,"unlock")>now))continue;
            result.add(new PhotoRecord(time(item,key),photos));
        }
    }
    static JSONArray recentDatePhotos(DiaryModel model,int maximum){
        JSONArray result=new JSONArray();
        if(maximum<=0)return result;
        Set<String> seen=new LinkedHashSet<>();
        for(JSONObject item:model.order("dates","when",false)){
            JSONArray list=array(item,"photos");
            for(int i=0;i<list.length();i++){
                String key=list.optString(i);
                if(!key.isEmpty()&&seen.add(key))result.put(key);
                if(result.length()>=maximum)return result;
            }
        }
        return result;
    }
}
