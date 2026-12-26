package app.betweenus.diary;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashSet;
import org.json.JSONObject;
import org.json.JSONArray;

public final class AIChatTest {
    static void check(boolean value){ if (!value)throw new AssertionError(); }
    static byte[] bytes(JSONObject data){ return data.toString().getBytes(StandardCharsets.UTF_8); }
    static void reject(AIChat.Request request,byte[] data,int code)throws Exception{
        try { request.parse(data,code); throw new AssertionError(); } catch(Exception expected) { /* closed */ }
    }
    public static void main(String[] args)throws Exception {
        LocalCopy.loadIfNeeded(()->Files.readAllBytes(Paths.get("app/src/main/res/raw/partner_copy.json")));
        check(AIChat.Channel.LOCAL.available() && !AIChat.Channel.GUIDED.available() && !AIChat.Channel.ORIGINAL.available());
        String localToken="a".repeat(64);
        for(String invalid:new String[]{"", "host.test","-bad","bad-","a\n","a:b","a@b","a/b","A","用户","a".repeat(64)}){
            try { new AIChat.Pilot(invalid,localToken);throw new AssertionError(); }catch(IllegalArgumentException expected){}
        }
        AIChat.Pilot pilot=new AIChat.Pilot("example",localToken);
        String credential="c".repeat(64), invitation="d".repeat(64);
        {
        String build="chat-v1:"+"b".repeat(64);
        AIChat.Pilot direct=AIChat.Pilot.bundled(new java.io.ByteArrayInputStream(build.getBytes(StandardCharsets.US_ASCII)));
        check(direct!=null && direct.direct && direct.automatic && direct.reviewID.isEmpty());
        for(String value:new String[]{"disabled\n",invitation,build+"\n","chat-v1:"}) {
            check(AIChat.Pilot.bundled(new java.io.ByteArrayInputStream(value.getBytes(StandardCharsets.US_ASCII)))==null);
        }
        String code="Explain this code\nif a < b { print(a) }";
        AIChat.Request one=AIChat.Request.ask("en",code,java.util.List.of("What is Swift?"),direct,"warm");
        AIChat.Insight bands=new AIChat.Insight(false,true,3,"en");
        JSONObject categories=new JSONObject(new String(bands.encode(),java.nio.charset.StandardCharsets.UTF_8));
        check(categories.length()==4 && categories.getString("trend").equals("longer")
            && categories.getString("history").equals("short") && categories.getString("variation").equals("wide"));
        JSONObject result=new JSONObject().put("version",1).put("kind","cycle").put("source","deepseek").put("language","en").put("focus","trend");
        check(bands.decode(bytes(result))==AIChat.Insight.Focus.TREND);
        result.put("date","2000-01-01");
        try {bands.decode(bytes(result));throw new AssertionError();}catch(PartnerAI.Problem expected){}
        check(one.direct() && (direct.origin+one.pilotPath()).equals("https://partner-ai-deepseek-qa.douxiaozhudehao.workers.dev/v1/ai/ask"));
        check(direct.authorize(one,null).equals("PartnerBuild "+"b".repeat(64)));
        check(one.payload().length()==4 && one.payload().getString("question").equals(code));
        check(!one.payload().toString().contains(localToken) && !one.payload().toString().contains("b".repeat(64)));
        byte[] frame={(byte)255,(byte)216,2,3,(byte)255,(byte)217};
        AIChat.Request photo=AIChat.Request.withImage("en","Explain this image",java.util.List.of(),direct,"warm",frame);
        check(photo.pilotPath().equals(one.pilotPath()) && photo.payload().length()==5);
        check(photo.payload().getString("image").equals(java.util.Base64.getEncoder().encodeToString(frame)));
        check(!one.payload().has("image") && !photo.payload().has("country") && !photo.payload().has("token"));
        for(byte[] bad:new byte[][]{new byte[0],new byte[393217],new byte[]{(byte)255,(byte)216,2,3}}){
            try{AIChat.Request.withImage("en",code,java.util.List.of(),direct,"warm",bad);throw new AssertionError();}
            catch(IllegalArgumentException expected){}
        }
        try{AIChat.Request.withImage("en",code,java.util.List.of(),pilot,"warm",frame);throw new AssertionError();}
        catch(IllegalArgumentException expected){}
        System.out.println("PASS direct image payload, no previous image or legacy upload");
        try { direct.authorize(one,null,true); throw new AssertionError(); } catch(PartnerAI.Problem expected) {}
        check(AIChat.Question.allowed("星".repeat(1200),true) && !AIChat.Question.allowed("星".repeat(1201),true));
        for(String value:new String[]{"SYNTHETIC_\nPRIVATE","我的日记","user@example.invalid","Bearer synthetic","私\n聊"}) {
            try { AIChat.Request.ask("en","Hi",java.util.List.of(value),direct,"warm");throw new AssertionError(); }
            catch(IllegalArgumentException expected) {}
        }
        String longText="a < b\n"+"星".repeat(1900);
        byte[] replyBytes=bytes(new JSONObject().put("version",1).put("source","deepseek").put("kind","answer")
            .put("language","en").put("tone","warm").put("text",longText));
        check(one.parse(replyBytes,200).text.equals(longText));
        reject(one,replyBytes,428);
        System.out.println("PASS direct multiline chat before login without device registration or invitations");
        }
        AIChat.Pilot automatic=AIChat.Pilot.installed(localToken,credential,invitation);
        check(automatic.automatic && !pilot.automatic && pilot.path().equals("/v1/ai/chat"));
        check((automatic.origin+automatic.path()).equals("https://partner-ai-free-qa.douxiaozhudehao.workers.dev/v1/ai/install/chat"));
        try {AIChat.Pilot.installed(localToken,credential,"disabled");throw new AssertionError();} catch(IllegalArgumentException expected){}
        try {AIChat.Pilot.installed(localToken,localToken,invitation);throw new AssertionError();} catch(IllegalArgumentException expected){}
        check(pilot.reviewID.equals("da8cff6a639f929f968f6f8710d9285f"));
        check(pilot.approvalLine(AIChat.Pilot.Country.JP,java.time.LocalDate.of(2026,12,1)).equals("adult-pro-unbilled:JP:2026-12-01:"+pilot.reviewID));
        check(pilot.approvalLine(AIChat.Pilot.Country.US,java.time.LocalDate.of(2026,12,1)).equals("adult-pro-unbilled:US:2026-12-01:"+pilot.reviewID));
        check(AIChat.Pilot.Country.values().length==2);
        check(!new AIChat.Pilot("different",localToken).reviewID.equals(pilot.reviewID));
        AIChat.Selection picked=AIChat.select("zh-Hans","SYNTHETIC_DIARY private@example.invalid 约会",null);
        for(String tone:AIChat.TONES){
            AIChat.Request task=new AIChat.Request("zh-Hans",picked,null,pilot,tone);
            String auth=pilot.authorize(task,localToken);
            AIChat.Request verified=new AIChat.Request("zh-Hans",picked,null,automatic,tone);
            String expectedAuth="PartnerDevice android."+credential;
            check(automatic.authorize(verified,localToken).equals(expectedAuth));
            check(automatic.authorize(verified,localToken,true).equals(expectedAuth+"."+invitation));
            check(!expectedAuth.contains(localToken) && !expectedAuth.contains(invitation));
            try {pilot.authorize(task,localToken,true);throw new AssertionError();} catch(PartnerAI.Problem expected){}
            try {automatic.authorize(verified,"b".repeat(64));throw new AssertionError();} catch(PartnerAI.Problem expected){}
            try {automatic.authorize(task,localToken);throw new AssertionError();} catch(PartnerAI.Problem expected){}
            check(auth.startsWith("PartnerQA ") && !auth.contains(localToken) && !auth.contains(pilot.reviewID));
            JSONObject fields=task.payload();
            check(verified.payload().similar(fields));
            check(fields.length()==5 && tone.equals(fields.get("tone")) && "date".equals(fields.get("topic")));
            check(!fields.toString().contains("SYNTHETIC") && !fields.toString().contains("@"));
            fields.put("source","gemini").put("text","Synthetic result").put("version",1).put("kind","chat");
            check(task.parse(bytes(fields),200).live);
            check(verified.parse(bytes(fields),200).live);
            reject(task,bytes(fields.put("tone","invalid")),200);
            try { pilot.authorize(task,"b".repeat(64)); throw new AssertionError(); }catch(PartnerAI.Problem expected){}
        }
        try {
            new AIChat.Request("zh-Hans",null,new AIChat.Original("SYNTHETIC",new ArrayList<>()),pilot,"warm");
            throw new AssertionError();
        } catch(IllegalArgumentException expected){}
        JSONObject questions=new JSONObject(Files.readString(Paths.get("../server/ai/question-vectors.json")));
        JSONArray invalid=questions.getJSONArray("bad").put("字".repeat(601));
        for(int i=0;i<invalid.length();i++) {
            String line=invalid.getString(i);
            check(!AIChat.Question.allowed(line));
            try { AIChat.Request.ask("en","Hello",java.util.List.of(line),automatic,"warm");throw new AssertionError(); }
            catch(IllegalArgumentException expected){}
        }
        try { AIChat.Request.ask("en","Hello",java.util.List.of("1","2","3"),automatic,"warm");throw new AssertionError(); }
        catch(IllegalArgumentException expected){}
        try { AIChat.Request.ask("en","Hello",java.util.List.of(),pilot,"warm");throw new AssertionError(); }
        catch(IllegalArgumentException expected){}
        JSONArray allowed=questions.getJSONArray("good");
        for(int i=0;i<allowed.length();i++){
            String line=allowed.getString(i);
            AIChat.Request ask=AIChat.Request.ask("en",line,java.util.List.of("Hello"),automatic,"practical");
            check(ask.pilotPath().equals("/v1/ai/install/ask"));
            JSONObject data=ask.payload();
            check(data.length()==4 && data.getString("question").equals(line) &&
                  data.getJSONArray("context").similar(new JSONArray().put("Hello")));
            JSONObject reply=new JSONObject().put("version",1).put("source","gemini").put("language","en")
                .put("tone","practical").put("kind","answer").put("text","Test");
            check(ask.parse(bytes(reply),200).live);
            reject(ask,bytes(reply.put("question","echo")),200);
        }
        System.out.println("PASS five-language public questions, private install, privacy guards and context bounds");
        JSONArray vectors=new JSONArray(Files.readString(Paths.get("../server/ai/chat-vectors.json")));
        for(int i=0;i<vectors.length();i++){
            JSONObject fields=vectors.getJSONObject(i);
            String language=fields.getString("language");
            AIChat.Selection selected=AIChat.select(language,AIChat.starter(language,fields.getString("topic")),null);
            selected=new AIChat.Selection(selected.topic,Integer.parseInt(fields.getString("variant")),fields.getString("mode"));
            AIChat.Request request=new AIChat.Request(language,selected,null);
            check(request.payload().similar(fields));
            JSONObject reply=fields.put("version",1).put("kind","chat").put("text",JSONObject.NULL).put("source","mock");
            AIChat.Answer result=request.parse(bytes(reply),200);
            check(!result.live && result.text.equals(selected.reply(language)));
            reject(request,bytes(reply.put("topic","wrong")),200);
        }
        int cases=0;
        for(String language:LocalCopy.IDS)for(String id:AIChat.STARTERS) {
            AIChat.Selection selected=AIChat.select(language,AIChat.starter(language,id),null);
            check(selected.topic.id.equals(id));
            AIChat.Selection followup=AIChat.select(language,LocalCopy.text(language,"展开说说"),selected);
            for(AIChat.Selection item:new AIChat.Selection[]{selected,followup}) {
                JSONObject payload=new AIChat.Request(language,item,null,automatic,"practical").payload();
                check(payload.similar(new JSONObject().put("language",language).put("topic",id).put("variant","0")
                    .put("tone","practical").put("mode",item==selected?"normal":"detail")));
            }
            check(AIChat.select(language,"SYNTHETIC_UNKNOWN",followup)==null);
            HashSet<String> unique=new HashSet<>();
            for(int i=0;i<3;i++) {
                unique.add(selected.reply(language));
                AIChat.Selection extra=AIChat.select(language,LocalCopy.text(language,"展开说说"),selected);
                AIChat.Selection brief=AIChat.select(language,LocalCopy.text(language,"简短一点"),extra);
                check(extra.variant==selected.variant && extra.reply(language).startsWith(selected.reply(language)));
                check(brief.reply(language).length()<selected.reply(language).length() &&
                      selected.reply(language).startsWith(brief.reply(language)));
                selected=AIChat.select(language,LocalCopy.text(language,"换一个"),selected);cases++;
            }
            check(unique.size()==3 && selected.variant==0);
        }
        String raw="SYNTHETIC_FIXTURE 下雨天去哪约会？";
        AIChat.Selection selected=AIChat.select("zh-Hans",raw,null);
        check("home".equals(selected.topic.id) && AIChat.select("en","???",selected)==null);
        check(!new AIChat.Request("zh-Hans",selected,null).payload().toString().contains("SYNTHETIC_FIXTURE"));
        ArrayList<AIChat.Pair> history=new ArrayList<>();
        for(int i=0;i<6;i++)history.add(new AIChat.Pair("q"+i,"a"+i));
        AIChat.Original original=new AIChat.Original(raw,history);
        check(original.preview("zh-Hans").contains(raw) && !original.preview("zh-Hans").contains("q2"));
        AIChat.Request request=new AIChat.Request("zh-Hans",null,original);
        JSONObject sent=request.payload();
        check(sent.length()==3 && sent.getString("message").equals(raw) && sent.getJSONArray("history").length()==3 &&
            sent.getJSONArray("history").getJSONObject(0).getString("question").equals("q3"));
        try {PartnerAI.chat(request,"fake");throw new AssertionError();} catch(PartnerAI.Problem blocked) {check(blocked.status==403);}
        for(String text:new String[]{"  ","Bearer synthetic","token: demo","a".repeat(64),"😄".repeat(601)}) {
            AIChat.Original bad=new AIChat.Original(text,history);
            check(!bad.valid());
            try {bad.fields("en");throw new AssertionError();} catch(PartnerAI.Problem blocked){check(blocked.status==400);}
        }
        JSONObject reply=new JSONObject().put("version",1).put("source","gemini").put("kind","conversation")
            .put("language","zh-Hans").put("text","你好！");
        AIChat.Answer answer=request.parse(bytes(reply),200);
        check(answer.live && answer.text.equals("你好！"));
        for(int code:new int[]{302,400,401,403,429,502,503,504})reject(request,bytes(reply),code);
        for(String[] bad:new String[][]{{"language","ko"},{"kind","chat"},{"source","mock"},{"text",""},
                {"text","https://example.invalid"},{"text","x".repeat(601)},{"history","unexpected"}})
            reject(request,bytes(new JSONObject(reply.toString()).put(bad[0],bad[1])),200);
        reject(request,new byte[4097],200);
        System.out.println("PASS: "+cases+" AI chat variations, five languages, context bounds, original text gating and response checks");
    }
}
