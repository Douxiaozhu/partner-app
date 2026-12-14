package app.betweenus.diary;
import java.nio.file.*;
import java.time.ZoneId;
import java.util.*;
public final class ChatPresentationTest {
    private static void check(boolean v){if(!v)throw new AssertionError();}
    public static void main(String[] args)throws Exception{
        String payload=ContactChat.quoted("回复", "第一条消息\n换一行");
        ContactChat.Quote parsed=ContactChat.splitQuote(payload);
        check("第一条消息 换一行".equals(parsed.quote)&&"回复".equals(parsed.body));
        check("回复".equals(ContactChat.splitQuote(ContactChat.quoted("下一条",payload)).quote));
        check(ContactChat.splitQuote("↪ 只是箭头").quote==null);
        check(ContactChat.startsTimeGroup(86405000L,86399000L,ZoneId.of("UTC")));
        check(!ContactChat.startsTimeGroup(86406000L,86405000L,ZoneId.of("UTC")));
        String space="11111111-1111-4111-8111-111111111111",a="22222222-2222-4222-8222-222222222222",b="33333333-3333-4333-8333-333333333333";
        String circle=String.join("",Collections.nCopies(64,"a"));
        ContactChat.Scope pair=new ContactChat.Scope(space,a,b,circle),reverse=new ContactChat.Scope(space,b,a,circle);
        Path dir=Files.createTempDirectory("partner-chat-test");
        try{
            ContactChat.HistoryDisk disk=new ContactChat.HistoryDisk(dir);
            check(disk.read(pair).isEmpty());
            ContactChat.Message msg=new ContactChat.Message(UUID.randomUUID().toString(),22,b,payload,1750000000000L);
            ContactChat.Page page=new ContactChat.Page(Collections.singletonList(msg),22,false);
            check(disk.append(pair,page,0).size()==1);
            check(disk.append(pair,page,0).size()==1);
            ContactChat.HistoryDisk reopened=new ContactChat.HistoryDisk(dir);
            check(reopened.read(reverse).isEmpty());
            check(reopened.read(pair).size()==1&&payload.equals(reopened.read(pair).get(0).text));
            Path file;try(java.util.stream.Stream<Path> list=Files.list(dir)){file=list.findFirst().get();}
            byte[] data=Files.readAllBytes(file);
            check(!new String(data,java.nio.charset.StandardCharsets.UTF_8).contains("第一条消息"));
            data[0]^=1;Files.write(file,data);check(reopened.read(pair).isEmpty());
            check(reopened.append(pair,page,0).size()==1);
            reopened.remove(pair);
        }finally{try(java.util.stream.Stream<Path> list=Files.list(dir)){for(Path entry:(Iterable<Path>)list::iterator)Files.deleteIfExists(entry);}Files.deleteIfExists(dir);}
        System.out.println("PASS: cross-client quote text, timestamps, encrypted history, replay, corruption and isolation");
    }
}
