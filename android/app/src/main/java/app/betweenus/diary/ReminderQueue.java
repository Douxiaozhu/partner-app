package app.betweenus.diary;

import org.json.JSONObject;

import java.time.Instant;
import java.time.LocalDate;
import java.time.MonthDay;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;

/** Calendar and queue rules kept free of Android framework calls so they can be regression tested. */
final class ReminderQueue {
    static final long CATCH_UP = 24L * 60 * 60 * 1000;
    static final int TODO = 0, EXPENSE = 1, ANNIVERSARY = 2;
    static final int MAX_INDIVIDUAL = 6;

    private ReminderQueue() {}

    static final class Entry {
        final int kind;
        final String id;
        final long at;
        final String occurrence;
        Entry(int kind, String id, long at) {
            this(kind, id, at, Long.toString(at));
        }
        Entry(int kind, String id, long at, String occurrence) {
            this.kind = kind;
            this.id = id;
            this.at = at;
            this.occurrence = occurrence;
        }
        // Only logical ID and due instant (or civil day for anniversaries) participate.
        String token() { return id + ":" + occurrence; }
    }

    static LocalDate anniversaryDay(JSONObject item, ZoneId zone) {
        String civil = DiaryModel.str(item, "localDate");
        if (!civil.isEmpty()) {
            try {
                LocalDate date = LocalDate.parse(civil);
                if (date.getYear() >= 1 && date.getYear() <= 9999) return date;
            } catch (java.time.DateTimeException ignored) { }
        }
        long value = DiaryModel.time(item, "date");
        if (value == 0) return null;
        LocalDate date = Instant.ofEpochMilli(value).atZone(zone).toLocalDate();
        return date.getYear() >= 1 && date.getYear() <= 9999 ? date : null;
    }

    static LocalDate nextAnniversaryDate(LocalDate original, boolean yearly, LocalDate today) {
        if (original == null) return null;
        if (original.isAfter(today)) return original;
        if (!yearly) return original.isBefore(today) ? null : original;
        // MonthDay.atYear clamps a Feb 29 event to Feb 28 in non-leap years.
        MonthDay monthDay = MonthDay.from(original);
        LocalDate current = monthDay.atYear(today.getYear());
        return current.isBefore(today) ? monthDay.atYear(today.getYear()+1) : current;
    }

    static List<Entry> annualOccurrences(String id, LocalDate original, boolean yearly, long now, ZoneId zone) {
        List<Entry> events = new ArrayList<>(2);
        if (original == null) return events;
        LocalDate earliest = Instant.ofEpochMilli(now - CATCH_UP).atZone(zone).toLocalDate();
        LocalDate upcoming = nextAnniversaryDate(original, yearly, earliest);
        for (int i = 0; upcoming != null && i < 3; i++) {
            long at = upcoming.atTime(9, 0).atZone(zone).toInstant().toEpochMilli();
            if (at >= now - CATCH_UP)
                events.add(new Entry(ANNIVERSARY, id, at, upcoming.toString()));
            if (!yearly || at > now) break;
            upcoming = nextAnniversaryDate(original, true, upcoming.plusDays(1));
        }
        return events;
    }

    static void sort(List<Entry> entries) {
        entries.sort(Comparator.comparingLong((Entry e) -> e.at).thenComparing(e -> e.id));
    }

    static List<Entry> due(List<Entry> queue, long now, Predicate<String> sent) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : queue)
            if (e.at <= now && e.at >= now - CATCH_UP && !sent.test(e.token())) out.add(e);
        sort(out);
        return out;
    }

    static boolean useExactAlarms(boolean enabled, int sdk, boolean permitted) {
        return enabled && sdk >= 31 && permitted;
    }

    static int individualCount(int dueCount) { return Math.min(dueCount, MAX_INDIVIDUAL); }

    static int unhandledCount(List<Entry> queue, long now, Predicate<String> sent) {
        int count = 0;
        for (Entry e : queue)
            if (e.at <= now && e.at >= now - CATCH_UP && sent.test(e.token())) count++;
        return count;
    }

    static long next(List<Entry> queue, long now, Predicate<String> sent) {
        long next = Long.MAX_VALUE;
        for (Entry e : queue)
            if (e.at >= now - CATCH_UP && !sent.test(e.token()))
                next = Math.min(next, Math.max(now+1000, e.at));
        return next;
    }
}
