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
