package app.betweenus.diary;
import java.util.*;
import java.nio.charset.StandardCharsets;
import javax.crypto.AEADBadTagException;
import org.json.*;

public final class DiaryJournalProjectionTest {
    public static void main(String[] ignored) throws Exception {
        DiaryModel book=new DiaryModel();
        DiaryModel.put(book.profile(),"first","甲");
        DiaryModel.put(book.profile(),"theme","海盐蓝");
        DiaryModel.put(book.profile(),"locked",true);
        String place=DiaryModel.id(), photo=DiaryModel.id(), capsulePhoto=DiaryModel.id(), date=DiaryModel.id();
        book.save("places",DiaryModel.object("id",place,"name","同一地点","city","苏州"));
        book.save("dates",DiaryModel.object("id",date,"title","散步","place",place,"photos",new JSONArray(Arrays.asList(photo))));
        book.save("dates",DiaryModel.object("id",DiaryModel.id(),"title","散步","place",place));
        book.save("plans",DiaryModel.object("id",DiaryModel.id(),"title","看电影","calendarLink","device-only"));
        book.save("journals",DiaryModel.object("id",DiaryModel.id(),"unlock",2000000000000L,"title","测试胶囊","body","private capsule","photos",new JSONArray(Arrays.asList(capsulePhoto))));
        String giftPhoto=DiaryModel.id(), giftID=DiaryModel.id(), mealID=DiaryModel.id();
        JSONObject gift=DiaryModel.object("id",giftID,"kind","送礼","title","private gift amount","amount","99",
            "currency","CNY","date",1798000000000L,"category","礼物","photos",new JSONArray(Arrays.asList(giftPhoto)));
        book.save("expensesV2",gift);
        book.save("expensesV2",DiaryModel.object("id",mealID,"kind","约会","title","约会餐饮","amount","25",
            "currency","CNY","date",1798000000000L,"category","餐饮","dateID",date));
        String original=book.root.toString();
        DiaryJournalProjection.Projection result=DiaryJournalProjection.collect(book);
        check(book.root.toString().equals(original));
        check(result.rows.size()==6);
        check(!result.rows.containsKey("expensesV2:"+giftID.toLowerCase(Locale.ROOT)));
        check(result.rows.containsKey("expensesV2:"+mealID.toLowerCase(Locale.ROOT)));
        check(!result.photos.containsKey(giftPhoto.toLowerCase(Locale.ROOT)));
        check(DiaryJournalProjection.capsulePhotos(book).equals(Collections.singleton(capsulePhoto)));
        check(result.photos.size()==1&&photo.equals(result.photos.get(photo.toLowerCase(Locale.ROOT))));
        check(!result.rows.get("profile:main").value.has("theme")&&!result.rows.get("profile:main").value.has("locked"));
        check(result.rows.get("dates:"+date.toLowerCase(Locale.ROOT)).value.getString("place").equals(place.toLowerCase(Locale.ROOT)));
        List<DiaryJournalProjection.Row> fromLegacy=new ArrayList<>(result.rows.values());
        fromLegacy.add(new DiaryJournalProjection.Row("expensesV2",giftID.toLowerCase(Locale.ROOT),gift));
        DiaryModel rebuilt=DiaryJournalProjection.candidate(fromLegacy,book,
            new HashSet<>(Arrays.asList(photo,capsulePhoto)));
        check(rebuilt.list("dates").size()==2&&rebuilt.list("journals").size()==1);
        check(rebuilt.profile().optBoolean("locked"));
        check(rebuilt.list("expensesV2").size()==1&&"约会".equals(rebuilt.list("expensesV2").get(0).getString("kind")));
        check(!rebuilt.usedMedia().contains(giftPhoto));
        try{DiaryJournalProjection.candidate(result.rows.values(),book,Collections.singleton(capsulePhoto));
            throw new AssertionError("missing photo accepted");}catch(IllegalArgumentException expected){}
        check(book.root.toString().equals(original));
        List<DiaryJournalProjection.Row> parts=new ArrayList<>();
        DiaryJournalProjection.photoRows(photo,new byte[DiaryJournalProjection.CHUNK+1], parts::add);
        check(parts.size()==2&&parts.get(1).stable.endsWith(":1"));
        check(Base64.getDecoder().decode(parts.get(0).value.getString("data")).length==DiaryJournalProjection.CHUNK);
        // Interoperability fixture independently produced using Node crypto.
        String k=String.join("",Collections.nCopies(64,"0")), scope="11111111-1111-4111-8111-111111111111";
        String stable="a2a2a2a2-2222-4222-8222-222222222222", id=DiaryJournalCipher.identity(k,"dates",stable);
        check(id.equals("59baa7a4a15107a8fbb7437c54beb26c5238ca1f1d3d767a3f1a0002df3f16ce"));
        String vector="AAECAwQFBgcICQoL8-lQPWyR6pq2ET2L3zn8aDUYzemdsa2ArqeRbq8PdE2Fk56fbgYDnQqx_-uckHwwBsa6ztW_v_OUy29xP7iBlLIG2OGhciiedPnU6OG9PBgtKPzRR8SLur7IgWI";
        String plain="{\"collection\":\"dates\",\"value\":{\"id\":\""+stable+"\"}}";
        check(plain.equals(DiaryJournalCipher.open(k,scope,id,3,vector)));
        String wire=DiaryJournalCipher.seal(k,scope,id,3,plain.getBytes(StandardCharsets.UTF_8));
        check(plain.equals(DiaryJournalCipher.open(k,scope,id,3,wire)));
        try{DiaryJournalCipher.open(k,scope,id,2,wire);throw new AssertionError("wrong version decrypted");}catch(AEADBadTagException expected){}
        System.out.println("PASS: Android journal projection, private fields, media and authenticated version binding");
    }
    private static void check(boolean value){if(!value)throw new AssertionError();}
}
