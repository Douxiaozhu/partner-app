package app.betweenus.diary;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/** Ephemeral messages. Public questions and the disabled personal-text route use separate types. */
final class AIChat {
    static final boolean GUIDED_ENABLED = false;
    static final boolean ORIGINAL_ENABLED = false;

    /** Local, literal history search, newest matching exchange first. */
    static final class History {
        final Pattern pattern;
        History(String query) {
            String term=query.trim();
            pattern=term.isEmpty()?null:Pattern.compile(term,Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE|Pattern.LITERAL);
        }
        static final class Hit {
            final int index;
            final String snippet;
            Hit(int index,String snippet){this.index=index;this.snippet=snippet;}
        }
        Hit find(JSONArray turns){
            if(pattern==null || (turns.length()>0 && pattern.matcher(turns.optJSONObject(0).optString("customTitle")).find()))
                return new Hit(-1,null);
            for(int i=turns.length()-1;i>=0;i--){
                JSONObject item=turns.optJSONObject(i);
                String preview=snippet(item.optString("question"));
                if(preview==null)preview=snippet(item.optString("reply"));
                if(preview!=null)return new Hit(i,preview);
            }
            return null;
        }
        private String snippet(String text){
            java.util.regex.Matcher match=pattern.matcher(text);
            if(!match.find())return null;
            int start=text.offsetByCodePoints(match.start(),-Math.min(14,text.codePointCount(0,match.start())));
            int end=text.offsetByCodePoints(match.end(),Math.min(44,text.codePointCount(match.end(),text.length())));
            return (start>0?"…":"")+text.substring(start,end).replace('\n',' ')+(end<text.length()?"…":"");
        }
        static boolean shouldSwitch(boolean open,float dx,float dy,float width){
            float distance=open?-dx:dx;
            return distance>=Math.min(92,Math.max(52,width*0.17f))&&distance>1.6f*Math.abs(dy);
        }
    }

    enum Channel {
        LOCAL("本机回复"), GUIDED("话题模式"), ORIGINAL("原文模式");
        final String title;
        Channel(String title) { this.title = title; }
        boolean available() {
            return this == LOCAL || (!PartnerAI.ORIGIN.isEmpty() &&
                (this == GUIDED ? GUIDED_ENABLED : ORIGINAL_ENABLED));
        }
    }
    static final String[] TONES = {"warm","playful","practical"};
    static final String[] TONE_LABELS = {"温柔真诚","轻松俏皮","具体实用"};

    /** Private build markers are independent of the legacy session and installation protocols. */
    static final class Pilot {
        static final String QA_SUBDOMAIN="douxiaozhudehao";
        final String origin, reviewID;
        private final String device, ticket, build;
        final boolean automatic, direct;
        static Pilot bundled(java.io.InputStream input) {
            try(java.io.DataInputStream stream=new java.io.DataInputStream(input)) {
                byte[] bytes=new byte[72];
                stream.readFully(bytes);
                String value=new String(bytes,StandardCharsets.US_ASCII);
                if(stream.read()!=-1 || !value.matches("chat-v1:[0-9a-f]{64}"))return null;
                return new Pilot(value.substring(8));
            } catch(java.io.IOException ignored) {return null;}
        }
        private Pilot(String build) {
            origin="https://partner-ai-deepseek-qa."+QA_SUBDOMAIN+".workers.dev";
            this.build=build;
            device=ticket=null;
            reviewID="";
            automatic=direct=true;
        }
        static Pilot installed(String token,String device,String invitation) throws Exception {
            if(device==null || invitation==null || !device.matches("[0-9a-f]{64}") ||
                    !invitation.matches("[0-9a-f]{64}") || device.equals(invitation) ||
                    device.equals(token) || invitation.equals(token))throw new IllegalArgumentException();
            return new Pilot(QA_SUBDOMAIN,token,device,invitation);
        }
        String path() {
            return automatic?"/v1/ai/install/chat":"/v1/ai/chat";
        }
        enum Country { US, JP }
        String approvalLine(Country country,java.time.LocalDate day) {
            return "adult-pro-unbilled:"+country.name()+":"+day+":"+reviewID;
        }
        Pilot(String slug,String token) throws Exception {
            this(slug,token,null,null);
        }
        private Pilot(String slug,String token,String device,String ticket) throws Exception {
            direct=false;build=null;
            automatic=device!=null;
            if(automatic && !QA_SUBDOMAIN.equals(slug))throw new IllegalArgumentException();
            this.device=device;
            this.ticket=ticket;
            if (slug==null || !slug.matches("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?"))
                throw new IllegalArgumentException();
            origin="https://partner-ai-free-qa."+slug+".workers.dev";
            reviewID=fingerprint(header(token));
        }
        private static String hex(byte[] bytes) {
            StringBuilder out=new StringBuilder();
            for(byte b:bytes)out.append(String.format(Locale.ROOT,"%02x",b&255));
            return out.toString();
        }
        private String header(String token) throws Exception {
            if(token==null || !token.matches("[0-9a-f]{64}"))throw new PartnerAI.Problem(401);
            javax.crypto.Mac mac=javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new javax.crypto.spec.SecretKeySpec(token.getBytes(StandardCharsets.UTF_8),"HmacSHA256"));
            return "PartnerQA "+hex(mac.doFinal(("partner-free-qa-v1:"+origin).getBytes(StandardCharsets.UTF_8)));
        }
        private static String fingerprint(String value) throws Exception {
            return hex(java.security.MessageDigest.getInstance("SHA-256").digest(
                ("partner-ai-v1:"+value).getBytes(StandardCharsets.UTF_8))).substring(0,32);
        }
        String cycleHeader() throws PartnerAI.Problem {
            if(!direct) throw new PartnerAI.Problem(403);
            return "PartnerBuild "+build;
        }
        String authorize(Request request,String token) throws Exception {
            return authorize(request,token,false);
        }
        String authorize(Request request,String token,boolean claim) throws Exception {
            if(request.original!=null || request.pilot!=this || (claim && !automatic))throw new PartnerAI.Problem(403);
            if(direct) {
                if(claim || request.question==null)throw new PartnerAI.Problem(403);
                return "PartnerBuild "+build;
            }
            String auth=header(token);
            if(!reviewID.equals(fingerprint(auth)))throw new PartnerAI.Problem(401);
            return automatic ? "PartnerDevice android."+device+(claim?"."+ticket:"") : auth;
        }
    }

    static final class Topic {
        final String id, question, matches, extra;
        final String[] replies;
        Topic(String id,String question,String matches,String[] replies,String extra) {
            this.id=id; this.question=question; this.matches=matches; this.replies=replies; this.extra=extra;
        }
    }
    static final Topic[] TOPICS = {
        new Topic("apology", "吵架后怎么道歉？",
            "道歉 对不起 對不起 吵架 和好 冷战 冷戰 矛盾 sorry apology apologize argument fight make_up 仲直り 喧嘩 謝り 사과 화해 다퉜 싸웠",
            new String[]{"刚才我说话太急了，对不起。你愿意的话，我想重新听你说一遍。", "刚才没听完就打断了你，对不起。我会先听你说完，再说我的想法。", "我想为刚才的事认真道歉。我们可以约个都方便的时间，把接下来能改变的一件事说清楚吗？"},
            "把第一句换成真实发生的事，给对方时间回应，不催着对方原谅。"),
        new Topic("cheer", "怎样安慰对方？",
            "安慰 难过 難過 心情 不开心 不開心 低落 鼓励 鼓勵 累了 哄哄 怎么哄 sad comfort cheer tired upset support 落ち込 慰め 励ま 힘들 위로 속상",
            new String[]{"我在这里，想说什么都可以慢慢说。你希望我先听一听，还是一起想办法？", "今天有什么小事我可以替你做吗？比如收拾一下桌子，让你先歇一会儿。", "现在不想说话也没关系。要不要一起安静地坐一会儿？"},
            "问完就停一下，让对方自己选择需要什么。"),
        new Topic("note", "写一句纪念日祝福",
            "纪念 紀念 文案 情话 情話 情书 情書 祝福 表白 告白 生日 anniversary love_note greeting romantic_message 記念日 メッセージ 기념일 편지 축하",
            new String[]{"和你一起，普通的一天也值得纪念。谢谢你把那么多平凡的时刻变成了我喜欢的日子。", "纪念日快乐，我最喜欢的搭档！下一年的最后一口甜点也留给你。", "明年的今天，我还想牵着你的手散步。希望路长一点，我们可以多聊一会儿。"},
            "想让它更像你写的，可以在开头加上你们惯用的昵称，结尾写一个共同的小约定。"),
        new Topic("far", "异地怎么一起过周末？",
            "异地 異地 远距离 遠距 想念 想他 想她 想你 long_distance long-distance apart miss_you 遠距離 離れて 장거리 멀리 보고싶",
            new String[]{"约好同一分钟各拍一张照片。交换时只说一句你希望对方也看到的细节。", "在两座城市同时散步。结束后说说一路上听到的三种声音。", "一起定下次见面的第一件小事。比如见面后，先买一份想吃很久的点心分着吃。"},
            "先确认彼此方便的时间。如果时差太大，就各自留一条语音。"),
        new Topic("budget", "不花钱怎么约会？",
            "省钱 省錢 省点 省點 不花钱 不花錢 免费 免費 便宜 低预算 低預算 free cheap budget affordable 節約 お金をかけ 無料 저렴 공짜 무료 아끼",
            new String[]{"玩一次免费的拍照接龙。你拍一个圆形，让对方从画面里找线索接着拍。", "重走一段熟悉的路。到转角时，各说一件上次经过这里还没发生的好事。", "用一张纸轮流写故事。每人写一句，最后一起读出来。"},
            "只用手头已有的东西，结束时互相颁一个有趣的小奖。"),
        new Topic("home", "下雨天在家做什么？",
            "下雨 雨天 在家 居家 室内 室內 不想出门 不想出門 宅家 rainy rain indoors at_home stay_in おうち 家で 雨の日 집에서 실내 비가",
            new String[]{"把客厅变成野餐地。铺条毯子，一人准备一种小食，再找一张风景照当窗景。", "闭上眼睛画对方的脸。睁眼后交换画作，再给彼此的作品起名字。", "今晚开一家两人电影院。一个人选短片，另一个人画两张手写电影票。"},
            "约好这段时间把手机调成静音，最后一起拍张纪念照。"),
        new Topic("meal", "今晚吃什么？",
            "吃饭 吃飯 吃啥 吃什么 吃什麼 晚餐 早餐 午餐 美食 做饭 做飯 甜品 food eat cook dinner meal breakfast dessert ご飯 料理 食べ 저녁 식사 요리 먹을",
            new String[]{"把早餐搬到晚餐时间吧。一个人烤面包，另一个人准备水果和喜欢的饮品。", "一起做两碗拌饭。每人选两种配菜，把调味汁放在旁边自己搭配。", "饭后做两杯水果酸奶。用不同的摆盘，猜猜哪杯是专门为你做的。"},
            "先看看家里有什么，再各选一种喜欢的食材，避开彼此不能吃的东西。"),
        new Topic("talk", "找个聊天话题",
            "话题 話題 聊天 聊点 聊點 开场 開場 尴尬 尷尬 沟通 溝通 topic conversation chat talk icebreaker 話題 会話 대화 이야기 주제",
            new String[]{"今天有没有一件小事让你偷偷笑了？我想听听那些没来得及发消息告诉我的瞬间。", "小时候最喜欢玩什么？有机会的话，我想跟你一起再玩一次。", "如果明天突然放一天假，你最想怎么过？我们各说一个答案，看看能不能拼成一天。"},
            "你可以先讲自己的答案，再问对方最喜欢其中哪一部分。"),
        new Topic("date", "周末怎么约会？",
            "约会 约个会 約會 周末 週末 浪漫 出去 见面 見面 约哪里 去哪 玩什么 玩什麼 date weekend romantic デート 週末 데이트 주말",
            new String[]{"挑一种颜色，一起散步找它。各拍三张，看看谁发现的细节最意外。", "去书店互相挑一本书。先别看书名，读一句话让对方猜。", "画一张想象中的旅行地图。轮流加一站，再给这趟旅行起个名字。"},
            "先留出半小时，结束后各自选出今天最想记住的一刻。"),
    };
    static final String[] FOLLOWUPS = {"换一个","展开说说","简短一点"};
    static final String[] STARTERS = {"date","talk","note","home","budget","meal","far","apology","cheer"};

    static String starter(String language,String id) {
        for (Topic t : TOPICS) if (t.id.equals(id)) return LocalCopy.text(language,t.question);
        throw new IllegalArgumentException();
    }

    static final class Selection {
        final Topic topic;
        final int variant;
        final String mode;
        Selection(Topic topic,int variant,String mode) {
            this.topic=topic; this.variant=variant; this.mode=mode;
        }
        JSONObject fields(String language) throws Exception {
            return new JSONObject().put("language",language).put("topic",topic.id)
                .put("variant",String.valueOf(variant)).put("mode",mode);
        }
        String reply(String language) {
            String normal = LocalCopy.text(language,topic.replies[variant]);
            if ("detail".equals(mode)) return normal+"\n\n"+LocalCopy.text(language,topic.extra);
            if ("brief".equals(mode)) {
                for(int i=0;i<normal.length();i++)
                    if ("。.!?！？".indexOf(normal.charAt(i))>=0) return normal.substring(0,i+1);
            }
            return normal;
        }
    }

    private static boolean match(String lower,String words,String terms) {
        for (String term : terms.split(" ")) {
            if (term.charAt(0)<128 ? words.contains(" "+term.replace('_',' ')+" ") : lower.contains(term)) return true;
        }
        return false;
    }
    static Selection select(String language,String text,Selection prior) {
        String lower=text.toLowerCase(Locale.ROOT);
        String words=" "+lower.replaceAll("[^\\p{L}\\p{N}-]+"," ")+" ";
        boolean next=text.equals(LocalCopy.text(language,FOLLOWUPS[0])) || match(lower,words,
            "换一个 换个 再来 还有吗 換一個 換個 再來 還有嗎 another more_ideas next different 別の案 ほかの 다른 또");
        boolean detail=text.equals(LocalCopy.text(language,FOLLOWUPS[1])) || match(lower,words,
            "展开 詳細 展開 详细 具体 具體 多说 多說 detail details elaborate more_detail 詳しく 자세히 구체");
        boolean brief=text.equals(LocalCopy.text(language,FOLLOWUPS[2])) || match(lower,words,
            "简短 简洁 短点 短一 簡短 簡潔 短點 short shorter brief 短く 短め 짧게 간단");
        Topic found=null;
        for (Topic t:TOPICS) if (text.equals(LocalCopy.text(language,t.question))) { found=t; break; }
        if (found==null) for (Topic t:TOPICS) if (match(lower,words,t.matches)) { found=t; break; }
        boolean direct=found!=null;
        if (!direct) {
            if (prior==null || !(next || detail || brief)) return null;
            found=prior.topic;
        }
        boolean same=prior!=null && prior.topic==found;
        int variant=same?prior.variant:0;
        if (same && (next || (direct && !detail && !brief))) variant=(variant+1)%3;
        return new Selection(found,variant,detail?"detail":brief?"brief":next && same?prior.mode:"normal");
    }
    static String fallback(String language,String input) {
        String simple=input.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}]","");
        if (simple.matches("你好|您好|嗨|哈喽|哈囉|hi|hello|hey|こんにちは|안녕|안녕하세요"))
            return LocalCopy.text(language,"你好！想一起想个约会点子，还是写几句想说的话？");
        if (simple.matches("谢谢|謝謝|谢谢你|謝謝你|thanks|thankyou|ありがとう|고마워|감사합니다"))
            return LocalCopy.text(language,"不客气。还想换个说法，随时告诉我。");
        return LocalCopy.text(language,"请选择一个话题。我可以帮你想约会、写祝福或找个聊天的开场。");
    }
    static final class Pair {
        final String question,answer;
        Pair(String question,String answer) { this.question=question; this.answer=answer; }
    }
    private static final Pattern BLOCK = Pattern.compile(
        "(?i)[\\x00-\\x08\\x0b-\\x1f\\x7f-\\x9f\\u202a-\\u202e\\u2066-\\u2069]|\\bBearer\\s+\\S+|\\b[a-f0-9]{64}\\b|AIza[0-9a-z_-]{20,}|-----BEGIN [A-Z ]*PRIVATE KEY-----|(?:api[_ -]?key|password|密码|密碼|パスワード|비밀번호|token)\\s*[:=：]\\s*\\S+");
    private static final Pattern ACTIVE = Pattern.compile("(?i)[<>@]|(?:https?|tel|mailto|data|javascript):|www\\.|(?:\\d[\\s.-]*){7}");
    private static boolean safe(String text,int max) {
        return text!=null && text.length()<=max && !text.trim().isEmpty() && !BLOCK.matcher(text).find();
    }
    static final class Original {
        final String message;
        final List<Pair> history;
        Original(String message,List<Pair> pairs) {
            this.message=message;
            this.history=new ArrayList<>(pairs.subList(Math.max(0,pairs.size()-3),pairs.size()));
        }
        String preview(String language) {
            StringBuilder b=new StringBuilder();
            for(Pair p:history) b.append(LocalCopy.text(language,"问")).append(" · ").append(p.question)
                .append("\n").append(LocalCopy.text(language,"答")).append(" · ").append(p.answer).append("\n\n");
            return b.append(message).toString();
        }
        boolean valid() {
            if (!safe(message,1200) || history.size()>3) return false;
            for(Pair pair:history) if (!safe(pair.question,1200) || !safe(pair.answer,600)) return false;
            return true;
        }
        JSONObject fields(String language) throws Exception {
            if (!valid()) throw new PartnerAI.Problem(400);
            JSONArray turns=new JSONArray();
            for(Pair pair:history) turns.put(new JSONObject().put("question",pair.question).put("answer",pair.answer));
            return new JSONObject().put("language",language).put("message",message).put("history",turns);
        }
    }

    /** Only explicitly typed public questions. Never import a record or a reply. */
    static final class Question {
        static final String[] STARTERS={"为什么天空是蓝色的？","写一首关于星空的短诗","如何开始学摄影？"};
        private static final Pattern MARKERS=Pattern.compile(
            "[\\x00-\\x1f\\x7f-\\x9f\\u200b-\\u200f\\u2028-\\u202e\\u2060-\\u206f\\ufeff@]|" +
            "(?:https?|ftp|mailto|tel|data|javascript):|www\\.|(?:[0-9][ ()+.\\-]*){7}|(?:[0-9]{1,3}\\.){3}[0-9]{1,3}|[0-9]+\\.[0-9]{4,} *[, ] *-?[0-9]+\\.|" +
            "[a-z0-9_-]{32}|(?:api[ _-]?key|password|access[ _-]?token|secret[ _-]?key|private[ _-]?key|bearer +|passcode|otp\\b|token *[:=]|sk-[a-z0-9-]{8}|confidential|synthetic[ _-]?(?:private|diary))|" +
            "\\b(?:my (?:name|address|location|phone|email|number|partner|boyfriend|girlfriend|husband|wife|patient|diagnosis|period|symptoms?|account|birthday|bank|card)|i (?:live|reside|work) (?:at|in)|i am called|private (?:chat|message)|chat (?:history|log)|diary|journal entry|ssn|social security|credit card|diagnos(?:e|is)|prescription|dosage|medical advice)\\b|" +
            "私聊|聊天记录|聊天記錄|聊天紀錄|聊天原文|手帐|手帳|手账|日记|日記|隐私|隱私|保密|密码|密碼|口令|验证码|驗證碼|金鑰|密钥|密鑰|身份证|身分證|身份證|银行卡|銀行卡|账号|賬號|帳號|手机号|手機號|电话|電話|微信|邮箱|郵箱|電郵|住址|家庭地址|定位坐标|我(?:叫|姓|家住|住在|的名字|的地址|的爱人|的愛人|的男友|的女友|男朋友|女朋友)|经期|經期|月经|月經|病历|病歷|诊断|診斷|用药|用藥|吃什么药|吃什麼藥|" +
            "チャット履歴|個人情報|私の(?:名前|住所|症状)|パスワード|暗証番号|メールアドレス|診断|処方|生理周期|일기|대화 (?:내용|기록)|개인정보|비밀번호|전화번호|계좌번호|이메일|내 주소|제 이름|내 이름|진단|생리 주기|처방",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        static boolean allowed(String value,boolean direct) {
            if(!direct)return allowed(value);
            if(!safe(value,1200) || !value.trim().equals(value))return false;
            String normalized=java.text.Normalizer.normalize(value,java.text.Normalizer.Form.NFKC);
            for(String separator:new String[]{" ",""}) {
                String line=normalized.replaceAll("[\\t\\n]+",separator);
                if(!safe(line,1200) || MARKERS.matcher(line).find())return false;
            }
            return true;
        }
        static boolean allowed(String value) {
            if(!safe(value,600) || !value.trim().equals(value))return false;
            String normalized=java.text.Normalizer.normalize(value,java.text.Normalizer.Form.NFKC);
            return safe(normalized,600) && normalized.trim().equals(normalized) && !MARKERS.matcher(normalized).find();
        }
        final String text;
        final List<String> context;
        final String image;
        Question(String text,List<String> context) {this(text,context,false);}
        Question(String text,List<String> context,boolean direct) {this(text,context,direct,null);}
        Question(String text,List<String> context,boolean direct,byte[] jpeg) {
            if(jpeg!=null && (!direct || jpeg.length<4 || jpeg.length>393216 ||
                    (jpeg[0]&255)!=255 || (jpeg[1]&255)!=216 ||
                    (jpeg[jpeg.length-2]&255)!=255 || (jpeg[jpeg.length-1]&255)!=217))throw new IllegalArgumentException();
            image=jpeg==null?null:java.util.Base64.getEncoder().encodeToString(jpeg);
            if(!allowed(text,direct) || context==null || context.size()>2)throw new IllegalArgumentException();
            for(String prior:context)if(!allowed(prior,direct))throw new IllegalArgumentException();
            this.text=text;
            this.context=java.util.Collections.unmodifiableList(new ArrayList<>(context));
        }
    }

    static final class Request {
        final Question question;
        final String language;
        final Selection choice;
        final Original original;
        final Pilot pilot;
        final String tone;
        Request(String language,Selection choice,Original original) {
            this(language,choice,original,null,null);
        }
        Request(String language,Selection choice,Original original,Pilot pilot,String tone) {
            this(language,choice,original,pilot,tone,null);
        }
        static Request ask(String language,String text,List<String> context,Pilot pilot,String tone) {
            return new Request(language,null,null,pilot,tone,new Question(text,context,pilot!=null && pilot.direct));
        }
        static Request withImage(String language,String text,List<String> context,Pilot pilot,String tone,byte[] jpeg) {
            if(pilot==null || !pilot.direct || jpeg==null)throw new IllegalArgumentException();
            return new Request(language,null,null,pilot,tone,new Question(text,context,true,jpeg));
        }
        private Request(String language,Selection choice,Original original,Pilot pilot,String tone,Question question) {
            if(question!=null && (pilot==null || !pilot.automatic))throw new IllegalArgumentException();
            if(pilot!=null && pilot.direct && question==null)throw new IllegalArgumentException();
            this.question=question;
            if (pilot!=null && (original!=null || !java.util.Arrays.asList(TONES).contains(tone)))
                throw new IllegalArgumentException();
            this.pilot=pilot; this.tone=tone;
            int sources=(choice==null?0:1)+(original==null?0:1)+(question==null?0:1);
            if (sources!=1 || !LocalCopy.supported(language))throw new IllegalArgumentException();
            this.language=language; this.choice=choice; this.original=original;
        }
        boolean direct(){return pilot!=null && pilot.direct;}
        String pilotPath() {
            if(direct())return "/v1/ai/ask";
            return question==null?pilot.path():"/v1/ai/install/ask";
        }
        Channel channel() { return original!=null ? Channel.ORIGINAL : Channel.GUIDED; }
        JSONObject payload() throws Exception {
            if(question!=null)return new JSONObject().put("language",language).put("tone",tone)
                .put("question",question.text).put("context",new JSONArray(question.context))
                .put("image",question.image);
            if(pilot!=null)return choice.fields(language).put("tone",tone);
            return original!=null ? original.fields(language) : choice.fields(language);
        }
        Answer parse(byte[] bytes,int status) throws Exception {
            if (status!=200) throw new PartnerAI.Problem(status);
            PartnerAI.Problem bad=new PartnerAI.Problem(502);
            if (bytes.length>(direct()?24576:4096)) throw bad;
            JSONObject data=new JSONObject(new String(bytes,StandardCharsets.UTF_8));
            if (!Integer.valueOf(1).equals(data.get("version")) || !language.equals(data.get("language"))) throw bad;
            if (question!=null) {
                if (data.length()!=6 || !"answer".equals(data.get("kind")) || !tone.equals(data.get("tone")))throw bad;
            } else if (choice!=null) {
                if (pilot!=null && (!tone.equals(data.get("tone")) || !"gemini".equals(data.get("source")))) throw bad;
                if (data.length()!=(pilot==null?8:9) || !"chat".equals(data.get("kind")) ||
                    !choice.topic.id.equals(data.get("topic")) || !choice.mode.equals(data.get("mode")) ||
                    !String.valueOf(choice.variant).equals(data.get("variant"))) throw bad;
                if ("mock".equals(data.get("source")) && data.has("text") && data.isNull("text"))
                    return new Answer(choice.reply(language),false);
            } else if (data.length()!=5 || !"conversation".equals(data.get("kind"))) throw bad;
            boolean mock=direct() && "mock".equals(data.get("source"));
            if ((!mock && !(direct()?"deepseek":"gemini").equals(data.get("source"))) || !(data.get("text") instanceof String)) throw bad;
            String text=data.getString("text");
            if(direct()) {
                if(!safe(text,4096) || Pattern.compile("(?i)@|(?:https?|tel|mailto|data|javascript):|www\\.").matcher(text).find())throw bad;
            } else if (!safe(text,600) || ACTIVE.matcher(text).find()) throw bad;
            return new Answer(text,!mock);
        }
    }
    static final class Insight {
        final String language,history,variation,trend;
        Insight(boolean extended,boolean wide,int difference,String language) {
            if(!java.util.Arrays.asList("zh-Hans","zh-Hant","en","ja","ko").contains(language))throw new IllegalArgumentException();
            this.language=language;
            history=extended?"extended":"short";
            variation=wide?"wide":"narrow";
            trend=difference < -1?"shorter":difference > 1?"longer":"similar";
        }
        byte[] encode()throws Exception{
            return new JSONObject().put("language",language).put("history",history)
                    .put("variation",variation).put("trend",trend).toString().getBytes(StandardCharsets.UTF_8);
        }
        enum Focus { HISTORY,VARIATION,TREND }
        Focus decode(byte[] bytes)throws Exception{
            if(bytes.length>512)throw new PartnerAI.Problem(502);
            JSONObject obj=new JSONObject(new String(bytes,StandardCharsets.UTF_8));
            if(obj.length()!=5||!Integer.valueOf(1).equals(obj.get("version"))||!"deepseek".equals(obj.get("source"))||
                !"cycle".equals(obj.get("kind"))||!language.equals(obj.get("language")))throw new PartnerAI.Problem(502);
            switch(obj.getString("focus")){
                case "history":return Focus.HISTORY;
                case "variation":return Focus.VARIATION;
                case "trend":return Focus.TREND;
                default:throw new PartnerAI.Problem(502);
            }
        }
    }
    static final class Answer {
        final String text;
        final boolean live;
        Answer(String text,boolean live) {this.text=text; this.live=live;}
    }
    enum LinkIssue {
        OFFLINE("当前没有可用网络。",true),
        DNS("无法解析 AI 服务器域名。",true),
        UNREACHABLE("无法连接 AI 服务器。",true),
        INTERRUPTED("网络连接中断，未收到完整回复。",true),
        TLS("无法验证 AI 服务器的安全连接。",false),
        TIMEOUT("手机等待 AI 服务器响应超时。",true),
        UNEXPECTED("未收到 AI 服务器的有效响应。",true),
        FORBIDDEN("AI 服务器拒绝了请求，请检查内测版本和服务资格。",false),
        INVALID("请缩短问题或检查图片和隐私信息。",false),
        UNAVAILABLE("AI 服务器暂时不可用。",true),
        LIMITED("已达到使用上限，请稍后再试。",false),
        SERVER_TIMEOUT("AI 服务器处理请求超时。",true),
        NO_ANSWER("AI 服务未返回可用回答。",true);
        final String key;
        final boolean retry;
        LinkIssue(String key,boolean retry){this.key=key;this.retry=retry;}
        static LinkIssue classify(Exception error){
            if(error instanceof PartnerAI.Problem){
                int status=((PartnerAI.Problem)error).status;
                switch(status){
                    case 400:case 413:case 422:return INVALID;
                    case 401:case 403:return FORBIDDEN;
                    case 408:case 504:case 524:return SERVER_TIMEOUT;
                    case 429:return LIMITED;
                    case 502:return NO_ANSWER;
                    default:return status>=500&&status<600?UNAVAILABLE:UNEXPECTED;
                }
            }
            if(error instanceof javax.net.ssl.SSLException || error instanceof java.security.cert.CertificateException)return TLS;
            if(error instanceof java.net.SocketTimeoutException)return TIMEOUT;
            if(error instanceof java.net.UnknownHostException)return DNS;
            if(error instanceof java.net.NoRouteToHostException||error instanceof java.net.ConnectException)return UNREACHABLE;
            if(error instanceof java.net.SocketException||error instanceof java.io.EOFException)return INTERRUPTED;
            return UNEXPECTED;
        }
    }

    static String error(int code) {
        switch(code) {
            case 400: return "请检查消息长度并移除密码、密钥或登录凭证。";
            case 401: return "请登录后重试，或使用本机模拟。";
            case 403: return "当前无法使用 DeepSeek，可切换到本机回复。";
            case 429: return "已达到使用上限，请稍后再试。";
            default: return "在线回复暂不可用，请稍后重试。";
        }
    }
}
