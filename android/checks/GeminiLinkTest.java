package app.betweenus.diary;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.cert.Certificate;
import java.util.List;
import java.util.concurrent.*;
import javax.net.ssl.*;
import org.json.JSONObject;
import org.json.JSONArray;

/** Synthetic exchange only. No sockets, credentials, production accounts or installed packages. */
public final class GeminiLinkTest {
    static void require(boolean valid){if(!valid)throw new AssertionError();}
    static final class Wire extends HttpsURLConnection {
        final ByteArrayOutputStream body=new ByteArrayOutputStream();
        final CountDownLatch entered=new CountDownLatch(1),closed=new CountDownLatch(1);
        String content="{\"ok\":true}",mime="application/json; charset=utf-8";
        int status=200,reads;
        boolean stall;
        Wire(URL target){super(target);}
        public void connect(){}
        public void disconnect(){closed.countDown();}
        public boolean usingProxy(){return false;}
        public Certificate[] getLocalCertificates(){return null;}
        public Certificate[] getServerCertificates(){return null;}
        public String getCipherSuite(){return "synthetic";}
        public OutputStream getOutputStream(){return body;}
        public String getContentType(){return mime;}
        public int getResponseCode()throws IOException{
            reads++;entered.countDown();
            if(stall)try{
                if(!closed.await(2,TimeUnit.SECONDS))throw new AssertionError("cancellation did not disconnect");
            }catch(InterruptedException e){throw new InterruptedIOException();}
            return status;
        }
        public InputStream getInputStream(){return new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8));}
    }
    interface Action {void run()throws Exception;}
    static void rejected(Action block,AIChat.LinkIssue expected)throws Exception{
        try{block.run();throw new AssertionError("unexpected success");}
        catch(Exception failure){require(AIChat.LinkIssue.classify(failure)==expected);}
    }
    static PartnerAI.DirectCall call(Wire wire){
        return new PartnerAI.DirectCall(url->{
            require(url.toExternalForm().equals(wire.getURL().toExternalForm()));
            return wire;
        });
    }
    public static void main(String[] args)throws Exception {
        JSONArray fixture=new JSONArray()
            .put(new JSONObject().put("question","River").put("reply","海边"))
            .put(new JSONObject().put("question","나들이").put("reply","🌷".repeat(35)+"River [a+b] 旅行"+"春".repeat(120)));
        AIChat.History.Hit hit=new AIChat.History(" RIVER [A+B] ").find(fixture);
        require(hit.index==1&&hit.snippet.contains("River [a+b]")&&hit.snippet.length()<100);
        require(new AIChat.History("river").find(fixture).index==1);
        require(new AIChat.History("海边").find(fixture).index==0);
        require(new AIChat.History("들이").find(fixture).index==1);
        require(new AIChat.History(".*").find(fixture)==null);
        require(new AIChat.History("  ").find(fixture).index==-1);
        require(AIChat.History.shouldSwitch(false,100,9,393));
        require(AIChat.History.shouldSwitch(true,-100,9,393));
        require(!AIChat.History.shouldSwitch(false,-120,0,393));
        require(!AIChat.History.shouldSwitch(true,-96,131,393));
        require(!AIChat.History.shouldSwitch(false,24,1,393));
        System.out.println("PASS local reply and question search, literal Unicode, directional swipes");
        AIChat.Pilot build=AIChat.Pilot.bundled(new ByteArrayInputStream(
            ("chat-v1:"+"b".repeat(64)).getBytes(StandardCharsets.US_ASCII)));
        URL health=new URL(build.origin+"/v1/ai/health"),ask=new URL(build.origin+"/v1/ai/ask");
        Wire clean=new Wire(health);
        require(call(clean).health(build)>0&&clean.reads==1&&clean.getRequestMethod().equals("GET"));
        require(!clean.getInstanceFollowRedirects()&&!clean.getUseCaches()&&!clean.getDoOutput());
        require(clean.getRequestProperty("Authorization")==null&&clean.body.size()==0);
        require(clean.getConnectTimeout()==5000&&clean.getReadTimeout()==8000&&clean.closed.getCount()==0);
        for(String body:new String[]{"{\"ok\":false}","{\"ok\":\"true\"}","{\"ok\":true,\"extra\":1}"," ".repeat(129)}){
            Wire wrong=new Wire(health);wrong.content=body;
            rejected(()->call(wrong).health(build),AIChat.LinkIssue.UNEXPECTED);
        }
        Wire html=new Wire(health);html.mime="text/html";
        rejected(()->call(html).health(build),AIChat.LinkIssue.UNEXPECTED);
        Wire redirect=new Wire(health);redirect.status=302;
        rejected(()->call(redirect).health(build),AIChat.LinkIssue.UNEXPECTED);
        require(redirect.reads==1);
        AIChat.Request question=AIChat.Request.ask("en","What is the capital of Japan?",List.of(),build,"warm");
        Wire reply=new Wire(ask);
        reply.content=new JSONObject().put("kind","answer").put("language","en").put("tone","warm")
            .put("version",1).put("source","deepseek").put("text","Tokyo").toString();
        PartnerAI.DirectCall once=call(reply);
        require(once.send(question).text.equals("Tokyo")&&reply.reads==1);
        require(reply.getRequestMethod().equals("POST")&&!reply.getInstanceFollowRedirects()&&!reply.getUseCaches());
        require(reply.getConnectTimeout()==10000&&reply.getReadTimeout()==28000);
        require(new JSONObject(reply.body.toString(StandardCharsets.UTF_8)).length()==4);
        try{once.send(question);throw new AssertionError();}catch(IllegalStateException expected){}
        require(reply.reads==1);
        int[] errors={400,401,403,429,502,503,504};
        AIChat.LinkIssue[] issues={AIChat.LinkIssue.INVALID,AIChat.LinkIssue.FORBIDDEN,AIChat.LinkIssue.FORBIDDEN,
            AIChat.LinkIssue.LIMITED,AIChat.LinkIssue.NO_ANSWER,AIChat.LinkIssue.UNAVAILABLE,AIChat.LinkIssue.SERVER_TIMEOUT};
        for(int i=0;i<errors.length;i++){
            Wire failure=new Wire(ask);failure.status=errors[i];
            rejected(()->call(failure).send(question),issues[i]);
            require(failure.reads==1&&failure.closed.getCount()==0);
        }
        require(!AIChat.LinkIssue.TLS.retry&&!AIChat.LinkIssue.FORBIDDEN.retry&&!AIChat.LinkIssue.LIMITED.retry);
        require(AIChat.LinkIssue.classify(new UnknownHostException())==AIChat.LinkIssue.DNS);
        require(AIChat.LinkIssue.classify(new SocketTimeoutException())==AIChat.LinkIssue.TIMEOUT);
        require(AIChat.LinkIssue.classify(new SSLHandshakeException("synthetic"))==AIChat.LinkIssue.TLS);
        require(AIChat.LinkIssue.classify(new SocketException())==AIChat.LinkIssue.INTERRUPTED);
        Wire before=new Wire(ask);
        PartnerAI.DirectCall cancelled=call(before);
        cancelled.cancel(Runnable::run);
        try{cancelled.send(question);throw new AssertionError();}catch(InterruptedIOException expected){}
        require(before.reads==0&&before.body.size()==0);
        Wire stalled=new Wire(ask);stalled.stall=true;
        PartnerAI.DirectCall pending=call(stalled);
        ExecutorService pool=Executors.newSingleThreadExecutor();
        try{
            Future<?> task=pool.submit(()->pending.send(question));
            require(stalled.entered.await(2,TimeUnit.SECONDS));
            pending.cancel(Runnable::run);
            try{task.get(3,TimeUnit.SECONDS);throw new AssertionError();}
            catch(ExecutionException expected){require(expected.getCause() instanceof InterruptedIOException);}
            require(stalled.reads==1&&stalled.closed.getCount()==0);
        }finally{pool.shutdownNow();}
        System.out.println("PASS anonymous Gemini health, captive portal and redirect rejection, no POST replay, cancellation before and during I/O");
    }
}
