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
    static final String[] CITIES = {"other", "beijing", "shanghai", "guangzhou", "shenzhen", "hangzhou", "chengdu", "taipei", "tokyo", "seoul",
        "nanjing", "wuhan", "chongqing", "xian", "changsha", "suzhou", "xiamen", "qingdao", "tianjin", "zhengzhou", "fuzhou", "kunming"};
    static final String[] CITY_LABELS = {"其他城市", "北京", "上海", "广州", "深圳", "杭州", "成都", "台北", "东京", "首尔",
        "南京", "武汉", "重庆", "西安", "长沙", "苏州", "厦门", "青岛", "天津", "郑州", "福州", "昆明"};
    static final String[] DURATIONS = {"1 小时", "2 小时", "3 小时"};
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
            "散步时拍下一个圆、一条线和一对影子，回程选出最喜欢的一张。",
            "各自带一首适合散步的歌，走完一首就换对方领路。",
            "在一条熟悉的路上找出三个以前没留意过的招牌，猜猜哪家最早开门。",
            "挑一段平坦的小路，去程聊童年，回程聊以后想一起学的事。"
        },
        { // art
            "选一个展览，各挑一幅作品，试着猜对方为什么喜欢它。",
            "在书架前给对方挑一本书，各读一页，再分享喜欢的句子。",
            "准备一张纸，每人画一分钟就换手，给合画取个名字。",
            "各自给今天挑一张明信片，在背面写下此刻听见的声音。",
            "轮流说一句话，编一个只有六句话的小故事，再一起取标题。",
            "各画一半想象中的家，拼在一起看看哪件家具最意外。"
        },
        { // food
            "各挑一道没吃过的小菜，一起尝尝，再散步聊聊下一次想吃什么。",
            "一起试两种口味的甜点，给最喜欢的那款起个只有你们懂的名字。",
            "每人准备一种小吃和一首歌，选个允许用餐的地方来场小野餐。",
            "选一种当季水果，各想一种吃法，交换尝一口。",
            "把预算分成两份，一人选主食，一人搭配饮料，见面时揭晓菜单。",
            "各挑一样小时候爱吃的点心，说说第一次吃到它的地方。"
        },
        { // cafe
            "找适合阅读的咖啡馆，先问座位时限，带一本书交换着读。",
            "找有座位的面包店，各选一甜一咸搭配饮品。",
            "找能按壶点单的茶馆，先核实最低消费，再选一款茶慢慢聊。",
            "找能选茶底的饮品店，试两种不同茶香，先确认甜度能否调整。",
            "找有窗边座位的小店，带两张纸，边喝边给对方画一张杯垫。",
            "挑一家有无咖啡因选项的店，点两杯不同的热饮，交换今天听过的趣事。"
        },
        { // meal
            "找菜单标价清楚的面馆，选两种不同汤底，搭配一份小菜。",
            "找有小份菜的家常餐馆，先问分量，再搭配两菜一汤。",
            "找双人套餐，比较单点总价，提前核实忌口和预约要求。",
            "找能点小份主食的店，搭配两种时蔬，先核对两人的总价。",
            "各挑一种家乡味道，找能分享小盘菜的餐馆，聊聊家里的做法。",
            "想安静聊天，先问能否安排靠边的双人座，再点一道一起分享的热菜。"
        },
        { // photo
            "找有拱门或长廊的公共空间，用对称构图拍一组合照。",
            "找有树荫的步道，轮流拍一张远景和一张叶片特写。",
            "找允许拍照的玻璃外墙，用倒影拍一组双人剪影。",
            "选一面纯色墙，轮流拍同一个动作，回去把两张照片并排放。",
            "找一处有层次的台阶，分别从上方和下方取景，留出通行空间。",
            "在允许拍照的地方各拍一张手部特写，用两个小动作讲一个故事。"
        },
        { // warm
            "谢谢你把平凡的一天，过成了我想珍藏的日子。纪念日快乐。",
            "最喜欢的还是那些小事，和你一起吃饭，慢慢走回家。",
            "又到这一天了。接下来的一年，也想听你讲每天的小事。",
            "今天也想把过马路时牵住的那只手，一直牵下去。纪念日快乐。",
            "跟你在一起，连回家路上的那几分钟，我都舍不得省。",
            "又多了一段可以一起回想的日子。谢谢你，下一段也一起走吧。"
        },
        { // playful
            "最佳搭档，合作愉快！下一季也要一起出演。",
            "今天有两个愿望，和你过纪念日，还有分你一半甜点。",
            "纪念日快乐！今年也请继续负责接住我的冷笑话。",
            "本年度最满意的决定，还是把最后一口好吃的留给你。",
            "我们的双人会员今天续期，福利是不限次数的拥抱。",
            "纪念日特别节目，主角是你和我，片尾有甜品。"
        },
        { // poetic
            "四季又走了一圈，最想停留的地方，还是你身旁。",
            "那些一起等过的晚霞，悄悄照亮了今天。",
            "把今天折成一张书签，下一页，仍想和你一起写。",
            "日历翻到今天，连纸张的声音都像一句轻轻的喜欢。",
            "想把今夜的月光夹进信里，等下一个纪念日一起拆。",
            "从前我用季节记时间，后来我记得的是和你走过的路。"
        }
    };

    static final class Options {
        final int kind, topic, city, budget, slot;
        final int duration;
        final boolean weekend, late;
        final String language;
        final long when;

        Options(int kind, int topic, String language, int city, int budget, long when, ZoneId zone) {
            this(kind, topic, language, city, budget, when, zone, 120);
        }

        Options(int kind, int topic, String language, int city, int budget, long when, ZoneId zone, int duration) {
            if (duration != 60 && duration != 120 && duration != 180) throw new IllegalArgumentException();
            this.duration = duration;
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
            late = date.getHour() < 6 || date.getHour() >= 22;
            slot = date.getHour() < 12 ? 0 : date.getHour() < 18 ? 1 : 2;
            weekend = date.getDayOfWeek().getValue() >= 6;
        }

        String title() {
            return (city == 0 ? "" : LocalCopy.text(language, CITY_LABELS[city]) + " · ")
                + LocalCopy.text(language, TOPIC_LABELS[kind][topic]);
        }

        private String route() {
            switch (CITIES[city]) {
                case "shanghai": case "hangzhou": case "seoul": case "wuhan": case "xiamen": case "qingdao": case "tianjin": return "可以从滨水步道开始，再到附近街区休息。";
                case "guangzhou": case "shenzhen": return "优先找有遮荫的街道，把两个停留点安排在同一片区。";
                case "chengdu": case "taipei": case "kunming": return "把公园和附近的小街串成一条散步路线。";
                case "changsha": case "fuzhou": return "下雨时可改走有遮挡的连廊，挑一个方便会合的入口。";
                case "chongqing": return "先确认台阶和坡度，尽量把停留点选在同一高度。";
                case "nanjing": case "xian": case "suzhou": return "沿着老街找一处安静的院落，在入口确认能否参观。";
                case "tokyo": return "从同一座车站出发和返回，沿途选两个停留点。";
                default: return "选相邻的两个街区，中间留十分钟步行。";
            }
        }

        String render(int index) {
            String text = LocalCopy.text(language, IDEAS[kind * 3 + topic][index]);
            if (kind == NOTE) return text;
            String path = duration == 60 ? "只挑一个停留点，把最后十分钟留给返程。" : route();
            String timing = late ? "夜深了，选离家近的安静活动，先确认返程方式。" : TIMING[slot];
            String pause = duration == 180 ? "\n" + LocalCopy.text(language, "中间留半小时坐下来，轮流说说今天的小惊喜。") : "";
            return text + "\n" + LocalCopy.text(language, path) + "\n" + LocalCopy.text(language, timing)
                + pause + "\n" + LocalCopy.text(language, TIPS[budget]);
        }

        JSONObject fields(int round) throws Exception {
            JSONObject data = new JSONObject().put("kind", KINDS[kind]).put("topic", TOPICS[kind * 3 + topic])
                .put("language", language).put("round", String.valueOf(round % 3));
            if (kind != NOTE) {
                // The v1 vocabulary ends at Seoul. Additional cities and duration stay on this device.
                data.put("city", city < 10 ? CITIES[city] : "other").put("budget", BUDGETS[budget]).put("slot", SLOTS[slot])
                    .put("day", weekend ? "weekend" : "weekday");
            }
            return data;
        }

        /** Three distinct pairs per cycle, independent of account and network state. */
        Result offline(int round) {
            int offset = kind == NOTE ? 0 : city + budget + slot + (weekend ? 1 : 0);
            int first = (offset + 2 * Math.floorMod(round, 3)) % 6;
            return new Result(true, first, (first + 1) % 6);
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
        return parse(post("/v1/ai/generate", input.fields(round), token, 1024), 200, input);
    }

    /** One cancellable exchange with the fixed internal Worker. There is no POST replay. */
    static final class DirectCall {
        interface Open { HttpsURLConnection connect(URL url) throws Exception; }
        private final Open open;
        private HttpsURLConnection active;
        private boolean cancelled,started;
        DirectCall(){this(url->(HttpsURLConnection)url.openConnection());}
        DirectCall(Open open){this.open=open;}

        // Mark cancellation on the calling thread. Closing a socket can block on Android.
        synchronized void cancel(java.util.concurrent.Executor closer){
            cancelled=true;
            HttpsURLConnection current=active;
            if(current!=null)closer.execute(current::disconnect);
        }
        private synchronized void check() throws java.io.InterruptedIOException {
            if(cancelled||Thread.currentThread().isInterrupted())throw new java.io.InterruptedIOException();
        }
        int health(AIChat.Pilot pilot)throws Exception{
            if(pilot==null||!pilot.direct)throw new Problem(403);
            long start=System.nanoTime();
            byte[] body=exchange(pilot,null,null,false);
            if(!java.util.Arrays.equals(body,"{\"ok\":true}".getBytes(StandardCharsets.UTF_8)))throw new Problem(0);
            return (int)Math.max(1,(System.nanoTime()-start)/1_000_000);
        }
        AIChat.Answer send(AIChat.Request request)throws Exception{
            if(!request.direct())throw new Problem(403);
            String build=request.pilot.authorize(request,null);
            byte[] bytes=request.payload().toString().getBytes(StandardCharsets.UTF_8);
            return request.parse(exchange(request.pilot,bytes,build,false),200);
        }
        AIChat.Insight.Focus prioritize(AIChat.Pilot pilot,AIChat.Insight summary)throws Exception{
            if(pilot==null||!pilot.direct)throw new Problem(403);
            return summary.decode(exchange(pilot,summary.encode(),pilot.cycleHeader(),true));
        }
        private byte[] exchange(AIChat.Pilot pilot,byte[] bytes,String auth,boolean cycle)throws Exception{
            final boolean probe=bytes==null;
            final int limit=probe?128:cycle?512:24576;
            URL url=new URL(pilot.origin+(probe?"/v1/ai/health":cycle?"/v1/ai/cycle":"/v1/ai/ask"));
            synchronized(this){
                check();
                if(started)throw new IllegalStateException();
                started=true;
            }
            HttpsURLConnection c=open.connect(url);
            try {
                synchronized(this){check();active=c;}
                c.setInstanceFollowRedirects(false);
                c.setUseCaches(false);
                c.setConnectTimeout(probe?5000:10000);
                c.setReadTimeout(probe?8000:28000);
                c.setRequestMethod(probe?"GET":"POST");
                c.setRequestProperty("Accept","application/json");
                if(!probe){
                    c.setDoOutput(true);
                    c.setRequestProperty("Content-Type","application/json");
                    c.setRequestProperty("Authorization",auth);
                    c.setFixedLengthStreamingMode(bytes.length);
                    check();
                    try(OutputStream out=c.getOutputStream()){check();out.write(bytes);}
                }
                check();
                int status=c.getResponseCode();
                String type=c.getContentType();
                if(!url.toExternalForm().equals(c.getURL().toExternalForm())||
                    type==null||!"application/json".equalsIgnoreCase(type.split(";",2)[0].trim()))throw new Problem(0);
                if(status!=200)throw new Problem(probe&&status<500&&status!=429&&status!=408?0:status);
                ByteArrayOutputStream buffer=new ByteArrayOutputStream();
                try(InputStream in=c.getInputStream()){
                    byte[] block=new byte[1024];
                    for(int n;(n=in.read(block))!=-1;){
                        check();
                        if(n>limit-buffer.size())throw new Problem(0);
                        buffer.write(block,0,n);
                    }
                }
                check();
                return buffer.toByteArray();
            }finally{
                synchronized(this){active=null;}
                c.disconnect();
            }
        }
    }

    static AIChat.Answer chat(AIChat.Request request, String token) throws Exception {
        if (request.direct()) {
            return new DirectCall().send(request);
        }
        if (request.pilot!=null) {
            for(int step=0;step<2;step++) {
                String auth=request.pilot.authorize(request,token,step==1);
                try {
                    return request.parse(sendJSON(request.pilot.origin,request.pilotPath(),request.payload(),auth,4096),200);
                } catch(Problem problem) {
                    if(problem.status!=428 || !request.pilot.automatic || step!=0)throw problem;
                }
            }
            throw new Problem(403);
        }
        if (!request.channel().available()) throw new Problem(403);
        String path = request.original == null ? "/v1/ai/chat" : "/v1/ai/conversation";
        return request.parse(post(path, request.payload(), token, 4096), 200);
    }

    private static byte[] post(String path, JSONObject fields, String token, int limit) throws Exception {
        if (token == null || !token.matches("[0-9a-f]{64}")) throw new Problem(401);
        if (!ORIGIN.matches("https://(?:[a-z0-9-]+[.])+[a-z]{2,63}")) throw new Problem(503);
        return sendJSON(ORIGIN,path,fields,"Bearer " + token,limit);
    }

    private static byte[] sendJSON(String origin,String path,JSONObject fields,String authorization,int limit) throws Exception {
        HttpsURLConnection connection = (HttpsURLConnection) new URL(origin + path).openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setConnectTimeout(4000);
            connection.setReadTimeout(18000);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setRequestProperty("Authorization", authorization);
            byte[] body = fields.toString().getBytes(StandardCharsets.UTF_8);
            if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
            connection.setFixedLengthStreamingMode(body.length);
            try (OutputStream out = connection.getOutputStream()) { out.write(body); }
            int status = connection.getResponseCode();
            if (status == 428) {
                // Only the explicit, pre-inference activation challenge allows a repeat.
                if (!"/v1/ai/install/chat".equals(path) && !"/v1/ai/install/ask".equals(path)) throw new Problem(503);
                byte[] expected="{\"error\":\"invite_required\"}".getBytes(StandardCharsets.UTF_8);
                try (InputStream error=connection.getErrorStream()) {
                    if(error==null)throw new Problem(503);
                    for(byte b:expected)if(error.read()!=(b&255))throw new Problem(503);
                    if(error.read()!=-1)throw new Problem(503);
                }
            }
            if (status != 200) throw new Problem(status);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (InputStream stream = connection.getInputStream()) {
                byte[] block = new byte[512];
                for (int n; (n = stream.read(block)) != -1;) {
                    if (bytes.size() + n > limit || Thread.currentThread().isInterrupted()) throw new Problem(502);
                    bytes.write(block, 0, n);
                }
            }
            return bytes.toByteArray();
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
