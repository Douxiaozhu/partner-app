package app.betweenus.diary;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static app.betweenus.diary.DiaryModel.*;

/** Compact, content-free index. No names, notes, locations, or photos go into the file. */
final class ReminderIndex {
    static final String FILE_NAME = "reminders-v1.json";
    final JSONObject root;

    private ReminderIndex(JSONObject root) { this.root = root; }
    boolean archived() { return root.optBoolean("archived"); }

    static ReminderIndex fromDiary(DiaryModel diary, ZoneId zone, long length, long modified) {
        JSONArray todos = new JSONArray(), expenses = new JSONArray(), anniversaries = new JSONArray();
        if (!diary.archived()) {
            for (JSONObject item : diary.list("todosV2")) {
                long at = time(item, "due");
                if (at > 0 && item.optBoolean("notify") && !item.optBoolean("done"))
                    todos.put(object("id",str(item,"id"),"at",at));
            }
            // Keep valid historical entries so a backwards wall-clock change can be reconciled.
            for (JSONObject item : diary.expenseReminderQueue(0)) {
                long at=time(item,"dateEnd");
                if(at>0) expenses.put(object("id",str(item,"id"),"at",at));
            }
            LocalDate start=diary.relationshipStart(zone);
            if(start!=null&&diary.profile().optBoolean("relationshipReminder",true)&&start.getYear()<9999)
                anniversaries.put(object("id",PartnerOverview.RELATIONSHIP_ID,"day",start.plusYears(1).toString(),
                    "original",start.toString(),"yearly",true));
            for (JSONObject item : diary.list("special")) {
                if (!item.optBoolean("notify")) continue;
                LocalDate day=ReminderQueue.anniversaryDay(item,zone);
                if(day!=null) anniversaries.put(object("id",str(item,"id"),"day",day.toString(),"yearly",item.optBoolean("yearly")));
            }
        }
        return new ReminderIndex(object("version",2,"length",length,"modified",modified,
            "archived",diary.archived(),"todo",todos,"expense",expenses,"anniversary",anniversaries));
    }

    static ReminderIndex read(String serialized, long length, long modified) throws Exception {
        JSONObject j = new JSONObject(serialized);
        if (j.optInt("version") != 2 || j.optLong("length",-1)!=length || j.optLong("modified",-1)!=modified)
            return null;
        for (String key : new String[]{"todo","expense","anniversary"})
            if (j.optJSONArray(key)==null) return null;
        return new ReminderIndex(j);
    }

    List<ReminderQueue.Entry> entries(int kind, long now, ZoneId zone) {
        String key = kind == ReminderQueue.TODO ? "todo" : kind == ReminderQueue.EXPENSE ? "expense" : "anniversary";
        List<ReminderQueue.Entry> entries = new ArrayList<>();
        if (archived()) return entries;
        JSONArray list = array(root,key);
        for (int i=0; i<list.length(); i++) {
            JSONObject row = list.optJSONObject(i);
            if (row == null || str(row,"id").isEmpty()) continue;
            String id = str(row,"id");
            if (kind != ReminderQueue.ANNIVERSARY) {
                long at = time(row,"at");
                if (at > 0) entries.add(new ReminderQueue.Entry(kind,id,at));
            } else {
                LocalDate day = LocalDate.parse(str(row,"day"));
                String base=str(row,"original");
                if(base.isEmpty()){
                    entries.addAll(ReminderQueue.annualOccurrences(id,day,row.optBoolean("yearly"),now,zone));
                }else{
                    boolean added=false;
                    for(ReminderQueue.Entry occurrence:ReminderQueue.annualOccurrences(id,LocalDate.parse(base),true,now,zone))
                        if(!LocalDate.parse(occurrence.occurrence).isBefore(day)){entries.add(occurrence);added=true;}
                    long first=day.atTime(9,0).atZone(zone).toInstant().toEpochMilli();
                    if(!added&&first>now)entries.add(new ReminderQueue.Entry(kind,id,first,day.toString()));
                }
            }
        }
        return entries;
    }
}
