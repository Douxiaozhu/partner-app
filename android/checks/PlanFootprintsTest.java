package app.betweenus.diary;

import org.json.JSONArray;
import org.json.JSONObject;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static app.betweenus.diary.DiaryModel.*;

public final class PlanFootprintsTest {
    private static int assertions;
    private static void check(boolean test,String label){
        if(!test)throw new AssertionError(label);
        assertions++;
    }
    public static void main(String[] args){
        ZoneId la=ZoneId.of("America/Los_Angeles");
        long first=ZonedDateTime.of(2025,3,2,2,30,0,0,la).toInstant().toEpochMilli();
        List<Long> dates=PlanFootprints.schedule(first,3,1,la);
        check(dates.size()==3 && dates.get(0)==first,"batch includes original occurrence");
        check(Instant.ofEpochMilli(dates.get(1)).atZone(la).getHour()==3,"spring gap advances this occurrence");
        check(Instant.ofEpochMilli(dates.get(2)).atZone(la).getHour()==2,"following week returns to original hour");
        check(PlanFootprints.localDate(dates.get(2),la).equals(LocalDate.of(2025,3,16)),"weekly local date");
        check(PlanFootprints.within(dates.get(2),null,LocalDate.of(2025,3,16),la),"range end is inclusive");
        check(!PlanFootprints.within(first,LocalDate.of(2025,3,4),null,la),"date before range");
        boolean refused=false;try{PlanFootprints.schedule(first,53,1,la);}catch(IllegalArgumentException e){refused=true;}
        check(refused,"too many weekly recurrences rejected");
        check(PlanFootprints.durationTime(null)==3600000L,"legacy default calendar hour");
        check(PlanFootprints.duration(object("durationMinutes",75))==75,"iOS native plan duration preserved");
        check(PlanFootprints.duration(object("durationMinutes",99999))==60,"invalid imported duration cannot overflow");
        JSONObject station=object("name","Café 猫","city","滨海","streetAddress","海岸路","category","咖啡馆");
        check(PlanFootprints.matchesPlace(station,"cafe 滨海"),"accent-folded tokens across fields");
        check(!PlanFootprints.matchesPlace(station,"猫 北京"),"all search tokens match");
        check(PlanFootprints.matchesPlace(station,"  "),"blank search matches");
        JSONObject wish=object("note","点抹茶拿铁");
        check(PlanFootprints.matchesWish(station,wish,"cafe 拿铁"),"checklist matches across place and wish notes");
        check(!PlanFootprints.matchesWish(station,wish,"上海 拿铁"),"checklist still requires every search token");
        check(PlanFootprints.matchesWish(null,wish,"抹茶"),"a legacy entry with no place still searches by note");
        DiaryModel list=new DiaryModel();
        String cafe=list.resolve("","岛屿咖啡","苏州","湖岸路",null,null,"咖啡馆");
        check(str(list.get("places",cafe),"category").equals("咖啡馆"),"new place persists chosen category");
        check(list.resolve("","岛屿咖啡","苏州","湖岸路",null,null,"餐厅").equals(cafe),
            "reuse an existing place without reclassifying it");
        check(str(list.get("places",cafe),"category").equals("咖啡馆"),"existing place metadata remains untouched");
        list.save("wishes",object("id",id(),"place",cafe,"note","点抹茶拿铁","done",false));
        check(PlanFootprints.containsWishForPlace(list.list("wishes"),cafe),"duplicate from shared location detected");
        check(!PlanFootprints.containsWishForPlace(list.list("wishes"),""),"an empty place cannot be a duplicate");
        DiaryModel roundTrip=DiaryModel.read(list.root.toString());
        JSONObject savedWish=roundTrip.list("wishes").get(0);
        check(PlanFootprints.category(roundTrip,savedWish).equals("咖啡馆")&&!savedWish.optBoolean("done"),
            "existing backup format round-trips wishlist and related category");
        JSONObject old=object("id","old","when",first,"place","place A","photos",new JSONArray(Arrays.asList("p2","p1")));
        JSONObject recent=object("id","new","place","place A","photos",new JSONArray(Arrays.asList("p1","p3")));
        List<JSONObject> visits=PlanFootprints.visits(Arrays.asList(recent,old)).get("place A");
        check(str(visits.get(0),"id").equals("new"),"visit order maintained");
        JSONArray photos=PlanFootprints.photosForVisits(visits,12);
        check(photos.length()==3 && photos.optString(0).equals("p1") && photos.optString(2).equals("p2"),"photos unique and recent first");
        check(PlanFootprints.photosForVisits(visits,1).length()==1,"photos bounded");
        JSONArray tasks=new JSONArray(Arrays.asList(object("id","a","title","Buy tea","done",true),object("id","b","title","Buy tea","done",false)));
        JSONArray restored=PlanFootprints.replaceTasks(tasks,"Buy tea\nBuy tea\nAnother");
        check(PlanFootprints.doneTasks(restored)==1,"only original first duplicate completed");
        check(str(restored.optJSONObject(0),"id").equals("a") && str(restored.optJSONObject(1),"id").equals("b"),"duplicate task names keep independent IDs");
        JSONObject matching=object("title","Tea Time","when",first,"place","x","state","待安排");
        check(PlanFootprints.duplicatePlan(Collections.singletonList(matching)," tea  time ","x",first),"duplicate plan normalized");
        put(matching,"state","已取消");
        check(!PlanFootprints.duplicatePlan(Collections.singletonList(matching),"tea time","x",first),"cancelled predecessor does not prevent rebooking");
        check(PlanFootprints.inactive(matching),"cancelled separated from active");
        System.out.println(assertions+" plans and footprints checks passed");
    }
}
