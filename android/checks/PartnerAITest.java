package app.betweenus.diary;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.ZoneOffset;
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
            check(result.mock && Arrays.equals(result.indices, input.mock(i).indices));
            for (int status : new int[]{401, 429, 503}) {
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
        for (int k = 0; k < 3; k++) for (int p = 0; p < 3; p++) {
            PartnerAI.Options zh = new PartnerAI.Options(k, p, "zh-Hans", 0, 0, when, ZoneOffset.UTC);
            for (String lang : LocalCopy.IDS) {
                PartnerAI.Options input = new PartnerAI.Options(k, p, lang, 0, 0, when, ZoneOffset.UTC);
                for (int n = 0; n < 3; n++) {
                    check(!input.render(n).equals(input.render((n + 1) % 3)));
                    if (!"zh-Hans".equals(lang)) check(!input.render(n).equals(zh.render(n)));
                }
            }
        }
        try {
            new PartnerAI.Options(0, 0, "arbitrary text", 0, 0, when, ZoneOffset.UTC);
            throw new AssertionError();
        } catch (IllegalArgumentException expected) { /* finite input */ }
        PartnerAI.Recap recap = new PartnerAI.Recap(Arrays.asList(when, when + 60000, when + 86400000L * 32), ZoneOffset.UTC);
        check("2/1".equals(recap.summary((months, repeated) -> months + "/" + repeated)));
        check(recap.count == 3 && recap.days == 2 && recap.months.size() == 2);
        check(new PartnerAI.Recap(Collections.emptyList(), ZoneOffset.UTC).months.isEmpty());
        System.out.println("PASS: AI contract, privacy, response validation, five languages and local recap");
    }
}
