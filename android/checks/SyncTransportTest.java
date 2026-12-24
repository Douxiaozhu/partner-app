package app.betweenus.diary;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.URL;
import java.net.URLStreamHandler;
import java.nio.charset.StandardCharsets;
import java.security.cert.Certificate;
import java.util.Set;
import java.util.ArrayDeque;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLHandshakeException;
import org.json.JSONObject;

/** Run in its own JVM. Each expected URL may be opened exactly once. */
public final class SyncTransportTest {
    private static final String ORIGIN="https://partner-sync.shidoudou.ccwu.cc";
    private static final String ACCOUNT="/v5/password/health";
    private static final String PRIVATE="private-gateway-payload";
    private static final String TOKEN="a".repeat(64),SPACE="11111111-1111-4111-8111-111111111111";
    private static final String LOGIN="/v5/login",MEDIA="/v6/contact/media/";
    private static final String CONTACT=SyncPilot.CONTACT_PREFERRED_ORIGIN==null?ORIGIN:SyncPilot.CONTACT_PREFERRED_ORIGIN;
    private static final String OTHER=CONTACT.equals(ORIGIN)?"https://sync2.shidoudou.ccwu.cc":ORIGIN;
    private static final String CONTACT_HEALTH="/v6/contact/health",CHAT="/v6/contact/chat/send";
    private static final ArrayDeque<Fake> pending=new ArrayDeque<>();
    private static Fake expected;
    private static void check(boolean ok){if(!ok)throw new AssertionError();}

    private static final class Fake extends HttpsURLConnection {
        final int status;
        final String body,verb;
        boolean opened,requested,closed;
        IOException beforeOutput,afterOutput;
        ByteArrayOutputStream written;
        Fake(String path,int status,String body)throws Exception{
            this(ORIGIN,path,"GET",status,body);
        }
        Fake(String origin,String path,String verb,int status,String body)throws Exception{
            super(new URL(origin+path));
            this.status=status;this.body=body;this.verb=verb;
            pending.add(this);
        }
        void verify(){
            check(opened&&closed);
            if(beforeOutput!=null)check(!requested&&written==null);
            else check(requested&&("GET".equals(verb)?written==null:written!=null&&written.size()>0));
        }
        @Override public int getResponseCode()throws IOException{
            check(!requested&&verb.equals(getRequestMethod())&&getDoOutput()!=verb.equals("GET"));
            check(!getInstanceFollowRedirects()&&!getUseCaches());
            String path=getURL().getPath();
            boolean media=path.startsWith(MEDIA);
            check(getConnectTimeout()==10000&&getReadTimeout()==(media?15000:12000));
            if(path.endsWith("/health")){
                check(getRequestProperties().keySet().equals(Set.of("User-Agent","Accept","Cache-Control")));
                check("application/json".equals(getRequestProperty("Accept")));
            }
            if(path.startsWith("/v5/"))check(getRequestProperty("Authorization")==null);
            if((path.startsWith("/v6/")&&!path.equals(CONTACT_HEALTH))||path.startsWith("/v4/journal/")||path.equals("/v3/join"))
                check(("Bearer "+TOKEN).equals(getRequestProperty("Authorization")));
            if(media)check(SPACE.equals(getRequestProperty("X-Partner-Space")));
            requested=true;
            if(afterOutput!=null)throw afterOutput;
            if(status==0)throw new SocketTimeoutException(PRIVATE);
            return status;
        }
        @Override public String getHeaderField(String name){
            return status==302&&"Location".equalsIgnoreCase(name)?"https://redirect.invalid/"+PRIVATE:null;
        }
        @Override public String getContentType(){return body.startsWith("{")?"application/json; charset=utf-8":"text/html";}
        @Override public InputStream getInputStream(){check(status==200);return stream();}
        @Override public InputStream getErrorStream(){check(status>=400);return stream();}
        private InputStream stream(){return new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8));}
        @Override public OutputStream getOutputStream()throws IOException{
            check(!"GET".equals(verb)&&verb.equals(getRequestMethod())&&getDoOutput()&&written==null);
            if(beforeOutput!=null)throw beforeOutput;
            return written=new ByteArrayOutputStream();
        }
        @Override public void disconnect(){closed=true;}
        @Override public void connect(){}
        @Override public boolean usingProxy(){return false;}
        @Override public Certificate[] getLocalCertificates(){return null;}
        @Override public Certificate[] getServerCertificates(){return null;}
        @Override public String getCipherSuite(){return null;}
    }
    interface Work { void run()throws Exception; }
    private static void failsOnce(Work action,IOException failure)throws Exception{
        try{action.run();throw new AssertionError();}catch(IOException e){check(e==failure);}
        check(pending.isEmpty());
    }
    private static void writeBoundaries()throws Exception{
        for(IOException failure:new IOException[]{new SocketTimeoutException(),new UnknownHostException(),new SocketException()}){
            Fake login=new Fake(ORIGIN,LOGIN,"POST",200,"{}");
            login.afterOutput=failure;
            failsOnce(()->SyncPilot.passwordLogin("123456",TOKEN),failure);
            check(login.written.size()>0);
            Fake upload=new Fake(CONTACT,MEDIA+SPACE,"POST",200,"{}");
            upload.afterOutput=failure;
            ContactMediaTransport media=new ContactMediaTransport(SPACE,TOKEN,()->{},()->true);
            failsOnce(()->media.request("POST","media/"+SPACE,new byte[40],128),failure);
            check(upload.written.size()==40);
        }
        for(IOException failure:new IOException[]{new SocketTimeoutException(),new SocketException(),new SSLHandshakeException("private")}){
            Fake login=new Fake(ORIGIN,LOGIN,"POST",200,"{}");
            login.beforeOutput=failure;
            failsOnce(()->SyncPilot.passwordLogin("123456",TOKEN),failure);
        }
    }
    private static void coldRegistration(String backup)throws Exception{
        check(SyncPilot.usingBackup()==(backup!=null));
        if(backup!=null){
            // A service rejection is terminal, even before a new-account request.
            new Fake(backup,ACCOUNT,"GET",429,"{\"error\":\"slow_down\"}");
            try{SyncPilot.registerAccount("Test","123456",TOKEN,"b".repeat(32),TOKEN);throw new AssertionError();}
            catch(SyncPilot.Problem limited){check(limited.status==429);}
            new Fake(backup,ACCOUNT,"GET",200,"{\"ready\":true,\"iterations\":600000}");
        }
        String chosen=backup==null?ORIGIN:backup;
        new Fake(chosen,"/v5/register","POST",200,"{}");
        SyncPilot.registerAccount("Test","123456",TOKEN,"b".repeat(32),TOKEN);
        check(SyncPilot.usingBackup()==(backup!=null));
        new Fake(chosen,"/v3/login","POST",200,"{}");
        SyncPilot.sharedCall("login",new JSONObject(),null);
        if(backup!=null){
            new Fake(backup,ACCOUNT,"GET",0,PRIVATE);
            new Fake(ACCOUNT,200,"{\"ready\":true,\"iterations\":600000}");
            SyncPilot.checkService(SyncConnection.Service.ACCOUNT);
        }
        check(!SyncPilot.usingBackup());
    }
    private static void coldContact()throws Exception{
        boolean prior=SyncPilot.usingBackup();
        check(!CONTACT.equals(SyncPilot.BACKUP_ORIGIN));
        for(String invalid:new String[]{"{\"ok\":true,\"version\":1,\"readReceipts\":\"true\"}",
                "{\"ok\":false,\"version\":1,\"readReceipts\":true}",
                "{\"ok\":true,\"version\":2,\"readReceipts\":true}"}){
            new Fake(CONTACT,CONTACT_HEALTH,"GET",200,invalid);
            try{SyncPilot.contact("status",new JSONObject(),TOKEN);throw new AssertionError();}
            catch(SyncPilot.Problem p){check(p.status==200&&"unexpected_response".equals(p.code));}
        }
        new Fake(CONTACT,CONTACT_HEALTH,"GET",429,"{\"error\":\"slow_down\"}");
        try{SyncPilot.contact("status",new JSONObject(),TOKEN);throw new AssertionError();}
        catch(SyncPilot.Problem p){check(p.status==429);}
        SSLHandshakeException cert=new SSLHandshakeException("private");
        cert.initCause(new java.security.cert.CertificateException("private"));
        new Fake(CONTACT,CONTACT_HEALTH,"GET",200,"{}").afterOutput=cert;
        failsOnce(()->SyncPilot.contact("status",new JSONObject(),TOKEN),cert);
        // A reset in the initial TLS handshake selects the alternate contact domain without replaying the status POST.
        SSLHandshakeException lost=new SSLHandshakeException("private");
        lost.initCause(new SocketException());
        new Fake(CONTACT,CONTACT_HEALTH,"GET",200,"{}").afterOutput=lost;
        new Fake(OTHER,CONTACT_HEALTH,"GET",200,"{\"ok\":true,\"version\":1,\"readReceipts\":false}");
        new Fake(OTHER,"/v6/contact/status","POST",200,"{}");
        SyncPilot.contact("status",new JSONObject(),TOKEN);
        new Fake(OTHER,CHAT,"POST",200,"{}");
        SyncPilot.contact("chat/send",new JSONObject(),TOKEN);
        ContactMediaTransport media=new ContactMediaTransport(SPACE,TOKEN,()->{},()->true);
        new Fake(OTHER,MEDIA+"capabilities","GET",0,PRIVATE);
        new Fake(CONTACT,MEDIA+"capabilities","GET",200,"{}");
        media.request("GET","media/capabilities",null,128);
        check(SyncPilot.usingBackup()==prior);
    }
    private static void independentContact()throws Exception{
        boolean prior=SyncPilot.usingBackup();
        ContactMediaTransport media=new ContactMediaTransport(SPACE,TOKEN,()->{},()->true);
        new Fake(CONTACT,CHAT,"POST",200,"{}");
        SyncPilot.contact("chat/send",new JSONObject(),TOKEN);
        check(SyncPilot.usingBackup()==prior);
        new Fake(CONTACT,MEDIA+"capabilities","GET",0,PRIVATE);
        new Fake(OTHER,MEDIA+"capabilities","GET",200,"{}");
        media.request("GET","media/capabilities",null,128);
        new Fake(OTHER,MEDIA+SPACE,"POST",200,"{}");
        media.request("POST","media/"+SPACE,new byte[40],128);
        check(SyncPilot.usingBackup()==prior);
        IOException lost=new SocketTimeoutException();
        new Fake(OTHER,CHAT,"POST",200,"{}").afterOutput=lost;
        failsOnce(()->SyncPilot.contact("chat/send",new JSONObject(),TOKEN),lost);
        new Fake(OTHER,CHAT,"POST",200,"{}").beforeOutput=new UnknownHostException();
        new Fake(CONTACT,CHAT,"POST",200,"{}");
        SyncPilot.contact("chat/send",new JSONObject(),TOKEN);
        new Fake(CONTACT,MEDIA+SPACE,"GET",200,"{}").afterOutput=new UnknownHostException();
        new Fake(OTHER,MEDIA+SPACE,"GET",200,"{}");
        check(media.request("GET","media/"+SPACE,null,128).status==200);
        new Fake(OTHER,MEDIA+SPACE,"POST",200,"{}").beforeOutput=new UnknownHostException();
        new Fake(CONTACT,MEDIA+SPACE,"POST",200,"{}");
        media.request("POST","media/"+SPACE,new byte[40],128);
        check(SyncPilot.usingBackup()==prior);
    }
    private static void twoOrigins(String backup)throws Exception{
        String salt="/v5/password/salt?accountNumber=123456";
        new Fake(salt,0,PRIVATE);
        new Fake(backup,salt,"GET",200,"{\"salt\":\""+"b".repeat(32)+"\"}");
        check("b".repeat(32).equals(SyncPilot.passwordSalt("123456"))&&SyncPilot.usingBackup());
        new Fake(backup,LOGIN,"POST",200,"{}");
        SyncPilot.passwordLogin("123456",TOKEN);
        new Fake("/api/health",200,"{}");
        SyncPilot.call(ORIGIN,"health",null,null);
        String synthetic="https://custom.sample.workers.dev";
        new Fake(synthetic,"/api/health","GET",200,"{}");
        SyncPilot.call(synthetic,"health",null,null);
        check(SyncPilot.usingBackup());
        new Fake(backup,"/v4/journal/status","GET",200,"{}");
        SyncPilot.journalStatus(TOKEN);
        independentContact();
        new Fake(backup,"/v3/join","POST",200,"{}").beforeOutput=new UnknownHostException();
        new Fake(ORIGIN,"/v3/join","POST",200,"{}");
        SyncPilot.sharedCall("join",new JSONObject(),TOKEN);
        check(!SyncPilot.usingBackup());
        independentContact();
        new Fake(ACCOUNT,0,PRIVATE);
        new Fake(backup,ACCOUNT,"GET",200,"{\"ready\":true,\"iterations\":600000}");
        new Fake(backup,"/v3/health","GET",200,"{\"ok\":true,\"ready\":true,\"version\":3,\"mode\":\"partner-shared\"}");
        new Fake(backup,"/v4/health","GET",200,"{\"ok\":true,\"ready\":true,\"version\":4}");
        String report=SyncConnection.report("zh-Hans",SyncPilot::checkService);
        check(report.contains("已重试一次")&&report.contains("服务可达")&&SyncPilot.usingBackup());
        new Fake(backup,ACCOUNT,"GET",0,PRIVATE);
        new Fake(ACCOUNT,200,"{\"ready\":true,\"iterations\":600000}");
        SyncPilot.checkService(SyncConnection.Service.ACCOUNT);
        check(!SyncPilot.usingBackup());
        IOException suspended=new IOException("suspended");
        int[] gates={0};
        ContactMediaTransport stopped=new ContactMediaTransport(SPACE,TOKEN,()->{if(++gates[0]==2)throw suspended;},()->true);
        new Fake(CONTACT,MEDIA+"capabilities","GET",0,PRIVATE);
        failsOnce(()->stopped.request("GET","media/capabilities",null,128),suspended);
    }

    private static void rejected(int status,String body,String code,String message)throws Exception{
        new Fake(ACCOUNT,status,body);
        try{SyncPilot.checkService(SyncConnection.Service.ACCOUNT);throw new AssertionError();}
        catch(SyncPilot.Problem p){
            String text=SyncPilot.explain("zh-Hans",p);
            check(p.status==status&&code.equals(p.code)&&text.contains(message));
            check(p.endsJournalSession()=="login_required".equals(code));
            check(!text.contains(PRIVATE)&&!p.diagnostic.contains(PRIVATE));
        }
    }

    public static void main(String[] args)throws Exception{
        URL.setURLStreamHandlerFactory(protocol->switch(protocol){
            case "http","https" -> new URLStreamHandler(){
                @Override protected Fake openConnection(URL url){
                    if(expected!=null)expected.verify();
                    check(!pending.isEmpty());
                    expected=pending.remove();
                    if(url.getPath().startsWith("/v6/"))
                        check(url.toExternalForm().startsWith(OTHER+"/")||url.toExternalForm().startsWith(CONTACT+"/"));
                    else check(CONTACT.equals(ORIGIN)||!url.toExternalForm().startsWith(CONTACT+"/"));
                    check(!expected.opened&&url.toExternalForm().equals(expected.getURL().toExternalForm()));
                    expected.opened=true;
                    return expected;
                }
            };
            default -> null;
        });
        // Even a successful v6 failover must not suppress the initial v5 probe.
        coldContact();
        coldRegistration(SyncPilot.BACKUP_ORIGIN);
        new Fake(ACCOUNT,200,"{\"ready\":true,\"iterations\":600000}");
        check(SyncConnection.Service.ACCOUNT.ready(SyncPilot.checkService(SyncConnection.Service.ACCOUNT)));
        new Fake("/v3/health",200,"{\"ok\":true,\"ready\":true,\"version\":3,\"mode\":\"partner-shared\"}");
        check(SyncConnection.Service.BINDING.ready(SyncPilot.checkService(SyncConnection.Service.BINDING)));
        new Fake("/v4/health",200,"{\"ok\":true,\"ready\":true,\"version\":4}");
        check(SyncConnection.Service.JOURNAL.ready(SyncPilot.checkService(SyncConnection.Service.JOURNAL)));
        rejected(302,PRIVATE,"unexpected_response","HTTP 302");
        rejected(401,"<html>"+PRIVATE+"</html>","unexpected_response","HTTP 401");
        rejected(401,"{\"error\":\"login_required\"}","login_required","登录已失效");
        rejected(403,"{\"error\":null,\"code\":1010,\"ray_id\":\""+PRIVATE+"\"}","unexpected_response","1010");
        for(int status:new int[]{429,0}){
            new Fake(ACCOUNT,status,PRIVATE);
            if(status==0&&SyncPilot.BACKUP_ORIGIN!=null)new Fake(SyncPilot.BACKUP_ORIGIN,ACCOUNT,"GET",0,PRIVATE);
            String report=SyncConnection.report("zh-Hans",SyncPilot::checkService);
            check(report.contains(status==429?"操作太频繁":"超时")&&report.contains("未检查")&&!report.contains(PRIVATE));
        }
        writeBoundaries();
        if(SyncPilot.BACKUP_ORIGIN!=null)twoOrigins(SyncPilot.BACKUP_ORIGIN);
        else{
            IOException dns=new UnknownHostException();
            new Fake(ORIGIN,LOGIN,"POST",200,"{}").beforeOutput=dns;
            failsOnce(()->SyncPilot.passwordLogin("123456",TOKEN),dns);
        }
        expected.verify();check(pending.isEmpty());
        System.out.println("PASS: offline HTTPS targets, anonymous probes, isolated v6 contact/media fallback, no write replay, Pages enabled="+
            (SyncPilot.BACKUP_ORIGIN!=null)+", direct contact asset="+(SyncPilot.CONTACT_PREFERRED_ORIGIN!=null));
    }
}
