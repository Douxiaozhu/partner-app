package app.betweenus.diary;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.os.PersistableBundle;
import android.os.Bundle;
import android.text.InputType;
import android.util.AtomicFile;
import android.view.View;
import android.view.WindowManager;
import android.widget.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class SyncPilotActivity extends Activity {
    private final ExecutorService work=Executors.newSingleThreadExecutor();
    private LinearLayout root, auth, unpaired, shared, listing;
    private EditText server, secret, joinCode, day;
    private Button copyCode;
    private String revealedCode;
    private TextView status, output, pendingLabel;
    private Spinner slotChoice, kind, titleChoice;
    private Button register, login, send, retry, discard;
    private boolean busy, bound;
    private String host, slot, token, owner;
    private JSONObject pending, editing;
    private JSONArray records=new JSONArray();
    private interface Task { Runnable process() throws Exception; }
    private void action(Task task) {
        if(busy)return; busy=true; repaint();
        work.execute(()->{
            try{
                Runnable apply=task.process();
                runOnUiThread(()->{if(!isDestroyed()){busy=false;apply.run();repaint();}});
            }catch(Exception e){
                runOnUiThread(()->{if(!isDestroyed()){
                    busy=false;
                    if(e instanceof SyncPilot.Problem && "login_required".equals(((SyncPilot.Problem)e).code)) resetSession();
                    message(SyncPilot.explain(e));repaint();
                }});
            }
        });
    }
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        setTitle("双人同步测试"); ScrollView sc=new ScrollView(this);
        sc.setFillViewport(true);
        sc.setSaveEnabled(false);
        root=column(); int padding=(int)(20*getResources().getDisplayMetrics().density);
        root.setPadding(padding,padding,padding,padding);sc.addView(root);setContentView(sc);
        text(root,"双人同步测试").setTextSize(26);
        text(root,"仅使用预设测试记录，不读取手帐、照片或系统日历。请私下保存自己的登录密钥。");
        status=text(root,"");status.setTextIsSelectable(true);status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        output=text(root,"");
        copyCode=button(root,"复制口令",()->{
            if(revealedCode==null)return;
            ClipboardManager clipboard=(ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
            if(clipboard==null){message("设备没有可用的剪贴板。");return;}
            ClipData clip=ClipData.newPlainText("伴侣测试口令",revealedCode);
            PersistableBundle extras=new PersistableBundle();
            extras.putBoolean("android.content.extra.IS_SENSITIVE",true);
            clip.getDescription().setExtras(extras);
            clipboard.setPrimaryClip(clip);
            message("已复制，请私下使用。请在用完后清除剪贴板。");
        },false);
        auth=column();root.addView(auth);
        server=field(auth,"同步服务器 HTTPS 地址",false);
        server.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);
        server.setText(SyncPilot.DEDICATED);
        button(auth,"检查同步连接",()->action(()->{
            String h=SyncPilot.endpoint(serverValue);
            SyncPilot.checkHealth(SyncPilot.call(h,"health",null,null));
            return ()->message("同步服务和数据库可达；尚未测试双向同步。");
        }),true);
        button(auth,"用浏览器打开测试版",()->{
            try{
                String url=SyncPilot.endpoint(server.getText().toString());
                startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(url+"/")));
            }catch(IllegalArgumentException invalid){message(SyncPilot.explain(invalid));}
            catch(android.content.ActivityNotFoundException unavailable){message("手机没有可打开网页的浏览器。");}
        },false);
        slotChoice=options(auth,new String[]{"测试账号 A","测试账号 B"});
        secret=field(auth,"注册口令或登录密钥",true);
        register=button(auth,"注册测试账号",()->authenticate(true),false);
        login=button(auth,"登录",()->authenticate(false),false);
        unpaired=column();root.addView(unpaired);
        button(unpaired,"刷新绑定状态",this::refresh,false);
        Button inviteButton=button(unpaired,"A：生成邀请码",()->{
            final String h=host,t=token;
            action(()->{String value=SyncPilot.key(SyncPilot.call(h,"pair/invite",new JSONObject(),t).getString("invite"));return ()->showCode("绑定邀请码（1 小时有效，只发给 B）",value);});
        },false);
        joinCode=field(unpaired,"B：输入邀请码",true);
        Button joinButton=button(unpaired,"B：确认绑定",()->{
            final String h=host,t=token,v=joinCode.getText().toString();
            action(()->{
                SyncPilot.call(h,"pair/join",new JSONObject().put("invite",SyncPilot.key(v)),t);
                return ()->{joinCode.setText("");refresh();};
            });
        },false);
        shared=column();root.addView(shared);
        button(shared,"刷新共享记录",this::refresh,false);
        kind=options(shared,new String[]{"约会","计划"});
        titleChoice=options(shared,SyncPilot.TITLES);
        day=field(shared,"日期 yyyy-MM-dd",false);day.setText(LocalDate.now().toString());
        send=button(shared,"保存并同步",()->queue(false),false);
        button(shared,"新建测试记录",()->edit(null),false);
        pendingLabel=text(shared,"");
        retry=button(shared,"重试待发送记录",this::flush,false);
        discard=button(shared,"放弃待发送记录",()->new AlertDialog.Builder(this).setTitle("放弃这次改动？")
            .setMessage("已经发到服务器的改动不会撤回。").setNegativeButton("取消",null).setPositiveButton("放弃",(d,w)->drop()).show(),false);
        listing=column();shared.addView(listing);
        Button out=button(root,"退出登录",this::logout,false);
        logoutButton=out;inviteView=inviteButton;joinView=joinButton;
        repaint();
    }
    private Button logoutButton,inviteView,joinView;
    // Capture all view values on the main thread, before sending work off-thread.
    private String serverValue="";
    private LinearLayout column(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private TextView text(LinearLayout l,String value){TextView v=new TextView(this);v.setText(value);v.setTextSize(16);v.setPadding(0,10,0,10);l.addView(v);return v;}
    private EditText field(LinearLayout l,String hint,boolean protect){
        EditText v=new EditText(this);v.setHint(hint);v.setContentDescription(hint);v.setSingleLine();
        if(protect)v.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        v.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);l.addView(v,-1,-2);return v;
    }
    private Button button(LinearLayout l,String label,Runnable f,boolean captureServer){
        Button b=new Button(this);b.setText(label);b.setOnClickListener(v->{if(busy)return;if(captureServer)serverValue=server.getText().toString();f.run();});l.addView(b,-1,-2);return b;
    }
    private Spinner options(LinearLayout l,String[] values){
        Spinner s=new Spinner(this);ArrayAdapter<String> a=new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,values);
        s.setAdapter(a);l.addView(s,-1,(int)(48*getResources().getDisplayMetrics().density));return s;
    }
    private void repaint(){
        auth.setVisibility(token==null?View.VISIBLE:View.GONE);
        unpaired.setVisibility(token!=null&&!bound?View.VISIBLE:View.GONE);
        shared.setVisibility(token!=null&&bound?View.VISIBLE:View.GONE);
        if(logoutButton!=null)logoutButton.setVisibility(token!=null?View.VISIBLE:View.GONE);
        if(inviteView!=null)inviteView.setVisibility("a".equals(slot)?View.VISIBLE:View.GONE);
        if(joinView!=null){joinView.setVisibility("b".equals(slot)?View.VISIBLE:View.GONE);joinCode.setVisibility(joinView.getVisibility());}
        copyCode.setVisibility(revealedCode==null?View.GONE:View.VISIBLE);
        register.setEnabled(!busy);login.setEnabled(!busy);
        send.setEnabled(!busy&&pending==null);
        send.setText(editing==null?"保存并同步":"保存修改并同步");
        pendingLabel.setText(pending==null?"":"有 1 项改动待发送");
        retry.setEnabled(!busy&&pending!=null);discard.setEnabled(!busy&&pending!=null);
    }
    private void message(String v){status.setText(v);}
    private void showCode(String label,String code){revealedCode=code;output.setText(label+"\n"+code);message("请私下保存，不要截图分享。");}
    private void clearCode(){revealedCode=null;output.setText("");}
    private void authenticate(boolean registering){
        final String h=server.getText().toString(), k=secret.getText().toString();
        final String selected=slotChoice.getSelectedItemPosition()==0?"a":"b";
        action(()->{
            String url=SyncPilot.endpoint(h), credential=SyncPilot.key(k);
            // Verify this is a ready synthetic server before sending any credential.
            SyncPilot.checkHealth(SyncPilot.call(url,"health",null,null));
            if(registering){
                String issued=SyncPilot.key(SyncPilot.call(url,"register",SyncPilot.fields("slot",selected,"code",credential),null).getString("loginKey"));
                return ()->{secret.setText(issued);showCode("登录密钥（注册口令不可重复使用）",issued);};
            }
            String signed=SyncPilot.key(SyncPilot.call(url,"login",SyncPilot.fields("slot",selected,"key",credential),null).getString("token"));
            String account=SyncPilot.scope(url,selected,credential);
            JSONObject local=read(account);
            return ()->{host=url;slot=selected;owner=account;token=signed;pending=local;secret.setText("");clearCode();refresh();};
        });
    }
    private void refresh(){
        if(token==null)return;
        final String h=host,t=token;
        action(()->{
            boolean paired=SyncPilot.call(h,"me",null,t).getBoolean("bound");
            JSONArray result=paired?SyncPilot.call(h,"records",null,t).getJSONArray("records"):new JSONArray();
            return ()->{bound=paired;records=result; if(bound) clearCode(); renderList();
                message(paired?"已更新测试记录。":"账号 "+slot.toUpperCase(java.util.Locale.ROOT)+" 已登录，等待绑定。");};
        });
    }
    private AtomicFile pendingFile(String account){
        return new AtomicFile(new File(getNoBackupFilesDir(),"pilot-"+account+".json"));
    }
    private JSONObject read(String account)throws Exception{
        AtomicFile file=pendingFile(account);
        try { return new JSONObject(new String(file.readFully(),StandardCharsets.UTF_8)); }
        catch(java.io.FileNotFoundException e){ return null; }
    }
    private void write(String account,JSONObject draft)throws Exception{
        AtomicFile target=pendingFile(account);
        FileOutputStream out=target.startWrite();
        try { out.write(draft.toString().getBytes(StandardCharsets.UTF_8));target.finishWrite(out); }
        catch(Exception e){target.failWrite(out);throw e;}
    }
    private void deletePending(String account) throws Exception {
        pendingFile(account).delete();
        if(read(account)!=null)throw new java.io.IOException("pending file could not be removed");
    }
    private void queue(boolean deleting){
        if(!bound||pending!=null||editing==null&&deleting)return;
        final String account=owner, id=editing==null?null:editing.optString("id");
        final int base=editing==null?0:editing.optInt("version");
        final int kv=kind.getSelectedItemPosition(),ti=titleChoice.getSelectedItemPosition();
        final String date=day.getText().toString().trim();
        action(()->{
            JSONObject item=SyncPilot.record(id,base,kv,ti,date,deleting);
            write(account,item);
            return ()->{pending=item;flush();};
        });
    }
    private void flush(){
        if(pending==null||!bound)return;
        final String account=owner,h=host,t=token; final JSONObject draft=pending;
        action(()->{
            JSONObject ack=SyncPilot.call(h,"records",draft,t);
            if(!draft.getString("id").equals(ack.optString("id"))||ack.optInt("version")!=draft.getInt("base")+1)
                throw new SyncPilot.Problem(200,"unexpected_response");
            deletePending(account);
            return ()->{pending=null;edit(null);message("已成功同步。");refresh();};
        });
    }
    private void drop(){
        final String account=owner;
        action(()->{deletePending(account);return ()->{pending=null;edit(null);refresh();};});
    }
    private void edit(JSONObject r){
        if(busy)return;
        editing=r;
        if(r==null){day.setText(LocalDate.now().toString());kind.setSelection(0);titleChoice.setSelection(0);}
        else{
            day.setText(r.optString("day"));kind.setSelection("plan".equals(r.optString("kind"))?1:0);
            for(int i=0;i<SyncPilot.TITLES.length;i++)if(SyncPilot.TITLES[i].equals(r.optString("title")))titleChoice.setSelection(i);
        }
        repaint();
    }
    private void renderList(){
        listing.removeAllViews();
        for(int i=0;i<records.length();i++){
            JSONObject r=records.optJSONObject(i);
            if(r==null||r.optInt("deleted")!=0)continue;
            button(listing,r.optString("day")+" · "+r.optString("title")+" · v"+r.optInt("version"),()->{
                edit(r);
                new AlertDialog.Builder(this).setTitle("测试记录").setItems(new String[]{"编辑","删除"},(d,n)->{
                    if(n==1)new AlertDialog.Builder(this).setTitle("删除这条共享测试记录？").setMessage("双方都将看不到它。")
                        .setNegativeButton("取消",null).setPositiveButton("删除",(a,b)->queue(true)).show();
                }).show();
            },false);
        }
        if(listing.getChildCount()==0)text(listing,"暂无共享测试记录。");
    }
    private void resetSession(){token=null;slot=null;host=null;owner=null;bound=false;pending=null;editing=null;records=new JSONArray();clearCode();joinCode.setText("");renderList();}
    private void logout(){
        final String h=host,t=token;
        action(()->{
            boolean revoked;
            try{SyncPilot.call(h,"logout",new JSONObject(),t);revoked=true;}
            catch(Exception notRevoked){revoked=false;}
            final boolean ok=revoked;
            return ()->{resetSession();message(ok?"已退出登录。":"本机已退出，未能确认服务器会话已撤销。");};
        });
    }
    @Override protected void onDestroy(){work.shutdown();super.onDestroy();}
}
