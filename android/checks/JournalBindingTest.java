package app.betweenus.diary;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.HashMap;
import java.util.Map;
import org.json.JSONObject;

public final class JournalBindingTest {
    static final String USER="alice",TOKEN=SharedCipher.newKey(),KEY=SharedCipher.newKey(),INVITE=SharedCipher.newKey();
    static final String SPACE="11111111-1111-4111-8111-111111111111",OTHER="22222222-2222-4222-8222-222222222222";
    static final String PENDING=JournalBinding.pending(USER),CIRCLE="circle:"+USER+":"+SPACE;
    static final String[] PARTS=SharedCipher.invite(SharedCipher.bundle(SPACE,INVITE,KEY));
    interface Action { void run()throws Exception; }
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    static void fails(Action a)throws Exception{
        try{a.run();throw new AssertionError("request unexpectedly succeeded");}
        catch(IOException expected){}
    }
    static JSONObject bound(){return new JSONObject().put("bound",true).put("space",SPACE).put("role","mate");}
    static JSONObject empty(){return new JSONObject().put("bound",false).put("space",JSONObject.NULL).put("role",JSONObject.NULL);}

    static final class Device implements JournalBinding.Request {
        final Map<String,String> vault=new HashMap<>();
        JSONObject state=empty();
        int reads,posts;
        boolean timeout,conflict,commit,offlineAfterConflict,interruptWrite;
        Device(){session(USER,TOKEN);}
        void session(String user,String token){vault.put("last_session",new JSONObject().put("name",user).put("token",token).toString());}
        JournalBinding restart(){
            return new JournalBinding(vault::get,(name,value)->{
                if(interruptWrite&&name.equals("journal-enabled:"+USER)){
                    interruptWrite=false;
                    throw new IOException("interrupted write");
                }
                if(value==null)vault.remove(name);else vault.put(name,value);
            },vault);
        }
        @Override public JSONObject call(String route,JSONObject body,String token)throws Exception{
            check(TOKEN.equals(token));
            if("me".equals(route)){
                check(body==null);
                reads++;
                if(offlineAfterConflict&&posts==2)throw new SocketTimeoutException();
                return state;
            }
            check("join".equals(route)&&body.length()==1&&INVITE.equals(body.get("invite")));
            posts++;
            String staged=vault.get(PENDING);
            check(staged!=null&&!staged.contains(INVITE)&&!staged.contains(TOKEN));
            check(!restart().accepted(USER,SPACE));
            if(commit)state=bound();
            if(timeout)throw new SocketTimeoutException();
            if(conflict)throw new SyncPilot.Problem(409,"invalid_invite_or_already_bound");
            return state;
        }
        void join()throws Exception{restart().join(USER,TOKEN,PARTS,this);}
        void lost()throws Exception{
            timeout=true;
            fails(this::join);
            timeout=false;
            check(vault.containsKey(PENDING)&&!restart().accepted(USER,SPACE)&&!vault.containsKey(CIRCLE));
        }
        boolean observe(JSONObject pair)throws Exception{return restart().observe(USER,TOKEN,pair);}
        void recovered()throws Exception{
            check(!vault.containsKey(PENDING)&&KEY.equals(vault.get(CIRCLE))&&restart().accepted(USER,SPACE));
            check(!observe(bound()));
        }
    }
    static void retryConflict()throws Exception{
        for(int outcome=0;outcome<3;outcome++){
            Device d=new Device();
            d.lost();
            String original=d.vault.get(PENDING);
            d.conflict=true;
            d.commit=outcome==0; // First POST commits after the second preflight.
            d.offlineAfterConflict=outcome==2;
            if(d.commit)d.join();
            else{
                fails(d::join);
                check(original.equals(d.vault.get(PENDING))&&!d.restart().enabled(USER));
                check(d.observe(bound()));
            }
            check(d.reads==3&&d.posts==2);
            d.recovered();
        }
    }
    static void isolation()throws Exception{
        Device d=new Device();
        d.lost();
        d.session("alice2",TOKEN);
        fails(()->d.observe(bound()));
        check(!d.restart().observe("alice2",TOKEN,bound())&&!d.restart().enabled("alice2"));
        String replacement=SharedCipher.newKey();
        d.session(USER,replacement);
        fails(()->d.observe(bound()));
        check(d.vault.containsKey(PENDING)&&!d.restart().enabled(USER));
        check(d.restart().observe(USER,replacement,bound()));
        check(AccountLocalCleanup.key(PENDING,USER)&&!AccountLocalCleanup.key(PENDING,"alice2"));
        Device cancelled=new Device();
        cancelled.lost();
        cancelled.restart().forget(USER,OTHER);
        check(cancelled.vault.containsKey(PENDING));
        cancelled.restart().forget(USER,SPACE);
        check(!cancelled.observe(bound())&&!cancelled.restart().enabled(USER));
        Device changed=new Device();
        changed.lost();
        changed.vault.put(CIRCLE,replacement);
        check(!changed.observe(bound())&&replacement.equals(changed.vault.get(CIRCLE))&&!changed.restart().enabled(USER));
    }
    static void switchBinding()throws Exception{
        Device d=new Device();
        d.lost();
        JournalBinding binding=d.restart();
        String ownerKey=binding.ownerKey(USER,TOKEN,OTHER);
        check(!d.vault.containsKey(PENDING)&&binding.accepted(USER,OTHER)&&!d.observe(bound()));
        check(ownerKey.equals(binding.ownerKey(USER,TOKEN,OTHER))&&!binding.accepted(USER,SPACE));
        d.vault.put(CIRCLE,KEY);
        fails(()->binding.confirm(USER,TOKEN,SPACE,ownerKey));
        check(!binding.accepted(USER,SPACE));
        binding.confirm(USER,TOKEN,SPACE,KEY);
        check(binding.accepted(USER,SPACE));
        binding.forget(USER,SPACE);
        check(!binding.accepted(USER,SPACE)&&binding.accepted(USER,OTHER)&&KEY.equals(d.vault.get(CIRCLE)));
        d.session("alice2",TOKEN);
        fails(()->binding.ownerKey(USER,TOKEN,SPACE));
        fails(()->binding.confirm(USER,TOKEN,SPACE,KEY));
        check(!binding.accepted(USER,SPACE));
    }
    static void rejected()throws Exception{
        Device owner=new Device();
        owner.state=empty().put("role","owner").put("space",OTHER);
        try{owner.join();throw new AssertionError();}
        catch(SyncPilot.Problem e){check("own_invite_pending".equals(e.code));}
        check(owner.posts==0&&!owner.vault.containsKey(PENDING));
        Device unresolved=new Device();
        unresolved.lost();
        String[] other={OTHER,SharedCipher.newKey(),SharedCipher.newKey()};
        try{unresolved.restart().join(USER,TOKEN,other,unresolved);throw new AssertionError();}
        catch(SyncPilot.Problem e){check("join_unconfirmed".equals(e.code));}
        check(unresolved.posts==1&&unresolved.observe(bound()));
        unresolved.recovered();
        Device legacy=new Device();
        legacy.state=bound();
        legacy.vault.put(CIRCLE,KEY);
        check(!legacy.observe(bound()));
        fails(legacy::join);
        check(legacy.posts==0&&!legacy.restart().enabled(USER));
        Device rejected=new Device();
        String old=SharedCipher.newKey();
        rejected.vault.put(CIRCLE,old);
        rejected.conflict=true;
        fails(rejected::join);
        check(!rejected.vault.containsKey(PENDING)&&old.equals(rejected.vault.get(CIRCLE)));
        check(!rejected.observe(bound())&&!rejected.restart().enabled(USER));
        for(JSONObject wrong:new JSONObject[]{bound().put("role","owner"),bound().put("space",OTHER)}){
            Device d=new Device();
            d.lost();
            check(!d.observe(wrong)&&!d.observe(bound())&&!d.restart().enabled(USER)&&!d.vault.containsKey(CIRCLE));
        }
    }
    public static void main(String[] args)throws Exception{
        Device ordinary=new Device();
        ordinary.commit=true;
        ordinary.join();
        ordinary.recovered();
        Device retry=new Device();
        retry.commit=true;
        retry.lost();
        retry.join();
        check(retry.posts==1);
        retry.recovered();
        Device pending=new Device();
        pending.lost();
        check(!pending.observe(empty()));
        fails(()->pending.observe(bound().put("bound","true")));
        fails(()->pending.observe(bound().put("role",JSONObject.NULL)));
        check(!pending.restart().enabled(USER));
        pending.vault.put(PENDING,new JSONObject(pending.vault.get(PENDING)).put("created",0L).toString());
        check(pending.observe(bound())); // Reconnected long after the invitation expired.
        pending.recovered();
        Device expired=new Device();
        expired.lost();
        expired.vault.put(PENDING,new JSONObject(expired.vault.get(PENDING)).put("created",0L).toString());
        check(!expired.observe(empty())&&!expired.vault.containsKey(PENDING));
        Device interrupted=new Device();
        interrupted.commit=interrupted.interruptWrite=true;
        fails(interrupted::join);
        check(!interrupted.restart().accepted(USER,SPACE)&&interrupted.observe(bound()));
        interrupted.recovered();
        retryConflict();
        isolation();
        switchBinding();
        rejected();
        System.out.println("PASS: journal join consent survives lost responses, conflicts and interrupted writes");
    }
}
