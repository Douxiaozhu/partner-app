package app.betweenus.diary;

public final class MusicLinkTest {
    private static void check(boolean value){if(!value)throw new AssertionError();}
    public static void main(String[] args)throws Exception{
        MusicLink.Track apple=MusicLink.track("分享 https://music.apple.com/us/album/example/1620500261?i=1620500653&itsct=private");
        check(apple!=null&&"1620500653".equals(apple.id)&&apple.url.endsWith("1620500261?i=1620500653"));
        check(apple.request().contains("country=us"));
        check(MusicLink.track("https://music.apple.com/us/album/example/1620500261")==null);
        check(MusicLink.track("https://music.apple.com/us/album/example/1?i=8&i=9")==null);
        check(MusicLink.track("https://music.apple.com.evil.example/us/song/1")==null);
        MusicLink.Song first=MusicLink.metadata(apple,"{\"results\":[{\"trackId\":999,\"kind\":\"song\",\"trackName\":\"Wrong\"},{\"trackId\":1620500653,\"kind\":\"song\",\"trackName\":\"Example (Live)\",\"artistName\":\"Artist\"}]}");
        check("Example".equals(first.title)&&"Artist".equals(first.artist)&&"Live".equals(first.version));
        MusicLink.Track netease=MusicLink.track("https://music.163.com/#/song?id=185809&userid=99");
        check("https://music.163.com/song?id=185809".equals(netease.url));
        MusicLink.Track spotify=MusicLink.track("https://open.spotify.com/intl-en/track/4cOdK2wGLETKBW3PvgPWqT?si=private");
        String html="<meta content=\"https://open.spotify.com/track/4cOdK2wGLETKBW3PvgPWqT\" property=\"og:url\">"
            +"<meta content=\"An Artist &amp; Co.\" name=\"music:musician_description\">"
            +"<meta property=\"og:title\" content=\"Song &#x26; Then - 2011 Remaster\">";
        MusicLink.Song second=MusicLink.metadata(spotify,html);
        check("Song & Then An Artist & Co. 2011 Remaster".equals(second.search()));
        try{MusicLink.metadata(netease,html);throw new AssertionError("mismatched provider accepted");}
        catch(IllegalArgumentException expected){}
        check(MusicLink.track("https://y.qq.com/n/ryqq/songDetail/0039MnYb0qxYhV").provider==MusicLink.Provider.QQ);
        DiaryModel diary=new DiaryModel();
        diary.save("journals",DiaryModel.object("id","11111111-1111-4111-8111-111111111111","title",MusicLink.TITLE,"body",second.body(),"when",1700000000000L,"photos",new org.json.JSONArray()));
        diary.validate(false);
        check(MusicLink.song(diary.list("journals").get(0)).search().equals(second.search()));
        check(MusicLink.song(DiaryModel.object("title",MusicLink.TITLE,"body","ordinary journal"))==null);
        System.out.println("PASS: Android song link and shared journal record roundtrip");
    }
}
