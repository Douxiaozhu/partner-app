package app.betweenus.diary;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.json.JSONObject;

/** Checks the graph as it would look after a bounded set of confirmed or prospective operations. */
final class DiaryJournalRelations {
    private static String key(String section,String stable){return section+":"+stable;}
    private static boolean refers(String target,String[] fields,JSONObject row){
        if(row==null)return false;
        for(String field:fields)if(target.equals(row.optString(field)))return true;
        return false;
    }
    static boolean wouldOrphan(DiaryJournalInbox.Entry parent,Iterable<DiaryJournalInbox.Entry> cloud,
         Set<String> removed,Map<String,DiaryJournalProjection.Row> frozen,Iterable<DiaryJournalProjection.Row> updates){
        String[] fields;
        if("places".equals(parent.collection))fields=new String[]{"place"};
        else if("dates".equals(parent.collection))fields=new String[]{"dateLink","dateID"};
        else return false;
        Set<String> changed=new HashSet<>();
        for(DiaryJournalProjection.Row row:updates){
            changed.add(key(row.collection,row.stable));
            // Check the new values, including completely new records not yet in the pull.
            if(refers(parent.stable,fields,row.value))return true;
        }
        for(DiaryJournalInbox.Entry row:cloud){
            if(row.deleted||row.id.equals(parent.id)||removed.contains(row.id)||
                changed.contains(key(row.collection,row.stable)))continue;
            if(refers(parent.stable,fields,row.value))return true;
        }
        for(DiaryJournalProjection.Row row:frozen.values())
            if(row!=null&&refers(parent.stable,fields,row.value))return true;
        return false;
    }
}
