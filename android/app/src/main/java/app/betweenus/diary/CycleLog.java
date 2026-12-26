package app.betweenus.diary;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;
import org.json.JSONArray;
import org.json.JSONObject;

/** Civil dates only. This data is separate from DiaryModel, backups and AI requests. */
final class CycleLog {
    static final LocalDate EARLIEST = LocalDate.of(1900, 1, 1);

    static final class Entry {
        int flow, symptoms, test;
        Entry() {}
        Entry(int flow, int symptoms, int test) {
            this.flow = flow; this.symptoms = symptoms; this.test = test;
        }
        boolean period() { return flow >= 1 && flow <= 4; }
        boolean extra() { return flow == 5 || symptoms != 0 || test != 0; }
        boolean valid() { return flow >= 0 && flow <= 5 && symptoms >= 0 && symptoms < 1024 && test >= 0 && test <= 3; }
        Entry copy() { return new Entry(flow, symptoms, test); }
    }
    static final class Period {
        final LocalDate start;
        LocalDate last;
        int count = 1;
        Period(LocalDate day) { start = last = day; }
    }
    static final class Window {
        final LocalDate first, reference;
        final int intervals, spread, difference;
        Window(LocalDate reference,int intervals,int spread,int difference) {
            this.reference=reference;first=reference.minusDays(5);
            this.intervals=intervals;this.spread=spread;this.difference=difference;
        }
        boolean contains(LocalDate day) { return !day.isBefore(first) && !day.isAfter(reference); }
    }
    enum State { PAUSED, FEW, UNEVEN, EXPIRED, RANGE }
    static final class Estimate {
        final State state;
        final LocalDate from, to;
        final int median;
        final Window window;
        Estimate(State state) { this(state, null, null, 0, null); }
        Estimate(State state, LocalDate from, LocalDate to, int median, Window window) {
            this.window = window;
            this.state = state; this.from = from; this.to = to; this.median = median;
        }
        boolean contains(LocalDate date) { return state == State.RANGE && !date.isBefore(from) && !date.isAfter(to); }
    }

    private final TreeMap<LocalDate, Entry> entries = new TreeMap<>();
    boolean predict = true;
    int factors, stage;

    CycleLog() {}
    CycleLog(CycleLog source) {
        predict = source.predict;
        factors = source.factors;
        stage = source.stage;
        // Entries are copied on read and write. Drafts can share unmodified entries.
        entries.putAll(source.entries);
    }
    java.util.List<LocalDate> days() { return new java.util.ArrayList<>(entries.descendingKeySet()); }
    Entry entry(LocalDate date) {
        Entry e = entries.get(date);
        return e == null ? new Entry() : e.copy();
    }
    void set(LocalDate date, Entry entry, LocalDate today) {
        if (date.isAfter(today) || date.isBefore(EARLIEST) || !entry.valid()) return;
        if (entry.period() || entry.extra()) entries.put(date, entry.copy());
        else entries.remove(date);
    }
    void toggle(LocalDate date, LocalDate today) {
        Entry item = entry(date);
        item.flow = item.period() ? 0 : 1;
        set(date, item, today);
    }
    ArrayList<Period> history(LocalDate today) {
        ArrayList<Period> result = new ArrayList<>();
        for (Map.Entry<LocalDate,Entry> record : entries.entrySet()) {
            LocalDate day = record.getKey();
            if (day.isAfter(today) || !record.getValue().period()) continue;
            Period prior = result.isEmpty() ? null : result.get(result.size() - 1);
            if (prior != null && ChronoUnit.DAYS.between(prior.last, day) <= 2) {
                prior.count++; prior.last = day;
            } else result.add(new Period(day));
        }
        return result;
    }
    Estimate estimate(ArrayList<Period> periods, LocalDate today) {
        if (!predict || factors != 0 || stage != 0) return new Estimate(State.PAUSED);
        if (periods.size() < 3) return new Estimate(State.FEW);
        int n = Math.min(6, periods.size() - 1);
        int[] gaps = new int[n];
        for (int i = 0; i < n; i++) {
            int last = periods.size() - 1 - i;
            gaps[i] = (int)ChronoUnit.DAYS.between(periods.get(last-1).start, periods.get(last).start);
        }
        int recent = gaps[0];
        Arrays.sort(gaps);
        int low = gaps[0], high = gaps[n-1];
        // Display guardrails, not diagnostic thresholds.
        if (low < 15 || high > 60 || high-low > 10) return new Estimate(State.UNEVEN);
        int median = (gaps[n/2] + gaps[(n-1)/2] + 1) / 2;
        Period latest = periods.get(periods.size()-1);
        for (Entry e : entries.subMap(latest.start,true,today,true).values())
            if (e.test == 2) return new Estimate(State.PAUSED);
        LocalDate from = latest.start.plusDays(Math.min(low, median - 2));
        LocalDate to = latest.start.plusDays(Math.max(high, median + 2));
        if (!latest.last.isBefore(from)) return new Estimate(State.UNEVEN);
        if (to.isBefore(today)) return new Estimate(State.EXPIRED);
        Window window=null;
        if (n>=3 && low>=21 && high<=35 && high-low<=7) {
            // Calendar reference only, never confirmation of ovulation.
            Window candidate=new Window(latest.start.plusDays(median-13),n,high-low,recent-median);
            if (latest.last.isBefore(candidate.first) && candidate.reference.isBefore(from)) window=candidate;
        }
        return new Estimate(State.RANGE, from, to, median, window);
    }

    private boolean valid() { return factors >= 0 && factors < 8 && stage >= 0 && stage <= 2; }
    String encode() throws Exception {
        if (!valid()) throw new IllegalStateException();
        if (entries.isEmpty() && predict && factors == 0 && stage == 0) return null;
        JSONArray days = new JSONArray();
        for (Map.Entry<LocalDate, Entry> pair : entries.entrySet()) {
            Entry e = pair.getValue();
            days.put(new JSONArray().put(pair.getKey().toEpochDay()).put(e.flow).put(e.symptoms).put(e.test));
        }
        return new JSONObject().put("v",1).put("predict",predict).put("factors",factors)
            .put("stage",stage).put("days",days).toString();
    }
    static CycleLog decode(String value) throws Exception {
        CycleLog log = new CycleLog();
        if (value == null) return log;
        JSONObject obj = new JSONObject(value);
        if (!Integer.valueOf(1).equals(obj.get("v"))) throw new IllegalArgumentException();
        log.predict = (Boolean)obj.get("predict");
        log.factors = (Integer)obj.get("factors");
        log.stage = (Integer)obj.get("stage");
        if (!log.valid()) throw new IllegalArgumentException();
        JSONArray days = obj.getJSONArray("days");
        for (int i=0; i<days.length(); i++) {
            JSONArray row = days.getJSONArray(i);
            LocalDate date = LocalDate.ofEpochDay((Integer)row.get(0));
            Entry e = new Entry((Integer)row.get(1),(Integer)row.get(2),(Integer)row.get(3));
            if (row.length() != 4 || !e.valid() || !(e.extra() || e.period()) || date.isBefore(EARLIEST)
                    || date.toEpochDay() > 100000 || log.entries.put(date,e) != null) throw new IllegalArgumentException();
        }
        return log;
    }
}
