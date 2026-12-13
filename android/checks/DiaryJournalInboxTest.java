package app.betweenus.diary;
import java.io.*;
import java.util.*;
import org.json.*;

public final class DiaryJournalInboxTest {
    static final String space="11111111-1111-4111-8111-111111111111", key=String.join("",Collections.nCopies(64,"a"));
    static JSONObject row(DiaryJournalProjection.Row row,int version,int sequence)throws Exception {
        String id=DiaryJournalCipher.identity(key,row.collection,row.stable);
        return DiaryModel.object("id",id,"version",version,"seq",sequence,"cipher",DiaryJournalCipher.seal(key,space,id,version,row.cleartext()),"deleted",0);
    }
    static JSONObject page(int cursor,JSONObject...rows){return DiaryModel.object("space",space,"cursor",cursor,"more",false,"rows",new JSONArray(Arrays.asList(rows)));}
    static void reject(JSONObject item,long after,Map<String,DiaryJournalInbox.Entry> known)throws Exception {
        try{DiaryJournalInbox.read(item,space,key,after,known);throw new AssertionError("invalid page accepted");}catch(IOException expected){}
    }
    public static void main(String[] args)throws Exception {
        String uuid="a2a2a2a2-2222-4222-8222-222222222222";
        DiaryJournalProjection.Row text=new DiaryJournalProjection.Row("dates",uuid,DiaryModel.object("id",uuid,"title","夹具"));
        JSONObject first=row(text,2,3);
        Map<String,DiaryJournalInbox.Entry> prior=new HashMap<>();
        DiaryJournalInbox.Page a=DiaryJournalInbox.read(page(3,first),space,key,0,prior);
        prior.put(a.entries.get(0).id,a.entries.get(0));
        reject(page(4,first),0,Collections.emptyMap());
        reject(page(5,new JSONObject(first.toString()).put("seq",5)),3,prior);
        reject(page(3,new JSONObject(first.toString()).put("deleted",1)),0,Collections.emptyMap());
        reject(page(3,first).put("space","22222222-2222-4222-8222-222222222222"),0,Collections.emptyMap());
        byte[] jpeg=new byte[DiaryJournalProjection.CHUNK+1];jpeg[0]=(byte)255;jpeg[1]=(byte)216;
        jpeg[jpeg.length-2]=(byte)255;jpeg[jpeg.length-1]=(byte)217;
        List<DiaryJournalProjection.Row> parts=new ArrayList<>();DiaryJournalProjection.photoRows(uuid,jpeg,parts::add);
        DiaryJournalInbox.Page b=DiaryJournalInbox.read(page(5,row(parts.get(0),1,4),row(parts.get(1),1,5)),space,key,3,prior);
        ByteArrayOutputStream out=new ByteArrayOutputStream();List<DiaryJournalInbox.Entry> flipped=new ArrayList<>(b.entries);Collections.reverse(flipped);
        if(DiaryJournalInbox.writePhoto(uuid,flipped,out)!=jpeg.length||!Arrays.equals(out.toByteArray(),jpeg))throw new AssertionError();
        System.out.println("PASS: Android pull verifies ciphertext, strict scope, revision and staged photo chunks");
    }
}
