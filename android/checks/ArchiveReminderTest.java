package app.betweenus.diary;

import org.json.JSONObject;
import java.math.BigDecimal;
import java.util.List;
import static app.betweenus.diary.DiaryModel.*;

public final class ArchiveReminderTest {
    private static int checks;
    private static void check(boolean ok,String label) {
        if(!ok)throw new AssertionError(label);
        System.out.println("PASS "+(++checks)+": "+label);
    }
    private static void rejects(Runnable run,String label) {
        boolean failed=false;try{run.run();}catch(IllegalArgumentException e){failed=true;}check(failed,label);
    }
    private static JSONObject date(String title,String place,long start,long end,boolean reminder) {
        return object("id",id(),"title",title,"place",place,"when",start,"dateEnd",end,"expenseReminder",reminder);
    }
    public static void main(String[] args) throws Exception {
        final long now=1796486400000L, hour=3_600_000L;
        DiaryModel d=new DiaryModel();
        String place=d.resolve("","月光码头","苏州","",null,null);
        JSONObject old=object("id",id(),"title","旧约会","when",now-hour,"place",place);
        d.save("dates",old);
        check(DiaryModel.read(d.root.toString()).expenseReminderQueue(now).isEmpty(),"old records require no date-end migration");
        d.useVersion3();
        JSONObject first=date("晚饭",place,now-hour*2,now-hour,true);
        JSONObject next=date("电影",place,now-hour,now+hour,true);
        JSONObject stale=date("上周",place,now-hour*72,now-hour*71,true);
        JSONObject muted=date("散步",place,now-hour,now+hour,false);
        JSONObject legacy=date("已付",place,now-hour,now+hour,true);
        put(legacy,"cost","8");put(legacy,"currency","CNY");
        for(JSONObject date:new JSONObject[]{first,next,stale,muted,legacy})d.save("dates",date);
        List<JSONObject> queued=d.expenseReminderQueue(now);
        check(queued.size()==2&&first.equals(queued.get(0))&&next.equals(queued.get(1)),
            "only opted-in, unpaid, upcoming or recently ended dates are candidates");
        String ref=str(first,"id");
        String e1=id(),e2=id();
        d.save("expensesV2",object("id",e1,"title","晚饭","dateID",ref,"kind","约会","amount","128.5","currency","CNY","category","餐饮"));
        d.save("expensesV2",object("id",e2,"title","电影","dateID",ref,"kind","约会","amount","49.9","currency","CNY","category","电影"));
        check(d.totals(ref,null).get("CNY").compareTo(new BigDecimal("178.40"))==0,"distinct expenses both count with exact decimals");
        check(!d.isExpenseReminderEligible(first)&&d.expenseReminderQueue(now).size()==1,"recorded spend suppresses further notifications");
        DiaryModel invalid=d.copy();
        put(invalid.get("dates",str(next,"id")),"dateEnd",time(next,"when"));
        rejects(()->invalid.validate(false),"equal start/end is rejected");
        DiaryModel editable=d.copy();
        JSONObject edit=editable.get("dates",str(next,"id"));put(edit,"title","电影和购物");put(edit,"dateEnd",now+2*hour);
        DiaryModel reopened=DiaryModel.read(editable.root.toString());
        JSONObject actual=reopened.get("dates",str(next,"id"));
        check("电影和购物".equals(str(actual,"title"))&&time(actual,"dateEnd")==now+2*hour,"editing date title and end persists");
        check(reopened.isExpenseReminderEligible(actual),"updated ending is still eligible when no expense was recorded");
        int dates=d.list("dates").size(),spends=d.list("expensesV2").size();
        d.enterArchive(now);DiaryModel archived=DiaryModel.read(d.root.toString());
        check(archived.archived()&&archived.archivedAt()==now&&archived.root.getInt("version")==3,"archive is persisted in the v3 backup");
        check(archived.list("dates").size()==dates&&archived.list("expensesV2").size()==spends,"archive retains old dates and spending");
        check(archived.expenseReminderQueue(now).isEmpty()&&!archived.isExpenseReminderEligible(next),"archive has no expense reminders");
        rejects(()->archived.enterArchive(now+hour),"archive cannot be repeated");
        DiaryModel corrupt=archived.copy();put(corrupt.diary,"archivedAt","not timestamp");
        rejects(()->corrupt.validate(false),"malformed archive timestamp is rejected");
    }
}
