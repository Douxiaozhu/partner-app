package app.betweenus.diary;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLStreamHandler;
import java.nio.charset.StandardCharsets;
import java.security.cert.Certificate;
import java.util.Set;
import javax.net.ssl.HttpsURLConnection;

/** Run in its own JVM. Each expected URL may be opened exactly once. */
public final class SyncTransportTest {
    private static final String ORIGIN="https://partner-sync.shidoudou.ccwu.cc";
    private static final String ACCOUNT="/v5/password/health";
    private static final String PRIVATE="private-gateway-payload";
    private static Fake expected;
    private static void check(boolean ok){if(!ok)throw new AssertionError();}

    private static final class Fake extends HttpsURLConnection {
        final int status;
        final String body;
        boolean opened,requested,closed;
        Fake(String path,int status,String body)throws Exception{
            super(new URL(ORIGIN+path));
            this.status=status;this.body=body;
            if(expected!=null)expected.verify();
            expected=this;
        }
        void verify(){check(opened&&requested&&closed);}
        @Override public int getResponseCode()throws SocketTimeoutException{
            check(!requested&&"GET".equals(getRequestMethod())&&!getDoOutput());
            check(!getInstanceFollowRedirects()&&!getUseCaches());
            check(getConnectTimeout()==10000&&getReadTimeout()==12000);
            check(getRequestProperties().keySet().equals(Set.of("User-Agent","Accept","Cache-Control")));
            check("application/json".equals(getRequestProperty("Accept")));
            requested=true;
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
        @Override public OutputStream getOutputStream(){throw new AssertionError("unexpected request body");}
        @Override public void disconnect(){closed=true;}
        @Override public void connect(){}
        @Override public boolean usingProxy(){return false;}
        @Override public Certificate[] getLocalCertificates(){return null;}
        @Override public Certificate[] getServerCertificates(){return null;}
        @Override public String getCipherSuite(){return null;}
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
                    check(!expected.opened&&url.toExternalForm().equals(expected.getURL().toExternalForm()));
                    expected.opened=true;
                    return expected;
                }
            };
            default -> null;
        });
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
            String report=SyncConnection.report("zh-Hans",SyncPilot::checkService);
            check(report.contains(status==429?"操作太频繁":"超时")&&report.contains("未检查")&&!report.contains(PRIVATE));
        }
        expected.verify();
        System.out.println("PASS: offline anonymous HTTPS probes, exact targets, timeouts and redacted gateway failures");
    }
}
