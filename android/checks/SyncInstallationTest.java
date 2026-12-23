package app.betweenus.diary;

import java.io.ByteArrayInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Runs in its own JVM, before any access initializes the outer SyncPilot class. */
public final class SyncInstallationTest {
    private static final String BASE="https://partner-contact-direct";
    private static final String HOST=BASE+".pages.dev";
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    private static SyncPilot.Installation.Assets asset(String contents){
        return name->{
            check("partner-contact-production.txt".equals(name));
            return new ByteArrayInputStream(contents.getBytes(StandardCharsets.UTF_8));
        };
    }
    public static void main(String[] args)throws Exception{
        String longest=BASE+"-"+"a9".repeat(20)+".pages.dev";
        for(String valid:new String[]{HOST,BASE+"-1.pages.dev",longest})
            check(valid.equals(SyncPilot.Installation.read(asset(valid))));
        for(String invalid:new String[]{""," "+HOST,HOST+" ",HOST+"\n",HOST+"\r\n",HOST+"\t",HOST+"\0",
                "\ufeff"+HOST,HOST+"/",HOST+"/v6/contact",HOST+":443",HOST+"#a",HOST+"?n=1",
                HOST+".",HOST+".other",HOST+"@other",HOST.replace("https://","http://"),HOST.replace("//","//user@"),
                BASE+"-.pages.dev",BASE+"-A.pages.dev",BASE+"-a-b.pages.dev",BASE+"-a_1.pages.dev",
                BASE+"-é.pages.dev",BASE+"-"+"a".repeat(41)+".pages.dev","https://partner-shared-space.pages.dev",
                "https://sync2.shidoudou.ccwu.cc","https://partner-contact-directxpages.dev"})
            check(SyncPilot.Installation.read(asset(invalid))==null);
        check(SyncPilot.Installation.read(name->{throw new FileNotFoundException();})==null);
        check(SyncPilot.Installation.read(name->{throw new SecurityException();})==null);
        check(SyncPilot.Installation.read(name->new InputStream(){
            int pos;
            public int read()throws IOException{
                if(pos==HOST.length())throw new IOException();
                return HOST.charAt(pos++);
            }
        })==null);
        int[] consumed={0};
        check(SyncPilot.Installation.read(name->new InputStream(){
            public int read(){check(++consumed[0]<=82);return 'a';}
        })==null);
        SyncPilot.Installation.load(name->java.nio.file.Files.newInputStream(java.nio.file.Paths.get("app/src/main/assets",name)));
        SyncPilot.Installation.load(name->{throw new AssertionError("configuration must be immutable");});
        check(HOST.equals(SyncPilot.CONTACT_PREFERRED_ORIGIN));
        SyncPilot.Installation.load(asset(longest));
        check(HOST.equals(SyncPilot.CONTACT_PREFERRED_ORIGIN));
        System.out.println("PASS bounded, exact signed contact asset and one-time initialization");
        // The harness opens only its in-memory fake HTTPS connections. Its
        // standalone JVM invocation separately exercises the absent-asset build.
        SyncTransportTest.main(new String[0]);
    }
}
