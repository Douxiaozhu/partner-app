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
import java.util.HashMap;
import java.util.concurrent.FutureTask;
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
    static final String SECONDARY="https://sync2.shidoudou.ccwu.cc";
    private static final Routes ROUTES=new Routes(validBackup(BACKUP_ORIGIN),true,System::nanoTime,
        BACKUP_ORIGIN,SECONDARY);
    private static final boolean CONTACT_DIRECT=validBackup(CONTACT_PREFERRED_ORIGIN)
        && !CONTACT_PREFERRED_ORIGIN.equals(BACKUP_ORIGIN);
    private static final Routes CONTACT_ROUTES=new Routes(true,CONTACT_DIRECT,System::nanoTime,
        CONTACT_DIRECT?CONTACT_PREFERRED_ORIGIN:SECONDARY,CONTACT_DIRECT?SECONDARY:null);

    private static boolean validBackup(String origin) {
        return origin!=null && !origin.equals(DEDICATED) && origin.length()<=261
            && origin.matches("https://"+HOST+"(?:\\."+HOST+")+");
    }
    static boolean usingBackup(){return ROUTES.usingBackup();}
    static String accountOrigin(){return ROUTES.preferred();}
    static String contactOrigin(){return CONTACT_ROUTES.preferred();}
    static void networkChanged(){ROUTES.recheck();CONTACT_ROUTES.recheck();}

    // All mutable state below belongs to one network attempt. Keep the write boundary
    // at getOutputStream: even a failed first write may have reached the server.
    static final class Route {
        final boolean backup, retry;
        final int attempt;
        private final int remainingMillis;
        private final String host;
        private boolean rejected,refresh,retryAfter;
        private java.net.UnknownHostException beforeBody;
        private Route(String host,int attempt,int remainingMillis){
            backup=!DEDICATED.equals(host);retry=attempt>0;this.attempt=attempt;
            this.host=host;this.remainingMillis=remainingMillis;
        }
        String origin(){return host;}
        boolean limited(IOException error){
            return retryAfter || error instanceof Problem && ((Problem)error).cooldownSeconds()>0;
        }
        boolean retryable(IOException error){
            if(retryAfter)return false;
            if(error instanceof Problem){
                Problem p=(Problem)error;
                return transientGateway(p.status)&&!"setup_required".equals(p.code)&&!"slow_down".equals(p.code);
            }
            return !rejected&&canRetryRead(error);
        }
        void timeouts(HttpsURLConnection connection,boolean probe,int readMillis){
            // Keep a slow first DNS/TLS hop from stretching three attempts into a minute.
            // A read timeout applies to idle time, not to an entire streaming response.
            // Some mobile networks need 6-9 s just to resolve and establish TLS.
            // The anonymous race has its own overall deadline. Leave time for
            // two ~5s system DNS waits plus the normal TCP/TLS handshake.
            int connect=probe&&remainingMillis>=26_000?16_000:Math.min(10_000,remainingMillis/2);
            connection.setConnectTimeout(connect);
            connection.setReadTimeout(Math.min(probe?10_000:readMillis,remainingMillis-connect));
        }
        OutputStream output(HttpsURLConnection connection)throws IOException{
            try{return connection.getOutputStream();}
            catch(java.net.UnknownHostException dns){beforeBody=dns;throw dns;}
        }
        int status(HttpsURLConnection connection)throws IOException{
            int code=connection.getResponseCode();
            rejected=code<200||code>=300;
            retryAfter=rejected&&connection.getHeaderField("Retry-After")!=null;
            return code;
        }
    }
    interface Exchange<T> { T run(Route route) throws Exception; }
    static final class Routes {
        private static final long PREFERENCE_NS=120_000_000_000L;
        private static final long FAILURE_NS=30_000_000_000L;
        private static final long START_BUDGET_NS=20_000_000_000L;
        private final boolean enabled;
        private final String[] order;
        private final Long[] failedAt,rejectedAt;
        private final java.util.function.LongSupplier clock;
        private long issued,settled,chosenAt;
        private volatile long networkEpoch;
        // Only fixed service names may be keys. Simultaneous callers await the same
        // cold check, including its failure, without holding the routing lock over I/O.
        private final HashMap<String,FutureTask<Void>> warming=new HashMap<>();
        private final HashMap<String,Long> blockedUntil=new HashMap<>();
        private String chosen;
        Routes(boolean enabled,java.util.function.LongSupplier clock){this(enabled,false,clock);}
        Routes(boolean enabled,boolean preferBackup,java.util.function.LongSupplier clock){
            this(enabled,preferBackup,clock,BACKUP_ORIGIN,null);
        }
        Routes(boolean enabled,boolean preferBackup,java.util.function.LongSupplier clock,String alternate,String third){
            this.enabled=enabled;this.clock=clock;
            String first=preferBackup?alternate:DEDICATED,second=preferBackup?DEDICATED:alternate;
            order=!enabled?new String[]{DEDICATED,DEDICATED}:third==null?new String[]{first,second}:new String[]{first,second,third};
            failedAt=new Long[order.length];
            rejectedAt=new Long[order.length];
            chosen=order[0];
        }
        // Return a snapshot for one request. Never hold the routing lock during
        // name resolution or I/O. A working origin stays first during its lease.
        synchronized String[] candidates(){return candidates(false);}
        private String[] candidates(boolean manualHealth){
            if(!enabled)return order.clone();
            long now=clock.getAsLong();
            String first=needsProbe()?null:chosen;
            String[] routes=new String[order.length];
            int count=0,cooling=0;
            int[] deferred=new int[order.length];
            if(first!=null)routes[count++]=first;
            for(int i=0;i<order.length;i++){
                if(order[i].equals(first))continue;
                // A rejected speculative alternative is ineligible for user data.
                if(rejectedAt[i]!=null&&now-rejectedAt[i]<PREFERENCE_NS)continue;
                if(failedAt[i]==null||now-failedAt[i]>=FAILURE_NS){
                    routes[count++]=order[i];
                }else{
                    // Oldest failure first, preserving configured order on ties.
                    int slot=cooling++;
                    while(slot>0&&now-failedAt[deferred[slot-1]]<now-failedAt[i]){
                        deferred[slot]=deferred[slot-1];slot--;
                    }
                    deferred[slot]=i;
                }
            }
            // Automatic recovery stays single-host during an outage. An explicit
            // anonymous check may retest all transport failures: changing a proxy
            // on the same Wi-Fi need not trigger a network callback. Rejected
            // hosts were already excluded above and remain excluded.
            if(count==0&&!manualHealth)return new String[]{order[deferred[0]]};
            for(int i=0;i<cooling;i++)routes[count++]=order[deferred[i]];
            return count==routes.length?routes:java.util.Arrays.copyOf(routes,count);
        }
        synchronized String preferred(){return candidates()[0];}
        synchronized boolean usingBackup(){return !DEDICATED.equals(preferred());}
        synchronized boolean needsProbe(){
            return enabled&&(settled==0||clock.getAsLong()-chosenAt>=PREFERENCE_NS);
        }
        synchronized void recheck(){
            ++networkEpoch;
            warming.clear(); // never clear a server's Retry-After on network changes
            java.util.Arrays.fill(failedAt,null);
            java.util.Arrays.fill(rejectedAt,null);
            settled=++issued;
            chosenAt=clock.getAsLong()-PREFERENCE_NS;
        }
        // Reads can exhaust the budget before the last route gets a chance.
        // Remember each failed hop, including an ambiguous non-replayable write.
        private synchronized void rejected(long ticket,String origin){
            if(ticket<settled)return;
            for(int i=0;i<order.length;i++)if(order[i].equals(origin))rejectedAt[i]=clock.getAsLong();
        }
        private synchronized void failed(long ticket,String origin){
            if(ticket<settled)return;
            settled=ticket;
            long now=clock.getAsLong();
            chosenAt=now-PREFERENCE_NS;
            for(int i=0;i<order.length;i++)if(order[i].equals(origin))failedAt[i]=now;
        }
        private synchronized void selected(long ticket,String origin,boolean refresh){
            // Old in-flight replies cannot undo a more recent routing decision.
            if(ticket<settled)return;
            for(int i=0;i<order.length;i++)if(order[i].equals(origin)){
                failedAt[i]=null;
                rejectedAt[i]=null;
            }
            // Regular polling cannot pin the fallback indefinitely. A deliberate health
            // check or a fresh salt read can renew it for the immediately following write.
            if(origin.equals(order[0])||refresh||needsProbe()||!origin.equals(chosen))chosenAt=clock.getAsLong();
            settled=ticket;
            chosen=origin;
        }
        // Only callers with a fixed public health path may use this. The regular
        // request method below remains sequential for every authenticated request.
        JSONObject checkPublic(Exchange<JSONObject> probe,int[] attempts)throws Exception{
            return checkPublic(probe,attempts,null);
        }
        JSONObject checkPublic(Exchange<JSONObject> probe,int[] attempts,String manualScope)throws Exception{
            // A locally blocked tap must not start a fresh Retry-After interval.
            if(manualScope!=null)checkCooldown(manualScope);
            try{return checkPublic(probe,attempts,2_000L,18_000L,manualScope!=null);}
            catch(Problem p){
                if(manualScope!=null)cool(manualScope,p);
                throw p;
            }
        }
        JSONObject checkPublic(Exchange<JSONObject> probe,int[] attempts,long staggerMs,long timeoutMs)throws Exception{
            return checkPublic(probe,attempts,staggerMs,timeoutMs,false);
        }
        private JSONObject checkPublic(Exchange<JSONObject> probe,int[] attempts,long staggerMs,long timeoutMs,boolean manual)throws Exception{
            long ticket,epoch;
            String[] plan;
            synchronized(this){ticket=++issued;epoch=networkEpoch;plan=candidates(manual);}
            Route[] choices=new Route[plan.length];
            for(int i=0;i<plan.length;i++)choices[i]=new Route(plan[i],i,26_000);
            SyncHealthRace.Reply reply=SyncHealthRace.first(choices,probe,(route,denied)->{
                if(denied)rejected(ticket,route.origin());
                else failed(ticket,route.origin());
                if(attempts!=null)attempts[0]=Math.max(attempts[0],route.attempt);
            },()->epoch==networkEpoch,staggerMs,timeoutMs);
            synchronized(this){
                if(epoch!=networkEpoch)throw new java.net.SocketException("network_changed");
                if(attempts!=null)attempts[0]=Math.max(attempts[0],reply.route.attempt);
                if(!reply.route.rejected)selected(ticket,reply.route.origin(),true);
            }
            return reply.body;
        }
        private synchronized void cool(String scope,Problem error){
            int seconds=error.cooldownSeconds();
            if(seconds==0)return;
            long now=clock.getAsLong(),delay=seconds*1_000_000_000L;
            Long until=blockedUntil.get(scope);
            if(until==null||until-now<delay)blockedUntil.put(scope,now+delay);
        }
        private synchronized void checkCooldown(String scope)throws Problem{
            Long until=blockedUntil.get(scope);
            if(until!=null&&until-clock.getAsLong()>0)throw new Problem(429,"slow_down");
        }
        void prepare(String scope,ContactGate probe)throws Exception{
            if(Thread.currentThread().isInterrupted())throw new java.io.InterruptedIOException();
            FutureTask<Void> job;
            boolean lead;
            long epoch;
            synchronized(this){
                checkCooldown(scope);
                if(!needsProbe())return;
                epoch=networkEpoch;
                job=warming.get(scope);
                lead=job==null;
                if(lead){
                    job=new FutureTask<>(()->{
                        if(epoch!=networkEpoch)throw new java.net.SocketException("network_changed");
                        try{probe.check();}
                        catch(Problem p){cool(scope,p);throw p;}
                        return null;
                    });
                    warming.put(scope,job);
                }
            }
            try{
                if(lead)job.run();
                job.get();
                if(epoch!=networkEpoch||needsProbe())throw new java.net.SocketException("network_changed");
            }catch(InterruptedException cancelled){
                Thread.currentThread().interrupt();
                throw new java.io.InterruptedIOException();
            }catch(java.util.concurrent.ExecutionException wrapped){
                Throwable cause=wrapped.getCause();
                if(cause instanceof Exception)throw (Exception)cause;
                if(cause instanceof Error)throw (Error)cause;
                throw new IOException("probe_error",cause);
            }finally{
                if(lead)synchronized(this){if(warming.get(scope)==job)warming.remove(scope);}
            }
        }
        <T> T request(String method,boolean health,Exchange<T> exchange)throws Exception{
            long ticket,start=clock.getAsLong();
            String[] routes;
            synchronized(this){ticket=++issued;routes=candidates();}
            for(int attempt=0;attempt<routes.length;attempt++){
                if(Thread.currentThread().isInterrupted())throw new java.io.InterruptedIOException();
                int remaining=attempt==0?25_000:(int)Math.max(16_000L,(START_BUDGET_NS-(clock.getAsLong()-start))/1_000_000L);
                Route route=new Route(routes[attempt],attempt,remaining);
                try{
                    T value=exchange.run(route);
                    if(!route.rejected&&!Thread.currentThread().isInterrupted())selected(ticket,route.origin(),health||route.refresh);
                    return value;
                }catch(IOException e){
                    if(Thread.currentThread().isInterrupted()||route.retryAfter)throw e;
                    boolean gateway=enabled&&e instanceof Problem&&transientGateway(((Problem)e).status)&&
                        !"setup_required".equals(((Problem)e).code)&&!"slow_down".equals(((Problem)e).code);
                    if(!gateway&&(route.rejected||!canRetryRead(e)))throw e;
                    if(enabled)failed(ticket,route.origin());
                    if(attempt+1>=routes.length||clock.getAsLong()-start>=START_BUDGET_NS)throw e;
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
    static boolean transientGateway(int status){
        return status==502||status==503||status==504||status>=520&&status<=524;
    }
    static <T> T routed(String method,boolean health,Exchange<T> exchange)throws Exception{
        return ROUTES.request(method,health,exchange);
    }
    static <T> T contactRequest(String method,Exchange<T> exchange)throws Exception{
        // Contact status itself is a POST. Resolve a cold route with an anonymous,
        // idempotent read before sending any chat, location or media request body.
        CONTACT_ROUTES.prepare("contact",()->checkContactService(false));
        return CONTACT_ROUTES.request(method,false,exchange);
    }

    static void checkContactService() throws Exception {
        checkContactService(true);
    }
    private static void checkContactService(boolean manual) throws Exception {
        CONTACT_ROUTES.checkPublic(route->{
            JSONObject reply=exchange(route,route.origin(),"/v6/contact/health",null,null,"GET");
            if(!Boolean.TRUE.equals(reply.opt("ok"))||!Integer.valueOf(1).equals(reply.opt("version"))
                    ||!(reply.opt("readReceipts") instanceof Boolean))throw new Problem(200,"unexpected_response");
            return reply;
        },null,manual?"contact":null);
    }

    // A 401 proves reachability of the authorization gate only. An unexpected
    // 200, a browser challenge or a different JSON error must not count as success.
    static String checkMediaGate() throws Exception {
        return CONTACT_ROUTES.request("GET",false,route->{
            checkGate(route,"/v6/contact/media/capabilities");
            return route.origin();
        });
    }
    static String checkBackupGate() throws Exception {
        if(!CONTACT_DIRECT)throw new Problem(503,"setup_required");
        checkGate(new Route(CONTACT_PREFERRED_ORIGIN,0,20_000),"/v1/private/android");
        return CONTACT_PREFERRED_ORIGIN;
    }
    private static void checkGate(Route route,String path) throws Exception {
        try{
            exchange(route,route.origin(),path,null,null,"GET");
        }catch(Problem rejection){
            if(rejection.status==401&&"login_required".equals(rejection.code))return;
            throw rejection;
        }
        throw new Problem(200,"unexpected_response");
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
        private int retrySeconds;
        int cooldownSeconds(){
            return status==429||"slow_down".equals(code)||retrySeconds>0?Math.max(70,retrySeconds):0;
        }
        private void retryAfter(String value){
            if(value==null||status<400)return;
            retrySeconds=70;
            try{
                long seconds=Long.parseLong(value.trim());
                retrySeconds=(int)Math.min(86_400,Math.max(70,seconds));
            }catch(NumberFormatException notSeconds){
                try{
                    long seconds=java.time.ZonedDateTime.parse(value.trim(),java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)
                        .toEpochSecond()-java.time.Instant.now().getEpochSecond();
                    retrySeconds=(int)Math.min(86_400,Math.max(70,seconds));
                }catch(java.time.DateTimeException invalid){/* default interval */}
            }
        }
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
        return contact(route,request,token,()->{});
    }
    interface ContactGate { void check()throws Exception; }
    static JSONObject contact(String route,JSONObject request,String token,ContactGate gate)throws Exception {
        if(!route.matches("status|chat/send|chat/poll|chat/receipts|location/start|location/update|location/stop|location/peer")||request==null||token==null)
            throw new IllegalArgumentException("无效的联系操作。");
        return contactRequest("POST",selected->{
            gate.check(); // A cold route probe or DNS fallback may have outlived the foreground.
            return exchange(selected,selected.origin(),"/v6/contact/"+route,request,token,"POST");
        });
    }
    static JSONObject sharedCall(String path,JSONObject request,String token) throws Exception {
        return sharedCall(path,request,token,()->{});
    }
    static JSONObject sharedCall(String path,JSONObject request,String token,ContactGate gate) throws Exception {
        if(!path.matches("health|register|login|logout|me|invite|join|cancel_invite|entries|leave|delete_account|block_report")) throw new IllegalArgumentException("未知接口。");
        return transport(DEDICATED,"/v3/"+path,request,token,request==null?"GET":"POST",gate);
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
        return journalStatus(token,()->{});
    }
    static JSONObject journalStatus(String token,ContactGate gate) throws Exception {
        return transport(DEDICATED,"/v4/journal/status",null,token,"GET",gate);
    }
    static JSONObject journalConsent(String token,String space) throws Exception {
        return journalConsent(token,space,()->{});
    }
    static JSONObject journalConsent(String token,String space,ContactGate gate) throws Exception {
        return transport(DEDICATED,"/v4/journal/consent",DiaryModel.object("space",journalScope(space)),token,"POST",gate);
    }
    static JSONObject journalFinishImport(String token,String space) throws Exception {
        return journalFinishImport(token,space,()->{});
    }
    static JSONObject journalFinishImport(String token,String space,ContactGate gate) throws Exception {
        return transport(DEDICATED,"/v4/journal/finish_import",DiaryModel.object("space",journalScope(space)),token,"POST",gate);
    }
    static JSONObject journalPull(String token,String space,long after) throws Exception {
        return journalPull(token,space,after,()->{});
    }
    static JSONObject journalPull(String token,String space,long after,ContactGate gate) throws Exception {
        if(after<0||after>999999999999999L)throw new IllegalArgumentException();
        return transport(DEDICATED,"/v4/journal/pull?space="+journalScope(space)+"&after="+after,null,token,"GET",gate);
    }
    static JSONObject journalPush(String token,String space,String id,int base,String cipher,boolean deleted) throws Exception {
        return journalPush(token,space,id,base,cipher,deleted,()->{});
    }
    static JSONObject journalPush(String token,String space,String id,int base,String cipher,boolean deleted,ContactGate gate) throws Exception {
        if(!SharedCipher.key(id).equals(id)||base<0||base>=1000000000||(deleted&&base==0)||
           !cipher.matches("[A-Za-z0-9_-]{39,250000}"))throw new IllegalArgumentException();
        return transport(DEDICATED,"/v4/journal/push",DiaryModel.object("space",journalScope(space),"id",id,"base",base,"cipher",cipher,"deleted",deleted),token,"POST",gate);
    }
    private static String journalScope(String space) {
        if(!SharedCipher.isID(space))throw new IllegalArgumentException();
        return space;
    }
    private static JSONObject transport(String host,String path,JSONObject request,String token) throws Exception {
        return transport(host,path,request,token,request==null?"GET":"POST");
    }
    private static JSONObject transport(String host,String path,JSONObject request,String token,String method) throws Exception {
        return transport(host,path,request,token,method,()->{});
    }
    private static JSONObject transport(String host,String path,JSONObject request,String token,String method,ContactGate gate) throws Exception {
        if(DEDICATED.equals(host)&&path.startsWith("/v6/contact/"))
            return contactRequest(method,route->exchange(route,route.origin(),path,request,token,method));
        if(DEDICATED.equals(host)&&(path.startsWith("/v3/")||path.startsWith("/v4/")||path.startsWith("/v5/"))){
            // Even the password-salt GET includes an account number. Resolve cold
            // login and recovery paths with only anonymous health GETs first.
            SyncConnection.Service service=path.startsWith("/v5/")?SyncConnection.Service.ACCOUNT:
                path.startsWith("/v4/journal/")?SyncConnection.Service.JOURNAL:SyncConnection.Service.BINDING;
            if(request!=null||token!=null||path.startsWith("/v5/password/salt?")){
                ROUTES.prepare(service.name(),()->{
                    if(!service.ready(checkService(service)))throw new Problem(503,"setup_required");
                });
            }
            return routed(method,false,route->{
                gate.check();
                route.refresh=path.startsWith("/v5/password/salt?");
                try{return exchange(route,route.origin(),path,request,token,method);}
                catch(Problem p){ROUTES.cool(service.name(),p);throw p;}
            });
        }
        // The independent synthetic /api pilot retains its explicit origin and retry policy.
        return send(method,()->exchange(new Route(host,0,22_000),endpoint(host),path,request,token,method));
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
        return exchange(route,route.origin(),service.path,null,null,"GET");
    }
    static JSONObject checkService(SyncConnection.Service service) throws Exception {
        return checkPublic(service,SyncPilot::checkService,null,false);
    }
    static JSONObject checkPublic(SyncConnection.Service service,SyncConnection.Probe probe,int[] attempts,boolean manual)throws Exception{
        return ROUTES.checkPublic(route->{
            JSONObject data=probe.get(service,route);
            if(!service.ready(data)){
                route.rejected=true;
                // A speculative, misconfigured mirror cannot cancel the preferred host.
                if(route.retry)throw new Problem(503,"setup_required");
            }
            return data;
        },attempts,manual?service.name():null);
    }
    private static JSONObject exchange(Route route,String host,String path,JSONObject request,String token,String method) throws Exception {
        HttpsURLConnection c=(HttpsURLConnection)new URL(host+path).openConnection();
        c.setInstanceFollowRedirects(false);
        c.setUseCaches(false);
        route.timeouts(c,token==null&&request==null&&!path.contains("?")&&!path.startsWith("/api/"),12_000);
        c.setRequestProperty("User-Agent","PartnerSync-Android/1.0");
        c.setRequestProperty("Accept","application/json");
        c.setRequestProperty("Cache-Control","no-cache");
        if(token!=null)c.setRequestProperty("Authorization","Bearer "+key(token));
        try {
            final int responseLimit=path.endsWith("/health")?8192:RESPONSE_MAX;
            if(request!=null){
                byte[] bytes=request.toString().getBytes(StandardCharsets.UTF_8);
                c.setRequestMethod(method);
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type","application/json");
                c.setFixedLengthStreamingMode(bytes.length);
                try(OutputStream out=route.output(c)){out.write(bytes);}
            }
            if(Thread.currentThread().isInterrupted())throw new java.io.InterruptedIOException();
            int status=route.status(c);
            if(Thread.currentThread().isInterrupted())throw new java.io.InterruptedIOException();
            if(status>=300&&status<400) throw unexpected(c,status,null);
            InputStream stream=status>=400?c.getErrorStream():c.getInputStream();
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            if(stream!=null)try(InputStream in=stream){
                byte[] b=new byte[8192]; int n;
                while((n=in.read(b))!=-1){
                    if(Thread.currentThread().isInterrupted())throw new java.io.InterruptedIOException();
                    if(out.size()+n>responseLimit)throw unexpected(c,status,null);
                    out.write(b,0,n);
                }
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
        } catch(Problem problem){
            // Public health responses have no credentials. Their rejection cannot
            // end the current session or detach a shared journal.
            if(path.endsWith("/health")&&problem.endsJournalSession())
                problem=new Problem(problem.status,"unexpected_response",problem.diagnostic);
            if(route.retryAfter)problem.retryAfter(c.getHeaderField("Retry-After"));
            throw problem;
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
        if(cause instanceof java.net.UnknownHostException)return "系统 DNS 暂时无法解析同步地址。请稍后重试或切换网络。";
        if(cause instanceof java.net.SocketTimeoutException)return "连接同步服务器超时。请稍后重试或切换网络。";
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
