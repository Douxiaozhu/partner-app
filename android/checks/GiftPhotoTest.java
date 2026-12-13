package app.betweenus.diary;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.Collections;
import javax.imageio.ImageIO;
import static app.betweenus.diary.DiaryModel.*;

public final class GiftPhotoTest {
    static int count;
    static void check(boolean pass,String what){
        if(!pass)throw new AssertionError(what);
        System.out.println("PASS "+(++count)+": "+what);
    }
    static void rejects(Runnable action,String what) {
        boolean rejected=false;try{action.run();}catch(IllegalArgumentException e){rejected=true;}
        check(rejected,what);
    }
    static void unreadable(DiaryModel d) {
        try{DiaryModel.read(d.root.toString());}catch(org.json.JSONException e){throw new IllegalArgumentException(e);}
    }
    public static void main(String[] args) throws Exception {
        DiaryModel d=new DiaryModel();
        long day=1796443200000L;
        String gift=id(), dateID=id(), expense=id();
        d.save("expensesV2",object("id",gift,"title","Gift","kind","送礼","currency","CNY","amount","18","date",day));
        check(d.root.getInt("version")==1 && DiaryModel.read(d.root.toString()).usedMedia().isEmpty(),"old Android backup without attachments remains readable");
        String place=d.resolve("","园区","苏州","",null,null);
        d.save("dates",object("id",dateID,"title","Date","when",day,"place",place));
        d.save("expensesV2",object("id",expense,"title","Dinner","kind","约会","currency","CNY","amount","105.25","dateID",dateID,"date",day));
        check(d.totals(dateID,null).get("CNY").toPlainString().equals("105.25"),"inline spending is linked and counted once");
        ByteArrayOutputStream jpg=new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2,2,BufferedImage.TYPE_INT_RGB),"jpeg",jpg);
        String image=Base64.getEncoder().encodeToString(jpg.toByteArray());
        rejects(()->d.addGiftPhotos(expense,Collections.singletonList(image)),"date expense cannot receive gift media");
        d.addGiftPhotos(gift,Collections.singletonList(image)); d.prune();
        String photo=array(d.get("expensesV2",gift),"photos").getString(0);
        check(d.root.getInt("version")==2 && d.usedMedia().contains(photo),"gift image opts into Android backup format v2");
        DiaryModel recovered=DiaryModel.read(d.root.toString());
        check(image.equals(str(recovered.media,photo)) && recovered.get("expensesV2",gift)!=null,"gift JPEG and relation survive backup and restore");
        DiaryModel missing=recovered.copy();missing.media.remove(photo);
        rejects(()->unreadable(missing),"restore rejects a missing gift JPEG");
        rejects(()->recovered.addGiftPhotos(gift,Collections.nCopies(12,image)),"oversized gift selection is rejected");
        check(recovered.media.length()==1,"rejected selection does not add orphans");
        DiaryModel removed=recovered.copy();removed.removeGiftPhoto(gift,photo);removed.prune();
        check(removed.get("expensesV2",gift)!=null && removed.media.length()==0,"removing a photo leaves the gift and prunes its bytes");
        recovered.remove("expensesV2",gift); recovered.prune();
        check(recovered.get("expensesV2",gift)==null && recovered.media.length()==0 && recovered.get("expensesV2",expense)!=null,
                "deleting gift prunes only its attachments");
        recovered.remove("dates",dateID);
        check(recovered.get("expensesV2",expense)==null,"deleting a date removes its inline spending");
    }
}
