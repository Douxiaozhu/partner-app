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
    private static SSLHandshakeException handshake(IOException source){
        SSLHandshakeException failure=new SSLHandshakeException("private");
        failure.initCause(new javax.net.ssl.SSLException(source));
        return failure;
    }
    private static void preferPages()throws Exception{
        long[] now={0};
        SyncPilot.Routes unavailable=new SyncPilot.Routes(false,true,()->now[0]);
        check(!unavailable.usingBackup()&&!unavailable.needsProbe());
        SyncPilot.Routes routes=new SyncPilot.Routes(true,true,()->now[0]);
        check(routes.usingBackup()&&routes.needsProbe());
        check(routes.request("GET",false,route->route.backup&&!route.retry));
        check(routes.usingBackup()&&!routes.needsProbe());
        check(routes.request("GET",false,route->{
            if(route.backup)throw handshake(new SocketException());
            return route.retry;
        }));
        check(!routes.usingBackup()&&!routes.needsProbe());
        now[0]=119_000_000_000L;
        check(routes.request("POST",false,r->!r.backup&&!r.retry));
        now[0]=120_000_000_000L;
        check(routes.usingBackup()&&routes.needsProbe());
        check(routes.request("GET",false,r->r.backup&&!r.retry));
        check(routes.request("GET",false,r->{if(r.backup)throw new UnknownHostException();return r.retry;}));
        check(!routes.usingBackup());
        check(routes.request("GET",false,r->{if(!r.backup)throw new SocketTimeoutException();return r.retry;}));
        check(routes.usingBackup());
    }
    private static void routePolicy()throws Exception{
        long[] now={0};
        SyncPilot.Routes routes=new SyncPilot.Routes(true,()->now[0]);
        int[] calls={0};
        for(IOException failure:new IOException[]{new UnknownHostException(),new SocketException(),new ConnectException(),
                new NoRouteToHostException(),new SocketTimeoutException(),new java.io.EOFException(),
                handshake(new SocketException()),handshake(new java.io.EOFException()),
                handshake(new UnknownHostException()),handshake(new SocketTimeoutException())}){
            calls[0]=0;
            check(!routes.usingBackup());
            boolean used=routes.request("GET",false,route->{
                check(route.retry==(calls[0]++==1));
                if(!route.backup)throw failure;
                return true;
            });
            check(used&&calls[0]==2&&routes.usingBackup());
            now[0]+=119_000_000_000L;
            check(routes.request("POST",false,route->route.backup&&!route.retry));
            now[0]+=1_000_000_000L;
            check(!routes.usingBackup());
        }
        SSLHandshakeException certificate=new SSLHandshakeException("private");
        certificate.initCause(new SocketException("private").initCause(new java.security.cert.CertificateException()));
        check(SyncPilot.lostConnection(handshake(new java.io.EOFException())));
        check("连接同步服务器超时。".equals(SyncPilot.connectionMessage(handshake(new SocketTimeoutException()))));
        check("找不到同步服务器的地址。".equals(SyncPilot.connectionMessage(handshake(new UnknownHostException()))));
        check(!SyncPilot.lostConnection(certificate));
        for(IOException failure:new IOException[]{certificate,handshake(certificate),new SSLHandshakeException("connection reset"),
                handshake(new java.io.InterruptedIOException()),handshake(new javax.net.ssl.SSLPeerUnverifiedException("private")),
                new SyncPilot.Problem(429,"slow_down"),new SyncPilot.Problem(503,"setup_required"),
                new java.io.InterruptedIOException(),new IOException("socket reset")}){
            calls[0]=0;
            try{routes.request("GET",false,r->{calls[0]++;throw failure;});throw new AssertionError();}
            catch(IOException e){check(e==failure&&calls[0]==1);}
        }
        for(String method:new String[]{"POST","PUT"}){
            for(IOException failure:new IOException[]{new SocketTimeoutException(),new SocketException(),new UnknownHostException(),
                    handshake(new SocketException()),handshake(new SocketTimeoutException()),handshake(new UnknownHostException())}){
                calls[0]=0;
                try{routes.request(method,false,r->{calls[0]++;throw failure;});throw new AssertionError();}
                catch(IOException e){check(e==failure&&calls[0]==1);}
            }
        }
        calls[0]=0;
        try{routes.request("GET",false,r->{calls[0]++;throw new ConnectException();});throw new AssertionError();}
        catch(ConnectException e){check(calls[0]==2&&!routes.usingBackup());}
        // Late old success cannot overwrite a newer preference chosen in another request.
        routes.request("GET",false,first->{
            check(!first.backup);
            return routes.request("GET",false,r->{if(!r.backup)throw new UnknownHostException();return true;});
        });
        check(routes.usingBackup());
        check(routes.request("GET",false,r->{if(r.backup)throw new SocketTimeoutException();return r.retry;}));
        check(!routes.usingBackup());
        calls[0]=0;
        try{
            routes.request("GET",false,r->{calls[0]++;Thread.currentThread().interrupt();throw new SocketException();});
            throw new AssertionError();
        }catch(SocketException stop){check(Thread.interrupted()&&calls[0]==1);}
    }
    public static void main(String[] args) throws Exception {
        preferPages();
        routePolicy();
        String withChat=SyncConnection.report("zh-Hans",(service,route)->healthy(service),()->{});
        check(withChat.contains("两人聊天 · 连接正常")&&withChat.contains("服务可达"));
        String chatFailure=SyncConnection.report("zh-Hans",(service,route)->healthy(service),
            ()->{throw new UnknownHostException("private-record");});
        check(!chatFailure.contains("服务可达")&&!chatFailure.contains("private-record"));
        String limitedChat=SyncConnection.report("zh-Hans",(service,route)->{throw new SyncPilot.Problem(429,"slow_down");},
            ()->{throw new AssertionError("probed after rate limit");});
        check(limitedChat.contains("两人聊天 · 未检查"));
        StringBuilder routes=new StringBuilder();
        String healthy=SyncConnection.report("zh-Hans",(service,route)->{
            routes.append(service.path);
            return healthy(service);
        });
        check(routes.toString().equals("/v5/password/health/v3/health/v4/health"));
        check(healthy.contains("服务可达")&&healthy.split("连接正常",-1).length==4);
        check(healthy.split(" ms",-1).length==4 && !healthy.contains("已重试一次"));
        int[] attempts={0};
        SSLHandshakeException lost=new SSLHandshakeException("private");
        lost.initCause(new SocketException("private"));
        String recovered=SyncConnection.report("zh-Hans",(service,route)->{
            if(++attempts[0]==1)throw lost;
            return healthy(service);
        });
        check(attempts[0]==4&&recovered.contains("已重试一次")&&recovered.contains("服务可达")&&!recovered.contains("private"));
        attempts[0]=0;
        String reset=SyncConnection.report("zh-Hans",(service,route)->{attempts[0]++;throw new SocketException("private");});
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
            String report=SyncConnection.report("zh-Hans",(service,route)->{count[0]++;throw failure;});
            boolean alternate=SyncPilot.BACKUP_ORIGIN!=null&&(failure instanceof UnknownHostException||
                failure instanceof SocketTimeoutException||failure instanceof ConnectException);
            check(count[0]==(alternate?2:1) && !report.contains("private") && !report.contains("服务可达") && report.contains("未检查"));
        }
        String partial=SyncConnection.report("zh-Hans",(s,r)->s==SyncConnection.Service.ACCOUNT?
            healthy(s).put("ready",false):s==SyncConnection.Service.BINDING?healthy(SyncConnection.Service.JOURNAL):healthy(s));
        check(partial.contains("服务未就绪")&&partial.contains("HTTP 200")&&partial.contains("手帐同步 · 连接正常"));
        String spoofed=SyncConnection.report("zh-Hans",(s,r)->healthy(s).put("ready","true"));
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
        System.out.println("PASS: three anonymous probes, redaction, bounded fallback, cancellation, lease expiry and primary recovery");
    }
}
