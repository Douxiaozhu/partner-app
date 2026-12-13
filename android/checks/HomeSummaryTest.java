package app.betweenus.diary;

import java.time.Instant;
import java.time.ZoneId;
import java.util.EnumSet;

import static app.betweenus.diary.DiaryModel.id;
import static app.betweenus.diary.DiaryModel.object;
import static app.betweenus.diary.HomeSummary.Card;

public final class HomeSummaryTest {
    private static int count;

    private static void check(boolean ok,String label) {
        if(!ok) throw new AssertionError(label);
        System.out.println("PASS "+(++count)+": "+label);
    }

    public static void main(String[] args) {
        check(HomeSummary.decode(null).equals(HomeSummary.defaults()) &&
                HomeSummary.defaults().equals(EnumSet.of(Card.TOGETHER,Card.DATES,Card.MONTH_DATES,Card.VISITED,Card.DONE_GOALS)),
                "fresh install defaults keep original summary");
        check(HomeSummary.decode("").isEmpty() && "".equals(HomeSummary.encode(EnumSet.noneOf(Card.class))),
                "an intentionally empty summary persists rather than reverting");
        EnumSet<Card> picked=EnumSet.of(Card.DATES,Card.OPEN_TODOS,Card.GIFT_SPEND);
        check(HomeSummary.decode(HomeSummary.encode(picked)).equals(picked),"stable IDs round-trip multi-selection");
        check(HomeSummary.decode("gift_spend,unknown,dates,dates,open_todos").equals(picked),
                "unknown and duplicate IDs do not change saved selection");

        DiaryModel model=new DiaryModel();
        long old=Instant.parse("2025-12-31T15:59:00Z").toEpochMilli();
        long prior=Instant.parse("2026-11-30T15:59:00Z").toEpochMilli();
        long here=Instant.parse("2026-11-30T16:01:00Z").toEpochMilli();
        long now=Instant.parse("2026-11-30T16:02:00Z").toEpochMilli();
        long later=now+3600000;
        String park=model.resolve("","公园","苏州","",null,null);
        model.save("dates",object("id",id(),"when",old,"place",park));
        model.save("dates",object("id",id(),"when",prior,"place",park));
        model.save("dates",object("id",id(),"when",here,"place",park));
        model.save("goals",object("id",id(),"state","已完成"));
        model.save("goals",object("id",id(),"state","进行中"));
        model.save("goals",object("id",id(),"state","未完成"));
        model.save("wishes",object("id",id(),"done",true));
        model.save("wishes",object("id",id(),"done",false));
        model.save("todosV2",object("id",id(),"done",true));
        model.save("todosV2",object("id",id(),"done",false));
        model.save("plans",object("id",id(),"when",later,"state","已完成"));
        model.save("plans",object("id",id(),"when",later,"state","已取消"));
        model.save("plans",object("id",id(),"when",later,"state","待安排"));
        model.save("plans",object("id",id(),"when",prior,"state","待安排"));
        model.save("journals",object("id",id(),"when",now));

        HomeSummary.Counts stats=new HomeSummary.Counts(model,now,ZoneId.of("Asia/Shanghai"));
        check(stats.allDates==3 && stats.monthDates==1 && stats.yearDates==2,"date counts respect local month and year boundaries");
        check(stats.visited==1 && stats.journals==1,"visits deduplicate place and diary shows recorded count");
        check(stats.doneGoals==1 && stats.openGoals==2 && stats.openWishes==1 && stats.openTodos==1,
                "open counts ignore completed wishes and to-dos");
        check(stats.futurePlans==1,"only active and not-past plans count");
        check(model.list("dates").size()==3 && new HomeSummary.Counts(model.copy(),now,ZoneId.of("Asia/Shanghai")).allDates==3,
                "summary calculations do not mutate source data");
    }
}
