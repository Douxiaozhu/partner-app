package app.betweenus.diary;

import org.json.JSONObject;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static app.betweenus.diary.DiaryModel.object;
import static app.betweenus.diary.DiaryModel.put;

public final class ReminderQueueTest {
    private static final ZoneId UTC=ZoneId.of("UTC"), SHANGHAI=ZoneId.of("Asia/Shanghai");
    private static int checks;
    private static void check(boolean expected,String context) {
        if(!expected) throw new AssertionError(context);
        checks++;
    }
    public static void main(String[] args) throws Exception {
        DiaryModel d=new DiaryModel();
        long now=1_800_000_000_000L;
        long day=ReminderQueue.CATCH_UP;
        d.save("todosV2",object("id","z","title","Private text","notify",true,"due",now-100));
        d.save("todosV2",object("id","a","notify",true,"due",now-100));
        d.save("todosV2",object("id","late","notify",true,"due",now-9_000));
        d.save("todosV2",object("id","old","notify",true,"due",now-day-1));
        d.save("todosV2",object("id","edge","notify",true,"due",now-day));
        d.save("todosV2",object("id","future","notify",true,"due",now+50_000));
        d.save("todosV2",object("id","done","notify",true,"done",true,"due",now-10));
        d.save("todosV2",object("id","silent","notify",false,"due",now-10));
        d.save("dates",object("id","open","when",now-20_000,"dateEnd",now-3,"expenseReminder",true));
        d.save("dates",object("id","settled","when",now-20_000,"dateEnd",now-3,"expenseReminder",true));
        d.save("expensesV2",object("id","charge","kind","约会","dateID","settled"));
        d.save("dates",object("id","no-cost","when",now-20_000,"dateEnd",now-3,"expenseReminder",true,"noExpense",true));
        put(d.media,"private image key","private image data");
        ReminderIndex index=ReminderIndex.fromDiary(d,UTC,123,456);
        String bytes=index.root.toString();
        check(!bytes.contains("Private text") && !bytes.contains("private image") && !bytes.contains("charge"),"index contains no diary text or media");
        check(ReminderIndex.read(bytes,123,457)==null && ReminderIndex.read(bytes,124,456)==null,"stale index invalid");
        index=ReminderIndex.read(bytes,123,456);
        check(index!=null && !index.archived(),"index round trip");
        List<ReminderQueue.Entry> todo=index.entries(ReminderQueue.TODO,now,UTC);
        check(todo.size()==6,"done and silent entries excluded; future and old retained on disk");
        List<ReminderQueue.Entry> due=ReminderQueue.due(todo,now,key->false);
        check(due.size()==4 && "edge".equals(due.get(0).id) && "late".equals(due.get(1).id),"catch up earlier eligible todos and interval edge");
        check("a".equals(due.get(2).id) && "z".equals(due.get(3).id),"same-time todos have deterministic order");
        Set<String> sent=new HashSet<>();
        for(ReminderQueue.Entry item:due) sent.add(item.token());
        check(sent.size()==4 && ReminderQueue.due(todo,now,sent::contains).isEmpty(),"reschedule or duplicate broadcast doesn't re-send");
        check(ReminderQueue.next(todo,now,sent::contains)==now+50_000,"future alarm follows caught-up entries");
        check(ReminderQueue.next(todo,now,key->false)==now+1000,"catch-up reschedule never tight loops");
        put(d.get("todosV2","a"),"due",now-25);
        List<ReminderQueue.Entry> afterEdit=ReminderQueue.due(ReminderIndex.fromDiary(d,UTC,8,8).entries(ReminderQueue.TODO,now,UTC),now,sent::contains);
        check(afterEdit.size()==1 && "a".equals(afterEdit.get(0).id),"editing deadline makes a fresh delivery token");
        List<ReminderQueue.Entry> expense=index.entries(ReminderQueue.EXPENSE,now,UTC);
        check(expense.size()==1 && "open".equals(expense.get(0).id),"linked expenses and explicit none prevent expense alert");
        check(("open:"+(now-3)).equals(expense.get(0).token()),"expense token backwards-compatible");

        LocalDate original=LocalDate.of(2024,2,29), target=LocalDate.of(2027,2,28);
        check(target.equals(ReminderQueue.nextAnniversaryDate(original,true,target)),"leap birthdays clamp to Feb 28");
        check(ReminderQueue.nextAnniversaryDate(original,false,target)==null,"one-time anniversary never repeats");
        check(ReminderQueue.nextAnniversaryDate(target,true,original).equals(target),"does not schedule occurrence before original date");
        long occurrence=target.atTime(9,0).atZone(SHANGHAI).toInstant().toEpochMilli();
        List<ReminderQueue.Entry> annual=ReminderQueue.annualOccurrences("birthday",original,true,occurrence+60_000,SHANGHAI);
        check(annual.size()==2 && annual.get(0).at==occurrence && annual.get(1).at>occurrence,"annual queue retains catch-up and next year");
        check(ReminderQueue.annualOccurrences("birthday",original,false,occurrence+60_000,SHANGHAI).isEmpty(),"old one-time anniversary not caught up");
        JSONObject record=object("id","birthday","date",occurrence, "localDate","2024-02-29","notify",true,"yearly",true);
        d.save("special",record);
        List<ReminderQueue.Entry> western=ReminderIndex.fromDiary(d,SHANGHAI,123,456).entries(ReminderQueue.ANNIVERSARY,occurrence+60_000,UTC);
        check(western.get(0).token().equals(annual.get(0).token()) && western.get(0).at!=annual.get(0).at,"zone change preserves civil occurrence identity, adjusts local alarm");
        List<ReminderQueue.Entry> burst=new ArrayList<>();
        Set<String> delivered=new HashSet<>();
        for(int i=0;i<10;i++) {
            ReminderQueue.Entry entry=new ReminderQueue.Entry(ReminderQueue.TODO,"batch-"+i,now-60_000L*i);
            burst.add(entry);
            delivered.add(entry.token());
        }
        check(ReminderQueue.individualCount(0)==0 && ReminderQueue.individualCount(1)==1
            && ReminderQueue.individualCount(6)==6 && ReminderQueue.individualCount(burst.size())==6,"burst only posts six children");
        check(ReminderQueue.unhandledCount(burst,now,delivered::contains)==10,"summary includes overflow plus prior alerts");
        check(!burst.get(0).token().equals(burst.get(1).token()),"minute-separated notices use unique tags");
        check(ReminderQueue.due(burst,now,delivered::contains).isEmpty(),"summary-only deliveries also dedupe");
        burst.remove(0);
        burst.add(new ReminderQueue.Entry(ReminderQueue.TODO,"future",now+60_000));
        burst.add(new ReminderQueue.Entry(ReminderQueue.TODO,"expired",now-day-1));
        check(ReminderQueue.unhandledCount(burst,now,delivered::contains)==9,"handled, future and expired alerts not counted");
        check(!ReminderQueue.useExactAlarms(false,35,true),"default opt-out stays inexact");
        check(!ReminderQueue.useExactAlarms(true,35,false),"denied special access falls back to inexact");
        check(!ReminderQueue.useExactAlarms(true,30,true),"old Android uses inexact even when preference exists");
        check(ReminderQueue.useExactAlarms(true,31,true) && ReminderQueue.useExactAlarms(true,36,true),"supported authorized opt-in uses exact");
        d.enterArchive(now);
        ReminderIndex archived=ReminderIndex.fromDiary(d,UTC,1,2);
        check(archived.archived() && archived.entries(ReminderQueue.TODO,now,UTC).isEmpty()
            && archived.entries(ReminderQueue.EXPENSE,now,UTC).isEmpty()
            && archived.entries(ReminderQueue.ANNIVERSARY,now,UTC).isEmpty(),"archive disables all reminder types");
        System.out.println(checks+" reminder checks passed");
    }
}
