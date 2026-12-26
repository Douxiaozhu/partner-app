package app.betweenus.diary;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;

public final class CycleLogTest {
    static void check(boolean ok) { if (!ok) throw new AssertionError(); }

    private static CycleLog.Estimate projected(LocalDate start, int length, int... gaps) {
        CycleLog data = new CycleLog();
        LocalDate today = start.plusDays(length-1);
        for (int i=0; i<length; i++) data.toggle(start.plusDays(i),today);
        for (int gap : gaps) {
            start = start.minusDays(gap);
            data.toggle(start,today);
        }
        return data.estimate(data.history(today),today);
    }

    public static void main(String[] args) throws Exception {
        LocalDate now = LocalDate.of(2024,2,29);
        Instant minute = Instant.ofEpochSecond(1709164800L-60);
        check(minute.atZone(ZoneId.of("Asia/Shanghai")).toLocalDate().equals(now));
        check(minute.atZone(ZoneId.of("America/Los_Angeles")).toLocalDate().equals(now.minusDays(1)));
        CycleLog data = new CycleLog();
        check(data.estimate(data.history(now), now).state == CycleLog.State.FEW);
        data.toggle(now.plusDays(1),now);
        check(data.encode()==null);
        data.set(now.minusDays(45),new CycleLog.Entry(5,513,1),now);
        check(data.history(now).isEmpty() && data.entry(now.minusDays(45)).extra());
        data.set(now,new CycleLog.Entry(3,513,1),now);
        data.toggle(now,now);
        check(data.entry(now).flow==0 && data.entry(now).symptoms==513 && data.entry(now).test==1);
        for (int offset : new int[]{-57,-56,-54,-29,0}) data.toggle(now.plusDays(offset),now);
        ArrayList<CycleLog.Period> history = data.history(now);
        check(history.size()==3 && history.get(0).count==3);
        CycleLog.Estimate estimate = data.estimate(history,now);
        check(estimate.from.equals(now.plusDays(27)) && estimate.to.equals(now.plusDays(31)) && estimate.median==29);
        check(estimate.contains(now.plusDays(27)) && !estimate.contains(now.plusDays(32)));
        check(data.estimate(history,now.plusDays(32)).state == CycleLog.State.EXPIRED);
        check(!data.entry(now.plusDays(27)).period());
        for(int i=1;i<8;i++) {
            CycleLog copy=new CycleLog(data);
            copy.factors=i;
            check(copy.estimate(history,now).state==CycleLog.State.PAUSED);
        }
        for(int i=1;i<=2;i++) {
            CycleLog copy=new CycleLog(data);
            copy.stage=i;
            check(copy.estimate(history,now).state==CycleLog.State.PAUSED);
        }
        CycleLog draft=new CycleLog(data);
        draft.predict=false;
        check(draft.estimate(history,now).state==CycleLog.State.PAUSED);
        draft.predict=true;
        draft.toggle(now.minusDays(12),now);
        check(draft.estimate(draft.history(now),now).state==CycleLog.State.UNEVEN);
        check(data.history(now).size()==3 && draft.history(now).size()==4);
        check(projected(now,1,28).state==CycleLog.State.FEW);
        check(projected(now,1,14,14).state==CycleLog.State.UNEVEN);
        check(projected(now,1,61,61).state==CycleLog.State.UNEVEN);
        check(projected(now,1,24,35).state==CycleLog.State.UNEVEN);
        CycleLog sample=new CycleLog();
        for(int gap:new int[]{0,30,58,85})sample.toggle(now.minusDays(gap),now);
        ArrayList<CycleLog.Period> dates=sample.history(now);
        CycleLog.Window w=sample.estimate(dates,now).window;
        check(w.first.equals(now.plusDays(10)) && w.reference.equals(now.plusDays(15)) && w.spread==3 && w.difference==2);
        check(w.contains(w.first) && w.contains(w.reference) && !w.contains(w.reference.plusDays(1)));
        check(projected(now,1,28,29).window==null && projected(now,1,22,30,30).window==null);
        check(sample.estimate(dates,now.plusDays(31)).window==null);
        sample.factors=1;check(sample.estimate(dates,now).window==null);sample.factors=0;
        sample.set(now.plusDays(2),new CycleLog.Entry(0,0,2),now.plusDays(2));
        check(sample.estimate(dates,now.plusDays(2)).state==CycleLog.State.PAUSED);
        check(projected(now,1,15,15).from.equals(now.plusDays(13)));
        check(projected(now,1,60,60).to.equals(now.plusDays(62)));
        check(projected(now,27,27,28).state==CycleLog.State.UNEVEN);
        check(projected(now,1,28,28,28,28,28,28,75).median==28);
        check(!data.entry(now.minusDays(55)).period());
        // Same 1,000 different histories and expected bounds as the Swift checks.
        for (int i=0; i<1000; i++) {
            int middle = 21+i%33;
            int a = i/33%6, b = i/198%6;
            CycleLog.Estimate window = projected(now,1,middle+a,middle-b,middle,middle,middle-1,middle+1);
            check(window.median==middle && window.from.equals(now.plusDays(middle-Math.max(2,b)))
                && window.to.equals(now.plusDays(middle+Math.max(2,a))));
        }
        String raw = data.encode();
        CycleLog saved = CycleLog.decode(raw);
        check(saved.entry(now).period() && saved.entry(now).symptoms==513 && saved.entry(now).test==1);
        check(saved.history(now).size()==3);
        check(AccountLocalCleanup.key("cycle-v1:case_one","case_one"));
        check(!AccountLocalCleanup.key("cycle-v1:case_one2","case_one"));
        check(!AccountLocalCleanup.key("cycle-v1:device-only","case_one"));
        for (String bad : new String[]{"{}",raw.replace("\"v\":1","\"v\":2"),raw.replace("513","1024"),
                raw.replace("\"stage\":0","\"stage\":5")}) {
            try { CycleLog.decode(bad);throw new AssertionError(); } catch (Exception expected) { /* fail closed */ }
        }
        System.out.println("PASS: cycle log, civil dates, 1000 forecasts, pause, editing, encoding and owner isolation");
    }
}
