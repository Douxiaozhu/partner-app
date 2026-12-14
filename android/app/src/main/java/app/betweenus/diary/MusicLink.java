package app.betweenus.diary;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/** Parses explicit provider song links. No scraping of sign-in screens, no credentials, no audio. */
final class MusicLink {
    static final String TITLE="共享歌单", MARKER="[partner:shared-song:v1]";
    private static final Pattern LINK=Pattern.compile("https://[^\\s<>《》【】「」，“”]+");
    private static final Pattern TAG=Pattern.compile("<meta\\b[^>]{0,3500}>",Pattern.CASE_INSENSITIVE);
    private static final Pattern ATTR=Pattern.compile("([A-Za-z0-9:_-]+)\\s*=\\s*(\"[^\"]*\"|'[^']*')");
    private static final Pattern ENTITY=Pattern.compile("&#(x[0-9a-fA-F]{1,6}|[0-9]{1,7});");
    private static final Pattern VERSION=Pattern.compile("(?i)\\blive\\b|\\bremast(?:er|ered)\\b|\\bremix\\b|\\bacoustic\\b|\\bdemo\\b|\\bversion\\b|\\bmix\\b|\\bradio edit\\b|\\binstrumental\\b|现场|現場|演唱会|演唱會|重制|重製|混音|纯音乐|純音樂|伴奏|翻唱|版");
    private static final Pattern[] SUFFIX={Pattern.compile("^(.+?)\\s*[（(\\[]([^()（）\\[\\]]{1,85})[）)\\]]$"),Pattern.compile("^(.+?)\\s+[-–—]\\s+(.{1,85})$")};
    enum Provider { APPLE, SPOTIFY, NETEASE, QQ }
    static final class Track {
        final Provider provider; final String url,id,country;
        Track(Provider p,String u,String i,String c){provider=p;url=u;id=i;country=c;}
        String request(){return provider==Provider.APPLE?"https://itunes.apple.com/lookup?id="+id+"&country="+country:url;}
        boolean same(Track other){return other!=null&&provider==other.provider&&id.equals(other.id);}
    }
    static final class Song {
        final String title,artist,version,source;
        Song(String t,String a,String v,String s){title=clean(t);artist=clean(a);version=clean(v);Track track=track(s);source=track==null?"":track.url;}
        String search(){return title+" "+artist+(version.isEmpty()?"":" "+version);}
        String body(){return MARKER+DiaryModel.object("title",title,"artist",artist,"version",version,"source",source);}
    }
    static boolean isEntry(JSONObject j){return j!=null&&TITLE.equals(j.optString("title"))&&j.optLong("unlock")==0
        &&(j.optJSONArray("photos")==null||j.optJSONArray("photos").length()==0)&&j.optString("body").startsWith(MARKER);}
    static Song song(JSONObject j){
        if(!isEntry(j))return null;
        try{JSONObject x=new JSONObject(j.optString("body").substring(MARKER.length()));
            Song song=new Song(x.optString("title"),x.optString("artist"),x.optString("version"),x.optString("source"));
            return song.title.isEmpty()||song.artist.isEmpty()?null:song;
        }catch(Exception bad){return null;}
    }
    static String clean(String s){
        String line=s==null?"":s.replaceAll("[\\s\\p{Z}]+"," ").trim();
        int count=line.codePointCount(0,line.length());
        return count<=240?line:line.substring(0,line.offsetByCodePoints(0,240));
    }
    private static String param(URI u,String key)throws Exception{
        String found=null,query=u.getRawQuery();if(query==null)return null;
        for(String pair:query.split("&")){
            int i=pair.indexOf('=');if(i<=0||!key.equals(URLDecoder.decode(pair.substring(0,i),"UTF-8")))continue;
            if(found!=null)return null;
            found=URLDecoder.decode(pair.substring(i+1),"UTF-8");
        }
        return found;
    }
    static Track track(String content){
        if(content==null)return null;
        Matcher matcher=LINK.matcher(content);if(!matcher.find())return null;
        try{
            URI u=URI.create(matcher.group().replaceFirst("[).,!;，。！）]+$",""));
            if(!"https".equals(u.getScheme())||u.getHost()==null||u.getUserInfo()!=null||u.getPort()!=-1)return null;
            String host=u.getHost().toLowerCase(Locale.ROOT), path=u.getPath();
            String[] chunks=path.replaceFirst("^/","").split("/");
            if(host.equals("music.apple.com")||host.equals("itunes.apple.com")){
                if(chunks.length<3||chunks.length>4||!chunks[0].matches("[A-Za-z]{2}"))return null;
                String country=chunks[0].toLowerCase(Locale.ROOT), last=chunks[chunks.length-1], id=param(u,"i");
                if(!last.matches("[0-9]{1,18}"))return null;
                if("album".equals(chunks[1])&&id!=null&&id.matches("[0-9]{1,18}"))
                    return new Track(Provider.APPLE,"https://music.apple.com/"+country+"/album/"+last+"?i="+id,id,country);
                if("song".equals(chunks[1])&&id==null)return new Track(Provider.APPLE,"https://music.apple.com/"+country+"/song/"+last,last,country);
            }else if(host.equals("open.spotify.com")){
                if(chunks.length==3&&chunks[0].matches("intl-[A-Za-z-]{2,10}"))chunks=new String[]{chunks[1],chunks[2]};
                if(chunks.length==2&&"track".equals(chunks[0])&&chunks[1].matches("[A-Za-z0-9]{22}"))
                    return new Track(Provider.SPOTIFY,"https://open.spotify.com/track/"+chunks[1],chunks[1],"");
            }else if(host.equals("music.163.com")||host.equals("y.music.163.com")){
                String frag=u.getFragment();
                if((path.isEmpty()||"/".equals(path))&&frag!=null&&frag.startsWith("/song?"))return track("https://music.163.com"+frag);
                String id=param(u,"id");
                if(("/song".equals(path)||"/m/song".equals(path))&&id!=null&&id.matches("[0-9]{1,18}"))
                    return new Track(Provider.NETEASE,"https://music.163.com/song?id="+id,id,"");
            }else if(host.equals("y.qq.com")){
                String id=path.startsWith("/n/ryqq/songDetail/")&&chunks.length==4?chunks[3]:("/n/yqq/song.html".equals(path)?param(u,"songmid"):null);
                if(id!=null&&id.matches("[A-Za-z0-9]{10,24}"))
                    return new Track(Provider.QQ,"https://y.qq.com/n/ryqq/songDetail/"+id,id,"");
            }
        }catch(Exception bad){return null;}
        return null;
    }
    private static String decode(String text){
        Matcher m=ENTITY.matcher(text);StringBuffer b=new StringBuffer();
        while(m.find()){
            String v=m.group(1), replace=m.group();
            try{
                int n=v.startsWith("x")?Integer.parseInt(v.substring(1),16):Integer.parseInt(v);
                if(Character.isValidCodePoint(n)&&!(n>=0xD800&&n<=0xDFFF))replace=new String(Character.toChars(n));
            }catch(IllegalArgumentException ignored){}
            m.appendReplacement(b,Matcher.quoteReplacement(replace));
        }
        m.appendTail(b);
        return clean(b.toString().replace("&quot;","\"").replace("&apos;","'").replace("&lt;","<").replace("&gt;",">").replace("&nbsp;"," ").replace("&amp;","&"));
    }
    private static String first(Map<String,List<String>> meta,String name){
        List<String> got=meta.get(name);return got==null||got.isEmpty()?"":got.get(0);
    }
    static Song metadata(Track input,String response)throws Exception{
        String name="", artist="", version="";
        if(input.provider==Provider.APPLE){
            JSONArray rows=new JSONObject(response).optJSONArray("results");
            if(rows!=null) for(int i=0;i<rows.length();i++){
                JSONObject r=rows.optJSONObject(i);
                if(r!=null&&"song".equals(r.optString("kind"))&&input.id.equals(r.optString("trackId"))){
                    name=r.optString("trackName");artist=r.optString("artistName");break;
                }
            }
        }else{
            Map<String,List<String>> tags=new HashMap<>();
            Matcher m=TAG.matcher(response);
            while(m.find()){
                Matcher attrs=ATTR.matcher(m.group()); Map<String,String> attr=new HashMap<>();
                while(attrs.find()){
                    String value=attrs.group(2);
                    attr.put(attrs.group(1).toLowerCase(Locale.ROOT),decode(value.substring(1,value.length()-1)));
                }
                String key=attr.containsKey("property")?attr.get("property"):attr.get("name"), value=attr.get("content");
                if(key!=null&&value!=null&&!value.isEmpty())tags.computeIfAbsent(key.toLowerCase(Locale.ROOT),k->new ArrayList<>()).add(value);
            }
            if(!input.same(track(first(tags,"og:url"))))throw new IllegalArgumentException();
            name=first(tags,"og:title");
            List<String> artists=tags.containsKey("music:musician_description")?tags.get("music:musician_description"):tags.get("og:music:artist");
            if(artists!=null)artist=String.join(" / ",artists);
        }
        name=clean(name);
        for(Pattern p:SUFFIX){
            Matcher m=p.matcher(name);
            if(m.matches()&&VERSION.matcher(m.group(2)).find()){name=clean(m.group(1));version=clean(m.group(2));break;}
        }
        Song song=new Song(name,artist,version,input.url);
        if(song.title.isEmpty()||song.artist.isEmpty())throw new IllegalArgumentException();
        return song;
    }
    static Song resolve(Track track)throws Exception{
        HttpURLConnection c=(HttpURLConnection) URI.create(track.request()).toURL().openConnection();
        c.setConnectTimeout(6500);c.setReadTimeout(6500);c.setInstanceFollowRedirects(false);c.setUseCaches(false);
        try{
            int status=c.getResponseCode(); if(status<200||status>=300)throw new IllegalArgumentException();
            int limit=track.provider==Provider.APPLE?128*1024:768*1024;
            try(InputStream body=c.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] bytes=new byte[8192]; int n;
                while(out.size()<limit&&!Thread.currentThread().isInterrupted()
                    &&(n=body.read(bytes,0,Math.min(bytes.length,limit-out.size())))>0)out.write(bytes,0,n);
                return metadata(track,new String(out.toByteArray(),StandardCharsets.UTF_8));
            }
        }finally{c.disconnect();}
    }
}
