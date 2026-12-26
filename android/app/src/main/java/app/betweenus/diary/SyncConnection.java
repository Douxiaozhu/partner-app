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

    interface Probe { JSONObject get(Service service,SyncPilot.Route route) throws Exception; }
    interface ContactProbe { void check() throws Exception; }
    interface AuthProbe { String check() throws Exception; }

    static String report(String language,Probe probe) {
        return report(language,probe,null);
    }

    static String report(String language,Probe probe,ContactProbe contact) {
        return report(language,probe,contact,null,null);
    }

    static String report(String language,Probe probe,ContactProbe contact,AuthProbe media,AuthProbe backup) {
        StringBuilder text=new StringBuilder();
        boolean stop=false,allReady=true,limited=false;
        long began=System.nanoTime();
        for(Service service:Service.values()){
            String result;
            long start=System.nanoTime();
            boolean skip=stop||Thread.currentThread().isInterrupted()||start-began>25_000_000_000L;
            int[] retries={0};
            if(skip){result=LocalCopy.text(language,"未检查");allReady=false;}
            else try{
                // The shared transport owns the entire retry budget, including a change of origin.
                JSONObject json=SyncPilot.checkPublic(service,probe,retries,true);
                boolean ready=service.ready(json);
                allReady&=ready;
                result=LocalCopy.text(language,ready?"连接正常":"服务未就绪");
            }catch(Exception error){
                allReady=false;
                if(error instanceof SyncPilot.Problem){
                    SyncPilot.Problem p=(SyncPilot.Problem)error;
                    limited=stop=p.cooldownSeconds()>0;
                    result=p.status==429?LocalCopy.text(language,"操作太频繁，请稍等片刻。"):SyncPilot.explain(language,p);
                }else{
                    // All three services share the same origins. Stop after a transport failure.
                    stop=true;
                    String key=SyncPilot.connectionMessage(error);
                    result=LocalCopy.text(language,key==null?"当前网络无法连接同步服务器。":key);
                }
            }
            text.append(LocalCopy.text(language,service.title)).append(" · ").append(result);
            if(!skip)text.append("  ").append(Math.max(1L,(System.nanoTime()-start)/1_000_000L)).append(" ms");
            if(retries[0]>0)text.append(" · ").append(LocalCopy.text(language,retries[0]==1?"已重试一次":"已重试两次"));
            text.append("\n");
        }
        // Chat has its own route. A journal network failure doesn't establish chat reachability.
        if(contact!=null){
            long start=System.nanoTime();
            boolean skip=limited||Thread.currentThread().isInterrupted()||start-began>25_000_000_000L;
            String result;
            if(skip){result=LocalCopy.text(language,"未检查");allReady=false;}
            else try{
                contact.check();
                result=LocalCopy.text(language,"连接正常");
            }catch(Exception error){
                allReady=false;
                if(error instanceof SyncPilot.Problem){
                    limited=((SyncPilot.Problem)error).cooldownSeconds()>0;
                    result=SyncPilot.explain(language,error);
                }
                else {
                    String key=SyncPilot.connectionMessage(error);
                    result=LocalCopy.text(language,key==null?"当前网络无法连接同步服务器。":key);
                }
            }
            text.append(LocalCopy.text(language,"两人聊天")).append(" · ").append(result);
            if(!skip)text.append("  ").append(Math.max(1L,(System.nanoTime()-start)/1_000_000L)).append(" ms");
            text.append("\n");
        }
        for(AuthProbe gate:new AuthProbe[]{media,backup}){
            if(gate==null)continue;
            long start=System.nanoTime();
            boolean skip=limited||Thread.currentThread().isInterrupted()||start-began>25_000_000_000L;
            String result;
            if(skip){result=LocalCopy.text(language,"未检查");allReady=false;}
            else try{
                String origin=gate.check();
                result=LocalCopy.text(language,"已到达鉴权入口（HTTP 401）")+" · "+routeLabel(origin);
            }catch(Exception error){
                allReady=false;
                limited=error instanceof SyncPilot.Problem&&((SyncPilot.Problem)error).cooldownSeconds()>0;
                result=SyncPilot.explain(language,error);
            }
            text.append(LocalCopy.text(language,gate==media?"聊天附件":"私人备份")).append(" · ").append(result);
            if(!skip)text.append("  ").append(Math.max(1L,(System.nanoTime()-start)/1_000_000L)).append(" ms");
            text.append("\n");
        }
        if(media!=null||backup!=null)text.append("\n").append(LocalCopy.text(language,"仅检查鉴权入口，未测试上传或下载。")).append("\n");
        text.append("\n").append(LocalCopy.text(language,allReady?
            "服务可达。此次检查未登录账号，也未收发手帐记录。":
            "本次检查未使用账号或手帐数据。可切换无线局域网和移动数据后再试。"));
        return text.toString();
    }

    static String routeLabel(String origin){
        if(SyncPilot.BACKUP_ORIGIN.equals(origin))return "Pages";
        if(SyncPilot.DEDICATED.equals(origin))return "partner-sync";
        if(SyncPilot.SECONDARY.equals(origin))return "sync2";
        return origin!=null&&origin.equals(SyncPilot.CONTACT_PREFERRED_ORIGIN)?"Pages":"—";
    }
}
