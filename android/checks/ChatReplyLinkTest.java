package app.betweenus.diary;

import java.util.Arrays;
import java.util.List;

public final class ChatReplyLinkTest {
    private static int count;
    public static void main(String[] args)throws Exception{
        check(ChatReplyTarget.swipe(80,10,52),"rightward gesture");
        check(!ChatReplyTarget.swipe(25,0,52)&&!ChatReplyTarget.swipe(-80,1,52),"minimum and direction");
        check(!ChatReplyTarget.swipe(80,90,52)&&!ChatReplyTarget.swipe(55,40,52),"vertical scroll takes priority");
        ContactChat.Message first=new ContactChat.Message("stable-first",1,"left","same",10),
            again=new ContactChat.Message("stable-again",2,"right","same",20),
            unique=new ContactChat.Message("stable-photo",3,"right","opaque attachment",30),
            future=new ContactChat.Message("future",8,"right","other",80);
        List<ContactChat.Message> rows=Arrays.asList(first,again,unique,future);
        check(ChatReplyTarget.match(rows,7,null,"same",m->m.text)==null,"ambiguous old wire never jumps to random row");
        check(ChatReplyTarget.match(rows,7,"stable-first","same",m->m.text)==first,"known stable ID wins");
        check(ChatReplyTarget.match(rows,7,"stale-id","same",m->m.text)==null,"stale stable ID has explicit no-match");
        check(ChatReplyTarget.match(rows,7,null,"Photos",m->m==unique?"Photos":m.text)==unique,"readable media quote matches without download");
        check(ChatReplyTarget.match(rows,7,"future","other",m->m.text)==null,"cannot quote a later row");
        String old=ContactChat.quoted("https://example.com/share?k=secret","Photos");
        check(old.equals("↪ Photos\n\nhttps://example.com/share?k=secret")&&ContactChat.splitQuote(old).body.contains("k=secret"),"existing wire remains exact");
        ChatLinkPreview url=ChatLinkPreview.first("here https://EXAMPLE.com:8443/doc?key=secret#other");
        check(url!=null&&url.exact.endsWith("?key=secret#other")&&url.domain.equals("example.com:8443")&&url.path.equals("/doc"),"canonical card hides query/fragment preserves message");
        check(ChatLinkPreview.first("(https://example.com/doc).").exact.equals("https://example.com/doc"),"sentence punctuation");
        check(ChatLinkPreview.first("HTTPS://xn--bcher-kva.example/path").domain.equals("xn--bcher-kva.example"),"ASCII/punycode displayed without Unicode confusable conversion");
        check(ChatLinkPreview.first("https://example.com:443/").domain.equals("example.com"),"normal HTTPS port suppressed");
        for(String unsafe:new String[]{"https://user@evil.example","https://user:password@evil.example",
            "https://good.example%40evil.example","https://evil.example:99999","http://example.com",
            "javascript:alert(1)","https://example.com/\u202Eevil","file:///tmp/data","https://bad_host.example/","https://localhost/",
            "https://example.com/".concat("x".repeat(2050))})
            check(ChatLinkPreview.first(unsafe)==null,"reject unsafe or unsupported route: "+unsafe.substring(0,Math.min(unsafe.length(),45)));
        ChatLinkPreview publicPost=ChatLinkPreview.first("https://x.com/test/status/12345?tracking=private");
        check("https://x.com/test/status/12345".equals(ChatLinkMetadata.publicLookup(publicPost)),"separate allow-listed metadata path drops query");
        check("https://www.youtube.com/watch?v=0123456789a".equals(ChatLinkMetadata.publicLookup(
            ChatLinkPreview.first("https://www.youtube.com/watch?private=redact&v=0123456789a"))),"retain only canonical video identifier");
        check(ChatLinkMetadata.publicLookup(ChatLinkPreview.first("https://x.com/settings/profile"))==null&&
            ChatLinkMetadata.publicLookup(ChatLinkPreview.first("https://public.example/movie"))==null,"no arbitrary/private metadata fetch");
        ChatLinkMetadata.Card card=ChatLinkMetadata.fromHtml(publicPost,
            "<head><meta content='Hello &amp; stars' property='og:title'><meta property='og:description' content='Safe summary'></head>");
        check(card!=null&&card.title.equals("Hello & stars")&&card.summary.equals("Safe summary")&&
            card.link.exact.endsWith("?tracking=private"),"synthetic OG preview parsed and original URL unchanged");
        check(ChatLinkMetadata.parse(card.body()).link.exact.equals(publicPost.exact),"optional rich card stays inside one text field");
        check(ChatLinkMetadata.parse(card.body()+"tail")==null&&
            ChatLinkMetadata.parse(card.body().replace("https://","file://"))==null,"reject malformed or unsafe received card");
        check(ChatLinkMetadata.fromHtml(publicPost,"<html><body><meta property='og:title' content='x'></body></html></head>")!=null,
            "literal metadata parsed without scripts, images, or other resources");
        System.out.println("PASS "+count+" Android reply, local safe HTTPS links and opt-in public metadata checks");
    }
    private static void check(boolean ok,String text){
        if(!ok)throw new AssertionError(text);
        count++;
    }
}
