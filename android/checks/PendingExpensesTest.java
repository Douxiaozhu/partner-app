package app.betweenus.diary;

import org.json.JSONObject;
import java.util.List;
import static app.betweenus.diary.DiaryModel.*;

public final class PendingExpensesTest {
    private static int n;
    private static void check(boolean pass,String label) {
        if(!pass)throw new AssertionError(label);
        System.out.println("PASS "+(++n)+": "+label);
    }
    static void rejects(Runnable fn,String label){
        try { fn.run(); } catch(IllegalArgumentException e){check(true,label);return;}
        check(false,label);
    }
    public static void main(String[] args) throws Exception {
        long now=1796486400000L;
        DiaryModel d=new DiaryModel();d.useVersion3();
        String place=d.resolve("","月光码头","苏州","",null,null);
        String ended=id(),ongoing=id(),old=id(),oldPaid=id(),bill=id();
        d.save("dates",object("id",ended,"title","结束","place",place,"when",now-3_600_000,"dateEnd",now-500,"expenseReminder",true));
        d.save("dates",object("id",ongoing,"title","进行中","place",place,"when",now-2500,"dateEnd",now+600000,"expenseReminder",true));
        d.save("dates",object("id",old,"title","以前","place",place,"when",now-7_200_000));
        d.save("dates",object("id",oldPaid,"title","记过金额","place",place,"when",now-7_200_000,"cost","60","currency","CNY"));
        List<JSONObject> pending=d.pendingDateExpenses(now);
        check(pending.size()==2 && ended.equals(str(pending.get(0),"id")) && old.equals(str(pending.get(1),"id")),"checklist shows ended unpaid dates, newest first");
        rejects(()->d.setDateNoExpense(ongoing,true,now),"cannot clear an in-progress date");
        rejects(()->d.setDateNoExpense(oldPaid,true,now),"cannot mark a legacy paid date as no-expense");
        d.setDateNoExpense(ended,true,now);
        check(d.pendingDateExpenses(now).size()==1 && !d.isExpenseReminderEligible(d.get("dates",ended)),"no-expense clears pending and suppresses alert");
        check(d.expenseReminderQueue(now).size()==1 && ongoing.equals(str(d.expenseReminderQueue(now).get(0),"id")),"the reminder queue excludes no-expense");
        DiaryModel round=DiaryModel.read(d.root.toString());
        check(round.get("dates",ended).optBoolean("noExpense") && round.pendingDateExpenses(now).size()==1,"no-expense survives backup restore");
        round.setDateNoExpense(ended,false,now);
        check(round.pendingDateExpenses(now).size()==2 && round.isExpenseReminderEligible(round.get("dates",ended)),"undo returns an unpaid date to pending");
        round.setDateNoExpense(ended,true,now);
        round.save("expensesV2",object("id",bill,"title","电影","dateID",ended,"kind","约会","amount","48","currency","CNY"));
        check(!round.get("dates",ended).optBoolean("noExpense") && round.pendingDateExpenses(now).size()==1,"adding a real expense clears no-expense without creating a pending item");
        round.remove("expensesV2",bill);
        check(round.pendingDateExpenses(now).size()==2,"removing the only expense returns the date to pending");
        round.enterArchive(now);
        check(round.pendingDateExpenses(now).isEmpty(),"archived diary exposes no pending action");
        rejects(()->round.setDateNoExpense(ended,true,now),"editing no-expense is blocked after archive");
    }
}
