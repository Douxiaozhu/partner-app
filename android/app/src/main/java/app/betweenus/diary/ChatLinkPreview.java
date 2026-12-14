package app.betweenus.diary;

import java.net.URI;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Local parsing only. The original message stays exact; query strings never appear on the card. */
final class ChatLinkPreview {
    private static final Pattern CANDIDATE=Pattern.compile("(?i)(?<![A-Za-z0-9_+./-])https://[^\\s<>\"'\\p{Cntrl}\\p{Cf}]{1,2048}");
    private static final Pattern HOST=Pattern.compile("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+");
    final String exact,domain,path;
    private ChatLinkPreview(String exact,String domain,String path){this.exact=exact;this.domain=domain;this.path=path;}
    static ChatLinkPreview first(String body){
        if(body==null||body.length()>16_000)return null;
        Matcher links=CANDIDATE.matcher(body);
        while(links.find()){
            if(links.end()<body.length()&&!isBoundary(body.charAt(links.end())))continue; // Never open a truncated or bidi-injected URI.
            String value=links.group();
            while(!value.isEmpty()&&".,;!?)]}。；，！？".indexOf(value.charAt(value.length()-1))>=0)
                value=value.substring(0,value.length()-1);
            ChatLinkPreview preview=parse(value);
            if(preview!=null)return preview;
        }
        return null;
    }
    private static boolean isBoundary(char c){return Character.isWhitespace(c)||"<>\"'".indexOf(c)>=0;}
    private static ChatLinkPreview parse(String exact){
        try{
            URI uri=new URI(exact);
            if(!"https".equalsIgnoreCase(uri.getScheme())||uri.getRawUserInfo()!=null||
                uri.getRawAuthority()==null||uri.getRawAuthority().contains("@")||uri.getRawAuthority().contains("%"))return null;
            String host=uri.getHost();
            if(host==null)return null;
            host=host.toLowerCase(Locale.ROOT);
            if(host.endsWith("."))host=host.substring(0,host.length()-1);
            int port=uri.getPort();
            if(host.length()>253||!HOST.matcher(host).matches()||port==0||port>65535||
                !(uri.getRawAuthority().equalsIgnoreCase(uri.getHost())||port>0&&uri.getRawAuthority().equalsIgnoreCase(uri.getHost()+":"+port)))return null;
            String cleanPath=uri.getRawPath();
            if(cleanPath==null||"/".equals(cleanPath))cleanPath="";
            if(cleanPath.codePointCount(0,cleanPath.length())>56)cleanPath=cleanPath.substring(0,cleanPath.offsetByCodePoints(0,55))+"…";
            return new ChatLinkPreview(exact,host+(port>0&&port!=443?":"+port:""),cleanPath);
        }catch(Exception invalid){return null;}
    }
}
