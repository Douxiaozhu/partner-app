package app.betweenus.diary;
import java.time.*;
import org.json.JSONArray;
import static app.betweenus.diary.DiaryModel.*;
public final class PartnerOverviewTest{
    private static int checks;
    public static void main(String[] args){
        long late=Instant.parse("2026-05-01T23:50:00Z").toEpochMilli(), early=late+40*60_000;
        int[] near=PartnerOverview.remaining(early,late);
        check(near[0]==0&&near[1]==0&&near[2]==40);
        check(PartnerOverview.remaining(late+86_400_000L,late)[0]==1);
        check(PartnerOverview.remaining(late+1000,late)[2]==1);
        check(PartnerOverview.remaining(late-1000,late)[2]==0);
        check(PartnerOverview.together(LocalDate.parse("2024-01-01"),LocalDate.parse("2026-03-04")).equals(Period.of(2,2,4)));
        check(PartnerOverview.together(LocalDate.parse("2026-03-04"),LocalDate.parse("2026-03-04")).equals(Period.ofDays(1)));
        check(PartnerOverview.together(LocalDate.parse("2026-03-05"),LocalDate.parse("2026-03-04")).isZero());
        check(PartnerOverview.amount("2,75").equals("2.75"));check(PartnerOverview.amount("2.75").equals("2.75"));
        for(String invalid:new String[]{"1.000,51","1,2,3","-2","0","1e2"}){boolean failed=false;try{PartnerOverview.amount(invalid);}catch(IllegalArgumentException e){failed=true;}check(failed);}
        DiaryModel m=new DiaryModel();ZoneId utc=ZoneId.of("UTC");LocalDate date=LocalDate.parse("2025-05-01");
        m.setRelationshipStart(date,utc);check(PartnerOverview.nextSpecial(m,date,utc).date.equals(date.plusYears(1)));
        m.save("special",object("id",id(),"title","A","localDate",date.plusDays(1).toString(),"yearly",false));
        check(PartnerOverview.nextSpecial(m,date,utc).date.equals(date.plusDays(1)));
        String p1=id(),p2=id(),q=id();m.save("places",object("id",q));m.save("dates",object("id",p1,"when",early,"place",q,"photos",new JSONArray().put("one").put("one")));
        m.save("dates",object("id",p2,"when",late,"place",q,"photos",new JSONArray().put("two")));
        check(PartnerOverview.recentPhotos(m,2).toString().equals("[\"one\",\"two\"]"));
        PartnerOverview.clear(m,"dates");check(m.list("dates").isEmpty()&&!m.list("places").isEmpty());
        long sameDay=date.atTime(8,0).atZone(utc).toInstant().toEpochMilli();
        java.util.List<ReminderQueue.Entry> relation=ReminderIndex.fromDiary(m,utc,0,0).entries(ReminderQueue.ANNIVERSARY,sameDay,utc);
        check(relation.stream().filter(e->e.id.equals(PartnerOverview.RELATIONSHIP_ID)).count()==1);
        check(relation.stream().anyMatch(e->e.id.equals(PartnerOverview.RELATIONSHIP_ID)&&e.at==date.plusYears(1).atTime(9,0).atZone(utc).toInstant().toEpochMilli()));
        put(m.profile(),"relationshipReminder",false);
        check(ReminderIndex.fromDiary(m,utc,0,0).entries(ReminderQueue.ANNIVERSARY,sameDay,utc).stream().noneMatch(e->e.id.equals(PartnerOverview.RELATIONSHIP_ID)));
        PartnerOverview.clear(m,"all");check(m.list("places").isEmpty()&&m.relationshipStart(utc)==null);
        System.out.println(checks+" overview checks passed");
    }
    private static void check(boolean value){if(!value)throw new AssertionError("overview "+checks);checks++;}
}
