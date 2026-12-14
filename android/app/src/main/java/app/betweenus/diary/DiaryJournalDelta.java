package app.betweenus.diary;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.json.*;

/** Per-record compare against the last atomically applied local/remote checkpoint. */
final class DiaryJournalDelta {
    enum Next { NOTHING, REMOTE, PUSH, DELETE, CONFLICT }
    static Next plan(int baseVersion,String baseLocal,int remoteVersion,boolean tombstone,String local,boolean sameAsRemote){
        // Null local/baseLocal denotes no visible record; a missing known revision is not a delete.
        if(baseVersion<0||remoteVersion<0||remoteVersion<baseVersion)
            return Next.CONFLICT;
        if(sameAsRemote)return Next.NOTHING;
        if(Objects.equals(local,baseLocal))return remoteVersion==baseVersion?Next.NOTHING:Next.REMOTE;
        if(tombstone||remoteVersion!=baseVersion)return Next.CONFLICT;
        if(local==null)return baseVersion==0?Next.NOTHING:Next.DELETE;
        return Next.PUSH;
    }
    enum ReceiveGate { ALLOW, PENDING_LOCAL, INCOMPLETE }
    static ReceiveGate receiveGate(JSONObject base,Map<String,String> local,Map<String,Integer> remote)throws JSONException {
        if(base==null)return ReceiveGate.INCOMPLETE;
        Set<String> keys=new HashSet<>(local.keySet());
        for(Iterator<String> it=base.keys();it.hasNext();){
            String key=it.next();keys.add(key);
            Integer version=remote.get(key);
            if(version==null||version<base.getJSONObject(key).getInt("version"))return ReceiveGate.INCOMPLETE;
        }
        for(String id:keys){
            JSONObject prior=base.optJSONObject(id);
            String value=prior==null||prior.isNull("digest")?null:prior.getString("digest");
            if(!Objects.equals(local.get(id),value))return ReceiveGate.PENDING_LOCAL;
        }
        return ReceiveGate.ALLOW;
    }
    static boolean checkpointCurrent(JSONObject checkpoint,long cursor,Iterable<DiaryJournalInbox.Entry> rows,Set<String> frozen){
        if(checkpoint==null||checkpoint.optLong("cursor",-1)!=cursor)return false;
        JSONObject records=checkpoint.optJSONObject("records");
        if(records==null)return false;
        for(DiaryJournalInbox.Entry row:rows){
            if("media".equals(row.collection)||frozen.contains(row.id)||DiaryJournalProjection.privateGift(row.collection,row.value))continue;
            JSONObject prior=records.optJSONObject(row.id);
            if(prior==null||prior.optInt("version",-1)!=row.version)return false;
        }
        return true;
    }
    static int sendOrder(DiaryJournalProjection.Row row,boolean deleted){
        int rank;
        switch(row.collection){
            case "media":rank=0;break;
            case "places":rank=1;break;
            case "dates":rank=2;break;
            default:rank=3;
        }
        return deleted?7-rank:rank;
    }
    static boolean blankProfile(JSONObject value)throws JSONException {
        for(String key:DiaryJournalProjection.PROFILE)
            if(!value.isNull(key)&&!"".equals(value.get(key)))return false;
        return true;
    }
    static DiaryJournalProjection.Row emptyProfile(){
        return new DiaryJournalProjection.Row("profile","main",DiaryModel.object("first","","second",""));
    }
    static String digest(DiaryJournalProjection.Row row)throws Exception {
        if("profile".equals(row.collection)&&blankProfile(row.value))return null;
        StringBuilder out=new StringBuilder();
        canonical(DiaryModel.object("collection",row.collection,"value",row.value),out);
        byte[] bytes=MessageDigest.getInstance("SHA-256").digest(out.toString().getBytes(StandardCharsets.UTF_8));
        StringBuilder hex=new StringBuilder(64);
        for(byte b:bytes)hex.append(Character.forDigit((b&255)>>>4,16)).append(Character.forDigit(b&15,16));
        return hex.toString();
    }
    private static void canonical(Object value,StringBuilder out)throws JSONException {
        if(value instanceof JSONObject){
            JSONObject o=(JSONObject)value;TreeSet<String> keys=new TreeSet<>();
            for(Iterator<String> k=o.keys();k.hasNext();)keys.add(k.next());
            out.append('{');boolean comma=false;
            for(String key:keys){if(comma)out.append(',');comma=true;out.append(JSONObject.quote(key)).append(':');canonical(o.get(key),out);}
            out.append('}');
        }else if(value instanceof JSONArray){
            JSONArray a=(JSONArray)value;out.append('[');
            for(int i=0;i<a.length();i++){if(i>0)out.append(',');canonical(a.get(i),out);}
            out.append(']');
        }else if(value instanceof Number)out.append(JSONObject.numberToString((Number)value));
        else if(value instanceof Boolean)out.append(value.toString());
        else if(value==null||value==JSONObject.NULL)out.append("null");
        else if(value instanceof String)out.append(JSONObject.quote((String)value));
        else throw new JSONException("Not a JSON value.");
    }
}
