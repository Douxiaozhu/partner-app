package app.betweenus.diary;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.content.Intent;
import android.os.PersistableBundle;
import android.text.InputType;
import android.view.View;
import android.view.WindowInsets;
import android.os.Build;
import android.view.WindowManager;
import android.widget.*;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

/** Explicit shared area: never imports or opens the private DiaryModel. */
public final class SharedSpaceActivity extends PrivatePartnerActivity {
    private static final ExecutorService WORK=Executors.newSingleThreadExecutor();
    private LinearLayout login, pairing, shared, rows, tools, journalSetup, receiveTools;
    private TextView state;
    private EditText incoming, title, date, story;
    private Spinner kind;
    private boolean busy, bound, agreed, waitingForOwnInvite;
    private final Handler poll=new Handler(Looper.getMainLooper());
    private final Runnable ticker=new Runnable(){@Override public void run(){
        if(screenReady&&token!=null&&!busy&&!isFinishing())refresh(true);
        poll.postDelayed(this,10000);
    }};
    private String token,username,space,circle;
    private JSONObject edit;
    private boolean screenReady, loadedSession;
    private Runnable deferredScreenUpdate;
    private SharedSecureStore vault;
    private interface Work { Runnable run() throws Exception; }
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        vault=new SharedSecureStore(this);
        ScrollView sc=new ScrollView(this);LinearLayout root=column();sc.addView(root);setContentView(sc);sc.setSaveEnabled(false);
        int pad=(int)(20*getResources().getDisplayMetrics().density);root.setPadding(pad,pad,pad,pad);
        if(Build.VERSION.SDK_INT>=30){
            sc.setOnApplyWindowInsetsListener((view,insets)->{
                android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
                android.graphics.Insets keyboard=insets.getInsets(WindowInsets.Type.ime());
                root.setPadding(pad+bars.left,pad+bars.top,pad+bars.right,pad+Math.max(bars.bottom,keyboard.bottom));
                return WindowInsets.CONSUMED;
            });
            sc.requestApplyInsets();
        }
        label(root,"绑定另一半").setTextSize(26);
        label(root,"绑定后，直接在原来的页面查看和编辑手帐。");
        state=label(root,"先创建你自己的账号。");state.setTextIsSelectable(true);
        login=section(root);
        button(login,"注册或登录",()->{
            startActivity(PrivatePartnerActivity.fromUnlockedMain(new Intent(this,AccountActivity.class)
                .putExtra("language",getIntent().getStringExtra("language"))));
            finish();
        });
        pairing=section(root);incoming=field(pairing,"粘贴对方发来的完整绑定码",true);
        button(pairing,"刷新绑定状态",this::refresh);
        button(pairing,"生成绑定码",()->bindingConsent(true));
        button(pairing,"确认绑定",()->bindingConsent(false));
        button(pairing,"撤销未使用的绑定码",()->run(()->{rpc("cancel_invite",new JSONObject(),token);return this::refresh;}));
        journalSetup=section(root);
        label(journalSetup,"此绑定来自旧版本。启用后，日常页面自动同步。");
        button(journalSetup,"启用自动同步",this::confirmJournalConsent);
        receiveTools=section(root);
        button(receiveTools,"从头接收云端记录",()->privateDialog()
            .setTitle(tr("从头接收云端记录？"))
            .setMessage(tr("只在这台手机重新下载。不会解绑、清空原手帐或让对方重传。本机有未同步的改动时会停止，不覆盖。请保持应用打开。"))
            .setNegativeButton(tr("取消"),null)
            .setPositiveButton(tr("开始接收"),(dialog,which)->{
                if(!bound||!agreed||circle==null||!SharedCipher.isID(space))return;
                setResult(RESULT_OK,new Intent().putExtra("receiveScope",space).putExtra("receiveAccount",username));finish();
            }).show());
        shared=section(root);
        button(shared,"刷新共同记录",this::refresh);
        button(shared,"重试待发送改动",this::retry);
        button(shared,"放弃待发送改动",()->confirm("放弃本机的待发送改动？已经同步的内容不会被撤回。",this::discard));
        title=field(shared,"共同记录标题",false);date=field(shared,"日期 yyyy-MM-dd",false);
        story=new EditText(this);story.setHint(tr("两个人都能看到的备注（可选）"));story.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE);shared.addView(story);
        kind=new Spinner(this);kind.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{tr("计划"),tr("约会"),tr("想去"),tr("共同愿望")}));shared.addView(kind);
        button(shared,"保存到共同空间",()->save(false));button(shared,"新建一条",()->select(null));
        button(shared,"删除当前记录",()->{if(edit!=null)confirm("删除这条共同记录？",()->save(true));});
        rows=section(shared);
        tools=section(root);button(tools,"备用恢复密钥",()->copyStored("account:"+username,"备用恢复密钥"));
        button(tools,"备份手帐同步密钥",()->{if(bound&&space!=null)copyStored("circle:"+username+":"+space,"手帐同步密钥");});
        button(tools,"恢复手帐同步密钥",()->{if(bound&&space!=null)restoreCircle();});
        button(tools,"解除绑定",()->{if(bound&&space!=null)confirm("解除绑定后双方都不能再从云端查看这份旧空间。继续？",this::leave);});
        button(tools,"屏蔽或举报对方",()->{if(bound&&space!=null)report();});
        button(tools,"永久删除账号",this::deleteAccount);
        button(tools,"退出登录",this::logout);
        select(null);show();
    }
    @Override protected void onPrivateReady(){
        screenReady=true;
        poll.removeCallbacks(ticker);poll.postDelayed(ticker,10000);
        if(deferredScreenUpdate!=null){Runnable action=deferredScreenUpdate;deferredScreenUpdate=null;action.run();}
        if(loadedSession)return;
        loadedSession=true;
        run(()->{
            String raw=vault.get("last_session");
            if(raw==null)return ()->{};
            JSONObject savedUser=new JSONObject(raw);
            return ()->{username=savedUser.optString("name");token=savedUser.optString("token");refresh();};
        });
    }
    private String tr(String key){return LocalCopy.text(getIntent().getStringExtra("language"),key);}
    private LinearLayout column(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private LinearLayout section(LinearLayout l){LinearLayout child=column();l.addView(child);return child;}
    private TextView label(LinearLayout l,String value){TextView t=new TextView(this);t.setText(tr(value));t.setTextSize(16);t.setPadding(0,8,0,8);l.addView(t);return t;}
    private EditText field(LinearLayout l,String hint,boolean secure){
        EditText e=new EditText(this);e.setHint(tr(hint));e.setSingleLine();
        if(secure)e.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);l.addView(e);return e;
    }
    private void button(LinearLayout parent,String title,Runnable action){
        Button b=new Button(this);b.setText(tr(title));b.setOnClickListener(v->{if(!busy)action.run();});parent.addView(b);
    }
    private void show(){
        login.setVisibility(token==null?View.VISIBLE:View.GONE);
        pairing.setVisibility(token!=null&&!bound?View.VISIBLE:View.GONE);
        shared.setVisibility(View.GONE);
        receiveTools.setVisibility(token!=null&&bound&&circle!=null&&agreed?View.VISIBLE:View.GONE);
        tools.setVisibility(token==null?View.GONE:View.VISIBLE);
        journalSetup.setVisibility(token!=null&&bound&&circle!=null&&!agreed?View.VISIBLE:View.GONE);
    }
    private void run(Work job){run(job,false);}
    private void run(Work job,boolean quiet){
        if(!screenReady||busy)return;busy=true;if(!quiet)state.setText(tr("正在处理…"));
        WORK.execute(()->{
            try{
                Runnable end=job.run();
                runOnUiThread(()->runWhenReady(()->{busy=false;if(!quiet)state.setText("");end.run();if(!busy)show();}));
            }catch(Exception e){
                boolean expired=e instanceof SyncPilot.Problem&&"login_required".equals(((SyncPilot.Problem)e).code);
                if(expired)try{vault.put("last_session",null);}catch(Exception ignored){}
                runOnUiThread(()->runWhenReady(()->{busy=false;if(expired)reset();state.setText(tr(SyncPilot.explain(e))+(bound?tr(" 若有待发送项，可点重试。"):""));show();}));
            }
        });
    }
    private void runWhenReady(Runnable result){
        if(isDestroyed()||isFinishing())return;
        if(screenReady)result.run();else deferredScreenUpdate=result;
    }
    private static JSONObject rpc(String route,JSONObject body,String token)throws Exception{return SyncPilot.sharedCall(route,body,token);}
    private void refresh(){refresh(false);}
    private void refresh(boolean passive){
        if(token==null)return;
        String t=token,u=username;
        run(()->{
            JSONObject me=rpc("me",null,t);
            boolean paired=me.getBoolean("bound");
            String id=me.isNull("space")?null:me.getString("space");
            String k=paired&&SharedCipher.isID(id)?vault.get("circle:"+u+":"+id):null;
            final boolean accepted=k!=null&&"yes-v1".equals(vault.get(DiaryJournalForeground.agreement(u,id)));
            return ()->{
                if(space==null||!space.equals(id)||!paired){select(null);}
                space=id;bound=paired;circle=k;agreed=accepted;
                if(waitingForOwnInvite&&paired&&accepted){setResult(RESULT_OK);finish();return;}
                state.setText(tr(!paired?"等待和另一半绑定。":k==null?"已绑定。这台设备还缺手帐密钥，请使用备份恢复。":
                    accepted?"已绑定。返回首页即可查看手帐同步状态。":"请为此绑定启用自动同步。"));
            };
        },passive);
    }
    private void confirmJournalConsent(){
        String u=username,s=space,t=token;
        if(!bound||circle==null||!SharedCipher.isID(s)||u==null||t==null)return;
        privateDialog().setTitle(tr("合并并共享我的历史记录？"))
            .setMessage(tr("双方都同意后，原手帐里的约会、日记、计划、待办、纪念日、开支、地点、照片和资料会加密合并。对方可以查看和修改。本机礼物开销及照片、时光胶囊、系统日历和设备设置不会共享。旧照片可能含原来的拍摄信息。你的原手帐保留。"))
            .setNegativeButton(tr("取消"),null)
            .setPositiveButton(tr("同意并自动同步"),(d,w)->run(()->{
                JSONObject status=SyncPilot.journalStatus(t);
                if(!s.equals(status.optString("space")))throw new java.io.IOException("绑定已变化。");
                vault.put("journal-agree:"+u+":"+s,"yes-v1");
                vault.put("journal-enabled:"+u,"yes-v1");
                return ()->{setResult(Activity.RESULT_OK);finish();};
            })).show();
    }

    private void bindingConsent(boolean creating) {
        if(!creating && incoming.getText().toString().trim().isEmpty()){
            incoming.setError(tr("请先输入绑定码"));return;
        }
        privateDialog().setTitle(tr(creating?"生成绑定码并同意同步？":"绑定并同意同步？"))
            .setMessage(tr("双方同意绑定后，现有手帐和之后的修改自动同步。对方可以查看和编辑。账号姓名、账号头像和本机礼物开销（含照片）不会共享。"))
            .setNegativeButton(tr("取消"),null)
            .setPositiveButton(tr(creating?"同意并生成绑定码":"同意并绑定"),(d,w)->{if(creating)createInvite();else join();}).show();
    }
    private void rememberBindingAgreement(String account,String id)throws Exception{
        vault.put(DiaryJournalForeground.agreement(account,id),"yes-v1");
        vault.put("journal-enabled:"+account,"yes-v1");
    }
    private void createInvite(){
        String t=token,u=username;
        run(()->{
            JSONObject result=rpc("invite",new JSONObject(),t);String id=result.getString("space");
            if(!SharedCipher.isID(id))throw new IllegalArgumentException("共同空间编号无效。");
            String key=vault.get("circle:"+u+":"+id);
            if(key==null){key=SharedCipher.newKey();vault.put("circle:"+u+":"+id,key);}
            rememberBindingAgreement(u,id);
            String bundle=SharedCipher.bundle(id,result.getString("invite"),key);
            return ()->{waitingForOwnInvite=true;showSecret("绑定码 · 30 分钟内有效，只私发给另一半",bundle);};
        });
    }
    private void join(){
        String pasted=incoming.getText().toString(),u=username,t=token;
        run(()->{
            String[] parts=SharedCipher.invite(pasted);String slotKey="circle:"+u+":"+parts[0];
            String existing=vault.get(slotKey);
            boolean staged=!parts[2].equals(existing);
            if(staged){
                if(existing!=null){
                    JSONObject before=rpc("me",null,t);
                    if(before.optBoolean("bound"))throw new IllegalArgumentException("本机已有已绑定密钥，请先恢复手帐同步密钥。");
                }
                vault.put(slotKey,parts[2]);
            }
            JSONObject result;
            try{
                result=rpc("join",new JSONObject().put("invite",parts[1]),t);
            }catch(SyncPilot.Problem denied){
                if(denied.status>=400&&denied.status<500&&staged&&parts[2].equals(vault.get(slotKey))){
                    // Preserve a key if a prior request accepted the invitation but its response was lost.
                    JSONObject observed=rpc("me",null,t);
                    if(!observed.optBoolean("bound")||!parts[0].equals(observed.optString("space")))vault.put(slotKey,existing);
                }
                throw denied;
            }
            if(!parts[0].equals(result.getString("space")))throw new IllegalArgumentException("绑定服务器返回了不同的空间编号。");
            rememberBindingAgreement(u,parts[0]);
            return ()->{incoming.setText("");setResult(RESULT_OK);finish();};
        });
    }
    private static final String[] KINDS={"plan","date","place","wish"};
    private void select(JSONObject existing){
        edit=existing;
        title.setText(existing==null?"":existing.optString("title"));
        date.setText(existing==null?LocalDate.now().toString():existing.optString("day"));
        story.setText(existing==null?"":existing.optString("notes"));
        kind.setSelection(existing==null?0:Math.max(0,java.util.Arrays.asList(KINDS).indexOf(existing.optString("kind"))));
    }
    private void save(boolean delete){
        if(!bound||space==null||circle==null||delete&&edit==null)return;
        String id=edit==null?UUID.randomUUID().toString():edit.optString("id"),s=space,k=circle,t=token;
        int base=edit==null?0:edit.optInt("version");String label=title.getText().toString().trim(),when=date.getText().toString().trim();
        String notes=story.getText().toString().trim(),category=KINDS[kind.getSelectedItemPosition()];
        String pending="edit:"+username+":"+s;
        run(()->{
            if(vault.get(pending)!=null)throw new IllegalArgumentException("有一项改动尚未确认。请先重试或放弃。");
            String cipher=null;
            if(!delete){
                if(label.isEmpty()||label.length()>120||notes.length()>1500)throw new IllegalArgumentException("请填写标题，备注不要超过 1500 字。");
                try{if(!when.matches("20[0-9]{2}-[0-9]{2}-[0-9]{2}")||!LocalDate.parse(when).toString().equals(when))throw new Exception();}
                catch(Exception invalid){throw new IllegalArgumentException("请输入有效的日期，例如 2026-12-11。");}
                cipher=SharedCipher.seal(s,id,k,new JSONObject().put("title",label).put("day",when).put("notes",notes).put("kind",category).toString());
            }
            JSONObject draft=new JSONObject().put("space",s).put("id",id).put("base",base).put("deleted",delete)
                .put("cipher",cipher==null?JSONObject.NULL:cipher);
            vault.put(pending,draft.toString());sendDraft(t,pending,draft);
            return ()->{select(null);refresh();};
        });
    }
    private void sendDraft(String t,String cache,JSONObject draft)throws Exception{
        JSONObject ack=rpc("entries",draft,t);
        if(!draft.getString("id").equals(ack.optString("id"))||ack.optInt("version")!=draft.getInt("base")+1)
            throw new SyncPilot.Problem(200,"unexpected_response");
        vault.put(cache,null);
    }
    private void retry(){
        String cache="edit:"+username+":"+space,t=token;
        run(()->{
            String raw=vault.get(cache);if(raw==null)return ()->state.setText(tr("没有待发送的改动。"));
            sendDraft(t,cache,new JSONObject(raw));return ()->{select(null);refresh();};
        });
    }
    private void discard(){
        String cache="edit:"+username+":"+space;
        run(()->{vault.put(cache,null);return ()->{select(null);refresh();};});
    }
    private void render(JSONArray data){
        rows.removeAllViews();if(data.length()==0)label(rows,"还没有共同记录。");
        for(int i=0;i<data.length();i++){
            JSONObject row=data.optJSONObject(i);if(row!=null)button(rows,row.optString("day")+" · "+row.optString("title"),()->select(row));
        }
    }
    private void confirm(String text,Runnable action){privateDialog().setTitle(tr(text)).setNegativeButton(tr("取消"),null).setPositiveButton(tr("确认"),(d,w)->action.run()).show();}
    private void leave(){
        String current=space,t=token;
        run(()->{rpc("leave",new JSONObject().put("space",current),t);return ()->{circle=null;bound=false;space=null;select(null);refresh();};});
    }
    private void report(){
        final String s=space,t=token;
        String[] labels={tr("仅屏蔽"),tr("骚扰"),tr("不当内容"),tr("垃圾信息"),tr("其他问题")};
        String[] codes={null,"harassment","inappropriate","spam","other"};
        privateDialog().setTitle(tr("屏蔽或举报对方")).setItems(labels,(d,i)->
            confirm("屏蔽后将停止两人的手帐同步。举报只发送类别，不发送记录正文。确定？",()->run(()->{
                rpc("block_report",new JSONObject().put("space",s).put("category",codes[i]==null?JSONObject.NULL:codes[i]),t);
                return ()->{circle=null;bound=false;space=null;select(null);refresh();};
            }))).setNegativeButton(tr("取消"),null).show();
    }
    private void deleteAccount(){
        final String signedAs=username,t=token;
        if(signedAs==null||t==null)return;
        privateDialog().setTitle(tr("永久删除账号？")).setMessage(
            tr("你和另一半将无法再查看已同步的线上手帐。此操作不能撤销，不会删除你手机里的私人手帐或对方的账号。"))
            .setNegativeButton(tr("取消"),null)
            .setNeutralButton(tr("用恢复密钥验证"),(d,w)->deleteCredential(signedAs,t,true))
            .setPositiveButton(tr("用密码验证"),(d,w)->deleteCredential(signedAs,t,false)).show();
    }
    private void deleteCredential(String signedAs,String t,boolean recovery){
        final EditText e=new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        e.setHint(tr(recovery?"本机已保存可留空":"请输入当前登录密码"));
        e.setSaveEnabled(false);
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        AlertDialog dialog=privateDialog().setTitle(tr(recovery?"确认恢复密钥":"确认登录密码"))
            .setView(e).setNegativeButton(tr("取消"),null).setPositiveButton(tr("永久删除"),(d,w)->{
                if(busy||!signedAs.equals(username)||!t.equals(token))return;
                final char[] typed=new char[e.length()];e.getText().getChars(0,typed.length,typed,0);e.getText().clear();
                run(()->{
                    try{
                        JSONObject result;
                        if(recovery){
                            String text=new String(typed).trim();
                            String key=text.isEmpty()?vault.get("account:"+signedAs):SharedCipher.key(text);
                            if(key==null)throw new IllegalArgumentException("本机没有恢复密钥，请使用密码或输入已备份的恢复密钥。");
                            result=rpc("delete_account",new JSONObject().put("username",signedAs).put("key",key).put("confirm",true),null);
                        } else {
                            AccountDetails profile=AccountDetails.read(SyncPilot.accountProfile(t));
                            if(!profile.complete())throw new IllegalArgumentException("当前账户没有伴侣 ID，请选用恢复密钥验证。");
                            result=SyncPilot.deleteAccountWithPassword(profile.number,AccountPassword.proof(typed,SyncPilot.passwordSalt(profile.number)));
                        }
                        if(!result.optBoolean("deleted"))throw new SyncPilot.Problem(200,"unexpected_response");
                        boolean cleared=true;
                        try{vault.forgetAccount(signedAs);}catch(Exception localFailure){cleared=false;}
                        final boolean done=cleared;
                        return ()->{reset();state.setText(tr(done?"账号及相关的线上手帐已删除。私人手帐未改动。":"线上账号已删除；本机登录信息未确认清除，请在系统设置中核对。"));};
                    }finally{AccountPassword.clear(typed);}
                });
            }).create();
        dialog.setOnDismissListener(d->e.getText().clear());
        if(dialog.getWindow()!=null)dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.show();
    }
    private void logout(){
        String t=token;
        run(()->{
            boolean revoked;
            try{rpc("logout",new JSONObject(),t);revoked=true;}catch(Exception e){revoked=false;}
            vault.put("last_session",null);final boolean ok=revoked;
            return ()->{reset();state.setText(tr(ok?"已退出登录。":"本机已退出，未能确认线上会话撤销。"));};
        });
    }
    private void reset(){token=null;username=null;space=null;circle=null;bound=false;incoming.setText("");select(null);render(new JSONArray());}
    private void copyStored(String key,String name){
        run(()->{String saved=vault.get(key);return ()->{if(saved==null){state.setText(tr("本机未保存此密钥。"));return;}showSecret(name+" · 请保存在自己的安全位置",saved);};});
    }
    private void restoreCircle(){
        final String account=username,s=space;
        EditText secure=new EditText(this);secure.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        privateDialog().setTitle(tr("恢复手帐同步密钥")).setView(secure).setNegativeButton(tr("取消"),null).setPositiveButton(tr("恢复"),(a,b)->{
            final String v=secure.getText().toString();
            String t=token;
            run(()->{
                String candidate=SharedCipher.key(v),name="circle:"+account+":"+s,old=vault.get(name);
                if(candidate.equals(old))return this::refresh;
                JSONObject pair=rpc("me",null,t);
                if(!pair.optBoolean("bound")||!s.equals(pair.optString("space")))throw new IllegalArgumentException("绑定已变化，未替换密钥。");
                DiaryJournalInbox.Page proof=DiaryJournalInbox.read(SyncPilot.journalPull(t,s,0),s,candidate,0,java.util.Collections.emptyMap());
                // Even a tombstone has authenticated pair, revision, collection and record identity.
                if(proof.entries.isEmpty())throw new IllegalArgumentException("云端还没有可用来验证的记录，未替换密钥。");
                String session=vault.get("last_session");
                JSONObject current=session==null?new JSONObject():new JSONObject(session);
                if(!account.equals(current.optString("name"))||!t.equals(current.optString("token"))||
                    !java.util.Objects.equals(old,vault.get(name)))throw new IllegalArgumentException("本机登录或密钥已变化，请重试。");
                vault.put(name,candidate);return this::refresh;
            });
        }).show();
    }
    @Override protected void onStop(){
        screenReady=false;poll.removeCallbacks(ticker);
        super.onStop();
    }
    private void showSecret(String label,String code){
        AlertDialog.Builder dialog=privateDialog().setTitle(tr(label)).setMessage(code).setNegativeButton(tr("关闭"),null).setPositiveButton(tr("复制"),(d,n)->{
            ClipData clip=ClipData.newPlainText("伴侣密钥",code);PersistableBundle meta=new PersistableBundle();meta.putBoolean("android.content.extra.IS_SENSITIVE",true);clip.getDescription().setExtras(meta);
            ClipboardManager manager=(ClipboardManager)getSystemService(CLIPBOARD_SERVICE);if(manager!=null)manager.setPrimaryClip(clip);
        });
        if(label.startsWith("绑定码"))dialog.setNeutralButton(tr("发送邀请"),(d,w)->{
            Intent message=new Intent(Intent.ACTION_SEND).setType("text/plain")
                   .putExtra(Intent.EXTRA_TEXT,tr("在「伴侣 → 我们 → 绑定另一半」粘贴下面的绑定码。只发给你，30 分钟内可用。\n")+code);
            try{startActivity(Intent.createChooser(message,tr("私发给另一半")));}catch(android.content.ActivityNotFoundException e){state.setText(tr("找不到可以分享的 App，请先复制。"));}
        });
        dialog.show();
    }
}
