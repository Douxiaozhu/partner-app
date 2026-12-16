package app.betweenus.diary;

import org.json.JSONObject;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.Set;

import static app.betweenus.diary.DiaryModel.str;
import static app.betweenus.diary.DiaryModel.time;

/** Stable device-local homepage selection and counts derived from the journal. */
final class HomeSummary {
    enum Card {
        TOGETHER("together","在一起的天数"),
        DATES("dates","累计约会"),
        MONTH_DATES("month_dates","本月约会"),
        YEAR_DATES("year_dates","今年约会"),
        VISITED("visited","去过的地点"),
        DONE_GOALS("done_goals","完成的愿望"),
        OPEN_GOALS("open_goals","未完成的愿望"),
        OPEN_WISHES("open_wishes","想去的地点"),
        FUTURE_PLANS("future_plans","未来约会计划"),
        OPEN_TODOS("open_todos","未完成的待办"),
        JOURNALS("journals","恋爱日记"),
        DATE_SPEND("date_spend","累计约会支出"),
        GIFT_SPEND("gift_spend","累计礼物支出");

        final String id, title;
        Card(String id,String title){this.id=id;this.title=title;}
    }

    static EnumSet<Card> defaults() {
        return EnumSet.of(Card.TOGETHER,Card.DATES,Card.MONTH_DATES,Card.VISITED,Card.DONE_GOALS);
    }

    static EnumSet<Card> decode(String raw) {
        if(raw==null) return defaults();
        EnumSet<Card> selected=EnumSet.noneOf(Card.class);
        for(String id:raw.split(",")) for(Card card:Card.values()) if(card.id.equals(id)) selected.add(card);
        return selected;
    }

    static String encode(Set<Card> cards) {
        StringBuilder result=new StringBuilder();
        for(Card card:Card.values()) if(cards.contains(card)){
            if(result.length()>0) result.append(',');
            result.append(card.id);
        }
        return result.toString();
    }

    static final class Together {
        final LocalDate start;
        final long days;
        final java.time.Period elapsed;
        Together(DiaryModel model,long now,ZoneId zone){
            start=model.relationshipStart(zone);
            days=model.days(now,zone);
            elapsed=PartnerOverview.together(start,Instant.ofEpochMilli(now).atZone(zone).toLocalDate());
        }
    }

    static final class Counts {
        final int allDates, monthDates, yearDates, visited, doneGoals, openGoals, openWishes, futurePlans, openTodos, journals;

        Counts(DiaryModel model,long now,ZoneId zone) {
            YearMonth current=YearMonth.from(Instant.ofEpochMilli(now).atZone(zone));
            int all=0, month=0, year=0;
            for(JSONObject d:model.list("dates")){
                all++;
                YearMonth when=YearMonth.from(Instant.ofEpochMilli(time(d,"when")).atZone(zone));
                if(when.equals(current)) month++;
                if(when.getYear()==current.getYear()) year++;
            }
            allDates=all; monthDates=month; yearDates=year; visited=model.visited();
            int achieved=0, left=0;
            for(JSONObject g:model.list("goals")) {
                if("已完成".equals(str(g,"state"))) achieved++; else left++;
            }
            doneGoals=achieved; openGoals=left;
            openWishes=(int)model.list("wishes").stream().filter(w->!w.optBoolean("done")).count();
            futurePlans=(int)model.list("plans").stream().filter(p->time(p,"when")>=now &&
                    !"已完成".equals(str(p,"state")) && !"已取消".equals(str(p,"state"))).count();
            openTodos=(int)model.list("todosV2").stream().filter(t->!t.optBoolean("done")).count();
            journals=(int)model.list("journals").stream().filter(j->!MusicLink.isEntry(j)).count();
        }

        String value(Card card) {
            switch(card){
                case DATES:return allDates+" 次";
                case MONTH_DATES:return monthDates+" 次";
                case YEAR_DATES:return yearDates+" 次";
                case VISITED:return visited+" 个";
                case DONE_GOALS:return doneGoals+" 项";
                case OPEN_GOALS:return openGoals+" 项";
                case OPEN_WISHES:return openWishes+" 个";
                case FUTURE_PLANS:return futurePlans+" 项";
                case OPEN_TODOS:return openTodos+" 项";
                case JOURNALS:return journals+" 篇";
                default:throw new IllegalArgumentException("Not a count card: "+card);
            }
        }
    }

    private HomeSummary() {}
}
