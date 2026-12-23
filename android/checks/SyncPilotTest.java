package app.betweenus.diary;

public final class SyncPilotTest {
    private static int checks;
    private interface Op { void run() throws Exception; }
    private static void check(boolean b){ if(!b)throw new AssertionError(); checks++; }
    private static void reject(Op run) throws Exception {
        try{run.run();throw new AssertionError("expected rejection");}catch(IllegalArgumentException expected){checks++;}
    }
    public static void main(String[] ignored) throws Exception {
        String host="https://sample.couple.workers.dev", a="aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
        check(SyncPilot.endpoint("  "+host+"/ ").equals(host));
        check("系统 DNS 暂时无法解析同步地址。请稍后重试或切换网络。".equals(SyncPilot.connectionMessage(new java.net.UnknownHostException("secret"))));
        check("连接同步服务器超时。请稍后重试或切换网络。".equals(SyncPilot.connectionMessage(new java.net.SocketTimeoutException("secret"))));
        check("当前网络无法连接同步服务器。".equals(SyncPilot.connectionMessage(new java.net.ConnectException("secret"))));
        check("无法验证同步服务器的安全连接。".equals(SyncPilot.connectionMessage(new javax.net.ssl.SSLHandshakeException("secret"))));
        check("同步服务暂不可用，请稍后再试。".equals(SyncPilot.connectionMessage(new SyncPilot.Problem(503,"setup_required"))));
        check(SyncPilot.connectionMessage(new SyncPilot.Problem(403,"pair_required"))==null);
        check(SyncPilot.connectionMessage(new java.io.IOException("private file"))==null);
        for(String v:new String[]{"http://sample.couple.workers.dev",host+"/x",host+"?x=1",host+"#note",host+":443",
              host+"@example.com","https://workers.dev","https://sample.couple.workers.dev.example.com","https://sample..workers.dev"}) reject(()->SyncPilot.endpoint(v));
        check(SyncPilot.endpoint(SyncPilot.DEDICATED+"/").equals(SyncPilot.DEDICATED));
        reject(()->SyncPilot.endpoint(SyncPilot.DEDICATED+".example.com"));
        reject(()->SyncPilot.endpoint(SyncPilot.DEDICATED+"/api/health"));
        reject(()->SyncPilot.key("too short"));
        check(SyncPilot.key(a).equals(a));
        check(SyncPilot.scope(host,"a",a).length()==64);
        check(!SyncPilot.scope(host,"a",a).equals(SyncPilot.scope(host,"b",a)));
        check(!SyncPilot.scope(host,"a",a).equals(SyncPilot.scope("https://other.couple.workers.dev","a",a)));
        check(!SyncPilot.scope(host,"a",a).equals(SyncPilot.scope(host,"a",a.replace('a','b'))));
        org.json.JSONObject row=SyncPilot.record(null,0,1,1,"2028-02-29",false);
        check(row.length()==6 && row.getString("title").equals("测试：周末电影")&&row.getString("kind").equals("plan"));
        check(SyncPilot.record(row.getString("id"),1,1,1,"",true).length()==3);
        reject(()->SyncPilot.record(null,0,0,0,"2026-02-29",false));
        reject(()->SyncPilot.record(null,0,0,0,"2026-11-31",false));
        reject(()->SyncPilot.record(null,0,0,4,"2026-12-11",false));
        reject(()->SyncPilot.record(null,0,0,0,"2026-12-11",true));
        reject(()->SyncPilot.record("other",1,0,0,"2026-12-11",false));
        SyncPilot.checkHealth(new org.json.JSONObject("{\"ok\":true,\"mode\":\"synthetic-only\",\"version\":2,\"ready\":true}"));checks++;
        try{SyncPilot.checkHealth(new org.json.JSONObject("{\"ok\":true}"));throw new AssertionError();}
        catch(SyncPilot.Problem expected){check(expected.code.equals("unexpected_response"));}
        check(SyncPilot.diagnostic(403,"abcdabcdef567890-HKG","1010","edge",null,"text/html","").contains("Cloudflare 错误 1010"));
        check(SyncPilot.diagnostic(403,"abcdabcdef567890-HKG",null,null,"challenge","text/html","contains private-data").contains("Cloudflare 验证页"));
        String d=SyncPilot.diagnostic(403,"private-data","bad-private-value","private-data",null,"text/private-data","private-data");
        check(d.contains("未识别拦截来源")&&!d.contains("private-data"));
        check(SyncPilot.diagnostic(403,"abcdabcdef567890-HKG",null,null,null,"text/html","").contains("拦截来源未确认"));
        check(SyncPilot.diagnostic(403,null,null,null,null,"text/plain","error code: 1010").contains("错误 1010"));
        System.out.println("PASS: "+checks+" sync protocol checks");
    }
}
