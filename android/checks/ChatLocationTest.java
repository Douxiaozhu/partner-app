package app.betweenus.diary;

import java.util.Collections;
import java.util.Locale;
import org.json.JSONObject;

public final class ChatLocationTest {
    private static void check(boolean value){if(!value)throw new AssertionError();}
    public static void main(String[] args)throws Exception{
        final String tag="[partner:location:v1] ";
        final String place=tag+"31.230400,121.473700\n人民广场";
        Locale saved=Locale.getDefault();
        try{
            Locale.setDefault(Locale.FRANCE);
            check(place.equals(ChatLocation.encode(31.2304,121.4737,"人民广场")));
        }finally{Locale.setDefault(saved);}
        check(place.equals(ChatLocation.parse(place).wire()));
        check("人民广场".equals(ChatLocation.parse(place).label));
        check("".equals(ChatLocation.parse(tag+"-90,180").label));
        check(ChatLocation.parse(tag+"-090.000000,-180.000000\n"+"x".repeat(120))!=null);
        for(String body:new String[]{"hello",tag+"90.000001,180",tag+"0,-180.000001",tag+"NaN,3",
            tag+"0.0e0,3",tag+"1.2345678,0",tag+".1,0",tag+"1.2, 4",tag+"0,0?url=https://example.net",
            tag+"0,0\nplace\nextra",tag+"0,0\n",tag+"0,0\n\t",tag+"0,0\nRTL\u202E",
            tag+"0,0\nline\u2028fade",tag+"0,0\n"+"x".repeat(121),tag+"0,0\n"+"漢".repeat(41),
            tag+"0,0\n\uD800",tag+"0,0\nname\rnoise",tag+"0,0\r\nname"})check(ChatLocation.parse(body)==null);
        check("31.230400,121.473700".equals(ChatLocation.manual(" 31.2304， 121.4737 ").coordinates));
        check("31.230412,121.473700".equals(ChatLocation.manual("31.2304123456789 121.4737").coordinates));
        check("外滩".equals(ChatLocation.manual("31.2304123456789，121.4737"," 外滩 ").label));
        check(ChatLocation.manual("90.000000001,0")==null);
        check(ChatLocation.manual("0x1p0,2")==null);
        check(ChatLocation.manual("geo:31.2304,121.4737")==null);
        check(ChatLocation.manual("31.2304,121.4737,5")==null);
        check(ChatLocation.manual("31.2304,181")==null);
        check(ChatLocation.encode(Double.POSITIVE_INFINITY,0,"")==null);
        check(ChatLocation.encode(0,-181,"")==null);
        check("東京 渋谷".equals(ChatLocation.parse(ChatLocation.encode(35.659500,139.700100," 東京\n渋谷 ")).label));
        check("🔥".repeat(30).equals(ChatLocation.parse(ChatLocation.encode(-15,50,"🔥".repeat(40))).label));

        String space="11111111-1111-4111-8111-111111111111",sender="22222222-2222-4222-8222-222222222222",
            recipient="33333333-3333-4333-8333-333333333333",circle=String.join("",Collections.nCopies(64,"a"));
        ContactChat.Client client=new ContactChat.Client(new ContactChat.Scope(space,sender,recipient,circle),
            (path,body)->{throw new AssertionError("prepare should be offline");});
        ContactChat.Pending encrypted=client.prepare(place);
        check(!encrypted.cipher.contains("31.230400")&&!encrypted.cipher.contains("人民广场"));
        byte[] clear=ContactChat.open(ContactChat.Kind.CHAT,circle,space,sender,encrypted.id,0,encrypted.cipher);
        check(place.equals(new JSONObject(new String(clear,java.nio.charset.StandardCharsets.UTF_8)).getString("text")));
        check(ChatLocation.parse(ContactChat.splitQuote(ContactChat.quoted(place,"Earlier text")).body)!=null);
        System.out.println("PASS: chat place wire, bounds, Unicode and AES-GCM envelope");
    }
}
