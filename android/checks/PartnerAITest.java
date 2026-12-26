package app.betweenus.diary;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.ZoneOffset;
import java.time.ZoneId;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.Arrays;
import java.util.Collections;
import org.json.JSONArray;
import org.json.JSONObject;

public final class PartnerAITest {
    static void check(boolean valid) { if (!valid) throw new AssertionError(); }

    public static void main(String[] args) throws Exception {
        check(PartnerAI.ORIGIN.isEmpty());
        LocalCopy.loadIfNeeded(() -> Files.readAllBytes(Paths.get("app/src/main/res/raw/partner_copy.json")));
        JSONArray vectors = new JSONArray(Files.readString(Paths.get("../server/ai/vectors.json")));
        long when = 1893834900000L; // 2030-01-05 09:15 UTC
        PartnerAI.Options[] cases = {
            new PartnerAI.Options(0, 0, "en", 8, 0, when, ZoneOffset.UTC),
            new PartnerAI.Options(1, 2, "ja", 9, 1, when, ZoneOffset.UTC),
            new PartnerAI.Options(2, 1, "ko", 0, 0, when, ZoneOffset.UTC)
        };
        for (int i = 0; i < cases.length; i++) {
            PartnerAI.Options input = cases[i];
            JSONObject vector = vectors.getJSONObject(i);
            check(input.fields(i).similar(vector.getJSONObject("request")));
            JSONObject response = vector.getJSONObject("response");
            byte[] bytes = response.toString().getBytes(StandardCharsets.UTF_8);
            PartnerAI.Result result = PartnerAI.parse(bytes, 200, input);
            check(result.mock && result.indices.length == 2);
            for (int n=0; n<2; n++)
                check(response.getJSONArray("ideas").getString(n).equals(vector.getJSONObject("request").getString("topic") + "." + result.indices[n]));
            response.put("ideas", new JSONArray().put(vector.getJSONObject("request").getString("topic") + ".0")
                .put(vector.getJSONObject("request").getString("topic") + ".3"));
            try { PartnerAI.parse(response.toString().getBytes(StandardCharsets.UTF_8), 200, input); throw new AssertionError(); }
            catch (PartnerAI.Problem expected) { check(expected.status == 502); }
            for (byte[] bad : new byte[][]{"<html>portal</html>".getBytes(StandardCharsets.UTF_8), new byte[1025]}) {
                try { PartnerAI.parse(bad, 200, input); throw new AssertionError(); }
                catch (Exception expected) { /* invalid body must never be rendered */ }
            }
            for (int status : new int[]{302, 401, 403, 429, 500, 503, 504}) {
                try { PartnerAI.parse(bytes, status, input); throw new AssertionError(); }
                catch (PartnerAI.Problem expected) { check(expected.status == status); }
            }
            for (String invalid : new String[]{"fake venue", "walk.0", "photo.0", "playful.2", "other.9"}) {
                response.put("ideas", new JSONArray().put(invalid).put(invalid));
                try {
                    PartnerAI.parse(response.toString().getBytes(StandardCharsets.UTF_8), 200, input);
                    throw new AssertionError();
                } catch (PartnerAI.Problem expected) { check(expected.status == 502); }
            }
        }
        check(cases[2].render(2).contains("기념일"));
        ZoneId china = ZoneId.of("Asia/Shanghai");
        int[] hours = {0,5,6,11,12,17,18,21,22,23};
        int batches = 0;
        check(PartnerAI.CITIES.length == PartnerAI.CITY_LABELS.length);
        for (int k = 0; k < 3; k++) for (int p = 0; p < 3; p++) {
            PartnerAI.Options zh = new PartnerAI.Options(k, p, "zh-Hans", 0, 0, when, ZoneOffset.UTC);
            for (String lang : LocalCopy.IDS) {
                PartnerAI.Options input = new PartnerAI.Options(k, p, lang, 0, 0, when, ZoneOffset.UTC);
                HashSet<String> texts = new HashSet<>();
                for (int n = 0; n < 6; n++) {
                    check(texts.add(input.render(n)));
                    if (!"zh-Hans".equals(lang)) check(!input.render(n).equals(zh.render(n)));
                }
                for (int c=0; c<PartnerAI.CITIES.length; c++) for (int b=0; b<3; b++) for (int n=0; n<hours.length; n++) {
                    int hour = hours[n];
                    long stamp = LocalDate.of(2030,1,n%2==0 ? 5 : 7).atTime(hour,0).atZone(china).toInstant().toEpochMilli();
                    PartnerAI.Options o = new PartnerAI.Options(k,p,lang,c,b,stamp,china,60*(1+n%3));
                    check(o.late == (hour < 6 || hour >= 22));
                    check(o.slot == (hour < 12 ? 0 : hour < 18 ? 1 : 2));
                    JSONObject wire = o.fields(0);
                    check(!wire.has("duration") && !wire.has("when"));
                    if (k == PartnerAI.NOTE) check(wire.length() == 4 && !wire.has("city"));
                    else {
                        check(wire.length() == 8 && wire.getString("city").equals(c < 10 ? PartnerAI.CITIES[c] : "other"));
                        if (o.late) check(!o.render(0).contains(LocalCopy.text(lang,"从一顿简单的早餐开始，留出半小时慢慢走。")));
                    }
                    HashSet<Integer> ids = new HashSet<>();
                    for (int r=0; r<3; r++) {
                        PartnerAI.Result pair = o.offline(r);
                        check(pair.mock && pair.indices.length == 2);
                        for (int id : pair.indices) check(id>=0 && id<6 && ids.add(id));
                        batches++;
                    }
                    check(Arrays.equals(o.offline(0).indices, o.offline(3).indices));
                    check(o.offline(Integer.MIN_VALUE).mock && o.offline(Integer.MAX_VALUE).mock);
                }
            }
        }
        check(batches == 89100);
        System.out.println("PASS: " + batches + " offline pairs, 22 city options, time boundaries, no repeats within three rounds");
        try {
            new PartnerAI.Options(0, 0, "arbitrary text", 0, 0, when, ZoneOffset.UTC);
            throw new AssertionError();
        } catch (IllegalArgumentException expected) { /* finite input */ }
        PartnerAI.Recap recap = new PartnerAI.Recap(Arrays.asList(when, when + 60000, when + 86400000L * 32), ZoneOffset.UTC);
        check("2/1".equals(recap.summary((months, repeated) -> months + "/" + repeated)));
        check(recap.count == 3 && recap.days == 2 && recap.months.size() == 2);
        check(new PartnerAI.Recap(Collections.emptyList(), ZoneOffset.UTC).months.isEmpty());
        long midnight = LocalDate.of(2032,3,1).atStartOfDay(china).toInstant().toEpochMilli();
        var times = new java.util.ArrayList<>(Collections.nCopies(10000, midnight));
        times.add(midnight - 1000);
        PartnerAI.Recap large = new PartnerAI.Recap(times, china);
        check(large.count == 10001 && large.days == 2 && large.months.size() == 2);
        System.out.println("PASS: AI contract, privacy, response validation, five languages and local recap");
    }
}
