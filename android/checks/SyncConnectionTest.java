package app.betweenus.diary;

import java.io.IOException;
import java.net.*;
import javax.net.ssl.SSLHandshakeException;
import org.json.JSONObject;

public final class SyncConnectionTest {
    private static void check(boolean condition){ if(!condition)throw new AssertionError(); }

    private static JSONObject healthy(SyncConnection.Service service) throws Exception {
        switch(service){
            case BINDING:return new JSONObject("{\"ok\":true,\"ready\":true,\"version\":3,\"mode\":\"partner-shared\"}");
            case JOURNAL:return new JSONObject("{\"ok\":true,\"ready\":true,\"version\":4}");
            default:return new JSONObject("{\"ready\":true,\"iterations\":600000}");
        }
    }
    private static void noRetry(String method,IOException failure) throws Exception {
        int[] calls={0};
        try{
            SyncPilot.send(method,()->{calls[0]++;throw failure;});
            throw new AssertionError();
        }catch(IOException observed){check(observed==failure&&calls[0]==1);}
    }
    public static void main(String[] args) throws Exception {
        StringBuilder routes=new StringBuilder();
        String healthy=SyncConnection.report("zh-Hans",service->{
            routes.append(service.path);
            return healthy(service);
        });
        check(routes.toString().equals("/v5/password/health/v3/health/v4/health"));
        check(healthy.contains("服务可达")&&healthy.split("连接正常",-1).length==4);
        check(healthy.split(" ms",-1).length==4 && !healthy.contains("已重试一次"));
        int[] attempts={0};
        SSLHandshakeException lost=new SSLHandshakeException("private");
        lost.initCause(new SocketException("private"));
        String recovered=SyncConnection.report("zh-Hans",service->{
            if(++attempts[0]==1)throw lost;
            return healthy(service);
        });
        check(attempts[0]==4&&recovered.contains("已重试一次")&&recovered.contains("服务可达")&&!recovered.contains("private"));
        attempts[0]=0;
        String reset=SyncConnection.report("zh-Hans",service->{attempts[0]++;throw new SocketException("private");});
        check(attempts[0]==2&&reset.contains("连接中断")&&reset.contains("未检查")&&!reset.contains("private"));
        noRetry("POST",lost);
        SSLHandshakeException cert=new SSLHandshakeException("private");
        cert.initCause(new java.security.cert.CertificateException("private"));
        noRetry("GET",cert);
        check(!SyncPilot.lostConnection(cert));
        check(!SyncConnection.Service.BINDING.ready(healthy(SyncConnection.Service.BINDING).put("storeFeatures",false)));
        check(!new SyncPilot.Problem(401,"unexpected_response").endsJournalSession());
        check(new SyncPilot.Problem(401,"login_required").endsJournalSession());
        check(new SyncPilot.Problem(409,"space_changed").endsJournalSession());
        for(Exception failure:new Exception[]{new UnknownHostException("private"),new SSLHandshakeException("private"),
                new SocketTimeoutException("private"),new ConnectException("private"),new SyncPilot.Problem(429,"slow_down")}){
            int[] count={0};
            String report=SyncConnection.report("zh-Hans",service->{count[0]++;throw failure;});
            check(count[0]==1 && !report.contains("private") && !report.contains("服务可达") && report.contains("未检查"));
        }
        String partial=SyncConnection.report("zh-Hans",s->s==SyncConnection.Service.ACCOUNT?
            healthy(s).put("ready",false):s==SyncConnection.Service.BINDING?healthy(SyncConnection.Service.JOURNAL):healthy(s));
        check(partial.contains("服务未就绪")&&partial.contains("HTTP 200")&&partial.contains("手帐同步 · 连接正常"));
        String spoofed=SyncConnection.report("zh-Hans",s->healthy(s).put("ready","true"));
        check(!spoofed.contains("服务可达"));
        for(String method:new String[]{"POST","PUT","DELETE"})noRetry(method,new SocketTimeoutException());
        for(IOException terminal:new IOException[]{new SSLHandshakeException("failure"),new SyncPilot.Problem(403,"login_required"),
                new SyncPilot.Problem(429,"slow_down"),new SyncPilot.Problem(500,"setup_required"),new IOException()})
            noRetry("GET",terminal);
        int[] count={0};
        SyncPilot.send("GET",()->{if(++count[0]==1)throw new SocketException("reset");return new JSONObject();});
        check(count[0]==2);
        count[0]=0;
        try{
            SyncPilot.send("GET",()->{count[0]++;throw new UnknownHostException();});
            throw new AssertionError();
        }catch(UnknownHostException expected){check(count[0]==2);}
        Thread.currentThread().interrupt();
        noRetry("GET",new ConnectException());
        check(Thread.interrupted());
        System.out.println("PASS: three public health replies, partial readiness, error redaction and bounded GET-only retries");
    }
}
