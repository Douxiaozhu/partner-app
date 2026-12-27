package app.betweenus.diary;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.ClipboardManager;
import android.content.ClipData;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.InputType;
import android.view.Gravity;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;
import android.widget.Toast;
import java.util.Locale;
import android.graphics.Typeface;
import android.net.Uri;
import android.location.Address;
import android.location.Geocoder;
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
public final class PartnerContactActivity extends PrivatePartnerActivity {
    private static final int LOC_PERMISSION = 194;
    private static final String PATH = "/v6/contact/";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService requests = Executors.newFixedThreadPool(2);
    private final java.util.concurrent.ThreadPoolExecutor geocoding=new java.util.concurrent.ThreadPoolExecutor(
        1,1,0,java.util.concurrent.TimeUnit.SECONDS,new java.util.concurrent.ArrayBlockingQueue<>(1),new java.util.concurrent.ThreadPoolExecutor.AbortPolicy());
    private java.util.concurrent.Future<?> geocoderJob;
    private int placeSearchGeneration;
    private static final ExecutorService REVOKES = Executors.newSingleThreadExecutor();
    // Serialize vault writes across Activity recreation. Do not cancel a user's
    // submitted envelope or a confirmed cancellation when this screen closes.
    private static final ExecutorService SUBMISSIONS=new java.util.concurrent.ThreadPoolExecutor(0,1,30,
        java.util.concurrent.TimeUnit.SECONDS,new java.util.concurrent.LinkedBlockingQueue<>());
    // A conversation may be opened again while a foreground recovery is finishing.
    private static final java.util.concurrent.locks.ReentrantLock DISPATCH=new java.util.concurrent.locks.ReentrantLock();
    private volatile boolean visible;
    private boolean valid, busy, sending, uploading, chatMode, pendingRefresh;
    private volatile boolean chatVerified;
    private boolean chatCaughtUp;
    private boolean opening,retryOpen;
    private volatile long foreground;
    private volatile long placeConsent;
    private long networkVersion,sendVersion,chatLimitedUntil;
    private int openFailures;
    private final Runnable reopen=this::openContact;
    private android.net.ConnectivityManager.NetworkCallback networkListener;
    private ContactResumePolicy.Retry pendingRetry;
    private SharedSecureStore vault;
    private volatile Scope scope;
    private ContactChat.Client chat;
    private ContactChat.HistoryDisk history;
    static final Object HISTORY_IO = new Object();
    private static final ContactResumePolicy.OneDraft<DraftReplay> MEMORY_DRAFT=new ContactResumePolicy.OneDraft<>();
    private static final Handler DRAFT_CLOCK=new Handler(Looper.getMainLooper());
    private static final Runnable EXPIRE_DRAFT=()->MEMORY_DRAFT.expire(SystemClock.elapsedRealtime());
    private ContactChat.Message replying;
    private int shown = 100;
    private Button searchButton, latest, attachment, abandon;
    private TextView byteHint;
    private LinearLayout optimistic;
    private View olderView, emptyView;
    private final Map<String,String> confirmedPreviews=new java.util.LinkedHashMap<>();
    private TextView quoted,linkCaption;
    private LinearLayout linkBar;
    private String dismissedLink;
    private Button makePreview;
    private ChatLinkMetadata.Card generatedLink;
    private int previewGeneration;
    private volatile String previewActiveURL;
    private java.util.concurrent.Future<?> linkJob;
    private final ExecutorService linkNetwork=Executors.newSingleThreadExecutor();
    private final Map<String,String> quoteIDs=new java.util.LinkedHashMap<>();
    private boolean suppressAutoThumbs;
    private LinearLayout quoteBar;
    private AlertDialog chatDialog;
    private String lang;
    private int chatPaper, chatCanvas, chatMine, chatInk, chatMuted, chatAccent;
    private final Map<Long,View> rowViews = new HashMap<>();
    private ContactLocationWire location;
    private ContactChat.Pending pending;
    private boolean pendingUpload;
    private ContactMedia.Batch unstaged;
    private boolean pendingKeepsDraft;
    private String pendingPreview,pendingDraftSnapshot;
    private ContactChat.Message pendingReply;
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
    private volatile boolean locationFocused;
    private final ContactResumePolicy.FixRetry fixRetry=new ContactResumePolicy.FixRetry();
    private long sharingDeadline;
    private ContactLocationWire.Lease lease;
    private Point peerPoint;
    private int tick;
    private EditText draft;
    private LinearLayout list;
    private ScrollView scroll;
    private Button send, start, stop, map;
    private View camera,voice;
    private ContactMediaUi nativeMedia;
    private volatile boolean mediaResumed;
    private boolean mediaProbeRunning;
    private int mediaGeneration;
    private long nextMediaProbe,mediaLimitedUntil;
    private int mediaFailures;
    private int appliedSystemBottom=-1;
    private TextView state, peer, mine;
    private MeetLocationCollector sensor;

    private static final class DraftReplay {
        final String text,preview,original;
        final ContactChat.Message reply,originalReply;
        final ContactChat.Pending pending;
        final boolean keepDraft;
        DraftReplay(String text,ContactChat.Message reply,ContactChat.Pending pending,String preview,String original,
            ContactChat.Message originalReply,boolean keepDraft){
            this.text=text;this.reply=reply;this.pending=pending;this.preview=preview;this.original=original;
            this.originalReply=originalReply;this.keepDraft=keepDraft;
        }
    }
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
        lang=getIntent().getStringExtra("language");
        if(chatMode){
            history=new ContactChat.HistoryDisk(getNoBackupFilesDir().toPath().resolve("encrypted-chat-v1"));
            nativeMedia=new ContactMediaUi(this);
        }
        LinearLayout root=chatMode?conversationRoot():secureColumn(this,"约会碰面");
        state=label(root,"正在确认绑定状态…");
        if(chatMode) {
            buildChat(root);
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
        ensureCurrent(vault,expected);
    }
    private static void ensureCurrent(SharedSecureStore vault,Scope expected)throws Exception {
        JSONObject saved=savedSession(vault);
        if(!expected.name.equals(saved.optString("name"))||!expected.token.equals(saved.optString("token")))
            throw new SyncPilot.Problem(401,"login_required");
        if(!expected.circle.equals(vault.get("circle:"+expected.name+":"+expected.space)))
            throw new SyncPilot.Problem(409,"key_missing");
    }
    private static String route(String path) throws IOException {
        if(!path.startsWith(PATH))throw new IOException("invalid route");
        return path.substring(PATH.length());
    }

    @Override protected void onPrivateReady() {
        visible=true;
        if(chatMode){
            watchConnection();
            chatVerified=false;chatCaughtUp=false;
            nextMediaProbe=0;
            if(nativeMedia!=null)nativeMedia.connected();
            if(pendingRetry!=null)pendingRetry.connected(SystemClock.elapsedRealtime());
        }
        if(valid&&scope!=null){
            if(chatMode){
                boolean follow=nearBottom();renderMessages(follow,follow?null:firstVisible());
                pendingRefresh=busy;
            }
            if(!chatMode)expirePeer();
            handler.removeCallbacks(heartbeat);handler.post(heartbeat);refresh();
            return;
        }
        openContact();
    }
    private void watchConnection(){
        if(networkListener!=null)return;
        android.net.ConnectivityManager service=getSystemService(android.net.ConnectivityManager.class);
        if(service==null)return;
        android.net.ConnectivityManager.NetworkCallback listener=new android.net.ConnectivityManager.NetworkCallback(){
            final ContactResumePolicy.Network network=new ContactResumePolicy.Network();
            private void changed(android.net.Network net,boolean internet,boolean verified){
                handler.post(()->{
                    if(networkListener!=this||!visible||!isPrivateReady())return;
                    boolean changed=network.observe(net,internet,verified);
                    if(changed||!internet)placeConsent++;
                    if(!changed)return;
                    // The process network watcher resets both route leases on an
                    // actual handoff, not each time this screen is reopened.
                    nextMediaProbe=0;
                    if(opening)return;
                    if(!valid){if(retryOpen)openContact();return;}
                    networkVersion++;chatVerified=false;chatCaughtUp=false;
                    if(pendingRetry!=null)pendingRetry.connected(SystemClock.elapsedRealtime());
                    if(nativeMedia!=null)nativeMedia.connected();
                    requestChatRefresh();
                });
            }
            @Override public void onCapabilitiesChanged(android.net.Network net,android.net.NetworkCapabilities caps){
                changed(net,caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    &&!caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL),
                    caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED));
            }
            @Override public void onLost(android.net.Network net){changed(net,false,false);}
        };
        try{service.registerDefaultNetworkCallback(listener);networkListener=listener;}
        catch(RuntimeException unavailable){/* Timed retries remain active. */}
    }
    private void connectionFailed(Exception failure){
        if(!chatMode||!ContactResumePolicy.recoverable(failure))return;
        chatVerified=false;chatCaughtUp=false;
        if(ContactResumePolicy.limited(failure))chatLimitedUntil=SystemClock.elapsedRealtime()+70_000L;
        if(valid)return;
        retryOpen=true;handler.removeCallbacks(reopen);
        handler.postDelayed(reopen,2_000L<<Math.min(4,openFailures++));
    }
    private void openContact(){
        if(!visible||opening||!isPrivateReady())return;
        handler.removeCallbacks(reopen);
        long wait=chatLimitedUntil-SystemClock.elapsedRealtime();
        if(wait>0){handler.postDelayed(reopen,wait);return;}
        final long epoch=foreground;
        opening=true;retryOpen=false;
        requests.execute(()->{
            try {
                JSONObject stored=savedSession(vault);
                String name=stored.getString("name"),token=stored.getString("token");
                if(chatMode){
                    Scope cached=null;
                    try{
                        cached=cachedScope(vault,name,token);
                        if(cached!=null)openChat(cached,false,epoch);
                    }catch(Exception invalidCache){cached=null;}
                    try{
                        if(epoch!=foreground||!visible)return;
                        Scope checked=serverScope(name,token);
                        if(epoch!=foreground||!visible)return;
                        ensureCurrent(checked);
                        try{
                            String hash=AccountLocalCleanup.chatHash(checked.space,checked.actor,checked.peer);
                            if(hash!=null)vault.put("chat-cache:"+name+":"+hash,"v1");
                            vault.put("chat-scope:"+name,new JSONObject().put("session",ContactChat.fingerprint(token))
                                .put("space",checked.space).put("actor",checked.actor).put("peer",checked.peer).toString());
                        }catch(Exception cacheUnavailable){}
                        if(cached!=null&&!sameConversation(cached,checked))eraseChat(cached,false);
                        if(cached==null||!samePair(cached,checked))openChat(checked,true,epoch);
                        else runOnUiThread(()->{if(epoch==foreground&&visible&&valid&&scope!=null&&samePair(scope,checked)){
                            chatVerified=true;openFailures=0;
                            restoreVerifiedDraft(checked);probeMedia(scope);
                            if(pending==null)state.setVisibility(View.GONE);
                            handler.removeCallbacks(heartbeat);handler.post(heartbeat);
                        }});
                    }catch(Exception connection){
                        if(epoch!=foreground)return;
                        if(cached!=null&&pairGone(connection))eraseChat(cached,true);
                        runOnUiThread(()->{
                            if(!visible||epoch!=foreground)return;
                            connectionFailed(connection);
                            if(scopeLost(connection))invalidate(connection);
                            else if(!valid)state.setText(tr(problem(connection)));
                            else{
                                showStatus(tr("连接不稳定，仍可查看本机消息。"));
                                handler.removeCallbacks(heartbeat);handler.post(heartbeat);
                            }
                        });
                    }
                    return;
                }
                Scope loaded=serverScope(name,token);
                ContactLocationWire loc=new ContactLocationWire(loaded.space,loaded.peer,(path,body)->{
                    ensureCurrent(loaded);
                    return SyncPilot.contact(route(path),body,loaded.token);
                });
                runOnUiThread(()->{
                    if(!visible||epoch!=foreground)return;
                    scope=loaded;location=loc;valid=true;state.setText(tr("已连接。"));
                    start.setEnabled(true);handler.post(heartbeat);
                });
            }catch(Exception e){
                runOnUiThread(()->{if(visible&&epoch==foreground){state.setText(tr(problem(e)));connectionFailed(e);}});
            }finally{
                runOnUiThread(()->{if(epoch==foreground){opening=false;if(chatMode&&valid&&chatVerified&&!busy)refresh();}});
            }
        });
    }

    private String tr(String text){return LocalCopy.text(lang,text);}
    private static boolean samePair(Scope a,Scope b) {
        return sameConversation(a,b)&&a.token.equals(b.token);
    }
    private static boolean sameConversation(Scope a,Scope b){
        return a.space.equals(b.space)&&a.actor.equals(b.actor)&&a.peer.equals(b.peer)&&a.name.equals(b.name)&&a.circle.equals(b.circle);
    }
    private static String draftScope(Scope current)throws Exception{
        return ContactChat.fingerprint(current.name+"\n"+current.space+"\n"+current.actor+"\n"+current.peer+"\n"+current.circle);
    }
    private static String submissionKey(Scope owner)throws Exception{
        return "chat-pending:"+owner.name+":"+draftScope(owner);
    }
    private java.nio.file.Path uploadFile(Scope owner)throws Exception{
        return uploadFile(getNoBackupFilesDir().toPath().resolve("encrypted-chat-v1"),owner);
    }
    private static java.nio.file.Path uploadFile(java.nio.file.Path root,Scope owner)throws Exception{
        String hash=AccountLocalCleanup.chatHash(owner.space,owner.actor,owner.peer);
        if(hash==null)throw new IOException("invalid local scope");
        return root.resolve(hash+".upload");
    }
    private void updateSubmission(Scope owner,ContactChat.Pending packet,String value,boolean insert)throws Exception{
        String key=submissionKey(owner);
        boolean remove=value==null&&ContactResumePolicy.Submission.matches(vault.get(key),packet);
        vault.saveSubmission(key,owner.name,owner.token,owner.circle,packet,value,insert);
        if(remove)try{java.nio.file.Files.deleteIfExists(uploadFile(owner));}catch(IOException ignored){}
    }
    private void stageSubmission(Scope owner,ContactChat.Pending packet,String value,ContactMedia.Batch batch)throws Exception{
        if(batch==null){updateSubmission(owner,packet,value,true);return;}
        synchronized(HISTORY_IO){
            ensureCurrent(owner);
            String prior=vault.get(submissionKey(owner));
            if(prior!=null&&!ContactResumePolicy.Submission.matches(prior,packet))throw new IOException("pending message changed");
            String hash=AccountLocalCleanup.chatHash(owner.space,owner.actor,owner.peer);
            vault.put("chat-cache:"+owner.name+":"+hash,"v1");
            batch.stage(uploadFile(owner));
            updateSubmission(owner,packet,value,true);
        }
    }
    private void forgetSubmission(Scope owner,ContactChat.Pending packet){
        if(owner==null||packet==null)return;
        SUBMISSIONS.execute(()->{
            try{updateSubmission(owner,packet,null,false);}
            catch(Exception ignored){/* Next opening reconciles against authenticated history. */}
        });
    }
    private void persistFailure(Scope owner,ContactChat.Pending packet){
        try{
            String value=ContactResumePolicy.Submission.save(packet,pendingRetry,owner.token,
                SystemClock.elapsedRealtime(),System.currentTimeMillis(),pendingUpload);
            SUBMISSIONS.execute(()->{
                try{updateSubmission(owner,packet,value,false);}catch(Exception ignored){}
            });
        }catch(Exception ignored){}
    }
    private void restoreVerifiedDraft(Scope verified){
        try{
            DraftReplay saved=MEMORY_DRAFT.takeVerified(draftScope(verified),SystemClock.elapsedRealtime());
            if(saved==null||draft==null)return;
            if(pending!=null&&(saved.pending==null||!pending.id.equals(saved.pending.id)||!pending.cipher.equals(saved.pending.cipher)))return;
            String current=draft.getText().toString();
            if(!current.isEmpty()&&!current.equals(saved.text))return;
            if(pending==null&&saved.pending!=null&&!saved.keepDraft&&saved.text.equals(saved.original))
                for(ContactChat.Message row:messages)if(ContactChat.isDelivery(saved.pending,row)&&row.text.equals(saved.preview))return;
            draft.setText(saved.text);draft.setSelection(draft.length());replying=saved.reply;
            // Only the authenticated outbox can resume a submission. An old memory
            // snapshot must not resurrect a cancellation or bypass media delivery.
            if(pending==null&&saved.pending!=null)return;
            pendingPreview=saved.preview;pendingDraftSnapshot=saved.original;pendingReply=saved.originalReply;
            pendingKeepsDraft=saved.keepDraft;
            for(ContactChat.Message item:messages)if(delivered(item)){completePending();break;}
            updateQuote();updateSend();
            if(pending!=null)showStatus(tr("发送未确认。可以重试同一条消息，不会重复发送。"));
            renderMessages(nearBottom(),null);
        }catch(Exception stale){MEMORY_DRAFT.clear();}
    }
    private static Scope cachedScope(SharedSecureStore vault,String name,String token)throws Exception{
        String raw=vault.get("chat-scope:"+name);
        if(raw==null)return null;
        JSONObject data=new JSONObject(raw);
        if(!ContactChat.fingerprint(token).equals(data.getString("session")))return null;
        String space=data.getString("space"),circle=vault.get("circle:"+name+":"+space);
        return circle==null?null:new Scope(name,token,space,data.getString("actor"),data.getString("peer"),circle);
    }
    private Scope serverScope(String name,String token)throws Exception {
        return serverScope(vault,name,token,()->{});
    }
    private static Scope serverScope(SharedSecureStore vault,String name,String token,SyncPilot.ContactGate gate)throws Exception{
        gate.check();
        JSONObject me=SyncPilot.sharedCall("me",null,token);
        String space=me.optString("space");
        if(!me.optBoolean("bound")||!SharedCipher.isID(space))throw new SyncPilot.Problem(403,"pair_required");
        String circle=vault.get("circle:"+name+":"+space);
        if(circle==null)throw new SyncPilot.Problem(409,"key_missing");
        gate.check();
        JSONObject response=SyncPilot.contact("status",new JSONObject().put("space",space),token,gate);
        if(!space.equals(response.getString("space")))throw new SyncPilot.Problem(409,"space_changed");
        return new Scope(name,token,space,response.getString("actor"),response.getString("peer"),circle);
    }
    private static ContactChat.Scope checked(Scope value)throws Exception {
        return new ContactChat.Scope(value.space,value.actor,value.peer,value.circle);
    }
    private static void clearSentDraft(ContactChat.Pending packet){
        MEMORY_DRAFT.clearIf(saved->!saved.keepDraft&&saved.pending!=null&&saved.text.equals(saved.original)
            &&packet.id.equals(saved.pending.id)&&packet.cipher.equals(saved.pending.cipher));
    }
    /** Called by the unlocked main screen on its existing foreground worker.
     * No live session, no confirmed submit, or an expired lease means no network I/O. */
    static long deliverPending(android.app.Activity host,java.util.function.BooleanSupplier active,boolean reconnected)throws Exception{
        SharedSecureStore vault=new SharedSecureStore(host.getApplicationContext());
        if(!active.getAsBoolean()||!SUBMISSIONS.submit(vault::hasSubmission).get())return -1;
        if(!DISPATCH.tryLock())return 2_000L;
        try{
            String session=vault.get("last_session");
            if(session==null||!active.getAsBoolean())return -1;
            JSONObject user=new JSONObject(session);
            Scope owner=cachedScope(vault,user.getString("name"),user.getString("token"));
            if(owner==null)return -1;
            String key=submissionKey(owner);
            String[] expected={vault.get(key)};
            if(expected[0]==null)return -1;
            java.nio.file.Path root=host.getNoBackupFilesDir().toPath().resolve("encrypted-chat-v1");
            SyncPilot.ContactGate gate=()->{
                if(!active.getAsBoolean()||Thread.currentThread().isInterrupted()||!DeviceAuthentication.interactive(host)
                    ||!expected[0].equals(vault.get(key)))throw new java.io.InterruptedIOException();
                ensureCurrent(vault,owner);
            };
            ContactChat.Client client=new ContactChat.Client(checked(owner),(path,body)->{
                gate.check();
                try{return new ContactChat.HTTP(200,SyncPilot.contact(route(path),body,owner.token,gate));}
                catch(SyncPilot.Problem problem){return new ContactChat.HTTP(problem.status,new JSONObject().put("error",problem.code));}
            });
            ContactResumePolicy.Submission entry=ContactResumePolicy.Submission.restore(expected[0],client,owner.token,
                SystemClock.elapsedRealtime(),System.currentTimeMillis());
            if(entry.retry==null)return -1;
            if(reconnected)entry.retry.connected(SystemClock.elapsedRealtime());
            return ContactResumePolicy.deliver(entry,client,new ContactChat.HistoryDisk(root),HISTORY_IO,new ContactResumePolicy.Foreground(){
                @Override public void check()throws Exception{gate.check();}
                @Override public void verifyPair()throws Exception{
                    Scope online=serverScope(vault,owner.name,owner.token,gate);
                    if(!samePair(owner,online))throw new SyncPilot.Problem(409,"space_changed");
                }
                @Override public void persist(boolean complete)throws Exception{
                    SUBMISSIONS.submit(()->{
                        gate.check();
                        String next=complete?null:ContactResumePolicy.Submission.save(entry.packet,entry.retry,owner.token,
                            SystemClock.elapsedRealtime(),System.currentTimeMillis(),entry.attachment);
                        vault.saveSubmission(key,owner.name,owner.token,owner.circle,entry.packet,next,false);
                        if(complete)clearSentDraft(entry.packet);
                        if(complete&&entry.attachment)try{java.nio.file.Files.deleteIfExists(uploadFile(root,owner));}catch(IOException ignored){}
                        if(!complete)expected[0]=next;
                        return null;
                    }).get();
                }
                @Override public void upload()throws Exception{
                    ContactMedia.Transport transport=new ContactMediaTransport(owner.space,owner.token,gate::check,active);
                    ContactMedia.Client media=new ContactMedia.Client(ContactMedia.probe(transport),transport);
                    ContactMedia.Batch.deliver(uploadFile(root,owner),ContactMedia.parse(entry.preview),media,true);
                }
            },SystemClock::elapsedRealtime);
        }finally{DISPATCH.unlock();}
    }
    private void eraseChat(Scope old,boolean removeDescriptor){
        try{
            if(removeDescriptor){
                ensureCurrent(old);
                String raw=vault.get("chat-scope:"+old.name);
                if(raw!=null){
                    JSONObject descriptor=new JSONObject(raw);
                    if(old.space.equals(descriptor.optString("space"))&&old.actor.equals(descriptor.optString("actor"))
                        &&old.peer.equals(descriptor.optString("peer")))vault.put("chat-scope:"+old.name,null);
                }
            }
            synchronized(HISTORY_IO){history.remove(checked(old));}
            SUBMISSIONS.execute(()->{
                try{vault.put(submissionKey(old),null);java.nio.file.Files.deleteIfExists(uploadFile(old));}
                catch(Exception ignored){}
            });
        }catch(Exception ignored){}
    }
    private ContactChat.Client chatClient(Scope loaded,ContactChat.Scope checked,SyncPilot.ContactGate extra){
        SyncPilot.ContactGate gate=()->{
            if(!visible||!mediaResumed||scope!=loaded)throw new java.io.InterruptedIOException();
            extra.check();
            ensureCurrent(loaded);
        };
        return new ContactChat.Client(checked,(path,body)->{
            gate.check();
            try{return new ContactChat.HTTP(200,SyncPilot.contact(route(path),body,loaded.token,gate));}
            catch(SyncPilot.Problem problem){return new ContactChat.HTTP(problem.status,new JSONObject().put("error",problem.code));}
        });
    }
    private void openChat(Scope loaded,boolean online,long epoch)throws Exception {
        ContactChat.Scope checked=checked(loaded);
        ContactChat.Client client=chatClient(loaded,checked,()->{});
        List<ContactChat.Message> cached;
        synchronized(HISTORY_IO){cached=history.read(checked);}
        ContactResumePolicy.Submission stored=null;
        try{
            stored=SUBMISSIONS.submit(()->ContactResumePolicy.Submission.restore(vault.get(submissionKey(loaded)),client,
                loaded.token,SystemClock.elapsedRealtime(),System.currentTimeMillis())).get();
        }catch(InterruptedException stopped){Thread.currentThread().interrupt();throw stopped;}
        catch(java.util.concurrent.ExecutionException damaged){/* Never replay unverifiable data. */}
        ContactResumePolicy.Submission recovered=stored;
        ensureCurrent(loaded);
        runOnUiThread(()->{
            if(!visible||epoch!=foreground)return;
            if(scope!=null&&!sameConversation(scope,loaded)){
                MEMORY_DRAFT.clear();
                if(nativeMedia!=null)nativeMedia.pause();
                clearPending();confirmedPreviews.clear();quoteIDs.clear();dismissedLink=null;replying=null;
                list.removeAllViews();rowViews.clear();incomingViews.clear();outgoingLabels.clear();optimistic=null;olderView=null;emptyView=null;
                if(chatDialog!=null)chatDialog.dismiss();
                draft.setEnabled(true);draft.setText("");updateQuote();
                pendingSeen.clear();peerRead.clear();sentSeen.clear();shown=100;
            }
            scope=loaded;chat=client;valid=true;busy=false;chatVerified=online;chatCaughtUp=false;
            if(online)openFailures=0;
            draft.setEnabled(true);state.setVisibility(View.GONE);
            messages.clear();messages.addAll(cached);
            cursor=ContactChat.historyCursor(cached);
            if(pending==null&&recovered!=null){
                pending=recovered.packet;pendingPreview=recovered.preview;pendingRetry=recovered.retry;
                pendingKeepsDraft=true;pendingUpload=recovered.attachment;
                if(pendingRetry!=null)chatLimitedUntil=Math.max(chatLimitedUntil,pendingRetry.limitedUntil());
                for(ContactChat.Message row:messages)if(delivered(row)){completePending();break;}
            }
            if(online){restoreVerifiedDraft(loaded);probeMedia(loaded);}
            if(pending!=null)showStatus(tr("发送未确认。可以重试同一条消息，不会重复发送。"));
            updateSend();renderMessages(true,null);
            handler.removeCallbacks(heartbeat);
            if(online)handler.post(heartbeat);
        });
    }
    private final Runnable heartbeat=new Runnable(){
        int cycle=0;
        @Override public void run(){
            if(!visible||!valid)return;
            if(!chatMode)expirePeer();
            if(cycle++%5==0){refresh();if(chatMode)probeMedia(scope);}
            handler.postDelayed(this,1000);
        }
    };

    private void requestChatRefresh(){
        if(!visible||!valid||busy){pendingRefresh=true;return;}
        refresh();
    }
    private void refresh(){
        if(busy||!visible||!valid)return;
        if(chatMode&&(!mediaForeground()||!isPrivateReady()||opening||SystemClock.elapsedRealtime()<chatLimitedUntil))return;
        pendingRefresh=false;
        final long after=cursor,began=SystemClock.elapsedRealtime();
        final long epoch=foreground,network=networkVersion,submitted=sendVersion;
        final boolean recheck=chatMode&&!chatVerified;
        final ContactChat.Pending candidate=sending?null:pending;
        final Scope captured=scope;
        final ContactChat.Client chatClient=chat;
        final ContactLocationWire loc=location;
        busy=true;
        requests.execute(()->{
            try{
                if(chatMode){
                    if(epoch!=foreground||!mediaForeground())throw new java.io.InterruptedIOException();
                    ensureCurrent(captured);
                    if(recheck){
                        Scope refreshed=serverScope(captured.name,captured.token);
                        ensureCurrent(captured);
                        if(!samePair(captured,refreshed))throw new SyncPilot.Problem(409,"space_changed");
                    }
                    if(epoch!=foreground||!mediaForeground())throw new java.io.InterruptedIOException();
                    synchronized(HISTORY_IO){history.requireCursor(chatClient.scope,after);}
                    ContactChat.Page page=chatClient.poll(after);
                    ensureCurrent(captured);
                    final List<ContactChat.Message> saved;
                    if(page.messages.isEmpty())saved=null;
                    else synchronized(HISTORY_IO){ensureCurrent(captured);saved=history.append(chatClient.scope,page,after);}
                    runOnUiThread(()->{if(!isDestroyed()&&valid&&scope==captured){
                        busy=false;
                        if(pending==null&&!sending)state.setVisibility(View.GONE);
                        if(saved!=null){
                            boolean follow=nearBottom();
                            Long anchor=follow?null:firstVisible();
                            if(!follow)shown=Math.min(10_000,shown+Math.max(0,saved.size()-messages.size()));
                            for(ContactChat.Message row:page.messages){
                                if(delivered(row))completePending();
                                if(captured.actor.equals(row.sender))confirmedPreviews.remove(row.id);
                            }
                            messages.clear();messages.addAll(saved);
                            cursor=ContactChat.historyCursor(saved);
                            if(visible)renderMessages(follow,anchor);
                        }
                        if(visible&&epoch==foreground&&network==networkVersion&&isPrivateReady()&&mediaForeground()){
                            chatVerified=true;
                            if(recheck){restoreVerifiedDraft(captured);nativeMedia.foregroundResumed();}
                            chatCaughtUp=!page.more&&!pendingRefresh;
                            if(chatCaughtUp){
                                probeMedia(captured);
                                if(candidate!=null&&pending==candidate&&submitted==sendVersion&&!sending&&pendingRetry!=null
                                    &&(!pendingUpload||nativeMedia.available())&&!nativeMedia.busy()
                                    &&pendingRetry.take(SystemClock.elapsedRealtime()))sendChat();
                                if(nativeMedia!=null)nativeMedia.visibleThumbnails();
                            }
                            queueChatScan();
                        }
                        if(visible&&(pendingRefresh||page.more))handler.postDelayed(this::refresh,75);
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
                        if(fix.length()!=5||!ContactLocationWire.validFix(lat,lon,acc,measured)||
                            !ContactLocationWire.timelyFix(measured,System.currentTimeMillis()))
                            throw new IOException("invalid location payload");
                        incoming=new Point(lat,lon,acc,fix.getBoolean("approximate"));
                        until=began+response.remainingMs;
                    }
                    final Point point=incoming; final long limit=until;
                    runOnUiThread(()->{if(!isDestroyed()&&valid&&scope==captured){
                        busy=false;if(visible){peerPoint=point;peerUntil=limit;expirePeer();}
                    }});
                }
            }catch(ContactChat.HistoryDisk.Gap gap){
                runOnUiThread(()->{
                    if(isDestroyed()||!valid||scope!=captured)return;
                    busy=false;
                    boolean follow=nearBottom();Long anchor=follow?null:firstVisible();
                    messages.clear();messages.addAll(gap.verified);
                    cursor=ContactChat.historyCursor(messages);
                    if(visible){
                        showStatus(tr("正在重新读取聊天记录…"));
                        renderMessages(follow,anchor);
                        handler.postDelayed(this::refresh,75);
                    }
                });
            }catch(Exception e){
                runOnUiThread(()->{
                    if(isDestroyed()||scope!=captured)return;
                    busy=false;
                    if(chatMode&&epoch!=foreground){if(visible&&valid)requestChatRefresh();return;}
                    if(!chatMode&&visible)expirePeer();
                    if(scopeLost(e)){
                        if(chatMode&&pairGone(e))requests.execute(()->eraseChat(captured,true));
                        invalidate(e);
                    }else if(chatMode){
                        connectionFailed(e);
                        if(pending==null&&confirmedPreviews.isEmpty())showStatus(tr("连接不稳定，仍可查看本机消息。"));
                        if(visible&&pendingRefresh)handler.postDelayed(this::refresh,225);
                    }else state.setText(tr(problem(e)));
                });
            }
        });
    }

    private GradientDrawable surface(int color,int radius) {
        GradientDrawable d = new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;
    }
    private TextView textView(String value,int size,int color) {
        TextView v=new TextView(this);v.setText(value);v.setTextSize(size);v.setTextColor(color);
        v.setSaveEnabled(false);return v;
    }
    private Button tool(String title,String a11y,Runnable action) {
        Button b=new Button(this);b.setText(tr(title));b.setAllCaps(false);b.setContentDescription(tr(a11y));
        b.setMinimumWidth(0);b.setMinimumHeight(0);b.setMinWidth(0);b.setMinHeight(0);b.setPadding(dp(8),0,dp(8),0);
        b.setTextColor(chatAccent);
        b.setTextSize(15);b.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        PartnerChrome.fill(b,chatPaper,chatAccent,24,false);
        b.setOnClickListener(w->action.run()); return b;
    }
    private Button chatSymbol(int icon,String description,Runnable action){
        Button control=tool("",description,action);
        android.graphics.drawable.Drawable mark=getDrawable(icon).mutate();mark.setTint(chatInk);
        mark.setBounds(0,0,dp(22),dp(22));
        control.setPadding(dp(13),dp(13),dp(13),dp(13));
        control.setCompoundDrawablesRelative(mark,null,null,null);
        control.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        return control;
    }
    private void buildChat(LinearLayout root){
        root.removeAllViews();
        boolean dark=(getResources().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES;
        chatPaper=dark?0xff21252a:Color.WHITE;chatCanvas=dark?0xff121518:0xfff0f2ef;
        chatMine=dark?0xff20463d:0xffdcf6d3;chatInk=dark?0xfff2f3f1:0xff17201a;
        chatMuted=dark?0xffb5c1bd:0xff52645a;chatAccent=dark?0xff3aa982:0xff277553;
        root.setBackgroundColor(chatCanvas);root.setFocusableInTouchMode(true);
        LinearLayout top=new LinearLayout(this); top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(12),dp(5),dp(12),dp(5));
        Button back=chatSymbol(R.drawable.ic_back,"返回",this::leaveConversation);
        top.addView(back,new LinearLayout.LayoutParams(dp(48),dp(48)));
        TextView name=textView(tr("两人聊天"),17,chatInk);name.setGravity(Gravity.CENTER);name.setTypeface(null,Typeface.BOLD);
        name.setMaxLines(2);name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        top.addView(name,new LinearLayout.LayoutParams(0,-2,1));
        searchButton=chatSymbol(R.drawable.ic_search,"搜索聊天记录",this::searchChat);searchButton.setEnabled(false);searchButton.setAlpha(.45f);
        top.addView(searchButton,new LinearLayout.LayoutParams(dp(48),dp(48)));
        root.addView(top,new LinearLayout.LayoutParams(-1,-2));
        root.addView(state,new LinearLayout.LayoutParams(-1,-2));
        state.setTextColor(chatMuted);state.setTextSize(13);
        FrameLayout timeline=new FrameLayout(this);
        scroll=new ScrollView(this);scroll.setSaveEnabled(false);scroll.setFillViewport(true);
        scroll.setOnClickListener(view->hideKeyboard());
        scroll.setOnTouchListener((view,event)->{
            if(event.getActionMasked()==android.view.MotionEvent.ACTION_DOWN||event.getActionMasked()==android.view.MotionEvent.ACTION_MOVE)suppressAutoThumbs=false;
            return false;
        });
        if(Build.VERSION.SDK_INT<30)scroll.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            int prior=ob-ot;
            if(visible&&prior>0&&prior!=b-t&&list!=null&&list.getHeight()-prior-scroll.getScrollY()<=dp(68))goLatest();
        });
        scroll.setOnScrollChangeListener((v,x,y,oldX,oldY)->{queueChatScan();updateLatest();if(nativeMedia!=null&&!suppressAutoThumbs)nativeMedia.visibleThumbnails();});
        list=column(this);list.setGravity(Gravity.BOTTOM);list.setOnClickListener(view->hideKeyboard());
        scroll.addView(list,new ScrollView.LayoutParams(-1,-2));
        timeline.addView(scroll,new FrameLayout.LayoutParams(-1,-1));
        latest=tool("↓",tr("回到最新消息"),()->scroll.post(()->goLatest()));
        latest.setBackground(surface(chatPaper,24));latest.setTextColor(chatInk);latest.setVisibility(View.GONE);
        FrameLayout.LayoutParams floating=new FrameLayout.LayoutParams(dp(48),dp(48),Gravity.BOTTOM|Gravity.END);
        floating.setMargins(0,0,dp(7),dp(8));timeline.addView(latest,floating);
        root.addView(timeline,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout tray=column(this);
        tray.setPadding(0,dp(3),0,dp(4));
        root.addView(tray,new LinearLayout.LayoutParams(-1,-2));
        quoteBar=new LinearLayout(this);quoteBar.setGravity(Gravity.CENTER_VERTICAL);
        quoteBar.setBackground(surface(chatPaper,10));
        quoted=textView("",13,chatMuted);quoted.setMaxLines(2);quoted.setPadding(dp(10),dp(7),dp(3),dp(7));
        quoteBar.addView(quoted,new LinearLayout.LayoutParams(0,-2,1));
        quoteBar.addView(tool("×",tr("取消引用"),()->{if(pending==null){replying=null;updateQuote();}}),
            new LinearLayout.LayoutParams(dp(44),dp(44)));
        tray.addView(quoteBar,new LinearLayout.LayoutParams(-1,-2));quoteBar.setVisibility(View.GONE);
        linkBar=new LinearLayout(this);linkBar.setGravity(Gravity.CENTER_VERTICAL);
        linkBar.setBackground(surface(chatPaper,10));
        linkCaption=textView("",13,chatMuted);linkCaption.setMaxLines(2);
        linkCaption.setPadding(dp(12),dp(7),dp(3),dp(7));
        linkBar.addView(linkCaption,new LinearLayout.LayoutParams(0,-2,1));
        makePreview=tool("生成预览","生成预览",this::generateLinkCard);
        linkBar.addView(makePreview,new LinearLayout.LayoutParams(-2,dp(48)));
        linkBar.addView(tool("×","隐藏链接预览",()->{
            ChatLinkPreview link=ChatLinkPreview.first(draft==null?null:draft.getText().toString());
            dismissedLink=link==null?null:link.exact;generatedLink=null;cancelLinkLookup();updateLinkCard();
        }),new LinearLayout.LayoutParams(dp(48),dp(48)));
        tray.addView(linkBar,new LinearLayout.LayoutParams(-1,-2));linkBar.setVisibility(View.GONE);
        LinearLayout composer=new LinearLayout(this);composer.setGravity(Gravity.BOTTOM);
        composer.setBaselineAligned(false);composer.setPadding(0,dp(6),0,dp(4));
        attachment=tool("+",tr("聊天附件"),this::chatAttachments);
        attachment.setTextSize(25);attachment.setTextColor(chatAccent);
        PartnerChrome.fill(attachment,chatPaper,chatAccent,24,false);
        LinearLayout.LayoutParams attach=new LinearLayout.LayoutParams(dp(48),dp(48));
        attach.setMarginEnd(dp(8));composer.addView(attachment,attach);
        draft=new EditText(this);draft.setHint(tr("输入消息"));draft.setTextColor(chatInk);draft.setHintTextColor(chatMuted);
        draft.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE|InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        draft.setMaxLines(5);draft.setMinHeight(dp(48));draft.setEnabled(false);draft.setTextSize(16);
        draft.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4000)});
        draft.setSaveEnabled(false);draft.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        draft.setPadding(dp(15),dp(9),dp(15),dp(9));draft.setBackground(surface(chatPaper,22));
        draft.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence t,int s,int c,int a){}
            public void onTextChanged(CharSequence t,int s,int b,int c){updateSend();updateLinkCard();}
            public void afterTextChanged(Editable x){}
        });
        composer.addView(draft,new LinearLayout.LayoutParams(0,-2,1));
        installTrailingComposer(composer,nativeMedia::takePhoto,nativeMedia::voice);
        tray.addView(composer,new LinearLayout.LayoutParams(-1,-2));
        byteHint=textView("",12,chatMuted);tray.addView(byteHint,new LinearLayout.LayoutParams(-1,-2));byteHint.setVisibility(View.GONE);
        abandon=tool("放弃发送","放弃发送",()->{
            if(sending||pending==null)return;
            Scope owner=scope;
            ContactChat.Pending packet=pending;
            sending=true;pendingRetry=null;sendVersion++;updateSend();
            SUBMISSIONS.execute(()->{
                boolean cleared;
                try{updateSubmission(owner,packet,null,false);cleared=true;}
                catch(Exception failed){cleared=false;}
                boolean confirmed=cleared;
                runOnUiThread(()->{
                    if(isDestroyed()||owner!=scope||pending!=packet)return;
                    sending=false;
                    if(confirmed)clearPending();
                    updateSend();renderMessages(nearBottom(),null);
                    showStatus(tr(confirmed?"已取消本机重试，已到达对方的消息不会撤回。":"无法更新本机待发消息，请重试。"));
                    requestChatRefresh();
                });
            });
        });
        tray.addView(abandon,new LinearLayout.LayoutParams(-1,dp(48)));abandon.setVisibility(View.GONE);
        updateSend();
    }
    private void installTrailingComposer(LinearLayout composer,Runnable openCamera,Runnable recordVoice){
        camera=composerIcon(R.drawable.ic_chat_camera,"拍照",openCamera);
        voice=composerIcon(R.drawable.ic_chat_microphone,"录制语音",recordVoice);
        addTrailingTool(composer,camera);addTrailingTool(composer,voice);
        send=tool("↑","发送",this::sendChat);
        send.setTextColor(Color.WHITE);send.setTextSize(18);
        addTrailingTool(composer,send);
    }
    private View composerIcon(int asset,String description,Runnable action){
        android.widget.ImageButton button=new android.widget.ImageButton(this);
        button.setImageResource(asset);button.setContentDescription(tr(description));
        button.setScaleType(android.widget.ImageView.ScaleType.CENTER_INSIDE);
        button.setPadding(dp(13),dp(13),dp(13),dp(13));
        button.setColorFilter(chatAccent);PartnerChrome.fill(button,chatPaper,chatAccent,24,false);
        button.setOnClickListener(v->action.run());button.setVisibility(View.GONE);return button;
    }
    private void addTrailingTool(LinearLayout composer,View button){
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(dp(48),dp(48));
        params.setMarginStart(dp(8));composer.addView(button,params);
    }
    private void probeMedia(Scope current){
        if(nativeMedia==null||current==null||!chatVerified||!mediaForeground()||!isPrivateReady()||nativeMedia.available()||mediaProbeRunning||
            SystemClock.elapsedRealtime()<Math.max(nextMediaProbe,mediaLimitedUntil))return;
        mediaProbeRunning=true;final int epoch=mediaGeneration;
        requests.execute(()->{
            ContactMediaUi.Session result=null;
            Exception failure=null;
            try{
                ContactMedia.Transport t=new ContactMediaTransport(current.space,current.token,()->{
                    if(!mediaForeground()||scope!=current)throw new IOException("media scope changed");
                    if(!chatVerified)throw new ContactResumePolicy.RecheckingAccess();
                    ensureCurrent(current);
                },()->mediaForeground()&&scope==current);
                ContactMedia.Caps caps=ContactMedia.probe(t);
                result=new ContactMediaUi.Session(draftScope(current),current.space,current.actor,current.peer,current.circle,new ContactMedia.Client(caps,t));
            }catch(Exception disabled){failure=disabled;}
            final Exception problem=failure;
            ContactMediaUi.Session accepted=result;
            runOnUiThread(()->{
                if(epoch!=mediaGeneration)return;
                mediaProbeRunning=false;
                long now=SystemClock.elapsedRealtime();
                if(ContactResumePolicy.limited(problem))mediaLimitedUntil=now+70_000L;
                nextMediaProbe=now+(ContactResumePolicy.recoverable(problem)?
                    Math.min(60_000L,2_000L<<Math.min(5,mediaFailures++)):60_000L);
                if(accepted!=null&&scope==current&&chatVerified&&mediaForeground()&&isPrivateReady()){
                    mediaFailures=0;
                    nativeMedia.resume(accepted);replaceMediaRows();
                    if(chatCaughtUp&&!busy&&!pendingRefresh&&pendingUpload&&!sending)requestChatRefresh();
                }
            });
        });
    }
    private void replaceMediaRows(){
        if(list==null)return;
        boolean follow=nearBottom();Long anchor=follow?null:firstVisible();
        for(ContactChat.Message item:messages){
            if(ContactMedia.parse(ContactChat.splitQuote(item.text).body)==null)continue;
            View old=rowViews.remove(item.seq);if(old!=null)list.removeView(old);
            incomingViews.remove(item.seq);outgoingLabels.remove(item.seq);
        }
        renderMessages(follow,anchor);
    }
    boolean mediaForeground(){return chatMode&&visible&&mediaResumed&&!isFinishing()&&!isDestroyed();}
    boolean mediaAutoloadAllowed(){return chatVerified&&!suppressAutoThumbs&&isPrivateReady();}
    boolean mediaCanStart(){return chatVerified&&isPrivateReady()&&canAttach(scope);}
    String mediaText(String key){return tr(key);}
    String mediaFormat(String key,Object... values){return LocalCopy.format(lang,key,values);}
    void mediaStatus(String local){showStatus(local);}
    void mediaClearStatus(){if(state!=null&&visible&&pending==null)state.setVisibility(View.GONE);}
    void mediaUpdate(){updateSend();}
    void mediaSend(ContactMedia.Batch batch){
        if(!isPrivateReady()||!canAttach(scope)||nativeMedia.busy())return;
        try{sendChatBody(batch.message.body(),true,batch);}
        catch(Exception invalid){showStatus(tr("聊天附件暂不可用。"));}
    }
    private void rememberDraft() {
        if(!chatMode||!valid||scope==null||draft==null)return;
        String value=draft.getText().toString();
        if(value.isEmpty()&&replying==null&&pending==null)return;
        try{
            MEMORY_DRAFT.hold(draftScope(scope),new DraftReplay(value,replying,pending,
                pendingPreview,pendingDraftSnapshot,pendingReply,pendingKeepsDraft),SystemClock.elapsedRealtime());
            DRAFT_CLOCK.removeCallbacks(EXPIRE_DRAFT);
            DRAFT_CLOCK.postDelayed(EXPIRE_DRAFT,ContactResumePolicy.OneDraft.TTL);
        }catch(Exception noDraft){MEMORY_DRAFT.clear();}
    }
    private void leaveConversation(){
        if(!chatMode){finish();return;}
        if(isPrivateReady()){
            rememberDraft();
            hideKeyboard();
            setResult(RESULT_OK,new Intent().putExtra(ConversationLayout.RETURN_TO_HUB,true));
        }
        finish();
    }
    @Override protected void privateBack(){
        if(chatMode&&keyboardShown()){hideKeyboard();return;}
        leaveConversation();
    }
    private boolean keyboardShown(){
        if(Build.VERSION.SDK_INT<30||draft==null)return false;
        WindowInsets current=draft.getRootWindowInsets();
        return current!=null&&current.isVisible(WindowInsets.Type.ime());
    }
    private LinearLayout conversationRoot(){
        LinearLayout root=column(this);root.setSaveEnabled(false);
        int sides=dp(12),top=dp(3),bottom=dp(4);
        root.setPadding(sides,top,sides,bottom);
        if(Build.VERSION.SDK_INT>=30){
            getWindow().setDecorFitsSystemWindows(false);
            getWindow().setStatusBarColor(Color.TRANSPARENT);
            getWindow().setNavigationBarColor(Color.TRANSPARENT);
            root.setOnApplyWindowInsetsListener((view,insets)->{
                android.graphics.Insets safe=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
                android.graphics.Insets gesture=insets.getInsets(WindowInsets.Type.mandatorySystemGestures());
                int ime=insets.getInsets(WindowInsets.Type.ime()).bottom;
                int soft=ConversationLayout.bottomSpace(safe.bottom,gesture.bottom,ime);
                if(soft!=appliedSystemBottom){
                    appliedSystemBottom=soft;
                    if(scroll!=null&&nearBottom())followNextViewport();
                }
                root.setPadding(sides+safe.left,top+safe.top,sides+safe.right,bottom+soft);
                return WindowInsets.CONSUMED;
            });
        }
        setContentView(root);
        root.requestApplyInsets();
        return root;
    }
    private View.OnLayoutChangeListener followViewport;
    private void followNextViewport(){
        if(followViewport!=null)return;
        followViewport=(v,left,top,right,bottom,oldLeft,oldTop,oldRight,oldBottom)->{
            scroll.removeOnLayoutChangeListener(followViewport);followViewport=null;
            if(visible)goLatest();
        };
        scroll.addOnLayoutChangeListener(followViewport);
    }
    @Override public void onWindowFocusChanged(boolean focus){
        super.onWindowFocusChanged(focus);
        if(chatMode&&focus)
            WindowChrome.appearance(getWindow(),(getResources().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES);
        locationFocused=focus;if(focus)queueChatScan();if(sensor!=null)sensor.onHostWindowFocusChanged(focus);
    }
    private boolean nearBottom(){return list==null||list.getHeight()-scroll.getHeight()-scroll.getScrollY()<=dp(68);}
    private Long firstVisible(){
        if(scroll==null)return null;
        int y=scroll.getScrollY();
        Long best=null;int top=Integer.MAX_VALUE;
        for(Map.Entry<Long,View> e:rowViews.entrySet()){
            View v=e.getValue();if(v.getBottom()>y&&v.getTop()<top){best=e.getKey();top=v.getTop();}
        }
        return best;
    }
    private void goLatest(){
        if(!visible||list==null)return;
        scroll.scrollTo(0,Math.max(0,list.getHeight()-scroll.getHeight()));updateLatest();queueChatScan();
    }
    private void updateLatest(){if(latest!=null)latest.setVisibility(nearBottom()?View.GONE:View.VISIBLE);}
    private void showStatus(String text){state.setText(text);state.setVisibility(View.VISIBLE);}
    private void hideKeyboard(){
        if(draft==null)return;
        InputMethodManager m=getSystemService(InputMethodManager.class);
        if(m!=null)m.hideSoftInputFromWindow(draft.getWindowToken(),0);
        draft.clearFocus();
    }
    private void updateQuote(){
        if(quoteBar!=null){
            quoteBar.setVisibility(replying==null?View.GONE:View.VISIBLE);
            quoted.setText(replying==null?"":tr("引用消息")+" · "+excerpt(replying.text));
            updateSend();
        }
    }
    private void updateSend(){
        if(send==null||draft==null)return;
        String raw=draft.getText().toString();
        int bytes=0;
        try{if(!raw.isEmpty())bytes=ContactChat.wireBytes(ContactChat.quoted(raw,replying==null?null:excerpt(replying.text)));}
        catch(Exception invalid){bytes=ContactChat.Kind.CHAT.maxPlain+1;}
        if(byteHint!=null){
            byteHint.setVisibility(bytes>=3600?View.VISIBLE:View.GONE);
            byteHint.setText(bytes+" / 4000 "+tr("字节"));
            byteHint.setTextColor(bytes>4000?0xffbc3d42:chatMuted);
        }
        boolean mediaReady=nativeMedia!=null&&nativeMedia.available();
        boolean ready=valid&&!sending&&(nativeMedia==null||!nativeMedia.busy())&&(pending!=null||!raw.trim().isEmpty()&&bytes<=ContactChat.Kind.CHAT.maxPlain);
        java.util.List<ConversationLayout.Trailing> tail=java.util.Arrays.asList(
            ConversationLayout.trailing(!raw.trim().isEmpty(),pending!=null,mediaReady&&camera!=null,mediaReady&&voice!=null&&nativeMedia.voiceAvailable()));
        send.setVisibility(tail.contains(ConversationLayout.Trailing.SEND)||tail.contains(ConversationLayout.Trailing.RETRY)?View.VISIBLE:View.GONE);
        if(camera!=null){camera.setVisibility(tail.contains(ConversationLayout.Trailing.CAMERA)?View.VISIBLE:View.GONE);camera.setEnabled(canAttach(scope));}
        if(voice!=null){voice.setVisibility(tail.contains(ConversationLayout.Trailing.VOICE)?View.VISIBLE:View.GONE);voice.setEnabled(canAttach(scope));}
        send.setEnabled(ready);send.setText(pending!=null?"↻":"↑");
        if(attachment!=null)attachment.setEnabled(canAttach(scope)&&(nativeMedia==null||!nativeMedia.busy()));
        send.setContentDescription(tr(pending!=null?"重试":"发送"));
        if(abandon!=null)abandon.setVisibility(pending!=null&&!sending?View.VISIBLE:View.GONE);
        send.setBackground(new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x30ffffff),surface(ready?chatAccent:0xff89938e,24),surface(Color.WHITE,24)));
    }
    private String stamp(long sent,boolean day){
        return DateTimeFormatter.ofPattern(day?"MM-dd HH:mm":"HH:mm",LocalCopy.locale(lang))
            .withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(sent));
    }
    private void renderMessages(boolean follow,Long anchor){
        int start=Math.max(0,messages.size()-shown);
        Set<Long> desired=new HashSet<>();
        for(int index=start;index<messages.size();index++)desired.add(messages.get(index).seq);
        java.util.Iterator<Map.Entry<Long,View>> iterator=rowViews.entrySet().iterator();
        while(iterator.hasNext()){
            Map.Entry<Long,View> item=iterator.next();
            if(desired.contains(item.getKey()))continue;
            list.removeView(item.getValue());incomingViews.remove(item.getKey());outgoingLabels.remove(item.getKey());iterator.remove();
        }
        if(start>0&&olderView==null){
            olderView=tool("查看更早的消息","查看更早的消息",()->{
                Long retain=firstVisible();shown=Math.min(10_000,shown+100);renderMessages(false,retain);
            });
            list.addView(olderView,0,new LinearLayout.LayoutParams(-1,dp(44)));
        }else if(start==0&&olderView!=null){list.removeView(olderView);olderView=null;}
        if(messages.isEmpty()&&confirmedPreviews.isEmpty()&&pendingPreview==null&&emptyView==null){
            TextView empty=textView(tr("还没有消息"),14,chatMuted);empty.setGravity(Gravity.CENTER);emptyView=empty;
            list.addView(emptyView,new LinearLayout.LayoutParams(-1,dp(64)));
        }else if(emptyView!=null&&(!messages.isEmpty()||!confirmedPreviews.isEmpty()||pendingPreview!=null)){
            list.removeView(emptyView);emptyView=null;
        }
        int position=olderView==null?0:1;
        for(int index=start;index<messages.size();index++){
            ContactChat.Message msg=messages.get(index);
            if(msg.sent<1||msg.sent>4_102_444_800_000L)continue;
            if(rowViews.containsKey(msg.seq)){position++;continue;}
            LinearLayout cell=column(this);
            Long earlier=index>0?messages.get(index-1).sent:null;
            if(ContactChat.startsTimeGroup(msg.sent,earlier,ZoneId.systemDefault())){
                TextView day=textView(stamp(msg.sent,true),12,chatMuted);day.setGravity(Gravity.CENTER);
                cell.addView(day,new LinearLayout.LayoutParams(-1,dp(32)));
            }
            boolean self=scope!=null&&scope.actor.equals(msg.sender);
            ContactChat.Quote parsed=ContactChat.splitQuote(msg.text);
            LinearLayout row=new LinearLayout(this);row.setGravity(self?Gravity.END:Gravity.START);
            LinearLayout bubble=column(this);
            int limit=Math.min(dp(480),Math.round(getResources().getDisplayMetrics().widthPixels*.76f));
            bubble.setPadding(dp(11),dp(7),dp(11),dp(5));bubble.setBackground(surface(self?chatMine:chatPaper,13));
            if(parsed.quote!=null){
                TextView q=textView(parsed.quote,13,chatMuted);q.setMaxWidth(limit-dp(22));q.setMaxLines(2);
                q.setPadding(dp(6),dp(4),dp(6),dp(4));q.setBackground(surface(chatCanvas,5));
                q.setOnClickListener(v->goToQuote(msg,parsed.quote));q.setFocusable(true);
                q.setContentDescription(tr("查看原消息")+" · "+parsed.quote);
                bubble.addView(q,new LinearLayout.LayoutParams(-2,-2));
            }
            ChatLocation place=ChatLocation.parse(parsed.body);
            ContactMedia.Message media=ContactMedia.parse(parsed.body);
            ChatLinkMetadata.Card receivedLink=ChatLinkMetadata.parse(parsed.body);
            if(receivedLink!=null){/* The nested link card below is the message. */}
            else if(media!=null&&nativeMedia!=null){
                nativeMedia.render(bubble,media,msg.sender,chatCanvas,chatPaper,chatInk);
            }else if(place==null){
                TextView line=textView(parsed.body,16,chatInk);line.setMaxWidth(limit-dp(22));
                bubble.addView(line,new LinearLayout.LayoutParams(-2,-2));
            }else{
                String title=place.label.isEmpty()?tr("地点"):place.label;
                TextView line=textView(title,16,chatInk);line.setMaxWidth(limit-dp(22));
                line.setTypeface(null,Typeface.BOLD);line.setMaxLines(3);
                bubble.addView(line,new LinearLayout.LayoutParams(-2,-2));
                Scope captured=scope;
                Button maps=tool("在地图中打开","在地图中打开",()->openChatMap(captured,place));
                maps.setTextColor(chatAccent);
                maps.setBackground(surface(chatCanvas,11));
                LinearLayout.LayoutParams mapAction=new LinearLayout.LayoutParams(-2,dp(44));
                mapAction.topMargin=dp(5);
                bubble.addView(maps,mapAction);
            }
            if(media==null&&place==null){
                ChatLinkPreview link=receivedLink==null?ChatLinkPreview.first(parsed.body):receivedLink.link;
                if(link!=null)bubble.addView(messageLink(link,receivedLink),new LinearLayout.LayoutParams(-2,-2));
            }
            TextView receipt=textView("",11,chatMuted);
            updateReceipt(receipt,msg,self);
            LinearLayout.LayoutParams tail=new LinearLayout.LayoutParams(-2,-2);tail.gravity=Gravity.END;
            bubble.addView(receipt,tail);
            if(self)outgoingLabels.put(msg.seq,receipt);else incomingViews.put(msg.seq,bubble);
            bubble.setOnClickListener(w->hideKeyboard());
            bubble.setOnLongClickListener(w->{messageMenu(msg);return true;});
            ChatReplySwipe gesture=new ChatReplySwipe(this,()->beginReply(msg));
            gesture.addView(bubble,new FrameLayout.LayoutParams(-2,-2));
            row.addView(gesture,new LinearLayout.LayoutParams(-2,-2));
            row.setPadding(0,dp(3),0,dp(4));cell.addView(row,new LinearLayout.LayoutParams(-1,-2));
            list.addView(cell,position++,new LinearLayout.LayoutParams(-1,-2));
            rowViews.put(msg.seq,cell);
        }
        renderOptimistic();
        searchButton.setEnabled(!messages.isEmpty());searchButton.setAlpha(messages.isEmpty()?.45f:1f);
        scroll.post(()->{
            if(!visible)return;
            if(follow)goLatest();
            else if(anchor!=null&&rowViews.containsKey(anchor))scroll.scrollTo(0,rowViews.get(anchor).getTop());
            queueChatScan();updateLatest();
        });
    }
    private void renderOptimistic(){
        // Regular rows retain their Views; only the tiny unmatched local tail is redrawn.
        if(optimistic==null){optimistic=column(this);list.addView(optimistic,new LinearLayout.LayoutParams(-1,-2));}
        optimistic.removeAllViews();
        for(String value:confirmedPreviews.values())preview(value,tr("已发送"));
        if(pendingPreview!=null)preview(pendingPreview,tr(sending?"正在发送…":"未确认"));
    }
    private void preview(String body,String delivery){
        LinearLayout row=new LinearLayout(this);row.setGravity(Gravity.END);
        LinearLayout bubble=column(this);bubble.setBackground(surface(chatMine,13));
        bubble.setPadding(dp(11),dp(7),dp(11),dp(6));
        ChatLocation place=ChatLocation.parse(ContactChat.splitQuote(body).body);
        ContactMedia.Message media=ContactMedia.parse(ContactChat.splitQuote(body).body);
        ChatLinkMetadata.Card link=ChatLinkMetadata.parse(ContactChat.splitQuote(body).body);
        TextView content=textView(link!=null?link.link.domain:media==null?(place==null?ContactChat.splitQuote(body).body:place.label.isEmpty()?tr("地点"):place.label):
            tr(media.voice()?"语音消息":"聊天照片"),16,chatInk);
        content.setMaxWidth(Math.min(dp(480),Math.round(getResources().getDisplayMetrics().widthPixels*.72f)));
        bubble.addView(content);TextView status=textView(delivery,11,chatMuted);status.setGravity(Gravity.END);bubble.addView(status);
        row.addView(bubble,new LinearLayout.LayoutParams(-2,-2));row.setPadding(0,dp(3),0,dp(4));
        optimistic.addView(row,new LinearLayout.LayoutParams(-1,-2));
    }
    private void updateReceipt(TextView view,ContactChat.Message msg,boolean own){
        boolean read=peerRead.contains(msg.seq);
        view.setText(stamp(msg.sent,false)+(own?(read?"  ✓✓":"  ✓"):""));
        view.setContentDescription(stamp(msg.sent,false)+(own?" "+tr(read?"已读":"已发送"):""));
        if(own&&read)view.setTextColor(chatAccent);
    }
    private void secureAlert(AlertDialog dialog) {
        if(!isPrivateReady())return;
        cancelPlaceSearch();
        if(chatDialog!=null)chatDialog.dismiss();
        trackPrivateDialog(dialog);
        chatDialog=dialog;
        dialog.setOnDismissListener(it->{
            if(chatDialog==dialog){chatDialog=null;cancelPlaceSearch();}
            handler.post(this::queueChatScan);
        });
        if(dialog.getWindow()!=null)dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.show();
        if(dialog.getWindow()!=null)dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }
    private void messageMenu(ContactChat.Message msg){
        hideKeyboard();
        String body=ContactChat.splitQuote(msg.text).body;
        ChatLocation locationMessage=ChatLocation.parse(body);
        ContactMedia.Message mediaMessage=ContactMedia.parse(body);
        Scope captured=scope;
        String[] actions=mediaMessage!=null?new String[]{tr("回复")}:new String[]{tr("回复"),tr(locationMessage==null?"复制消息":"在地图中打开")};
        secureAlert(new AlertDialog.Builder(this).setItems(actions,(d,n)->{
            if(!visible||!valid)return;
            if(n==0&&pending==null){
                beginReply(msg);
            }else if(n==1&&locationMessage!=null){
                openChatMap(captured,locationMessage);
            }else if(n==1){
                ClipboardManager clipboard=getSystemService(ClipboardManager.class);
                if(clipboard!=null)clipboard.setPrimaryClip(ClipData.newPlainText(tr("复制消息"),(ChatLinkMetadata.parse(body)==null?body:ChatLinkMetadata.parse(body).link.exact)));
                if(Build.VERSION.SDK_INT<33)Toast.makeText(this,tr("已复制"),Toast.LENGTH_SHORT).show();
            }
        }).setNegativeButton(tr("取消"),null).create());
    }
    private void beginReply(ContactChat.Message message){
        if(!isPrivateReady()||!visible||!valid||draft==null||pending!=null||scope==null||!messages.contains(message))return;
        replying=message;updateQuote();draft.requestFocus();
        draft.post(()->{
            if(!isPrivateReady()||replying!=message)return;
            InputMethodManager ime=getSystemService(InputMethodManager.class);
            if(ime!=null)ime.showSoftInput(draft,InputMethodManager.SHOW_IMPLICIT);
        });
    }
    private void goToQuote(ContactChat.Message row,String snippet){
        if(!isPrivateReady()||!valid||scope==null)return;
        ContactChat.Message target=ChatReplyTarget.match(messages,row.seq,quoteIDs.get(row.id),snippet,item->excerpt(item.text));
        int position=target==null?-1:messages.indexOf(target);
        if(position<0||messages.size()-position>Math.max(800,shown)){
            showStatus(tr("未找到原消息，请查看更早的消息。"));return;
        }
        hideKeyboard();
        suppressAutoThumbs=true;
        shown=Math.max(shown,messages.size()-position);
        renderMessages(false,target.seq);
    }
    private void updateLinkCard(){
        if(linkBar==null||draft==null)return;
        String original=draft.getText().toString();
        ChatLinkPreview value=ChatLinkPreview.first(original);
        String onlyLink=value!=null&&value.exact.equals(original.trim())?value.exact:null;
        if(!java.util.Objects.equals(onlyLink,previewActiveURL))cancelLinkLookup();
        if(generatedLink!=null&&!generatedLink.link.exact.equals(onlyLink))generatedLink=null;
        if(original.isEmpty())dismissedLink=null;
        boolean show=value!=null&&!value.exact.equals(dismissedLink);
        linkBar.setVisibility(show?View.VISIBLE:View.GONE);
        makePreview.setVisibility(show&&onlyLink!=null&&generatedLink==null&&ChatLinkMetadata.publicLookup(value)!=null?View.VISIBLE:View.GONE);
        makePreview.setEnabled(previewActiveURL==null);
        String detail=value==null?"":value.domain+(value.path.isEmpty()?"":"\n"+value.path);
        linkCaption.setText(!show?"":generatedLink==null?detail:(generatedLink.title.isEmpty()?generatedLink.link.domain:generatedLink.title)
            +"\n"+generatedLink.link.domain);
    }
    private void cancelLinkLookup(){
        previewGeneration++;previewActiveURL=null;
        if(linkJob!=null){linkJob.cancel(true);linkJob=null;}
    }
    private void generateLinkCard(){
        if(!isPrivateReady()||!mediaForeground()||!valid||linkNetwork.isShutdown()||draft==null)return;
        ChatLinkPreview value=ChatLinkPreview.first(draft.getText().toString());
        if(value==null||!value.exact.equals(draft.getText().toString().trim())||
            ChatLinkMetadata.publicLookup(value)==null||value.exact.equals(dismissedLink))return;
        cancelLinkLookup();previewActiveURL=value.exact;int epoch=previewGeneration;makePreview.setEnabled(false);
        final Scope owner=scope;
        linkJob=linkNetwork.submit(()->{
            ChatLinkMetadata.Card reply=null;
            try{reply=ChatLinkMetadata.lookup(value,()->mediaForeground()&&scope==owner&&value.exact.equals(previewActiveURL)&&
                !Thread.currentThread().isInterrupted());}
            catch(Exception ignored){}
            ChatLinkMetadata.Card produced=reply;
            runOnUiThread(()->{
                if(epoch!=previewGeneration)return;
                previewActiveURL=null;linkJob=null;
                if(!isPrivateReady()||!mediaForeground()||scope!=owner)return;
                generatedLink=produced;
                if(produced==null)showStatus(tr("无法生成链接预览，将保留原链接。"));
                else mediaClearStatus();
                updateLinkCard();
            });
        });
    }
    private View messageLink(ChatLinkPreview link,ChatLinkMetadata.Card details){
        LinearLayout card=column(this);
        card.setPadding(dp(10),dp(8),dp(10),dp(8));card.setMinimumHeight(dp(48));card.setFocusable(true);
        card.setBackground(surface(chatCanvas,10));
        int width=Math.min(dp(250),getResources().getDisplayMetrics().widthPixels*58/100);
        if(details!=null&&!details.title.isEmpty()){
            TextView line=textView(details.title,15,chatInk);line.setTypeface(null,Typeface.BOLD);
            line.setMaxLines(2);line.setEllipsize(android.text.TextUtils.TruncateAt.END);line.setMaxWidth(width);
            card.addView(line,new LinearLayout.LayoutParams(-2,-2));
        }
        String detail=details==null?link.path:details.summary;
        if(!detail.isEmpty()){
            TextView summary=textView(detail,13,chatMuted);summary.setMaxLines(2);
            summary.setEllipsize(android.text.TextUtils.TruncateAt.END);summary.setMaxWidth(width);
            card.addView(summary,new LinearLayout.LayoutParams(-2,-2));
        }
        TextView domain=textView(link.domain,13,chatAccent);
        domain.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_chat_link,0,0,0);
        android.graphics.drawable.Drawable[] icons=domain.getCompoundDrawablesRelative();
        if(icons[0]!=null)icons[0].setTint(chatAccent);
        domain.setCompoundDrawablePadding(dp(6));domain.setSingleLine(true);
        domain.setEllipsize(android.text.TextUtils.TruncateAt.END);domain.setMaxWidth(width);
        card.addView(domain,new LinearLayout.LayoutParams(-2,-2));
        card.setContentDescription(tr("打开网页链接")+" · "+link.domain);
        card.setOnClickListener(v->openChatLink(link));
        return card;
    }
    private void openChatLink(ChatLinkPreview link){
        if(!isPrivateReady()||!visible||!valid)return;
        Scope owner=scope;
        hideKeyboard();
        privateDialog().setTitle(tr("打开网页链接？")).setMessage(link.domain+(link.path.isEmpty()?"":"\n"+link.path))
            .setNegativeButton(tr("取消"),null).setPositiveButton(tr("打开网页链接"),(d,n)->{
                if(!isPrivateReady()||!valid||scope!=owner)return;
                try{launchPrivateExternal(browserFor(link));}
                catch(ActivityNotFoundException|SecurityException failure){showStatus(tr("没有可用的浏览器。"));}
            }).show();
    }
    private Intent browserFor(ChatLinkPreview link) {
        // Query the package manager with a neutral HTTPS URI, without opening it.
        Intent web=new Intent(Intent.ACTION_VIEW,Uri.parse("https://example.com/")).addCategory(Intent.CATEGORY_BROWSABLE);
        android.content.pm.PackageManager packages=getPackageManager();
        int flags=android.content.pm.PackageManager.MATCH_DEFAULT_ONLY;
        android.content.pm.ResolveInfo preferred=packages.resolveActivity(web,flags);
        Intent actual=new Intent(Intent.ACTION_VIEW,Uri.parse(link.exact)).addCategory(Intent.CATEGORY_BROWSABLE);
        Intent category=new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER);
        Set<String> browserPackages=new HashSet<>();
        for(android.content.pm.ResolveInfo candidate:packages.queryIntentActivities(category,0)){
            if(candidate.activityInfo!=null)browserPackages.add(candidate.activityInfo.packageName);
        }
        if(preferred!=null&&preferred.activityInfo!=null&&browserPackages.contains(preferred.activityInfo.packageName))
            return actual.setPackage(preferred.activityInfo.packageName);
        ArrayList<Intent> browsers=new ArrayList<>();HashSet<String> seen=new HashSet<>();
        for(android.content.pm.ResolveInfo item:packages.queryIntentActivities(web,flags)){
            if(item.activityInfo!=null&&browserPackages.contains(item.activityInfo.packageName)&&seen.add(item.activityInfo.packageName))
                browsers.add(new Intent(actual).setPackage(item.activityInfo.packageName));
            if(browsers.size()>=12)break;
        }
        if(browsers.isEmpty())throw new ActivityNotFoundException();
        if(browsers.size()==1)return browsers.get(0);
        return Intent.createChooser(browsers.get(0),tr("打开网页链接"))
            .putExtra(Intent.EXTRA_INITIAL_INTENTS,browsers.subList(1,browsers.size()).toArray(new Intent[0]));
    }
    private void searchChat(){
        if(!visible||messages.isEmpty())return;
        hideKeyboard();
        LinearLayout content=column(this);content.setPadding(dp(14),0,dp(14),dp(8));
        EditText search=new EditText(this);search.setSingleLine(true);search.setHint(tr("搜索聊天记录"));
        search.setSaveEnabled(false);search.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        content.addView(search,new LinearLayout.LayoutParams(-1,-2));
        ScrollView container=new ScrollView(this);LinearLayout rows=column(this);container.addView(rows);
        content.addView(container,new LinearLayout.LayoutParams(-1,dp(335)));
        rows.addView(textView(tr("输入关键词，搜索本机已有消息。"),14,chatMuted));
        AlertDialog box=new AlertDialog.Builder(this).setTitle(tr("搜索聊天记录")).setView(content)
            .setNegativeButton(tr("关闭"),null).create();
        search.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence z,int start,int count,int after){}
            public void onTextChanged(CharSequence z,int start,int before,int count){}
            public void afterTextChanged(Editable input){
                rows.removeAllViews();String filter=input.toString().trim().toLowerCase(Locale.ROOT);
                if(filter.isEmpty()){rows.addView(textView(tr("输入关键词，搜索本机已有消息。"),14,chatMuted));return;}
                int matches=0;
                for(int i=messages.size()-1;i>=0&&matches<150;i--){
                    ContactChat.Message msg=messages.get(i);
                    String body=ContactChat.splitQuote(msg.text).body;
                    ContactMedia.Message found=ContactMedia.parse(body);
                    ChatLinkMetadata.Card card=ChatLinkMetadata.parse(body);
                    String searchable=card!=null?card.link.domain+" "+card.title+" "+card.summary:found==null?body:tr(found.voice()?"语音消息":"聊天照片");
                    if(!searchable.toLowerCase(Locale.ROOT).contains(filter))continue;
                    matches++;
                    TextView result=textView(excerpt(body)+" · "+stamp(msg.sent,true),15,chatInk);
                    result.setPadding(dp(8),dp(12),dp(8),dp(12));result.setFocusable(true);
                    result.setOnClickListener(child->{
                        int index=0;while(index<messages.size()&&messages.get(index).seq!=msg.seq)index++;if(index>=messages.size())return;
                        shown=Math.max(shown,messages.size()-index);
                        box.dismiss();renderMessages(false,msg.seq);
                    });
                    rows.addView(result,new LinearLayout.LayoutParams(-1,-2));
                }
                if(matches==0)rows.addView(textView(tr("没有找到相关消息。"),14,chatMuted));
            }
        });
        secureAlert(box);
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
        if(!visible||!valid||!chatVerified||!isPrivateReady()||!hasWindowFocus()||chatDialog!=null||scope==null||chat==null||!scroll.isShown())return;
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
        List<Long> seen=ContactResumePolicy.nextReceipts(pendingSeen),watch=new ArrayList<>();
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
                    if(!pendingSeen.isEmpty())queueChatScan();
                    peerRead.addAll(read);
                    if(!read.isEmpty())for(ContactChat.Message msg:messages){
                        TextView label=outgoingLabels.get(msg.seq);
                        if(label!=null&&read.contains(msg.seq))updateReceipt(label,msg,true);
                    }
                });
            }catch(Exception ignored){
                // Transient/older servers do not block ordinary chat.
                runOnUiThread(()->{if(visible&&scope==captured)receivingReceipts=false;});
            }
        });
    }

    private boolean canAttach(Scope expected){
        return draft!=null&&expected!=null&&scope==expected&&visible&&!isFinishing()&&valid&&chat!=null&&!sending&&pending==null;
    }
    private String excerpt(String text){
        String contents=ContactChat.splitQuote(text).body;
        ChatLinkMetadata.Card card=ChatLinkMetadata.parse(contents);
        if(card!=null)return card.title.isEmpty()?card.link.domain:card.title;
        ContactMedia.Message file=ContactMedia.parse(contents);
        if(file!=null)return tr(file.voice()?"语音消息":"聊天照片");
        ChatLocation item=ChatLocation.parse(contents);
        return item==null?ContactChat.excerpt(text):tr("地点")+(item.label.isEmpty()?"":" · "+item.label);
    }
    private void chatAttachments(){
        Scope captured=scope;
        if(!canAttach(captured))return;
        hideKeyboard();
        ArrayList<String> labels=new ArrayList<>();
        ArrayList<Runnable> actions=new ArrayList<>();
        if(nativeMedia!=null&&nativeMedia.available()){
            labels.add(tr("从相册添加"));actions.add(nativeMedia::choosePhotos);
            labels.add(tr("拍照"));actions.add(nativeMedia::takePhoto);
        }
        labels.add(tr("地点"));actions.add(()->showChatPlaceSearch(captured));
        secureAlert(new AlertDialog.Builder(this).setTitle(tr("聊天附件"))
            .setItems(labels.toArray(new String[0]),(d,n)->{if(canAttach(captured))actions.get(n).run();})
            .setNegativeButton(tr("取消"),null).create());
    }

    private void showChatPlaceSearch(Scope captured){
        if(!canAttach(captured))return;
        LinearLayout content=column(this);content.setPadding(dp(18),dp(6),dp(18),dp(8));
        EditText input=new EditText(this);input.setSingleLine(true);input.setHint(tr("地址或地点名称"));
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(160)});
        input.setSaveEnabled(false);input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        content.addView(input,new LinearLayout.LayoutParams(-1,-2));
        TextView detail=textView(tr("点搜索后才会查询系统地址服务，不会读取你的实时位置。"),14,chatMuted);
        content.addView(detail,new LinearLayout.LayoutParams(-1,-2));
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(tr("搜索地点")).setView(content)
            .setNegativeButton(tr("取消"),null).setNeutralButton(tr("输入坐标"),(d,w)->showChatCoordinates(captured))
            .setPositiveButton(tr("搜索"),null).create();
        secureAlert(dialog);
        Button go=dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        go.setOnClickListener(v->{
            if(!canAttach(captured)||chatDialog!=dialog)return;
            String query=input.getText().toString().trim();
            if(query.isEmpty()){input.setError(tr("请输入关键词"));return;}
            if(!Geocoder.isPresent()){detail.setText(tr("系统地址服务不可用，请点击「输入坐标」。"));return;}
            startPlaceSearch(dialog,captured,detail,go,query);
        });
    }
    private void cancelPlaceSearch(){
        placeSearchGeneration++;
        if(geocoderJob!=null){geocoderJob.cancel(true);geocoderJob=null;}
        geocoding.purge();
    }
    private void startPlaceSearch(AlertDialog original,Scope captured,TextView detail,Button go,String query){
        cancelPlaceSearch();int generation=placeSearchGeneration;
        go.setEnabled(false);detail.setText(tr("正在搜索地点…"));
        handler.postDelayed(()->finishPlaceRequest(generation,original,captured,detail,go,null),8000);
        Geocoder decoder=new Geocoder(getApplicationContext(),LocalCopy.locale(lang));
        if(Build.VERSION.SDK_INT>=33){
            try{
                decoder.getFromLocationName(query,8,new Geocoder.GeocodeListener(){
                    @Override public void onGeocode(List<Address> found){
                        runOnUiThread(()->finishPlaceRequest(generation,original,captured,detail,go,found));
                    }
                    @Override public void onError(String error){
                        runOnUiThread(()->finishPlaceRequest(generation,original,captured,detail,go,null));
                    }
                });
            }catch(RuntimeException unavailable){finishPlaceRequest(generation,original,captured,detail,go,null);}
        }else{
            try{geocoderJob=geocoding.submit(()->{
                List<Address> found;
                try{found=decoder.getFromLocationName(query,8);}catch(Exception unavailable){found=null;}
                List<Address> answers=found;
                runOnUiThread(()->finishPlaceRequest(generation,original,captured,detail,go,answers));
            });}catch(java.util.concurrent.RejectedExecutionException saturated){finishPlaceRequest(generation,original,captured,detail,go,null);}
        }
    }
    private void finishPlaceRequest(int generation,AlertDialog original,Scope captured,TextView detail,Button go,List<Address> found){
        if(generation!=placeSearchGeneration||!canAttach(captured)||chatDialog!=original||!original.isShowing())return;
        cancelPlaceSearch();go.setEnabled(true);
        if(found==null){detail.setText(tr("系统地址服务不可用，请点击「输入坐标」。"));return;}
        finishChatPlaceSearch(original,captured,detail,go,found);
    }
    private void showChatCoordinates(Scope captured){
        if(!canAttach(captured))return;
        EditText coordinates=new EditText(this);
        coordinates.setSingleLine(true);
        coordinates.setHint("31.2304,121.4737");
        coordinates.setInputType(InputType.TYPE_CLASS_TEXT);
        coordinates.setFilters(new InputFilter[]{new InputFilter.LengthFilter(96)});
        coordinates.setSaveEnabled(false);
        coordinates.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        LinearLayout fields=column(this);fields.setPadding(dp(18),dp(6),dp(18),dp(5));
        fields.addView(textView(tr("按纬度、经度填写，用逗号分隔。"),14,chatMuted));
        fields.addView(coordinates,new LinearLayout.LayoutParams(-1,-2));
        EditText label=new EditText(this);label.setSingleLine(true);label.setHint(tr("地点名称（选填）"));
        label.setFilters(new InputFilter[]{new InputFilter.LengthFilter(120)});
        label.setSaveEnabled(false);label.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        fields.addView(label,new LinearLayout.LayoutParams(-1,-2));
        AlertDialog entry=new AlertDialog.Builder(this).setTitle(tr("输入坐标")).setView(fields)
            .setNegativeButton(tr("返回"),(dialog,which)->showChatPlaceSearch(captured))
            .setPositiveButton(tr("继续"),null).create();
        secureAlert(entry);
        entry.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(w->{
            if(!canAttach(captured)||chatDialog!=entry)return;
            ChatLocation point=ChatLocation.manual(coordinates.getText().toString(),label.getText().toString());
            if(point==null){coordinates.setError(tr("坐标无效，请检查经纬度。"));return;}
            confirmChatLocation(captured,point);
        });
    }
    private void finishChatPlaceSearch(AlertDialog original,Scope captured,TextView detail,Button go,List<Address> found){
        if(!canAttach(captured)||chatDialog!=original||!original.isShowing())return;
        go.setEnabled(true);
        List<ChatLocation> choices=new ArrayList<>();
        List<String> labels=new ArrayList<>();
        if(found!=null)for(Address a:found){
            if(a==null||!a.hasLatitude()||!a.hasLongitude())continue;
            String line=a.getMaxAddressLineIndex()>=0?a.getAddressLine(0):null;
            String title=PlaceActions.addressLabel(line,a.getFeatureName());
            ChatLocation candidate=ChatLocation.parse(ChatLocation.encode(a.getLatitude(),a.getLongitude(),title));
            if(candidate==null)continue;
            choices.add(candidate);
            labels.add(candidate.label.isEmpty()?candidate.coordinates:candidate.label);
            if(labels.size()==8)break;
        }
        if(choices.isEmpty()){detail.setText(tr("没有找到地点。请试试更具体的地址。"));return;}
        secureAlert(new AlertDialog.Builder(this).setTitle(tr("选择一个地址"))
            .setItems(labels.toArray(new String[0]),(d,n)->confirmChatLocation(captured,choices.get(n)))
            .setNegativeButton(tr("取消"),null).create());
    }
    private void confirmChatLocation(Scope expected,ChatLocation place){
        if(!canAttach(expected))return;
        String title=place.label.isEmpty()?place.coordinates:place.label;
        secureAlert(new AlertDialog.Builder(this).setTitle(tr("发送这个地点？"))
            .setMessage(title+"\n\n"+tr("这是一个固定地点，会保留在聊天记录里，不会开启实时定位。"))
            .setPositiveButton(tr("发送"),(d,w)->{
                if(canAttach(expected))sendChatBody(place.wire(),true);
            }).setNegativeButton(tr("取消"),null).create());
    }
    private void openChatMap(Scope captured,ChatLocation item){
        if(!visible||!valid||captured==null||scope!=captured)return;
        hideKeyboard();
        String position=item.coordinates; // Coordinates remain the query target; the optional label is only map UI.
        String label=Uri.encode(item.label).replace("(","%28").replace(")","%29");
        String query=position+(label.isEmpty()?"":"("+label+")");
        try{launchPrivateExternal(new Intent(Intent.ACTION_VIEW,Uri.parse("geo:"+position+"?q="+query)));}
        catch(ActivityNotFoundException|SecurityException ignored){showStatus(tr("这台手机没有可以打开位置的地图应用。"));}
    }

    private void sendChat(){sendChatBody(null,false);}
    private boolean delivered(ContactChat.Message row){
        if(!ContactChat.isDelivery(pending,row))return false;
        if(java.util.Objects.equals(row.text,pendingPreview))return true;
        pendingRetry=null; // A conflicting identity is never a receipt for the current payload.
        return false;
    }
    private void clearPending(){
        pendingUpload=false;unstaged=null;
        pending=null;pendingPreview=null;pendingDraftSnapshot=null;pendingReply=null;pendingKeepsDraft=false;sending=false;
        pendingRetry=null;sendVersion++;
    }
    private void completePending(){
        clearSentDraft(pending);
        String snapshot=pendingDraftSnapshot;
        boolean keep=pendingKeepsDraft;
        ContactChat.Message previousReply=pendingReply;
        forgetSubmission(scope,pending);
        clearPending();
        if(!keep&&snapshot!=null&&snapshot.equals(draft.getText().toString())){
            draft.setText("");
            if(replying==previousReply)replying=null;
        }
        updateQuote();updateSend();
    }
    private void sendChatBody(String attachmentText,boolean keepDraft){
        sendChatBody(attachmentText,keepDraft,null);
    }
    private void sendChatBody(String attachmentText,boolean keepDraft,ContactMedia.Batch upload){
        if(!mediaForeground()||!isPrivateReady()||!valid||scope==null||chat==null||isFinishing()||sending||nativeMedia!=null&&nativeMedia.busy())return;
        final Scope captured=scope;
        final ContactChat.Client client=chat;
        if(pending==null){
            final String original=draft.getText().toString();
            String text=attachmentText==null?original:attachmentText;
            if(attachmentText==null&&generatedLink!=null&&generatedLink.link.exact.equals(original.trim())&&
                !generatedLink.link.exact.equals(dismissedLink)){
                try{text=generatedLink.body();}catch(Exception invalidPreview){text=original;}
            }
            if(text.trim().isEmpty()){showStatus(tr("请输入较短的消息。"));return;}
            final String message=ContactChat.quoted(text,keepDraft||replying==null?null:excerpt(replying.text));
            try{
                if(ContactChat.wireBytes(message)>ContactChat.Kind.CHAT.maxPlain){
                    showStatus(tr("消息和引用合计不能超过 4000 字节。"));return;
                }
                pending=client.prepare(message);
                pendingUpload=upload!=null;unstaged=upload;
                if(!keepDraft&&replying!=null){
                    quoteIDs.put(pending.id,replying.id);
                    if(quoteIDs.size()>256)quoteIDs.remove(quoteIDs.keySet().iterator().next());
                }
            }catch(Exception invalid){showStatus(tr(problem(invalid)));return;}
            pendingKeepsDraft=keepDraft;pendingDraftSnapshot=original;pendingReply=replying;pendingPreview=message;
        }
        final ContactChat.Pending attempted=pending;
        final ContactMedia.Batch newlySealed=unstaged;
        long now=SystemClock.elapsedRealtime();
        if(pendingRetry==null)pendingRetry=new ContactResumePolicy.Retry(now,pendingPreview);
        // The confirmation covers this tap only. A delayed vault commit, health
        // check or DNS fallback cannot carry it across a pause or handoff.
        final long permission=placeConsent;
        final ContactChat.Client sender=ContactResumePolicy.Retry.fixedPlace(pendingPreview)?
            chatClient(captured,client.scope,()->{
                if(permission!=placeConsent||!chatVerified||!DeviceAuthentication.interactive(this))
                    throw new java.io.InterruptedIOException();
            }):client;
        sendVersion++;
        // Commit the exact encrypted envelope before the first possible POST.
        // The UI remains responsive while Android Keystore is accessed.
        pendingRetry.interrupted(now);
        final String stored;
        try{stored=ContactResumePolicy.Submission.save(attempted,pendingRetry,captured.token,now,System.currentTimeMillis(),pendingUpload);}
        catch(Exception unavailable){pendingRetry=null;updateSend();showStatus(tr("无法更新本机待发消息，请重试。"));return;}
        final long epoch=foreground;
        sending=true;updateSend();renderMessages(nearBottom(),null);
        SUBMISSIONS.execute(()->{
            boolean saved;
            try{stageSubmission(captured,attempted,stored,newlySealed);saved=true;}
            catch(Exception unavailable){saved=false;}
            boolean committed=saved;
            runOnUiThread(()->{
                if(isDestroyed()||!valid||scope!=captured||pending!=attempted)return;
                if(!committed){
                    sending=false;pendingRetry=null;updateSend();renderMessages(nearBottom(),null);
                    showStatus(tr("无法更新本机待发消息，请重试。"));return;
                }
                unstaged=null;
                sendStored(captured,sender,attempted,epoch,newlySealed==null);
            });
        });
    }
    private void sendStored(Scope captured,ContactChat.Client client,ContactChat.Pending attempted,long epoch,boolean recovering){
        long now=SystemClock.elapsedRealtime();
        ContactMediaUi.Session media=pendingUpload?nativeMedia.current():null;
        if(epoch!=foreground||!mediaForeground()||!isPrivateReady()||!chatVerified||opening||now<chatLimitedUntil||pendingUpload&&media==null){
            sending=false;
            updateSend();renderMessages(nearBottom(),null);
            showStatus(tr(now<chatLimitedUntil?"操作太频繁，请稍等片刻。":"发送未确认。可以重试同一条消息，不会重复发送。"));
            requestChatRefresh();return;
        }
        if(media!=null)showStatus(tr("正在上传聊天附件…"));
        requests.execute(()->{
            boolean acquired=DISPATCH.tryLock();
            try{
                if(!acquired)throw new ContactResumePolicy.RecheckingAccess();
                if(epoch!=foreground||!chatVerified||!mediaForeground())throw new java.io.InterruptedIOException();
                if(media!=null){
                    if(!media.identity.equals(draftScope(captured)))throw new IOException("media scope changed");
                    ensureCurrent(captured);
                    ContactMedia.Batch.deliver(uploadFile(captured),ContactMedia.parse(client.preview(attempted)),media.client,recovering);
                    if(epoch!=foreground||!chatVerified||!mediaForeground()||scope!=captured)throw new java.io.InterruptedIOException();
                }
                client.send(attempted);
                runOnUiThread(()->{
                    if(isDestroyed()||!valid||captured!=scope||pending!=attempted)return;
                    confirmedPreviews.put(attempted.id,pendingPreview);
                    if(confirmedPreviews.size()>32)confirmedPreviews.remove(confirmedPreviews.keySet().iterator().next());
                    completePending();state.setVisibility(View.GONE);
                    if(visible)renderMessages(nearBottom(),null);
                    requestChatRefresh();
                });
            }catch(Exception e){
                runOnUiThread(()->{
                    if(isDestroyed()||captured!=scope||pending!=attempted)return;
                    sending=false;
                    if(scopeLost(e)){if(pairGone(e))requests.execute(()->eraseChat(captured,true));invalidate(e);return;}
                    boolean expired=media!=null&&e instanceof SyncPilot.Problem&&
                        (((SyncPilot.Problem)e).status==410||((SyncPilot.Problem)e).status==404||
                            ((SyncPilot.Problem)e).status==409&&!"upload_pending".equals(((SyncPilot.Problem)e).code));
                    if(expired||e instanceof ContactChat.Problem&&((ContactChat.Problem)e).definitiveSendFailure()){
                        forgetSubmission(captured,attempted);clearPending();
                    }
                    if(pendingRetry!=null){
                        if(e instanceof java.io.InterruptedIOException&&!(e instanceof java.net.SocketTimeoutException))
                            pendingRetry.interrupted(SystemClock.elapsedRealtime());
                        else pendingRetry.failed(e,SystemClock.elapsedRealtime());
                        persistFailure(captured,attempted);
                    }
                    connectionFailed(e);
                    showStatus(tr(expired?"聊天附件已失效，请重新选择。":pending==null?problem(e):"发送未确认。可以重试同一条消息，不会重复发送。"));
                    updateSend();
                    if(visible)renderMessages(nearBottom(),null);
                    if(pending!=null)requestChatRefresh();
                });
            }finally{if(acquired)DISPATCH.unlock();}
        });
    }

    private void confirmShare(){
        if(!visible||!valid||sharing!=null)return;
        privateDialog().setTitle(tr("共享我的实时位置？"))
            .setMessage(tr("只会开启你自己的共享，另一半不会自动开启。离开本页或锁屏会停止。"))
            .setNeutralButton(tr("大致位置"),(d,w)->beginShare(false))
            .setPositiveButton(tr("精确位置"),(d,w)->beginShare(true)).setNegativeButton(tr("取消"),null).show();
    }

    private void beginShare(boolean precise){
        if(!visible||!valid||sharing!=null)return;
        UUID id=UUID.randomUUID();sharing=id;tick=0;fixRetry.reset();
        sharingDeadline=SystemClock.elapsedRealtime()+1800_000L;
        mine.setText(tr("正在等待本机定位…"));start.setVisibility(View.GONE);stop.setVisibility(View.VISIBLE);
        if(!sensor.start(id,1800,precise)&&id.equals(sharing))stopShare("未开启定位，请检查系统权限。");
    }

    private boolean stillSharing(UUID id,Scope owner){
        return visible&&locationFocused&&id.equals(sharing)&&owner==scope;
    }
    private void submitFix(UUID id,MeetLocationFix fix){
        final long now=SystemClock.elapsedRealtime();
        final Scope captured=scope;
        if(!stillSharing(id,captured)||!valid||uploading)return;
        final ContactLocationWire sender=location;
        final ContactLocationWire.Lease existing=lease;
        final long deadline=existing==null?sharingDeadline:Math.min(sharingDeadline,locationExpiry);
        if(now>=deadline){stopShare("位置共享已到期，请重新开启。");return;}
        if(!fixRetry.ready(now,deadline))return;
        final int next=++tick;
        uploading=true;
        requests.execute(()->{
            ContactLocationWire.Lease active=existing;
            long until=deadline;
            boolean sent=false;
            Exception problem=null;
            try{
                if(stillSharing(id,captured)&&SystemClock.elapsedRealtime()<until&&freshForUpload(fix,now)){
                    if(active==null){
                        long start=SystemClock.elapsedRealtime();
                        active=sender.start();
                        until=Math.min(until,start+active.expires-active.now);
                    }
                    if(stillSharing(id,captured)&&SystemClock.elapsedRealtime()<until&&freshForUpload(fix,now)){
                        JSONObject wire=new JSONObject().put("lat",fix.latitude).put("lon",fix.longitude)
                            .put("accuracy",fix.horizontalAccuracy).put("approximate",fix.approximate).put("measured",fix.capturedAtEpochMillis);
                        String cipher=ContactChat.seal(ContactChat.Kind.LOCATION,captured.circle,captured.space,captured.actor,
                            active.id,next,wire.toString().getBytes(StandardCharsets.UTF_8));
                        if(stillSharing(id,captured)&&SystemClock.elapsedRealtime()<until){
                            sender.update(active,next,cipher);sent=true;
                        }
                    }
                }
            }catch(Exception failure){problem=failure;}
            final ContactLocationWire.Lease retained=active;
            final long expires=until;final Exception error=problem;final boolean uploaded=sent;
            runOnUiThread(()->{
                if(!visible||isDestroyed()||!id.equals(sharing)||scope!=captured){revoke(sender,retained);return;}
                uploading=false;lease=retained;locationExpiry=expires;
                long elapsed=SystemClock.elapsedRealtime();
                if(elapsed>=expires||error instanceof SyncPilot.Problem&&((SyncPilot.Problem)error).status==409&&
                    "location_lease_inactive".equals(((SyncPilot.Problem)error).code)){
                    stopShare("位置共享已到期，请重新开启。");
                }else if(error!=null&&scopeLost(error)){
                    invalidate(error);
                }else if(error!=null&&fixRetry.recover(error,elapsed,expires)){
                    mine.setText(tr("连接暂不稳定，获取新的位置后会重试共享。"));
                }else if(error!=null){
                    stopShare("连接中断，共享已停止。需要时请重新开启。");
                }else if(uploaded){
                    fixRetry.reset();
                    mine.setText(tr(fix.approximate?"正在共享大致位置。":"正在共享实时位置。"));
                }
            });
        });
    }
    private static boolean freshForUpload(MeetLocationFix fix,long requestedAt){
        return SystemClock.elapsedRealtime()-requestedAt<=15_000&&
            ContactLocationWire.timelyFix(fix.capturedAtEpochMillis,System.currentTimeMillis());
    }

    private static void revoke(ContactLocationWire sender,ContactLocationWire.Lease active){
        if(sender!=null&&active!=null)REVOKES.execute(()->{try{sender.stop(active);}catch(Exception ignored){}});
    }

    private void stopShare(String text){
        sharing=null;ContactLocationWire.Lease ended=lease;lease=null;uploading=false;sharingDeadline=0;locationExpiry=0;fixRetry.reset();
        if(sensor!=null)sensor.stop();
        revoke(location,ended);
        if(mine!=null){mine.setText(tr(text));start.setVisibility(View.VISIBLE);stop.setVisibility(View.GONE);}
    }

    private void expirePeer(){
        if(peerPoint==null||peerUntil<=SystemClock.elapsedRealtime()){
            peerPoint=null;peerUntil=0;
            peer.setText(tr("对方暂无可用的实时位置。"));map.setVisibility(View.GONE);
        }else{
            boolean approx=peerPoint.approximate||peerPoint.accuracy>100;
            peer.setText(tr(approx?"对方正在共享大致位置。":"对方正在共享位置。"));
            map.setVisibility(View.VISIBLE);
        }
    }

    private void openMap(){
        Point current=peerPoint;
        if(!visible||!valid||current==null||peerUntil<=SystemClock.elapsedRealtime())return;
        String coordinate=current.lat+","+current.lon;
        try{launchPrivateExternal(new Intent(Intent.ACTION_VIEW,Uri.parse("geo:"+coordinate+"?q="+coordinate)));}
        catch(ActivityNotFoundException|SecurityException noApp){state.setText(tr("这台手机没有可以打开位置的地图应用。"));}
    }

    private void invalidate(Exception e){
        chatVerified=false;chatCaughtUp=false;retryOpen=false;handler.removeCallbacks(reopen);
        boolean authExpired=chatMode&&loginExpired(e);
        if(authExpired)rememberDraft();
        if(pairGone(e))MEMORY_DRAFT.clear();
        if(nativeMedia!=null)nativeMedia.invalidate();
        valid=false;clearPending();confirmedPreviews.clear();quoteIDs.clear();messages.clear();
        if(list!=null){list.removeAllViews();optimistic=null;olderView=null;emptyView=null;rowViews.clear();incomingViews.clear();outgoingLabels.clear();}
        if(draft!=null){if(!authExpired)draft.setText("");draft.setEnabled(false);send.setEnabled(false);}
        if(peer!=null){stopShare("共享已停止。");peerPoint=null;expirePeer();start.setEnabled(false);}
        replying=null;updateQuote();updateSend();
        if(chatDialog!=null)chatDialog.dismiss();
        showStatus(tr(problem(e)));
    }
    private static boolean loginExpired(Exception e){
        if(e instanceof SyncPilot.Problem){SyncPilot.Problem p=(SyncPilot.Problem)e;return p.status==401||"login_required".equals(p.code);}
        if(e instanceof ContactChat.Problem){ContactChat.Problem p=(ContactChat.Problem)e;return p.status==401||"login_required".equals(p.code);}
        return false;
    }
    private static boolean pairGone(Exception e){
        String code=e instanceof SyncPilot.Problem?((SyncPilot.Problem)e).code:e instanceof ContactChat.Problem?((ContactChat.Problem)e).code:"";
        return "pair_required".equals(code)||"space_changed".equals(code);
    }
    private static boolean scopeLost(Exception e) {
        if(e instanceof ContactChat.Problem)return ((ContactChat.Problem)e).invalidatesScope();
        if(e instanceof SyncPilot.Problem){
            String code=((SyncPilot.Problem)e).code;
            return loginExpired(e)||"space_changed".equals(code)||"pair_required".equals(code)||"key_missing".equals(code);
        }
        return false;
    }
    private static String problem(Exception e) {
        String code=e instanceof SyncPilot.Problem?((SyncPilot.Problem)e).code:e instanceof ContactChat.Problem?((ContactChat.Problem)e).code:"";
        if("not_found".equals(code))return "当前服务器尚未开启聊天和碰面服务。";
        if(loginExpired(e))return "请返回「我们」并重新登录。";
        if("pair_required".equals(code)||"space_changed".equals(code))return "请先绑定另一半，再打开这个页面。";
        if("key_missing".equals(code))return "请先在绑定页面恢复手帐同步密钥。";
        if("too_long".equals(code)||"empty".equals(code))return "请输入较短的消息。";
        if("chat_full".equals(code))return "这个聊天已达到首版容量，暂时不能发送新消息。";
        if("invalid_cipher".equals(code)||"bad_scope".equals(code))return "当前消息无法发送，原草稿已保留。";
        if("id_conflict".equals(code)||"message_conflict".equals(code)||"message_id_conflict".equals(code))return "这条消息已存在不同版本，请检查后再发送。";
        String connection=SyncPilot.connectionMessage(e);
        return connection==null?"暂时无法连接，请检查网络。":connection;
    }

    @Override protected void onPostResume(){mediaResumed=true;super.onPostResume();}
    @Override protected void onPause(){
        placeConsent++;
        mediaResumed=false;cancelLinkLookup();
        if(nativeMedia!=null)nativeMedia.suspendAudio();
        super.onPause();
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(nativeMedia!=null)nativeMedia.activityResult(request,result,data);
    }
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] grants){
        super.onRequestPermissionsResult(request,permissions,grants);
        if(sensor!=null)sensor.onRequestPermissionsResult(request);
        if(nativeMedia!=null)nativeMedia.permissionResult(request,grants);
    }
    @Override protected void onStop(){
        foreground++;opening=false;retryOpen=false;chatVerified=false;chatCaughtUp=false;
        if(networkListener!=null){
            android.net.ConnectivityManager service=getSystemService(android.net.ConnectivityManager.class);
            if(service!=null)try{service.unregisterNetworkCallback(networkListener);}catch(RuntimeException ignored){}
            networkListener=null;
        }
        visible=false;locationFocused=false;handler.removeCallbacksAndMessages(null);receivingReceipts=false;cancelPlaceSearch();
        mediaGeneration++;mediaProbeRunning=false;nextMediaProbe=0;
        if(nativeMedia!=null)nativeMedia.pause();
        if(sensor!=null){sensor.onHostStopped();stopShare("已停止共享。");}
        if(chatDialog!=null)chatDialog.dismiss();
        peerPoint=null;peerUntil=0;
        super.onStop();
    }
    @Override protected void onDestroy(){if(nativeMedia!=null)nativeMedia.destroy();requests.shutdownNow();geocoding.shutdownNow();linkNetwork.shutdownNow();super.onDestroy();}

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
                return WindowInsets.CONSUMED;
            });root.requestApplyInsets();
        }
        button(root,"返回",host::finish);
        TextView header=label(root,title);header.setTypeface(null,Typeface.BOLD);header.setTextSize(24);
        return root;
    }
    private static String screenCopy(LinearLayout root,String title){
        android.content.Context context=root.getContext();
        return context instanceof Activity ? LocalCopy.text(((Activity)context).getIntent().getStringExtra("language"),title):title;
    }
    static TextView label(LinearLayout root,String title){
        TextView l=new TextView(root.getContext());l.setText(screenCopy(root,title));l.setTextSize(16);l.setSaveEnabled(false);
        int v=(int)(6*root.getResources().getDisplayMetrics().density);l.setPadding(0,v,0,v);
        root.addView(l,new LinearLayout.LayoutParams(-1,-2));return l;
    }
    static Button button(LinearLayout root,String title,Runnable action){
        Button b=new Button(root.getContext());b.setText(screenCopy(root,title));b.setAllCaps(false);
        b.setOnClickListener(v->action.run());root.addView(b,new LinearLayout.LayoutParams(-1,-2));return b;
    }
}
