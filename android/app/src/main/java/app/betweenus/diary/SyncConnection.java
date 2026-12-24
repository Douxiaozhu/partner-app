package app.betweenus.diary;

import org.json.JSONObject;

/** User-initiated health checks. No login, journal data, or account identifiers. */
final class SyncConnection {
    enum Service {
        ACCOUNT("/v5/password/health","账号登录"),
        BINDING("/v3/health","伴侣绑定"),
        JOURNAL("/v4/health","手帐同步");

        final String path, title;
        Service(String path,String title){this.path=path;this.title=title;}

        boolean ready(JSONObject reply) throws SyncPilot.Problem {
            if (!(reply.opt("ready") instanceof Boolean)) throw new SyncPilot.Problem(200,"unexpected_response");
            boolean correct=this==ACCOUNT ? Integer.valueOf(600000).equals(reply.opt("iterations"))
                : Boolean.TRUE.equals(reply.opt("ok"))
                  && Integer.valueOf(this==BINDING?3:4).equals(reply.opt("version"))
                  && (this!=BINDING||"partner-shared".equals(reply.opt("mode")));
            if (!correct) throw new SyncPilot.Problem(200,"unexpected_response");
            return Boolean.TRUE.equals(reply.opt("ready")) &&
                (this!=BINDING || !Boolean.FALSE.equals(reply.opt("storeFeatures")));
        }
    }

    interface Probe { JSONObject get(Service service) throws Exception; }

    static String report(String language,Probe probe) {
        StringBuilder text=new StringBuilder();
        boolean stop=false,allReady=true;
        long began=System.nanoTime();
        for(Service service:Service.values()){
            String result;
            long start=System.nanoTime();
            boolean skip=stop||start-began>25_000_000_000L;
            boolean retried=false;
            if(skip){result=LocalCopy.text(language,"未检查");allReady=false;}
            else try{
                JSONObject json;
                try{json=probe.get(service);}
                catch(Exception interrupted){
                    if(!SyncPilot.lostConnection(interrupted)||System.nanoTime()-start>3_000_000_000L||
                       Thread.currentThread().isInterrupted())throw interrupted;
                    try{Thread.sleep(350);}
                    catch(InterruptedException cancel){Thread.currentThread().interrupt();throw interrupted;}
                    retried=true;
                    json=probe.get(service);
                }
                boolean ready=service.ready(json);
                allReady&=ready;
                result=LocalCopy.text(language,ready?"连接正常":"服务未就绪");
            }catch(Exception error){
                allReady=false;
                if(error instanceof SyncPilot.Problem){
                    SyncPilot.Problem p=(SyncPilot.Problem)error;
                    stop=p.status==429;
                    result=stop?LocalCopy.text(language,"操作太频繁，请稍等片刻。"):SyncPilot.explain(language,p);
                }else{
                    // All three routes use one host. Do not wait for two more timeouts.
                    stop=true;
                    String key=SyncPilot.connectionMessage(error);
                    result=LocalCopy.text(language,key==null?"当前网络无法连接同步服务器。":key);
                }
            }
            text.append(LocalCopy.text(language,service.title)).append(" · ").append(result);
            if(!skip)text.append("  ").append(Math.max(1L,(System.nanoTime()-start)/1_000_000L)).append(" ms");
            if(retried)text.append(" · ").append(LocalCopy.text(language,"已重试一次"));
            text.append("\n");
        }
        text.append("\n").append(LocalCopy.text(language,allReady?
            "服务可达。此次检查未登录账号，也未收发手帐记录。":
            "本次检查未使用账号或手帐数据。可切换无线局域网和移动数据后再试。"));
        return text.toString();
    }
}
