package app.betweenus.diary;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.HashSet;
import java.util.Base64;
import java.nio.charset.StandardCharsets;

/** Projection only: never writes disk or sends network requests. */
final class DiaryJournalProjection {
    static final String[] SECTIONS={"places","dates","plans","wishes","goals","special","journals","expensesV2","todosV2"};
    static final Set<String> PROFILE=new HashSet<>(Arrays.asList("first","second","start","startLocalDate","firstPhoto","secondPhoto"));
    static final int CHUNK=128*1024, MAX_PLAIN=185000;
    private static final String UUID_RE="[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}";
    static String id(Object v) {
        if(!(v instanceof String)||!((String)v).matches(UUID_RE))throw invalid();
        return ((String)v).toLowerCase(Locale.ROOT);
    }
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("共同手帐的记录或照片不兼容；原手帐未改动。");}
    static final class Row {
        final String collection, stable;
        final JSONObject value;
        Row(String c,String s,JSONObject v){collection=c;stable=s;value=v;}
        byte[] cleartext(){
            byte[] bytes=DiaryModel.object("collection",collection,"value",value).toString().getBytes(StandardCharsets.UTF_8);
            if(bytes.length>MAX_PLAIN)throw invalid();
            return bytes;
        }
    }
    static final class Projection {
        final Map<String,Row> rows=new TreeMap<>();
        final Map<String,String> photos=new TreeMap<>(); // wire UUID -> original file UUID
        void add(Row row){if(rows.put(row.collection+":"+row.stable,row)!=null)throw invalid();row.cleartext();}
        String photo(Object value){
            String part=id(value);
            String former=photos.putIfAbsent(part,(String)value);
            if(former!=null&&!former.equals(value))throw invalid();
            return part;
        }
    }
    static boolean privateGift(String collection,JSONObject row) {
        return "expensesV2".equals(collection)&&"送礼".equals(row.optString("kind"));
    }
    static Set<String> capsulePhotos(DiaryModel local)throws JSONException{
        Set<String> names=new HashSet<>();
        for(JSONObject item:local.list("journals")){
            if(DiaryModel.time(item,"unlock")==0)continue;
            JSONArray photos=item.optJSONArray("photos");
            if(photos!=null)for(int i=0;i<photos.length();i++)names.add(photos.getString(i));
        }
        return names;
    }
    static Projection collect(DiaryModel source) throws JSONException {
        Projection out=new Projection();
        JSONObject p=new JSONObject();
        for(String f:PROFILE)if(!source.profile().isNull(f)){
            Object v=source.profile().get(f);
            if(f.endsWith("Photo")){ if(!"".equals(v))p.put(f,out.photo(v)); }
            else if(!"".equals(v))p.put(f,v);
        }
        if(p.length()!=0)out.add(new Row("profile","main",p));
        for(String section:SECTIONS)for(JSONObject current:source.list(section)){
            if("journals".equals(section)&&DiaryModel.time(current,"unlock")!=0)continue;
            // Important: exclude gift-only photos before they are added to out.photos.
            if(privateGift(section,current))continue;
            JSONObject row=new JSONObject(current.toString());
            String stable=id(row.opt("id"));row.put("id",stable);
            for(String k:new String[]{"place","dateLink","dateID"}) {
                if(row.isNull(k)||"".equals(row.opt(k)))row.remove(k);
                else row.put(k,id(row.get(k)));
            }
            if("plans".equals(section))row.remove("calendarLink");
            if("special".equals(section)){
                if(row.has("remind")&&!row.has("notify"))row.put("notify",row.getBoolean("remind"));
                row.remove("remind");
            }
            if(!row.isNull("photos")){
                JSONArray original=row.getJSONArray("photos"), normalized=new JSONArray();
                for(int i=0;i<original.length();i++)normalized.put(out.photo(original.getString(i)));
                row.put("photos",normalized);
            }
            if("dates".equals(section)&&!row.isNull("photoAdded")){
                JSONArray original=row.getJSONArray("photoAdded"), normalized=new JSONArray();
                if(original.length()%2!=0)throw invalid();
                TreeMap<String,Long> dates=new TreeMap<>();
                for(int i=0;i<original.length();i+=2){
                    if(dates.put(id(original.get(i)),original.getLong(i+1))!=null)throw invalid();
                }
                for(Map.Entry<String,Long> entry:dates.entrySet()){normalized.put(entry.getKey());normalized.put(entry.getValue());}
                row.put("photoAdded",normalized);
            }
            if("goals".equals(section)&&!row.isNull("tasks")){
                JSONArray tasks=row.getJSONArray("tasks");
                Set<String> seen=new TreeSet<>();
                for(int i=0;i<tasks.length();i++){
                    JSONObject task=tasks.getJSONObject(i);
                    String taskID=id(task.opt("id"));if(!seen.add(taskID))throw invalid();
                    task.put("id",taskID);
                }
            }
            out.add(new Row(section,stable,row));
        }
        return out;
    }
    private static String identityText(String text){
        return java.text.Normalizer.normalize(text.replaceAll("[\\s\\p{Z}]+"," ").trim(),java.text.Normalizer.Form.NFKD)
            .replaceAll("\\p{M}+","").toLowerCase(Locale.ROOT);
    }
    static List<String> placeKey(JSONObject place){
        String apple=place.optString("applePlaceID").replaceAll("^[\\s\\p{Z}]+|[\\s\\p{Z}]+$","");
        if(!apple.isEmpty())return Arrays.asList("apple",apple);
        String street=identityText(place.optString("streetAddress"));
        String detail="manual";
        double lat=place.optDouble("latitude"),lon=place.optDouble("longitude");
        if(!street.isEmpty())detail="address:"+street;
        else if(Double.isFinite(lat)&&Double.isFinite(lon)&&Math.abs(lat)<=90&&Math.abs(lon)<=180)
            detail="point:"+roundPin(lat)+","+roundPin(lon);
        return Arrays.asList(identityText(place.optString("name")),identityText(place.optString("city")),detail);
    }
    static String existingPlace(JSONObject proposed,Iterable<JSONObject> places){
        List<String> key=placeKey(proposed);
        String chosen=null;
        for(JSONObject place:places)if(key.equals(placeKey(place))){
            String id=place.optString("id");
            if(!id.isEmpty()&&(chosen==null||id.compareToIgnoreCase(chosen)<0))chosen=id;
        }
        return chosen;
    }
    private static long roundPin(double value){return (long)Math.copySign(Math.floor(Math.abs(value*100000)+0.5),value);}
    static List<Row> canonicalPlaces(Iterable<Row> source)throws JSONException{
        List<Row> values=new ArrayList<>();
        Map<List<String>,String> chosen=new HashMap<>();
        Map<String,String> aliases=new HashMap<>();
        for(Row row:source){
            values.add(row);
            if(!"places".equals(row.collection))continue;
            chosen.merge(placeKey(row.value),row.stable,(a,b)->a.compareTo(b)<=0?a:b);
        }
        for(Row row:values)if("places".equals(row.collection))
            aliases.put(row.stable,chosen.get(placeKey(row.value)));
        List<Row> merged=new ArrayList<>();
        Set<String> seen=new HashSet<>();
        for(Row row:values){
            if(!seen.add(row.collection+":"+row.stable))throw invalid();
            if("places".equals(row.collection)&&!row.stable.equals(aliases.get(row.stable)))continue;
            String place=row.value.optString("place");
            if(place.isEmpty()||!aliases.containsKey(place)||place.equals(aliases.get(place)))merged.add(row);
            else{
                JSONObject value=new JSONObject(row.value.toString());
                value.put("place",aliases.get(place));
                merged.add(new Row(row.collection,row.stable,value));
            }
        }
        return merged;
    }

    /**
     * Build a validated portable candidate. Keep original unchanged. availableMedia must contain
     * case-insensitive addresses whose JPEG bytes were previously verified/staged by the caller.
     * This is intentionally not a store commit or live sync implementation.
     */
    static DiaryModel candidate(Iterable<Row> merged, DiaryModel local, Set<String> availableMedia) throws JSONException {
        DiaryModel result=local.copy();
        DiaryModel.put(result.root,"version",3);
        for(String section:SECTIONS)DiaryModel.put(result.diary,section,new JSONArray());
        for(String key:PROFILE)result.profile().remove(key);
        DiaryModel.put(result.profile(),"first","");
        DiaryModel.put(result.profile(),"second","");
        Set<String> seen=new TreeSet<>();
        Map<String,JSONArray> arrays=new TreeMap<>();
        for(String section:SECTIONS)arrays.put(section,new JSONArray());
        for(Row row:canonicalPlaces(merged)){
            if(!seen.add(row.collection+":"+row.stable))throw invalid();
            JSONObject value=new JSONObject(row.value.toString());
            if("profile".equals(row.collection)){
                if(!"main".equals(row.stable))throw invalid();
                for(String field:PROFILE)if(!value.isNull(field))DiaryModel.put(result.profile(),field,value.get(field));
            }else{
                JSONArray list=arrays.get(row.collection);
                if(list==null||!row.stable.equals(id(value.opt("id")))||
                   ("journals".equals(row.collection)&&DiaryModel.time(value,"unlock")!=0))throw invalid();
                if(privateGift(row.collection,value))continue;
                if("plans".equals(row.collection))value.remove("calendarLink");
                list.put(value);
            }
        }
        // Capsules live on the original device. Keep their own case-sensitive photo paths.
        for(JSONObject privateRow:local.list("journals")){
            if(DiaryModel.time(privateRow,"unlock")==0)continue;
            if(!seen.add("journals:"+id(privateRow.opt("id"))))throw invalid();
            arrays.get("journals").put(new JSONObject(privateRow.toString()));
        }
        for(Map.Entry<String,JSONArray> entry:arrays.entrySet())DiaryModel.put(result.diary,entry.getKey(),entry.getValue());
        Set<String> allowed=new HashSet<>();
        for(String address:availableMedia)allowed.add(id(address));
        for(String photo:result.usedMedia()){
            if(!allowed.contains(id(photo)))throw invalid();
            DiaryModel.put(result.media,photo,photo);
        }
        result.validateReferences();
        return result;
    }

    interface PartConsumer {void accept(Row r) throws Exception;}
    static void photoRows(String rawID,byte[] source,PartConsumer consumer) throws Exception {
        if(source.length==0||source.length>DiaryModel.MAX_IMAGE)throw invalid();
        String id=id(rawID);
        int count=(source.length+CHUNK-1)/CHUNK;
        for(int index=0;index<count;index++){
            int start=index*CHUNK;
            byte[] part=Arrays.copyOfRange(source,start,Math.min(start+CHUNK,source.length));
            consumer.accept(new Row("media",id+":"+index,
                DiaryModel.object("id",id,"index",index,"count",count,"data",Base64.getEncoder().encodeToString(part))));
        }
    }
}
