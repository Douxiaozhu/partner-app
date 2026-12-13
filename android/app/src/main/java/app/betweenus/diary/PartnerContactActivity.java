package app.betweenus.diary;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputFilter;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/** Two bound members only. Temporary location and chat UI never write to the diary. */
public final class PartnerContactActivity extends Activity {
    private static final int LOC_PERMISSION = 194;
    private static final String PATH = "/v6/contact/";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService requests = Executors.newFixedThreadPool(2);
    private static final ExecutorService REVOKES = Executors.newSingleThreadExecutor();
    private volatile boolean visible;
    private boolean entered, valid, busy, sending, uploading, chatMode;
    private SharedSecureStore vault;
    private Scope scope;
    private ContactChat.Client chat;
    private ContactLocationWire location;
    private ContactChat.Pending pending;
    private long cursor, locationExpiry, peerUntil;
    private final List<ContactChat.Message> messages = new ArrayList<>();
    private final Map<Long,View> incomingViews=new HashMap<>();
    private final Map<Long,TextView> outgoingLabels=new HashMap<>();
    private final Set<Long> sentSeen=new HashSet<>(), peerRead=new HashSet<>();
    private final Set<Long> pendingSeen=new LinkedHashSet<>();
    private boolean receivingReceipts;
    private long lastReceiptRequest;
    private final Runnable scanVisible=this::scanChatRows;
    private volatile UUID sharing;
    private ContactLocationWire.Lease lease;
    private Point peerPoint;
    private int tick;
    private EditText draft;
    private LinearLayout list;
    private ScrollView scroll;
    private Button send, start, stop, map;
    private TextView state, peer, mine;
    private MeetLocationCollector sensor;

    private static final class Scope {
        final String name, token, space, actor, peer, circle;
        Scope(String name,String token,String space,String actor,String peer,String circle) {
            this.name=name;this.token=token;this.space=space;this.actor=actor;this.peer=peer;this.circle=circle;
        }
    }
    private static final class Point {
        final double lat,lon,accuracy;
        final boolean approximate;
        Point(double lat,double lon,double accuracy,boolean approximate) {
            this.lat=lat;this.lon=lon;this.accuracy=accuracy;this.approximate=approximate;
        }
    }

    @Override protected void onCreate(Bundle stateBundle) {
        super.onCreate(stateBundle);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        vault=new SharedSecureStore(this);
        chatMode=getIntent().getBooleanExtra("chat",false);
        LinearLayout root=secureColumn(this,chatMode?"两人聊天":"约会碰面");
        state=label(root,"正在确认绑定状态…");
        if(chatMode) {
            label(root,"只有绑定的两人能查看。消息加密传输；在聊天里看到对方消息会显示已读。");
            scroll=new ScrollView(this);scroll.setSaveEnabled(false);
            scroll.setOnScrollChangeListener((v,x,y,oldX,oldY)->queueChatScan());
            list=new LinearLayout(this); list.setOrientation(LinearLayout.VERTICAL);
            scroll.addView(list,new ScrollView.LayoutParams(-1,-2));
            root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
            draft=new EditText(this); draft.setHint("输入消息");
            draft.setMaxLines(4); draft.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4000)});
            draft.setSaveEnabled(false);draft.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
            root.addView(draft,-1,-2);
            send=button(root,"发送",this::sendChat);send.setEnabled(false);
            int[] palette=getIntent().getIntArrayExtra("dockPalette");
            if(palette!=null&&palette.length==5){
                View dock=PartnerDock.create(this,5,getIntent().getStringExtra("language"),palette,destination->{
                    if(!PartnerDock.diaryPage(destination))return;
                    setResult(RESULT_OK,new Intent().putExtra("dockDestination",destination));
                    finish();
                });
                root.addView(dock,new LinearLayout.LayoutParams(-1,-2));
                if(Build.VERSION.SDK_INT>=30){
                    dock.setVisibility(View.VISIBLE);
                    root.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
                        WindowInsets insets=root.getRootWindowInsets();
                        if(insets==null)return;
                        int next=insets.isVisible(WindowInsets.Type.ime())?View.GONE:View.VISIBLE;
                        if(dock.getVisibility()!=next)dock.setVisibility(next);
                    });
                }
            }
        } else {
            label(root,"位置默认关闭，由你开启。只会共享给绑定的另一半，最多 30 分钟；退出页面、锁屏或到期停止，不保存轨迹。");
            peer=label(root,"对方暂无可用的实时位置。");
            map=button(root,"用系统地图查看对方的位置",this::openMap);
            map.setVisibility(View.GONE);
            mine=label(root,"你当前没有共享位置。");
            start=button(root,"共享我的位置…",this::confirmShare);start.setEnabled(false);
            stop=button(root,"停止共享",()->stopShare("已停止共享。"));stop.setVisibility(View.GONE);
            sensor=new MeetLocationCollector(this,LOC_PERMISSION,new MeetLocationCollector.Delegate() {
                @Override public void onFix(UUID id, MeetLocationFix fix) {submitFix(id,fix);}
                @Override public void onEnd(UUID id, MeetLocationCollector.EndReason reason) {
                    if(!id.equals(sharing))return;
                    if(reason==MeetLocationCollector.EndReason.PERMISSION_DENIED||reason==MeetLocationCollector.EndReason.PERMISSION_CHANGED)
                        stopShare("定位权限未开启或已更改，位置未共享。");
                    else if(reason==MeetLocationCollector.EndReason.UNAVAILABLE)
                        stopShare("没有可用的定位服务，请检查系统位置设置。");
                    else stopShare("已停止共享。");
                }
            });
        }
    }

    private static JSONObject savedSession(SharedSecureStore vault)throws Exception {
        String raw=vault.get("last_session");
        if(raw==null)throw new SyncPilot.Problem(401,"login_required");
        return new JSONObject(raw);
    }
    private void ensureCurrent(Scope expected)throws Exception {
        JSONObject saved=savedSession(vault);
        if(!expected.name.equals(saved.optString("name"))||!expected.token.equals(saved.optString("token")))
            throw new SyncPilot.Problem(401,"login_required");
    }
    private static String route(String path) throws IOException {
        if(!path.startsWith(PATH))throw new IOException("invalid route");
        return path.substring(PATH.length());
    }

    @Override protected void onStart() {
        super.onStart();
        if(entered){finish();return;}
        entered=true;visible=true;
        requests.execute(()->{
            try {
                JSONObject stored=savedSession(vault);
                String name=stored.getString("name"),token=stored.getString("token");
                JSONObject me=SyncPilot.sharedCall("me",null,token);
                String space=me.optString("space");
                if(!me.optBoolean("bound")||!SharedCipher.isID(space))throw new SyncPilot.Problem(403,"pair_required");
                String circle=vault.get("circle:"+name+":"+space);
                if(circle==null)throw new SyncPilot.Problem(409,"key_missing");
                JSONObject response=SyncPilot.contact("status",new JSONObject().put("space",space),token);
                if(!space.equals(response.getString("space")))throw new SyncPilot.Problem(409,"space_changed");
                Scope loaded=new Scope(name,token,space,response.getString("actor"),response.getString("peer"),circle);
                ContactChat.Scope checked=new ContactChat.Scope(space,loaded.actor,loaded.peer,circle);
                ContactChat.Client chatClient=new ContactChat.Client(checked,(path,body)->{
                    ensureCurrent(loaded);
                    try{return new ContactChat.HTTP(200,SyncPilot.contact(route(path),body,loaded.token));}
                    catch(SyncPilot.Problem e){
                        return new ContactChat.HTTP(e.status,new JSONObject().put("error",e.code));
                    }
                });
                ContactLocationWire loc=new ContactLocationWire(space,loaded.peer,(path,body)->{
                    ensureCurrent(loaded);
                    return SyncPilot.contact(route(path),body,loaded.token);
                });
                runOnUiThread(()->{
                    if(!visible)return;
                    scope=loaded;chat=chatClient;location=loc;valid=true;state.setText("已连接。");
                    if(chatMode)send.setEnabled(true);else start.setEnabled(true);
                    handler.post(heartbeat);
                });
            }catch(Exception e){
                runOnUiThread(()->{if(visible)state.setText(problem(e));});
            }
        });
    }

    private final Runnable heartbeat=new Runnable(){
        int cycle=0;
        @Override public void run(){
            if(!visible||!valid)return;
            if(!chatMode)expirePeer();
            if(cycle++%5==0)refresh();
            handler.postDelayed(this,1000);
        }
    };

    private void refresh(){
        if(busy||!visible||!valid)return;
        final long after=cursor,began=SystemClock.elapsedRealtime();
        final Scope captured=scope;
        final ContactChat.Client chatClient=chat;
        final ContactLocationWire loc=location;
        busy=true;
        requests.execute(()->{
            try{
                if(chatMode){
                    ContactChat.Page page=chatClient.poll(after);
                    runOnUiThread(()->{if(visible&&valid&&scope==captured){
                        busy=false;cursor=page.cursor;
                        if(!page.messages.isEmpty()){
                            messages.addAll(page.messages);
                            if(messages.size()>256)messages.subList(0,messages.size()-256).clear();
                            renderMessages();
                        }
                        queueChatScan();
                        if(page.more)refresh();
                    }});
                }else{
                    ContactLocationWire.Point response=loc.peer();
                    Point incoming=null;
                    long until=0;
                    if(response!=null) {
                        byte[] clear=ContactChat.open(ContactChat.Kind.LOCATION,captured.circle,captured.space,
                                response.sender,response.lease,response.tick,response.cipher);
                        JSONObject fix=new JSONObject(new String(clear,StandardCharsets.UTF_8));
                        double lat=fix.getDouble("lat"),lon=fix.getDouble("lon"),acc=fix.getDouble("accuracy");
                        long measured=fix.getLong("measured");
                        if(fix.length()!=5||!ContactLocationWire.validFix(lat,lon,acc,measured))
                            throw new IOException("invalid location payload");
                        incoming=new Point(lat,lon,acc,fix.getBoolean("approximate"));
                        until=began+response.remainingMs;
                    }
                    final Point point=incoming; final long limit=until;
                    runOnUiThread(()->{if(visible&&valid&&scope==captured){
                        busy=false;peerPoint=point;peerUntil=limit;expirePeer();
                    }});
                }
            }catch(Exception e){
                runOnUiThread(()->{
                    if(!visible||scope!=captured)return;
                    busy=false;
                    if(!chatMode){peerPoint=null;peerUntil=0;expirePeer();}
                    if(scopeLost(e)){invalidate(e);}else state.setText(problem(e));
                });
            }
        });
    }

    private void renderMessages(){
        boolean follow=list.getHeight()-scroll.getHeight()-scroll.getScrollY()<=dp(72);
        list.removeAllViews();incomingViews.clear();outgoingLabels.clear();
        DateTimeFormatter time=DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault());
        Set<Long> retained=new HashSet<>();
        for(ContactChat.Message msg:messages){
            retained.add(msg.seq);
            long stamp=msg.sent;
            if(stamp<0||stamp>4_102_444_800_000L) continue;
            boolean own=scope.actor.equals(msg.sender);
            LinearLayout row=column(this);row.setPadding(0,dp(4),0,dp(4));
            list.addView(row,new LinearLayout.LayoutParams(-1,-2));
            TextView header=label(row,(own?"我":"另一半")+" · "+time.format(Instant.ofEpochMilli(stamp)));
            header.setTextSize(12);
            TextView text=label(row,msg.text);text.setSaveEnabled(false);
            if(own){
                header.setGravity(android.view.Gravity.END);text.setGravity(android.view.Gravity.END);
                TextView receipt=label(row,peerRead.contains(msg.seq)?"已读":"已发送");
                receipt.setTextSize(11);receipt.setGravity(android.view.Gravity.END);
                outgoingLabels.put(msg.seq,receipt);
            }else incomingViews.put(msg.seq,text);
        }
        sentSeen.retainAll(retained);pendingSeen.retainAll(retained);peerRead.retainAll(retained);
        if(follow)scroll.post(()->{
            if(visible){scroll.scrollTo(0,Math.max(0,list.getHeight()-scroll.getHeight()));queueChatScan();}
        });
        else queueChatScan();
    }

    private int dp(int value){return Math.round(value*getResources().getDisplayMetrics().density);}
    private static LinearLayout column(Activity activity){
        LinearLayout result=new LinearLayout(activity);result.setOrientation(LinearLayout.VERTICAL);return result;
    }
    private void queueChatScan(){
        if(!chatMode||!visible||!valid)return;
        handler.removeCallbacks(scanVisible);
        handler.postDelayed(scanVisible,450);
    }
    private void scanChatRows(){
        if(!visible||!valid||!hasWindowFocus()||scope==null||chat==null||!scroll.isShown())return;
        android.graphics.Rect area=new android.graphics.Rect(), visiblePart=new android.graphics.Rect();
        if(!scroll.getGlobalVisibleRect(area))return;
        for(Map.Entry<Long,View> row:incomingViews.entrySet()){
            View view=row.getValue();
            if(!sentSeen.contains(row.getKey())&&view.isShown()&&view.getHeight()>0&&view.getGlobalVisibleRect(visiblePart)
                &&visiblePart.intersect(area)&&visiblePart.height()>=Math.min(dp(56),Math.max(1,view.getHeight()/2)))
                pendingSeen.add(row.getKey());
        }
        flushReceipts();
    }
    private void flushReceipts(){
        if(receivingReceipts||!hasWindowFocus())return;
        long wait=1400-(SystemClock.elapsedRealtime()-lastReceiptRequest);
        if(wait>0){handler.removeCallbacks(scanVisible);handler.postDelayed(scanVisible,wait);return;}
        List<Long> seen=new ArrayList<>(),watch=new ArrayList<>();
        for(Long seq:pendingSeen){seen.add(seq);if(seen.size()==32)break;}
        android.graphics.Rect display=new android.graphics.Rect();
        for(int pass=0;pass<2;pass++){
            for(int index=messages.size()-1;index>=0&&watch.size()<32;index--){
                long seq=messages.get(index).seq;
                TextView label=outgoingLabels.get(seq);
                if(label==null||peerRead.contains(seq))continue;
                boolean onScreen=label.getGlobalVisibleRect(display);
                if((pass==0)==onScreen)watch.add(seq);
            }
        }
        if(seen.isEmpty()&&watch.isEmpty())return;
        final Scope captured=scope;
        final ContactChat.Client client=chat;
        receivingReceipts=true;lastReceiptRequest=SystemClock.elapsedRealtime();
        requests.execute(()->{
            try{
                if(!visible)return;
                Set<Long> read=client.readReceipts(seen,watch);
                runOnUiThread(()->{
                    if(!visible||!valid||scope!=captured)return;
                    receivingReceipts=false;pendingSeen.removeAll(seen);sentSeen.addAll(seen);
                    peerRead.addAll(read);
                    for(Long seq:read){TextView label=outgoingLabels.get(seq);if(label!=null)label.setText("已读");}
                });
            }catch(Exception ignored){
                // Transient/older servers do not block ordinary chat.
                runOnUiThread(()->{if(visible&&scope==captured)receivingReceipts=false;});
            }
        });
    }

    private void sendChat(){
        if(!visible||!valid||sending)return;
        final Scope captured=scope;
        final ContactChat.Client client=chat;
        final ContactChat.Pending previous=pending;
        final String message=previous==null?draft.getText().toString():null;
        if(previous==null&&(message.trim().isEmpty()||message.length() > 4000)){
            state.setText("请输入较短的消息。");return;
        }
        sending=true;send.setEnabled(false);draft.setEnabled(false);
        requests.execute(()->{
            ContactChat.Pending attempted=previous;
            try{
                if(attempted==null)attempted=client.prepare(message);
                if(!visible)return;
                client.send(attempted);
                runOnUiThread(()->{
                    if(!visible||!valid||captured!=scope)return;
                    pending=null;sending=false;send.setEnabled(true);send.setText("发送");draft.setEnabled(true);
                    draft.setText("");
                    android.view.inputmethod.InputMethodManager keyboard=getSystemService(android.view.inputmethod.InputMethodManager.class);
                    if(keyboard!=null)keyboard.hideSoftInputFromWindow(draft.getWindowToken(),0);
                    draft.clearFocus();state.setText("已发送。");refresh();
                });
            }catch(Exception e){
                final ContactChat.Pending prepared=attempted;
                runOnUiThread(()->{
                    if(!visible||captured!=scope)return;
                    sending=false;
                    if(scopeLost(e)){invalidate(e);return;}
                    if(e instanceof ContactChat.Problem&&"chat_full".equals(((ContactChat.Problem)e).code))
                        pending=null;
                    else pending=prepared;
                    state.setText(pending==null?problem(e):"发送未确认。可以重试同一条消息，不会重复发送。");
                    send.setText(pending==null?"发送":"重试");send.setEnabled(true);draft.setEnabled(pending==null);
                });
            }
        });
    }

    private void confirmShare(){
        if(!visible||!valid||sharing!=null)return;
        new AlertDialog.Builder(this).setTitle("共享我的实时位置？")
            .setMessage("只会开启你自己的共享，另一半不会自动开启。离开本页或锁屏会停止。")
            .setNeutralButton("大致位置",(d,w)->beginShare(false))
            .setPositiveButton("精确位置",(d,w)->beginShare(true)).setNegativeButton("取消",null).show();
    }

    private void beginShare(boolean precise){
        if(!visible||!valid||sharing!=null)return;
        UUID id=UUID.randomUUID();sharing=id;tick=0;
        mine.setText("正在等待本机定位…");start.setVisibility(View.GONE);stop.setVisibility(View.VISIBLE);
        if(!sensor.start(id,1800,precise)&&id.equals(sharing))stopShare("未开启定位，请检查系统权限。");
    }

    private void submitFix(UUID id,MeetLocationFix fix){
        if(!id.equals(sharing)||!visible||!valid||uploading)return;
        final ContactLocationWire sender=location;
        final Scope captured=scope;
        final ContactLocationWire.Lease existing=lease;
        final long expiry=locationExpiry;
        final int next=++tick;
        final long fixBegan=SystemClock.elapsedRealtime();
        uploading=true;
        requests.execute(()->{
            ContactLocationWire.Lease active=existing;
            try{
                if(!visible||!id.equals(sharing))return;
                long until=expiry;
                if(active==null){
                    long start=SystemClock.elapsedRealtime();
                    active=sender.start();
                    until=start+active.expires-active.now;
                }
                if(!visible||!id.equals(sharing)||SystemClock.elapsedRealtime()>=until
                        || SystemClock.elapsedRealtime()-fixBegan>15_000){
                    revoke(sender,active);
                    throw new IOException("expired fix");
                }
                JSONObject wire=new JSONObject().put("lat",fix.latitude).put("lon",fix.longitude)
                    .put("accuracy",fix.horizontalAccuracy).put("approximate",fix.approximate).put("measured",fix.capturedAtEpochMillis);
                String cipher=ContactChat.seal(ContactChat.Kind.LOCATION,captured.circle,captured.space,captured.actor,
                                               active.id,next,wire.toString().getBytes(StandardCharsets.UTF_8));
                if(!visible||!id.equals(sharing)){revoke(sender,active);return;}
                sender.update(active,next,cipher);
                final long deadline=until;final ContactLocationWire.Lease confirmed=active;
                runOnUiThread(()->{
                    if(!visible||!id.equals(sharing)){revoke(sender,confirmed);return;}
                    lease=confirmed;locationExpiry=deadline;uploading=false;
                    mine.setText(fix.approximate?"正在共享大致位置。":"正在共享实时位置。");
                });
            }catch(Exception e){
                revoke(sender,active);
                runOnUiThread(()->{if(id.equals(sharing)){
                    stopShare("连接中断，共享已停止。需要时请重新开启。");
                    if(scopeLost(e))invalidate(e);
                }});
            }
        });
    }

    private static void revoke(ContactLocationWire sender,ContactLocationWire.Lease active){
        if(sender!=null&&active!=null)REVOKES.execute(()->{try{sender.stop(active);}catch(Exception ignored){}});
    }

    private void stopShare(String text){
        sharing=null;ContactLocationWire.Lease ended=lease;lease=null;uploading=false;
        if(sensor!=null)sensor.stop();
        revoke(location,ended);
        if(mine!=null){mine.setText(text);start.setVisibility(View.VISIBLE);stop.setVisibility(View.GONE);}
    }

    private void expirePeer(){
        if(peerPoint==null||peerUntil<=SystemClock.elapsedRealtime()){
            peerPoint=null;peerUntil=0;
            peer.setText("对方暂无可用的实时位置。");map.setVisibility(View.GONE);
        }else{
            boolean approx=peerPoint.approximate||peerPoint.accuracy>100;
            peer.setText(approx?"对方正在共享大致位置。":"对方正在共享位置。");
            map.setVisibility(View.VISIBLE);
        }
    }

    private void openMap(){
        Point current=peerPoint;
        if(!visible||!valid||current==null||peerUntil<=SystemClock.elapsedRealtime())return;
        String coordinate=current.lat+","+current.lon;
        try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("geo:"+coordinate+"?q="+coordinate)));}
        catch(ActivityNotFoundException noApp){state.setText("这台手机没有可以打开位置的地图应用。");}
    }

    private void invalidate(Exception e){
        valid=false;pending=null;messages.clear();
        if(list!=null) list.removeAllViews();
        if(draft!=null){draft.setText("");draft.setEnabled(false);send.setEnabled(false);}
        if(peer!=null){stopShare("共享已停止。");peerPoint=null;expirePeer();start.setEnabled(false);}
        state.setText(problem(e));
    }
    private static boolean scopeLost(Exception e) {
        if(e instanceof ContactChat.Problem)return ((ContactChat.Problem)e).invalidatesScope();
        if(e instanceof SyncPilot.Problem){
            String code=((SyncPilot.Problem)e).code;
            return "login_required".equals(code)||"space_changed".equals(code)||"pair_required".equals(code);
        }
        return false;
    }
    private static String problem(Exception e) {
        String code=e instanceof SyncPilot.Problem?((SyncPilot.Problem)e).code:e instanceof ContactChat.Problem?((ContactChat.Problem)e).code:"";
        if("not_found".equals(code))return "当前服务器尚未开启聊天和碰面服务。";
        if("login_required".equals(code))return "请返回「我们」并重新登录。";
        if("pair_required".equals(code)||"space_changed".equals(code))return "请先绑定另一半，再打开这个页面。";
        if("key_missing".equals(code))return "请先在绑定页面恢复手帐同步密钥。";
        if("too_long".equals(code)||"empty".equals(code))return "请输入较短的消息。";
        if("chat_full".equals(code))return "这个聊天已达到首版容量，暂时不能发送新消息。";
        return "暂时无法连接，请检查网络。";
    }

    @Override public void onWindowFocusChanged(boolean focus){
        super.onWindowFocusChanged(focus);if(focus)queueChatScan();if(sensor!=null)sensor.onHostWindowFocusChanged(focus);
    }
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] grants){
        super.onRequestPermissionsResult(request,permissions,grants);
        if(sensor!=null)sensor.onRequestPermissionsResult(request);
    }
    @Override protected void onStop(){
        visible=false;handler.removeCallbacksAndMessages(null);
        if(sensor!=null){sensor.onHostStopped();stopShare("已停止共享。");}
        peerPoint=null;pending=null;messages.clear();scope=null;chat=null;location=null;
        incomingViews.clear();outgoingLabels.clear();sentSeen.clear();pendingSeen.clear();peerRead.clear();
        if(list!=null)list.removeAllViews();
        if(draft!=null)draft.setText("");
        finish();
        super.onStop();
    }
    @Override protected void onDestroy(){requests.shutdownNow();super.onDestroy();}

    static LinearLayout secureColumn(Activity host,String title){
        LinearLayout root=new LinearLayout(host);root.setOrientation(LinearLayout.VERTICAL);
        root.setSaveEnabled(false);
        int pad=(int)(16*host.getResources().getDisplayMetrics().density);
        root.setPadding(pad,pad,pad,pad);
        host.setContentView(root);
        if(Build.VERSION.SDK_INT>=30){
            root.setOnApplyWindowInsetsListener((view,insets)->{
                android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
                android.graphics.Insets ime=insets.getInsets(WindowInsets.Type.ime());
                root.setPadding(pad+bars.left,pad+bars.top,pad+bars.right,pad+Math.max(bars.bottom,ime.bottom));
                return insets;
            });root.requestApplyInsets();
        }
        button(root,"返回",host::finish);
        TextView header=label(root,title);header.setTypeface(null,Typeface.BOLD);header.setTextSize(24);
        return root;
    }
    static TextView label(LinearLayout root,String title){
        TextView l=new TextView(root.getContext());l.setText(title);l.setTextSize(16);l.setSaveEnabled(false);
        int v=(int)(6*root.getResources().getDisplayMetrics().density);l.setPadding(0,v,0,v);
        root.addView(l,new LinearLayout.LayoutParams(-1,-2));return l;
    }
    static Button button(LinearLayout root,String title,Runnable action){
        Button b=new Button(root.getContext());b.setText(title);b.setAllCaps(false);
        b.setOnClickListener(v->action.run());root.addView(b,new LinearLayout.LayoutParams(-1,-2));return b;
    }
}
