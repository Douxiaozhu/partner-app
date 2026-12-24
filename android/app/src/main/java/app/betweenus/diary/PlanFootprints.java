package app.betweenus.diary;

import org.json.JSONArray;
import org.json.JSONObject;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import static app.betweenus.diary.DiaryModel.*;

/** Civil-time and grouping rules shared by the plan/list UI without Android dependencies. */
final class PlanFootprints {
    private PlanFootprints(){}

    static int duration(JSONObject plan) {
        int minutes=plan==null?60:plan.optInt("durationMinutes",60);
        return minutes>=15 && minutes<=480 ? minutes : 60;
    }

    static long durationTime(JSONObject plan){return duration(plan)*60_000L;}

    static boolean inactive(JSONObject plan) {
        String state=str(plan,"state");
        return "已完成".equals(state)||"已取消".equals(state);
    }

    static LocalDate localDate(long timestamp,ZoneId zone){
        return Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate();
    }

    static boolean within(long instant,LocalDate from,LocalDate through,ZoneId zone){
        if(instant<=0)return from==null&&through==null;
        LocalDate day=localDate(instant,zone);
        return (from==null||!day.isBefore(from))&&(through==null||!day.isAfter(through));
    }

    /** Rebuild each occurrence from the original local wall clock, including after a DST gap. */
    static List<Long> schedule(long first,int count,int weekStep,ZoneId zone) {
        if(first<=0 || count<1 || count>52 || weekStep<1 || weekStep>4)
            throw new IllegalArgumentException("批量计划的份数或间隔无效。");
        List<Long> dates=new ArrayList<>(count);
        ZonedDateTime seed=Instant.ofEpochMilli(first).atZone(zone);
        dates.add(first);
        for(int i=1;i<count;i++)
            dates.add(seed.toLocalDate().plusWeeks((long)i*weekStep).atTime(seed.toLocalTime())
                .atZone(zone).toInstant().toEpochMilli());
        return dates;
    }

    static boolean duplicatePlan(List<JSONObject> plans,String title,String place,long when) {
        String normalizedTitle=normalized(title);
        for(JSONObject record:plans)
            if(time(record,"when")==when && place.equals(str(record,"place"))
                && normalizedTitle.equals(normalized(str(record,"title")))
                && !"已取消".equals(str(record,"state")))return true;
        return false;
    }

    /** One walk through all dates; each place retains reverse chronological visit order. */
    static Map<String,List<JSONObject>> visits(List<JSONObject> orderedDates) {
        Map<String,List<JSONObject>> result=new HashMap<>();
        for(JSONObject date:orderedDates){
            String place=str(date,"place");
            if(!place.isEmpty())result.computeIfAbsent(place,k->new ArrayList<>()).add(date);
        }
        return result;
    }

    static boolean matchesPlace(JSONObject item,String query) {
        return matchesWish(item,null,query);
    }

    static boolean matchesWish(JSONObject place,JSONObject wish,String query) {
        String keywords=normalized(query);
        if(keywords.isEmpty())return true;
        String fields=normalized(str(place,"name")+" "+str(place,"city")+" "+str(place,"streetAddress")
            +" "+str(place,"category")+" "+str(place,"note")+" "+str(wish,"note"));
        for(String word:keywords.split(" "))if(!fields.contains(word))return false;
        return true;
    }

    static boolean containsWishForPlace(List<JSONObject> wishes,String placeId) {
        if(placeId.isEmpty())return false;
        for(JSONObject wish:wishes)if(placeId.equals(str(wish,"place")))return true;
        return false;
    }

    static JSONArray photosForVisits(List<JSONObject> visits,int limit) {
        LinkedHashSet<String> ids=new LinkedHashSet<>();
        for(JSONObject event:visits){
            JSONArray photos=array(event,"photos");
            for(int i=0;i<photos.length()&&ids.size()<limit;i++){
                String ref=photos.optString(i);
                if(!ref.isEmpty())ids.add(ref);
            }
            if(ids.size()>=limit)break;
        }
        return new JSONArray(ids);
    }

    static int doneTasks(JSONArray tasks) {
        int completed=0;
        for(int i=0;i<tasks.length();i++){
            JSONObject task=tasks.optJSONObject(i);
            if(task!=null && task.optBoolean("done"))completed++;
        }
        return completed;
    }

    static JSONArray replaceTasks(JSONArray existing,String lines) {
        Map<String,ArrayDeque<JSONObject>> byTitle=new HashMap<>();
        for(int i=0;i<existing.length();i++){
            JSONObject task=existing.optJSONObject(i);
            String title=str(task,"title").trim();
            if(task!=null&&!title.isEmpty())
                byTitle.computeIfAbsent(title,k->new ArrayDeque<>()).add(task);
        }
        JSONArray updated=new JSONArray();
        for(String input:lines.split("\\r?\\n")){
            String title=input.trim();
            if(title.isEmpty())continue;
            ArrayDeque<JSONObject> candidates=byTitle.get(title);
            JSONObject old=candidates==null?null:candidates.poll();
            updated.put(old!=null?old:object("id",id(),"title",title,"done",false));
        }
        return updated;
    }

    static String category(DiaryModel model,JSONObject wish) {
        String value=str(model.get("places",str(wish,"place")),"category").trim();
        return value.isEmpty()?"其他":value;
    }

    static List<String> categories(Collection<String> raw) {
        LinkedHashSet<String> result=new LinkedHashSet<>();
        ArrayList<String> sorted=new ArrayList<>();
        for(String item:raw){if(item!=null&&!item.trim().isEmpty())sorted.add(item.trim());}
        sorted.sort(java.text.Collator.getInstance());
        result.addAll(sorted);
        return new ArrayList<>(result);
    }
}
