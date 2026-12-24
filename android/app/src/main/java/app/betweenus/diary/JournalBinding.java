package app.betweenus.diary;

import java.io.IOException;
import org.json.JSONObject;

/** Durable local intent for a user-confirmed join. Only the invitation goes to the server. */
final class JournalBinding {
    interface Read { String get(String name) throws Exception; }
    interface Write { void put(String name,String value) throws Exception; }
    interface Request { JSONObject call(String route,JSONObject body,String token) throws Exception; }

    private final Read read;
    private final Write write;
    private final Object sessionLock;
    JournalBinding(Read read,Write write,Object sessionLock) {
        this.read=read;this.write=write;this.sessionLock=sessionLock;
    }
    static String agreement(String user,String space){return "journal-agree:"+user+":"+space;}
    // This suffix cannot be a UUID. Existing per-account cleanup covers the whole prefix.
    static String pending(String user){return agreement(user,"pending");}
    private static String slot(String user,String space){return "circle:"+user+":"+space;}
    private static String previous(String user,String space,String key)throws Exception {
        return key==null?"":DiaryJournalCipher.identity(key,"pending-join",user+":"+space);
    }
    void current(String user,String token)throws Exception {
        String raw=read.get("last_session");
        JSONObject saved=raw==null?null:new JSONObject(raw);
        if(saved==null||!user.equals(saved.opt("name"))||!token.equals(saved.opt("token")))
            throw new IOException("本机登录或密钥已变化，请重试。");
    }
    boolean enabled(String user)throws Exception {return "yes-v1".equals(read.get("journal-enabled:"+user));}
    boolean accepted(String user,String space)throws Exception {
        return enabled(user)&&"yes-v1".equals(read.get(agreement(user,space)));
    }
    private void grant(String user,String space)throws Exception {
        write.put(agreement(user,space),"yes-v1");
        write.put("journal-enabled:"+user,"yes-v1");
        // Remove the encrypted recovery record last, so interrupted writes are resumable.
        write.put(pending(user),null);
    }
    /** Explicit confirmation of an existing binding after checking its live journal status. */
    void confirm(String user,String token,String space,String circle)throws Exception {
        synchronized(sessionLock){
            current(user,token);
            if(!SharedCipher.isID(space)||circle==null||!circle.equals(read.get(slot(user,space))))
                throw new IOException("本机登录或密钥已变化，请重试。");
            grant(user,space);
        }
    }
    /** An authenticated owner invitation supersedes any unresolved attempt to join. */
    String ownerKey(String user,String token,String space)throws Exception {
        synchronized(sessionLock){
            current(user,token);
            if(!SharedCipher.isID(space))throw new IllegalArgumentException("共同空间编号无效。");
            String name=slot(user,space),circle=read.get(name);
            if(circle==null){circle=SharedCipher.newKey();write.put(name,circle);}
            grant(user,space);
            return circle;
        }
    }
    void forget(String user,String space)throws Exception {
        synchronized(sessionLock){
            String raw=read.get(pending(user));
            if(raw!=null&&space.equals(new JSONObject(raw).opt("space")))write.put(pending(user),null);
            write.put(agreement(user,space),null);
        }
    }
    /** Called only with an authenticated /me result, or a successful join for the exact request. */
    boolean observe(String user,String token,JSONObject pair)throws Exception {
        synchronized(sessionLock){
            current(user,token);
            if(!(pair.opt("bound") instanceof Boolean))throw new SyncPilot.Problem(200,"unexpected_response");
            String raw=read.get(pending(user));
            if(raw==null)return false;
            JSONObject intent=new JSONObject(raw);
            String space=intent.getString("space");
            if(!pair.getBoolean("bound")){
                // A pull may overtake a join. Stop polling after the invitation window,
                // but always reconcile an accepted join even after a long offline period.
                if(System.currentTimeMillis()-intent.getLong("created")>=30*60_000L)write.put(pending(user),null);
                return false;
            }
            if(!SharedCipher.isID(pair.optString("space")))throw new SyncPilot.Problem(200,"unexpected_response");
            if(!space.equals(pair.opt("space"))||"owner".equals(pair.opt("role"))){
                write.put(pending(user),null);
                return false;
            }
            if(!"mate".equals(pair.opt("role")))throw new SyncPilot.Problem(200,"unexpected_response");
            String circle=SharedCipher.key(intent.getString("key")), name=slot(user,space), existing=read.get(name);
            if(!circle.equals(existing)){
                // Never replace a key restored while the response was in flight.
                if(!previous(user,space,existing).equals(intent.getString("previous"))){
                    write.put(pending(user),null);
                    return false;
                }
                write.put(name,circle);
            }
            grant(user,space);
            return true;
        }
    }

    void join(String user,String token,String[] parts,Request request)throws Exception {
        String space=parts[0],circle=parts[2];
        JSONObject before=request.call("me",null,token);
        observe(user,token,before);
        String staged;
        boolean retry;
        synchronized(sessionLock){
            current(user,token);
            String existing=read.get(slot(user,space));
            if(before.getBoolean("bound")){
                if(space.equals(before.opt("space"))&&"mate".equals(before.opt("role"))
                        &&circle.equals(existing)&&accepted(user,space))return;
                throw new SyncPilot.Problem(409,"already_bound");
            }
            // An open owner space prevents joining even after its invite has expired.
            if("owner".equals(before.opt("role"))&&SharedCipher.isID(before.optString("space")))
                throw new SyncPilot.Problem(409,"own_invite_pending");
            // SharedSecureStore encrypts this record with its account-scoped name as AAD.
            // Do not change the existing key or grant consent on an unconfirmed request.
            String prior=read.get(pending(user));
            JSONObject intent=prior==null?null:new JSONObject(prior);
            retry=intent!=null&&space.equals(intent.opt("space"))&&circle.equals(intent.opt("key"));
            // Another POST may still commit. Never overwrite its only recovery key.
            if(intent!=null&&!retry)throw new SyncPilot.Problem(409,"join_unconfirmed");
            if(retry)staged=prior;
            else {
                staged=new JSONObject().put("space",space).put("key",circle)
                    .put("previous",previous(user,space,existing)).put("created",System.currentTimeMillis()).toString();
                write.put(pending(user),staged);
            }
        }
        JSONObject result;
        try {
            result=request.call("join",new JSONObject().put("invite",parts[1]),token);
        } catch(SyncPilot.Problem rejection) {
            if(retry&&rejection.status==409){
                // The first POST may have committed between our preflight and this retry.
                // Even an unbound or unavailable /me cannot disprove that original request.
                result=request.call("me",null,token);
                if(!Boolean.TRUE.equals(result.opt("bound")))throw rejection;
            }else{
                if(!retry&&rejection.status>=400&&rejection.status<500&&rejection.status!=408&&rejection.status!=429
                        &&!"unexpected_response".equals(rejection.code)){
                    synchronized(sessionLock){
                        current(user,token);
                        if(staged.equals(read.get(pending(user))))write.put(pending(user),null);
                    }
                }
                throw rejection;
            }
        }
        synchronized(sessionLock){
            current(user,token);
            if(!SharedCipher.isID(result.optString("space"))||!Boolean.TRUE.equals(result.opt("bound")))
                throw new SyncPilot.Problem(200,"unexpected_response");
            if(!space.equals(result.opt("space"))){
                if(staged.equals(read.get(pending(user))))write.put(pending(user),null);
                throw new IOException("绑定服务器返回了不同的空间编号。");
            }
            if(staged.equals(read.get(pending(user))))observe(user,token,result);
            if(!"mate".equals(result.opt("role"))||!circle.equals(read.get(slot(user,space)))||!accepted(user,space))
                throw new IOException("本机登录或密钥已变化，请重试。");
        }
    }
}
