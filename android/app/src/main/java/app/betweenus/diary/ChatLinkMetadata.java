package app.betweenus.diary;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.CookieHandler;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;
import org.json.JSONTokener;

/** Explicit, allow-listed sender-only lookup. No receiver fetch, redirects, image, cookie, or user headers. */
final class ChatLinkMetadata {
    private static final String PREFIX="[partner:link:v1]\n";
    private static final int MAX_BYTES=128*1024;
    private static final Pattern META=Pattern.compile("(?is)<meta\\b([^<>]{1,2048})>");
    private static final Pattern ATTR=Pattern.compile("([a-zA-Z][a-zA-Z0-9:_-]*)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')");
    static final class Card {
        final ChatLinkPreview link;
        final String title,summary;
        Card(ChatLinkPreview link,String title,String summary){this.link=link;this.title=title;this.summary=summary;}
        String body()throws Exception{
            return PREFIX+new JSONObject().put("url",link.exact).put("title",title).put("summary",summary);
        }
    }
    private ChatLinkMetadata(){}
    static Card parse(String body){
        if(body==null||body.length()>4000||!body.startsWith(PREFIX))return null;
        try{
            JSONTokener parser=new JSONTokener(body.substring(PREFIX.length()));
            Object value=parser.nextValue();
            if(!(value instanceof JSONObject)||parser.nextClean()!=0)return null;
            JSONObject row=(JSONObject)value;
            if(row.length()!=3||!(row.opt("url") instanceof String)||!(row.opt("title") instanceof String)||
                !(row.opt("summary") instanceof String))return null;
            String url=row.getString("url");
            ChatLinkPreview preview=ChatLinkPreview.first(url);
            if(preview==null||!preview.exact.equals(url))return null;
            String title=clean(row.getString("title"),130),summary=clean(row.getString("summary"),200);
            return title.isEmpty()&&summary.isEmpty()?null:new Card(preview,title,summary);
        }catch(Exception invalid){return null;}
    }
    static String publicLookup(ChatLinkPreview link){
        if(link==null)return null;
        try{
            URI source=new URI(link.exact);
            String host=source.getHost().toLowerCase(Locale.ROOT),path=source.getRawPath();
            if(source.getPort()!=-1&&source.getPort()!=443||path==null)return null;
            if(("x.com".equals(host)||"www.x.com".equals(host))&&path.matches("/[A-Za-z0-9_]{1,15}/status/[0-9]{1,20}/?"))
                return "https://x.com"+path.replaceFirst("/$","");
            if(("instagram.com".equals(host)||"www.instagram.com".equals(host))&&path.matches("/(?:p|reel)/[A-Za-z0-9_-]{5,32}/?"))
                return "https://www.instagram.com"+path.replaceFirst("/$","")+"/";
            if(("youtube.com".equals(host)||"www.youtube.com".equals(host))&&path.equals("/watch")){
                String query=source.getRawQuery();
                if(query==null)return null;
                Matcher v=Pattern.compile("(?:^|&)v=([A-Za-z0-9_-]{11})(?:&|$)").matcher(query);
                if(v.find())return "https://www.youtube.com/watch?v="+v.group(1);
            }
        }catch(Exception refused){/* Not an allow-listed public post. */}
        return null;
    }
    static Card lookup(ChatLinkPreview link,BooleanSupplier ready)throws Exception{
        String address=publicLookup(link);
        if(address==null||!ready.getAsBoolean()||CookieHandler.getDefault()!=null)return null;
        HttpsURLConnection connection=(HttpsURLConnection)new URL(address).openConnection();
        connection.setConnectTimeout(5000);connection.setReadTimeout(5000);connection.setInstanceFollowRedirects(false);connection.setUseCaches(false);
        connection.setRequestProperty("Accept","text/html");
        connection.setRequestProperty("Accept-Encoding","identity");
        connection.setRequestProperty("Cache-Control","no-store");
        try {
            if(connection.getResponseCode()!=200||!ContactMedia.mediaType(connection.getContentType()).equals("text/html")||
                !ready.getAsBoolean())return null;
            try(InputStream in=connection.getInputStream();ByteArrayOutputStream prefix=new ByteArrayOutputStream(4096)){
                byte[] partial=new byte[4096];int n;
                long deadline=System.nanoTime()+9_000_000_000L;
                while(prefix.size()<MAX_BYTES&&System.nanoTime()<deadline&&ready.getAsBoolean()&&
                    (n=in.read(partial,0,Math.min(partial.length,MAX_BYTES-prefix.size())))>0)prefix.write(partial,0,n);
                return ready.getAsBoolean()?fromHtml(link,new String(prefix.toByteArray(),StandardCharsets.UTF_8)):null;
            }
        }finally{connection.disconnect();}
    }
    static Card fromHtml(ChatLinkPreview exact,String body){
        if(exact==null||body==null||body.length()>MAX_BYTES)return null;
        String title="",summary="";
        int head=body.toLowerCase(Locale.ROOT).indexOf("</head");
        Matcher tags=META.matcher(head>=0?body.substring(0,head):body);
        int examined=0;
        while(tags.find()&&++examined<=160){
            Map<String,String> parts=new HashMap<>();
            Matcher attributes=ATTR.matcher(tags.group(1));
            while(attributes.find()&&parts.size()<12)
                parts.put(attributes.group(1).toLowerCase(Locale.ROOT),attributes.group(2)==null?attributes.group(3):attributes.group(2));
            String kind=parts.get("property"),value=parts.get("content");
            if(value==null)continue;
            if("og:title".equalsIgnoreCase(kind)&&title.isEmpty())title=clean(entities(value),130);
            if("og:description".equalsIgnoreCase(kind)&&summary.isEmpty())summary=clean(entities(value),200);
        }
        return title.isEmpty()&&summary.isEmpty()?null:new Card(exact,title,summary);
    }
    private static String entities(String text){
        return text.replace("&amp;","&").replace("&quot;","\"").replace("&apos;","'")
            .replace("&#39;","'").replace("&lt;","<").replace("&gt;",">").replace("&nbsp;"," ");
    }
    private static String clean(String value,int limit){
        String safe=value.replaceAll("[\\p{Cntrl}\\p{Cf}\\p{Z}]+"," ").trim();
        return safe.codePointCount(0,safe.length())<=limit?safe:safe.substring(0,safe.offsetByCodePoints(0,limit-1))+"…";
    }
}
