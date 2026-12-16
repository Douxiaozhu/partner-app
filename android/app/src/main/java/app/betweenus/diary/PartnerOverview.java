package app.betweenus.diary;

import org.json.JSONArray;
import org.json.JSONObject;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneId;
import java.util.LinkedHashSet;
import java.util.Set;
import static app.betweenus.diary.DiaryModel.*;

final class PartnerOverview {
    static final String RELATIONSHIP_ID="relationship-anniversary";
    private PartnerOverview() {}
    static int[] remaining(long target,long now){
        if(target<=now)return new int[]{0,0,0};
        long minutes=Math.min(Integer.MAX_VALUE,(target-now-1)/60_000L+1);
        return new int[]{(int)(minutes/1440),(int)(minutes%1440/60),(int)(minutes%60)};
    }
    static Period together(LocalDate start,LocalDate today){
        // Period is end-exclusive. Include today, just like the numeric day count.
        return start==null||start.isAfter(today)?Period.ZERO:Period.between(start,today.plusDays(1));
    }
    static final class Day {
        final LocalDate date;
        final JSONObject record;
        Day(LocalDate date,JSONObject record){this.date=date;this.record=record;}
    }
    static Day nextSpecial(DiaryModel model,LocalDate today,ZoneId zone){
        LocalDate origin=model.relationshipStart(zone);
        // A relationship starting today has its first annual anniversary next year.
        LocalDate relationship=origin==null?null:ReminderQueue.nextAnniversaryDate(origin,true,today);
        if(relationship!=null&&relationship.equals(origin))
            relationship=ReminderQueue.nextAnniversaryDate(origin,true,origin.plusDays(1));
        Day best=relationship==null?null:new Day(relationship,null);
        for(JSONObject row:model.list("special")){
            LocalDate day=ReminderQueue.nextAnniversaryDate(ReminderQueue.anniversaryDay(row,zone),row.optBoolean("yearly"),today);
            if(day!=null&&(best==null||day.isBefore(best.date)))best=new Day(day,row);
        }
        return best;
    }
    static JSONArray recentPhotos(DiaryModel model,int limit){
        Set<String> seen=new LinkedHashSet<>();
        JSONArray result=new JSONArray();
        for(JSONObject entry:model.order("dates","when",false)){
            JSONArray ids=array(entry,"photos");
            for(int i=0;i<ids.length()&&result.length()<limit;i++){
                String value=ids.optString(i);
                if(!value.isEmpty()&&seen.add(value))result.put(value);
            }
            if(result.length()>=limit)break;
        }
        return result;
    }
    static String amount(String input){
        String value=input==null?"":input.trim().replace(',','.');
        if(!value.matches("[0-9]{1,12}(?:\\.[0-9]{1,6})?")||new BigDecimal(value).signum()<=0)
            throw new IllegalArgumentException("请输入大于零的金额。");
        return value;
    }
    static void clear(DiaryModel model,String scope){
        switch(scope){
            case "all":
                DiaryModel blank=new DiaryModel();
                put(model.diary,"profile",blank.profile());
                for(String group:new String[]{"dates","places","plans","wishes","goals","todosV2","journals","special","expensesV2"})
                    put(model.diary,group,new JSONArray());
                model.diary.remove("archivedAt");
                break;
            case "dates":
                for(JSONObject item:model.list("dates"))model.remove("dates",str(item,"id"));
                break;
            case "plans":
                for(String group:new String[]{"plans","wishes","goals","todosV2"})put(model.diary,group,new JSONArray());
                break;
            case "journals":case "expensesV2":case "special":
                put(model.diary,scope,new JSONArray());
                break;
            default:throw new IllegalArgumentException("不支持此清除选项。");
        }
    }
}
