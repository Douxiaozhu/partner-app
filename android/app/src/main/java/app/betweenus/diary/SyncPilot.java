package app.betweenus.diary;

import org.json.JSONObject;
import org.json.JSONException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.UUID;
import javax.net.ssl.HttpsURLConnection;

/** HTTPS transport for the app and synthetic checks. Never resolves a server-supplied URL. */
final class SyncPilot {
    static final String[] TITLES = {"测试：湖边散步","测试：周末电影","测试：下午茶","测试：时间已调整"};
    static final String[] KINDS = {"date","plan"};
    static final String DEDICATED = "https://partner-sync.shidoudou.ccwu.cc";
    // Fixed by the build. Never learned from a login response, redirect or user setting.
    static final String BACKUP_ORIGIN="https://partner-shared-space.pages.dev";
    // The nested class can initialize before SyncPilot. Early access without
    // an installed asset freezes the original routes for this whole process.
    static final class Installation {
        interface Assets { InputStream open(String name) throws IOException; }
        private static boolean frozen;
        private static String preferred;
        private Installation(){}

        static String read(Assets assets) {
            try(InputStream stream=assets.open("partner-contact-production.txt")){
                // The DNS label has a 22-byte prefix, optional dash and up to
                // 40 suffix bytes. Reject every extra byte, including a newline.
                int max="https://".length()+63+".pages.dev".length();
                StringBuilder text=new StringBuilder(max);
                int next;
                while((next=stream.read())!=-1){
                    if(next<33||next>126||text.length()==max)return null;
                    text.append((char)next);
                }
                String origin=text.toString();
                return origin.matches("https://partner-contact-direct(?:-[a-z0-9]{1,40})?[.]pages[.]dev")?origin:null;
            }catch(IOException|RuntimeException missing){return null;}
        }
        static synchronized void load(Assets assets){
            if(frozen)return;
            frozen=true;
            preferred=read(assets);
        }
        private static synchronized String freeze(){frozen=true;return preferred;}
    }
    static final String CONTACT_PREFERRED_ORIGIN=Installation.freeze();
    private static final String HOST = "[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?";
    private static final int RESPONSE_MAX = 1024 * 1024;
    // When configured, prefer the default Pages origin. Keep the original domain
    // as the recovery route, without changing account or on-disk scope identifiers.
    private static final Routes ROUTES=new Routes(validBackup(BACKUP_ORIGIN),true,System::nanoTime);
    private static final String CONTACT_SECONDARY="https://sync2.shidoudou.ccwu.cc";
    private static final boolean CONTACT_DIRECT=validBackup(CONTACT_PREFERRED_ORIGIN)
        && !CONTACT_PREFERRED_ORIGIN.equals(BACKUP_ORIGIN);
    private static final Routes CONTACT_ROUTES=new Routes(true,CONTACT_DIRECT,System::nanoTime,
        CONTACT_DIRECT?CONTACT_PREFERRED_ORIGIN:CONTACT_SECONDARY);

    private static boolean validBackup(String origin) {
        return origin!=null && !origin.equals(DEDICATED) && origin.length()<=261
            && origin.matches("https://"+HOST+"(?:\\."+HOST+")+");
    }
    static boolean usingBackup(){return ROUTES.usingBackup();}
    static void contactNetworkChanged(){CONTACT_ROUTES.recheck();}

    // All mutable state below belongs to one network attempt. Keep the write boundary
    // at getOutputStream: even a failed first write may have reached the server.
    static final class Route {
        final boolean backup, retry;
        private final String host;
        private boolean rejected,refresh;
        private java.net.UnknownHostException beforeBody;
        private Route(boolean backup,boolean retry,String alternate){
            this.backup=backup;this.retry=retry;host=backup?alternate:DEDICATED;
        }
        String origin(){return host;}
        OutputStream output(HttpsURLConnection connection)throws IOException{
            try{return connection.getOutputStream();}
            catch(java.net.UnknownHostException dns){beforeBody=dns;throw dns;}
        }
        int status(HttpsURLConnection connection)throws IOException{
            int code=connection.getResponseCode();
            rejected=code<200||code>=300;
            return code;
        }
    }
    interface Exchange<T> { T run(Route route) throws Exception; }
    static final class Routes {
        private static final long PREFERENCE_NS=120_000_000_000L;
        private final boolean enabled,preferBackup;
        private final String alternateOrigin;
        private final java.util.function.LongSupplier clock;
        private long issued,settled,chosenAt;
        private boolean backup;
        Routes(boolean enabled,java.util.function.LongSupplier clock){this(enabled,false,clock);}
        Routes(boolean enabled,boolean preferBackup,java.util.function.LongSupplier clock){
            this(enabled,preferBackup,clock,BACKUP_ORIGIN);
        }
        private Routes(boolean enabled,boolean preferBackup,java.util.function.LongSupplier clock,String alternateOrigin){
            this.enabled=enabled;this.preferBackup=enabled&&preferBackup;this.clock=clock;
            this.alternateOrigin=alternateOrigin;
        }
        synchronized boolean usingBackup(){
            return enabled&&(needsProbe()?preferBackup:backup);
        }
        synchronized boolean needsProbe(){
            return enabled&&(settled==0||clock.getAsLong()-chosenAt>=PREFERENCE_NS);
        }
        synchronized void recheck(){
            settled=++issued;
            chosenAt=clock.getAsLong()-PREFERENCE_NS;
        }
        private synchronized void selected(long ticket,boolean alternate,boolean refresh){
            // Old in-flight replies cannot undo a more recent routing decision.
            if(ticket<settled)return;
            // Regular polling cannot pin the fallback indefinitely. A deliberate health
            // check or a fresh salt read can renew it for the immediately following write.
            if(alternate==preferBackup||refresh||needsProbe()||alternate!=backup)chosenAt=clock.getAsLong();
            settled=ticket;
            backup=alternate;
        }
        <T> T request(String method,boolean health,Exchange<T> exchange)throws Exception{
            long ticket,start=clock.getAsLong();
            boolean preferred;
            synchronized(this){ticket=++issued;preferred=usingBackup();}
            for(int attempt=0;attempt<2;attempt++){
                if(Thread.currentThread().isInterrupted())throw new java.io.InterruptedIOException();
                Route route=new Route(attempt==0?preferred:enabled&&!preferred,attempt!=0,alternateOrigin);
                try{
                    T value=exchange.run(route);
                    if(!route.rejected&&!Thread.currentThread().isInterrupted())selected(ticket,route.backup,health||route.refresh);
                    return value;
                }catch(IOException e){
                    if(attempt!=0||route.rejected||Thread.currentThread().isInterrupted()||!canRetryRead(e))throw e;
                    if(!"GET".equals(method)&&(!enabled||route.beforeBody!=e))throw e;
                    if(!enabled){
                        // Preserve the single-origin fast reconnect policy when no alternate is configured.
                        if((health&&!lostConnection(e))||clock.getAsLong()-start>3_000_000_000L)throw e;
                        try{Thread.sleep(350);}
                        catch(InterruptedException stop){Thread.currentThread().interrupt();throw e;}
                    }
                }
            }
            throw new AssertionError();
        }
    }
    static <T> T routed(String method,boolean health,Exchange<T> exchange)throws Exception{
        return ROUTES.request(method,health,exchange);
    }
    static <T> T contactRequest(String method,Exchange<T> exchange)throws Exception{
        // Contact status itself is a POST. Resolve a cold route with an anonymous,
        // idempotent read before sending any chat, location or media request body.
        if("POST".equals(method)&&CONTACT_ROUTES.needsProbe())checkContactService();
        return CONTACT_ROUTES.request(method,false,exchange);
    }

    static void checkContactService() throws Exception {
        CONTACT_ROUTES.request("GET",true,route->{
            JSONObject reply=exchange(route,route.origin(),"/v6/contact/health",null,null,"GET");
            if(!Boolean.TRUE.equals(reply.opt("ok"))||!Integer.valueOf(1).equals(reply.opt("version"))
                    ||!(reply.opt("readReceipts") instanceof Boolean))throw new Problem(200,"unexpected_response");
            return reply;
        });
    }

    static String endpoint(String input) {
        String value = input.trim();
        if (value.endsWith("/")) value = value.substring(0,value.length()-1);
        if (!DEDICATED.equals(value) && !value.matches("https://"+HOST+"\\."+HOST+"\\.workers\\.dev"))
            throw new IllegalArgumentException("请输入此版支持的同步专用 HTTPS 地址（不带路径）。");
        return value;
    }
    static String key(String input) {
        String v=input.trim();
        if (!v.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("请输入完整的 64 位口令或密钥。");
        return v;
    }
    static String scope(String host, String slot, String key) throws Exception {
        byte[] digest=MessageDigest.getInstance("SHA-256").digest((host+"\n"+slot+"\n"+key).getBytes(StandardCharsets.UTF_8));
        StringBuilder name=new StringBuilder();
        for(byte b:digest) name.append(Character.forDigit((b&255)>>>4,16)).append(Character.forDigit(b&15,16));
        return name.toString();
    }
    static JSONObject fields(String k,String v,String second,String other) throws JSONException {
        return new JSONObject().put(k,v).put(second,other);
    }
    static JSONObject record(String id,int base,int kind,int title,String day,boolean delete) throws JSONException {
        if(kind<0||kind>=KINDS.length||title<0||title>=TITLES.length) throw new IllegalArgumentException("请选择预设测试内容。");
        if(id!=null&&!id.matches("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}"))
            throw new IllegalArgumentException("记录编号无效。");
        if(base<0||base>10000000||(id==null&&base!=0)||(delete&&base==0)) throw new IllegalArgumentException("记录版本无效。");
        JSONObject r=new JSONObject().put("id",id==null?UUID.randomUUID().toString():id).put("base",base).put("deleted",delete);
        if(!delete) {
            try { if(!day.matches("20[0-9]{2}-[0-9]{2}-[0-9]{2}")||!LocalDate.parse(day).toString().equals(day)) throw new Exception(); }
            catch(Exception invalid){ throw new IllegalArgumentException("请输入有效的日期（yyyy-MM-dd）。"); }
            r.put("kind",KINDS[kind]).put("title",TITLES[title]).put("day",day);
        }
        return r;
    }
    static final class Problem extends IOException {
        final int status; final String code; final String diagnostic;
        Problem(int status,String code){this(status,code,"");}
        Problem(int status,String code,String diagnostic){this.status=status;this.code=code;this.diagnostic=diagnostic;}
        boolean endsJournalSession(){
            return "login_required".equals(code)||"pair_required".equals(code)||"space_changed".equals(code);
        }
    }
    static String diagnostic(int status,String ray,String type,String origin,String mitigated,String contentType,String body){
        boolean challenge="challenge".equalsIgnoreCase(mitigated);
        String cfType=type!=null&&type.matches("[0-9]{3,4}")?type:"";
        if(cfType.isEmpty() && body!=null && body.length()<=8192 &&
            java.util.regex.Pattern.compile("(?i)\\berror(?:\\s+code)?\\s*[:#]?\\s*1010\\b").matcher(body).find())cfType="1010";
        String source=challenge?"Cloudflare 验证页":
            !cfType.isEmpty()?"Cloudflare 错误 "+cfType:
            ray!=null&&ray.matches("[a-fA-F0-9]{8,40}-[A-Z]{3}")?"经过 Cloudflare，拦截来源未确认":"未识别拦截来源";
        String fmt=contentType==null?"未知":
            contentType.toLowerCase(java.util.Locale.ROOT).contains("json")?"JSON":
            contentType.toLowerCase(java.util.Locale.ROOT).contains("html")?"HTML":"其他";
        return "HTTP "+status+" · "+source+" · "+fmt+
            (origin!=null&&origin.matches("[A-Za-z0-9_.-]{1,36}")&&!cfType.isEmpty()?" · "+origin:"")+
            (ray!=null&&ray.matches("[a-fA-F0-9]{8,40}-[A-Z]{3}")?" · Ray "+ray:"");
    }
    private static Problem unexpected(HttpsURLConnection connection,int status,String body){
        return new Problem(status,"unexpected_response",diagnostic(status,connection.getHeaderField("CF-Ray"),
            connection.getHeaderField("CF-Error-Type"),connection.getHeaderField("CF-Error-Origin"),
            connection.getHeaderField("CF-Mitigated"),connection.getContentType(),body));
    }
    static JSONObject call(String host,String path,JSONObject request,String token) throws Exception {
        if(!path.matches("health|register|login|logout|me|pair/invite|pair/join|records")) throw new IllegalArgumentException("未知接口。");
        return transport(host,"/api/"+path,request,token);
    }
    static JSONObject contact(String route,JSONObject request,String token)throws Exception {
        if(!route.matches("status|chat/send|chat/poll|chat/receipts|location/start|location/update|location/stop|location/peer")||request==null||token==null)
            throw new IllegalArgumentException("无效的联系操作。");
        return transport(DEDICATED,"/v6/contact/"+route,request,token);
    }
    static JSONObject sharedCall(String path,JSONObject request,String token) throws Exception {
        if(!path.matches("health|register|login|logout|me|invite|join|cancel_invite|entries|leave|delete_account|block_report")) throw new IllegalArgumentException("未知接口。");
        return transport(DEDICATED,"/v3/"+path,request,token);
    }
    static JSONObject registerAccount(String displayName,String number,String recovery,String salt,String proof) throws Exception {
        return transport(DEDICATED,"/v5/register",new JSONObject().put("displayName",AccountDetails.name(displayName))
            .put("accountNumber",AccountDetails.number(number)).put("key",SharedCipher.key(recovery))
            .put("salt",AccountPassword.salt(salt)).put("proof",SharedCipher.key(proof)),null);
    }
    static String passwordSalt(String number) throws Exception {
        return AccountPassword.salt(transport(DEDICATED,"/v5/password/salt?accountNumber="+AccountDetails.number(number),null,null).getString("salt"));
    }
    static JSONObject passwordLogin(String number,String proof) throws Exception {
        return transport(DEDICATED,"/v5/login",fields("accountNumber",AccountDetails.number(number),"proof",SharedCipher.key(proof)),null);
    }
    static boolean passwordConfigured(String token) throws Exception {
        Object configured=transport(DEDICATED,"/v5/password/status",null,token).opt("configured");
        if(!(configured instanceof Boolean))throw new Problem(200,"unexpected_response");
        return (Boolean)configured;
    }
    static void savePassword(String token,String number,String salt,String proof,String current,String recovery) throws Exception {
        if((current==null)==(recovery==null))throw new IllegalArgumentException("请选择一种验证方式。");
        JSONObject data=new JSONObject().put("accountNumber",AccountDetails.number(number)).put("salt",AccountPassword.salt(salt))
            .put("proof",SharedCipher.key(proof)).put("currentProof",current==null?JSONObject.NULL:SharedCipher.key(current))
            .put("recoveryKey",recovery==null?JSONObject.NULL:SharedCipher.key(recovery));
        if(!Boolean.TRUE.equals(transport(DEDICATED,"/v5/password",data,token,"PUT").opt("configured")))
            throw new Problem(200,"unexpected_response");
    }
    static JSONObject deleteAccountWithPassword(String number,String proof) throws Exception {
        return transport(DEDICATED,"/v5/delete-account",fields("accountNumber",AccountDetails.number(number),"proof",SharedCipher.key(proof))
            .put("confirm",true),null);
    }
    static JSONObject accountProfile(String token) throws Exception {
        return transport(DEDICATED,"/v4/profile",null,token);
    }
    static JSONObject updateAccountProfile(String token,AccountDetails profile) throws Exception {
        return transport(DEDICATED,"/v4/profile",profile.wire(),token,"PUT");
    }
    // Foreground whole-diary sync uses the same HTTPS origin as login and binding.
    static JSONObject journalStatus(String token) throws Exception {
        return transport(DEDICATED,"/v4/journal/status",null,token);
    }
    static JSONObject journalConsent(String token,String space) throws Exception {
        return transport(DEDICATED,"/v4/journal/consent",DiaryModel.object("space",journalScope(space)),token);
    }
    static JSONObject journalFinishImport(String token,String space) throws Exception {
        return transport(DEDICATED,"/v4/journal/finish_import",DiaryModel.object("space",journalScope(space)),token);
    }
    static JSONObject journalPull(String token,String space,long after) throws Exception {
        if(after<0||after>999999999999999L)throw new IllegalArgumentException();
        return transport(DEDICATED,"/v4/journal/pull?space="+journalScope(space)+"&after="+after,null,token);
    }
    static JSONObject journalPush(String token,String space,String id,int base,String cipher,boolean deleted) throws Exception {
        if(!SharedCipher.key(id).equals(id)||base<0||base>=1000000000||(deleted&&base==0)||
           !cipher.matches("[A-Za-z0-9_-]{39,250000}"))throw new IllegalArgumentException();
        return transport(DEDICATED,"/v4/journal/push",DiaryModel.object("space",journalScope(space),"id",id,"base",base,"cipher",cipher,"deleted",deleted),token);
    }
    private static String journalScope(String space) {
        if(!SharedCipher.isID(space))throw new IllegalArgumentException();
        return space;
    }
    private static JSONObject transport(String host,String path,JSONObject request,String token) throws Exception {
        return transport(host,path,request,token,request==null?"GET":"POST");
    }
    private static JSONObject transport(String host,String path,JSONObject request,String token,String method) throws Exception {
        if(DEDICATED.equals(host)&&path.startsWith("/v6/contact/"))
            return contactRequest(method,route->exchange(route,route.origin(),path,request,token,method));
        if(DEDICATED.equals(host)&&(path.startsWith("/v3/")||path.startsWith("/v4/")||path.startsWith("/v5/"))){
            // Registration and recovery login may start with a write, unlike password
            // login which always reads its salt first. Choose a route without credentials.
            if(request!=null&&ROUTES.needsProbe()&&("/v5/register".equals(path)||"/v3/login".equals(path)||"/v3/register".equals(path))){
                SyncConnection.Service service=path.startsWith("/v5/")?SyncConnection.Service.ACCOUNT:SyncConnection.Service.BINDING;
                if(!service.ready(checkService(service)))throw new Problem(503,"setup_required");
            }
            return routed(method,false,route->{
                route.refresh=path.startsWith("/v5/password/salt?");
                return exchange(route,route.origin(),path,request,token,method);
            });
        }
        // The independent synthetic /api pilot retains its explicit origin and retry policy.
        return send(method,()->exchange(new Route(false,false,null),endpoint(host),path,request,token,method));
    }
    interface Attempt { JSONObject run() throws Exception; }

    // A pooled connection can disappear during a Wi-Fi/mobile handoff. Retry a fast
    // transport failure once on a fresh connection, never a write or an HTTP error.
    static JSONObject send(String method,Attempt attempt) throws Exception {
        long start=System.nanoTime();
        try{return attempt.run();}
        catch(IOException e){
            if(!"GET".equals(method)||Thread.currentThread().isInterrupted()||
               System.nanoTime()-start>3_000_000_000L||!canRetryRead(e))throw e;
            try{Thread.sleep(350);}
            catch(InterruptedException cancelled){Thread.currentThread().interrupt();throw e;}
            return attempt.run();
        }
    }
    static boolean canRetryRead(IOException e) {
        if(e instanceof Problem || certificateOrCancellation(e))return false;
        Throwable cause=transportCause(e);
        return cause instanceof java.net.SocketException || cause instanceof java.net.UnknownHostException
            || cause instanceof java.net.SocketTimeoutException || cause instanceof java.io.EOFException;
    }
    private static boolean certificateOrCancellation(Throwable error){
        for(int i=0;i<12&&error!=null;i++,error=error.getCause()){
            if(error instanceof java.security.GeneralSecurityException||error instanceof javax.net.ssl.SSLPeerUnverifiedException||
                error instanceof InterruptedException||error instanceof java.util.concurrent.CancellationException||
                (error instanceof java.io.InterruptedIOException&&!(error instanceof java.net.SocketTimeoutException)))return true;
        }
        return error!=null;
    }
    // Some Android TLS providers nest socket failures under multiple SSL exceptions.
    // Only use typed causes, never a fragment of a provider's localized error text.
    private static Throwable transportCause(Throwable cause){
        while(cause instanceof javax.net.ssl.SSLException&&cause.getCause()!=null)cause=cause.getCause();
        return cause;
    }
    static boolean lostConnection(Exception failure) {
        if(certificateOrCancellation(failure))return false;
        Throwable cause=transportCause(failure);
        return cause instanceof java.io.EOFException || (cause instanceof java.net.SocketException
            && !(cause instanceof java.net.ConnectException) && !(cause instanceof java.net.NoRouteToHostException));
    }
    static JSONObject checkService(SyncConnection.Service service,Route route) throws Exception {
        // Match the real transport's timeouts. An anonymous probe never carries a session.
        JSONObject response=exchange(route,route.origin(),service.path,null,null,"GET");
        if(!service.ready(response))route.rejected=true;
        return response;
    }
    static JSONObject checkService(SyncConnection.Service service) throws Exception {
        return routed("GET",true,route->checkService(service,route));
    }
    private static JSONObject exchange(Route route,String host,String path,JSONObject request,String token,String method) throws Exception {
        HttpsURLConnection c=(HttpsURLConnection)new URL(host+path).openConnection();
        c.setInstanceFollowRedirects(false);
        c.setUseCaches(false);
        c.setConnectTimeout(10000);
        c.setReadTimeout(12000);
        c.setRequestProperty("User-Agent","PartnerSync-Android/1.0");
        c.setRequestProperty("Accept","application/json");
        c.setRequestProperty("Cache-Control","no-cache");
        if(token!=null)c.setRequestProperty("Authorization","Bearer "+key(token));
        try {
            if(request!=null){
                byte[] bytes=request.toString().getBytes(StandardCharsets.UTF_8);
                c.setRequestMethod(method);
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type","application/json");
                c.setFixedLengthStreamingMode(bytes.length);
                try(OutputStream out=route.output(c)){out.write(bytes);}
            }
            int status=route.status(c);
            if(status>=300&&status<400) throw unexpected(c,status,null);
            InputStream stream=status>=400?c.getErrorStream():c.getInputStream();
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            if(stream!=null)try(InputStream in=stream){
                byte[] b=new byte[8192]; int n;
                while((n=in.read(b))!=-1){if(out.size()+n>RESPONSE_MAX)throw unexpected(c,status,null);out.write(b,0,n);}
            }
            String mime=c.getContentType();
            String body=new String(out.toByteArray(),StandardCharsets.UTF_8);
            if(mime==null||!mime.toLowerCase(java.util.Locale.ROOT).startsWith("application/json")) throw unexpected(c,status,body);
            JSONObject result;
            try { result=new JSONObject(body); }
            catch(JSONException e){throw unexpected(c,status,body);}
            if(status<200||status>=300){
                // Worker rejections use an `error` string, distinct from provider error objects.
                Object code=result.opt("error");
                if(code instanceof String&&((String)code).matches("[a-z][a-z_]{1,35}"))throw new Problem(status,(String)code);
                String cfCode=result.optString("code","");
                if(cfCode.matches("1[0-9]{3}") && result.has("ray_id"))
                    throw new Problem(status,"unexpected_response",diagnostic(status,c.getHeaderField("CF-Ray"),cfCode,
                        c.getHeaderField("CF-Error-Origin"),c.getHeaderField("CF-Mitigated"),mime,null));
                throw unexpected(c,status,body);
            }
            return result;
        } finally { c.disconnect(); }
    }
    static void checkHealth(JSONObject r) throws Problem {
        if(!r.optBoolean("ok")||!"synthetic-only".equals(r.optString("mode"))||r.optInt("version")!=2)
            throw new Problem(200,"unexpected_response");
        if(!r.optBoolean("ready"))throw new Problem(503,"setup_required");
    }
    /** Display categories only: never pass through network exception text. */
    static String connectionMessage(Exception error) {
        Throwable cause=certificateOrCancellation(error)?error:transportCause(error);
        if(cause instanceof java.net.UnknownHostException)return "找不到同步服务器的地址。";
        if(cause instanceof java.net.SocketTimeoutException)return "连接同步服务器超时。";
        if(lostConnection(error))return "连接中断，请切换网络后重试。";
        if(error instanceof javax.net.ssl.SSLException)return "无法验证同步服务器的安全连接。";
        if(error instanceof java.net.SocketException||error instanceof java.io.EOFException)return "当前网络无法连接同步服务器。";
        if(error instanceof Problem){
            int status=((Problem)error).status;
            if(status>=500&&status<=599)return "同步服务暂不可用，请稍后再试。";
        }
        return null;
    }
    static String explain(String language,Exception error) {
        if(!(error instanceof Problem)){
            String network=connectionMessage(error);
            if(network!=null)return LocalCopy.text(language,network);
        }
        if(!(error instanceof Problem))
            return LocalCopy.presentError(language,error,"本次操作没完成，可能是连接超时或本机存储不可用。待发送改动如已保存，可重新登录后重试。");
        Problem p=(Problem)error;
        switch(p.code){
            case "unexpected_response":
                java.util.regex.Matcher code=java.util.regex.Pattern.compile("Cloudflare 错误 ([0-9]{3,4})").matcher(p.diagnostic);
                if(code.find())return LocalCopy.format(language,"Cloudflare 错误 %1$s（HTTP %2$d）。",code.group(1),p.status);
                if(p.diagnostic.contains("Cloudflare 验证页"))
                    return LocalCopy.format(language,"Cloudflare 要求浏览器验证（HTTP %1$d）。",p.status);
                return LocalCopy.format(language,"服务器未返回有效的同步响应（HTTP %1$d）。",p.status);
            default:
                String key=problemKey(p.code);
                return key==null?LocalCopy.format(language,"同步服务未接受操作（HTTP %1$d）。",p.status):LocalCopy.text(language,key);
        }
    }
    private static String problemKey(String code) {
            switch(code){
                case "account_number_taken":return "这个伴侣 ID 已被使用，请换一个号码。";
                case "account_number_locked":return "伴侣 ID 设置后不能修改。请刷新资料后再保存。";
                case "invalid_display_name":return "请填写 1–32 个字符的用户名，不含控制字符。";
                case "invalid_account_number":return "请填写 6–12 位数字的伴侣 ID，开头不能是 0。";
                case "invalid_avatar":return "头像图片无效，请重新选择。";
                case "account_limit":return "暂时无法创建新账号，请稍后重试。";
                case "login_required":return "登录已失效，请重新登录。";
                case "invalid_credentials":return "伴侣 ID 或验证凭据不正确。";
                case "bad_password":case "invalid_password":case "invalid_proof":return "伴侣 ID 或密码不正确。";
                case "password_not_configured":return "此账号尚未设置密码，请用恢复密钥登录后设置。";
                case "invalid_salt":case "password_conflict":return "密码设置未完成，请重新验证后重试。";
                case "pair_required":return "请先和另一半绑定。";
                case "already_bound":return "已经绑定，请刷新。";
                case "own_invite_pending":return "请先撤销自己生成的绑定码，再使用对方的绑定码。";
                case "join_unconfirmed":return "上次绑定结果尚未确认。请刷新绑定状态，或在上次尝试 30 分钟后再换码。";
                case "invalid_invite_or_already_bound":return "绑定码已失效、已使用，或账号已经加入空间。";
                case "edit_conflict":return "对方刚改过这条记录。你的内容没覆盖对方，请刷新对比后再编辑。";
                case "space_limit":return "共同空间已达当前上限。";
                case "slow_down":return "操作太频繁，请稍等片刻。";
                case "bad_login":return "账号或登录密钥不正确。";
                case "invalid_registration":return "注册口令与账号不匹配。";
                case "already_registered":return "该账号已注册，请用原来的登录密钥。";
                case "invalid_invite":return "邀请码不正确、已经使用或已过期。";
                case "already_paired":return "已经绑定，请刷新。";
                case "not_paired":return "请先完成绑定。";
                case "record_conflict":return "对方已改过这条记录。待发送的改动没有覆盖对方的数据；可放弃待发送项后刷新。";
                case "pilot_full":return "试点已达记录上限。";
                case "setup_required":return "同步服务尚未完成配置。";
                default:return null;
            }
    }
}
