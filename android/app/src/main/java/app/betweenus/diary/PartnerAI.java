package app.betweenus.diary;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.TreeMap;

import javax.net.ssl.HttpsURLConnection;
import org.json.JSONArray;
import org.json.JSONObject;

/** No prompt, diary object or account fields in the generation contract. */
final class PartnerAI {
    // Set at build time only after reviewing the dedicated Partner Worker host.
    static final String ORIGIN = "";
    static final int DATE = 0, PLACE = 1, NOTE = 2;
    static final String[] KINDS = {"date", "place", "note"};
    static final String[] TITLES = {"约会助手", "吃饭与打卡", "纪念日文案"};
    static final String[] PREFERENCES = {"活动偏好", "打卡类别", "文案风格"};
    static final String[] CITIES = {"other", "beijing", "shanghai", "guangzhou", "shenzhen", "hangzhou", "chengdu", "taipei", "tokyo", "seoul"};
    static final String[] CITY_LABELS = {"其他城市", "北京", "上海", "广州", "深圳", "杭州", "成都", "台北", "东京", "首尔"};
    static final String[] BUDGETS = {"low", "mid", "high"};
    static final String[] BUDGET_LABELS = {"尽量省钱", "适中消费", "多留些预算"};
    private static final String[] SLOTS = {"morning", "afternoon", "evening"};
    static final String[][] TOPIC_LABELS = {
        {"散步探索", "艺术与阅读", "一起尝鲜"},
        {"咖啡与茶", "两人正餐", "拍照散步"},
        {"温柔真挚", "轻松俏皮", "诗意浪漫"}
    };
    private static final String[] TOPICS = {"walk", "art", "food", "cafe", "meal", "photo", "warm", "playful", "poetic"};
    private static final String[] TIPS = {
        "先看免费选项，把花费留给交通和小吃。",
        "一半预算留给餐饮，另一半用于活动和交通。",
        "挑一项特别体验，先问清两人的总价。"
    };
    private static final String[] TIMING = {
        "从一顿简单的早餐开始，留出半小时慢慢走。",
        "中途休息一刻钟，交换今天最喜欢的发现。",
        "选照明好的路线，提前安排返程。"
    };
    private static final String[][] IDEAS = {
        { // walk
            "各选一种颜色，沿途找三处同色的小细节，最后互相指给对方看。",
            "散步半小时，坐下来用五分钟画出对方眼里的风景，再交换画作。",
            "散步时拍下一个圆、一条线和一对影子，回程选出最喜欢的一张。"
        },
        { // art
            "选一个展览，各挑一幅作品，试着猜对方为什么喜欢它。",
            "在书架前给对方挑一本书，各读一页，再分享喜欢的句子。",
            "准备一张纸，每人画一分钟就换手，给合画取个名字。"
        },
        { // food
            "各挑一道没吃过的小菜，一起尝尝，再散步聊聊下一次想吃什么。",
            "一起试两种口味的甜点，给最喜欢的那款起个只有你们懂的名字。",
            "每人准备一种小吃和一首歌，选个允许用餐的地方来场小野餐。"
        },
        { // cafe
            "找适合阅读的咖啡馆，先问座位时限，带一本书交换着读。",
            "找有座位的面包店，各选一甜一咸搭配饮品。",
            "找能按壶点单的茶馆，先核实最低消费，再选一款茶慢慢聊。"
        },
        { // meal
            "找菜单标价清楚的面馆，选两种不同汤底，搭配一份小菜。",
            "找有小份菜的家常餐馆，先问分量，再搭配两菜一汤。",
            "找双人套餐，比较单点总价，提前核实忌口和预约要求。"
        },
        { // photo
            "找有拱门或长廊的公共空间，用对称构图拍一组合照。",
            "找有树荫的步道，轮流拍一张远景和一张叶片特写。",
            "找允许拍照的玻璃外墙，用倒影拍一组双人剪影。"
        },
        { // warm
            "谢谢你把平凡的一天，过成了我想珍藏的日子。纪念日快乐。",
            "最喜欢的还是那些小事，和你一起吃饭，慢慢走回家。",
            "又到这一天了。接下来的一年，也想听你讲每天的小事。"
        },
        { // playful
            "最佳搭档，合作愉快！下一季也要一起出演。",
            "今天有两个愿望，和你过纪念日，还有分你一半甜点。",
            "纪念日快乐！今年也请继续负责接住我的冷笑话。"
        },
        { // poetic
            "四季又走了一圈，最想停留的地方，还是你身旁。",
            "那些一起等过的晚霞，悄悄照亮了今天。",
            "把今天折成一张书签，下一页，仍想和你一起写。"
        }
    };

    static final class Options {
        final int kind, topic, city, budget, slot;
        final boolean weekend;
        final String language;
        final long when;

        Options(int kind, int topic, String language, int city, int budget, long when, ZoneId zone) {
            if (kind < DATE || kind > NOTE || topic < 0 || topic >= 3 || !LocalCopy.supported(language)
                    || city < 0 || city >= CITIES.length || budget < 0 || budget >= BUDGETS.length)
                throw new IllegalArgumentException();
            this.kind = kind;
            this.topic = topic;
            this.city = city;
            this.budget = budget;
            this.language = language;
            this.when = when;
            ZonedDateTime date = Instant.ofEpochMilli(when).atZone(zone);
            slot = date.getHour() < 12 ? 0 : date.getHour() < 18 ? 1 : 2;
            weekend = date.getDayOfWeek().getValue() >= 6;
        }

        String title() {
            return (city == 0 ? "" : LocalCopy.text(language, CITY_LABELS[city]) + " · ")
                + LocalCopy.text(language, TOPIC_LABELS[kind][topic]);
        }

        private String route() {
            switch (CITIES[city]) {
                case "shanghai": case "hangzhou": case "seoul": return "可以从滨水步道开始，再到附近街区休息。";
                case "guangzhou": case "shenzhen": return "优先找有遮荫的街道，把两个停留点安排在同一片区。";
                case "chengdu": case "taipei": return "把公园和附近的小街串成一条散步路线。";
                case "tokyo": return "从同一座车站出发和返回，沿途选两个停留点。";
                default: return "选相邻的两个街区，中间留十分钟步行。";
            }
        }

        String render(int index) {
            String text = LocalCopy.text(language, IDEAS[kind * 3 + topic][index]);
            if (kind == NOTE) return text;
            return text + "\n" + LocalCopy.text(language, route()) + "\n" + LocalCopy.text(language, TIMING[slot]) + "\n" + LocalCopy.text(language, TIPS[budget]);
        }

        JSONObject fields(int round) throws Exception {
            JSONObject data = new JSONObject().put("kind", KINDS[kind]).put("topic", TOPICS[kind * 3 + topic])
                .put("language", language).put("round", String.valueOf(round % 3));
            if (kind != NOTE) {
                data.put("city", CITIES[city]).put("budget", BUDGETS[budget]).put("slot", SLOTS[slot])
                    .put("day", weekend ? "weekend" : "weekday");
            }
            return data;
        }

        Result mock(int round) {
            int offset = kind == NOTE ? 0 : city + budget + slot + (weekend ? 1 : 0);
            int first = (round + offset) % 3;
            return new Result(true, first, (first + 1) % 3);
        }
    }

    static final class Result {
        final boolean mock;
        final int[] indices;
        Result(boolean mock, int first, int second) {
            this.mock = mock;
            indices = new int[]{first, second};
        }
    }

    static final class Problem extends Exception {
        final int status;
        Problem(int status) { this.status = status; }
    }

    static Result parse(byte[] bytes, int status, Options input) throws Exception {
        if (status != 200 || bytes.length > 1024) throw new Problem(status);
        JSONObject data = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        JSONArray ideas = data.getJSONArray("ideas");
        if (!Integer.valueOf(1).equals(data.get("version")) || !KINDS[input.kind].equals(data.get("kind"))
                || !input.language.equals(data.get("language")) || ideas.length() != 2
                || !("mock".equals(data.get("source")) || "gemini".equals(data.get("source")))) throw new Problem(502);
        String topic = TOPICS[input.kind * 3 + input.topic];
        int[] indices = {-1, -1};
        for (int i = 0; i < 2; i++) {
            for (int n = 0; n < 3; n++) if ((topic + "." + n).equals(ideas.get(i))) indices[i] = n;
            if (indices[i] < 0) throw new Problem(502);
        }
        if (indices[0] == indices[1]) throw new Problem(502);
        return new Result("mock".equals(data.get("source")), indices[0], indices[1]);
    }

    static Result online(Options input, int round, String token) throws Exception {
        if (token == null || !token.matches("[0-9a-f]{64}")) throw new Problem(401);
        if (!ORIGIN.matches("https://(?:[a-z0-9-]+[.])+[a-z]{2,63}")) throw new Problem(503);
        HttpsURLConnection connection = (HttpsURLConnection) new URL(ORIGIN + "/v1/ai/generate").openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setConnectTimeout(4000);
            connection.setReadTimeout(18000);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setRequestProperty("Authorization", "Bearer " + token);
            byte[] body = input.fields(round).toString().getBytes(StandardCharsets.UTF_8);
            connection.setFixedLengthStreamingMode(body.length);
            try (OutputStream out = connection.getOutputStream()) { out.write(body); }
            int status = connection.getResponseCode();
            if (status != 200) throw new Problem(status);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (InputStream stream = connection.getInputStream()) {
                byte[] block = new byte[512];
                for (int n; (n = stream.read(block)) != -1;) {
                    if (bytes.size() + n > 1024 || Thread.currentThread().isInterrupted()) throw new Problem(502);
                    bytes.write(block, 0, n);
                }
            }
            return parse(bytes.toByteArray(), status, input);
        } finally { connection.disconnect(); }
    }

    /** Timestamps only. Never serializable as a generation request. */
    static final class Recap {
        final int count, days;
        final TreeMap<YearMonth, Integer> months = new TreeMap<>();
        interface Narrator { String summarize(int months, int repeated); }
        String summary(Narrator narrator) {
            int repeated = 0;
            for (int dates : months.values()) if (dates >= 2) repeated++;
            return narrator.summarize(months.size(), repeated);
        }

        Recap(List<Long> times, ZoneId zone) {
            count = times.size();
            HashSet<LocalDate> dates = new HashSet<>();
            for (long time : times) {
                LocalDate day = Instant.ofEpochMilli(time).atZone(zone).toLocalDate();
                dates.add(day);
                YearMonth month = YearMonth.from(day);
                months.put(month, months.getOrDefault(month, 0) + 1);
            }
            days = dates.size();
        }
    }
}
