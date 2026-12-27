package app.betweenus.diary;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.DialogInterface;
import android.app.KeyguardManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.hardware.biometrics.BiometricPrompt;
import android.content.Intent;
import android.content.ClipData;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.location.Address;
import android.location.Geocoder;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.CalendarContract;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.util.LruCache;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static app.betweenus.diary.DiaryModel.*;

public final class MainActivity extends Activity {
    private static final int IMAGE=301, EXPORT=302, IMPORT=303, GIFT_CAMERA=304, DEVICE_CREDENTIAL=305;
    private static final ExecutorService FILES=Executors.newSingleThreadExecutor();
    private static final ThumbnailQueue THUMBNAILS=new ThumbnailQueue(Executors.newFixedThreadPool(2),96,2);
    private final LruCache<String,Bitmap> photoCache=new LruCache<String,Bitmap>(12*1024*1024) {
        @Override protected int sizeOf(String key,Bitmap value){return value.getAllocationByteCount();}
    };
    private static final String APPEARANCE_PREFS="appearance", COLOR_KEY="accent";
    // Legacy page IDs are intentionally stable for saved navigation and notifications.
    private static final String[] TABS={"首页","计划","足迹","回忆","我们","共享"};
    private static final int[] TAB_ICONS={R.drawable.tab_home,R.drawable.tab_plans,R.drawable.tab_places,
            R.drawable.tab_memories,R.drawable.tab_us};
    private static final int[] TAB_FILLED={R.drawable.tab_home_filled,R.drawable.tab_plans_filled,
        R.drawable.tab_places_filled,R.drawable.tab_memories_filled,R.drawable.tab_us_filled};
    private static final int TAB_BAR_ID=View.generateViewId(), LARGE_HEADING_ID=View.generateViewId();
    private ZoneId zone=ZoneId.systemDefault();
    private DateTimeFormatter dayFmt=DateTimeFormatter.ofPattern("yyyy年M月d日").withZone(zone);
    private DateTimeFormatter timeFmt=DateTimeFormatter.ofPattern("M月d日 HH:mm").withZone(zone);
    private DiaryStore disk;
    private String mirrorStamp;
    private boolean ignorePriorMirrorResult;
    private DiaryModel model;
    // New gifts and capsules always belong to the original private book. Older
    // local-only capsules in a paired mirror remain readable in their old scope.
    private DiaryModel personalExpenses;
    private DiaryModel personalBook(){return disk.isMirror()?personalExpenses:model;}
    private boolean personalCapsule(JSONObject item){
        if(item==null)return true;
        if(time(item,"unlock")==0)return false;
        DiaryModel personal=personalBook();
        return personal!=null&&time(personal.get("journals",str(item,"id")),"unlock")!=0;
    }
    private static boolean privateGroup(String section){
        return "expensesV2".equals(section)||"capsules".equals(section);
    }
    private static String photoSection(String group){return "capsules".equals(group)?"journals":group;}
    private DiaryModel expensesFor(String kind){
        if(!"送礼".equals(kind)||!disk.isMirror())return model;
        return personalExpenses==null?new DiaryModel():personalExpenses;
    }
    private DiaryStore photoStore(String section) {
        return privateGroup(section)&&disk.isMirror()?new DiaryStore(getApplicationContext()):disk;
    }
    private LinearLayout content;
    private int tab=0, planMode=0, memoriesMode=0;
    private boolean restoreSettings;
    private final PageStack<RouteHandle> pages = new PageStack<>();
    private final java.util.ArrayList<SheetDialog> sheets = new java.util.ArrayList<>();
    private FrameLayout navigationHost;
    private View baseScreen, activeScreen;
    private RouteHandle settingsRoute, editorOwner;
    private Runnable unregisterSystemBack;
    private boolean previousArchive;
    private String imageGroup="",imageRecord="";
    private String cameraGroup="",cameraRecord="";
    private boolean exportEncrypted;
    private char[] exportPassword;
    private ScrollView pageScroll;
    private String pageKey="";
    private final Map<String,Integer> scrollPositions=new HashMap<>();
    private boolean waitingForWrite;
    private Runnable writeSuccess;
    private boolean unlocked,authenticating,started,privacyCover;
    // Volatile Activity state only. A new process or Activity starts locked.
    private long stoppedAt=-1L, externalLaunchedAt=-1L;
    private final java.util.List<Dialog> suspendedWindows=new ArrayList<>();
    private boolean preservingExternalForm, ordinaryLockDue;
    private int launchingExternal=-1;
    private boolean externalResultReturned;
    private Runnable afterUnlock, afterLoad;
    private final ArrayList<android.app.Dialog> privateDialogs=new ArrayList<>();
    private Uri cameraUri;
    private boolean busy;
    private String appLanguage="zh-Hans";
    private android.app.Dialog fileProgress;
    private android.widget.ProgressBar fileProgressBar;
    private TextView fileProgressText;
    private int bg,paper,ink,muted,accent,soft,stroke;
    private boolean night;
    private DiaryColor diaryColor=DiaryColor.ROSE;
    private String bootError;
    private Runnable refreshReminderDiagnostics;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        DeviceAuthentication.watchScreenOff(this);
        enableChromeWindow();
        navigationHost=new FrameLayout(this);
        setContentView(navigationHost);
        if (state!=null) {
            tab=state.getInt("tab"); planMode=state.getInt("plan"); memoriesMode=state.getInt("memories");
            ignorePriorMirrorResult=state.getBoolean("scopeWasMirror",false);
            restoreSettings=!ignorePriorMirrorResult&&state.getBoolean("settingsOpen",false)&&tab==4;
            imageGroup=state.getString("imageGroup",""); imageRecord=state.getString("imageRecord","");
            cameraGroup=state.getString("cameraGroup","");cameraRecord=state.getString("cameraRecord","");
            exportEncrypted=state.getBoolean("exportEncrypted");
            if(ignorePriorMirrorResult){imageGroup="";imageRecord="";cameraGroup="";cameraRecord="";exportEncrypted=false;tab=0;}
            Bundle positions=state.getBundle("scrollPositions");
            if(positions!=null)for(String key:positions.keySet())scrollPositions.put(key,positions.getInt(key));
            String uri=state.getString("cameraUri","");
            if(!uri.isEmpty()) cameraUri=Uri.parse(uri);
        }
        diaryColor=DiaryColor.fromId(getSharedPreferences(APPEARANCE_PREFS,MODE_PRIVATE).getString(COLOR_KEY,""));
        appLanguage=getSharedPreferences(APPEARANCE_PREFS,MODE_PRIVATE).getString("language","zh-Hans");
        if(!LocalCopy.supported(appLanguage))appLanguage="zh-Hans";
        refreshLanguageFormats();
        disk=new DiaryStore(getApplicationContext()); open();
    }
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if(privateTrip!=null){AppLockTrips.PROCESS.revoke(privateTrip);privateTrip=null;privateTripRequest=-1;}
        privateTripReturned=false;
        openFromNotification(intent);
    }
    private Intent checkingReminder;
    private void openFromNotification(Intent intent) {
        if(checkingAccount||onboardingRequired||model==null||bootError!=null||intent==null||
            checkingReminder==intent||isLocked()||!started)return;
        String clicked=intent.getStringExtra(ReminderReceiver.TAP_SCOPE);
        if(clicked==null)return; // Ignore old, unscoped notification extras.
        final DiaryStore shown=disk;
        String proof=intent.getStringExtra(ReminderReceiver.TAP_CAPABILITY);
        checkingReminder=intent;
        FILES.execute(()->{
            String active=ReminderReceiver.activeTapScope(getApplicationContext(),proof);
            runOnUiThread(()->{
                if(checkingReminder==intent)checkingReminder=null;
                if(!alive()||intent!=getIntent()||!started||isLocked()||model==null)return;
                if(!clicked.equals(active)){intent.removeExtra(ReminderReceiver.TAP_SCOPE);return;}
                if(disk!=shown||!ReminderAuthority.canRoute(active,disk.reminderTag(),clicked)){
                    if(disk!=shown)openFromNotification(intent);
                    return; // Cold start may still be opening the authenticated mirror.
                }
                intent.removeExtra(ReminderReceiver.TAP_SCOPE);
                if(model.archived())return;
                String record=intent.getStringExtra(ReminderReceiver.TAP_RECORD);
                if(intent.getBooleanExtra("todo",false)){
                    planMode=3;switchMainTab(1);
                    JSONObject row=record==null?null:model.get("todosV2",record);
                    if(row!=null&&!row.optBoolean("done"))todoDetail(row);
                }else if(intent.getBooleanExtra("anniversary",false)){
                    JSONObject row=record==null?null:model.get("special",record);
                    if(row!=null)anniversaryEditor(row);else anniversaries();
                }else if(intent.hasExtra("expenseDate"))openDateByID(intent.getStringExtra("expenseDate"));
            });
        });
    }
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] grants) {
        super.onRequestPermissionsResult(request,permissions,grants);
        if(request==ReminderReceiver.REQUEST_PERMISSION) {
            ReminderReceiver.reschedule(this);
            if(refreshReminderDiagnostics!=null)refreshReminderDiagnostics.run();
            if(grants.length>0 && grants[0]!=PackageManager.PERMISSION_GRANTED) {
                toast(t("系统通知未开启，不会弹出提醒。记录仍已保存。"));
                showWhenUnlocked(()->{
                    LinearLayout area=dialogBody();
                    hint(area,t("可以在系统通知设置中开启，手帐的记录不会受影响。"));
                    SheetDialog sheet=new SheetDialog(t("通知未获授权"),area,null,null,false);
                    action(area,t("去通知设置"),()->{sheet.dismissImmediately();openNotificationSettings();},true);
                    sheet.show();
                });
            }
        }
    }
    private void requestReminderPermission() {
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},ReminderReceiver.REQUEST_PERMISSION);
    }
    @Override protected void onSaveInstanceState(Bundle b) {
        b.putBoolean("scopeWasMirror",ignorePriorMirrorResult||(disk!=null&&disk.isMirror()));
        b.putInt("tab",tab); b.putInt("plan",planMode); b.putInt("memories",memoriesMode);
        b.putBoolean("settingsOpen",settingsRoute!=null || restoreSettings);
        b.putString("imageGroup",imageGroup); b.putString("imageRecord",imageRecord);
        b.putString("cameraGroup",cameraGroup);b.putString("cameraRecord",cameraRecord);
        b.putBoolean("exportEncrypted",exportEncrypted);
        saveScroll();
        Bundle positions=new Bundle();
        for(Map.Entry<String,Integer> entry:scrollPositions.entrySet())positions.putInt(entry.getKey(),entry.getValue());
        b.putBundle("scrollPositions",positions);
        if(cameraUri!=null)b.putString("cameraUri",cameraUri.toString());
        super.onSaveInstanceState(b);
    }
    private static final int JOURNAL_SETTINGS_RESULT=764, ACCOUNT_RESULT=765, WELCOME_RESULT=766, FOOTPRINT_RESULT=767, CONTACT_RESULT=768, CYCLE_RESULT=769, GEMINI_RESULT=770;
    private boolean contactInFlight;
    private boolean contactFromChat,returnToChatHub;
    private DiaryStore footprintSource;
    private String footprintDate;
    private void launchFootprint(String date) {
        if(!alive()||!started||isLocked()||model==null||model.archived()||busy||model.get("dates",date)==null)return;
        footprintSource=disk;footprintDate=date;
        launchPrivateChild(new Intent(this,DateFootprintActivity.class)
            .putExtra(DateFootprintActivity.DATE,date).putExtra("language",appLanguage),FOOTPRINT_RESULT);
    }
    private void receiveFootprint(int result,Intent data) {
        final DiaryStore origin=footprintSource;final String date=footprintDate;
        footprintSource=null;footprintDate=null;
        if(result!=RESULT_OK||data==null||origin==null||date==null)return;
        String returned=data.getStringExtra(DateFootprintActivity.DATE);
        if(!date.equalsIgnoreCase(returned))return;
        String raw=data.getStringExtra(DateFootprintActivity.LABEL);
        if(raw==null||raw.trim().isEmpty()||raw.trim().length()>80)return;
        String title=raw.trim();
        double lat=data.getDoubleExtra(DateFootprintActivity.LAT,Double.NaN),lon=data.getDoubleExtra(DateFootprintActivity.LON,Double.NaN);
        if(!PlaceActions.validPoint(lat,lon))return;
        showWhenUnlocked(()->{
            if(!alive()||!started||isLocked()||disk!=origin||model==null||model.archived()||model.get("dates",date)==null){
                toast(t("手帐已经变化，未共享这个点位。"));return;
            }
            try{
                commit(next->{
                    JSONObject selected=next.get("dates",date);
                    if(selected==null)throw new IllegalArgumentException("约会已不存在。");
                    JSONObject proposed=object("name",title,"latitude",lat,"longitude",lon,"category","其他");
                    String newPlace=DiaryJournalProjection.existingPlace(proposed,next.list("places"));
                    if(newPlace==null){newPlace=id();put(proposed,"id",newPlace);next.save("places",proposed);}
                    // A completed wish keeps its original place, but an incompatible date link is dropped.
                    for(JSONObject wish:next.list("wishes"))
                        if(date.equals(str(wish,"dateLink"))&&!newPlace.equals(str(wish,"place")))put(wish,"dateLink",null);
                    put(selected,"place",newPlace);next.save("dates",selected);
                });
                afterDurable(()->{toast(t("已更新这次约会的地点。"));openDateByID(date);});
            }catch(Exception e){error(message(e));}
        });
    }
    private boolean checkingAccount=true, onboardingRequired, welcomeOpened;
    private AccountActivity.Header accountHeader;
    private void accountEntry(boolean welcome){
        if(!alive()||isLocked())return;
        launchPrivateChild(new Intent(this,AccountActivity.class)
            .putExtra("welcome",welcome).putExtra("language",appLanguage),
            welcome?WELCOME_RESULT:ACCOUNT_RESULT);
    }
    private void maybeShowWelcome(){
        if(started&&!checkingAccount&&onboardingRequired&&!welcomeOpened&&!isLocked()){
            welcomeOpened=true;accountEntry(true);
        }
    }
    private void reloadAccountHeader(){
        FILES.execute(()->{
            AccountActivity.Header header=AccountActivity.cachedHeader(new SharedSecureStore(getApplicationContext()));
            runOnUiThread(()->{
                if(!alive())return;
                accountHeader=header;
                if(started&&tab==4&&pages.top()==null&&!isLocked())redraw();
            });
        });
    }
    private final android.os.Handler journalHandler=new android.os.Handler(android.os.Looper.getMainLooper());
    private final java.util.concurrent.ExecutorService journalNetwork=java.util.concurrent.Executors.newSingleThreadExecutor();
    private final java.util.concurrent.atomic.AtomicBoolean journalVisible=new java.util.concurrent.atomic.AtomicBoolean();
    private DiaryJournalForeground journalWorker;
    private boolean journalRunning;
    private final JournalSchedule journalSchedule=new JournalSchedule();
    private android.net.ConnectivityManager.NetworkCallback journalConnection;

    private void startJournalConnectionWatcher(){
        if(journalConnection!=null)return;
        android.net.ConnectivityManager service=getSystemService(android.net.ConnectivityManager.class);
        if(service==null)return;
        android.net.ConnectivityManager.NetworkCallback listener=new android.net.ConnectivityManager.NetworkCallback(){
            private void changed(android.net.Network net,boolean internet,boolean validated){
                journalHandler.post(()->{
                    if(journalConnection!=this||!alive()||!started)return;
                    if(journalSchedule.networkChanged(net,internet,validated)){
                        privateSchedule.connected();
                        queueJournal(0);schedulePrivateBackup(1200);queueChatRecovery(900,true);
                    }
                });
            }
            @Override public void onCapabilitiesChanged(android.net.Network net,android.net.NetworkCapabilities flags){
                changed(net,flags.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    &&!flags.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL),
                    flags.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED));
            }
            @Override public void onLost(android.net.Network net){changed(net,false,false);}
        };
        try{service.registerDefaultNetworkCallback(listener);journalConnection=listener;}
        catch(RuntimeException ignored){/* Timed retry remains available. */}
    }
    private void stopJournalConnectionWatcher(){
        android.net.ConnectivityManager.NetworkCallback listener=journalConnection;
        journalConnection=null;
        if(listener==null)return;
        android.net.ConnectivityManager service=getSystemService(android.net.ConnectivityManager.class);
        if(service!=null)try{service.unregisterNetworkCallback(listener);}catch(RuntimeException ignored){}
    }
    private static boolean journalNetworkFailure(Exception error){
        if(error instanceof SyncPilot.Problem)return ((SyncPilot.Problem)error).status>=500;
        return error instanceof java.net.SocketException||error instanceof java.net.SocketTimeoutException||
               error instanceof java.net.UnknownHostException || error instanceof javax.net.ssl.SSLException ||
               error instanceof java.io.EOFException;
    }
    private String journalState="";
    private String receiveScope,receiveAccount;
    private boolean receivingMirror;
    private final Runnable journalTick=this::pumpJournal;
    private Runnable journalTapFeedback;

    private void endJournalTap(){
        Runnable reset=journalTapFeedback;
        journalTapFeedback=null;
        if(reset!=null)reset.run();
    }

    private void queueJournal(long delay){
        journalHandler.removeCallbacks(journalTick);
        if(alive()&&started)journalHandler.postDelayed(journalTick,delay);
    }
    private void pumpJournal(){
        if(!alive()||!started)return;
        if(!journalVisible.get()||checkingAccount||onboardingRequired||isLocked()||busy||journalRunning||model==null||
           editorOwner!=null||launchingExternal!=-1||!sheets.isEmpty()||hasPrivateDialogs()||pages.top()!=null){
            queueJournal(4000);return;
        }
        long remaining=journalSchedule.remaining(SystemClock.elapsedRealtime());
        if(remaining>0){queueJournal(remaining);return;}
        journalRunning=true;
        journalSchedule.begin();
        if(journalWorker==null)journalWorker=new DiaryJournalForeground(getApplicationContext(),
            ()->journalVisible.get()&&journalSchedule.active());
        final String requested=receiveScope,requestedAccount=receiveAccount;
        try{
            journalNetwork.execute(()->{
                DiaryJournalForeground.Result result=null;Exception failure=null;
                try{result=journalWorker.step(requested,requestedAccount);}catch(Exception e){failure=e;}
                DiaryJournalForeground.Result current=result;Exception problem=failure;
                runOnUiThread(()->{
                    journalRunning=false;
                    boolean slow=problem instanceof SyncPilot.Problem && ((SyncPilot.Problem)problem).cooldownSeconds()>0;
                    boolean transientError=journalNetworkFailure(problem);
                    long pollDelay=journalSchedule.finish(SystemClock.elapsedRealtime(),slow,transientError,current!=null&&current.more);
                    if(!alive()||!started||!journalVisible.get())return;
                    if(isLocked()||!journalSchedule.canDisplay()||waitingForWrite){endJournalTap();queueJournal(pollDelay);return;}
                    String previousState=journalState;
                    if(requested!=null&&requested.equals(receiveScope)&&
                       ((current!=null&&(current.mirror!=null||current.detached))||(problem!=null&&!slow&&!transientError)))receiveScope=null;
                    if(requested!=null&&current!=null&&current.detached){
                        journalState="当前账号或绑定不可用，未重新接收。";
                        endJournalTap();
                        if(tab==0)redraw();
                        queueJournal(pollDelay);return;
                    }
                    if(current!=null){
                        if(current.mirror==null){
                            journalState=current.status;
                            if(current.detached&&disk.isMirror())selectPairedDiary(null,null);
                        }else{
                            // The worker finished, but the displayed model may still be older.
                            journalState="正在打开本机同步记录。";
                            Runnable tapped=journalTapFeedback;
                            receivingMirror=selectPairedDiary(current.mirror,
                                ()->journalVisible.get()&&journalSchedule.canDisplay(),requested!=null,reloaded->{
                                    journalState=current.status;
                                    if(!reloaded&&tapped!=null)tapped.run();
                                    if(!reloaded&&tab==0&&!previousState.equals(journalState))redraw();
                                });
                            if(!receivingMirror)journalState="本机记录尚未打开，稍后重试。";
                        }
                    }else if(problem!=null){
                        if(transientError||slow){
                            String connection=slow?"操作太频繁，请稍等片刻。":SyncPilot.connectionMessage(problem);
                            journalState=connection!=null?connection:(requested==null?"网络暂不可用，稍后自动重试。本机改动已保留。":"连接暂不稳定，稍后自动继续接收。");
                            if(!disk.isMirror()&&requested==null)
                                journalState=t(journalState)+"\n"+t("当前显示的是本机原手帐。要编辑共同手帐，请等它打开后再操作。");
                        }else if(problem instanceof SyncPilot.Problem){
                            SyncPilot.Problem api=(SyncPilot.Problem)problem;
                            if(api.endsJournalSession()){
                                FILES.execute(()->ReminderReceiver.detach(getApplicationContext(),null,false));
                                if(disk.isMirror())selectPairedDiary(null,null);
                            }
                            journalState=SyncPilot.explain(appLanguage,problem);
                        }else{
                            journalState=LocalCopy.presentError(appLanguage,problem,"同步暂未完成，原记录和本机编辑已保留。");
                        }
                    }
                    endJournalTap();
                    if(!busy&&!receivingMirror&&!waitingForWrite&&pages.top()==null&&sheets.isEmpty()&&!hasPrivateDialogs()&&!previousState.equals(journalState)&&tab==0)redraw();
                    queueJournal(pollDelay);
                });
            });
        }catch(java.util.concurrent.RejectedExecutionException ignored){journalRunning=false;}
    }

    /** Only the authenticated foreground coordinator may call this. No external intent carries a lease. */
    boolean selectPairedDiary(DiaryStore target, java.util.function.BooleanSupplier lease) {
        return selectPairedDiary(target,lease,false,ignored->{});
    }
    private boolean selectPairedDiary(DiaryStore target, java.util.function.BooleanSupplier lease,boolean forceReload,java.util.function.Consumer<Boolean> shown) {
        if(!alive()||!started||isLocked()||busy||model==null||launchingExternal!=-1||pendingImport!=null||
           cameraUri!=null||!imageGroup.isEmpty()||editorOwner!=null)return false;
        if(target!=null&&(!target.isMirror()||lease==null||!lease.getAsBoolean()))return false;
        final DiaryStore before=disk, chosen=target==null?new DiaryStore(getApplicationContext()):target;
        if(java.util.Objects.equals(before.scope(),chosen.scope())&&!chosen.isMirror())return true;
        busy=true;
        FILES.execute(()->{
            try {
                DiaryStore.MirrorRead r=chosen.isMirror()?chosen.readMirror():null;
                DiaryModel loaded=r==null?chosen.load():r.model;
                DiaryModel own=r==null?null:new DiaryStore(getApplicationContext()).load();
                runOnUiThread(()->{
                    busy=false;receivingMirror=false;
                    if(!alive()||disk!=before||!started||isLocked()||editorOwner!=null||launchingExternal!=-1||
                       (target!=null&&!lease.getAsBoolean()))return;
                    boolean sameScope=java.util.Objects.equals(before.scope(),chosen.scope());
                    // An explicit reacquire also refreshes the UI model even if the on-disk bytes match.
                    if(!forceReload&&sameScope&&r!=null&&r.stamp.equals(mirrorStamp)){personalExpenses=own;shown.accept(false);return;}
                    if(sameScope&&(pages.top()!=null||!sheets.isEmpty()||hasPrivateDialogs()))return;
                    clearRoutes();
                    for(SheetDialog dialog:new ArrayList<>(sheets))dialog.dismissImmediately();
                    for(android.app.Dialog dialog:new ArrayList<>(privateDialogs))dialog.dismiss();
                    scrollPositions.clear();photoCache.evictAll();afterUnlock=null;writeSuccess=null;
                    disk=chosen;model=loaded;personalExpenses=own;mirrorStamp=r==null?null:r.stamp;bootError=null;if(!sameScope){if(tab!=ConversationLayout.CHAT_HUB)tab=0;planMode=0;memoriesMode=0;}
                    shown.accept(true);redraw();openFromNotification(getIntent());
                });
            }catch(Exception e){runOnUiThread(()->{
                busy=false;receivingMirror=false;
                if(!alive()||disk!=before||(target!=null&&!lease.getAsBoolean()))return;
                if(target!=null)journalState="本机记录尚未打开，稍后重试。";
                showWhenUnlocked(()->{if(tab==0)redraw();error(message(e));});
            });}
        });
        return true;
    }

    private void open() {
        bootError=null;model=null;redraw();
        FILES.execute(()->{
            try {
                ReminderReceiver.loadCopy(getApplicationContext());
                // Avoid blocking the first frame on the resource parser and notification IPC.
                try{ReminderReceiver.ensureChannels(getApplicationContext());}
                catch(RuntimeException unavailable){ /* The receiver checks again before posting. */ }
                boolean required=AccountActivity.requiresSignIn(this);
                DiaryModel loaded=disk.load();rememberBackupBaseline(loaded);runOnUiThread(()->{
                if(!alive())return;
                onboardingRequired=required;checkingAccount=false;model=loaded;redraw();
                queueChatRecovery(1500,false);
                maybeShowWelcome();
                Runnable pending=afterLoad;afterLoad=null;
                if(pending!=null)pending.run();
                if(restoreSettings){restoreSettings=false;showWhenUnlocked(this::showSettings);}
                returnFromContactWhenReady();
                openFromNotification(getIntent());
            }); }
            catch(Exception e) { runOnUiThread(()->{if(alive()){bootError=message(e);redraw();}}); }
        });
    }
    @Override public void onBackPressed() {
        RouteHandle top=pages.top();
        if(top!=null){top.dismiss();return;}
        if((tab==1||tab==5)&&!isLocked()){switchMainTab(0);return;}
        super.onBackPressed();
    }
    private void switchMainTab(int destination) {
        clearRoutes();
        tab=destination;
        redraw();
    }
    private void refreshSection(){redraw();}
    private void showSettings() {
        if(model==null || model.archived() || isLocked() || settingsRoute!=null)return;
        tab=4;
        redraw();
        detail(t("设置"),(body,route)->{
            settingsRoute=route;
            route.setOnDismissListener(ignored->{if(settingsRoute==route)settingsRoute=null;});
            renderSettingsBody();
        });
    }
    private void renderSettingsBody(){
        if(settingsRoute==null)return;
        LinearLayout previous=content;
        content=settingsRoute.body;
        try{content.removeAllViews();settingsPage();}finally{content=previous;}
    }
    private String t(String key){return LocalCopy.text(appLanguage,key);}
    private String tf(String key,Object...args){return LocalCopy.format(appLanguage,key,args);}
    private java.util.Locale uiLocale(){return LocalCopy.locale(appLanguage);}
    private void refreshLanguageFormats(){
        dayFmt=DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM).withLocale(uiLocale()).withZone(zone);
        timeFmt=DateTimeFormatter.ofLocalizedDateTime(java.time.format.FormatStyle.MEDIUM,java.time.format.FormatStyle.SHORT)
            .withLocale(uiLocale()).withZone(zone);
    }
    private int dp(float f) { return Math.round(f*getResources().getDisplayMetrics().density); }
    private void enableChromeWindow(){
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        if(Build.VERSION.SDK_INT>=29){
            getWindow().setStatusBarContrastEnforced(false);
            getWindow().setNavigationBarContrastEnforced(false);
        }
        if(Build.VERSION.SDK_INT>=30){
            getWindow().setDecorFitsSystemWindows(false);
        }else{
            View decor=getWindow().getDecorView();
            decor.setSystemUiVisibility(decor.getSystemUiVisibility()|View.SYSTEM_UI_FLAG_LAYOUT_STABLE|
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }
    private void palette() {
        night=(getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES;
        bg=night?0xFF000000:0xFFF2F2F7;
        paper=night?0xFF1C1C1E:Color.WHITE;
        ink=night?0xFFF5F5F7:0xFF1C1C1E;
        muted=night?0xFFB5B5BD:0xFF54545D;
        accent=diaryColor.text(night);soft=diaryColor.surface(night);
        stroke=night?0xFF3A3A40:0xFFDADAE1;
        WindowChrome.appearance(getWindow(),night);
    }
    @Override public void onWindowFocusChanged(boolean hasFocus){
        super.onWindowFocusChanged(hasFocus);
        if(hasFocus)WindowChrome.appearance(getWindow(),night);
    }
    private void installChromeInsets(LinearLayout root){
        root.setOnApplyWindowInsetsListener((view,insets)->{
            int left,top,right,systemBottom,keyboard;
            if(Build.VERSION.SDK_INT>=30){
                android.graphics.Insets safe=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
                left=safe.left;top=safe.top;right=safe.right;systemBottom=safe.bottom;
                keyboard=insets.getInsets(WindowInsets.Type.ime()).bottom;
            }else{
                left=insets.getSystemWindowInsetLeft();top=insets.getSystemWindowInsetTop();
                right=insets.getSystemWindowInsetRight();systemBottom=insets.getStableInsetBottom();
                keyboard=insets.getSystemWindowInsetBottom();
                if(Build.VERSION.SDK_INT>=28&&insets.getDisplayCutout()!=null){
                    android.view.DisplayCutout notch=insets.getDisplayCutout();
                    left=Math.max(left,notch.getSafeInsetLeft());top=Math.max(top,notch.getSafeInsetTop());
                    right=Math.max(right,notch.getSafeInsetRight());systemBottom=Math.max(systemBottom,notch.getSafeInsetBottom());
                }
            }
            View bar=root.findViewById(TAB_BAR_ID);
            if(bar!=null)bar.setPadding(0,0,0,keyboard>systemBottom?0:systemBottom);
            view.setPadding(left,top,right,bar==null?Math.max(systemBottom,keyboard):keyboard>systemBottom?keyboard:0);
            if(Build.VERSION.SDK_INT>=30)return WindowInsets.CONSUMED;
            return insets.consumeSystemWindowInsets();
        });
    }
    private LinearLayout column(){LinearLayout v=new LinearLayout(this);v.setOrientation(LinearLayout.VERTICAL);return v;}
    private LinearLayout row(){LinearLayout v=new LinearLayout(this);v.setOrientation(LinearLayout.HORIZONTAL);v.setGravity(Gravity.CENTER_VERTICAL);return v;}
    private GradientDrawable round(int color,int radius){
        GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;
    }
    private void touch(View v,int color,int radius){
        v.setBackground(new RippleDrawable(ColorStateList.valueOf((accent & 0x00ffffff)|0x21000000),round(color,radius),round(Color.WHITE,radius)));
    }
    private TextView label(String value,float size,int color,boolean medium){
        TextView v=new TextView(this);v.setText(value);v.setTextSize(size);v.setTextColor(color);
        if(medium)v.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        v.setFontFeatureSettings("'tnum'");
        v.setLineSpacing(dp(2),1f);return v;
    }
    private ImageView icon(int resource,int tint,int size){
        ImageView v=new ImageView(this);v.setImageResource(resource);v.setImageTintList(ColorStateList.valueOf(tint));
        v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        v.setMinimumWidth(dp(size));v.setMinimumHeight(dp(size));
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return v;
    }
    private View hairline(int start){
        View line=new View(this){
            final android.graphics.Paint paint=new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(android.graphics.Canvas canvas){
                paint.setColor(stroke);paint.setStrokeWidth(Math.max(1f,getResources().getDisplayMetrics().density*0.5f));
                float y=getHeight()*0.5f;
                canvas.drawLine(dp(start),y,getWidth(),y,paint);
            }
        };
        line.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        line.setLayoutParams(new LinearLayout.LayoutParams(-1,Math.max(1,dp(0.5f))));
        return line;
    }
    private void haptic(View view,boolean success){
        int feedback=success&&Build.VERSION.SDK_INT>=30?android.view.HapticFeedbackConstants.CONFIRM:
            android.view.HapticFeedbackConstants.CLOCK_TICK;
        view.performHapticFeedback(feedback);
    }
    private void gap(LinearLayout target,int size){target.addView(new View(this),1,dp(size));}
    private void section(LinearLayout target,String name){
        gap(target,20);
        TextView heading=label(name,18,ink,true);
        if(Build.VERSION.SDK_INT>=28)heading.setAccessibilityHeading(true);
        target.addView(heading);gap(target,8);
    }
    private void hint(LinearLayout target,String value){
        TextView t=label(value,13,muted,false);t.setPadding(dp(2),dp(5),dp(2),dp(8));target.addView(t);
    }
    private LinearLayout card(LinearLayout target,int color){
        LinearLayout c=column();c.setPadding(dp(16),dp(16),dp(16),dp(16));c.setBackground(round(color,20));
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.setMargins(0,0,0,dp(10));target.addView(c,p);return c;
    }
    private void action(LinearLayout target,String title,Runnable next,boolean major){
        Button b=new Button(this);b.setAllCaps(false);b.setTextSize(15);b.setTextColor(major?Color.WHITE:accent);
        b.setMinHeight(dp(50));b.setMinimumHeight(dp(50));b.setGravity(Gravity.CENTER);
        b.setMinWidth(0);b.setMinimumWidth(0);
        b.setSingleLine(false);b.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_BALANCED);
        b.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));b.setStateListAnimator(null);
        b.setFontFeatureSettings("'tnum'");
        // Older callers used a full-width plus as text. Retain the action but use the actual vector.
        if(title.startsWith("＋")||title.startsWith("+ ")){
            android.graphics.drawable.Drawable plus=getDrawable(R.drawable.ic_plus).mutate();
            plus.setTint(major?Color.WHITE:accent);plus.setBounds(0,0,dp(16),dp(16));
            String plain=title.substring(1).trim();
            android.text.SpannableString caption=new android.text.SpannableString("  "+plain);
            caption.setSpan(new android.text.style.ImageSpan(plus,android.text.style.ImageSpan.ALIGN_BASELINE),0,1,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            b.setText(caption);b.setContentDescription(plain);
        }else b.setText(title);b.setPadding(dp(18),dp(10),dp(18),dp(10));
        PartnerChrome.fill(b, major ? diaryColor.primary : soft, major ? Color.WHITE : accent, 30, major);
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.setMargins(0,dp(5),0,dp(6));target.addView(b,p);
        b.setOnClickListener(v->{if(major)haptic(v,false);next.run();});
    }
    private static final Object ENTRY_GROUP=new Object();
    private void entry(LinearLayout target,String title,String sub,Runnable next){
        entry(target,title,sub,tab==0?R.drawable.ic_heart:TAB_ICONS[tab],next);
    }
    private TextView entry(LinearLayout target,String title,String sub,int iconId,Runnable next){
        LinearLayout group;
        View last=target.getChildCount()==0?null:target.getChildAt(target.getChildCount()-1);
        if(last instanceof LinearLayout && last.getTag()==ENTRY_GROUP){
            group=(LinearLayout)last;group.addView(hairline(66));
        }else{
            group=column();group.setTag(ENTRY_GROUP);group.setBackground(round(paper,22));group.setClipToOutline(true);
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);
            params.bottomMargin=dp(6);target.addView(group,params);
        }
        LinearLayout item=row();item.setMinimumHeight(dp(sub==null||sub.isEmpty()?56:74));
        item.setPaddingRelative(dp(15),dp(12),dp(15),dp(12));
        group.addView(item,new LinearLayout.LayoutParams(-1,-2));
        boolean settings=tab==4 && target==content;
        int symbol=iconId==0?R.drawable.ic_journal:iconId;
        int tone=PartnerChrome.role(symbol,accent,night);
        int side=settings?34:38;
        FrameLayout badge=new FrameLayout(this);
        int fill=settings?PartnerChrome.role(symbol,diaryColor.primary,false):DiaryColor.mix(paper,tone,night?.19:.11);
        badge.setBackground(PartnerChrome.surface(badge,settings?DiaryColor.mix(fill,Color.WHITE,.12):fill,fill,settings?10:12,0));
        LinearLayout.LayoutParams badgeParams=new LinearLayout.LayoutParams(dp(side),dp(side));
        badgeParams.setMarginEnd(dp(13));item.addView(badge,badgeParams);
        badge.addView(icon(symbol,settings?Color.WHITE:tone,20),
                new FrameLayout.LayoutParams(dp(20),dp(20),Gravity.CENTER));
        LinearLayout words=column();words.setMinimumWidth(0);
        words.addView(label(title,16,ink,!settings));
        TextView subtitle=sub!=null&&!sub.isEmpty()?label(sub,14,muted,false):null;
        if(subtitle!=null){gap(words,3);words.addView(subtitle);}
        item.addView(words,new LinearLayout.LayoutParams(0,-2,1));
        if(next!=null){
            ImageView arrow=icon(R.drawable.ic_chevron,night?0xFF727278:0xFFA2A2AA,14);
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(dp(14),dp(14));params.setMarginStart(dp(8));
            item.addView(arrow,params);touch(item,Color.TRANSPARENT,0);
            item.setFocusable(true);item.setClickable(true);
            if(Build.VERSION.SDK_INT>=28)item.setScreenReaderFocusable(true);
            item.setOnClickListener(v->next.run());
        }
        return subtitle;
    }
    private void emptyState(LinearLayout target,int iconId,String title,String subtitle,String button,Runnable callback){
        LinearLayout empty=card(target,paper);empty.setGravity(Gravity.CENTER_HORIZONTAL);
        FrameLayout badge=new FrameLayout(this);badge.setBackground(round(soft,18));
        empty.addView(badge,new LinearLayout.LayoutParams(dp(54),dp(54)));
        badge.addView(icon(iconId,accent,27),new FrameLayout.LayoutParams(dp(27),dp(27),Gravity.CENTER));
        gap(empty,12);TextView name=label(title,18,ink,true);name.setGravity(Gravity.CENTER);empty.addView(name);
        gap(empty,4);TextView helper=label(subtitle,14,muted,false);helper.setGravity(Gravity.CENTER);empty.addView(helper);
        if(button!=null&&callback!=null){gap(empty,8);action(empty,button,callback,false);}
    }
    private void placeTabHeading(LinearLayout target,int index){
        LinearLayout header=row();header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title=label(t(TABS[index]),30,ink,true);title.setTypeface(Typeface.create("sans-serif",Typeface.BOLD));
        title.setId(LARGE_HEADING_ID);
        if(Build.VERSION.SDK_INT>=28)title.setAccessibilityHeading(true);
        header.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        LinearLayout tools=tabTools(index);
        if(tools!=null)header.addView(tools,new LinearLayout.LayoutParams(-2,-2));
        target.addView(header);
    }
    private View tabTool(int resource,String description,Runnable action){
        FrameLayout button=new FrameLayout(this);
        button.setContentDescription(description);button.setFocusable(true);button.setClickable(true);
        button.setAccessibilityDelegate(new View.AccessibilityDelegate(){
            @Override public void onInitializeAccessibilityNodeInfo(View host,android.view.accessibility.AccessibilityNodeInfo info){
                super.onInitializeAccessibilityNodeInfo(host,info);info.setClassName("android.widget.Button");
            }
        });
        FrameLayout disc=new FrameLayout(this);
        boolean add=resource==R.drawable.ic_plus;
        disc.setBackground(PartnerChrome.surface(disc,add?diaryColor.primary:paper,add?diaryColor.primary:paper,22,add?0:stroke));
        disc.setElevation(dp(1));
        button.addView(disc,new FrameLayout.LayoutParams(dp(40),dp(40),Gravity.CENTER));
        PartnerChrome.press(button);
        disc.setForeground(new RippleDrawable(ColorStateList.valueOf(add?0x35FFFFFF:0x1D777777),null,round(Color.WHITE,22)));
        disc.setDuplicateParentStateEnabled(true);
        disc.addView(icon(resource,add?Color.WHITE:accent,21),new FrameLayout.LayoutParams(dp(21),dp(21),Gravity.CENTER));
        button.setOnClickListener(view->{haptic(view,false);action.run();});
        return button;
    }
    private LinearLayout tabTools(int index){
        if(index!=0&&index!=1&&index!=3)return null;
        LinearLayout tools=row();
        if(index==0)tools.addView(tabTool(R.drawable.summary_sliders,t("编辑首页摘要"),this::editHomeSummary),
            new LinearLayout.LayoutParams(dp(48),dp(48)));
        else if(index==1)tools.addView(tabTool(R.drawable.ic_plus,t("新增"),this::openPlanEditorForCurrentMode),
            new LinearLayout.LayoutParams(dp(48),dp(48)));
        else {
            tools.addView(tabTool(R.drawable.ic_journal,t("日记"),this::openJournalFromTab),new LinearLayout.LayoutParams(dp(48),dp(48)));
            tools.addView(tabTool(R.drawable.ic_plus,t("记录一次约会"),()->dateEditor(null)),new LinearLayout.LayoutParams(dp(48),dp(48)));
        }
        return tools;
    }
    private void openJournalFromTab(){journalsPage();}
    private void beginTabChrome(LinearLayout root,ScrollView scroll){
        if(scroll.getParent()!=root)return;
        int index=root.indexOfChild(scroll),rootTab=tab;
        android.view.ViewGroup.LayoutParams original=scroll.getLayoutParams();
        root.removeView(scroll);
        FrameLayout holder=new FrameLayout(this);root.addView(holder,index,original);
        holder.addView(scroll,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout sticky=column();sticky.setBackgroundColor(bg);sticky.setAlpha(0f);sticky.setVisibility(View.INVISIBLE);
        sticky.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        FrameLayout toolbar=new FrameLayout(this);sticky.addView(toolbar,new LinearLayout.LayoutParams(-1,dp(48)));
        TextView inline=label(t(TABS[rootTab]),17,ink,true);inline.setGravity(Gravity.CENTER);
        inline.setSingleLine(true);inline.setEllipsize(TextUtils.TruncateAt.END);
        if(Build.VERSION.SDK_INT>=28)inline.setAccessibilityHeading(true);
        FrameLayout.LayoutParams titleParams=new FrameLayout.LayoutParams(-1,-1);
        LinearLayout tools=tabTools(rootTab);
        if(tools!=null){
            int space=dp(rootTab==3?103:55);
            titleParams.setMarginStart(space);titleParams.setMarginEnd(space);
        }
        toolbar.addView(inline,titleParams);
        if(tools!=null){
            FrameLayout.LayoutParams toolParams=new FrameLayout.LayoutParams(-2,-1,Gravity.END|Gravity.TOP);
            toolParams.setMarginEnd(dp(6));toolbar.addView(tools,toolParams);tools.setVisibility(View.INVISIBLE);
        }
        sticky.addView(hairline(0));holder.addView(sticky,new FrameLayout.LayoutParams(-1,-2,Gravity.TOP));
        scroll.setOnScrollChangeListener((v,x,y,lastX,lastY)->{
            float fraction=Math.max(0f,Math.min(1f,(y-dp(14))/(float)Math.max(dp(42),1)));
            sticky.setVisibility(fraction>0f?View.VISIBLE:View.INVISIBLE);sticky.setAlpha(fraction);
            sticky.setImportantForAccessibility(fraction>=0.95f?View.IMPORTANT_FOR_ACCESSIBILITY_AUTO:View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            if(tools!=null)tools.setVisibility(fraction>=0.95f?View.VISIBLE:View.INVISIBLE);
            TextView big=scroll.findViewById(LARGE_HEADING_ID);
            if(big!=null){
                big.setAlpha(1f-fraction);
                big.setImportantForAccessibility(fraction>=0.95f?View.IMPORTANT_FOR_ACCESSIBILITY_NO:View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
            }
        });
    }
    private ScrollView pendingMemoriesScroll;
    private int memoriesSwitchToken;
    private void saveScroll(){
        // A fast second tap must not overwrite a panel's saved offset before its restore runs.
        if(pageScroll!=null&&pageScroll!=pendingMemoriesScroll&&!pageKey.isEmpty())
            scrollPositions.put(pageKey,pageScroll.getScrollY());
    }
    private String currentPage(){
        return model==null||isLocked()?"":model.archived()?"archive":
            "tab:"+tab+(tab==1?":"+planMode:tab==3?":"+memoriesMode:"");
    }
    private void attachPage(LinearLayout root,ScrollView scroll){
        pendingMemoriesScroll=null;memoriesSwitchToken++;
        pageScroll=scroll;pageKey=currentPage();final int y=scrollPositions.getOrDefault(pageKey,0);
        installChromeInsets(root);
        boolean archived=model!=null&&model.archived();
        if((isLocked()&&!preservingExternalForm)||model==null||bootError!=null||archived!=previousArchive)clearRoutes();
        previousArchive=archived;
        baseScreen=root;
        if(settingsRoute!=null&&!isLocked()&&!preservingExternalForm)renderSettingsBody();
        showScreen(isLocked()||pages.top()==null?root:pages.top().screen);
        if(y>0)scroll.post(()->{if(pageScroll==scroll)scroll.scrollTo(0,y);});
    }
    private void redraw() {
        saveScroll();palette();
        LinearLayout root=column(); root.setBackgroundColor(bg);
        ScrollView scroll=new ScrollView(this); scroll.setFillViewport(true);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1)); content=column();
        content.setPadding(dp(19),dp(14),dp(19),dp(21)); scroll.addView(content);
        if(isLocked()){
            content.addView(label(t("伴侣"),34,ink,true));hint(content,t("手帐已锁定。请使用设备身份验证。"));
            action(content,t("解锁手帐"),()->authenticate(false),true);attachPage(root,scroll);return;
        }
        if(bootError!=null) {
            content.addView(label(t("无法打开手帐"),27,ink,true)); hint(content,tf("%1$s。没有清除任何原有数据。",bootError));
            action(content,t("重试"),this::open,true); attachPage(root,scroll); return;
        }
        if(model==null||checkingAccount){hint(content,t("正在打开手帐…"));attachPage(root,scroll);return;}
        if(onboardingRequired){
            content.addView(label(t("伴侣"),34,ink,true));
            action(content,t("注册或登录"),this::maybeShowWelcome,true);
            attachPage(root,scroll);return;
        }
        if(model.archived()){
            archiveHistory(); attachPage(root,scroll); return;
        }
        if(tab==2||tab==3){
            installMemoriesChrome(root,scroll,content);
        }else{
            beginTabChrome(root,scroll);
            placeTabHeading(content,tab);
            if(tab==0&&!journalState.isEmpty())homeJournalStatus();
            if(tab==1)hint(content,t("留一点期待给未来"));
            if(tab==0)home();
            else if(tab==1)plans();
            else if(tab==5)chatMusicHub();
            else usPage();
        }
        root.addView(bottomBar(),-1,-2);
        attachPage(root,scroll);

    }

    private void installMemoriesChrome(LinearLayout root,ScrollView scroll,LinearLayout body){
        LinearLayout header=column();header.setBackgroundColor(bg);
        header.setPadding(dp(19),dp(4),dp(19),dp(5));
        root.addView(header,0,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout heading=row();heading.setMinimumHeight(dp(48));
        header.addView(heading,new LinearLayout.LayoutParams(-1,-2));
        TextView title=label(t(TABS[tab]),24,ink,true);
        if(Build.VERSION.SDK_INT>=28)title.setAccessibilityHeading(true);
        heading.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        LinearLayout tools=row();heading.addView(tools,new LinearLayout.LayoutParams(dp(96),-2));
        LinearLayout memoryControls=column();
        Runnable updateControls=()->{
            title.setText(t(TABS[tab]));tools.removeAllViews();
            memoryControls.setVisibility(tab==3?View.VISIBLE:View.GONE);
            if(tab==3)tools.addView(tabTool(R.drawable.ic_journal,t("日记"),this::openJournalFromTab),
                new LinearLayout.LayoutParams(dp(48),dp(48)));
            else tools.addView(new View(this),new LinearLayout.LayoutParams(dp(48),dp(48)));
            tools.addView(tabTool(R.drawable.ic_plus,t(tab==3?"记录一次约会":"添加地点"),()->{
                if(tab==3)dateEditor(null);else placeEditor(null);
            }),new LinearLayout.LayoutParams(dp(48),dp(48)));
        };
        root.setFocusableInTouchMode(true);
        segments(header,new String[]{"回忆","足迹"},tab==2?1:0,index->{
            if(pageScroll!=scroll||content!=body||isLocked()||pages.top()!=null)return;
            saveScroll();
            View focus=getCurrentFocus();
            if(focus instanceof EditText){
                android.view.inputmethod.InputMethodManager ime=getSystemService(android.view.inputmethod.InputMethodManager.class);
                if(ime!=null)ime.hideSoftInputFromWindow(focus.getWindowToken(),0);
                focus.clearFocus(); root.requestFocus();
            }
            tab=index==1?2:3;
            updateControls.run();
            replaceMemoriesPanel(scroll,body);
        },true);
        segments(memoryControls,new String[]{"时间线","日历","相册","统计"},memoriesMode,index->{
            if(tab!=3||pageScroll!=scroll||content!=body||isLocked()||pages.top()!=null)return;
            saveScroll();
            memoriesMode=index;
            replaceMemoriesPanel(scroll,body);
        },true);
        header.addView(memoryControls,new LinearLayout.LayoutParams(-1,-2));
        updateControls.run();
        body.setPadding(dp(19),0,dp(19),dp(21));
        renderMemoriesPanel();
    }

    private void replaceMemoriesPanel(ScrollView scroll,LinearLayout body){
        pageKey=currentPage();
        body.removeAllViews();
        renderMemoriesPanel();
        final String key=pageKey;
        final int position=scrollPositions.getOrDefault(key,0);
        final int token=++memoriesSwitchToken;
        scroll.scrollTo(0,0);
        pendingMemoriesScroll=position>0?scroll:null;
        if(position>0)scroll.post(()->{
            if(token!=memoriesSwitchToken||pageScroll!=scroll||!key.equals(pageKey))return;
            pendingMemoriesScroll=null;
            scroll.scrollTo(0,position);
        });
    }

    private void renderMemoriesPanel(){
        if(tab==2){hint(content,t("一起去过的地方"));places();}
        else {hint(content,t("照片、约会与日记"));memories();}
    }

    private void archiveHistory() {
        content.addView(label(t("约会历史"),34,ink,true));
        LinearLayout banner=card(content,paper);
        banner.addView(label(t("手帐已封存"),22,ink,true));
        hint(banner,tf("于 %1$s 封存 · 仅浏览",date(model.archivedAt())));
        List<JSONObject> history=model.order("dates","when",false);
        section(content,tf("过去的约会 · %1$d 次",history.size()));
        if(history.isEmpty()) hint(content,t("没有可显示的约会记录。"));
        YearMonth previous=null;
        for(JSONObject event:history) {
            YearMonth month=YearMonth.from(Instant.ofEpochMilli(time(event,"when")).atZone(zone));
            if(!month.equals(previous)){section(content,month.format(DateTimeFormatter.ofPattern("zh-Hans".equals(appLanguage)?"yyyy年M月":t("年月格式"),uiLocale())));previous=month;}
            showDateRow(content,event);
        }
        gap(content,16);
        action(content,t("导出完整备份"),this::exportPicker,false);
    }

    private View bottomBar(){
        View dock=PartnerDock.create(this,tab==2?3:tab,appLanguage,dockPalette(),n->{
            if(n!=tab&&!(n==3&&tab==2)){switchMainTab(n);return;}
            if(pageScroll!=null)pageScroll.scrollTo(0,0);
        });
        dock.setId(TAB_BAR_ID);
        return dock;
    }
    private int[] dockPalette(){
        return new int[]{DiaryColor.mix(bg,paper,night?0.70:0.86),stroke,accent,muted,soft,bg,paper};
    }
    // Music lookup and occasional delivery share one foreground worker. It can
    // retire while idle and never blocks journal, storage, or main-thread work.
    private final ExecutorService musicNetwork=new java.util.concurrent.ThreadPoolExecutor(0,1,30,
        java.util.concurrent.TimeUnit.SECONDS,new java.util.concurrent.LinkedBlockingQueue<>());
    private volatile boolean chatResumed;
    private volatile long chatEpoch;
    private boolean chatRecovering,chatReconnected;
    private final Runnable chatRecoveryTick=this::recoverChat;
    private void queueChatRecovery(long delay,boolean connected){
        if(!chatResumed||!alive()||!started||isLocked()||contactInFlight)return;
        chatReconnected|=connected;
        journalHandler.removeCallbacks(chatRecoveryTick);
        journalHandler.postDelayed(chatRecoveryTick,delay);
    }
    private void recoverChat(){
        if(chatRecovering||!chatResumed||!privateReady()||checkingAccount||onboardingRequired||contactInFlight||
                model.archived()||!DeviceAuthentication.interactive(this))return;
        long epoch=chatEpoch,generation=AppLockTrips.PROCESS.generation();
        boolean connected=chatReconnected;
        chatReconnected=false;chatRecovering=true;
        musicNetwork.execute(()->{
            long wait=-1L;
            try{
                wait=PartnerContactActivity.deliverPending(this,()->chatResumed&&journalVisible.get()&&epoch==chatEpoch&&
                    generation==AppLockTrips.PROCESS.generation(),connected);
            }catch(InterruptedException paused){Thread.currentThread().interrupt();}
            catch(Exception invalid){/* Retain the sealed submission for reconciliation in the conversation. */}
            final long delay=wait;
            runOnUiThread(()->{
                chatRecovering=false;
                if(epoch!=chatEpoch||chatReconnected)queueChatRecovery(1000,false);
                else if(delay>=0)queueChatRecovery(Math.max(500L,delay),false);
            });
        });
    }

    private void chatMusicHub(){
        android.content.res.Configuration config=getResources().getConfiguration();
        boolean stack=config.fontScale>=1.25f||config.screenWidthDp<350;
        LinearLayout chats=stack?column():row();
        chats.setBaselineAligned(false);
        content.addView(chats,-1,-2);
        chatCard(chats,stack,t("两人聊天"),t("查看历史消息，继续和对方聊天。"),R.drawable.tab_chat,()->openContact(true));
        chatCard(chats,stack,t("AI 聊天"),t("AI 对话不会共享给伴侣。"),R.drawable.ic_sparkle,()->{
            if(!privateReady() || onboardingRequired || model.archived())return;
            if(AccountActivity.chatBuild(this)!=null)openGemini();
            else detail(t("AI 聊天"),(body,page)->aiChat=new AIChatPage(body,page));
        });
        section(content,t("快捷入口"));
        entry(content,t("经期共享"),t("记录和预测经期，按需与伴侣共享。"),R.drawable.ic_cycle,()->{
            if(privateReady() && !onboardingRequired && !model.archived())
                launchPrivateChild(new Intent(this,CycleTrackingActivity.class).putExtra("language",appLanguage), CYCLE_RESULT);
        });
        entry(content,t("共享歌单"),t("用自己的音乐 App 搜歌"),R.drawable.ic_playlist,this::sharedMusic);
        entry(content,PartnerDock.contactText(appLanguage,1),PartnerDock.contactText(appLanguage,2),
              R.drawable.tab_live_location,()->openContact(false));
        entry(content,t("AI 灵感"),t("安排约会、寻找美食，或写一句纪念日祝福"),R.drawable.ic_sparkle,this::ideaHub);
    }
    private void chatCard(LinearLayout group,boolean stack,String title,String detail,int symbol,Runnable open){
        int tone=PartnerChrome.role(symbol,diaryColor.primary,false);
        int wash=PartnerChrome.role(symbol,accent,night);
        LinearLayout panel=column();
        panel.setPadding(dp(17),dp(17),dp(17),dp(17));
        GradientDrawable fill=PartnerChrome.surface(panel,DiaryColor.mix(paper,wash,.14),DiaryColor.mix(paper,wash,.035),24,night?0x1FFFFFFF:0x0C000000);
        panel.setBackground(new RippleDrawable(ColorStateList.valueOf((wash&0x00ffffff)|0x22000000),fill,round(Color.WHITE,24)));
        LinearLayout.LayoutParams lp=stack?new LinearLayout.LayoutParams(-1,-2):new LinearLayout.LayoutParams(0,-1,1);
        if(group.getChildCount()>0){if(stack)lp.topMargin=dp(12);else lp.setMarginStart(dp(12));}
        group.addView(panel,lp);
        LinearLayout head=row();
        FrameLayout badge=new FrameLayout(this);
        badge.setBackground(PartnerChrome.surface(badge,DiaryColor.mix(tone,Color.WHITE,.12),tone,15,0));
        badge.addView(icon(symbol,Color.WHITE,24),new FrameLayout.LayoutParams(dp(24),dp(24),Gravity.CENTER));
        head.addView(badge,dp(46),dp(46));head.addView(new View(this),new LinearLayout.LayoutParams(0,1,1));
        head.addView(icon(R.drawable.ic_chevron,muted,14),dp(14),dp(14));panel.addView(head);
        gap(panel,14);TextView name=label(title,20,ink,true);name.setTypeface(Typeface.DEFAULT_BOLD);
        panel.addView(name);gap(panel,5);panel.addView(label(detail,14,muted,false));
        panel.setFocusable(true);panel.setContentDescription(title+"\n"+detail);
        if(Build.VERSION.SDK_INT>=28)panel.setScreenReaderFocusable(true);
        PartnerChrome.press(panel);
        panel.setOnClickListener(v->{haptic(v,false);open.run();});
    }
    private boolean canShareMusic(){return model!=null&&mirrorStamp!=null&&!model.archived()&&!isLocked();}
    private void sharedMusic(){
        detail(t("共享歌单"),(ui,route)->{
            if(!canShareMusic()){
                hint(ui,t("请先绑定另一半，等待手帐完成首次同步。"));return;
            }
            action(ui,t("添加歌曲"),()->editSharedSong(route),true);
            boolean any=false;
            for(JSONObject row:model.order("journals","when",false)){
                MusicLink.Song song=MusicLink.song(row);if(song==null)continue;
                any=true;
                entry(ui,song.title,song.artist+(song.version.isEmpty()?"":" · "+song.version),R.drawable.ic_journal,()->{
                    LinearLayout options=dialogBody();
                    Dialog[] optionsSheet={null};
                    hint(options,song.search());
                    action(options,t("复制搜索词"),()->{
                        android.content.ClipboardManager clipboard=getSystemService(android.content.ClipboardManager.class);
                        if(clipboard!=null){clipboard.setPrimaryClip(android.content.ClipData.newPlainText(t("歌单搜索词"),song.search()));
                            if(Build.VERSION.SDK_INT<33)toast(t("已复制"));}
                    },true);
                    action(options,t("删除"),()->new android.app.AlertDialog.Builder(this)
                        .setMessage(t("双方都会移除这首歌。"))
                        .setNegativeButton(t("取消"),null)
                        .setPositiveButton(t("删除"),(confirm,which)->{
                            if(!canShareMusic())return;
                            try{String id=str(row,"id");commit(next->{if(MusicLink.isEntry(next.get("journals",id)))next.remove("journals",id);});
                                afterDurable(()->{if(optionsSheet[0]!=null)optionsSheet[0].dismiss();clearRoutes();redraw();sharedMusic();});}
                            catch(Exception bad){error(message(bad));}
                        }).show(),false);
                    optionsSheet[0]=showSheet(song.title,options);
                });
            }
            if(!any)hint(ui,t("还没有歌曲"));
        });
    }
    private void editSharedSong(RouteHandle route){
        if(!canShareMusic())return;
        final DiaryStore target=disk;
        LinearLayout ui=dialogBody();
        EditText link=field(ui,t("粘贴歌曲链接"),"",true);
        link.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI|InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        EditText title=field(ui,t("歌名"),"",false), artist=field(ui,t("歌手"),"",false),
            version=field(ui,t("版本（选填）"),"",false);
        TextView notice=label("",13,muted,false);ui.addView(notice);
        hint(ui,t("复制歌名、歌手和版本，在你自己的音乐 App 里搜索。"));
        long[] request={0};
        boolean[] looking={false};
        java.util.concurrent.Future<?>[] job={null};
        MusicLink.Song[] prior={new MusicLink.Song("","","","")};
        SheetDialog sheet=new SheetDialog(t("添加歌曲"),ui,t("保存"),(dialog,button)->{
            if(!canShareMusic()||disk!=target||looking[0])return;
            MusicLink.Song song=new MusicLink.Song(text(title),text(artist),text(version),text(link));
            if(song.title.isEmpty()||song.artist.isEmpty()){notice.setText(t("请填写歌名和歌手。"));return;}
            MusicLink.Track source=MusicLink.track(song.source);
            try{
                commit(next->{
                    if(source!=null)for(JSONObject row:next.order("journals","when",false)){
                        MusicLink.Song existing=MusicLink.song(row);
                        if(existing!=null&&source.same(MusicLink.track(existing.source)))
                            throw new IllegalArgumentException("这首歌已经在歌单里。");
                    }
                    next.save("journals",DiaryModel.object("id",DiaryModel.id(),"title",MusicLink.TITLE,
                        "body",song.body(),"when",System.currentTimeMillis(),"photos",new JSONArray()));
                });
                afterDurable(()->{dialog.dismiss();route.dismiss();sharedMusic();});
            }catch(Exception bad){notice.setText(message(bad));}
        },false);
        link.addTextChangedListener(new android.text.TextWatcher(){
            @Override public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            @Override public void onTextChanged(CharSequence s,int start,int before,int count){}
            @Override public void afterTextChanged(android.text.Editable value){
                long current=++request[0];
                if(job[0]!=null)job[0].cancel(true);
                if(text(title).equals(prior[0].title))title.setText("");
                if(text(artist).equals(prior[0].artist))artist.setText("");
                if(text(version).equals(prior[0].version))version.setText("");
                prior[0]=new MusicLink.Song("","","","");
                MusicLink.Track parsed=MusicLink.track(value.toString());
                looking[0]=parsed!=null;
                notice.setText(value.length()==0?"":t(parsed==null?"识别不了这个链接，可手动填写。":"正在识别歌曲…"));
                if(parsed==null)return;
                link.postDelayed(()->{
                    if(!sheet.isShowing()||current!=request[0]||!canShareMusic()||disk!=target||musicNetwork.isShutdown())return;
                    job[0]=musicNetwork.submit(()->{
                        MusicLink.Song song=null;
                        try{song=MusicLink.resolve(parsed);}catch(Exception ignored){}
                        final MusicLink.Song found=song;
                        runOnUiThread(()->{
                            if(!sheet.isShowing()||current!=request[0]||!canShareMusic()||disk!=target)return;
                            looking[0]=false;
                            if(found==null){notice.setText(t("这个平台没有返回完整曲目信息，可手动填写。"));return;}
                            if(text(title).isEmpty())title.setText(found.title);
                            if(text(artist).isEmpty())artist.setText(found.artist);
                            if(text(version).isEmpty())version.setText(found.version);
                            prior[0]=found;
                            notice.setText(t(found.version.isEmpty()?"已识别歌名和歌手，未发现明确的版本标签。":"已识别，请核对后添加。"));
                        });
                    });
                },450);
            }
        });
        sheet.setOnDismissListener(dialog->{++request[0];if(job[0]!=null)job[0].cancel(true);});
        sheet.show();
    }

    private void openContact(boolean chat){
        if(!alive()||!started||model==null||model.archived()||isLocked()||contactInFlight)return;
        Intent route=new Intent(this,PartnerContactActivity.class).putExtra("chat",chat).putExtra("language",appLanguage);
        contactInFlight=true;contactFromChat=chat;
        try{launchPrivateChild(route,CONTACT_RESULT);}
        catch(RuntimeException failed){contactInFlight=false;contactFromChat=false;throw failed;}
    }
    private void segments(LinearLayout target,String[] titles,int selected,java.util.function.IntConsumer change){
        segments(target,titles,selected,change,false);
    }
    private void segments(LinearLayout target,String[] titles,int selected,java.util.function.IntConsumer change,boolean slide){
        FrameLayout track=new FrameLayout(this);track.setBackground(round(night?0xFF2C2C2E:0xFFE6E6ED,26));
        track.setPadding(dp(3),dp(3),dp(3),dp(3));target.addView(track,new LinearLayout.LayoutParams(-1,-2));
        int selectedText=night?ink:accent;
        int highlight=night?DiaryColor.mix(0xFF515157,accent,.12):Color.WHITE;
        View thumb=new View(this);thumb.setBackground(round(highlight,24));thumb.setElevation(dp(1));
        thumb.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        track.addView(thumb,new FrameLayout.LayoutParams(0,dp(42),Gravity.TOP|Gravity.LEFT));
        TextView[] labels=new TextView[titles.length];int[] active={selected};
        LinearLayout options=new LinearLayout(this){
            int lastWidth=-1;
            @Override protected void onMeasure(int width,int height){
                int space=MeasureSpec.getSize(width);
                if(space>0 && lastWidth!=space){
                    lastWidth=space;
                    PartnerChrome.fitTabs(this,labels,space,13f);
                }
                super.onMeasure(width,height);
            }
        };
        options.setGravity(Gravity.CENTER_VERTICAL);options.setBaselineAligned(false);
        options.setElevation(dp(2));track.addView(options,new FrameLayout.LayoutParams(-1,-2));
        for(int i=0;i<titles.length;i++){
            final int n=i;
            TextView label=label(t(titles[i]),13,i==selected?selectedText:muted,true);
            label.setGravity(Gravity.CENTER);label.setMinimumHeight(dp(48));label.setSelected(i==selected);
            label.setPadding(dp(2),dp(5),dp(2),dp(5));
            label.setFocusable(true);label.setClickable(true);label.setTooltipText(label.getText());
            label.setMaxLines(2);label.setEllipsize(TextUtils.TruncateAt.END);
            label.setAccessibilityDelegate(new View.AccessibilityDelegate(){
                @Override public void onInitializeAccessibilityNodeInfo(View host,android.view.accessibility.AccessibilityNodeInfo info){
                    super.onInitializeAccessibilityNodeInfo(host,info);info.setClassName("android.widget.Button");
                }
            });
            labels[i]=label;options.addView(label,new LinearLayout.LayoutParams(0,-2,1));
            label.setOnClickListener(v->{
                if(n==active[0])return;
                haptic(v,false);
                change.accept(n);
                if(!slide)return;
                active[0]=n;
                for(int j=0;j<labels.length;j++){
                    labels[j].setSelected(j==n);labels[j].setTextColor(j==n?selectedText:muted);
                }
                thumb.animate().cancel();
                // Segments can have unequal widths at larger type sizes. Refit the selection on
                // a tap too, since switching modes does not have to relayout the control.
                FrameLayout.LayoutParams frame=(FrameLayout.LayoutParams)thumb.getLayoutParams();
                if(labels[n].getWidth()>0&&frame.width!=labels[n].getWidth()){
                    frame.width=labels[n].getWidth();
                    thumb.setLayoutParams(frame);
                }
                if(android.animation.ValueAnimator.areAnimatorsEnabled())
                    thumb.animate().translationX(labels[n].getLeft()).setDuration(155)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
                else thumb.setTranslationX(labels[n].getLeft());
            });
        }
        options.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            TextView chosen=labels[active[0]];
            if(chosen.getWidth()<=0)return;
            FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)thumb.getLayoutParams();
            if(lp.width!=chosen.getWidth()||lp.height!=options.getHeight()){
                lp.width=chosen.getWidth();lp.height=options.getHeight();thumb.setLayoutParams(lp);
            }
            thumb.setTranslationX(chosen.getLeft());
        });
        gap(target,7);
    }
    private java.util.EnumSet<HomeSummary.Card> visibleSummary() {
        return HomeSummary.decode(getSharedPreferences(APPEARANCE_PREFS,MODE_PRIVATE).getString("home_summary_cards",null));
    }
    private void homeJournalStatus(){
        // Only show a sync action after the authenticated worker has opened the shared diary.
        // During setup, recovery or a cold offline start keep the original explanatory hint.
        if(!disk.isMirror()||mirrorStamp==null||receiveScope!=null){
            hint(content,t(journalState));return;
        }
        DiaryStore owner=disk;
        Configuration config=getResources().getConfiguration();
        boolean stack=config.fontScale>=1.3f||config.screenWidthDp<350;
        LinearLayout tile=stack?column():row();
        tile.setBackground(round(paper,18));tile.setPadding(dp(14),dp(11),dp(12),dp(11));
        content.addView(tile,-1,-2);
        LinearLayout words=column();
        tile.addView(words,stack?new LinearLayout.LayoutParams(-1,-2):new LinearLayout.LayoutParams(0,-2,1));
        words.addView(iconText(R.drawable.ic_people,t("手帐同步"),16,ink));
        TextView status=label(t(journalState),13,muted,false);
        status.setPadding(0,dp(4),0,0);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        words.addView(status);
        Button sync=new Button(this);
        sync.setText(t("立即同步"));sync.setAllCaps(false);sync.setTextColor(accent);sync.setTextSize(15);
        sync.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        sync.setMinHeight(dp(48));sync.setMinimumHeight(dp(48));sync.setStateListAnimator(null);
        sync.setPadding(dp(14),dp(8),dp(14),dp(8));touch(sync,soft,16);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(stack?-1:-2,-2);
        if(stack)lp.topMargin=dp(10);else lp.setMarginStart(dp(10));
        tile.addView(sync,lp);
        sync.setOnClickListener(v->{
            if(!alive()||!started||!journalVisible.get()||isLocked()||tab!=0||tile.getParent()!=content||
               disk!=owner||receiveScope!=null||pages.top()!=null||!sheets.isEmpty()||hasPrivateDialogs())return;
            if(busy||waitingForWrite||receivingMirror||(journalRunning&&!journalSchedule.active())){
                toast(t("正在处理…"));return;
            }
            long now=SystemClock.elapsedRealtime();
            if(!journalSchedule.requestNow(now,journalRunning)){
                if(journalSchedule.throttled(now))toast(t("操作太频繁，请稍等片刻。"));
                return;
            }
            // Use the normal foreground path, including its session, consent and outbox checks.
            if(!journalRunning){journalHandler.removeCallbacks(journalTick);pumpJournal();}
            if(!journalRunning)return;
            haptic(sync,false);sync.setEnabled(false);sync.setAlpha(0.55f);
            status.setText(t("正在同步…"));
            journalTapFeedback=()->{
                if(tile.getParent()!=content)return;
                sync.setEnabled(true);sync.setAlpha(1f);
                status.setText(t(journalState));
            };
        });
    }
    private void home() {
        long now=System.currentTimeMillis();
        backupPrompt(content,now);
        java.util.EnumSet<HomeSummary.Card> visible=visibleSummary();
        gap(content,8);
        android.content.res.Configuration layout=getResources().getConfiguration();
        boolean stack=layout.fontScale>=1.3f||layout.screenWidthDp<350 ||
            Math.max(t("记录约会").length(),t("安排约会").length())*9*layout.fontScale+55>(layout.screenWidthDp-48)/2;
        if(visible.isEmpty())emptyState(content,R.drawable.ic_chart,t("还没有显示的摘要"),t("选择想在首页看到的卡片。"),t("编辑摘要"),this::editHomeSummary);
        if(visible.contains(HomeSummary.Card.TOGETHER)) {
            JSONObject p=model.profile();HomeSummary.Together together=new HomeSummary.Together(model,now,zone);
            LinearLayout hero=card(content,paper);
            hero.setPadding(dp(19),dp(17),dp(19),dp(16));
            GradientDrawable tint=new GradientDrawable(GradientDrawable.Orientation.BL_TR,
                new int[]{DiaryColor.mix(paper,accent,.035),DiaryColor.mix(paper,accent,.15)});
            tint.setCornerRadius(dp(25));
            hero.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(
                (accent&0xffffff)|0x24000000),tint,round(Color.WHITE,25)));
            LinearLayout line=row(),info=column();hero.addView(line,-1,-2);
            line.addView(info,new LinearLayout.LayoutParams(0,-2,1));
            info.addView(iconText(R.drawable.ic_heart,t("在一起"),14,accent));
            gap(info,6);
            TextView total=label(together.days<0?t("从哪天开始？"):tf("%1$d 天",together.days),together.days<0?22:39,ink,true);
            total.setTypeface(Typeface.DEFAULT_BOLD);total.setFontFeatureSettings("'tnum'");info.addView(total);
            if(!stack){
                LinearLayout.LayoutParams badgeSize=new LinearLayout.LayoutParams(dp(86),dp(86));
                badgeSize.gravity=Gravity.CENTER_VERTICAL;badgeSize.setMarginStart(dp(10));
                line.addView(new PartnerChrome.Together(this,night?accent:diaryColor.primary),badgeSize);
            }
            if(together.start!=null&&together.days>=0){
                java.time.Period elapsed=together.elapsed;
                String start=together.start.format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM)
                    .withLocale(LocalCopy.locale(appLanguage)));
                String since=tf("始于 %1$s",start);
                if(elapsed.getYears()>0||elapsed.getMonths()>0){
                    ArrayList<String> parts=new ArrayList<>();
                    if(elapsed.getYears()>0)parts.add(tf("%1$d 年",elapsed.getYears()));
                    if(elapsed.getMonths()>0)parts.add(tf("%1$d 个月",elapsed.getMonths()));
                    if(elapsed.getDays()>0)parts.add(tf("%1$d 天",elapsed.getDays()));
                    since=String.join(" ",parts)+" · "+since;
                }
                hint(hero,since);
            }else{
                gap(info,5);info.addView(iconText(R.drawable.ic_calendar,t("设置开始日期"),14,accent));
            }
            if(!str(p,"first").isEmpty()||!str(p,"second").isEmpty()||!str(p,"firstPhoto").isEmpty()||!str(p,"secondPhoto").isEmpty()){
                gap(hero,10);hero.addView(hairline(0));gap(hero,10);
                LinearLayout couple=stack?column():row();hero.addView(couple);
                profileChip(couple,str(p,"first"),"firstPhoto",t("我"));
                profileChip(couple,str(p,"second"),"secondPhoto",t("另一半"));
            }
            hero.setFocusable(true);PartnerChrome.press(hero);hero.setOnClickListener(v->profile());
        }
        LinearLayout actions=stack?column():row();content.addView(actions,-1,-2);
        homeAction(actions,t("记录约会"),R.drawable.ic_plus,()->dateEditor(null),true,stack);
        homeAction(actions,t("安排约会"),R.drawable.ic_calendar,()->planEditor(null),false,stack);
        gap(content,15);
        entry(content, t("AI 灵感"), t("安排约会、寻找美食，或写一句纪念日祝福"), R.drawable.ic_sparkle, this::ideaHub);
        gap(content,8);
        ArrayList<HomeSummary.Card> counts=new ArrayList<>(visible);
        counts.remove(HomeSummary.Card.TOGETHER);counts.remove(HomeSummary.Card.DATE_SPEND);counts.remove(HomeSummary.Card.GIFT_SPEND);
        HomeSummary.Counts values=new HomeSummary.Counts(model,now,zone);
        if(!counts.isEmpty()) {
            boolean single=getResources().getConfiguration().fontScale>=1.35f||getResources().getConfiguration().screenWidthDp<360;
            for(int i=0;i<counts.size();i+=single?1:2) {
                HomeSummary.Card first=counts.get(i);
                if(single||i+1==counts.size())summaryMetric(card(content,paper),first,values.value(first));
                else{
                    HomeSummary.Card second=counts.get(i+1);
                    metricPair(first,values.value(first),second,values.value(second));
                }
            }
        }
        if(visible.contains(HomeSummary.Card.DATE_SPEND))summarySpend(t(HomeSummary.Card.DATE_SPEND.title),"约会");
        if(visible.contains(HomeSummary.Card.GIFT_SPEND))summarySpend(t(HomeSummary.Card.GIFT_SPEND.title),"送礼");
        section(content,PartnerDock.contactText(appLanguage,0));
        entry(content,PartnerDock.contactText(appLanguage,1),PartnerDock.contactText(appLanguage,2),
              R.drawable.tab_live_location,()->openContact(false));
    }
    private final ExecutorService ideaNetwork = Executors.newSingleThreadExecutor();

    private void openGemini() {
        if(privateReady() && !onboardingRequired && !model.archived())
            launchPrivateChild(new Intent(this,GeminiActivity.class).putExtra("language",appLanguage),GEMINI_RESULT);
    }
    private void ideaHub() {
        detail(t("AI 灵感"), (area, route) -> {
            if(AccountActivity.chatBuild(this)!=null) {
                entry(area,t("本机回复"),t("聊聊约会、相处和想说的话"),R.drawable.ic_sparkle,()->
                    detail(t("本机回复"),(body,page)->{
                        aiChat=new AIChatPage(body,page);
                        aiChat.changeMode(AIChat.Channel.LOCAL);
                    }));
            }
            boolean local = PartnerAI.ORIGIN.isEmpty();
            hint(area, t(local ? "本机模拟 · 离线可用" : "在线建议"));
            entry(area, t("约会助手"), t("活动偏好"), R.drawable.ic_calendar, () -> openIdeas(PartnerAI.DATE));
            entry(area, t("吃饭与打卡"), t("打卡类别"), R.drawable.ic_search, () -> openIdeas(PartnerAI.PLACE));
            entry(area, t("纪念日文案"), t("文案风格"), R.drawable.ic_heart, () -> openIdeas(PartnerAI.NOTE));
            hint(area, t(local ? "本机生成，不上传手帐或聊天。" : "在线生成只发送所选选项与登录凭证。具体日期和钟点保留在本机。"));
            gap(area, 10);
            entry(area, t("回忆助手"), t("只在本机统计约会日期。不会读取日记正文。"), R.drawable.ic_chart, this::memoryRecap);
        });
    }

    private AIChatPage aiChat;

// Hosted on the same private navigation stack as AI ideas. No message
    // persistence, partner chat transport, automatic uploads or record mutations.
    private final class AIChatPage {
        final AIChat.Pilot build=AccountActivity.chatBuild(MainActivity.this);
        final RouteHandle page;
        final DiaryStore book=disk;
        final LinearLayout body, chips=row(), bottom=column(), messages=column();
        final ScrollView scroll;
        final EditText draft=new EditText(MainActivity.this);
        final TextView send, notice, toneButton, routeHint, add;
        final ArrayList<String> publicQuestions=new ArrayList<>();
        String otherDraft="";
        final String language=appLanguage;
        final ArrayList<AIChat.Pair> history=new ArrayList<>();
        AIChat.Channel channel=AIChat.Channel.LOCAL;
        AIChat.Selection choice;
        AIChat.Pilot pilot;
        int toneIndex;
        java.util.concurrent.Future<?> pending;
        String waiting, issue;
        AlertDialog popup;
        int ticket;
        boolean showTopics=true;

        AIChatPage(LinearLayout body,RouteHandle page) {
            this.page=page;
            this.body=body;
            scroll=(ScrollView)body.getParent();
            page.setOnDismissListener(d->{
                if(popup!=null)popup.dismiss();
                cancel(false);
                draft.setText("");
                history.clear();publicQuestions.clear();otherDraft="";messages.removeAllViews();
                if(aiChat==this)aiChat=null;
            });
            FrameLayout bar=(FrameLayout)page.screen.getChildAt(0);
            TextView options=control("•••",this::options);
            options.setContentDescription(t("选项"));
            bar.addView(options,new FrameLayout.LayoutParams(dp(58),dp(46),Gravity.END|Gravity.CENTER_VERTICAL));
            LinearLayout header=row();
            header.setBackgroundColor(paper);
            header.setPadding(dp(16),dp(6),dp(6),dp(6));
            notice=label("",13,muted,false);
            header.addView(notice,new LinearLayout.LayoutParams(0,-2,1));
            toneButton=control("",this::chooseTone);
            toneButton.setTextSize(14);
            header.addView(toneButton,-2,-2);
            page.screen.addView(header,page.screen.indexOfChild(scroll),new LinearLayout.LayoutParams(-1,-2));
            android.widget.HorizontalScrollView carousel=new android.widget.HorizontalScrollView(MainActivity.this);
            carousel.setHorizontalScrollBarEnabled(false);
            carousel.addView(chips);
            chips.setPadding(dp(14),dp(5),dp(14),dp(5));
            page.screen.addView(carousel,-1,-2);
            routeHint=label("",13,muted,false);
            routeHint.setPadding(dp(18),dp(6),dp(18),0);
            page.screen.addView(routeHint,-1,-2);
            LinearLayout editor=row();
            editor.setBackgroundColor(paper);
            editor.setPadding(dp(10),dp(8),dp(10),dp(8));
            add=control("+",this::sources);
            add.setContentDescription(t("添加手帐文字"));add.setTextSize(23);
            editor.addView(add,dp(44),dp(44));
            draft.setHint(t("输入消息"));draft.setHintTextColor(muted);
            draft.setTextColor(ink);draft.setTextSize(16);
            draft.setSaveEnabled(false);
            draft.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
            draft.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_CAP_SENTENCES|
                InputType.TYPE_TEXT_FLAG_MULTI_LINE|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            draft.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
            draft.setMaxLines(5);draft.setMinHeight(dp(44));
            draft.setPadding(dp(14),dp(9),dp(14),dp(9));draft.setBackground(round(bg,22));
            editor.addView(draft,new LinearLayout.LayoutParams(0,-2,1));
            send=control("↑",()->submit(input()));
            send.setContentDescription(t("发送消息"));
            send.setTextSize(22);send.setTextColor(Color.WHITE);touch(send,0xff5f50d5,23);
            LinearLayout.LayoutParams arrow=new LinearLayout.LayoutParams(dp(44),dp(44));
            arrow.leftMargin=dp(8);editor.addView(send,arrow);
            page.screen.addView(editor,-1,-2);
            draft.addTextChangedListener(new android.text.TextWatcher() {
                public void beforeTextChanged(CharSequence s,int start,int count,int after){}
                public void onTextChanged(CharSequence s,int start,int before,int count){updateInput();}
                public void afterTextChanged(android.text.Editable s){}
            });
            body.addView(messages,-1,-2);body.addView(bottom,-1,-2);
            selectPrivateChat();
            refresh();
        }
        boolean ready() {
            return aiChat==this && pages.top()==page && privateReady() && disk==book &&
                language.equals(appLanguage) && !model.archived();
        }
        void leave() {
            if(popup!=null)popup.dismiss();
            cancel(true);
            refresh();
        }
        String input(){return draft.getText().toString().trim();}
        void updateInput() {
            String text=input();
            String problem=asking() && !text.isEmpty()?blocked(text):null;
            boolean active=pending==null && !text.isEmpty() && problem==null;
            send.setEnabled(active);send.setAlpha(active?1f:0.38f);
            chips.setVisibility(pending==null && text.isEmpty()?View.VISIBLE:View.GONE);
            if(asking()){
                routeHint.setText(problem==null?"":t(problem));
                routeHint.setVisibility(problem==null?View.GONE:View.VISIBLE);
                return;
            }
            boolean hint=active && channel==AIChat.Channel.GUIDED && text.length()<=1200;
            routeHint.setVisibility(hint?View.VISIBLE:View.GONE);
            if(hint) {
                AIChat.Selection match=AIChat.select(language,text,choice);
                routeHint.setText(match==null?t("本机回复"):"Gemini · "+t(match.topic.question));
            }
        }
        TextView control(String text,Runnable task) {
            TextView v=label(text,15,night?0xffbbaeff:0xff5846bc,true);
            v.setGravity(Gravity.CENTER);v.setMinHeight(dp(44));
            v.setPadding(dp(10),0,dp(10),0);touch(v,paper,22);
            v.setOnClickListener(x->{if(ready())task.run();});
            return v;
        }
        void show(AlertDialog.Builder builder) {
            popup=builder.create();
            if(popup.getWindow()!=null)popup.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            popup.show();
        }
        void options() {
            List<AIChat.Channel> modes=new ArrayList<>();
            List<String> rows=new ArrayList<>();
            for(AIChat.Channel mode:AIChat.Channel.values()) if(mode.available()){
                modes.add(mode); rows.add((mode==channel && pilot==null?"✓  ":"")+t(mode.title));
            }
            boolean privateBuild=build!=null || invite()!=null;
            if(privateBuild)rows.add((asking()?"✓  ":"")+t(build!=null?"DeepSeek 在线聊天":"Gemini 私人内测"));
            if(build==null)rows.add((pilot!=null && !pilot.automatic?"✓  ":"")+t("按设备授权（美国或日本）"));
            boolean offlinePreview=build==null && channel!=AIChat.Channel.ORIGINAL;
            if(offlinePreview)rows.add(t("离线预览原文"));
            rows.add(t("清空对话"));
            show(new PrivateBuilder().setTitle(t("回答方式")).setItems(rows.toArray(new String[0]),(d,i)->{
                if(!ready())return;
                if(privateBuild && i==modes.size()) {
                    if(pending==null) {
                        selectPrivateChat();
                        if(pilot==null)issue="请登录后重试，或使用本机模拟。";
                        refresh();
                    }
                    return;
                }
                int manual=modes.size()+(privateBuild?1:0);
                if(build==null && i==manual) { setupPilot();return; }
                if(offlinePreview && i==manual+1) {
                    if(input().isEmpty()){toast(t("请先在输入框中写一条消息。"));return;}
                    show(new PrivateBuilder().setTitle(t("离线预览原文"))
                        .setMessage(t("仅供预览，未发送。这是当前输入框中的文字，先前的本机对话不会加入。")+"\n\n"+input())
                        .setPositiveButton(t("完成"),null));
                } else if(i==rows.size()-1) {
                    show(new PrivateBuilder().setTitle(t("清空这次 AI 对话？")).setMessage(t("只清空本页的问答和草稿。"))
                        .setNegativeButton(t("取消"),null).setPositiveButton(t("清空对话"),(dialog,n)->{
                            if(!ready())return;
                            cancel(false);messages.removeAllViews();history.clear();draft.setText("");
                            publicQuestions.clear();otherDraft="";
                            choice=null;issue=null;showTopics=true; refresh();
                        }));
                } else changeMode(modes.get(i));
            }));
        }
        String invite() {
            try(java.io.InputStream stream=getAssets().open("PartnerQAInvite.txt")) {
                byte[] value=new byte[64];
                new java.io.DataInputStream(stream).readFully(value);
                if(stream.read()!=-1)return null;
                String code=new String(value,java.nio.charset.StandardCharsets.US_ASCII);
                return code.matches("[0-9a-f]{64}")?code:null;
            } catch(java.io.IOException missing) {return null;}
        }
        boolean asking(){return pilot!=null && pilot.automatic;}
        String blocked(String text) {
            if(pilot!=null && pilot.direct) {
                if(text.length()>1200)return "这段文字较长，请复制需要的部分，最多 1200 个字符。";
                return AIChat.Question.allowed(text,true)?null:"请去掉私人信息、凭据或链接后再发送。";
            }
            if(text.length()>600)return "请将普通问题缩短到 600 个字符以内。";
            return AIChat.Question.allowed(text)?null:"请改成不含隐私、链接或换行的普通问题。未发送。";
        }
        // Keep the local composer (including any imported record) separate from public QA.
        void switchAccess(AIChat.Pilot access) {
            if(asking()!=(access!=null && access.automatic)) {
                String previous=draft.getText().toString();
                draft.setText(otherDraft);
                draft.setSelection(otherDraft.length());
                otherDraft=previous;
            }
            pilot=access;
            publicQuestions.clear();
            add.setVisibility(asking()?View.GONE:View.VISIBLE);
        }
        void selectPrivateChat() {
            AIChat.Pilot access=build;
            if(build==null)try {
                String session=new SharedSecureStore(getApplicationContext()).get("last_session");
                if(session!=null) {
                    String ticket=invite();
                    if(ticket!=null) {
                        SharedSecureStore vault=new SharedSecureStore(getApplicationContext());
                        String slot="partner-ai-install-v1";
                        String credential=vault.get(slot);
                        if(credential==null) {
                            credential=SharedCipher.newKey();
                            vault.put(slot,credential);
                            if(!credential.equals(vault.get(slot)))throw new java.io.IOException();
                        }
                        access=AIChat.Pilot.installed(new JSONObject(session).optString("token"),credential,ticket);
                    }
                }
            } catch(Exception ignored) { /* Missing or locked login keeps the chat local. */ }
            switchAccess(access);
            channel=pilot==null?AIChat.Channel.LOCAL:AIChat.Channel.GUIDED;
            choice=null;history.clear();issue=null;showTopics=true;
        }
        void setupPilot() {
            if(pending!=null || !ready())return;
            try {
                String session=new SharedSecureStore(getApplicationContext()).get("last_session");
                if(session==null)throw new PartnerAI.Problem(401);
                AIChat.Pilot access=new AIChat.Pilot(AIChat.Pilot.QA_SUBDOMAIN,new JSONObject(session).optString("token"));
                show(new PrivateBuilder().setTitle(t("实际测试地区"))
                    .setItems(new String[]{t("美国（US）"), t("日本（JP）")},(dialog,n)->{
                        if(!ready() || pending!=null)return;
                        showPilotLine(access,n==0 ? AIChat.Pilot.Country.US : AIChat.Pilot.Country.JP);
                    }).setNegativeButton(t("取消"),null));
            } catch(Exception error){toast(t("请登录后重试，或使用本机模拟。"));}
        }
        void showPilotLine(AIChat.Pilot access,AIChat.Pilot.Country country) {
            LinearLayout info=column();info.setPadding(dp(22),dp(12),dp(22),0);
            hint(info,t("仅限身在美国或日本、年满 18 岁的开发人员。请按实际所在地获取授权行，请勿输入 API 密钥。"));
            hint(info,t("服务器会核对网络所在地区。更换地区后需要重新授权。"));
            hint(info,access.origin);
            info.addView(label("PILOT_REVIEW",13,muted,true));
            TextView id=label(access.approvalLine(country,java.time.LocalDate.now(java.time.ZoneOffset.UTC)),15,ink,true);
            id.setTextIsSelectable(true);id.setSaveEnabled(false);info.addView(id);
            hint(info,t("管理员核实后可复制整行到 Cloudflare，授权自当天起有效七个 UTC 日。切换模式不会发送数据。"));
            ScrollView sheet=new ScrollView(MainActivity.this);sheet.addView(info);
            show(new PrivateBuilder().setTitle(t("Gemini 免费内测")).setView(sheet)
                .setNegativeButton(t("取消"),null).setPositiveButton(t("使用话题模式"),(a,b)->{
                    if(!ready() || pending!=null)return;
                    switchAccess(access);channel=AIChat.Channel.GUIDED;
                    choice=null;history.clear();issue=null;showTopics=true;refresh();
                }));
        }
        void chooseTone() {
            if(pilot==null || pending!=null)return;
            String[] labels=new String[AIChat.TONE_LABELS.length];
            for(int i=0;i<labels.length;i++)labels[i]=t(AIChat.TONE_LABELS[i]);
            show(new PrivateBuilder().setTitle(t("回复语气")).setSingleChoiceItems(labels,toneIndex,(d,i)->{
                if(ready() && pilot!=null && pending==null && i>=0 && i<labels.length) {
                    toneIndex=i;
                    updateTone();
                }
                d.dismiss();
            }).setNegativeButton(t("取消"),null));
        }
        void updateTone() {
            toneButton.setVisibility(pilot==null?View.GONE:View.VISIBLE);
            toneButton.setEnabled(pending==null);
            String label=t(AIChat.TONE_LABELS[toneIndex]);
            toneButton.setText(label+" ▾");
            toneButton.setContentDescription(t("回复语气")+" · "+label);
        }
        void changeMode(AIChat.Channel mode) {
            if((mode==channel && pilot==null) || !mode.available() || pending!=null)return;
            switchAccess(null);
            channel=mode;choice=null;history.clear();issue=null;showTopics=true;refresh();
        }
        void sources() {
            if(pending!=null || asking())return;
            List<String> labels=new ArrayList<>(),values=new ArrayList<>();
            for(String group:new String[]{"dates","plans","journals"}) {
                for(JSONObject row:model.order(group,"when",false)) {
                    if ("journals".equals(group) && (time(row,"unlock")!=0 || MusicLink.isEntry(row) ||
                            "[partner:shared-album-photo:v1]".equals(str(row,"body")))) continue;
                    String value=str(row,"title")+"\n"+("dates".equals(group)?str(row,"story")+"\n"+str(row,"highlight"):
                        str(row,"plans".equals(group)?"details":"body"));
                    value=value.trim();
                    if(value.isEmpty())continue;
                    labels.add(date(time(row,"when"))+" · "+value.replace('\n',' ').substring(0,Math.min(value.length(),54)));
                    values.add(value);
                }
            }
            if(values.isEmpty()){toast(t("还没有可选的约会、计划或日记。"));return;}
            show(new PrivateBuilder().setTitle(t("只将选中的文字放入输入框，编辑后再发送。"))
                .setNegativeButton(t("取消"),null).setItems(labels.toArray(new String[0]),(d,index)->{
                    if(!ready() || asking())return;
                    String value=(input().isEmpty()?"":input()+"\n")+values.get(index);
                    if(value.length()>1200){toast(t("这段文字较长，请复制需要的部分，最多 1200 个字符。"));return;}
                    draft.setText(value);draft.setSelection(value.length());draft.requestFocus();
                }));
        }
        void welcome() {
            gap(bottom,22);
            ImageView star=icon(R.drawable.ic_sparkle,Color.WHITE,38);
            star.setPadding(dp(17),dp(17),dp(17),dp(17));
            GradientDrawable orb=new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xff5251d8,0xff9558e4,0xffdc6296});
            orb.setShape(GradientDrawable.OVAL);star.setBackground(orb);
            LinearLayout.LayoutParams size=new LinearLayout.LayoutParams(dp(72),dp(72));
            size.gravity=Gravity.CENTER_HORIZONTAL;bottom.addView(star,size);
            gap(bottom,16);
            TextView title=label(t("今天想聊点什么？"),22,ink,true);
            title.setGravity(Gravity.CENTER);bottom.addView(title,-1,-2);
            TextView sub=label(t("试试下面的话题，也可以自己输入。"),14,muted,false);
            sub.setGravity(Gravity.CENTER);bottom.addView(sub,-1,-2);
            gap(bottom,20);
            for(int n=0;n<3;n++){
                String question=asking()?t(AIChat.Question.STARTERS[n]):AIChat.starter(language,AIChat.STARTERS[n]);
                TextView cell=control(question+"   ↗",()->{if(input().isEmpty())submit(question);});
                cell.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
                cell.setPadding(dp(18),dp(14),dp(16),dp(14));cell.setTextColor(ink);cell.setTextSize(16);
                bottom.addView(cell,-1,-2);gap(bottom,10);
            }
            if(pilot!=null) {
                if(pilot.direct)hint(bottom,t("经 Cloudflare 发给 DeepSeek。请勿发送私人内容。"));
                else if(pilot.automatic)hint(bottom,t("首次联网发送时自动绑定本机。仅限获准的美国成年开发人员。"));
                if(!pilot.direct)hint(bottom,t(asking()?"Google 可能保存或人工审核问答。手帐和私聊请留在本机，不要粘贴到这里。":
                    "Google 可能保存或人工审核通用提示和回复。未识别的话题由本机回复。"));
            } else if(!AIChat.Channel.ORIGINAL.available())hint(bottom,t("本机回复不会上传你输入的文字。"));
        }
        void chip(String text,Runnable task) {
            chips.addView(control(text,task));chips.addView(new View(MainActivity.this),dp(7),1);
        }
        void refresh() {
            updateTone();
            notice.setText((pilot==null?t(channel.title):pilot.direct?t("DeepSeek 在线聊天"):pilot.automatic?t("Gemini 私人内测"):t("Gemini 免费内测"))+"\n"+t(channel==AIChat.Channel.LOCAL?"本机模式只识别常见话题，退出页面后对话清空。":
                asking()?"发送本次提问和最近两条问题。请勿输入私人信息。":
                channel==AIChat.Channel.GUIDED?"只发送通用选项，原文留在本机。":
                "只有确认过的原文会发给 Gemini。退出本页会清空对话。"));
            bottom.removeAllViews();chips.removeAllViews();
            boolean empty=messages.getChildCount()==0;
            if(empty && pending==null)welcome();
            if(showTopics || empty || (asking() && publicQuestions.isEmpty())) {
                for(int n=empty?3:0;n<AIChat.STARTERS.length;n++) {
                    String q=AIChat.starter(language,AIChat.STARTERS[n]);
                    chip(q,()->submit(q));
                }
            } else {
                for(String key:AIChat.FOLLOWUPS)chip(t(key),()->submit(t(key)));
                chip(t("切换话题"),()->{publicQuestions.clear();showTopics=true;refresh();});
            }
            if(pending!=null) {
                LinearLayout activity=row();
                activity.addView(new android.widget.ProgressBar(MainActivity.this),dp(32),dp(32));
                activity.addView(label(t("正在回复…"),15,muted,false),new LinearLayout.LayoutParams(0,-2,1));
                activity.addView(control(t("停止回复"),()->{cancel(true);refresh();}));
                bottom.addView(activity);
            }
            if(issue!=null) {
                hint(bottom,t(issue));
                if(!input().isEmpty())action(bottom,t("重试"),()->submit(input()),false);
                if(channel!=AIChat.Channel.LOCAL)action(bottom,t("本机回复"),()->changeMode(AIChat.Channel.LOCAL),false);
            }
            draft.setEnabled(pending==null);updateInput();
            if(!empty || issue!=null)scroll.post(()->scroll.smoothScrollTo(0,body.getHeight()));
        }
        void bubble(String text,String source) {
            if(messages.getChildCount()>=60)messages.removeViews(0,2);
            boolean mine=source==null;
            LinearLayout line=column();
            line.setGravity(mine?Gravity.END:Gravity.START);
            line.setPadding(mine?dp(36):0,dp(6),mine?0:dp(24),dp(6));
            if(!mine)line.addView(label(source,12,muted,true));
            TextView value=label(text,16,mine?Color.WHITE:ink,false);
            value.setTextIsSelectable(true);value.setSaveEnabled(false);
            value.setPadding(dp(15),dp(11),dp(15),dp(11));value.setBackground(round(mine?0xff5f50d5:paper,21));
            line.addView(value,-2,-2);
            messages.addView(line,-1,-2);
        }
        void submit(String question) {
            if(!ready() || pending!=null || question.isEmpty())return;
            if(question.length()>1200){toast(t("这段文字较长，请复制需要的部分，最多 1200 个字符。"));return;}
            issue=null;
            if(channel==AIChat.Channel.ORIGINAL) {
                AIChat.Original text=new AIChat.Original(question,history);
                if(!text.valid()){toast(AIChat.error(400));return;}
                draft.setText(question);draft.setSelection(question.length());
                show(new PrivateBuilder().setTitle(t("发送前预览"))
                    .setMessage(t("以下原文和最多三轮问答将经伴侣的服务器发给 Gemini。请只发送你有权分享的内容。")+
                        "\n\n"+text.preview(language)).setNegativeButton(t("取消"),null)
                    .setPositiveButton(t("发给 Gemini"),(d,n)->{
                        if(ready() && channel==AIChat.Channel.ORIGINAL && question.equals(input()))
                            remote(question,new AIChat.Request(language,null,text));
                    }));
                return;
            }
            if(asking()) {
                issue=blocked(question);
                if(issue!=null){refresh();return;}
                remote(question,AIChat.Request.ask(language,question,publicQuestions,pilot,AIChat.TONES[toneIndex]));
                return;
            }
            AIChat.Selection next=AIChat.select(language,question,choice);
            if(channel==AIChat.Channel.GUIDED && next!=null){
                remote(question,pilot==null ? new AIChat.Request(language,next,null)
                    : new AIChat.Request(language,next,null,pilot,AIChat.TONES[toneIndex]));
                return;
            }
            draft.setText("");bubble(question,null);
            if(next!=null)choice=next;
            showTopics=next==null;
            bubble(next==null?AIChat.fallback(language,question):next.reply(language),t("本机回复"));
            refresh();
        }
        void cancel(boolean restore) {
            ticket++;
            if(pending!=null) {
                pending.cancel(true);pending=null;
                if(restore) {
                    messages.removeViewAt(messages.getChildCount()-1);
                    draft.setText(waiting);draft.setSelection(waiting.length());
                }
            }
            waiting=null;
        }
        void remote(String question,AIChat.Request request) {
            if(!ready() || pending!=null || request.channel()!=channel || request.pilot!=pilot || (pilot==null && !channel.available()))return;
            int current=++ticket;
            waiting=question;draft.setText("");bubble(question,null);
            pending=ideaNetwork.submit(()->{
                int problem=0;
                AIChat.Answer answer=null;
                try {
                    if(request.direct()) {
                        answer=PartnerAI.chat(request,null);
                    } else {
                        SharedSecureStore vault=new SharedSecureStore(getApplicationContext());
                        String session=vault.get("last_session");
                        if(session==null)throw new PartnerAI.Problem(401);
                        AIChat.Answer result=PartnerAI.chat(request,new JSONObject(session).optString("token"));
                        if(!session.equals(vault.get("last_session")))throw new PartnerAI.Problem(401);
                        answer=result;
                    }
                } catch(PartnerAI.Problem error){problem=error.status;}
                catch(Exception unavailable){problem=503;}
                final int code=problem;
                final AIChat.Answer reply=answer;
                runOnUiThread(()->{
                    if(ticket!=current || !ready())return;
                    if(reply==null){
                        cancel(true);
                        issue=request.direct() ? AIChat.error(code==401?403:code) : code==403 && pilot!=null && pilot.automatic ?
                            "请检查所在地区和设备授权。邀请可能已过期或被另一台设备使用，可切换到本机回复。" : AIChat.error(code);
                    }
                    else {
                        pending=null;waiting=null;choice=request.choice;showTopics=false;
                        if(request.question!=null) {
                            publicQuestions.add(request.question.text);
                            if(publicQuestions.size()>2)publicQuestions.remove(0);
                        } else if(request.original!=null){
                            history.add(new AIChat.Pair(question,reply.text));
                            if(history.size()>3)history.remove(0);
                        }
                        bubble(reply.text,reply.live?(request.direct()?"DeepSeek":"Gemini"):t("本机模拟回复"));
                    }
                    refresh();
                });
            });
            refresh();
        }
    }


    private void memoryRecap() {
        detail(t("回忆助手"), (area, route) -> {
            List<Long> times = new ArrayList<>();
            for (JSONObject date : model.list("dates")) times.add(time(date, "when"));
            PartnerAI.Recap recap = new PartnerAI.Recap(times, zone);
            if (recap.count == 0) {
                hint(area, t("记录第一次约会后，这里会显示每月的回忆。"));
                return;
            }
            String summary = recap.summary((months, repeated) -> t("有约会记录的月份共 {0} 个，其中有 {1} 个月记录了至少两次。")
                .replace("{0}", String.valueOf(months)).replace("{1}", String.valueOf(repeated)));
            card(area, paper).addView(label(summary, 17, ink, true));
            entry(area, t("约会总次数"), String.valueOf(recap.count), R.drawable.ic_heart, null);
            entry(area, t("有约会的天数"), String.valueOf(recap.days), R.drawable.ic_calendar, null);
            hint(area, t("只在本机统计约会日期。不会读取日记正文。"));
            section(area, t("最近有约会的月份"));
            int shown = 0;
            DateTimeFormatter fmt = DateTimeFormatter.ofPattern(
                android.text.format.DateFormat.getBestDateTimePattern(uiLocale(), "yMMMM"), uiLocale());
            for (java.time.YearMonth month : recap.months.descendingKeySet()) {
                if (++shown > 12) break;
                entry(area, month.format(fmt), String.valueOf(recap.months.get(month)), R.drawable.ic_calendar, null);
            }
        });
    }

    private void openIdeas(int kind) {
        detail(t(PartnerAI.TITLES[kind]), (area, route) -> new IdeaPage(area, route, kind));
    }

    private final class IdeaPage {
        final int kind;
        final RouteHandle route;
        final DiaryStore book = disk;
        final LinearLayout output = column();
        final Spinner topic, language, city, budget, duration;
        final When when;
        int round, generation;
        boolean localSelected;
        java.util.concurrent.Future<?> job;

        IdeaPage(LinearLayout area, RouteHandle route, int kind) {
            this.kind = kind;
            this.route = route;
            LinearLayout form = card(area, paper);
            topic = picker(form, t(PartnerAI.PREFERENCES[kind]), PartnerAI.TOPIC_LABELS[kind], 0);
            if (kind == PartnerAI.NOTE) {
                language = picker(form, t("文案语言"), LocalCopy.LABELS, Arrays.asList(LocalCopy.IDS).indexOf(appLanguage));
                city = budget = duration = null;
                when = null;
            } else {
                language = null;
                city = picker(form, t("约会城市"), PartnerAI.CITY_LABELS, 0);
                budget = picker(form, t("两人预算"), PartnerAI.BUDGET_LABELS, 1);
                long tomorrow = java.time.ZonedDateTime.now(zone).plusDays(1).withSecond(0).withNano(0).toInstant().toEpochMilli();
                when = new When(form, t("开始时间"), tomorrow, true);
                when.onChange = ignored -> reset();
                duration = picker(form, t("可用时间"), PartnerAI.DURATIONS, 1);
                if (kind == PartnerAI.PLACE) hint(form, t("只提供选店或拍照思路。出发前请向商家或场馆核实地点、价格和开放时间。"));
            }
            area.addView(output, -1, -2);
            route.setOnDismissListener(ignored -> cancel());
            reset();
        }

        Spinner picker(LinearLayout form, String title, String[] choices, int initial) {
            Spinner picker = select(form, title, choices, choices[Math.max(0, initial)]);
            picker.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
                int prior = picker.getSelectedItemPosition();
                public void onNothingSelected(android.widget.AdapterView<?> parent) {}
                public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                    if (position != prior) { prior = position; reset(); }
                }
            });
            return picker;
        }

        void cancel() {
            generation++;
            if (job != null) job.cancel(true);
            job = null;
        }

        void reset() {
            cancel();
            round = 0;
            output.removeAllViews();
            action(output, t("生成灵感"), () -> generate(localSelected || PartnerAI.ORIGIN.isEmpty()), true);
            hint(output, t("选好条件后，点一下生成灵感。"));
        }

        void generate(boolean local) {
            if (job != null || !alive() || !started || isLocked() || disk != book || pages.top() != route) return;
            if (when != null && when.value <= System.currentTimeMillis()) {
                reset();
                hint(output, t("请选择未来的时间。"));
                return;
            }
            // A Spinner can briefly have no selection during view restoration.
            if (topic.getSelectedItemPosition() < 0 || (language != null && language.getSelectedItemPosition() < 0)
                    || (city != null && (city.getSelectedItemPosition() < 0 || budget.getSelectedItemPosition() < 0
                        || duration.getSelectedItemPosition() < 0))) { reset(); return; }
            PartnerAI.Options input = new PartnerAI.Options(kind, topic.getSelectedItemPosition(),
                language == null ? (LocalCopy.supported(appLanguage) ? appLanguage : LocalCopy.IDS[0]) : LocalCopy.IDS[language.getSelectedItemPosition()],
                city == null ? 0 : city.getSelectedItemPosition(), budget == null ? 0 : budget.getSelectedItemPosition(),
                when == null ? 0 : when.value, zone, duration == null ? 120 : (duration.getSelectedItemPosition() + 1) * 60);
            // This is only an array lookup. Never queue local results behind a stalled network request.
            localSelected = local;
            if (local || PartnerAI.ORIGIN.isEmpty()) {
                display(input, input.offline(round), null);
                return;
            }
            int ticket = ++generation, attempt = round;
            output.removeAllViews();
            output.addView(new android.widget.ProgressBar(MainActivity.this));
            hint(output, t("正在整理灵感…"));
            action(output, t("使用本机模拟"), () -> { cancel(); generate(true); }, false);
            job = ideaNetwork.submit(() -> {
                PartnerAI.Result answer = null;
                String problem = null;
                try {
                    SharedSecureStore vault = new SharedSecureStore(getApplicationContext());
                    String saved = vault.get("last_session");
                    if (saved == null) throw new PartnerAI.Problem(401);
                    PartnerAI.Result remote = PartnerAI.online(input, attempt, new JSONObject(saved).optString("token"));
                    if (!saved.equals(vault.get("last_session"))) throw new PartnerAI.Problem(401);
                    answer = remote;
                } catch (PartnerAI.Problem bad) {
                    problem = bad.status == 401 ? "请登录后重试，或使用本机模拟。"
                        : bad.status == 429 ? "已达到使用上限，请稍后再试。" : "在线灵感暂不可用。";
                } catch (java.io.IOException disconnected) {
                    problem = "暂时无法联网。可在本机生成。";
                } catch (Exception unavailable) {
                    problem = "在线灵感暂不可用。";
                }
                final PartnerAI.Result result = answer;
                final String failure = problem;
                runOnUiThread(() -> {
                    if (generation != ticket || !alive()) return;
                    job = null;
                    if (pages.top() != route || disk != book || isLocked() || !started) { reset(); return; }
                    display(input, result != null ? result : input.offline(attempt), failure);
                });
            });
        }

        String timeRange(PartnerAI.Options input) {
            Instant start = Instant.ofEpochMilli(input.when);
            Instant end = start.plusSeconds(input.duration * 60L);
            boolean sameDay = start.atZone(zone).toLocalDate().equals(end.atZone(zone).toLocalDate());
            String finish = sameDay ? DateTimeFormatter.ofLocalizedTime(java.time.format.FormatStyle.SHORT)
                .withLocale(uiLocale()).withZone(zone).format(end) : stamp(end.toEpochMilli());
            return stamp(input.when) + " – " + finish;
        }

        void display(PartnerAI.Options input, PartnerAI.Result result, String problem) {
            output.removeAllViews();
            if (problem != null) {
                hint(output, t(problem));
                action(output, t("重试生成"), () -> generate(false), false);
            }
            round = (round + 1) % 3;
            action(output, t("换一组灵感"), () -> generate(localSelected || problem != null || PartnerAI.ORIGIN.isEmpty()), true);
            hint(output, t(result.mock ? "模拟建议" : "在线建议"));
            for (int index : result.indices) {
                LinearLayout tile = card(output, paper);
                String body = input.render(index);
                if (kind != PartnerAI.NOTE) {
                    tile.addView(label(input.title(), 17, ink, true));
                    hint(tile, timeRange(input));
                }
                TextView text = label(body, 16, ink, false);
                text.setLineSpacing(dp(4), 1);
                text.setTextIsSelectable(true);
                tile.addView(text);
                if (kind == PartnerAI.NOTE) {
                    action(tile, t("复制"), () -> {
                        if (disk != book || isLocked() || pages.top() != route) return;
                        android.content.ClipboardManager clipboard = getSystemService(android.content.ClipboardManager.class);
                        if (clipboard != null) {
                            clipboard.setPrimaryClip(android.content.ClipData.newPlainText(t("纪念日文案"), body));
                            if (Build.VERSION.SDK_INT < 33) toast(t("已复制"));
                        }
                    }, false);
                } else if (!model.archived()) {
                    action(tile, t("加入计划"), () -> {
                        if (disk == book && !model.archived() && !isLocked())
                            editFrom(route, () -> planEditor(null, false, () -> {}, "", input, body));
                    }, false);
                }
            }
            if (kind != PartnerAI.NOTE && !model.archived()) hint(output, t("可先编辑，点保存后才会加入计划并按原设置同步。"));
            int ticket = generation;
            output.post(() -> {
                if (ticket == generation && pages.top() == route && output.isAttachedToWindow() && !isLocked())
                    output.requestRectangleOnScreen(new android.graphics.Rect(0,0,output.getWidth(),Math.min(dp(250),output.getHeight())));
            });
            if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
                output.setAlpha(0.4f);
                output.animate().alpha(1f).setDuration(220).start();
            }
        }
    }

    private void homeAction(LinearLayout target,String title,int symbol,Runnable onTap,boolean primary,boolean stack){
        Button button=new Button(this);
        button.setTextSize(16);button.setAllCaps(false);button.setStateListAnimator(null);
        button.setMinWidth(0);button.setMinimumWidth(0);button.setMinimumHeight(dp(52));button.setMinHeight(dp(52));
        button.setTextColor(primary?Color.WHITE:accent);button.setPadding(dp(8),dp(9),dp(8),dp(9));
        android.graphics.drawable.Drawable d=getDrawable(symbol).mutate();
        d.setTint(primary?Color.WHITE:accent);d.setBounds(0,0,dp(17),dp(17));
        android.text.SpannableString caption=new android.text.SpannableString("  "+title);
        caption.setSpan(new android.text.style.ImageSpan(d,android.text.style.ImageSpan.ALIGN_BASELINE),0,1,android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        button.setText(caption);button.setContentDescription(title);button.setGravity(Gravity.CENTER);button.setSingleLine(false);
        button.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        PartnerChrome.fill(button, primary?diaryColor.primary:paper, primary?Color.WHITE:accent, 30, primary);
        LinearLayout.LayoutParams lp=stack?new LinearLayout.LayoutParams(-1,-2):new LinearLayout.LayoutParams(0,-2,1);
        if(!primary){if(stack)lp.topMargin=dp(9);else lp.setMarginStart(dp(10));}
        target.addView(button,lp);button.setOnClickListener(v->{haptic(v,false);onTap.run();});
    }
    private TextView iconText(int icon,String text,float size,int color){
        TextView v=label(text,size,color,true);
        android.graphics.drawable.Drawable d=getDrawable(icon).mutate();d.setTint(color);d.setBounds(0,0,dp(19),dp(19));
        v.setCompoundDrawablesRelative(d,null,null,null);v.setCompoundDrawablePadding(dp(8));return v;
    }
    private void liveOverviewRow(int icon,String title,java.util.function.Supplier<String> subtitle,Runnable onClick){
        LinearLayout tile=card(content,paper);
        tile.addView(iconText(icon,title,16,ink));
        TextView sub=label(subtitle.get(),13,muted,false);sub.setPadding(dp(27),dp(4),0,0);tile.addView(sub);
        touch(tile,paper,18);tile.setMinimumHeight(dp(48));tile.setFocusable(true);tile.setOnClickListener(v->onClick.run());
        Runnable tick=new Runnable(){public void run(){
            if(!alive()||!sub.isAttachedToWindow()||isLocked())return;
            sub.setText(subtitle.get());sub.postDelayed(this,60_000L-System.currentTimeMillis()%60_000L);
        }};
        sub.postDelayed(tick,60_000L-System.currentTimeMillis()%60_000L);
    }
    private String countdown(long target,long now){
        if(target<=now)return t("原定时间已过");
        int[] parts=PartnerOverview.remaining(target,now);
        if(parts[0]>0)return tf("还有 %1$d 天 %2$d 小时 %3$d 分钟",parts[0],parts[1],parts[2]);
        if(parts[1]>0)return tf("还有 %1$d 小时 %2$d 分钟",parts[1],parts[2]);
        return tf("还有 %1$d 分钟",parts[2]);
    }
    private View avatar(String key,int size){
        ImageView image=new ImageView(this);image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setBackground(round(soft,size/2));image.setClipToOutline(true);
        image.setImageResource(R.drawable.ic_people);
        if(key.isEmpty())image.setImageTintList(ColorStateList.valueOf(accent));
        image.setPadding(dp(size/4),dp(size/4),dp(size/4),dp(size/4));
        if(!key.isEmpty()){
            image.setPadding(0,0,0,0);loadBitmap(image,key,192);
        }
        image.setLayoutParams(new LinearLayout.LayoutParams(dp(size),dp(size)));
        return image;
    }
    private void profileChip(LinearLayout row,String name,String field,String fallback){
        LinearLayout chip=row();
        row.addView(chip,row.getOrientation()==LinearLayout.VERTICAL?new LinearLayout.LayoutParams(-1,-2):new LinearLayout.LayoutParams(0,-2,1));
        chip.addView(avatar(str(model.profile(),field),42));
        TextView title=label(nice(name,fallback),15,ink,true);title.setPadding(dp(8),0,dp(5),0);
        title.setMaxLines(1);title.setEllipsize(TextUtils.TruncateAt.END);
        chip.addView(title,new LinearLayout.LayoutParams(0,-2,1));
    }
    private Button summaryPill(String title,boolean icon,Runnable click) {
        Button button=new Button(this);
        button.setText(title); button.setAllCaps(false); button.setTextSize(14);
        button.setTextColor(accent); button.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        button.setMinWidth(dp(48)); button.setMinHeight(dp(48));
        button.setMinimumWidth(dp(48)); button.setMinimumHeight(dp(48));
        button.setPaddingRelative(dp(14),dp(6),dp(14),dp(6));
        button.setGravity(Gravity.CENTER); button.setStateListAnimator(null);
        if(icon){
            android.graphics.drawable.Drawable sliders=getDrawable(R.drawable.summary_sliders).mutate();
            sliders.setTint(accent); sliders.setBounds(0,0,dp(18),dp(18));
            button.setCompoundDrawablesRelative(sliders,null,null,null);
            button.setCompoundDrawablePadding(dp(7));
        }
        touch(button,soft,28);
        button.setOnClickListener(v->click.run());
        return button;
    }
    private void editHomeSummary() {
        detail(t("编辑首页摘要"),(ui,route)->{
            hint(ui,t("选择要显示在首页的卡片，隐藏卡片不会删除记录。"));
            java.util.EnumMap<HomeSummary.Card,android.widget.CheckBox> checkboxes=new java.util.EnumMap<>(HomeSummary.Card.class);
            java.util.Set<HomeSummary.Card> selected=visibleSummary();
            LinearLayout tools=row();
            TextView count=label(tf("已选 %d 张",selected.size()),13,muted,true);
            tools.addView(count,new LinearLayout.LayoutParams(0,-2,1));
            boolean[] batching={false};
            Runnable update=()->{
                if(batching[0])return;
                java.util.EnumSet<HomeSummary.Card> chosen=java.util.EnumSet.noneOf(HomeSummary.Card.class);
                for(Map.Entry<HomeSummary.Card,android.widget.CheckBox> item:checkboxes.entrySet())
                    if(item.getValue().isChecked()) chosen.add(item.getKey());
                count.setText(tf("已选 %d 张",chosen.size()));
                if(!chosen.equals(visibleSummary())){
                    getSharedPreferences(APPEARANCE_PREFS,MODE_PRIVATE).edit()
                        .putString("home_summary_cards",HomeSummary.encode(chosen)).apply();
                    redraw();
                }
            };
            tools.addView(summaryPill(t("恢复默认"),false,()->{
                java.util.Set<HomeSummary.Card> defaults=HomeSummary.defaults();
                batching[0]=true;
                for(Map.Entry<HomeSummary.Card,android.widget.CheckBox> item:checkboxes.entrySet())
                    item.getValue().setChecked(defaults.contains(item.getKey()));
                batching[0]=false;
                update.run();
            }),new LinearLayout.LayoutParams(-2,-2));
            ui.addView(tools);
            summaryChoiceGroup(ui,t("相处与约会"),selected,checkboxes,update,
                    HomeSummary.Card.TOGETHER,HomeSummary.Card.DATES,HomeSummary.Card.MONTH_DATES,
                    HomeSummary.Card.YEAR_DATES,HomeSummary.Card.VISITED);
            summaryChoiceGroup(ui,t("计划与回忆"),selected,checkboxes,update,
                    HomeSummary.Card.DONE_GOALS,HomeSummary.Card.OPEN_GOALS,HomeSummary.Card.OPEN_WISHES,
                    HomeSummary.Card.FUTURE_PLANS,HomeSummary.Card.OPEN_TODOS,HomeSummary.Card.JOURNALS);
            summaryChoiceGroup(ui,t("支出"),selected,checkboxes,update,HomeSummary.Card.DATE_SPEND,HomeSummary.Card.GIFT_SPEND);
        });
    }
    private void summaryChoiceGroup(LinearLayout ui,String title,java.util.Set<HomeSummary.Card> selected,
            java.util.EnumMap<HomeSummary.Card,android.widget.CheckBox> checkboxes,Runnable update,
            HomeSummary.Card... options) {
        gap(ui,12);
        TextView heading=label(title,13,muted,true);
        heading.setPaddingRelative(dp(4),0,0,0);
        if(Build.VERSION.SDK_INT>=28) heading.setAccessibilityHeading(true);
        ui.addView(heading);gap(ui,5);
        LinearLayout group=column();
        group.setPadding(dp(5),dp(5),dp(5),dp(5));
        GradientDrawable surface=round(paper,17);surface.setStroke(dp(1),stroke);
        group.setBackground(surface);
        ui.addView(group,new LinearLayout.LayoutParams(-1,-2));
        ColorStateList tint=new ColorStateList(
            new int[][]{new int[]{android.R.attr.state_checked},new int[]{}},new int[]{accent,muted});
        for(HomeSummary.Card type:options){
            android.widget.CheckBox checkbox=new android.widget.CheckBox(this);
            checkbox.setText(t(type.title));checkbox.setTextColor(ink);checkbox.setTextSize(16);
            checkbox.setButtonTintList(tint);checkbox.setMinimumHeight(dp(48));
            checkbox.setPaddingRelative(dp(7),dp(5),dp(11),dp(5));
            boolean on=selected.contains(type);checkbox.setChecked(on);
            touch(checkbox,on?soft:paper,12);
            group.addView(checkbox,-1,-2);checkboxes.put(type,checkbox);
            checkbox.setOnCheckedChangeListener((view,checked)->{touch(view,checked?soft:paper,12);update.run();});
        }
    }
    private void summarySpend(String title,String kind) {
        LinearLayout tile=card(content,paper);
        tile.addView(label(title,13,muted,true));
        Map<String,BigDecimal> totals=expensesFor(kind).totals(null,kind);
        if(totals.isEmpty()) hint(tile,t("还没有支出记录"));
        int count=0;
        for(Map.Entry<String,BigDecimal> e:totals.entrySet()){
            if(count++>=3)break;
            gap(tile,4);
            tile.addView(label(e.getKey()+" "+e.getValue().stripTrailingZeros().toPlainString(),20,ink,true));
        }
        if(totals.size()>3)hint(tile,tf("另有 %1$d 种币种，到账本查看",totals.size()-3));
        touch(tile,paper,22); tile.setFocusable(true); tile.setOnClickListener(v->ledger());
    }
    private void metricPair(HomeSummary.Card a,String av,HomeSummary.Card b,String bv) {
        LinearLayout pair=row(); pair.setGravity(Gravity.TOP);
        LinearLayout.LayoutParams group=new LinearLayout.LayoutParams(-1,-2); group.bottomMargin=dp(9);
        content.addView(pair,group);
        HomeSummary.Card[] labels={a,b};String[] values={av,bv};
        for(int i=0;i<2;i++) {
            LinearLayout tile=column(); tile.setPadding(dp(15),dp(13),dp(15),dp(13));
            tile.setBackground(round(paper,20));
            LinearLayout.LayoutParams flags=new LinearLayout.LayoutParams(0,-2,1f);
            if(i==0) flags.setMarginEnd(dp(9));
            pair.addView(tile,flags);
            summaryMetric(tile,labels[i],values[i]);
        }
    }
    private void summaryMetric(LinearLayout tile,HomeSummary.Card metric,String value) {
        int symbol;
        switch(metric){
            case DATES:symbol=R.drawable.ic_heart;break;
            case MONTH_DATES:case YEAR_DATES:symbol=R.drawable.ic_calendar;break;
            case VISITED:symbol=R.drawable.ic_footprint;break;
            case DONE_GOALS:case OPEN_TODOS:symbol=R.drawable.ic_check;break;
            case OPEN_GOALS:case OPEN_WISHES:symbol=R.drawable.ic_star;break;
            case FUTURE_PLANS:symbol=R.drawable.ic_clock;break;
            default:symbol=R.drawable.ic_journal;
        }
        tile.addView(iconText(symbol,t(metric.title),14,PartnerChrome.role(symbol,accent,night)));
        touch(tile,paper,20);tile.setFocusable(true);tile.setOnClickListener(v->{
            haptic(v,false);
            switch(metric){
                case DATES:memoriesMode=0;switchMainTab(3);break;
                case MONTH_DATES:case YEAR_DATES:memoriesMode=3;switchMainTab(3);break;
                case VISITED:footQuery="";switchMainTab(2);break;
                case OPEN_TODOS:planMode=3;switchMainTab(1);break;
                case DONE_GOALS:case OPEN_GOALS:planMode=2;switchMainTab(1);break;
                case OPEN_WISHES:planMode=1;switchMainTab(1);break;
                case FUTURE_PLANS:planMode=0;switchMainTab(1);break;
                case JOURNALS:journalsPage();break;
                default:break;
            }
        });
        gap(tile,5);
        int space=value.indexOf(' ');
        String shown=space<0?value:value.substring(0,space)+t(value.substring(space));
        TextView count=label(shown,24,ink,true);count.setTypeface(Typeface.DEFAULT_BOLD);tile.addView(count);
    }
    private String date(long t) { return t==0?t("未设置"):dayFmt.format(Instant.ofEpochMilli(t)); }
    private String stamp(long t) { return t==0?t("未设置"):timeFmt.format(Instant.ofEpochMilli(t)); }
    private String message(Throwable e) {
        return LocalCopy.presentError(appLanguage,e,"操作未完成，请重试。");
    }
    private void toast(String text) { Toast.makeText(this,t(text),Toast.LENGTH_SHORT).show(); }
    interface Change { void run(DiaryModel draft) throws Exception; }
    interface OnSave { void run() throws Exception; }
    interface InDialog { void build(LinearLayout area,RouteHandle dialog); }
    private void commit(Change change) throws Exception { commit(change,()->{}); }
    private void commit(Change change,Runnable onDiskFailure) throws Exception {
        if(model==null || model.archived()) throw new IllegalArgumentException("手帐已封存，只能浏览约会历史。");
        if(busy) throw new IllegalArgumentException("有一个文件任务正在处理，请稍后。");
        DiaryModel next=model.copy(); change.run(next);
        final DiaryStore target=disk;
        final String expected=mirrorStamp;
        waitingForWrite=true;busy=true;
        FILES.execute(()->{
            Exception failure=null;String newStamp=null;
            try{
                if(target.isMirror())newStamp=target.installMirror(next,java.util.Collections.emptyMap(),expected);
                else target.write(next);
            }catch(Exception e){failure=e;onDiskFailure.run();}
            if(failure==null&&!target.isMirror())rememberBackupBaseline(next);
            Exception problem=failure;String verifiedStamp=newStamp;
            runOnUiThread(()->{
                waitingForWrite=false;busy=false;
                Runnable success=writeSuccess;writeSuccess=null;
                if(!alive()||disk!=target)return;
                if(problem!=null){showWhenUnlocked(()->error(message(problem)));return;}
                model=next;mirrorStamp=verifiedStamp;
                if(target.isMirror()){
                    journalState="已保存在本机，等待同步。";
                    journalSchedule.saved();queueJournal(225);
                }
                redraw();if(success!=null)showWhenUnlocked(success);
            });
        });
    }
    private void commitScoped(boolean personal,Change change,Runnable onDiskFailure)throws Exception {
        if(!personal||!disk.isMirror()){
            commit(change,onDiskFailure);return;
        }
        if(model==null||model.archived()||personalExpenses==null)
            throw new IllegalArgumentException("本机记录尚未打开，稍后重试。");
        if(busy)throw new IllegalArgumentException("有一个文件任务正在处理，请稍后。");
        final DiaryStore selected=disk;
        final DiaryStore local=new DiaryStore(getApplicationContext());
        waitingForWrite=true;busy=true;
        FILES.execute(()->{
            DiaryModel wrote=null;Exception failure=null;
            try {
                DiaryModel next=local.load().copy();
                if(next.archived())throw new IllegalArgumentException("本机手帐已封存。");
                change.run(next);
                local.write(next);
                rememberBackupBaseline(next);
                wrote=next;
            }catch(Exception e){failure=e;onDiskFailure.run();}
            final DiaryModel done=wrote;final Exception problem=failure;
            runOnUiThread(()->{
                waitingForWrite=false;busy=false;
                Runnable success=writeSuccess;writeSuccess=null;
                if(!alive()||disk!=selected)return;
                if(problem!=null){showWhenUnlocked(()->error(message(problem)));return;}
                personalExpenses=done;redraw();
                if(success!=null)showWhenUnlocked(success);
            });
        });
    }
    private void commitExpense(String kind,Change change)throws Exception{commitScoped("送礼".equals(kind),change,()->{});}
    private void afterDurable(Runnable action){
        if(!waitingForWrite){showWhenUnlocked(action);return;}
        Runnable prior=writeSuccess;writeSuccess=prior==null?action:()->{prior.run();action.run();};
    }
    private boolean alive(){return !isFinishing()&&!isDestroyed();}
    private void attempt(Change change) {
        try { commit(change); } catch(Exception e) { error(message(e)); }
    }
    private void error(String value) {
        if(!alive())return;
        LinearLayout area=dialogBody();hint(area,value);
        showSheet(t("无法完成"),area);
    }
    private void confirm(String title,String note,Runnable action) {
        AlertDialog dialog=new PrivateBuilder().setTitle(t(title)).setMessage(t(note)).setNegativeButton(t("取消"),null)
            .setPositiveButton(t("确定"),(d,w)->action.run()).create();
        showDangerConfirmation(dialog);
    }
    private void showDangerConfirmation(AlertDialog dialog) {
        dialog.show();
        Button action=dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if(action!=null)action.setTextColor(night?0xffff777c:0xffab2038);
    }
    private LinearLayout dialogBody() {
        LinearLayout area=column(); area.setPadding(dp(20),dp(8),dp(20),dp(10)); return area;
    }
    private ScrollView scroller(LinearLayout area) { ScrollView s=new ScrollView(this); s.addView(area);return s; }
    private void detail(String title,InDialog build) {
        if(isLocked()||!alive())return;
        RouteHandle route=new RouteHandle(title);
        build.build(route.body,route);
        pages.push(route);
        refreshSystemBack();
        showScreen(route.screen,1);
    }
    private void clearRoutes(){
        for(RouteHandle route:pages.takeAll())route.wasDismissed();
        refreshSystemBack();
    }
    private void removeRoute(RouteHandle route){
        boolean wasTop=pages.top()==route;
        if(!pages.remove(route))return;
        route.wasDismissed();
        refreshSystemBack();
        if(wasTop)showScreen(pages.top()==null?baseScreen:pages.top().screen,-1);
    }
    private void refreshSystemBack(){
        if(Build.VERSION.SDK_INT<33)return;
        if(pages.top()!=null&&unregisterSystemBack==null) {
            unregisterSystemBack=PlatformBack.register(this,()->{
                RouteHandle page=pages.top();
                if(page!=null)page.dismiss();
            });
        }else if(pages.top()==null&&unregisterSystemBack!=null){
            unregisterSystemBack.run();
            unregisterSystemBack=null;
        }
    }
    private static class PlatformBack{
        static Runnable register(Activity activity,Runnable back){
            android.window.OnBackInvokedDispatcher dispatcher=activity.getOnBackInvokedDispatcher();
            android.window.OnBackInvokedCallback callback=back::run;
            dispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,callback);
            return ()->dispatcher.unregisterOnBackInvokedCallback(callback);
        }
    }
    private void showScreen(View target){showScreen(target,0);}
    private void showScreen(View target,int direction){
        if(target==null)return;
        // Keep exactly one interactive page. An outgoing screen must never sit above the new screen.
        if(target==activeScreen&&target.getParent()==navigationHost)return;
        activeScreen=target;
        keepOnlyScreen(target);
        if(direction!=0 && !isLocked() && android.animation.ValueAnimator.areAnimatorsEnabled()){
            // Only animate the incoming page. Lock and cold-start screens are always immediate.
            target.setTranslationX(dp(direction>0?19:-12));target.setAlpha(.88f);
            target.animate().translationX(0).alpha(1f).setDuration(170)
                .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        }
    }
    private void keepOnlyScreen(View target){
        for(int i=navigationHost.getChildCount()-1;i>=0;i--){
            View view=navigationHost.getChildAt(i);
            if(view!=target){view.animate().cancel();navigationHost.removeViewAt(i);view.setTranslationX(0);view.setAlpha(1);}
        }
        if(target.getParent()==null)navigationHost.addView(target,new FrameLayout.LayoutParams(-1,-1));
        target.animate().cancel();target.setTranslationX(0);target.setAlpha(1);
        target.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        target.requestApplyInsets();
    }
    private final class RouteHandle implements DialogInterface {
        final LinearLayout screen=column(), body=dialogBody();
        private DialogInterface.OnDismissListener dismissListener;
        RouteHandle(String title){
            screen.setBackgroundColor(bg);
            installChromeInsets(screen);
            FrameLayout bar=new FrameLayout(MainActivity.this);bar.setBackgroundColor(bg);
            TextView heading=label(title,17,ink,true);
            heading.setMaxLines(2);heading.setEllipsize(TextUtils.TruncateAt.END);heading.setGravity(Gravity.CENTER);
            heading.setMinHeight(dp(60));heading.setPadding(0,dp(6),0,dp(6));
            if(Build.VERSION.SDK_INT>=28)heading.setAccessibilityHeading(true);
            FrameLayout.LayoutParams titleLayout=new FrameLayout.LayoutParams(-1,-2,Gravity.CENTER);
            titleLayout.leftMargin=dp(68);titleLayout.rightMargin=dp(68);
            bar.addView(heading,titleLayout);
            FrameLayout back=new FrameLayout(MainActivity.this);
            back.setContentDescription(t("返回"));back.setFocusable(true);
            ImageView arrow=icon(R.drawable.ic_back,ink,22);
            arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            back.addView(arrow,new FrameLayout.LayoutParams(dp(22),dp(22),Gravity.CENTER));
            PartnerChrome.fill(back,paper,accent,25,false);
            back.setElevation(dp(1));back.setOnClickListener(v->dismiss());
            FrameLayout.LayoutParams pos=new FrameLayout.LayoutParams(dp(48),dp(48),Gravity.START|Gravity.CENTER_VERTICAL);
            pos.setMarginStart(dp(14));bar.addView(back,pos);screen.addView(bar,-1,-2);
            ScrollView scroll=scroller(body);scroll.setFillViewport(true);
            screen.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        }
        @Override public void dismiss(){removeRoute(this);}
        @Override public void cancel(){dismiss();}
        public void setOnDismissListener(DialogInterface.OnDismissListener listener){dismissListener=listener;}
        void wasDismissed(){
            if(dismissListener!=null){DialogInterface.OnDismissListener listener=dismissListener;dismissListener=null;listener.onDismiss(this);}
        }
    }
    private void editFrom(RouteHandle top,Runnable editor){
        RouteHandle previous=editorOwner;
        editorOwner=top;
        try{editor.run();}finally{editorOwner=previous;}
    }
    private Dialog form(String title,LinearLayout area,OnSave save) {
        return form(title,area,save,()->{});
    }
    private Dialog form(String title,LinearLayout area,OnSave save,Runnable afterSave) {
        return form(title,area,t("保存"),save,afterSave,false);
    }
    private Dialog form(String title,LinearLayout area,String primary,OnSave save,Runnable afterSave,boolean secure) {
        RouteHandle owner=editorOwner;
        SheetDialog sheet=new SheetDialog(t(title),area,primary,(dialog,button)->{
            try{
                save.run();
                afterDurable(()->{
                    haptic(button,true);
                    dialog.dismiss();
                    if(owner!=null)owner.dismiss();
                    afterSave.run();
                });
            }catch(Exception e){error(message(e));}
        },secure);
        sheet.show();
        return sheet;
    }
    private Dialog showSheet(String title,LinearLayout area){
        SheetDialog sheet=new SheetDialog(title,area,null,null,false);
        sheet.show();
        return sheet;
    }
    private void chooseSheet(String title,String[] options,int checked,java.util.function.IntConsumer select){
        LinearLayout area=dialogBody();
        SheetDialog sheet=new SheetDialog(title,area,null,null,false);
        for(int i=0;i<options.length;i++){
            final int index=i;
            entry(area,options[i],i==checked?t("当前"):"",()->{sheet.dismissImmediately();select.accept(index);});
        }
        sheet.show();
    }
    private interface SheetAction { void run(SheetDialog dialog,View button); }
    private final class SheetDialog extends Dialog {
        private final FrameLayout overlay=new FrameLayout(MainActivity.this);
        private final LinearLayout panel=column();
        private boolean ending;
        SheetDialog(String title,LinearLayout area,String primary,SheetAction save,boolean secure){
            super(MainActivity.this,R.style.PartnerSheetShell);
            overlay.setClipToPadding(false);
            overlay.setOnClickListener(v->cancel());
            panel.setClickable(true);
            int radius=dp(24);
            GradientDrawable surface=new GradientDrawable();
            surface.setColor(paper);surface.setCornerRadii(new float[]{radius,radius,radius,radius,0,0,0,0});
            panel.setBackground(surface);
            panel.setElevation(dp(8));
            FrameLayout grabRegion=new FrameLayout(MainActivity.this);
            View grab=new View(MainActivity.this);grab.setBackground(round(night?0xff636366:0xffc7c7cc,4));
            grabRegion.addView(grab,new FrameLayout.LayoutParams(dp(36),dp(4),Gravity.CENTER));
            grabRegion.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            grabRegion.setOnTouchListener(new View.OnTouchListener(){
                float first;
                @Override public boolean onTouch(View v,android.view.MotionEvent event){
                    switch(event.getActionMasked()){
                        case android.view.MotionEvent.ACTION_DOWN:first=event.getRawY();panel.animate().cancel();return true;
                        case android.view.MotionEvent.ACTION_MOVE:panel.setTranslationY(Math.max(0,event.getRawY()-first));return true;
                        case android.view.MotionEvent.ACTION_UP:
                            if(panel.getTranslationY()>dp(88)){dismiss();return true;}
                            // fall through
                        case android.view.MotionEvent.ACTION_CANCEL:
                            if(android.animation.ValueAnimator.areAnimatorsEnabled())panel.animate().translationY(0).setDuration(150).start();
                            else panel.setTranslationY(0);
                            return true;
                        default:return false;
                    }
                }
            });
            panel.addView(grabRegion,-1,dp(22));
            LinearLayout header=row();header.setGravity(Gravity.CENTER_VERTICAL);
            header.setPadding(dp(14),0,dp(14),dp(9));
            // Keep the title centered and reserve equal touch targets even on read-only sheets.
            ImageButton cancel=sheetIcon(primary==null?t("关闭"):t("取消"),R.drawable.ic_memory_close,false);
            cancel.setOnClickListener(v->cancel());
            header.addView(cancel,new LinearLayout.LayoutParams(dp(48),dp(48)));
            TextView heading=label(title,17,ink,true);
            heading.setGravity(Gravity.CENTER);heading.setMaxLines(3);heading.setEllipsize(TextUtils.TruncateAt.END);
            heading.setPadding(dp(8),0,dp(8),0);
            if(Build.VERSION.SDK_INT>=28)heading.setAccessibilityHeading(true);
            header.addView(heading,new LinearLayout.LayoutParams(0,-2,1f));
            if(primary==null||t("保存").equals(primary)||t("完成").equals(primary)){
                ImageButton commit=sheetIcon(primary,R.drawable.ic_check,true);
                if(save!=null)commit.setOnClickListener(v->save.run(this,v));
                else commit.setVisibility(View.INVISIBLE);
                header.addView(commit,new LinearLayout.LayoutParams(dp(48),dp(48)));
            }else{
                // A checkmark is ambiguous for actions such as enabling or reading a backup.
                Button commit=new Button(MainActivity.this);
                commit.setText(primary);commit.setAllCaps(false);
                commit.setTextSize(15);commit.setTextColor(Color.WHITE);
                commit.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
                commit.setMinHeight(dp(48));commit.setMinWidth(dp(60));
                commit.setMaxWidth(dp(Math.max(88,getResources().getConfiguration().screenWidthDp/3)));
                commit.setPadding(dp(14),dp(8),dp(14),dp(8));commit.setStateListAnimator(null);
                PartnerChrome.fill(commit,diaryColor.primary,Color.WHITE,26,true);
                commit.setOnClickListener(v->save.run(this,v));
                header.addView(commit,new LinearLayout.LayoutParams(-2,-2));
            }
            panel.addView(header,-1,-2);
            View line=new View(MainActivity.this);line.setBackgroundColor(stroke);
            panel.addView(line,-1,Math.max(1,dp(.5f)));
            ScrollView scroll=scroller(area);scroll.setClipToPadding(false);
            scroll.setFillViewport(false);
            panel.addView(scroll,-1,-2);
            View bottomInset=new View(MainActivity.this);bottomInset.setBackgroundColor(paper);
            bottomInset.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            FrameLayout.LayoutParams insetLayout=new FrameLayout.LayoutParams(-1,0,Gravity.BOTTOM);
            overlay.addView(bottomInset,insetLayout);
            FrameLayout.LayoutParams layout=new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM);
            overlay.addView(panel,layout);
            overlay.setFocusableInTouchMode(true);
            overlay.requestFocus();
            setContentView(overlay);
            setCancelable(true);
            setCanceledOnTouchOutside(false);
            android.view.Window window=getWindow();
            if(window!=null){
                if(secure||lockEnabled())window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
                window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                window.setDimAmount(.36f);
                window.setGravity(Gravity.BOTTOM);
                window.setBackgroundDrawableResource(android.R.color.transparent);
                window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE|
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
                if(Build.VERSION.SDK_INT>=30){
                    window.setDecorFitsSystemWindows(false);
                    overlay.setOnApplyWindowInsetsListener((view,insets)->{
                        android.graphics.Insets safe=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
                        int keyboard=insets.getInsets(WindowInsets.Type.ime()).bottom;
                        view.setPadding(safe.left,safe.top,safe.right,0);
                        int offset=Math.max(safe.bottom,keyboard);
                        if(layout.bottomMargin!=offset){layout.bottomMargin=offset;panel.setLayoutParams(layout);}
                        int fill=keyboard>safe.bottom?0:safe.bottom;
                        if(insetLayout.height!=fill){insetLayout.height=fill;bottomInset.setLayoutParams(insetLayout);}
                        return WindowInsets.CONSUMED;
                    });
                }else{
                    window.setNavigationBarColor(paper);
                }
                WindowChrome.appearance(window,night);
            }
        }
        @Override public void show(){
            super.show();
            sheets.removeIf(d->d==this||!d.isShowing()&&!suspendedWindows.contains(d));sheets.add(this);
            android.view.Window window=getWindow();
            if(window!=null){window.setLayout(-1,-1);window.setWindowAnimations(0);}
            overlay.requestApplyInsets();
        }
        @Override public void dismiss(){dismissImmediately();}
        void dismissImmediately(){
            if(ending)return;
            ending=true;
            panel.animate().withEndAction(null).cancel();
            sheets.remove(this);
            super.dismiss();
        }
        private ImageButton sheetIcon(String title,int image,boolean primary){
            ImageButton v=new ImageButton(MainActivity.this);
            v.setContentDescription(title);v.setTooltipText(title);v.setStateListAnimator(null);
            v.setImageResource(image);v.setScaleType(ImageView.ScaleType.FIT_CENTER);
            v.setPadding(dp(10),dp(10),dp(10),dp(10));
            int tint=primary?Color.WHITE:accent;
            v.setImageTintList(ColorStateList.valueOf(tint));
            int base=primary?diaryColor.primary:DiaryColor.mix(paper,ink,night?.09:.055);
            PartnerChrome.fill(v,base,tint,25,primary);
            return v;
        }
    }
    private EditText field(LinearLayout area,String title,String value,boolean multiline) {
        EditText v=new EditText(this);v.setText(value);v.setTextSize(16);v.setTextColor(ink);
        formLabel(area,title,v);
        v.setMinHeight(dp(50));v.setHintTextColor(muted);
        int base=DiaryColor.mix(paper,ink,night?.08:.045);
        android.graphics.drawable.StateListDrawable surfaces=new android.graphics.drawable.StateListDrawable();
        GradientDrawable focus=round(DiaryColor.mix(paper,accent,.07),14);focus.setStroke(dp(1.5f),accent);
        surfaces.addState(new int[]{android.R.attr.state_focused},focus);
        surfaces.addState(new int[]{},round(base,14));
        v.setBackground(surfaces);v.setPadding(dp(14),dp(11),dp(14),dp(11));
        if(multiline){v.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE);v.setMinLines(2);v.setGravity(Gravity.TOP);}
        else{v.setSingleLine(true); v.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);}
        area.addView(v,-1,-2); gap(area,10); return v;
    }
    private String text(EditText e) { return e.getText().toString().trim(); }
    private String required(EditText e,String title) {
        String v=text(e); if(v.isEmpty())throw new LocalCopy.Message("请填写%1$s。",t(title)); return v;
    }
    private void formLabel(LinearLayout area,String title,View control){
        TextView heading=label(title,14,muted,true);
        // This ID is for TalkBack. Form drafts must not enter saved-instance state.
        control.setId(View.generateViewId());control.setSaveEnabled(false);heading.setLabelFor(control.getId());
        heading.setPadding(dp(3),dp(3),dp(3),dp(6));area.addView(heading);
    }
    private Spinner select(LinearLayout area,String title,String[] choices,String initial) {
        Spinner s=new Spinner(this);formLabel(area,title,s);
        String[] rendered=new String[choices.length];for(int i=0;i<choices.length;i++)rendered[i]=t(choices[i]);
        s.setTag(choices);
        ArrayAdapter<String> adapter=new ArrayAdapter<String>(this,android.R.layout.simple_spinner_item,rendered){
            @Override public View getView(int position,View recycled,android.view.ViewGroup parent){
                TextView value=(TextView)super.getView(position,recycled,parent);
                value.setSingleLine(false);value.setMaxLines(3);value.setEllipsize(TextUtils.TruncateAt.END);
                value.setTextSize(16);value.setTextColor(ink);value.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
                value.setMinHeight(dp(50));value.setPadding(dp(14),dp(10),dp(14),dp(10));
                android.graphics.drawable.Drawable arrows=getDrawable(R.drawable.ic_pick).mutate();
                arrows.setBounds(0,0,dp(19),dp(19));arrows.setTint(accent);
                value.setCompoundDrawablePadding(dp(8));
                value.setCompoundDrawablesRelative(null,null,arrows,null);
                return value;
            }
        };
        touch(s,DiaryColor.mix(paper,ink,night?.08:.045),14);s.setPadding(0,0,0,0);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item); s.setAdapter(adapter);
        for(int i=0;i<choices.length;i++) if(choices[i].equals(initial)) s.setSelection(i);
        s.setMinimumHeight(dp(48)); area.addView(s,-1,-2);gap(area,8); return s;
    }
    private String choice(Spinner spinner){
        String[] raw=(String[])spinner.getTag();int position=spinner.getSelectedItemPosition();
        return position>=0&&position<raw.length?raw[position]:"";
    }
    private String civilDay(LocalDate date){return DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM).withLocale(uiLocale()).format(date);}
    // Localize the native controls without changing the system locale, time zone or stored dates.
    private android.content.Context pickerContext(){
        android.view.ContextThemeWrapper context=new android.view.ContextThemeWrapper(this,R.style.DiaryTheme);
        Configuration config=new Configuration();config.setLocale(uiLocale());
        context.applyOverrideConfiguration(config);
        return context;
    }
    private final class When {
        long value; final Button button; final boolean clock,civil;
        LocalDate localDate;
        java.util.function.LongConsumer onChange=t->{};
        When(LinearLayout area,String name,long value,boolean clock) {
            this(area,name,value,clock,false,null);
        }
        When(LinearLayout area,String name,LocalDate value) {
            this(area,name,0,false,true,value);
        }
        private When(LinearLayout area,String name,long value,boolean clock,boolean civil,LocalDate date){
            this.value=value;this.clock=clock;this.civil=civil;this.localDate=date;
            button=new Button(MainActivity.this);formLabel(area,name,button);
            button.setAllCaps(false);button.setSingleLine(false);button.setTextSize(16);
            button.setTextColor(accent);button.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
            button.setMinHeight(dp(50));button.setPadding(dp(14),dp(10),dp(14),dp(10));
            android.graphics.drawable.Drawable icon=getDrawable(clock?R.drawable.ic_clock:R.drawable.ic_calendar).mutate();
            icon.setTint(accent);icon.setBounds(0,0,dp(21),dp(21));
            button.setCompoundDrawablePadding(dp(10));button.setCompoundDrawablesRelative(icon,null,null,null);
            PartnerChrome.fill(button,soft,accent,15,false);
            area.addView(button,-1,-2);gap(area,9);
            refresh(); button.setOnClickListener(v->pick());
        }
        void refresh(){
            if(civil)button.setText(localDate==null?t("选择日期"):civilDay(localDate));
            else button.setText(value==0?t(clock?"选择日期和时间":"选择日期"):(clock?stamp(value):date(value)));
        }
        void pick(){
            Calendar seed=Calendar.getInstance();
            if(!civil&&value!=0)seed.setTimeInMillis(value);
            ZoneId currentZone=seed.getTimeZone().toZoneId();
            LocalDate start=civil && localDate!=null ? localDate :
                seed.toInstant().atZone(currentZone).toLocalDate();
            LinearLayout area=dialogBody();
            area.setPadding(dp(12),dp(9),dp(12),dp(14));
            TextView summary=label("",18,ink,true);summary.setGravity(Gravity.CENTER);
            summary.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            summary.setPadding(0,dp(6),0,dp(13));area.addView(summary,-1,-2);
            PartnerDateControls controls=new PartnerDateControls(pickerContext(),currentZone,appLanguage,start,
                seed.get(Calendar.HOUR_OF_DAY),seed.get(Calendar.MINUTE),clock,summary);
            String[] modes=clock?new String[]{"日历","日期滚轮","时间"}:new String[]{"日历","日期滚轮"};
            segments(area,modes,0,controls::showMode,true);
            area.addView(controls,-1,-2);
            SheetDialog picker=new SheetDialog(t(clock?"选择日期和时间":"选择日期"),area,t("完成"),(dialog,v)->{
                controls.clearFocus();
                LocalDate selected=controls.day();
                if(civil)localDate=selected;
                else{
                    seed.set(selected.getYear(),selected.getMonthValue()-1,selected.getDayOfMonth(),
                            controls.hour(),controls.minute(),0);
                    seed.set(Calendar.MILLISECOND,0);value=seed.getTimeInMillis();
                }
                dialog.dismiss();refresh();
                if(!civil)onChange.accept(value);
            },false);
            picker.show();
        }
    }


    private JSONObject cloned(JSONObject item) throws Exception { return item==null ? object("id",id()) : new JSONObject(item.toString()); }
    private String nice(String value,String fallback){return value.isEmpty()?fallback:value;}
    private final class PlaceChoice {
        final Spinner existing; final List<JSONObject> choices;
        final Spinner newCategory;
        final EditText name, city, address; final LinearLayout area;
        Double lat,lon; String checkedAddress;
        PlaceChoice(LinearLayout parent,String initial) {
            this(parent,initial,false);
        }
        PlaceChoice(LinearLayout parent,String initial,boolean collectCategory) {
            area=parent; choices=model.list("places");
            choices.sort(Comparator.comparing(x -> str(x,"name")));
            List<String> titles=new ArrayList<>(); titles.add("新地点 / 不选择");
            for(JSONObject p:choices)titles.add(model.placeLabel(str(p,"id")));
            existing=select(area,t("已有地点"),titles.toArray(new String[0]),titles.get(0));
            for(int k=0;k<choices.size();k++) if(initial.equals(str(choices.get(k),"id")))existing.setSelection(k+1);
            name=field(area,t("新地点名称"),"",""); city=field(area,t("城市（可选）"),"",""); address=field(area,t("地址（可选）"),"","");
            LinearLayout categoryBox=column();
            if(collectCategory){
                area.addView(categoryBox,-1,-2);
                categoryBox.setVisibility(existing.getSelectedItemPosition()==0?View.VISIBLE:View.GONE);
                existing.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
                    @Override public void onItemSelected(android.widget.AdapterView<?> parent,View view,int position,long id){
                        categoryBox.setVisibility(position==0?View.VISIBLE:View.GONE);
                    }
                    @Override public void onNothingSelected(android.widget.AdapterView<?> parent){categoryBox.setVisibility(View.GONE);}
                });
            }
            newCategory=collectCategory?select(categoryBox,t("新地点分类"),PLACE_CATEGORIES,"其他"):null;
            action(area,t("搜索地址并选择"),()->locationSearch(area,(a)->{
                String line=a.getMaxAddressLineIndex()>=0?a.getAddressLine(0):"";
                String feature=a.getFeatureName();
                String current=text(name);
                String value=current.isEmpty()?nice(feature==null?"":feature,(line==null?"":line)):current;
                name.setText(value);
                city.setText(a.getLocality()==null?"":a.getLocality());
                address.setText(line==null?"":line);
                checkedAddress=text(address); lat=a.hasLatitude()?a.getLatitude():null;lon=a.hasLongitude()?a.getLongitude():null;
                existing.setSelection(0);
            }),false);
        }
        String chosen(DiaryModel d) {
            int index=existing.getSelectedItemPosition()-1;
            if(index>=0 && index<choices.size()) {
                String ref=str(choices.get(index),"id");
                if(d.get("places",ref)==null)throw new IllegalArgumentException("这个地点已不存在。");
                return ref;
            }
            String street=text(address);
            return d.resolve("",text(name),text(city),street,street.equals(checkedAddress)?lat:null,street.equals(checkedAddress)?lon:null,
                newCategory==null?"其他":choice(newCategory));
        }
    }
    private void locationSearch(LinearLayout parent,java.util.function.Consumer<Address> result) {
        LinearLayout ui=dialogBody(); EditText search=field(ui,t("地址或地点名称"),"","");
        hint(ui,t("只有点「搜索」才会调用安卓地址服务，服务可能需要联网。结果因设备而异，无需定位权限。"));
        action(ui,t("用地图 App 查"),()->openMap(text(search)),false);
        SheetDialog sheet=new SheetDialog(t("搜索地点"),ui,t("搜索"),(dialog,button)->{
            String keyword=text(search);if(keyword.isEmpty()){search.setError(t("请输入关键词"));return;}
            if(!Geocoder.isPresent()){error(t("此设备没有系统地址搜索服务。可以用地图 App 搜，或返回手动填写地点名。"));return;}
            button.setEnabled(false);
            new Thread(()->{
                List<Address> found=null;try{found=new Geocoder(MainActivity.this,Locale.getDefault()).getFromLocationName(keyword,10);}catch(Exception ignored){}
                List<Address> answers=found;
                runOnUiThread(()->{
                    if(dialog.ending||!dialog.isShowing())return;
                    button.setEnabled(true);
                    if(answers==null||answers.isEmpty()){
                        error(t("没有可选结果。请试试更具体的地址，或用地图 App 查。"));return;
                    }
                    List<String> labels=new ArrayList<>();
                    List<Address> choices=new ArrayList<>();
                    for(Address a:answers){
                        if(a==null)continue;
                        String line=a.getMaxAddressLineIndex()>=0?a.getAddressLine(0):null;
                        String candidate=PlaceActions.addressLabel(line,a.getFeatureName());
                        if(candidate.isEmpty())continue;
                        labels.add(candidate);choices.add(a);
                    }
                    if(labels.isEmpty()){error(t("没有带名称或地址的结果。请试试更具体的关键词。"));return;}
                    chooseSheet(t("选择一个地址"),labels.toArray(new String[0]),-1,index->{
                        if(parent.isAttachedToWindow())result.accept(choices.get(index));
                        dialog.dismissImmediately();
                    });
                });
            },"betweenus-geocode").start();
        },false);
        sheet.show();
    }
    private EditText field(LinearLayout root,String title,String value,String ignored){return field(root,title,value,false);}
    private void openMap(String address){openMap(address,null);}
    private void openMap(String address,JSONObject place) {
        double lat=place==null?Double.NaN:place.optDouble("latitude",Double.NaN);
        double lon=place==null?Double.NaN:place.optDouble("longitude",Double.NaN);
        String uri;
        if(PlaceActions.validPoint(lat,lon)){
            String point=lat+","+lon;
            String name=str(place,"name");
            uri="geo:"+point+"?q="+point+(name.isEmpty()?"":"("+Uri.encode(name)+")");
        } else {
            if(address.isEmpty()){toast(t("先填一个地点或地址。"));return;}
            uri="geo:0,0?q="+Uri.encode(address);
        }
        try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(uri)));}
        catch(Exception e){error(t("没有可以打开地址的地图 App。你仍可在本机使用地点记录。"));}
    }
    private void calendar(JSONObject e, long duration) {
        long start=time(e,e.has("when")?"when":"due");if(start==0){error(t("请先保存日期与时间。"));return;}
        Intent i=new Intent(Intent.ACTION_INSERT,CalendarContract.Events.CONTENT_URI);
        i.putExtra(CalendarContract.Events.TITLE,str(e,"title"));
        String place=model.placeLabel(str(e,"place"));if(!place.isEmpty())i.putExtra(CalendarContract.Events.EVENT_LOCATION,place);
        String activity=str(e,"calendarActivity");
        if(activity.isEmpty() && !str(e,"kind").equals("其他"))activity=str(e,"kind");
        if(!activity.isEmpty())i.putExtra(CalendarContract.Events.DESCRIPTION,activity);
        i.putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME,start);
        i.putExtra(CalendarContract.EXTRA_EVENT_END_TIME,start+duration);
        try { startActivity(i); } catch(Exception x){error(t("没有可用的日历 App。请在设备上安装并启用一个日历 App，再试一次。"));}
    }
    private YearMonth memoryMonth;
    private LocalDate memoryDay;
    private int visibleMemoryMonths=8, visibleTimelineDates=60;

    private void memories() {
        if(memoriesMode==0)memoryTimeline();
        else if(memoriesMode==1)memoryCalendar();
        else if(memoriesMode==2)memoryAlbum();
        else stats();
    }

    private ImageButton memoryControl(String description,int resource,Runnable operation){
        ImageButton button=new ImageButton(this);
        button.setImageResource(resource);button.setColorFilter(accent);
        button.setScaleType(ImageView.ScaleType.CENTER);button.setContentDescription(description);
        touch(button,0,12);
        button.setOnClickListener(v->{v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);operation.run();});
        return button;
    }
    private void memoryEmpty(LinearLayout target,int resource,String title,String description,String button,Runnable next){
        LinearLayout box=card(target,paper);box.setGravity(Gravity.CENTER_HORIZONTAL);
        ImageView illustration=new ImageView(this);
        illustration.setImageResource(resource);illustration.setColorFilter(accent);
        illustration.setContentDescription(null);illustration.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        box.addView(illustration,new LinearLayout.LayoutParams(dp(44),dp(44)));
        gap(box,8);
        TextView heading=label(title,18,ink,true);heading.setGravity(Gravity.CENTER);box.addView(heading);
        TextView explanation=label(description,14,muted,false);explanation.setGravity(Gravity.CENTER);
        explanation.setPadding(0,dp(5),0,dp(9));box.addView(explanation);
        if(next!=null)action(box,button,next,false);
    }
    private void memoryTimeline(){
        List<JSONObject> dates=model.order("dates","when",false);
        if(dates.isEmpty()){
            memoryEmpty(content,R.drawable.tab_memories,t("还没有约会回忆"),t("从一个你们想留住的瞬间开始。"),t("记录约会"),()->dateEditor(null));
            return;
        }
        YearMonth previous=null;
        for(int at=0;at<Math.min(dates.size(),visibleTimelineDates);at++){
            JSONObject event=dates.get(at);
            YearMonth month=YearMonth.from(MemoryInsights.day(time(event,"when"),zone));
            if(!month.equals(previous)){section(content,memoryMonthLabel(month));previous=month;}
            showDateRow(content,event);
        }
        if(dates.size()>visibleTimelineDates)action(content,t("查看更早的约会"),()->{visibleTimelineDates+=60;redraw();},false);
    }
    private Locale memoryLocale(){return Locale.forLanguageTag(appLanguage);}
    private String memoryMonthLabel(YearMonth month){
        Locale locale=memoryLocale();
        String pattern=android.text.format.DateFormat.getBestDateTimePattern(locale,"yMMMM");
        return DateTimeFormatter.ofPattern(pattern,locale).format(month.atDay(1));
    }
    private void memoryCalendar(){
        LocalDate today=MemoryInsights.day(System.currentTimeMillis(),zone);
        if(memoryMonth==null)memoryMonth=YearMonth.from(today);
        if(memoryDay==null)memoryDay=today;
        LinearLayout box=card(content,paper), nav=row();
        ImageButton previous=memoryControl(t("上个月"),R.drawable.ic_memory_prev,()->changeMemoryMonth(-1));
        ImageButton next=memoryControl(t("下个月"),R.drawable.ic_memory_next,()->changeMemoryMonth(1));
        TextView header=label(memoryMonthLabel(memoryMonth),18,ink,true);header.setGravity(Gravity.CENTER);
        nav.addView(previous,new LinearLayout.LayoutParams(dp(48),dp(48)));
        nav.addView(header,new LinearLayout.LayoutParams(0,-2,1));
        nav.addView(next,new LinearLayout.LayoutParams(dp(48),dp(48)));
        box.addView(nav,-1,dp(52));
        java.time.temporal.WeekFields weeks=java.time.temporal.WeekFields.of(memoryLocale());
        LinearLayout heads=row();
        for(int i=0;i<7;i++){
            String caption=weeks.getFirstDayOfWeek().plus(i).getDisplayName(java.time.format.TextStyle.NARROW_STANDALONE,memoryLocale());
            TextView weekday=label(caption,12,muted,true);weekday.setGravity(Gravity.CENTER);
            heads.addView(weekday,new LinearLayout.LayoutParams(0,dp(28),1));
        }
        box.addView(heads,-1,-2);
        Map<LocalDate,List<JSONObject>> dates=MemoryInsights.datesInMonth(model,memoryMonth,zone);
        int start=MemoryInsights.firstOffset(memoryMonth,weeks),last=memoryMonth.lengthOfMonth();
        LinearLayout week=null;
        java.text.NumberFormat digits=java.text.NumberFormat.getIntegerInstance(memoryLocale());
        for(int cell=0;cell<((start+last+6)/7)*7;cell++){
            if(cell%7==0){week=row();box.addView(week,-1,-2);}
            int day=cell-start+1;
            if(day<1||day>last){week.addView(new View(this),new LinearLayout.LayoutParams(0,dp(48),1));continue;}
            LocalDate civil=memoryMonth.atDay(day);
            int count=dates.containsKey(civil)?dates.get(civil).size():0;
            boolean selected=civil.equals(memoryDay),isToday=civil.equals(today);
            LinearLayout tile=column();tile.setGravity(Gravity.CENTER);
            touch(tile,selected?soft:paper,12);
            tile.setFocusable(true);tile.setSelected(selected);
            String dayLabel=civil.format(DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.LONG).withLocale(memoryLocale()));
            tile.setContentDescription(count==0?dayLabel:tf("%1$s · %2$s 次约会",dayLabel,digits.format(count)));
            TextView numeral=label(digits.format(day),15,selected||isToday?accent:ink,selected||isToday);
            numeral.setGravity(Gravity.CENTER);numeral.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            tile.addView(numeral,-1,dp(26));
            View dot=new View(this);dot.setBackground(round(count>0?accent:Color.TRANSPARENT,4));
            tile.addView(dot,new LinearLayout.LayoutParams(dp(5),dp(5)));
            week.addView(tile,new LinearLayout.LayoutParams(0,dp(48),1));
            tile.setOnClickListener(v->{v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);memoryDay=civil;redraw();});
        }
        if(!today.equals(memoryDay))action(content,t("回到今天"),()->{memoryMonth=YearMonth.from(today);memoryDay=today;redraw();},false);
        section(content,memoryDay.format(DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.LONG).withLocale(memoryLocale())));
        List<JSONObject> selected=dates.get(memoryDay);
        if(selected==null)hint(content,t("这一天还没有记录。"));
        else for(JSONObject event:selected)showDateRow(content,event);
    }
    private void changeMemoryMonth(int offset){
        memoryMonth=memoryMonth.plusMonths(offset);
        memoryDay=memoryMonth.atDay(1);redraw();
    }

    private void memoryAlbum(){
        Map<YearMonth,List<String>> albums=MemoryInsights.album(model,zone,System.currentTimeMillis());
        if(albums.isEmpty()){
            memoryEmpty(content,R.drawable.tab_memories,t("这里暂时没有照片"),t("约会、礼物和已开启日记的照片会在这里按月排列。"),t("记录约会"),()->dateEditor(null));
            return;
        }
        int group=0;
        for(Map.Entry<YearMonth,List<String>> album:albums.entrySet()){
            if(group++>=visibleMemoryMonths)break;
            List<String> ids=album.getValue();YearMonth month=album.getKey();
            section(content,month==null?t("未标日期的照片"):memoryMonthLabel(month));
            int shown=Math.min(ids.size(),photoMonthLimits.getOrDefault(month,60));
            for(int at=0;at<shown;at+=3){
                LinearLayout strip=row();
                for(int col=0;col<3;col++){
                    int index=at+col;
                    LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-2,1);
                    p.setMargins(dp(2),dp(2),dp(2),dp(2));
                    if(index>=shown){strip.addView(new View(this),p);continue;}
                    ImageView tile=photoTile(ids.get(index),index,true);
                    tile.setOnClickListener(v->showPhotos(ids,index));
                    strip.addView(tile,p);
                }
                content.addView(strip,-1,-2);
            }
            if(shown<ids.size())action(content,t("显示本组更多照片"),()->{photoMonthLimits.put(month,shown+60);redraw();},false);
        }
        if(albums.size()>visibleMemoryMonths)action(content,t("显示更早的月份"),()->{visibleMemoryMonths+=8;redraw();},false);
    }
    private final Map<YearMonth,Integer> photoMonthLimits=new HashMap<>();
    private JSONArray recentDatePhotos(int maximum){return MemoryInsights.recentDatePhotos(model,maximum);}
    private void showDateRow(LinearLayout target,JSONObject event) {
        String place=model.placeLabel(str(event,"place"));
        LinearLayout container=card(target,paper),line=row();
        line.setMinimumHeight(dp(48));
        String title=str(event,"title");
        String sub=dateRange(event)+(place.isEmpty()?"":" · "+place);
        int rating=event.optInt("rating",0);
        if(rating>=1&&rating<=5)sub+=" · "+rating+"/5";
        JSONArray images=array(event,"photos");
        if(images.length()>0){
            ImageView cover=photoTile(images.optString(0),0,false);
            cover.setContentDescription(null);cover.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(dp(54),dp(54));p.setMarginEnd(dp(12));
            line.addView(cover,p);
        }else{
            ImageView icon=new ImageView(this); icon.setImageResource(R.drawable.tab_memories);
            icon.setScaleType(ImageView.ScaleType.CENTER);icon.setColorFilter(accent);
            icon.setBackground(round(soft,8));
            icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(dp(30),dp(30));p.setMarginEnd(dp(12));
            line.addView(icon,p);
        }
        LinearLayout text=column();text.addView(label(title,16,ink,true));text.addView(label(sub,13,muted,false));
        line.addView(text,new LinearLayout.LayoutParams(0,-2,1));
        ImageView chevron=new ImageView(this);chevron.setImageResource(R.drawable.ic_memory_next);chevron.setColorFilter(muted);
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        line.addView(chevron,new LinearLayout.LayoutParams(dp(18),dp(18)));
        container.addView(line,-1,-2);
        touch(container,paper,18);
        container.setFocusable(true);
        container.setOnClickListener(v->dateDetail(event));
    }
    private String dateRange(JSONObject event) {
        long start=time(event,"when"), end=time(event,"dateEnd");
        if(end<=start)return stamp(start);
        java.time.ZonedDateTime a=Instant.ofEpochMilli(start).atZone(zone), b=Instant.ofEpochMilli(end).atZone(zone);
        DateTimeFormatter clock=DateTimeFormatter.ofPattern("HH:mm");
        if(a.toLocalDate().equals(b.toLocalDate()))
            return date(start)+" "+clock.format(a)+" – "+clock.format(b);
        return date(start)+" "+clock.format(a)+" – "+date(end)+" "+clock.format(b);
    }
    private void openDateByID(String id) { openDateByID(id,null); }
    private void openDateByID(String id,Runnable back) {
        if(model==null)return;
        JSONObject item=model.get("dates",id);
        if(item!=null)dateDetail(item,back);
    }
    private void dateEditor(JSONObject current) {
        LinearLayout ui=dialogBody();
        EditText title=field(ui,t("约会标题"),str(current,"title"),false);
        long originalStart=current==null?System.currentTimeMillis():time(current,"when");
        long originalEnd=time(current,"dateEnd");
        When when=new When(ui,t("开始时间"),originalStart,true);
        When end=new When(ui,t("结束时间"),originalEnd>originalStart?originalEnd:originalStart+3_600_000L,true);
        boolean[] endChosen={originalEnd>originalStart};
        end.onChange=t->endChosen[0]=true;
        when.onChange=t->{if(!endChosen[0] || end.value<=t){end.value=t+3_600_000L;end.refresh();endChosen[0]=false;}};
        Switch remind=new Switch(this);
        remind.setText(t("约会结束后提醒记录开支"));remind.setChecked(current==null||current.optBoolean("expenseReminder"));
        remind.setMinHeight(dp(48));ui.addView(remind,-1,-2);
        hint(ui,t("只在还没记开支时提醒。需要系统通知权限，省电模式可能延迟。"));
        PlaceChoice place=new PlaceChoice(ui,str(current,"place"));
        Spinner kind=select(ui,t("类别"),new String[]{"其他","吃饭","看电影","逛街","散步","旅游","运动","居家"},str(current,"kind"));
        section(ui,t("约会开支"));
        if(current!=null) {
            showMoney(ui,model.totals(str(current,"id"),null));
            if(!str(current,"cost").isEmpty()) hint(ui,t("旧版金额已计入合计，不用再录一次。"));
        }
        Switch include=new Switch(this);
        include.setText(t("同时记录一笔开支")); include.setMinHeight(dp(48)); ui.addView(include,-1,-2);
        LinearLayout expenseFields=column();
        ui.addView(expenseFields,-1,-2); expenseFields.setVisibility(View.GONE);
        EditText expenseTitle=field(expenseFields,t("项目"), "",false);
        EditText expenseAmount=moneyField(expenseFields,t("金额"),"");
        EditText expenseCurrency=field(expenseFields,t("币种，例如 CNY、USD、JPY"),defaultCurrency(),false);
        Spinner expenseKind=select(expenseFields,t("类别"),EXPENSE_CATEGORIES,"餐饮");
        include.setOnCheckedChangeListener((button,shown)->expenseFields.setVisibility(shown?View.VISIBLE:View.GONE));
        hint(ui,t("更多开支可在约会详情逐笔添加和修改。"));
        EditText activity=field(ui,t("活动安排（复制到日历）"),str(current,"calendarActivity"),true);
        EditText story=field(ui,t("故事 / 私人备注（不复制到日历）"),str(current,"story"),true);
        EditText highlight=field(ui,t("最想记住的事"),str(current,"highlight"),true);
        Spinner rating=select(ui,t("心情评分"),new String[]{"0","1","2","3","4","5"},str(current,"rating"));
        final String[] saved={""};
        form(current==null?t("记录约会"):t("编辑约会"),ui,()->{
            if(when.value==0||when.value>System.currentTimeMillis()+60000)throw new IllegalArgumentException("未来约会请先记录为计划。");
            if(end.value<=when.value)throw new IllegalArgumentException("结束时间必须晚于开始时间。");
            JSONObject item=cloned(current);put(item,"title",required(title,"标题"));put(item,"when",when.value);
            put(item,"dateEnd",end.value);put(item,"expenseReminder",remind.isChecked());
            put(item,"kind",choice(kind));put(item,"calendarActivity",text(activity));put(item,"story",text(story));put(item,"highlight",text(highlight));
            put(item,"rating",Integer.parseInt(choice(rating)));
            if(!item.has("photos")) put(item,"photos",new JSONArray());
            JSONObject expense=include.isChecked()?object("id",id(),"kind","约会",
                    "dateID",str(item,"id"),"title",required(expenseTitle,"开支项目"),
                    "currency",currencyCode(expenseCurrency),"amount",positiveAmount(expenseAmount),
                    "date",when.value,"category",choice(expenseKind)):null;
            commit(d->{
                String p=place.chosen(d);if(p.isEmpty())throw new IllegalArgumentException("请选择或输入地点。");
                put(item,"place",p);d.save("dates",item);
                if(expense!=null)d.save("expensesV2",expense);
                d.useVersion3();
            });
            saved[0]=str(item,"id");
        },()->{
            openDateByID(saved[0]);
            if(remind.isChecked() && model.isExpenseReminderEligible(model.get("dates",saved[0])))
                requestReminderPermission();
        });
    }
    private void dateDetail(JSONObject event) { dateDetail(event,null); }
    private void dateDetail(JSONObject event,Runnable back) {
        String id=str(event,"id");
        detail(str(event,"title"),(ui,dialog)->{
            boolean archived=model.archived();
            hint(ui,dateRange(event)+" · "+model.placeLabel(str(event,"place")));
            hint(ui,nice(str(event,"kind"),"其他")+(event.optInt("rating")>0?" · "+tf("心情 %1$d/5",event.optInt("rating")):""));
            for(String key:new String[]{"calendarActivity","story","highlight"})if(!str(event,key).isEmpty())entry(ui,
                key.equals("calendarActivity")?t("活动安排"):key.equals("story")?t("故事"):t("想记住的事"),str(event,key),null);
            if(archived)gallery(ui,array(event,"photos"));
            else photoTools(ui,dialog,"dates",id,array(event,"photos"));
            section(ui,t("约会开支"));
            boolean noExpense=event.optBoolean("noExpense");
            if(noExpense)hint(ui,t("本次无开支"));
            else showMoney(ui,model.totals(id,null));
            if(!str(event,"cost").isEmpty()) hint(ui,tf("旧版金额：%1$s %2$s（已计入合计）",str(event,"currency"),str(event,"cost")));
            for(JSONObject e:model.order("expensesV2","date",false)) if(id.equals(str(e,"dateID")))
                entry(ui,str(e,"title"),nice(str(e,"category"),"其他")+" · "+moneyText(e),
                        archived?null:()->editFrom(dialog,()->expenseEditor(e,"约会",id,back)));
            if(archived)return;
            action(ui,t("记一笔开支"),()->editFrom(dialog,()->expenseEditor(null,"约会",id,back)),true);
            if(noExpense || (!model.hasDateExpense(event) && dateFinish(event)>0 && dateFinish(event)<=System.currentTimeMillis())) {
                action(ui,noExpense?t("撤销无开支标记"):t("本次无开支"),()->{
                    try {
                        commit(d->d.setDateNoExpense(id,!noExpense,System.currentTimeMillis()));
                        afterDurable(()->{dialog.dismiss();if(back==null)openDateByID(id);else back.run();});
                    }catch(Exception e){error(message(e));}
                },false);
            }
            long duration=time(event,"dateEnd")>time(event,"when")?time(event,"dateEnd")-time(event,"when"):3600000L;
            action(ui,t("添加到系统日历"),()->calendar(event,duration),false);
            hint(ui,t("打开系统日历后由你确认。只预填标题、时间、地点和活动安排，不复制手帐故事与照片。"));
            action(ui,t("本机足迹采样"),()->editFrom(dialog,()->launchFootprint(id)),false);
            action(ui,t("编辑约会"),()->editFrom(dialog,()->dateEditor(event)),false);
            if(back!=null)action(ui,t("返回待补开支"),()->{dialog.dismiss();back.run();},false);
            action(ui,t("删除这次约会"),()->confirm(t("删除约会？"),t("会一并删除属于这次约会的支出。"),()->{
                dialog.dismiss(); attempt(d->d.remove("dates",id));
            }),false);
        });
    }
    private void stats(){renderStats(content);}
    private void statsView(){detail(t("约会统计"),(ui,dialog)->renderStats(ui));}
    private void renderStats(LinearLayout target){
        long now=System.currentTimeMillis();
        MemoryInsights.Stats s=new MemoryInsights.Stats(model,now,zone,memoryLocale());
        java.text.NumberFormat ints=java.text.NumberFormat.getIntegerInstance(memoryLocale());
        java.text.NumberFormat decimal=java.text.NumberFormat.getNumberInstance(memoryLocale());
        decimal.setMaximumFractionDigits(1);
        LinearLayout overview=card(target,paper);
        overview.addView(label(t("累计约会"),15,accent,true));
        overview.addView(label(ints.format(s.total),38,ink,true));
        hint(overview,tf("一起去过 %1$s 个不同地点",ints.format(model.visited())));
        section(target,t("约会趋势"));
        metricStat(target,t("本周约会"),ints.format(s.week));metricStat(target,t("本月约会"),ints.format(s.month));
        metricStat(target,t("本年约会"),ints.format(s.year));metricStat(target,t("月均约会"),decimal.format(s.monthlyAverage));
        if(s.total>0){
            metricStat(target,t("第一次约会"),date(s.first));metricStat(target,t("最近一次约会"),date(s.last));
            metricStat(target,t("最常见类型"),s.commonKind.isEmpty()?t("未分类"):t(s.commonKind));
            metricStat(target,t("最常去的地点"),s.commonPlace.isEmpty()?t("未记录地点"):s.commonPlace);
        }
        section(target,t("近 12 个月约会"));
        LinearLayout chart=card(target,paper), plot=row();
        plot.setGravity(Gravity.BOTTOM);
        int maximum=1;
        for(int bar:s.months)maximum=Math.max(maximum,bar);
        YearMonth last=YearMonth.from(MemoryInsights.day(now,zone));
        for(int i=0;i<s.months.length;i++){
            int count=s.months[i];
            YearMonth month=last.minusMonths(11-i);
            LinearLayout column=column();column.setGravity(Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
            column.setContentDescription(tf("%1$s · %2$s 次约会",memoryMonthLabel(month),ints.format(count)));
            column.setFocusable(true);
            TextView value=label(count>0?ints.format(count):"",9,muted,false);
            value.setGravity(Gravity.CENTER);value.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            column.addView(value,-1,dp(19));
            View bar=new View(this);bar.setBackground(round(count>0?accent:soft,4));
            column.addView(bar,new LinearLayout.LayoutParams(dp(10),dp(Math.max(2,Math.round(82f*count/maximum)))));
            TextView mark=label(ints.format(month.getMonthValue()),9,muted,false);
            mark.setGravity(Gravity.CENTER);mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            column.addView(mark,-1,dp(20));
            plot.addView(column,new LinearLayout.LayoutParams(0,-2,1));
        }
        chart.addView(plot,-1,dp(128));
        hint(chart,memoryMonthLabel(last.minusMonths(11))+" – "+memoryMonthLabel(last));
        if(s.total==0)hint(chart,t("记录约会后，这里会自动统计。"));
        int rated=0;for(int count:s.ratings)rated+=count;
        if(rated>0){
            section(target,t("心情分布"));LinearLayout ratings=card(target,paper);
            for(int i=4;i>=0;i--){
                LinearLayout line=row();TextView score=label((i+1)+"/5",13,muted,false);
                line.addView(score,new LinearLayout.LayoutParams(dp(44),dp(34)));
                LinearLayout meter=row();meter.setBackground(round(soft,4));
                View fill=new View(this);fill.setBackground(round(accent,4));
                if(s.ratings[i]>0)meter.addView(fill,new LinearLayout.LayoutParams(0,dp(7),s.ratings[i]));
                if(s.ratings[i]<rated)meter.addView(new View(this),new LinearLayout.LayoutParams(0,dp(7),rated-s.ratings[i]));
                line.addView(meter,new LinearLayout.LayoutParams(0,dp(7),1));
                TextView count=label(ints.format(s.ratings[i]),13,ink,false);count.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
                line.addView(count,new LinearLayout.LayoutParams(dp(36),dp(34)));ratings.addView(line,-1,-2);
            }
        }
    }
    private void metricStat(LinearLayout target,String title,String value){
        LinearLayout tile=card(target,paper), line=row();
        line.addView(label(title,14,muted,false),new LinearLayout.LayoutParams(0,-2,1));
        TextView main=label(value,16,ink,true);main.setGravity(Gravity.END);
        line.addView(main,new LinearLayout.LayoutParams(0,-2,1));tile.addView(line,-1,-2);
    }
    private String footQuery="";
    private void places() {
        section(content,t("地点列表"));
        EditText search=new EditText(this);
        search.setSingleLine(true);search.setTextSize(15);search.setHint(t("搜索名称、城市或地址"));search.setText(footQuery);
        search.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        search.setPadding(dp(14),dp(9),dp(14),dp(9));
        search.setBackground(round(paper,14));search.setMinHeight(dp(48));
        search.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_search,0,0,0);
        search.setCompoundDrawableTintList(ColorStateList.valueOf(muted));search.setCompoundDrawablePadding(dp(9));
        content.addView(search,-1,-2);gap(content,8);
        LinearLayout results=column();content.addView(results,-1,-2);
        Map<String,List<JSONObject>> visits=PlanFootprints.visits(model.order("dates","when",false));
        List<JSONObject> sorted=model.list("places");
        sorted.sort(Comparator.comparingInt((JSONObject p)->visitCount(visits,str(p,"id"))).reversed());
        Runnable render=()->{
            results.removeAllViews();
            if(sorted.isEmpty()){
                emptyState(results,R.drawable.tab_places,t("还没有地点"),t("从约会添加，或先记一个想去的地方。"),t("添加地点"),()->placeEditor(null));return;
            }
            int shown=0;
            for(JSONObject p:sorted){
                if(!PlanFootprints.matchesPlace(p,footQuery))continue;
                int count=visitCount(visits,str(p,"id"));
                String placeInfo=nice(str(p,"streetAddress"),str(p,"city"));
                String caption=(placeInfo.isEmpty()?"":placeInfo+" · ")+tf("到访 %d 次",count);
                entry(results,str(p,"name"),caption,R.drawable.tab_places,()->placeDetail(p));shown++;
            }
            if(shown==0)emptyState(results,R.drawable.ic_search,t("没有匹配地点"),t("试试名称、城市、地址或分类。"),t("清除筛选"),()->search.setText(""));
        };
        search.addTextChangedListener(new android.text.TextWatcher(){
            @Override public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            @Override public void onTextChanged(CharSequence s,int start,int before,int count){footQuery=s.toString().trim();render.run();}
            @Override public void afterTextChanged(android.text.Editable value){}
        });
        render.run();
    }
    private int visitCount(Map<String,List<JSONObject>> visits,String id){
        List<JSONObject> records=visits.get(id);return records==null?0:records.size();
    }
    private void placeDetail(JSONObject place) {
        String ref=str(place,"id");
        detail(str(place,"name"),(ui,dialog)->{
            hint(ui,model.placeLabel(ref)); if(!str(place,"note").isEmpty())hint(ui,str(place,"note"));
            action(ui,t("在地图 App 查看"),()->openMap(model.placeLabel(ref),place),false);
            section(ui,t("关联约会"));
            List<JSONObject> visits=new ArrayList<>();
            for(JSONObject x:model.order("dates","when",false))if(ref.equals(str(x,"place")))visits.add(x);
            if(!visits.isEmpty()){
                hint(ui,tf("首访 %1$s · 最近 %2$s",date(time(visits.get(visits.size()-1),"when")),date(time(visits.get(0),"when"))));
                JSONArray photos=PlanFootprints.photosForVisits(visits,64);
                if(photos.length()>0){section(ui,t("地点照片"));gallery(ui,photos);}
                section(ui,t("历史约会"));
            }else hint(ui,t("还没有关联约会。"));
            for(JSONObject e:visits)entry(ui,str(e,"title"),stamp(time(e,"when")),R.drawable.tab_plans,()->dateDetail(e));
            action(ui,t("编辑地点"),()->editFrom(dialog,()->placeEditor(place)),false);
            if(PlaceActions.unlinked(model,ref))action(ui,t("删除地点"),()->confirm(t("删除地点？"),t("只有没有关联约会、计划或想去记录的地点才可删除。"),()->{
                try{commit(d->{if(!PlaceActions.unlinked(d,ref))throw new IllegalArgumentException("地点仍有记录关联。");d.remove("places",ref);});
                    afterDurable(dialog::dismiss);}catch(Exception e){error(message(e));}
            }),false);
            List<JSONObject> others=model.list("places"); others.removeIf(p->ref.equals(str(p,"id")));
            if(!others.isEmpty())action(ui,t("合并到已有地点"),()->{
                String[] names=others.stream().map(p->model.placeLabel(str(p,"id"))).toArray(String[]::new);
                chooseSheet(t("保留哪个地点？"),names,-1,k->
                    confirm(t("合并地点？"),t("约会和计划仍会保留，关联移动到所选地点。"),()->{
                        dialog.dismiss();attempt(x->x.mergePlace(ref,str(others.get(k),"id")));
                    }));
            },false);
        });
    }
    private void placeEditor(JSONObject current) {
        LinearLayout ui=dialogBody(); EditText name=field(ui,t("地点名称"),str(current,"name"),false);
        EditText city=field(ui,t("城市"),str(current,"city"),false);
        EditText street=field(ui,t("地址（可选）"),str(current,"streetAddress"),false);
        String priorCategory=nice(str(current,"category"),"其他");
        List<String> locationCategories=new ArrayList<>(Arrays.asList(PLACE_CATEGORIES));
        if(!locationCategories.contains(priorCategory))locationCategories.add(priorCategory);
        Spinner category=select(ui,t("类型"),locationCategories.toArray(new String[0]),priorCategory);
        EditText note=field(ui,t("备注"),str(current,"note"),true);
        Double[] c={current==null?null:current.optDouble("latitude"),current==null?null:current.optDouble("longitude")};
        if(c[0]==null||c[1]==null||!PlaceActions.validPoint(c[0],c[1])){c[0]=null;c[1]=null;}
        final String[] checked={text(street)};
        action(ui,t("从搜索结果选地址"),()->locationSearch(ui,a->{
            String full=a.getMaxAddressLineIndex()>=0?a.getAddressLine(0):"";
            street.setText(full);checked[0]=text(street);if(text(name).isEmpty())name.setText(nice(a.getFeatureName()==null?"":a.getFeatureName(),text(street)));
            if(a.getLocality()!=null)city.setText(a.getLocality());
            c[0]=a.hasLatitude()?Double.valueOf(a.getLatitude()):null;
            c[1]=a.hasLongitude()?Double.valueOf(a.getLongitude()):null;
        }),false);
        form(current==null?t("新地点"):t("编辑地点"),ui,()->{
            JSONObject q=cloned(current); put(q,"name",required(name,"名称"));put(q,"city",text(city));put(q,"streetAddress",text(street));put(q,"note",text(note));put(q,"category",choice(category));
            put(q,"latitude",text(street).equals(checked[0])?c[0]:null);put(q,"longitude",text(street).equals(checked[0])?c[1]:null);
            commit(x->x.save("places",q));
        });
    }


    private LocalDate planFrom,planThrough;
    private String wishCategory="",wishQuery="",goalCategory="";
    private static final String[] PLACE_CATEGORIES={"餐厅","咖啡馆","公园","影院","景点","商场","城市","其他"};
    private static final String[] PLAN_DURATIONS={"15","30","45","60","75","90","105","120","135","150","165","180","195","210",
        "225","240","255","270","285","300","315","330","345","360","375","390","405","420","435","450","465","480"};

    private void openPlanEditorForCurrentMode(){
        switch(planMode){
            case 0:planEditor(null);break;
            case 1:wishEditor(null);break;
            case 2:goalEditor(null);break;
            default:todoEditor(null);break;
        }
    }
    private void plans() {
        segments(content,new String[]{"约会","想去","愿望","待办"},planMode,n->{planMode=n;refreshSection();});
        if(planMode==0) {
            action(content,t("批量安排约会"),()->planEditor(null,true),false);
            if(planFrom!=null||planThrough!=null){
                entry(content,t("筛选日期"), (planFrom==null?t("不限"):civilDay(planFrom))+" · "+
                    (planThrough==null?t("不限"):civilDay(planThrough)),R.drawable.ic_clock,this::editPlanRange);
                action(content,t("清除日期筛选"),()->{planFrom=null;planThrough=null;redraw();},false);
            }else entry(content,t("筛选日期"),t("查看指定起止日期内的计划"),R.drawable.ic_clock,this::editPlanRange);
            List<JSONObject> upcoming=new ArrayList<>(),past=new ArrayList<>();
            long now=System.currentTimeMillis();
            for(JSONObject item:model.order("plans","when",true)){
                long time=time(item,"when");
                if(!PlanFootprints.within(time,planFrom,planThrough,zone))continue;
                (time>=now&&!PlanFootprints.inactive(item)?upcoming:past).add(item);
            }
            if(!upcoming.isEmpty()){section(content,t("即将到来"));for(JSONObject item:upcoming)planRow(item);}
            if(!past.isEmpty()){section(content,t("过去与已完成"));Collections.reverse(past);for(JSONObject item:past)planRow(item);}
            if(upcoming.isEmpty()&&past.isEmpty())emptyState(content,R.drawable.tab_plans,t("没有计划"),t("安排以后的约会、旅行和活动。"),t("安排约会"),()->planEditor(null));
        }else if(planMode==1){
            wishChecklist();
        }else if(planMode==2) {
            List<JSONObject> goals=model.list("goals");
            List<String> tags=new ArrayList<>();
            for(JSONObject g:goals)tags.add(str(g,"category"));
            planCategoryPicker(content,tags,goalCategory,value->{goalCategory=value;redraw();});
            List<JSONObject> active=new ArrayList<>(),done=new ArrayList<>();
            for(JSONObject goal:goals){
                if(!goalCategory.isEmpty()&&!goalCategory.equals(str(goal,"category").trim()))continue;
                ("已完成".equals(str(goal,"state"))?done:active).add(goal);
            }
            Comparator<JSONObject> byPriority=Comparator.comparingInt(x->"高".equals(str(x,"priority"))?0:"低".equals(str(x,"priority"))?2:1);
            active.sort(byPriority);done.sort(byPriority);
            if(!active.isEmpty()){section(content,t("进行中的愿望"));for(JSONObject item:active)goalRow(item);}
            if(!done.isEmpty()){section(content,t("已完成"));for(JSONObject item:done)goalRow(item);}
            if(active.isEmpty()&&done.isEmpty())
                emptyState(content,R.drawable.ic_star,t("没有共同愿望"),t("记录一件你们想一起完成的事。"),t("新增愿望"),()->goalEditor(null));
        }else{
            List<JSONObject> items=model.order("todosV2","due",true),pending=new ArrayList<>(),done=new ArrayList<>();
            for(JSONObject item:items)(item.optBoolean("done")?done:pending).add(item);
            if(!pending.isEmpty()){section(content,t("待完成"));for(JSONObject item:pending)todoRow(item);}
            if(!done.isEmpty()){section(content,t("已完成"));for(JSONObject item:done)todoRow(item);}
            if(items.isEmpty())emptyState(content,R.drawable.ic_check,t("还没有待办"),t("设置时间后，手帐可以在本机提醒你。"),t("新增待办"),()->todoEditor(null));
        }
    }
    private void wishChecklist(){
        List<JSONObject> wishes=model.list("wishes");
        if(wishes.isEmpty()){
            wishCategory="";wishQuery="";
            emptyState(content,R.drawable.tab_places,t("没有想去地点"),t("先收藏想打卡的餐厅、咖啡馆或景点，不用先定日期。"),
                t("添加想去地点"),()->wishEditor(null));
            return;
        }
        action(content,"＋ "+t("添加想去地点"),()->wishEditor(null),true);
        int visited=0;
        List<String> tags=new ArrayList<>();
        for(JSONObject wish:wishes){
            if(wish.optBoolean("done"))visited++;
            tags.add(PlanFootprints.category(model,wish));
        }
        hint(content,tf("%1$d 个待打卡 · %2$d 个已去过",wishes.size()-visited,visited));
        EditText search=field(content,t("搜索想去地点"),wishQuery,false);
        planCategoryPicker(content,tags,wishCategory,value->{wishCategory=value;redraw();});
        LinearLayout results=column();content.addView(results,-1,-2);
        Map<String,JSONObject> placesById=new HashMap<>();
        for(JSONObject place:model.list("places"))placesById.put(str(place,"id"),place);
        Runnable render=()->{
            results.removeAllViews();
            List<JSONObject> pending=new ArrayList<>(),visitedWishes=new ArrayList<>();
            for(int i=0;i<wishes.size();i++){
                JSONObject item=wishes.get(i);
                if(!wishCategory.isEmpty()&&!wishCategory.equals(tags.get(i)))continue;
                if(!PlanFootprints.matchesWish(placesById.get(str(item,"place")),item,wishQuery))continue;
                (item.optBoolean("done")?visitedWishes:pending).add(item);
            }
            if(!pending.isEmpty()){
                action(results,t("随机挑一个"),()->drawWish(pending),false);
                section(results,t("待打卡"));for(JSONObject item:pending)wishRow(results,item);
            }
            if(!visitedWishes.isEmpty()){
                section(results,t("已去过"));for(JSONObject item:visitedWishes)wishRow(results,item);
            }
            if(pending.isEmpty()&&visitedWishes.isEmpty())
                emptyState(results,R.drawable.ic_search,t("没有匹配地点"),t("试试名称、城市、地址或分类。"),t("清除筛选"),()->{
                    wishCategory="";wishQuery="";redraw();
                });
        };
        search.addTextChangedListener(new android.text.TextWatcher(){
            @Override public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            @Override public void onTextChanged(CharSequence s,int start,int before,int count){wishQuery=s.toString().trim();render.run();}
            @Override public void afterTextChanged(android.text.Editable value){}
        });
        render.run();
    }
    private void planCategoryPicker(LinearLayout owner,List<String> raw,String selected,java.util.function.Consumer<String> change){
        List<String> categories=PlanFootprints.categories(raw);
        if(categories.isEmpty()&&selected.isEmpty())return;
        entry(owner,t("分类筛选"),selected.isEmpty()?t("全部分类"):t(selected),R.drawable.ic_search,()->detail(t("分类筛选"),(ui,dialog)->{
            entry(ui,t("全部分类"),"",()->{dialog.dismiss();change.accept("");});
            for(String category:categories)
                entry(ui,t(category),"",()->{dialog.dismiss();change.accept(category);});
        }));
    }
    private void editPlanRange(){
        LinearLayout ui=dialogBody();
        When from=new When(ui,t("起始日期（可选）"),planFrom);
        When through=new When(ui,t("结束日期（可选）"),planThrough);
        action(ui,t("不限起始日期"),()->{from.localDate=null;from.refresh();},false);
        action(ui,t("不限结束日期"),()->{through.localDate=null;through.refresh();},false);
        form(t("筛选日期"),ui,()->{
            if(from.localDate!=null&&through.localDate!=null&&through.localDate.isBefore(from.localDate))
                throw new IllegalArgumentException("结束日期不能早于起始日期。");
            planFrom=from.localDate;planThrough=through.localDate;
        },this::redraw);
    }
    private void planRow(JSONObject item){
        String place=model.placeLabel(str(item,"place"));
        entry(content,str(item,"title"),stamp(time(item,"when"))+" · "+t(nice(str(item,"state"),"待安排"))
            +(place.isEmpty()?"":" · "+place),R.drawable.tab_plans,()->planDetail(item));
    }
    private void wishRow(LinearLayout owner,JSONObject item){
        String place=model.placeLabel(str(item,"place"));
        entry(owner,nice(place,t("想去地点")),t(PlanFootprints.category(model,item))+" · "+t(nice(str(item,"priority"),"普通")),
            R.drawable.tab_places,()->wishDetail(item));
    }
    private void drawWish(List<JSONObject> candidates){
        if(candidates.isEmpty())return;
        java.util.Random random=new java.util.Random();
        int[] current={-1};
        final android.app.Dialog[] sheet={null};
        LinearLayout body=dialogBody();
        Runnable draw=()->{
            int selected;
            if(candidates.size()>1&&current[0]>=0){
                selected=random.nextInt(candidates.size()-1);
                if(selected>=current[0])selected++;
            }else selected=random.nextInt(candidates.size());
            current[0]=selected;
            JSONObject picked=candidates.get(selected);
            String name=nice(model.placeLabel(str(picked,"place")),t("想去地点"));
            body.removeAllViews();
            entry(body,name,t(PlanFootprints.category(model,picked)),R.drawable.tab_places,null);
            action(body,t("查看地点"),()->{if(sheet[0]!=null)sheet[0].dismiss();wishDetail(picked);},true);
        };
        if(candidates.size()>1){
            Runnable drawResult=draw;
            LinearLayout root=dialogBody();root.addView(body,-1,-2);
            action(root,t("再抽一次"),drawResult,false);
            draw.run();sheet[0]=showSheet(t("随机挑一个"),root);
        }else{draw.run();sheet[0]=showSheet(t("随机挑一个"),body);}
    }
    private String subtaskProgress(JSONObject item){
        JSONArray tasks=array(item,"tasks");return tasks.length()==0?"":PlanFootprints.doneTasks(tasks)+" / "+tasks.length();
    }
    private void goalRow(JSONObject item){
        String progress=subtaskProgress(item),category=str(item,"category");
        entry(content,str(item,"title"),t(nice(str(item,"state"),"未完成"))+" · "+t(nice(str(item,"priority"),"普通"))
            +(category.isEmpty()?"":" · "+category)+(progress.isEmpty()?"":" · "+progress),R.drawable.ic_star,()->goalDetail(item));
    }
    private void todoRow(JSONObject item){
        String id=str(item,"id");boolean done=item.optBoolean("done");
        LinearLayout tile=card(content,paper),row=row();tile.addView(row,-1,-2);
        android.widget.CheckBox check=new android.widget.CheckBox(this);
        check.setChecked(done);check.setButtonTintList(ColorStateList.valueOf(accent));
        check.setMinimumWidth(dp(48));check.setMinimumHeight(dp(48));
        check.setContentDescription(t(done?"恢复为待办":"标记完成"));
        row.addView(check,dp(48),dp(48));
        LinearLayout texts=column();texts.setMinimumHeight(dp(48));texts.setGravity(Gravity.CENTER_VERTICAL);
        TextView title=label(str(item,"title"),16,ink,true);
        if(done)title.setPaintFlags(title.getPaintFlags()|android.graphics.Paint.STRIKE_THRU_TEXT_FLAG);
        texts.addView(title);
        if(time(item,"due")>0)texts.addView(label(stamp(time(item,"due")),13,muted,false));
        row.addView(texts,new LinearLayout.LayoutParams(0,-2,1));
        ImageView chevron=new ImageView(this);chevron.setImageResource(R.drawable.ic_chevron);chevron.setColorFilter(muted);
        row.addView(chevron,dp(18),dp(18));
        touch(tile,paper,18);tile.setFocusable(true);tile.setOnClickListener(view->todoDetail(item));
        check.setOnClickListener(view->{
            boolean newValue=check.isChecked();
            check.setEnabled(false);
            Runnable reset=()->{
                check.setEnabled(true);check.setChecked(done);
                title.animate().cancel();title.setAlpha(1);title.setPaintFlags(done?title.getPaintFlags()|android.graphics.Paint.STRIKE_THRU_TEXT_FLAG:
                    title.getPaintFlags()&~android.graphics.Paint.STRIKE_THRU_TEXT_FLAG);
            };
            try{
                commit(d->{JSONObject saved=d.get("todosV2",id);if(saved==null)throw new IllegalArgumentException("找不到这项待办。");
                    put(saved,"done",newValue);},()->runOnUiThread(reset));
                haptic(check,true);
                title.animate().alpha(0.65f).setDuration(140).withEndAction(()->{
                    title.setPaintFlags(newValue?title.getPaintFlags()|android.graphics.Paint.STRIKE_THRU_TEXT_FLAG:
                        title.getPaintFlags()&~android.graphics.Paint.STRIKE_THRU_TEXT_FLAG);
                    title.animate().alpha(1f).setDuration(140).start();
                }).start();
            }catch(Exception failure){reset.run();error(message(failure));}
        });
    }
    private void planEditor(JSONObject current) { planEditor(current,false,()->{}); }
    private void planEditor(JSONObject current,boolean batch) { planEditor(current,batch,()->{}); }
    private void planEditor(JSONObject current,boolean batch,Runnable afterSaved) {
        planEditor(current,batch,afterSaved,str(current,"place"));
    }
    private void planEditor(JSONObject current,boolean batch,Runnable afterSaved,String placeId) {
        planEditor(current, batch, afterSaved, placeId, null, null);
    }
    private void planEditor(JSONObject current, boolean batch, Runnable afterSaved, String placeId,
                            PartnerAI.Options suggestion, String activityDraft) {
        String titleValue = suggestion != null ? suggestion.title()
            : current == null ? str(model.get("places",placeId),"name") : str(current,"title");
        LinearLayout ui=dialogBody(); EditText title=field(ui,t("计划标题"),titleValue,false);
        long firstDefault=java.time.ZonedDateTime.now(zone).plusDays(1).withSecond(0).withNano(0).toInstant().toEpochMilli();
        if (suggestion != null) firstDefault = suggestion.when;
        When when=new When(ui,t("开始时间"),current==null?firstDefault:time(current,"when"),true);
        Spinner duration=select(ui,t("约会时长（分钟）"),PLAN_DURATIONS,suggestion == null ? String.valueOf(PlanFootprints.duration(current)) : String.valueOf(suggestion.duration));
        PlaceChoice place=new PlaceChoice(ui,placeId);
        EditText activity=field(ui,t("具体活动（预填到日历）"),suggestion == null ? str(current,"calendarActivity") : activityDraft,true);
        EditText note=field(ui,t("私人备注"),str(current,"details"),true);
        Spinner count=batch?select(ui,t("重复次数（含第一次）"),new String[]{"2","3","4","5","6","8","10","12"},"4"):null;
        Spinner step=batch?select(ui,t("每隔几周"),new String[]{"1","2","3","4"},"1"):null;
        if(batch)hint(ui,t("按第一次的本地时间重复，已存在的同名同地点同时间计划会跳过。"));
        final int[] added={0};
        form(batch?t("批量安排约会"):current==null?t("新约会计划"):t("编辑计划"),ui,()->{
            String label=required(title,"标题");
            if(when.value<=0)throw new IllegalArgumentException("请先保存日期与时间。");
            if (suggestion != null && when.value <= System.currentTimeMillis()) throw new IllegalArgumentException("请选择未来的时间。");
            JSONObject item=cloned(current);put(item,"title",label);put(item,"when",when.value);
            put(item,"durationMinutes",Integer.parseInt(choice(duration)));
            put(item,"calendarActivity",text(activity));put(item,"details",text(note));
            if(!item.has("state") || "已取消".equals(str(item,"state")))put(item,"state","待安排");
            List<Long> times=batch?PlanFootprints.schedule(when.value,Integer.parseInt(choice(count)),Integer.parseInt(choice(step)),zone):null;
            commit(d->{
                String p=place.chosen(d);put(item,"place",p);
                if(!batch){d.save("plans",item);return;}
                List<JSONObject> existing=d.list("plans");
                for(long moment:times){
                    if(PlanFootprints.duplicatePlan(existing,label,p,moment))continue;
                    JSONObject next=new JSONObject(item.toString());put(next,"id",id());put(next,"when",moment);
                    d.save("plans",next);existing.add(next);added[0]++;
                }
                if(added[0]==0)throw new IllegalArgumentException("这些计划已经存在，没有新增。");
            });
        },()->{if(batch)toast(tf("已安排 %d 次约会。",added[0]));afterSaved.run();});
    }
    private void planDetail(JSONObject plan) {
        String id=str(plan,"id");
        detail(str(plan,"title"),(ui,dialog)->{
            hint(ui,stamp(time(plan,"when"))+" · "+model.placeLabel(str(plan,"place"))+" · "+str(plan,"state"));
            if(!str(plan,"calendarActivity").isEmpty())entry(ui,t("活动安排"),str(plan,"calendarActivity"),null);
            if(!str(plan,"details").isEmpty())entry(ui,t("私人备注"),str(plan,"details"),null);
            hint(ui,tf("约会时长 %d 分钟",PlanFootprints.duration(plan)));
            if(!"已取消".equals(str(plan,"state"))){
                action(ui,t("添加到系统日历"),()->calendar(plan,PlanFootprints.durationTime(plan)),false);
                hint(ui,t("由你在系统日历中确认；仅预填标题、时间、地点和活动安排。"));
            }
            action(ui,t("编辑或改期"),()->editFrom(dialog,()->planEditor(plan,false,()->{
                JSONObject saved=model.get("plans",id);
                if(saved!=null)planDetail(saved);
            })),false);
            if(!"已取消".equals(str(plan,"state")) && str(plan,"dateLink").isEmpty()) {
                action(ui,t("转成约会记录"),()->{dialog.dismiss();attempt(d->d.convert(id,System.currentTimeMillis()));},false);
                action(ui,t("标记取消"),()->confirm(t("取消这项计划？"),t("记录仍会保留。"),()->{dialog.dismiss();attempt(d->put(d.get("plans",id),"state","已取消"));}),false);
            }
            if(!str(plan,"dateLink").isEmpty())action(ui,t("查看约会回忆"),()->{
                JSONObject e=model.get("dates",str(plan,"dateLink"));if(e!=null)dateDetail(e);
            },false);
            action(ui,t("删除计划"),()->confirm(t("删除计划？"),t("不会删除已经生成的约会。"),()->{dialog.dismiss();attempt(d->d.remove("plans",id));}),false);
        });
    }
    private void wishEditor(JSONObject current) {
        LinearLayout ui=dialogBody(); PlaceChoice place=new PlaceChoice(ui,str(current,"place"),true);
        Spinner priority=select(ui,t("优先级"),new String[]{"普通","高","低"},str(current,"priority"));
        EditText note=field(ui,t("想去的理由或备注"),str(current,"note"),true);
        form(current==null?t("想去的新地点"):t("编辑想去地点"),ui,()->{
            JSONObject item=cloned(current);put(item,"priority",choice(priority));put(item,"note",text(note));
            if(current==null)put(item,"done",false);
            commit(d->{String p=place.chosen(d);if(p.isEmpty())throw new IllegalArgumentException("请填地点。");
                if(!p.equals(str(item,"place"))){
                    if(PlanFootprints.containsWishForPlace(d.list("wishes"),p))
                        throw new IllegalArgumentException("这个地点已在想去清单里。");
                    item.remove("dateLink");
                }
                put(item,"place",p);d.save("wishes",item);
            });
        });
    }
    private void wishDetail(JSONObject item) {
        String id=str(item,"id"),placeId=str(item,"place");
        String placeLabel=model.placeLabel(placeId);
        boolean done=item.optBoolean("done");
        detail(nice(placeLabel,t("想去地点")),(ui,dialog)->{
            hint(ui,(done?t("已去过"):t("待打卡"))+" · "+t(PlanFootprints.category(model,item)));
            if(!str(item,"note").isEmpty())hint(ui,str(item,"note"));
            if(!placeLabel.isEmpty()){
                action(ui,t("在此安排约会"),()->editFrom(dialog,()->planEditor(null,false,()->{},placeId)),true);
                action(ui,t("在地图 App 查看"),()->openMap(placeLabel,model.get("places",placeId)),false);
            }
            action(ui,done?t("设为想去"):t("标为去过"),()->{
                try{
                    commit(d->{
                        JSONObject w=d.get("wishes",id);
                        if(w==null)throw new IllegalArgumentException("找不到这条记录。");
                        put(w,"done",!done);
                        if(done)w.remove("dateLink");
                    });
                    afterDurable(dialog::dismiss);
                }catch(Exception e){error(message(e));}
            },false);
            photoTools(ui,dialog,"wishes",id,array(item,"photos"));
            action(ui,t("编辑"),()->editFrom(dialog,()->wishEditor(item)),false);
            action(ui,t("删除"),()->confirm(t("删除这条想去记录？"),t("地点和约会会保留。"),()->{dialog.dismiss();attempt(d->d.remove("wishes",id));}),false);
        });
    }
    private void goalEditor(JSONObject current) {
        LinearLayout ui=dialogBody();EditText title=field(ui,t("共同愿望"),str(current,"title"),false);
        EditText category=field(ui,t("分类"),nice(str(current,"category"),"生活"),false);
        Spinner state=select(ui,t("状态"),new String[]{"未完成","进行中","已完成"},str(current,"state"));
        Spinner priority=select(ui,t("优先级"),new String[]{"普通","高","低"},str(current,"priority"));
        When deadline=new When(ui,t("截止日（可选）"),time(current,"deadline"),false);
        action(ui,t("移除截止日"),()->{deadline.value=0;deadline.refresh();},false);
        EditText note=field(ui,t("备注或感想"),str(current,"notes"),true);
        StringBuilder tasks=new StringBuilder(); if(current!=null) {
            JSONArray prev=array(current,"tasks"); for(int i=0;i<prev.length();i++)if(prev.optJSONObject(i)!=null)tasks.append(str(prev.optJSONObject(i),"title")).append('\n');
        }
        EditText parts=field(ui,t("子任务（一行一个）"),tasks.toString(),true);
        form(t("共同愿望"),ui,()->{
            JSONObject x=cloned(current);put(x,"title",required(title,"愿望"));put(x,"category",text(category));put(x,"state",choice(state));put(x,"priority",choice(priority));
            put(x,"deadline",deadline.value==0?null:deadline.value); put(x,"notes",text(note));
            if("已完成".equals(choice(state))){if(time(x,"completedAt")==0)put(x,"completedAt",System.currentTimeMillis());}else x.remove("completedAt");
            put(x,"tasks",PlanFootprints.replaceTasks(array(x,"tasks"),text(parts)));
            commit(d->d.save("goals",x));
        });
    }
    private void goalDetail(JSONObject item) {
        String ref=str(item,"id");
        detail(str(item,"title"),(ui,dialog)->{
            hint(ui,t(nice(str(item,"state"),"未完成"))+" · "+t(nice(str(item,"priority"),"普通"))
                +(time(item,"deadline")<=0?"":" · "+tf("截止 %s",date(time(item,"deadline")))));hint(ui,str(item,"notes"));
            JSONArray tasks=array(item,"tasks");
            if(tasks.length()>0){
                section(ui,t("子任务"));
                TextView progressText=label(subtaskProgress(item),14,muted,true);ui.addView(progressText);
                android.widget.ProgressBar progress=new android.widget.ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
                progress.setMax(tasks.length());progress.setProgress(PlanFootprints.doneTasks(tasks));
                progress.setProgressTintList(ColorStateList.valueOf(accent));ui.addView(progress,-1,dp(15));
                for(int i=0;i<tasks.length();i++){
                    JSONObject task=tasks.optJSONObject(i);if(task==null)continue;String key=str(task,"id");
                    android.widget.CheckBox check=new android.widget.CheckBox(this);
                    check.setText(str(task,"title"));check.setChecked(task.optBoolean("done"));check.setTextColor(ink);
                    check.setButtonTintList(ColorStateList.valueOf(accent));check.setMinHeight(dp(48));ui.addView(check,-1,-2);
                    check.setOnClickListener(v->{
                        boolean checked=check.isChecked();check.setEnabled(false);
                        Runnable reset=()->{check.setEnabled(true);check.setChecked(!checked);};
                        try{
                            commit(d->{
                                JSONArray items=array(d.get("goals",ref),"tasks");
                                for(int j=0;j<items.length();j++)if(key.equals(str(items.optJSONObject(j),"id"))){
                                    put(items.optJSONObject(j),"done",checked);return;
                                }
                                throw new IllegalArgumentException("找不到这项子任务。");
                            },()->runOnUiThread(reset));
                            haptic(check,true);
                            afterDurable(()->{
                                JSONObject saved=model.get("goals",ref);progressText.setText(subtaskProgress(saved));
                                progress.setProgress(PlanFootprints.doneTasks(array(saved,"tasks")),true);check.setEnabled(true);
                            });
                        }catch(Exception failure){reset.run();error(message(failure));}
                    });
                }
            }
            boolean complete="已完成".equals(str(item,"state"));
            action(ui,complete?t("改为未完成"):t("标记完成"),()->{
                try{
                    commit(d->{JSONObject goal=d.get("goals",ref);
                        if(goal==null)throw new IllegalArgumentException("找不到这项愿望。");
                        put(goal,"state",complete?"未完成":"已完成");
                        put(goal,"completedAt",complete?null:System.currentTimeMillis());
                    });
                    afterDurable(()->{dialog.dismiss();JSONObject saved=model.get("goals",ref);if(saved!=null)goalDetail(saved);});
                }catch(Exception failure){error(message(failure));}
            },false);
            photoTools(ui,dialog,"goals",ref,array(item,"photos"));
            action(ui,t("编辑"),()->editFrom(dialog,()->goalEditor(item)),false);
            action(ui,t("删除愿望"),()->confirm(t("删除愿望？"),t("这条愿望和其照片会从手帐移除。"),()->{dialog.dismiss();attempt(d->d.remove("goals",ref));}),false);
        });
    }
    private void todoEditor(JSONObject current) {
        LinearLayout ui=dialogBody();
        EditText title=field(ui,t("要做的事"),str(current,"title"),false);
        EditText note=field(ui,t("私人备注"),str(current,"note"),true);
        When due=new When(ui,t("提醒时间（可选）"),time(current,"due"),true);
        Switch notify=new Switch(this);notify.setText(t("到时发本机通知"));notify.setChecked(current!=null && current.optBoolean("notify"));
        ui.addView(notify,-1,dp(48));action(ui,t("清除提醒时间"),()->{due.value=0;due.refresh();notify.setChecked(false);},false);
        hint(ui,t("通知只显示通用提示。安卓省电策略可能延迟提醒。"));
        form(t("待办提醒"),ui,()->{
            if(notify.isChecked()&&due.value<=System.currentTimeMillis())throw new IllegalArgumentException("本机提醒需要设置未来时间。");
            JSONObject x=cloned(current);put(x,"title",required(title,"要做的事"));put(x,"note",text(note));
            put(x,"due",due.value==0?null:due.value);put(x,"notify",notify.isChecked());
            if(!x.has("created"))put(x,"created",System.currentTimeMillis());
            commit(d->d.save("todosV2",x));
            if(notify.isChecked())afterDurable(this::requestReminderPermission);
        });
    }
    private void todoDetail(JSONObject item) {
        String ref=str(item,"id");
        detail(str(item,"title"),(ui,dialog)->{
            hint(ui,stamp(time(item,"due")));if(!str(item,"note").isEmpty())hint(ui,str(item,"note"));
            action(ui,item.optBoolean("done")?t("恢复为待办"):t("标记完成"),()->{dialog.dismiss();attempt(d->{
                JSONObject x=d.get("todosV2",ref);put(x,"done",!x.optBoolean("done"));
            });},false);
            action(ui,t("添加到系统日历"),()->calendar(item,1800000),false);
            hint(ui,t("安卓没有通用的 Apple 提醒事项。手帐内提醒可离线使用；有时间的待办也可以复制到系统日历。"));
            action(ui,t("编辑待办"),()->editFrom(dialog,()->todoEditor(item)),false);
            action(ui,t("删除待办"),()->confirm(t("删除待办？"),t("已经复制到日历的事件不会删除。"),()->{dialog.dismiss();attempt(d->d.remove("todosV2",ref));}),false);
        });
    }
    private boolean reportHistoryOnly;
    private final Map<Boolean,java.lang.ref.WeakReference<LinearLayout>> journalPanels=new HashMap<>();
    private static final int FILE_CARD=901;
    private LoveCardArtwork.Copy pendingLoveCard;
    private int pendingLoveShade;

    private String reportFormat(String key,Object... values){
        String result=t(key);
        // Replacing slots right-to-left is sufficient here since only dates and numeric values are inserted.
        for(int i=values.length-1;i>=0;i--)result=result.replace("{"+i+"}",String.valueOf(values[i]));
        return result;
    }

    private void journalsPage(){ journalList(false); }
    private void capsulesPage(){ journalList(true); }

    private void journalList(boolean capsules){
        detail(capsules?t("时光胶囊"):t("恋爱日记"),(ui,route)->{
            action(ui,capsules?t("新增时光胶囊"):t("写一篇日记"),()->journalEditor(null,capsules),true);
            LinearLayout records=column();
            if(!capsules){
                section(ui,t("那年今日"));
                Switch filter=new Switch(this);filter.setText(t("只看往年同一天"));
                filter.setChecked(reportHistoryOnly);filter.setMinHeight(dp(48));ui.addView(filter,-1,-2);
                filter.setOnCheckedChangeListener((view,checked)->{
                    reportHistoryOnly=checked;
                    renderJournals(records,false);
                });
            }
            ui.addView(records,-1,-2);
            journalPanels.put(capsules,new java.lang.ref.WeakReference<>(records));
            renderJournals(records,capsules);
        });
    }

    private void refreshJournalPanels(){
        for(Map.Entry<Boolean,java.lang.ref.WeakReference<LinearLayout>> panel:journalPanels.entrySet()){
            LinearLayout list=panel.getValue().get();
            if(list!=null)renderJournals(list,panel.getKey());
        }
    }

    private void renderJournals(LinearLayout ui,boolean capsules){
        ui.removeAllViews();
        long now=System.currentTimeMillis();
        if(!capsules){
            List<MemoryReports.HistoryRow> history=MemoryReports.history(model,now,zone);
            if(history.isEmpty())hint(ui,t("还没有往年同一天的记录。"));
            for(MemoryReports.HistoryRow row:history){
                if(row.date)showDateRow(ui,row.item);
                else reportJournalRow(ui,row.item,now);
            }
            if(reportHistoryOnly)return;
        }
        section(ui,capsules?t("写给未来的信"):t("记下普通但想念的一天"));
        boolean any=false;
        List<JSONObject> entries=model.order("journals","when",false);
        if(capsules&&disk.isMirror()&&personalBook()!=null){
            DiaryModel personal=personalBook();
            java.util.Set<String> privateIDs=new java.util.HashSet<>();
            List<JSONObject> privateRows=new ArrayList<>();
            for(JSONObject row:personal.list("journals"))if(time(row,"unlock")!=0){
                privateIDs.add(str(row,"id"));privateRows.add(row);
            }
            entries.removeIf(row->time(row,"unlock")!=0&&(privateIDs.contains(str(row,"id"))||
                DiaryStore.retiredCapsule(personal,disk.reminderOwner(),str(row,"id"))));
            entries.addAll(privateRows);
            entries.sort(java.util.Comparator.comparingLong((JSONObject row)->time(row,"when")).reversed());
        }
        for(JSONObject item:entries){
            if(MusicLink.isEntry(item)||(time(item,"unlock")!=0)!=capsules)continue;
            any=true;
            reportJournalRow(ui,item,now);
        }
        if(!any)hint(ui,capsules?t("还没有时光胶囊。"):t("还没有恋爱日记。"));
    }

    private void reportJournalRow(LinearLayout ui,JSONObject item,long now){
        if(MusicLink.isEntry(item))return;
        long when=time(item,"unlock");
        String title=MemoryReports.sealed(item,now)?t("尚未开启的时光胶囊"):str(item,"title");
        String subtitle=when!=0?reportFormat("开启日期 · {0}",stamp(when)):date(time(item,"when"));
        entry(ui,title,subtitle,R.drawable.ic_journal,()->{
            JSONObject latest=(personalCapsule(item)?personalBook():model).get("journals",str(item,"id"));
            if(latest!=null)journalDetail(latest);
        });
    }

    private void journalEditor(JSONObject current){
        journalEditor(current,current!=null&&time(current,"unlock")!=0);
    }

    private void journalEditor(JSONObject current,boolean capsule) {
        if(current!=null&&MemoryReports.sealed(current,System.currentTimeMillis()))return;
        LinearLayout ui=dialogBody(); EditText title=field(ui,t("标题"),str(current,"title"),false);
        EditText note=field(ui,capsule?t("写给未来的我们"):t("今天想记住什么？"),str(current,"body"),true);
        long now=System.currentTimeMillis();
        When when=new When(ui,t("记录日期"),current==null?now:time(current,"when"),false);
        When unlock=capsule&&current==null?new When(ui,t("开启日期与时间"),now+30L*86400000,true):null;
        boolean privateBook=capsule&&personalCapsule(current);
        if(capsule){
            if(current!=null)hint(ui,reportFormat("开启日期 · {0}",stamp(time(current,"unlock"))));
            hint(ui,t("开启时间只限制 App 内的阅读，不是加密封存。导出的备份包含原文。"));
        }
        String[] saved={null};
        form(capsule?t("时光胶囊"):t("恋爱日记"),ui,()->{
            JSONObject item=cloned(current);put(item,"title",required(title,"标题"));put(item,"body",required(note,"正文"));
            if(when.value==0||Instant.ofEpochMilli(when.value).atZone(zone).toLocalDate().isAfter(LocalDate.now(zone)))
                throw new IllegalArgumentException("记录日期不能晚于今天。");
            if(unlock!=null&&unlock.value<=System.currentTimeMillis())throw new IllegalArgumentException("请选择未来的开启时间。");
            put(item,"when",when.value);
            if(unlock!=null)put(item,"unlock",unlock.value);
            saved[0]=str(item,"id");
            commitScoped(privateBook,d->d.save("journals",item),()->{});
        },()->{
            refreshJournalPanels();
            JSONObject updated=(privateBook?personalBook():model).get("journals",saved[0]);
            if(capsule&&!privateBook)schedulePrivateBackup(6000);
            if(updated!=null)journalDetail(updated);
        });
    }

    private void journalDetail(JSONObject item) {
        String id=str(item,"id");
        boolean privateBook=personalCapsule(item);
        long unlock=time(item,"unlock"),now=System.currentTimeMillis();
        boolean sealed=MemoryReports.sealed(item,now);
        detail(sealed?t("时光胶囊"):str(item,"title"),(ui,route)->{
            if(sealed){
                entry(ui,t("这封信尚未到开启时间"),stamp(unlock),R.drawable.ic_clock,null);
                Runnable reopen=()->{
                    refreshJournalPanels();
                    route.dismiss();
                    JSONObject latest=(privateBook?personalBook():model).get("journals",id);if(latest!=null)journalDetail(latest);
                };
                action(ui,t("刷新开启状态"),reopen,false);
                ui.postDelayed(new Runnable(){
                    @Override public void run(){
                        if(!started||pages.top()!=route||!ui.isAttachedToWindow()||isLocked()||!alive())return;
                        long left=unlock-System.currentTimeMillis();
                        if(left<=0)reopen.run();
                        else ui.postDelayed(this,Math.min(60_000L,left));
                    }
                },Math.max(1,Math.min(60_000L,unlock-now)));
            }else{
                LinearLayout writing=card(ui,paper);
                hint(writing,date(time(item,"when")));
                TextView body=label(str(item,"body"),16,ink,false);body.setTextIsSelectable(true);writing.addView(body);
                photoTools(ui,route,privateBook?"capsules":"journals",id,array(item,"photos"));
                action(ui,t("编辑日记"),()->editFrom(route,()->journalEditor(item)),false);
            }
            action(ui,t("删除日记"),()->confirm(t("删除这条日记？"),t("此操作不能撤销。"),()->{
                try{commitScoped(privateBook,d->d.remove("journals",id),()->{});afterDurable(()->{
                    if(unlock!=0&&!privateBook)schedulePrivateBackup(6000);
                    refreshJournalPanels();route.dismiss();
                });}
                catch(Exception failure){error(message(failure));}
            }),false);
        });
    }

    private void annualReport(){
        detail(t("年度恋爱报告"),(ui,route)->{
            int current=LocalDate.now(zone).getYear();
            String[] years=MemoryReports.availableYears(model,zone,current).stream().map(String::valueOf).toArray(String[]::new);
            Spinner year=select(ui,t("年份"),years,Integer.toString(current));
            LinearLayout metrics=column();ui.addView(metrics,-1,-2);
            year.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
                @Override public void onItemSelected(android.widget.AdapterView<?> parent,View view,int pos,long id){
                    renderAnnual(metrics,Integer.parseInt(years[pos]));
                }
                @Override public void onNothingSelected(android.widget.AdapterView<?> parent){renderAnnual(metrics,current);}
            });
        });
    }

    private void renderAnnual(LinearLayout ui,int year){
        ui.removeAllViews();
        MemoryReports.YearStats values=MemoryReports.year(model,year,zone);
        section(ui,reportFormat("{0} 年，我们一起",year));
        entry(ui,t("约会"),reportFormat("{0} 次",values.visits),R.drawable.tab_plans,null);
        entry(ui,t("去过不同地点"),reportFormat("{0} 个",values.places),R.drawable.tab_places,null);
        entry(ui,t("留下约会照片"),reportFormat("{0} 张",values.photos.size()),R.drawable.ic_photo,null);
        entry(ui,t("完成共同愿望"),reportFormat("{0} 件",values.completed),R.drawable.ic_star,null);
        section(ui,t("每月约会"));
        LinearLayout plot=card(ui,paper);
        StringBuilder accessible=new StringBuilder(t("每月约会"));
        int maximum=1;
        for(int i=0;i<12;i++){
            accessible.append(" · ").append(reportFormat("{0} 月",i+1)).append(" ").append(values.months[i]);
            maximum=Math.max(maximum,values.months[i]);
        }
        int scale=maximum;
        View chart=new View(this){
            private final android.graphics.Paint paint=new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(android.graphics.Canvas c){
                super.onDraw(c);
                float width=getWidth()/12f, bottom=getHeight()-dp(24), top=dp(12);
                paint.setColor(stroke);paint.setStrokeWidth(Math.max(1,dp(1)));
                c.drawLine(0,bottom,getWidth(),bottom,paint);
                paint.setTypeface(Typeface.DEFAULT);paint.setTextSize(dp(10));paint.setTextAlign(android.graphics.Paint.Align.CENTER);
                for(int i=0;i<12;i++){
                    int count=values.months[i];
                    float x=(i+.5f)*width;
                    if(count>0){
                        float rise=Math.max(dp(3),(bottom-top)*count/(float)scale);
                        paint.setColor(accent);
                        c.drawRoundRect(x-width*.26f,bottom-rise,x+width*.26f,bottom,dp(4),dp(4),paint);
                    }
                    paint.setColor(muted);c.drawText(Integer.toString(i+1),x,getHeight()-dp(7),paint);
                }
            }
        };
        chart.setContentDescription(accessible);
        plot.addView(chart,-1,dp(178));
        if(!values.photos.isEmpty()){
            section(ui,t("这一年的照片"));
            gallery(ui,new JSONArray(values.photos.subList(0,Math.min(24,values.photos.size()))));
        }
    }

    private void achievementsPage(){
        detail(t("恋爱成就"),(ui,route)->{
            final String[] titles={"第一次约会","第 10 次约会","第 50 次约会","恋爱 100 天","恋爱 365 天","去过 10 个地点"};
            final int[] goals={1,10,50,100,365,10};
            final int[] icons={R.drawable.ic_heart,R.drawable.tab_plans,R.drawable.ic_heart,R.drawable.ic_sparkle,R.drawable.ic_star,R.drawable.tab_places};
            long[] progress=new MemoryReports.LoveStats(model,System.currentTimeMillis(),zone).progress();
            for(int i=0;i<titles.length;i++){
                LinearLayout item=card(ui,paper);
                entry(item,titles[i],progress[i]>=goals[i]?t("已达成"):progress[i]+" / "+goals[i],icons[i],null);
                android.widget.ProgressBar bar=new android.widget.ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
                bar.setMax(goals[i]);bar.setProgress((int)Math.min(goals[i],progress[i]));
                bar.setProgressTintList(ColorStateList.valueOf(accent));bar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                item.addView(bar,-1,dp(12));
            }
        });
    }

    private LoveCardArtwork.Copy loveCardCopy(long now){
        MemoryReports.LoveStats values=new MemoryReports.LoveStats(model,now,zone);
        Locale locale=Locale.forLanguageTag(appLanguage);
        java.text.NumberFormat format=java.text.NumberFormat.getIntegerInstance(locale);
        String asOf=DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM).withLocale(locale)
            .format(Instant.ofEpochMilli(now).atZone(zone));
        return new LoveCardArtwork.Copy(t("伴侣"),t("我们在一起"),values.days<0?t("还没设置开始日期"):
            reportFormat("{0} 天",format.format(values.days)),reportFormat("截至 {0}",asOf),
            new String[]{t("约会次数"),t("去过的地点"),t("达成的愿望")},
            new String[]{format.format(values.dates),format.format(values.places),format.format(values.goals)});
    }

    private void loveCardPage(){
        detail(t("恋爱统计卡"),(ui,route)->{
            LoveCardArtwork image=new LoveCardArtwork(this,diaryColor.primary,loveCardCopy(System.currentTimeMillis()));
            ui.addView(image,-1,-2);
            gap(ui,12);action(ui,t("导出 PNG 图片"),this::exportLoveCard,true);
            hint(ui,t("图片只含统计数字和生成日期，不含昵称、照片、地点名称或手帐内容。"));
        });
    }

    private void exportLoveCard(){
        if(busy||model==null||isLocked()){toast(t("请等当前文件任务完成。"));return;}
        pendingLoveCard=loveCardCopy(System.currentTimeMillis());
        pendingLoveShade=diaryColor.primary;
        Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("image/png").putExtra(Intent.EXTRA_TITLE,t("伴侣-恋爱统计卡")+".png");
        try{launchPrivateExternal(i,FILE_CARD);}catch(Exception e){pendingLoveCard=null;error(t("没有可用的文件保存位置。"));}
    }

    private void writeLoveCard(int result,Intent data){
        LoveCardArtwork.Copy image=pendingLoveCard;
        int shade=pendingLoveShade;
        pendingLoveCard=null;
        if(result!=RESULT_OK||data==null||data.getData()==null)return;
        if(image==null){showWhenUnlocked(()->error(t("应用已重启，请重新导出统计卡。")));return;}
        if(busy){showWhenUnlocked(()->error(t("请等当前文件任务完成。")));return;}
        Uri uri=data.getData();busy=true;
        FILES.execute(()->{
            try{
                try(OutputStream out=getContentResolver().openOutputStream(uri,"wt")){LoveCardArtwork.write(out,shade,image);}
                finishFile("恋爱统计卡已存到你选择的位置。",null);
            }catch(Exception failure){finishFile(null,message(failure));}
        });
    }



    private void usPage(){
        section(content,t("账户"));
        LinearLayout account=card(content,paper);
        account.setPadding(dp(15),dp(13),dp(13),dp(13));
        touch(account,paper,20);
        LinearLayout line=row();account.addView(line,-1,-2);
        ImageView badge=icon(R.drawable.ic_people,accent,23);
        badge.setBackground(round(soft,100));badge.setClipToOutline(true);
        AccountActivity.Header header=accountHeader;
        boolean signed=header!=null&&header.signedIn;
        if(signed&&header.avatar!=null){
            badge.setImageTintList(null);badge.setImageBitmap(header.avatar);badge.setScaleType(ImageView.ScaleType.CENTER_CROP);
        } else badge.setPadding(dp(13),dp(13),dp(13),dp(13));
        line.addView(badge,new LinearLayout.LayoutParams(dp(52),dp(52)));
        LinearLayout profile=column();profile.setPadding(dp(13),0,dp(9),0);
        line.addView(profile,new LinearLayout.LayoutParams(0,-2,1));
        String name=signed&&header.name!=null?header.name:t(signed?"我的账户":"注册或登录");
        TextView title=label(name,19,ink,true);title.setMaxLines(2);profile.addView(title);
        String sub=signed&&header.number!=null?tf("伴侣 ID · %1$s",header.number):
            t(signed?"编辑资料和头像":"创建账号，连接另一半");
        profile.addView(label(sub,13,muted,false));
        line.addView(icon(R.drawable.ic_chevron,muted,14),new LinearLayout.LayoutParams(dp(16),dp(16)));
        account.setFocusable(true);account.setContentDescription(name+", "+sub);
        account.setOnClickListener(v->accountEntry(false));
        entry(content,t("绑定另一半"),t("绑定状态与同步"),R.drawable.ic_people,()->{
            if(model!=null&&!model.archived()&&!isLocked())launchPrivateChild(new Intent(this,SharedSpaceActivity.class)
                .putExtra("language",appLanguage),JOURNAL_SETTINGS_RESULT);
        });
        section(content,t("设置"));
        entry(content,t("打开设置"),t("摘要、语言、资料和备份"),R.drawable.ic_settings,this::showSettings);
        section(content,t("记录与统计"));
        entry(content,t("纪念日、生日与提醒"),t("查看每年的特殊日期"),R.drawable.ic_star,this::anniversaries);
        entry(content,t("约会与礼物支出"),t("按原币分别汇总"),R.drawable.ic_wallet,this::ledger);
        entry(content,t("约会统计"),t("到访地点和按月约会数据"),R.drawable.ic_chart,this::statsView);
        section(content,t("回顾与收藏"));
        entry(content,t("年度恋爱报告"),"",R.drawable.ic_chart,this::annualReport);
        entry(content,t("恋爱成就"),"",R.drawable.ic_star,this::achievementsPage);
        entry(content,t("恋爱日记"),t("那年今日"),R.drawable.ic_journal,this::journalsPage);
        entry(content,t("时光胶囊"),"",R.drawable.ic_clock,this::capsulesPage);
        entry(content,t("恋爱统计卡"),"",R.drawable.ic_heart,this::loveCardPage);
    }
    private void settingsPage() {
        entry(content,t("隐私政策"),t("了解哪些数据留在本机"),()->openPartnerLink("/privacy"));
        entry(content,t("支持"),t("账号、隐私和使用帮助"),()->openPartnerLink("/support"));
        section(content,t("私人手帐"));
        entry(content,t("昵称与头像"),t("管理双方昵称、头像和恋爱开始日期"),R.drawable.ic_people,this::profile);
        entry(content,t("应用锁"),lockEnabled()?t("已开启 · 设备身份验证"):t("未开启 · 保护打开手帐的入口"),R.drawable.ic_settings,this::appLockSettings);
        section(content,t("个性化"));
        LinearLayout summary=card(content,paper);
        summary.addView(label(t("首页显示"),16,ink,true));
        hint(summary,tf("目前显示 %1$d 张摘要卡片。",visibleSummary().size()));
        summary.addView(summaryPill(t("编辑摘要"),true,this::editHomeSummary),new LinearLayout.LayoutParams(-2,-2));
        entry(content,t("语言与颜色"),languageTitle()+" · "+t(diaryColor.title),R.drawable.ic_settings,this::languageAndColor);
        entry(content,t("主币与汇率"),reportingCurrency(),R.drawable.ic_wallet,this::moneyPreferences);
        section(content,t("提醒"));
        if(Build.VERSION.SDK_INT>=31){
            Switch precise=new Switch(this);
            precise.setText(t("精确提醒"));precise.setMinHeight(dp(48));
            precise.setChecked(ReminderReceiver.exactEnabled(this));content.addView(precise,-1,-2);
            precise.setOnCheckedChangeListener((button,enabled)->{
                ReminderReceiver.setExactEnabled(this,enabled);
                if(enabled&&!ReminderReceiver.exactPermission(this))openExactAlarmSettings();
            });
            hint(content,t("需系统允许设置精确闹钟。未授权时使用普通提醒，省电模式仍可能影响投递。"));
        }
        entry(content,t("提醒诊断"),t("检查通知权限、渠道、精确闹钟和电池优化"),this::reminderDiagnostics);
        section(content,t("本地存储与备份"));
        LinearLayout storage=card(content,paper);
        storage.addView(iconText(R.drawable.ic_photo,tf("%1$d 张照片",model.usedMedia().size()),16,ink));
        TextView usage=label(t("正在计算照片占用…"),13,muted,false);storage.addView(usage);
        DiaryModel current=model;
        FILES.execute(()->{
            long bytes=disk.mediaBytes(current);
            runOnUiThread(()->{if(alive()&&model==current&&usage.isAttachedToWindow())
                usage.setText(tf("照片占用 %1$s",android.text.format.Formatter.formatShortFileSize(this,bytes)));});
        });
        backupPrompt(content,System.currentTimeMillis());
        entry(content,t("个人加密云备份"),cloudConfigured()?t("私人手帐与轨迹 · 仅本人可恢复"):t("此版本尚未接入个人云备份。"),this::openPrivateBackup);
        entry(content,t("导出本地备份"),tf("%1$d 张照片 · 保存到你选择的文件位置",model.usedMedia().size()),this::exportPicker);
        entry(content,t("从备份恢复"),t("支持 Android v1–v3 与 iPhone v1–v5"),this::importPicker);
        hint(content,t("可选择导出普通备份或口令加密备份。只想留在本机时，请选择设备文件夹。"));
        entry(content,t("备份提醒"),backupPrefs().getBoolean("enabled",true)
            ? tf("每 %1$d 天提醒一次",backupInterval()) : t("已关闭"),this::editBackupNudge);
        entry(content,t("清除本地数据"),t("可按类别清除，操作前会再次确认"),this::clearOptions);
        section(content,t("封存手帐"));
        entry(content,t("封存手帐"),t("只保留历史浏览，不再记录。需确认两次。"),this::confirmArchive);
    }
    private void openPartnerLink(String path){
        if(!"/privacy".equals(path)&&!"/support".equals(path))return;
        try{ startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(SharedCipher.HOST+path))); }
        catch(android.content.ActivityNotFoundException unavailable){ toast(t("没有可用的浏览器。")); }
    }
    private void openSystemSetting(Intent target) {
        try { startActivity(target); }
        catch(RuntimeException unavailable) {
            try { startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName()))); }
            catch(RuntimeException ignored) { toast(t("请手动打开系统设置。")); }
        }
    }

    private void openNotificationSettings() {
        openSystemSetting(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE,getPackageName()));
    }

    private void openChannelSettings(int kind) {
        openSystemSetting(new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE,getPackageName())
            .putExtra(Settings.EXTRA_CHANNEL_ID,ReminderReceiver.channelID(kind)));
    }

    private void openExactAlarmSettings() {
        if(Build.VERSION.SDK_INT>=31)
            openSystemSetting(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:"+getPackageName())));
    }

    private void diagnosticRow(LinearLayout ui,String name,String value,Runnable fix) {
        LinearLayout tile=card(ui,paper);
        tile.addView(label(t(name),16,ink,true));hint(tile,t(value));
        if(fix!=null)action(tile,tf("去设置 · %1$s",t(name)),fix,false);
    }

    private void reminderDiagnostics() {
        detail(t("提醒诊断"),(ui,dialog)->{
            Runnable refresh=()->renderReminderDiagnostics(ui);
            refreshReminderDiagnostics=refresh;
            dialog.setOnDismissListener(ignored->{if(refreshReminderDiagnostics==refresh)refreshReminderDiagnostics=null;});
            refresh.run();
        });
    }

    private void renderReminderDiagnostics(LinearLayout ui) {
        ui.removeAllViews();
        NotificationManager notifications=getSystemService(NotificationManager.class);
        boolean permission=Build.VERSION.SDK_INT<33
            || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED;
        diagnosticRow(ui,t("通知权限"),Build.VERSION.SDK_INT<33?t("当前系统无需单独授权"):permission?t("已授权"):t("未授权"),
            permission?null:this::openNotificationSettings);
        boolean all=notifications!=null && notifications.areNotificationsEnabled();
        diagnosticRow(ui,t("应用通知总开关"),all?t("已开启"):t("已关闭或不可用"),all?null:this::openNotificationSettings);
        for(int i=ReminderQueue.TODO;i<=ReminderQueue.ANNIVERSARY;i++){
            final int kind=i;
            NotificationChannel channel=notifications==null?null:notifications.getNotificationChannel(ReminderReceiver.channelID(kind));
            boolean enabled=channel!=null && channel.getImportance()!=NotificationManager.IMPORTANCE_NONE;
            String state=channel==null?"渠道不可用":!enabled?"已关闭":
                channel.getImportance()>=NotificationManager.IMPORTANCE_HIGH?"已开启 · 高优先级":"已开启";
            diagnosticRow(ui,ReminderReceiver.channelLabel(kind),state,enabled?null:()->openChannelSettings(kind));
        }
        if(Build.VERSION.SDK_INT>=31){
            boolean selected=ReminderReceiver.exactEnabled(this), allowed=ReminderReceiver.exactPermission(this);
            diagnosticRow(ui,t("精确闹钟"),selected?(allowed?"已启用并授权":"未授权 · 使用普通提醒"):
                (allowed?"已授权，但应用内开关关闭":"未授权，应用内开关关闭"),allowed?null:this::openExactAlarmSettings);
        }else diagnosticRow(ui,t("精确闹钟"),t("当前系统使用普通提醒"),null);
        PowerManager power=getSystemService(PowerManager.class);
        boolean exempt=power!=null && power.isIgnoringBatteryOptimizations(getPackageName());
        diagnosticRow(ui,t("电池优化"),exempt?t("不受系统电池优化限制"):t("受系统电池优化限制，后台提醒可能延迟"),
            exempt?null:()->openSystemSetting(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)));
        action(ui,t("发一条测试提醒"),()->{
            if(!permission){ requestReminderPermission();return; }
            ReminderReceiver.sendTestNotice(this,accepted->runOnUiThread(()->{
                if(alive())toast(accepted?t("测试提醒已提交给系统。"):t("未能提交测试提醒，请检查通知权限和待办渠道，或稍后重试。"));
            }));
        },true);
        hint(ui,t("测试使用待办提醒渠道，不写入手帐或已提醒列表。"));
    }

    private void confirmArchive(){
        if(disk.isMirror()){toast(t("封存仅适用于私人手帐。"));return;}
        detail(t("封存手帐"),(ui,dialog)->{
            hint(ui,t("封存后，只能浏览旧约会、照片和开支，不能新增、修改或删除。提醒也会停止。原有数据不会删除。"));
            section(ui,t("建议先留一份备份"));
            hint(ui,t("备份包含完整手帐。先导出再决定是否封存，导出不会自动封存。"));
            action(ui,t("先导出备份"),()->{dialog.dismiss();exportPicker();},true);
            gap(ui,12);
            action(ui,t("继续封存…"),()->{
                dialog.dismiss();
                showDangerConfirmation(new PrivateBuilder().setTitle(t("确定封存这本手帐？"))
                    .setMessage(t("封存后 App 内没有解除入口。请确认你今后只想浏览约会历史。"))
                    .setNegativeButton(t("取消"),null)
                    .setPositiveButton(t("确认封存"),(x,y)->{
                        try { commit(next->next.enterArchive(System.currentTimeMillis())); }
                        catch(Exception e){error(message(e));}
                    }).create());
            },false);
        });
    }
    private String languageTitle(){
        for(int i=0;i<LocalCopy.IDS.length;i++)if(LocalCopy.IDS[i].equals(appLanguage))return LocalCopy.LABELS[i];
        return LocalCopy.LABELS[0];
    }
    private void languageAndColor(){showAppearance(false);}
    private void showAppearance(boolean initialDark){
        detail(t("语言与颜色"),(ui,route)->{
            section(ui,t("外观预览"));
            final boolean[] dark={initialDark};
            LinearLayout preview=card(ui,initialDark?0xff1c1c1e:Color.WHITE);
            TextView previewTitle=label(t("伴侣"),22,ink,true);preview.addView(previewTitle);
            TextView sample=label(tf("%1$d 天",128),34,accent,true);preview.addView(sample);
            TextView explanation=label(t("预览示例不会写入手帐。"),13,muted,false);preview.addView(explanation);
            Runnable repaint=()->{
                preview.setBackground(round(dark[0]?0xff1c1c1e:Color.WHITE,20));
                previewTitle.setTextColor(dark[0]?Color.WHITE:0xff1c1c1e);
                sample.setTextColor(diaryColor.accent(dark[0]));explanation.setTextColor(dark[0]?0xffc8c8cd:0xff55555a);
            };
            repaint.run();
            Switch mode=new Switch(this);mode.setText(t("深色预览"));mode.setChecked(initialDark);mode.setMinHeight(dp(48));
            ui.addView(mode,-1,-2);mode.setOnCheckedChangeListener((v,checked)->{dark[0]=checked;repaint.run();});
            section(ui,t("界面语言"));
            for(int i=0;i<LocalCopy.IDS.length;i++){
                final String id=LocalCopy.IDS[i];
                entry(ui,LocalCopy.LABELS[i],id.equals(appLanguage)?t("当前"):"",()->{
                    appLanguage=id;refreshLanguageFormats();
                    getSharedPreferences(APPEARANCE_PREFS,MODE_PRIVATE).edit().putString("language",id).apply();
                    ReminderReceiver.reschedule(this);
                    clearRoutes();redraw();showSettings();showAppearance(dark[0]);
                });
            }
            section(ui,t("主题颜色"));
            for(DiaryColor choice:DiaryColor.values()){
                LinearLayout option=row();option.setMinimumHeight(dp(49));option.setPadding(dp(12),0,dp(12),0);
                touch(option,choice==diaryColor?choice.surface(night):paper,14);ui.addView(option,-1,-2);
                View dot=new View(this);dot.setBackground(round(choice.accent(night),12));
                option.addView(dot,new LinearLayout.LayoutParams(dp(24),dp(24)));
                TextView name=label(t(choice.title),16,ink,choice==diaryColor);name.setPadding(dp(12),0,0,0);
                option.addView(name,new LinearLayout.LayoutParams(0,-2,1));
                if(choice==diaryColor)option.addView(iconText(R.drawable.ic_check,t("当前"),13,accent));
                option.setFocusable(true);option.setOnClickListener(v->{
                    diaryColor=choice;
                    getSharedPreferences(APPEARANCE_PREFS,MODE_PRIVATE).edit().putString(COLOR_KEY,choice.id).apply();
                    route.dismiss();redraw();showAppearance(dark[0]);
                });
            }
        });
    }

    private void clearOptions(){
        if(disk.isMirror()){toast(t("不能在共同手帐中批量清除记录。"));return;}
        detail(t("清除本地数据"),(ui,route)->{
            hint(ui,t("此操作只影响当前 App，不会改动系统日历、旧版或你导出的备份。"));
            clearAction(ui,route,t("只清除约会"),"dates");
            clearAction(ui,route,t("清除计划与待办"),"plans");
            clearAction(ui,route,t("清除日记与时光胶囊"),"journals");
            clearAction(ui,route,t("清除账本"),"expensesV2");
            clearAction(ui,route,t("清除自定义纪念日"),"special");
            clearAction(ui,route,t("清除全部手帐数据"),"all");
        });
    }
    private void clearAction(LinearLayout ui,RouteHandle route,String name,String scope){
        action(ui,name,()->confirm(name+"？",
            "all".equals(scope)&&lockEnabled()?t("需要重新验证设备身份。清除后应用锁仍开启。"):t("删除后无法撤销。请先确认已有备份。"),
            ()->{
                Runnable erase=()->{
                    try {commit(d->PartnerOverview.clear(d,scope));afterDurable(()->{
                        route.dismiss();photoCache.evictAll();toast(t("已清除所选数据。"));
                    });}catch(Exception e){error(message(e));}
                };
                if("all".equals(scope)&&lockEnabled())authenticate(false,erase);else erase.run();
            }),false);
    }

    private void profile() {
        LinearLayout ui=dialogBody();JSONObject p=model.profile();
        EditText a=field(ui,t("我的昵称"),str(p,"first"),false),b=field(ui,t("另一半的昵称"),str(p,"second"),false);
        When start=new When(ui,t("恋爱开始日"),model.relationshipStart(ZoneId.systemDefault()));
        action(ui,t("清除开始日"),()->{start.localDate=null;start.refresh();},false);
        OnSave save=()->{
            ZoneId live=ZoneId.systemDefault();LocalDate value=start.localDate;
            if(value!=null&&value.isAfter(LocalDate.now(live)))throw new IllegalArgumentException("恋爱开始日不能在未来。");
            commit(x->{put(x.profile(),"first",text(a));put(x.profile(),"second",text(b));x.setRelationshipStart(value,live);});
        };
        final android.app.Dialog[] shown={null};
        for(String member:new String[]{"firstPhoto","secondPhoto"}){
            LinearLayout line=row();ui.addView(line);
            line.addView(avatar(str(p,member),48));
            String title="firstPhoto".equals(member)?t("我的头像"):t("另一半的头像");
            TextView avatarName=label(title,16,ink,true);
            avatarName.setPadding(dp(12),0,0,0);line.addView(avatarName,new LinearLayout.LayoutParams(0,-2,1f));
            action(ui,t("保存后选择照片"),()->{
                try{save.run();afterDurable(()->{shown[0].dismiss();pickImages("profile",member);});}catch(Exception e){error(message(e));}
            },false);
            if(!str(p,member).isEmpty())action(ui,t("移除此头像"),()->{
                try{commit(next->put(next.profile(),member,null));afterDurable(()->{shown[0].dismiss();profile();});}
                catch(Exception e){error(message(e));}
            },false);
        }
        shown[0]=form(t("编辑资料"),ui,save);
    }
    private void anniversaries() {
        detail(t("纪念日、生日与提醒"),(ui,dialog)->{
            if(model.relationshipStart(zone)!=null){
                Switch relation=new Switch(this);relation.setText(t("恋爱周年上午 9 点提醒"));
                relation.setChecked(model.profile().optBoolean("relationshipReminder",true));
                relation.setMinHeight(dp(48));ui.addView(relation,-1,-2);
                relation.setOnCheckedChangeListener((button,on)->{
                    try{commit(d->put(d.profile(),"relationshipReminder",on));
                        if(on)afterDurable(this::requestReminderPermission);}
                    catch(Exception e){error(message(e));}
                });
                if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
                    action(ui,t("开启纪念日通知"),this::requestReminderPermission,false);

            }
            action(ui,t("＋ 记录纪念日"),()->editFrom(dialog,()->anniversaryEditor(null)),true);
            for(JSONObject e:model.order("special","date",true))entry(ui,str(e,"title"),anniversaryStatus(e),
                ()->editFrom(dialog,()->anniversaryEditor(e)));
        });
    }
    private String anniversaryStatus(JSONObject item){
        ZoneId live=ZoneId.systemDefault();
        LocalDate today=LocalDate.now(live);
        LocalDate original=ReminderQueue.anniversaryDay(item,live);
        if(original==null)return t("日期未设置");
        boolean yearly=item.optBoolean("yearly");
        LocalDate next=ReminderQueue.nextAnniversaryDate(original,yearly,today);
        String caption=civilDay(original)+" · "+t(yearly?"每年":"一次");
        if(next==null)return caption+" · "+t("已过");
        long days=ChronoUnit.DAYS.between(today,next), years=next.getYear()-original.getYear();
        return caption+(yearly&&years>0?" · "+tf("%1$d 周年",years):"")+" · "+(days==0?t("今天"):tf("还有 %1$d 天",days));
    }
    private void anniversaryEditor(JSONObject current){
        LinearLayout ui=dialogBody();EditText title=field(ui,t("名称"),str(current,"title"),false);
        ZoneId live=ZoneId.systemDefault();
        LocalDate original=current==null?null:ReminderQueue.anniversaryDay(current,live);
        When when=new When(ui,t("纪念日期"),original==null?System.currentTimeMillis():original.atTime(12,0).atZone(live).toInstant().toEpochMilli(),false);
        Switch yearly=new Switch(this);yearly.setText(t("每年纪念"));yearly.setChecked(current==null||current.optBoolean("yearly"));ui.addView(yearly,-1,dp(48));
        Switch notify=new Switch(this);notify.setText(t("当天上午 9 点提醒"));notify.setChecked(current!=null&&current.optBoolean("notify"));ui.addView(notify,-1,dp(48));
        hint(ui,t("按设备本地时间发通用通知；2 月 29 日在非闰年按 2 月 28 日提醒。"));
        final Dialog[] dialog={null};
        if(current!=null)action(ui,t("删除纪念日"),()->confirm(t("删除纪念日？"),t("本机提醒也会移除。"),()->{
            try{commit(d->d.remove("special",str(current,"id")));afterDurable(()->{dialog[0].dismiss();anniversaries();});}
            catch(Exception e){error(message(e));}
        }),false);
        dialog[0]=form(t("纪念日"),ui,()->{
            LocalDate chosen=Instant.ofEpochMilli(when.value).atZone(ZoneId.systemDefault()).toLocalDate();
            if(notify.isChecked()&&!yearly.isChecked()&&chosen.atTime(9,0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()<=System.currentTimeMillis())
                throw new IllegalArgumentException("一次性提醒需要选择尚未到上午 9 点的日期。");
            JSONObject e=cloned(current);put(e,"title",required(title,"纪念日名称"));put(e,"date",when.value);
            put(e,"localDate",chosen.toString());put(e,"yearly",yearly.isChecked());put(e,"notify",notify.isChecked());
            commit(d->d.save("special",e));
        },()->{if(notify.isChecked())requestReminderPermission();anniversaries();});
    }
    private final java.util.concurrent.ExecutorService rateNetwork=Executors.newSingleThreadExecutor();
    private boolean refreshingRates;
    private android.content.SharedPreferences moneyPrefs(){return getSharedPreferences("ledgerPreferences",MODE_PRIVATE);}
    private String reportingCurrency(){
        String code=moneyPrefs().getString("mainCurrency","CNY");
        return DiaryExchangeRates.supported(code)?code:"CNY";
    }
    private void moneyPreferences(){
        detail(t("主币与汇率"),(ui,dialog)->{
            String base=reportingCurrency();
            entry(ui,t("主币"),base,()->{
                String[] codes=DiaryExchangeRates.CODES;
                chooseSheet(t("主币"),codes,java.util.Arrays.asList(codes).indexOf(base),i->{
                    moneyPrefs().edit().putString("mainCurrency",codes[i]).apply();
                    dialog.dismiss();moneyPreferences();
                });
            });
            Switch automatic=new Switch(this);automatic.setText(t("打开账本时自动获取历史汇率"));
            automatic.setChecked(moneyPrefs().getBoolean("automaticRates",false));ui.addView(automatic,-1,dp(48));
            automatic.setOnCheckedChangeListener((button,value)->moneyPrefs().edit().putBoolean("automaticRates",value).apply());
            hint(ui,t("只向欧洲央行查询币种和日期，不发送金额、地点或记录内容。汇率仅供参考。"));
        });
    }
    private DiaryExchangeRates.Quote cachedRate(String from,String to,String day){
        return DiaryExchangeRates.Quote.parseStored(from,to,day,moneyPrefs().getString("rate:"+DiaryExchangeRates.key(from,to,day),null));
    }
    private void saveRate(DiaryExchangeRates.Quote rate){
        DiaryExchangeRates.Quote prior=cachedRate(rate.from,rate.to,rate.requested);
        if(prior!=null&&prior.observed.compareTo(rate.observed)>=0)return;
        android.content.SharedPreferences prefs=moneyPrefs();
        android.content.SharedPreferences.Editor edit=prefs.edit();
        java.util.Set<String> keys=new java.util.TreeSet<>(prefs.getAll().keySet());
        int count=0;for(String key:keys)if(key.startsWith("rate:"))count++;
        if(count>=192)for(String key:keys)if(key.startsWith("rate:")&&count-->=192)edit.remove(key);
        edit.putString("rate:"+DiaryExchangeRates.key(rate.from,rate.to,rate.requested),rate.stored()).apply();
    }
    private List<DiaryExchangeRates.Line> rateLines(String kind){return DiaryExchangeRates.lines(expensesFor(kind),kind,ZoneId.systemDefault());}
    private void updateLedgerRates(Runnable refreshed,boolean manual){
        if(refreshingRates){if(manual)toast(t("正在获取历史汇率…"));return;}
        final String base=reportingCurrency();
        List<DiaryExchangeRates.Line> all=new ArrayList<>(rateLines("约会"));all.addAll(rateLines("送礼"));
        List<DiaryExchangeRates.Line> pending=DiaryExchangeRates.pending(all,base,this::cachedRate,LocalDate.now());
        if(pending.isEmpty()){if(manual)toast(t("没有需要补充的汇率。"));return;}
        refreshingRates=true;
        if(manual)toast(t("正在获取历史汇率…"));
        rateNetwork.execute(()->{
            int tried=0,done=0;long expires=SystemClock.elapsedRealtime()+40_000;
            for(DiaryExchangeRates.Line row:pending){
                if(tried>=16||SystemClock.elapsedRealtime()>=expires||Thread.currentThread().isInterrupted()||
                    !manual&&!moneyPrefs().getBoolean("automaticRates",false))break;
                tried++;
                try{saveRate(DiaryExchangeRates.fetch(row.currency,base,row.date));done++;}catch(java.io.IOException ignored){}
            }
            final int completed=done,remaining=pending.size()-done;
            runOnUiThread(()->{
                refreshingRates=false;
                if(!alive()||isLocked()||!base.equals(reportingCurrency()))return;
                refreshed.run();
                if(manual)toast(t(completed==0?"暂未取得历史汇率，原币金额已保留。":remaining>0?"已更新可用汇率，部分暂不可用。":"历史汇率已更新。"));
            });
        });
    }
    private void exchangeSummary(LinearLayout box,String kind){
        box.removeAllViews();String base=reportingCurrency();
        DiaryExchangeRates.Total total=DiaryExchangeRates.sum(rateLines(kind),base,this::cachedRate);
        if(total.included>0)hint(box,tf("主币估算：%1$s %2$s",base,displayEstimate(total.amount,base)));
        if(total.missing>0)hint(box,tf("%1$d 笔没有可用汇率，未计入主币估算。",total.missing));
    }
    private String displayEstimate(BigDecimal value,String base){
        int digits=java.util.Currency.getInstance(base).getDefaultFractionDigits();
        return value.setScale(Math.max(0,digits),java.math.RoundingMode.HALF_UP).toPlainString();
    }
    private String exchangeDetail(JSONObject expense){
        String base=reportingCurrency();
        DiaryExchangeRates.Line line=new DiaryExchangeRates.Line(expense,false,ZoneId.systemDefault());
        if(base.equals(line.currency))return "";
        DiaryExchangeRates.Quote rate=DiaryExchangeRates.best(line,base,this::cachedRate);
        return rate==null?"":" · "+tf("约 %1$s %2$s（%3$s）",base,displayEstimate(line.amount.multiply(rate.rate,java.math.MathContext.DECIMAL128),base),rate.observed);
    }
    private void ledger() {
        detail(t("约会与礼物支出"),(ui,dialog)->{
            int pending=model.pendingDateExpenses(System.currentTimeMillis()).size();
            entry(ui,t("待补开支"),pending>0?tf("%1$d 场约会还没记开支",pending):t("没有待补的开支"),()->pendingExpenses(30));
            action(ui,t("＋ 记录礼物支出"),()->editFrom(dialog,()->expenseEditor(null,"送礼","")),true);
            Map<String,LinearLayout> boxes=new java.util.LinkedHashMap<>();
            List<Runnable> detailUpdates=new ArrayList<>();
            Runnable refreshed=()->{
                if(pages.top()!=dialog)return;
                for(Map.Entry<String,LinearLayout> pair:boxes.entrySet())exchangeSummary(pair.getValue(),pair.getKey());
                for(Runnable update:detailUpdates)update.run();
            };
            action(ui,t("获取历史汇率"),()->updateLedgerRates(refreshed,true),false);
            for(String kind:new String[]{"约会","送礼"}){
                DiaryModel book=expensesFor(kind);
                section(ui,t("送礼".equals(kind)?"礼物支出":"约会支出"));showMoney(ui,book.totals(null,kind));
                LinearLayout estimate=column();ui.addView(estimate,-1,-2);boxes.put(kind,estimate);exchangeSummary(estimate,kind);
                for(JSONObject e:book.order("expensesV2","date",false))if(kind.equals(str(e,"kind"))){
                    String p=model.placeLabel(str(model.get("dates",str(e,"dateID")),"place"));
                    String tail=(p.isEmpty()?"":" · "+p)+(array(e,"photos").length()>0?" · "+tf("%1$d 张照片",array(e,"photos").length()):"");
                    TextView subtitle=entry(ui,str(e,"title"),moneyText(e)+exchangeDetail(e)+tail,R.drawable.ic_journal,
                        ()->editFrom(dialog,()->expenseEditor(e,kind,str(e,"dateID"))));
                    if(subtitle!=null)detailUpdates.add(()->subtitle.setText(moneyText(e)+exchangeDetail(e)+tail));
                }
            }
            if(moneyPrefs().getBoolean("automaticRates",false))updateLedgerRates(refreshed,false);
        });
    }
    private void pendingExpenses(int limit) {
        detail(t("待补开支"),(ui,dialog)->{
            List<JSONObject> items=model.pendingDateExpenses(System.currentTimeMillis());
            if(items.isEmpty()){hint(ui,t("已结束的约会都记过开支，或已标为无开支。"));return;}
            hint(ui,tf("%1$d 场约会 · 点开可补开支，也可标为「本次无开支」。",items.size()));
            for(int i=0;i<Math.min(items.size(),limit);i++) {
                JSONObject date=items.get(i);
                String place=model.placeLabel(str(date,"place"));
                entry(ui,str(date,"title"),dateRange(date)+(place.isEmpty()?"":" · "+place),()->{
                    dialog.dismiss();openDateByID(str(date,"id"),()->pendingExpenses(limit));
                });
            }
            if(items.size()>limit)action(ui,t("再显示 30 条"),()->{dialog.dismiss();pendingExpenses(limit+30);},false);
        });
    }
    private String moneyText(JSONObject e) { return str(e,"currency")+" "+str(e,"amount")+" · "+date(time(e,"date")); }
    private void showMoney(LinearLayout ui,Map<String,BigDecimal> total){
        if(total.isEmpty())hint(ui,t("还没有记录。"));
        for(Map.Entry<String,BigDecimal> e:total.entrySet())hint(ui,e.getKey()+"  "+e.getValue().stripTrailingZeros().toPlainString());
    }
    private static final String[] EXPENSE_CATEGORIES={"餐饮","购物","电影","交通","门票","住宿","礼物","其他"};
    private String defaultCurrency(){return reportingCurrency();}
    private EditText moneyField(LinearLayout ui,String name,String initial) {
        EditText f=field(ui,name,initial,false); f.setKeyListener(android.text.method.DigitsKeyListener.getInstance("0123456789.,"));
        f.setRawInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);
        return f;
    }
    private String currencyCode(EditText code) {
        String value=text(code).toUpperCase(Locale.ROOT);
        if(!value.matches("[A-Z]{3}"))throw new IllegalArgumentException("请输入三位币种代码，例如 CNY。");
        return value;
    }
    private String positiveAmount(EditText field){return PartnerOverview.amount(text(field));}
    private void expenseEditor(JSONObject old,String kind,String dateID){expenseEditor(old,kind,dateID,null);}
    private void expenseEditor(JSONObject old,String kind,String dateID,Runnable back){
        LinearLayout ui=dialogBody();
        boolean gift="送礼".equals(kind);
        String key=old==null?id():str(old,"id");
        EditText title=field(ui,gift?t("礼物名称"):t("支出项目"),str(old,"title"),false);
        EditText amount=moneyField(ui,t("金额"),str(old,"amount"));
        EditText code=field(ui,t("币种，例如 CNY、USD、JPY"),nice(str(old,"currency"),defaultCurrency()),false);
        JSONObject dateEntry=model.get("dates",dateID);
        When when=new When(ui,t("支出日期"),old!=null?time(old,"date"):(dateEntry!=null?time(dateEntry,"when"):System.currentTimeMillis()),false);
        EditText note=field(ui,t("备注"),str(old,"note"),true);
        Spinner cat=gift?null:select(ui,t("类别"),EXPENSE_CATEGORIES,str(old,"category"));
        java.util.concurrent.Callable<JSONObject> makeDraft=()->{
            DiaryModel book=expensesFor(kind);
            if(old!=null && book.get("expensesV2",key)==null)throw new IllegalArgumentException("这笔支出已删除。");
            JSONObject e=cloned(book.get("expensesV2",key));
            put(e,"id",key);put(e,"kind",kind);put(e,"title",required(title,gift?"礼物名称":"项目"));
            put(e,"amount",positiveAmount(amount));put(e,"currency",currencyCode(code));put(e,"date",when.value);put(e,"note",text(note));
            put(e,"category",gift?"礼物":choice(cat));put(e,"dateID",dateID.isEmpty()?null:dateID);
            return e;
        };
        OnSave save=()->{JSONObject record=makeDraft.call();commitExpense(kind,d->d.save("expensesV2",record));};
        final Dialog[] shown=new Dialog[1];
        if(gift) {
            section(ui,t("礼物照片"));
            JSONArray photos=old==null?new JSONArray():array(old,"photos");
            if(photos.length()>0){
                gallery(ui,photos,photoStore("expensesV2"));
                String[] labels=new String[photos.length()];
                for(int i=0;i<labels.length;i++) labels[i]=tf("第 %1$d 张照片",i+1);
                action(ui,t("删除照片…"),()->chooseSheet(t("选择要删除的照片"),labels,-1,at->
                    confirm(t("删除这张礼物照片？"),t("只删除所选照片，礼物记录会保留。"),()->{
                        try {
                            JSONObject record=makeDraft.call();
                            commitExpense(kind,d->{d.save("expensesV2",record);d.removePhoto("expensesV2",key,photos.optString(at));});
                            afterDurable(()->{shown[0].dismiss();openGift(key);});
                        }catch(Exception e){error(message(e));}
                    })),false);
            } else hint(ui,t("还没有照片。拍照或选图前会先保存这条礼物记录。"));
            if(photos.length()<12) {
                action(ui,t("保存后拍照"),()->saveGiftAndContinue(shown[0],save,key,true),false);
                action(ui,t("保存后从相册选图"),()->saveGiftAndContinue(shown[0],save,key,false),false);
            } else hint(ui,t("已达到每条礼物 12 张照片上限。"));
        }
        if(!gift && old==null) {
            action(ui,t("保存并记下一笔"),()->{
                try {save.run();afterDurable(()->{shown[0].dismiss();expenseEditor(null,kind,dateID,back);});}
                catch(Exception e){error(message(e));}
            },false);
        }
        if(old!=null)action(ui,t("删除这笔支出"),()->confirm(t("永久删除？"),gift?t("会一并删除这条礼物的照片。"):t("只会删除这笔支出。"),()->{
            try { commitExpense(kind,d->d.remove("expensesV2",key));afterDurable(()->{
                shown[0].dismiss();toast(t("支出已删除。"));if(!gift)openDateByID(dateID,back);
            }); }
            catch(Exception e){error(message(e));}
        }),false);
        shown[0]=form(t(gift?"礼物支出":"约会支出"),ui,save,()->{if(!gift)openDateByID(dateID,back);});
    }
    private void saveGiftAndContinue(Dialog shown,OnSave save,String record,boolean camera) {
        try {
            save.run();afterDurable(()->{
                shown.dismiss();if(camera) takePhoto("expensesV2",record);else pickImages("expensesV2",record);
            });
        } catch(Exception e) { error(message(e)); }
    }
    private void openGift(String id) {
        JSONObject gift=expensesFor("送礼").get("expensesV2",id);
        if(gift!=null && "送礼".equals(str(gift,"kind"))) expenseEditor(gift,"送礼","");
    }
    private boolean lockEnabled(){return getSharedPreferences("privacy",MODE_PRIVATE).getBoolean("lock",false);}
    private boolean isLocked(){return lockEnabled()&&(!unlocked||privacyCover||lockGeneration!=AppLockTrips.PROCESS.generation());}
    private int lockGraceSeconds(){
        return AppLockRules.graceSeconds(getSharedPreferences("privacy",MODE_PRIVATE).getInt("graceSeconds",0));
    }
    private String lockGraceTitle(int seconds){
        switch(seconds){
            case 30:return t("30 秒");
            case 60:return t("1 分钟");
            case 300:return t("5 分钟");
            default:return t("立即");
        }
    }
    private void chooseLockGrace(){
        final int[] seconds={0,30,60,300};
        String[] titles=new String[seconds.length];
        int active=0;
        for(int i=0;i<seconds.length;i++){
            titles[i]=lockGraceTitle(seconds[i]);
            if(seconds[i]==lockGraceSeconds())active=i;
        }
        chooseSheet(t("离开后多久重新上锁"),titles,active,w->{
            getSharedPreferences("privacy",MODE_PRIVATE).edit().putInt("graceSeconds",seconds[w]).apply();
            RouteHandle current=pages.top();
            if(current!=null)current.dismiss();
            appLockSettings();
        });
    }
    private AppLockTrips.Pass privateTrip;
    private int privateTripRequest=-1;
    private boolean privateTripReturned;
    private long lockGeneration=-1,authGeneration=-1;
    private android.os.CancellationSignal authCancellation;
    private boolean inProtectedTrip(){return AppLockTrips.PROCESS.valid(privateTrip);}
    private void launchPrivateChild(Intent intent,int request){
        if(!started||isLocked()||intent.getComponent()==null)return;
        AppLockTrips.PROCESS.revoke(privateTrip);
        privateTrip=AppLockTrips.PROCESS.issue(getTaskId(),intent.getComponent().getClassName(),null);
        privateTripRequest=request;privateTripReturned=false;
        try{startActivityForResult(intent.putExtra(PrivatePartnerActivity.GATE,privateTrip.token),request);}
        catch(RuntimeException denied){
            AppLockTrips.PROCESS.revoke(privateTrip);privateTrip=null;privateTripRequest=-1;throw denied;
        }
    }
    private void launchPrivateExternal(Intent intent,int request){
        ignorePriorMirrorResult=false;
        launchingExternal=request;externalLaunchedAt=SystemClock.elapsedRealtime();externalResultReturned=false;
        try { startActivityForResult(intent,request); }
        catch(RuntimeException failure){clearPrivateExternal();throw failure;}
    }
    private void hideExternalWindows(){
        preservingExternalForm=true;
        ArrayList<Dialog> dialogs=new ArrayList<>(sheets);
        dialogs.addAll(privateDialogs);
        for(Dialog dialog:dialogs)if(dialog.isShowing()&&!suspendedWindows.contains(dialog)){
            suspendedWindows.add(dialog);
            dialog.hide(); // Do not dispatch OnDismiss, save, or navigation callbacks.
        }
    }
    private void restoreExternalWindows(){
        if(!preservingExternalForm||isLocked()||!started||!alive())return;
        ArrayList<Dialog> resume=new ArrayList<>(suspendedWindows);
        preservingExternalForm=false;
        if(pages.top()!=null)showScreen(pages.top().screen);
        try{
            for(Dialog dialog:resume){
                android.view.Window window=dialog.getWindow();
                if(window!=null&&window.getDecorView().isAttachedToWindow())dialog.show();
            }
        }finally{suspendedWindows.clear();}
    }
    private void clearPrivateExternal(){
        launchingExternal=-1;externalLaunchedAt=-1L;externalResultReturned=false;
    }
    private boolean externalInWindow(long now){
        return launchingExternal!=-1&&externalLaunchedAt>=0&&AppLockRules.externalInWindow(now-externalLaunchedAt);
    }
    private void setLock(boolean enabled){
        getSharedPreferences("privacy",MODE_PRIVATE).edit().putBoolean("lock",enabled).apply();
        unlocked=true;lockGeneration=AppLockTrips.PROCESS.generation();
        if(enabled)getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        ReminderReceiver.reschedule(this);redraw();
        toast(enabled?t("应用锁已开启。"):t("应用锁已关闭。"));
    }
    private void appLockSettings(){
        detail(t("应用锁"),(ui,d)->{
            hint(ui,t("用设备指纹、面容或锁屏密码保护打开手帐的入口。手帐文件不会因此另行加密；要加密导出的文件，请选择口令备份。"));
            entry(ui,t("离开后多久重新上锁"),tf("当前：%1$s",lockGraceTitle(lockGraceSeconds())),this::chooseLockGrace);
            hint(ui,t("从伴侣打开相机、相册或文件选择器后，2 分钟内返回通常无需再次验证。应用重启后始终需要验证。"));
            if(lockEnabled())action(ui,t("验证身份后关闭"),()->{d.dismiss();authenticate(true);},false);
            else action(ui,t("验证身份后开启"),()->{d.dismiss();authenticate(true);},true);
        });
    }
    @Override public void onConfigurationChanged(Configuration newConfig){
        super.onConfigurationChanged(newConfig);
        // Geometry/insets update in place. Keep an unsaved form/route alive through rotation and appearance changes.
        if(pages.top()==null&&sheets.isEmpty()&&!hasPrivateDialogs()&&editorOwner==null)redraw();
        else { night=(newConfig.uiMode&Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES;
            WindowChrome.appearance(getWindow(),night); }
    }
    @Override protected void onStart(){
        super.onStart();started=true;
        if(lockEnabled()){
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            if(stoppedAt>=0){
                long now=SystemClock.elapsedRealtime(), away=now-stoppedAt;
                boolean needFresh=lockGeneration!=AppLockTrips.PROCESS.generation()||!DeviceAuthentication.interactive(this);
                if(needFresh&&!authenticating)unlocked=false;
                boolean possibleExternal=!needFresh&&(externalInWindow(now)||inProtectedTrip()||privateTripReturned);
                ordinaryLockDue=AppLockRules.shouldLock(true,lockGraceSeconds(),away,false);
                if(AppLockRules.shouldLock(true,lockGraceSeconds(),away,possibleExternal))unlocked=false;
                // A matching result, not merely an in-flight request, activates the external exemption.
                privacyCover=unlocked&&possibleExternal&&ordinaryLockDue;
                redraw();
            }
        }else privacyCover=false;
        stoppedAt=-1L;
    }
    @Override protected void onPause(){
        chatResumed=false;chatEpoch++;journalHandler.removeCallbacks(chatRecoveryTick);
        super.onPause();
    }
    @Override protected void onStop(){
        if (aiChat != null) aiChat.leave();
        journalVisible.set(false);journalSchedule.stopped();endJournalTap();journalHandler.removeCallbacks(journalTick);stopJournalConnectionWatcher();
        privateEpoch++;journalHandler.removeCallbacks(privateBackupTick);
        if(backupSheet!=null){backupSheet.dismiss();backupSheet=null;}
        started=false;stoppedAt=SystemClock.elapsedRealtime();
        if(lockEnabled()){
            privacyCover=true;
            if(launchingExternal!=-1||preservingExternalForm||inProtectedTrip())hideExternalWindows();
            else{
                clearRoutes();
                for(SheetDialog dialog:new ArrayList<>(sheets))dialog.dismissImmediately();
                for(android.app.Dialog dialog:new ArrayList<>(privateDialogs))dialog.dismiss();
            }
            redraw();
        }
        super.onStop();
    }
    @Override protected void onDestroy(){
        journalVisible.set(false);journalHandler.removeCallbacks(journalTick);journalNetwork.shutdownNow();ideaNetwork.shutdownNow();musicNetwork.shutdownNow();rateNetwork.shutdownNow();
        AppLockTrips.PROCESS.revoke(privateTrip);
        if(authCancellation!=null)authCancellation.cancel();
        clearRoutes();
        for(SheetDialog dialog:new ArrayList<>(sheets))dialog.dismissImmediately();
        for(android.app.Dialog dialog:new ArrayList<>(privateDialogs))dialog.dismiss();
        for(Dialog dialog:suspendedWindows)dialog.dismiss();
        suspendedWindows.clear();
        if(exportPassword!=null){Arrays.fill(exportPassword,'\0');exportPassword=null;}
        DiaryStore.Imported staged=pendingImport;pendingImport=null;if(staged!=null)FILES.execute(staged::close);
        super.onDestroy();
    }
    private void showWhenUnlocked(Runnable action){
        if(!isLocked()&&started){action.run();return;}
        Runnable earlier=afterUnlock;afterUnlock=earlier==null?action:()->{earlier.run();action.run();};
    }
    @Override protected void onPostResume(){
        super.onPostResume();
        chatResumed=true;
        if(!journalVisible.getAndSet(true))journalSchedule.wake();
        startJournalConnectionWatcher();queueJournal(1000);
        reloadAccountHeader();
        if(privacyCover){
            boolean verifiedReturn=DeviceAuthentication.interactive(this)&&lockGeneration==AppLockTrips.PROCESS.generation()&&
                (privateTripReturned||externalResultReturned&&externalInWindow(SystemClock.elapsedRealtime()));
            if(ordinaryLockDue&&!verifiedReturn)unlocked=false;
            privacyCover=false;redraw();
        }
        privateTripReturned=false;
        if(externalResultReturned)clearPrivateExternal();
        ZoneId live=ZoneId.systemDefault();
        if(!zone.equals(live)){zone=live;dayFmt=dayFmt.withZone(zone);timeFmt=timeFmt.withZone(zone);redraw();}
        if(model!=null)ReminderReceiver.reschedule(this);
        if(refreshReminderDiagnostics!=null)refreshReminderDiagnostics.run();
        if(!isLocked())runAfterUnlock();
        maybeShowWelcome();
    }
    private void runAfterUnlock(){
        if(!started||isLocked()||!alive())return;
        queueChatRecovery(1500,false);
        schedulePrivateBackup(1200);
        restoreExternalWindows();
        Runnable pending=afterUnlock;afterUnlock=null;
        if(pending!=null)pending.run();
        returnFromContactWhenReady();
        openFromNotification(getIntent());
    }
    private void returnFromContactWhenReady(){
        if(!returnToChatHub||!started||isLocked()||model==null||checkingAccount)return;
        returnToChatHub=false;
        if(!model.archived()&&!onboardingRequired&&tab!=ConversationLayout.CHAT_HUB)
            switchMainTab(ConversationLayout.CHAT_HUB);
    }
    private Runnable verifiedAction;
    private void authenticate(boolean toggle){authenticate(toggle,null);}
    private void authenticate(boolean toggle,Runnable whenVerified){
        if(authenticating||!alive())return;
        if(!DeviceAuthentication.available(this)){
            error(lockEnabled()?t("应用锁需要设备锁屏密码。请先在系统设置中配置，再解锁。"):t("请先在系统设置中启用锁屏密码或图案。"));
            return;
        }
        authenticating=true;verifiedAction=whenVerified;authGeneration=AppLockTrips.PROCESS.generation();
        try{
            authCancellation=DeviceAuthentication.begin(this,appLanguage,toggle?DEVICE_CREDENTIAL+1:DEVICE_CREDENTIAL,
                ()->authSuccess(toggle),()->{authenticating=false;verifiedAction=null;if(alive()&&started)toast(t("身份验证未完成。"));});
        }catch(RuntimeException e){authenticating=false;verifiedAction=null;error(t("无法打开系统身份验证。"));}
    }
    private void authSuccess(boolean toggle){
        authenticating=false;authCancellation=null;
        if(!alive()||!DeviceAuthentication.interactive(this)||authGeneration!=AppLockTrips.PROCESS.generation()){verifiedAction=null;return;}
        unlocked=true;lockGeneration=AppLockTrips.PROCESS.generation();privacyCover=false;stoppedAt=-1L;
        if(toggle)setLock(!lockEnabled());else redraw();
        Runnable completion=verifiedAction;verifiedAction=null;
        if(completion!=null)showWhenUnlocked(completion);
        runAfterUnlock();
    }
    private boolean hasPrivateDialogs(){
        return JournalSchedule.hasOpenDialogs(privateDialogs,suspendedWindows,Dialog::isShowing);
    }
    private <D extends android.app.Dialog> D protect(D dialog){
        // List only live windows; hook all our Builder-created dialogs including nested actions.
        hasPrivateDialogs();
        if(lockEnabled()&&dialog.getWindow()!=null)dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        privateDialogs.add(dialog);
        return dialog;
    }
    private class PrivateBuilder extends AlertDialog.Builder{
        PrivateBuilder(){super(MainActivity.this);}
        @Override public AlertDialog create(){return protect(super.create());}
        @Override public AlertDialog show(){AlertDialog dialog=create();dialog.show();return dialog;}
    }
    private static final int CAPTURE_GRANTS=Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_READ_URI_PERMISSION;
    private void photoTools(LinearLayout ui,RouteHandle dialog,String group,String record,JSONArray photos){
        gallery(ui,photos,photoStore(group));
        if(photos.length()<32){
            action(ui,t("拍照"),()->{dialog.dismiss();takePhoto(group,record);},false);
            action(ui,t("从相册添加"),()->{dialog.dismiss();pickImages(group,record);},false);
        }else hint(ui,t("每条记录最多 32 张照片。"));
        if(photos.length()>0){
            String[] labels=new String[photos.length()];
            for(int i=0;i<labels.length;i++)labels[i]=tf("第 %1$d 张照片",i+1);
            action(ui,t("删除单张照片…"),()->chooseSheet(t("选择要删除的照片"),labels,-1,n->
                confirm(t("删除这张照片？"),t("只移除所选照片，原记录会保留。"),()->{
                    try{commitScoped(privateGroup(group),x->x.removePhoto(photoSection(group),record,photos.optString(n)),()->{});
                        afterDurable(()->{capsulePhotoChanged(group,record);dialog.dismiss();openPhotoRecord(group,record);});}
                    catch(Exception e){error(message(e));}
                })),false);
        }
    }
    private void capsulePhotoChanged(String group,String id){
        if("journals".equals(group)&&disk.isMirror()&&time(model.get("journals",id),"unlock")!=0)
            schedulePrivateBackup(6000);
    }
    private void openPhotoRecord(String group,String id){
        showWhenUnlocked(()->{
            if(model==null)return;
            if("profile".equals(group)){if(!model.archived())profile();return;}
            DiaryModel source=privateGroup(group)?personalBook():model;
            JSONObject item=source==null?null:source.get(photoSection(group),id);
            if(item==null)return;
            if(model.archived()&&!"dates".equals(group))return;
            switch(group){
                case "dates":dateDetail(item);break;
                case "capsules":case "journals":journalDetail(item);break;
                case "wishes":wishDetail(item);break;
                case "goals":goalDetail(item);break;
                case "expensesV2":openGift(id);break;
            }
        });
    }
    private void takePhoto(String group,String record) {
        if(busy){toast(t("请等当前文件任务完成。"));return;}
        try {
            cameraUri=GiftCaptureProvider.prepare(this);cameraGroup=group;cameraRecord=record;
            Intent i=new Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT,cameraUri);
            i.setClipData(ClipData.newRawUri("partner-photo",cameraUri)); i.addFlags(CAPTURE_GRANTS);
            launchPrivateExternal(i,GIFT_CAMERA);
        } catch(Exception e) {
            Uri file=cameraUri;cameraUri=null;cameraGroup="";cameraRecord="";
            if(file!=null){revokeUriPermission(file,CAPTURE_GRANTS);GiftCaptureProvider.forget(this,file);}
            openPhotoRecord(group,record);error(t("无法打开相机。记录已保留，可以改用从相册选图。"));
        }
    }
    private void handleCapture(int result,Intent data) {
        Uri file=cameraUri;String group=cameraGroup,record=cameraRecord;cameraUri=null;cameraGroup="";cameraRecord="";
        if(file!=null)revokeUriPermission(file,CAPTURE_GRANTS);
        if(result!=RESULT_OK||group.isEmpty()||record.isEmpty()){
            GiftCaptureProvider.forget(this,file);
            if(!group.isEmpty()&&!record.isEmpty())openPhotoRecord(group,record);
            return;
        }
        Object returned=data==null||data.getExtras()==null?null:data.getExtras().get("data");
        Bitmap small=returned instanceof Bitmap?(Bitmap)returned:null;
        final DiaryStore source=photoStore(group);
        busy=true;
        FILES.execute(()->{
            List<String> keys=new ArrayList<>();
            try {
                byte[] jpeg;
                if(file!=null&&GiftCaptureProvider.hasBytes(this,file))jpeg=DiaryStore.picture(this,file);
                else if(small!=null)jpeg=DiaryStore.encodeJpeg(small);
                else throw new IllegalArgumentException("相机没有返回照片。");
                keys.add(source.savePhoto(jpeg));
            }catch(Exception ignored){}finally{GiftCaptureProvider.forget(this,file);}
            runOnUiThread(()->savePhotos(group,record,source,keys,0));
        });
    }
    private void savePhotos(String group,String record,DiaryStore source,List<String> keys,int failed){
        busy=false;
        if(!alive()){discardPhotos(source,keys);return;}
        if(keys.isEmpty()){openPhotoRecord(group,record);showWhenUnlocked(()->error(t("无法读取照片。原记录已保留。")));return;}
        try{
            commitScoped(privateGroup(group),d->{
                if("profile".equals(group)){
                    if(keys.size()!=1||!("firstPhoto".equals(record)||"secondPhoto".equals(record)))throw new IllegalArgumentException("照片编号无效。");
                    put(d.media,keys.get(0),keys.get(0));put(d.profile(),record,keys.get(0));
                }else d.addPhotos(photoSection(group),record,keys);
            },()->{
                for(String id:keys)try{source.discardPhoto(id);}catch(RuntimeException ignored){}
            });
            afterDurable(()->{
                capsulePhotoChanged(group,record);
                openPhotoRecord(group,record);
                toast(failed>0?tf("已保存可读取的照片，有 %1$d 张未导入。",failed):t("照片已保存。"));
            });
        }catch(Exception e){discardPhotos(source,keys);openPhotoRecord(group,record);showWhenUnlocked(()->error(message(e)));}
    }
    private void discardPhotos(DiaryStore source,List<String> ids){if(!ids.isEmpty())FILES.execute(()->{for(String id:ids)source.discardPhoto(id);});}
    private void gallery(LinearLayout ui,JSONArray photos){gallery(ui,photos,disk);}
    private void gallery(LinearLayout ui,JSONArray photos,DiaryStore source){
        if(photos.length()==0)return;
        List<String> ids=new ArrayList<>();
        for(int i=0;i<photos.length();i++){String id=photos.optString(i);if(!id.isEmpty()&&!ids.contains(id))ids.add(id);}
        android.widget.HorizontalScrollView scroll=new android.widget.HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);LinearLayout row=row();scroll.addView(row);
        for(int i=0;i<Math.min(ids.size(),32);i++){
            final int index=i;
            ImageView image=photoTile(ids.get(i),i,false,source);
            LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(dp(90),dp(90));
            p.setMarginEnd(dp(8));p.topMargin=dp(5);p.bottomMargin=dp(5);
            row.addView(image,p);image.setOnClickListener(v->showPhotos(ids,index,source));
        }
        ui.addView(scroll,-1,dp(103));
    }
    private ImageView photoTile(String id,int number,boolean square){return photoTile(id,number,square,disk);}
    private ImageView photoTile(String id,int number,boolean square,DiaryStore source){
        final DiaryStore visible=disk;
        ImageView image=new ImageView(this){
            private boolean loading;
            @Override protected void onMeasure(int width,int height){
                if(square&&MeasureSpec.getMode(width)==MeasureSpec.EXACTLY)
                    super.onMeasure(width,MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(width),MeasureSpec.EXACTLY));
                else super.onMeasure(width,height);
            }
            @Override protected void onDraw(android.graphics.Canvas canvas){
                super.onDraw(canvas);
                if(!loading&&getGlobalVisibleRect(new android.graphics.Rect())){
                    loading=true;
                    if(!loadBitmap(this,id,360,null,null,source,visible))postDelayed(()->{loading=false;invalidate();},160);
                }
            }
        };
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);image.setContentDescription(tf("查看照片 %1$s",number+1));
        image.setBackground(round(soft,square?9:13));image.setClipToOutline(true);
        return image;
    }
    private void showPhotos(List<String> originals,int index){showPhotos(originals,index,disk);}
    private void showPhotos(List<String> originals,int index,DiaryStore source){
        final DiaryStore visible=disk;
        if(isLocked()||originals.isEmpty()||index<0||index>=originals.size())return;
        List<String> photos=new ArrayList<>(originals);
        android.app.Dialog viewer=protect(new android.app.Dialog(this,android.R.style.Theme_Material_NoActionBar_Fullscreen));
        LinearLayout frame=column();frame.setBackgroundColor(Color.BLACK);
        LinearLayout toolbar=row();
        ImageButton close=new ImageButton(this);close.setImageResource(R.drawable.ic_memory_close);close.setColorFilter(Color.WHITE);
        close.setBackgroundColor(Color.TRANSPARENT);close.setContentDescription(t("关闭"));
        close.setOnClickListener(v->viewer.dismiss());
        toolbar.addView(close,new LinearLayout.LayoutParams(dp(48),dp(48)));
        TextView counter=label("",15,Color.WHITE,true);counter.setGravity(Gravity.CENTER);
        toolbar.addView(counter,new LinearLayout.LayoutParams(0,dp(48),1));
        ImageButton prev=new ImageButton(this),next=new ImageButton(this);
        prev.setImageResource(R.drawable.ic_memory_prev);next.setImageResource(R.drawable.ic_memory_next);
        prev.setContentDescription(t("上一张照片"));next.setContentDescription(t("下一张照片"));
        for(ImageButton button:new ImageButton[]{prev,next}){
            button.setColorFilter(Color.WHITE);button.setBackgroundColor(Color.TRANSPARENT);
            toolbar.addView(button,new LinearLayout.LayoutParams(dp(48),dp(48)));
        }
        frame.addView(toolbar,-1,dp(48));
        FrameLayout stage=new FrameLayout(this);frame.addView(stage,new LinearLayout.LayoutParams(-1,0,1));
        viewer.setContentView(frame);
        android.view.Window window=viewer.getWindow();
        if(window!=null)window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.BLACK));
        viewer.show();
        if(window!=null){
            window.setLayout(-1,-1);
            setPhotoImmersive(window);
        }
        final int[] current={index};
        java.util.function.IntConsumer[] slide=new java.util.function.IntConsumer[1];
        slide[0]=delta->{
            int destination=current[0]+delta;
            if(!viewer.isShowing()||isLocked()||destination<0||destination>=photos.size())return;
            current[0]=destination;stage.removeAllViews();
            ZoomPhotoView image=new ZoomPhotoView(this,d->slide[0].accept(d));
            image.setContentDescription(tf("照片 %1$s / %2$s",destination+1,photos.size()));
            stage.addView(image,new FrameLayout.LayoutParams(-1,-1));
            TextView loading=label(t("正在加载照片…"),14,Color.WHITE,false);
            loading.setGravity(Gravity.CENTER);
            FrameLayout.LayoutParams caption=new FrameLayout.LayoutParams(-1,-2,Gravity.CENTER);
            stage.addView(loading,caption);
            Runnable read=new Runnable(){
                @Override public void run(){
                    if(!viewer.isShowing()||!image.isAttachedToWindow()||isLocked())return;
                    if(!loadBitmap(image,photos.get(destination),1680,()->{
                        if(image.isAttachedToWindow())stage.removeView(loading);
                    },()->{
                        if(image.isAttachedToWindow())loading.setText(t("这张照片无法打开。"));
                    },source,visible))image.postDelayed(this,120);
                }
            };
            image.post(read);
            counter.setText((destination+1)+" / "+photos.size());
            prev.setEnabled(destination>0);next.setEnabled(destination<photos.size()-1);
            prev.setAlpha(prev.isEnabled()?1:.3f);next.setAlpha(next.isEnabled()?1:.3f);
        };
        prev.setOnClickListener(v->slide[0].accept(-1));next.setOnClickListener(v->slide[0].accept(1));
        slide[0].accept(0);
    }
    private void setPhotoImmersive(android.view.Window window){
        WindowChrome.immersive(window);
    }
    private boolean loadBitmap(ImageView view,String id,int maximum){return loadBitmap(view,id,maximum,null,null);}
    private boolean loadBitmap(ImageView view,String id,int max,Runnable attachedSuccess,Runnable attachedError){
        return loadBitmap(view,id,max,attachedSuccess,attachedError,disk,disk);
    }
    private boolean loadBitmap(ImageView view,String id,int max,Runnable attachedSuccess,Runnable attachedError,
                               DiaryStore source,DiaryStore visible){
        String key=(source.isMirror()?source.scope():"private")+":"+id+":"+max;
        Bitmap cached=photoCache.get(key);
        if(cached!=null){view.setImageBitmap(cached);if(attachedSuccess!=null)attachedSuccess.run();return true;}
        new ThumbnailRequest(view,id,max,key,source,visible,attachedSuccess,attachedError).enqueue();
        return true;
    }
    private final class ThumbnailRequest implements View.OnAttachStateChangeListener {
        private final ImageView view;
        private final String id,key;
        private final int max;
        private final DiaryStore source,visible;
        private final Runnable success,decodeError;
        private volatile boolean attached;
        private volatile int generation;
        ThumbnailRequest(ImageView view,String id,int max,String key,DiaryStore source,DiaryStore visible,Runnable success,Runnable decodeError){
            this.view=view;this.id=id;this.max=max;this.key=key;this.source=source;this.visible=visible;
            this.success=success;this.decodeError=decodeError;
        }
        void enqueue(){
            view.addOnAttachStateChangeListener(this);
            if(view.isAttachedToWindow())onViewAttachedToWindow(view);
        }
        @Override public void onViewAttachedToWindow(View ignored){attached=true;generation++;submit();}
        @Override public void onViewDetachedFromWindow(View ignored){attached=false;generation++;}
        private void submit(){
            // Only a View attached to the active Activity may retry; detached work never decodes.
            Bitmap cached=photoCache.get(key);
            if(cached!=null){finish(cached);return;}
            int ticket=generation;
            THUMBNAILS.offer(()->attached&&ticket==generation,()->{
                Bitmap image=null;
                try{image=source.bitmap(id,max);}catch(Exception ignored){}
                if(image!=null)photoCache.put(key,image);
                Bitmap loaded=image;runOnUiThread(()->{if(ticket==generation)finish(loaded);});
            },()->runOnUiThread(()->{
                if(alive()&&disk==visible&&attached&&ticket==generation)view.postDelayed(()->{
                    if(alive()&&disk==visible&&attached&&ticket==generation)submit();
                },150);
            }));
        }
        private void finish(Bitmap image){
            if(!alive()||disk!=visible){view.removeOnAttachStateChangeListener(this);return;}
            if(!attached)return; // A retained form may attach again; its current request is renewed there.
            if(isLocked()){
                showWhenUnlocked(()->{if(alive()&&disk==visible&&attached)submit();});
                return;
            }
            view.removeOnAttachStateChangeListener(this);
            if(image!=null){view.setImageBitmap(image);if(success!=null)success.run();}
            else if(decodeError!=null)decodeError.run();
        }
    }
    private void pickImages(String section,String record) {
        if(busy){toast(t("请等当前文件任务完成。"));return;}
        imageGroup=section;imageRecord=record;
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE,!"profile".equals(section));
        try{launchPrivateExternal(i,IMAGE);}catch(Exception e){
            imageGroup="";imageRecord="";openPhotoRecord(section,record);error(t("这个设备没有可用的文件选择器。"));
        }
    }
    // Runs independently of paired-journal delivery and chat. Neither the
    // encryption pass nor a network timeout occupies the local editor queue.
    private static final java.util.concurrent.ExecutorService PRIVATE_IO=java.util.concurrent.Executors.newSingleThreadExecutor();
    private volatile long privateEpoch;
    private final PrivateBackup.Schedule privateSchedule=new PrivateBackup.Schedule();
    private boolean privateRunning,privateDirty;
    private Dialog backupSheet;
    private static boolean cloudConfigured(){
        String origin=SyncPilot.CONTACT_PREFERRED_ORIGIN;
        return origin!=null&&origin.matches("https://partner-contact-direct(?:-[a-z0-9]+)?[.]pages[.]dev");
    }
    private void showBackupSheet(SheetDialog sheet,Runnable clear){
        sheet.setOnDismissListener(d->{
            if(backupSheet==sheet)backupSheet=null;
            if(clear!=null)clear.run();
        });
        backupSheet=sheet;sheet.show();
    }
    private boolean privateReady(){return alive()&&started&&journalVisible.get()&&!isLocked()&&model!=null;}
    private void schedulePrivateBackup(long delay){
        if(!cloudConfigured()||!privateReady())return;
        if(privateRunning){privateDirty=true;return;}
        long wait=privateSchedule.delay(SystemClock.elapsedRealtime(),delay);
        journalHandler.removeCallbacks(privateBackupTick);
        journalHandler.postDelayed(privateBackupTick,wait);
    }
    private final Runnable privateBackupTick=()->sendPrivateBackup(false);
    private PrivateCloud cloudSession(long epoch)throws Exception{
        return new PrivateCloud(getApplicationContext(),()->epoch==privateEpoch&&journalVisible.get());
    }
    private void sendPrivateBackup(boolean manual){
        if(!cloudConfigured()||!privateReady()||privateRunning)return;
        if(privateSchedule.throttled(SystemClock.elapsedRealtime())){
            if(manual)toast(privateError(429));
            schedulePrivateBackup(1500);return;
        }
        if(busy||waitingForWrite||receivingMirror||backupSheet!=null&&backupSheet.isShowing()){
            schedulePrivateBackup(4000);return;
        }
        long epoch=privateEpoch;
        privateRunning=true;privateDirty=false;privateSchedule.begin();
        if(manual)toast(t("正在准备备份…"));
        PRIVATE_IO.execute(()->{
            int status=0;
            try{
                PrivateCloud session=cloudSession(epoch);
                if(session.active())session.upload();
            }catch(Exception failure){status=PrivateCloud.issue(failure);}
            catch(OutOfMemoryError large){status=413;}
            final int result=status;
            runOnUiThread(()->{
                privateRunning=false;
                long now=SystemClock.elapsedRealtime();
                boolean reconnected=privateSchedule.finish(now,result);
                if(!privateReady())return;
                if(reconnected)schedulePrivateBackup(1200);
                else if(privateDirty||result==409)schedulePrivateBackup(5000);
                else if(result<0||result==429||result>=500)schedulePrivateBackup(90_000);
                if(manual&&epoch==privateEpoch){
                    if(result==0)openPrivateBackup();else error(privateError(result));
                }
            });
        });
    }
    private String privateError(int issue){
        switch(issue){
            case 401:case 403:return t("请先登录本人账号并完善资料。");
            case 404:return t("未找到匹配的备份，请核对账号和恢复密钥。");
            case 409:return t("本机数据或账号已改变，请重新操作。");
            case 412:return t("云端备份已变化，已停止上传。请先导出本机备份，再用原密钥恢复。");
            case 413:return t("个人备份过大，请先导出本地备份。云端上限为 64 MiB。");
            case 429:return t("操作过于频繁，请稍后再试。");
            default:return t("个人备份未完成，请检查网络、恢复密钥和本机空间。");
        }
    }
    private void openPrivateBackup(){
        if(!cloudConfigured()){toast(t("此版本尚未接入个人云备份。"));return;}
        if(!privateReady())return;
        if(privateRunning){toast(t("正在处理文件。"));return;}
        long epoch=privateEpoch;
        boolean limited=privateSchedule.throttled(SystemClock.elapsedRealtime());
        privateRunning=true;
        PRIVATE_IO.execute(()->{
            try{
                PrivateCloud session=new PrivateCloud(getApplicationContext(),()->epoch==privateEpoch&&journalVisible.get(),limited?null:token->{
                    runOnUiThread(()->{if(epoch==privateEpoch&&privateReady())toast(t("正在读取账户…"));});
                    return SyncPilot.accountProfile(token);
                });
                runOnUiThread(()->{
                    endPrivateWork();
                    if(epoch!=privateEpoch||!privateReady())return;
                    if(accountHeader==null||accountHeader.number==null)reloadAccountHeader();
                    showPrivateBackup(session);
                });
            }catch(PrivateCloud.SignedOut e){
                if(!limited)privateFailure(epoch,e);
                else runOnUiThread(()->{
                    endPrivateWork();
                    if(epoch==privateEpoch&&privateReady())toast(privateError(429));
                });
            }catch(Exception e){privateFailure(epoch,e);}
        });
    }
    private void endPrivateWork(){
        privateRunning=false;
        if(privateDirty){privateDirty=false;schedulePrivateBackup(2500);}
    }
    private void privateFailure(long epoch,Exception failure){
        int status=PrivateCloud.issue(failure);
        runOnUiThread(()->{
            if(status==429)privateSchedule.rateLimited(SystemClock.elapsedRealtime());
            endPrivateWork();
            if(epoch==privateEpoch&&privateReady())error(privateError(status));
        });
    }
    private String privateScope(){
        return t("开启后，回到应用或网络恢复时会自动加密备份本机私人手帐、礼物、胶囊、照片和此账号的历史轨迹。不会发送给伴侣。");
    }
    private void showPrivateBackup(PrivateCloud session){
        PrivateBackup.State state=session.state;
        LinearLayout area=dialogBody();
        SheetDialog sheet=new SheetDialog(t("个人加密云备份"),area,null,null,true);
        section(area,tf("伴侣 ID · %1$s",session.number));
        hint(area,privateScope());
        hint(area,t("恢复需要本人登录和独立恢复密钥。密钥丢失后无法找回。"));
        hint(area,t("删除账号后，云端仍保留加密的私人备份，但无法再通过原账号恢复。"));
        section(area,t(session.active()&&state!=null&&!state.conflict?"自动云备份已开启":"自动云备份已暂停"));
        if(state!=null&&state.saved>0)
            hint(area,tf("最近的备份版本 · %1$s",java.text.DateFormat.getDateTimeInstance().format(new java.util.Date(state.saved))));
        if(state!=null&&state.issue!=0)hint(area,privateError(state.issue));
        if(session.active()){
            if(!state.conflict)action(area,t("立即云备份"),()->{sheet.dismiss();sendPrivateBackup(true);},true);
            action(area,t("暂停自动云备份"),()->{sheet.dismiss();setPrivateConsent(session,false,null);},false);
        }else if(state==null||!state.conflict){
            action(area,t("开启个人云备份"),()->{sheet.dismiss();confirmPrivateConsent(session);},true);
        }
        action(area,t("用恢复密钥下载"),()->{sheet.dismiss();askPrivateKey(session);},false);
        showBackupSheet(sheet,null);
    }
    private void confirmPrivateConsent(PrivateCloud session){
        String generated=session.state==null?PrivateBackup.generate():null;
        LinearLayout area=dialogBody();
        section(area,tf("伴侣 ID · %1$s",session.number));hint(area,privateScope());
        if(generated!=null){
            hint(area,t("请单独抄存以下 64 位密钥，不要发给任何人。丢失后无法找回。"));
            TextView key=label(generated.replaceAll("(.{16})(?!$)","$1\n"),17,ink,true);
            key.setTypeface(Typeface.MONOSPACE);key.setSaveEnabled(false);
            key.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
            area.addView(key,-1,-2);
        }
        android.widget.CheckBox saved=new android.widget.CheckBox(this);
        saved.setText(t("我已保存恢复密钥，并同意备份上述内容"));
        saved.setTextColor(ink);saved.setSaveEnabled(false);area.addView(saved,-1,-2);
        SheetDialog sheet=new SheetDialog(t("个人加密云备份"),area,t("开启"),(dialog,v)->{
            if(!saved.isChecked()){saved.setError(t("请先确认已保存密钥。"));return;}
            dialog.dismiss();setPrivateConsent(session,true,generated);
        },true);
        showBackupSheet(sheet,area::removeAllViews);
    }
    private void setPrivateConsent(PrivateCloud session,boolean enabled,String generated){
        if(!privateReady()||privateRunning)return;
        long epoch=privateEpoch;
        privateRunning=true;
        PRIVATE_IO.execute(()->{
            try{
                session.consent(enabled,generated);
                runOnUiThread(()->{
                    endPrivateWork();
                    if(epoch!=privateEpoch||!privateReady())return;
                    if(enabled)sendPrivateBackup(true);else toast(t("自动云备份已暂停"));
                });
            }catch(Exception e){privateFailure(epoch,e);}
        });
    }
    private void askPrivateKey(PrivateCloud session){
        if(privateSchedule.throttled(SystemClock.elapsedRealtime())){toast(privateError(429));return;}
        LinearLayout area=dialogBody();
        section(area,tf("伴侣 ID · %1$s",session.number));
        hint(area,t("下载并核对后，还需确认才会替换本机私人手帐。"));
        EditText input=field(area,t("64 位恢复密钥"),"",false);
        input.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        input.setSaveEnabled(false);input.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        SheetDialog sheet=new SheetDialog(t("用恢复密钥下载"),area,t("读取"),(dialog,v)->{
            String recovery=input.getText().toString().trim().replaceAll("\\s+","");
            if(!PrivateBackup.validKey(recovery)){input.setError(t("请输入 64 位小写十六进制密钥。"));return;}
            if(!privateReady()||privateRunning)return;
            dialog.dismiss();privateRunning=true;
            long epoch=privateEpoch;
            toast(t("正在核对个人备份…"));
            PRIVATE_IO.execute(()->{
                try{
                    PrivateCloud.Prepared ready=session.download(recovery);
                    runOnUiThread(()->{
                        endPrivateWork();
                        if(epoch!=privateEpoch||!privateReady()){PRIVATE_IO.execute(ready::close);return;}
                        confirmPrivateRestore(ready);
                    });
                }catch(Exception e){privateFailure(epoch,e);}
                catch(OutOfMemoryError large){privateFailure(epoch,new PrivateBackup.TooLarge());}
            });
        },true);
        showBackupSheet(sheet,()->input.getText().clear());
    }
    private void confirmPrivateRestore(PrivateCloud.Prepared ready){
        long epoch=privateEpoch;
        boolean[] accepted={false};
        AlertDialog dialog=new PrivateBuilder().setTitle(t("确认替换本机私人手帐？"))
            .setMessage(tf("备份中有 %1$d 次约会、%2$d 张照片和 %3$d 条轨迹。将替换私人手帐及同一约会的轨迹。共同手帐不变，自动云备份将暂停。",
                ready.staged.model.list("dates").size(),ready.staged.model.usedMedia().size(),ready.tracks.size()))
            .setNegativeButton(t("取消"),null).setPositiveButton(t("确认替换"),(d,w)->{
                DiaryModel local=disk.isMirror()?personalExpenses:model;
                if(!privateReady()||epoch!=privateEpoch||busy||privateRunning||waitingForWrite||receivingMirror||
                    local==null||local.archived()||editorOwner!=null||pages.top()!=null){
                    error(t("现在无法替换手帐。"));return;
                }
                accepted[0]=true;privateRunning=true;busy=true;showBackupProgress(t("正在恢复备份…"));
                PRIVATE_IO.execute(()->{
                    boolean done=false;
                    try{ready.apply();done=true;rememberBackupBaseline(ready.staged.model);}
                    catch(Exception | OutOfMemoryError failure){/* Show only a generic, localized error. */}
                    finally{ready.close();}
                    final boolean restored=done;
                    runOnUiThread(()->{
                        if(!alive())return;
                        busy=false;endPrivateWork();closeBackupProgress();
                        if(restored){
                            if(disk.isMirror())personalExpenses=ready.staged.model;
                            else{disk=ready.disk;model=ready.staged.model;}
                            photoCache.evictAll();redraw();showWhenUnlocked(()->toast(t("备份已恢复。")));
                        }else showWhenUnlocked(()->error(t("现在无法替换手帐。")));
                    });
                });
            }).create();
        if(dialog.getWindow()!=null)dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.setOnDismissListener(d->{if(backupSheet==dialog)backupSheet=null;if(!accepted[0])PRIVATE_IO.execute(ready::close);});
        backupSheet=dialog;showDangerConfirmation(dialog);
    }

    private SharedPreferences backupPrefs(){return getSharedPreferences("backupNudge",MODE_PRIVATE);}
    private int backupInterval(){return BackupNudge.interval(backupPrefs().getInt("days",BackupNudge.DEFAULT_DAYS));}
    /** Set only on the serial worker after a successful load or durable change. */
    private void rememberBackupBaseline(DiaryModel source){
        journalHandler.post(()->schedulePrivateBackup(6000));
        SharedPreferences p=backupPrefs();
        long first=p.getLong("firstContentAt",0);
        if(BackupNudge.hasContent(source)){
            if(first<=0)p.edit().putLong("firstContentAt",System.currentTimeMillis()).apply();
        }else if(first>0)p.edit().remove("firstContentAt").apply();
    }
    private void backupPrompt(LinearLayout target,long now){
        SharedPreferences prefs=backupPrefs();
        long last=prefs.getLong("lastBackupAt",0);
        int interval=backupInterval();
        if(!BackupNudge.shouldPrompt(prefs.getBoolean("enabled",true),BackupNudge.hasContent(model),
                last,prefs.getLong("firstContentAt",0),now,interval))return;
        LinearLayout banner=card(target,soft);
        banner.addView(label(t("备份提醒"),17,ink,true));
        hint(banner,last>0?tf("上次成功导出在 %1$s，已超过 %2$d 天。",date(last),interval)
            :tf("已有 %1$d 天没有在这个版本导出备份。",interval));
        action(banner,t("现在导出"),this::exportPicker,true);
        action(banner,t("关闭备份提示"),()->{
            backupPrefs().edit().putBoolean("enabled",false).apply();redraw();
        },false);
    }
    private void editBackupNudge(){
        SharedPreferences prefs=backupPrefs();
        LinearLayout ui=dialogBody();
        Switch enabled=new Switch(this);enabled.setText(t("提醒我手动备份"));
        enabled.setChecked(prefs.getBoolean("enabled",true));ui.addView(enabled,-1,dp(48));
        EditText days=field(ui,t("距上次成功导出多少天提示（1–365）"),Integer.toString(backupInterval()),false);
        days.setInputType(InputType.TYPE_CLASS_NUMBER);
        long last=prefs.getLong("lastBackupAt",0);
        hint(ui,last>0?tf("上次成功导出：%1$s",date(last)):t("当前版本尚未记录成功导出。"));
        hint(ui,t("只在首页和设置内显示，不自动备份，也不发送系统通知。"));
        form(t("备份提醒"),ui,()->{
            String raw=text(days);
            if(!raw.matches("[0-9]{1,3}")||Integer.parseInt(raw)<1||Integer.parseInt(raw)>365)
                throw new IllegalArgumentException("请输入 1–365 天。");
            prefs.edit().putBoolean("enabled",enabled.isChecked()).putInt("days",Integer.parseInt(raw)).apply();
            redraw();
        });
    }
    private void exportPicker(){
        if(busy||model==null){toast(t("正在处理文件。"));return;}
        LinearLayout body=dialogBody();
        hint(body,t("普通备份可直接读取。口令加密备份需要在新版安卓「伴侣」输入同一口令恢复；没有找回方式。"));
        SheetDialog sheet=new SheetDialog(t("导出本地备份"),body,null,null,false);
        action(body,t("口令加密"),()->{sheet.dismissImmediately();askPassword(true,this::startExport);},true);
        action(body,t("普通备份"),()->{sheet.dismissImmediately();startExport(null);},false);
        sheet.show();
    }
    private void askPassword(boolean creating,java.util.function.Consumer<char[]> use){
        LinearLayout body=dialogBody();
        EditText input=field(body,creating?t("备份口令（至少 12 个字符）"):t("备份口令"),"",false);
        input.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setSaveEnabled(false);
        EditText repeated=creating?field(body,t("再输入一次"),"",false):null;
        if(repeated!=null){repeated.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);repeated.setSaveEnabled(false);}
        SheetDialog sheet=new SheetDialog(t(creating?"设置备份口令":"解锁备份"),body,t(creating?"继续":"读取"),(dialog,v)->{
            int length=input.length();
            if(length==0||length>1024||(creating&&length<12)){
                input.setError(creating?t("请输入 12–1024 个字符。"):t("请输入有效口令。"));return;
            }
            if(creating&&!TextUtils.equals(input.getText(),repeated.getText())){repeated.setError(t("两次输入不一致。"));return;}
            char[] chars=new char[length];input.getText().getChars(0,length,chars,0);
            dialog.dismissImmediately();use.accept(chars);
        },true);
        sheet.setOnDismissListener(d->{input.getText().clear();if(repeated!=null)repeated.getText().clear();});
        sheet.show();
    }
    private void clearExportPassword(){
        if(exportPassword!=null)Arrays.fill(exportPassword,'\0');
        exportPassword=null;exportEncrypted=false;
    }
    private void startExport(char[] password){
        if(busy){if(password!=null)Arrays.fill(password,'\0');toast(t("正在处理文件。"));return;}
        clearExportPassword();exportPassword=password;exportEncrypted=password!=null;
        Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType(exportEncrypted?"application/octet-stream":"application/json")
            .putExtra(Intent.EXTRA_TITLE,t(exportEncrypted?"伴侣-加密备份.partnerbackup":"伴侣-Android备份.json"));
        try{launchPrivateExternal(i,EXPORT);}catch(Exception e){clearExportPassword();error(t("没有可用的文件保存位置。"));}
    }
    private void importPicker(){
        if(disk.isMirror()){toast(t("请在私人手帐中恢复备份。"));return;}
        if(model.archived()){error(t("手帐已封存，不能替换历史记录。"));return;}
        if(busy){toast(t("正在处理文件。"));return;}
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        try{launchPrivateExternal(i,IMPORT);}catch(Exception e){error(t("没有可用的文件选择器。"));}
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==privateTripRequest&&privateTripRequest>=0){
            privateTripReturned=AppLockTrips.PROCESS.consumeReturn(privateTrip);
            AppLockTrips.PROCESS.revoke(privateTrip);privateTrip=null;privateTripRequest=-1;
        }
        if(request==CYCLE_RESULT || request==GEMINI_RESULT)return;
        if(request==WELCOME_RESULT){
            welcomeOpened=false;
            if(result!=RESULT_OK){finish();return;}
            onboardingRequired=false;redraw();
            reloadAccountHeader();journalSchedule.wake();queueJournal(1000);return;
        }
        if(request==ACCOUNT_RESULT){reloadAccountHeader();journalSchedule.wake();queueJournal(1000);return;}
        if(request==JOURNAL_SETTINGS_RESULT){
            if(result==RESULT_OK&&data!=null&&data.getBooleanExtra("privateDiaryRequired",false)&&disk.isMirror()){
                disk=new DiaryStore(getApplicationContext());
                mirrorStamp=null;personalExpenses=null;receiveScope=null;receiveAccount=null;journalState="";
                afterUnlock=null;writeSuccess=null;photoCache.evictAll();scrollPositions.clear();clearRoutes();
                for(SheetDialog sheet:new ArrayList<>(sheets))sheet.dismissImmediately();
                for(Dialog dialog:new ArrayList<>(privateDialogs))dialog.dismiss();
                for(Dialog dialog:new ArrayList<>(suspendedWindows))dialog.dismiss();
                suspendedWindows.clear();preservingExternalForm=false;
                tab=0;planMode=0;memoriesMode=0;open();
            }
            String requested=data==null?null:data.getStringExtra("receiveScope");
            if(result==RESULT_OK&&SharedCipher.isID(requested)){
                receiveScope=requested;receiveAccount=data.getStringExtra("receiveAccount");tab=0;
                journalState="正在准备从头接收云端记录。";
                if(started&&!isLocked())redraw();
            }
            reloadAccountHeader();journalSchedule.wake();queueJournal(1000);return;
        }
        if(request==CONTACT_RESULT){
            contactInFlight=false;
            returnToChatHub=ConversationLayout.returnToHub(contactFromChat,result==RESULT_OK&&data!=null&&
                data.getBooleanExtra(ConversationLayout.RETURN_TO_HUB,false));
            contactFromChat=false;
            return;
        }
        if(request==FOOTPRINT_RESULT){receiveFootprint(result,data);return;}
        if(ignorePriorMirrorResult&&(request==IMAGE||request==EXPORT||request==IMPORT||request==GIFT_CAMERA||request==FILE_CARD)){
            ignorePriorMirrorResult=false;
            if(request==GIFT_CAMERA&&cameraUri!=null){
                Uri old=cameraUri;cameraUri=null;
                revokeUriPermission(old,CAPTURE_GRANTS);GiftCaptureProvider.forget(this,old);
            }
            return;
        }
        if(AppLockRules.matchesExternalResult(launchingExternal,request))externalResultReturned=true;
        if(request==DEVICE_CREDENTIAL||request==DEVICE_CREDENTIAL+1){
            authenticating=false;if(result==RESULT_OK)authSuccess(request==DEVICE_CREDENTIAL+1);else verifiedAction=null;return;
        }
        if(!isExternalDocument(request))return;
        if(model==null&&bootError==null&&request!=FILE_CARD){
            afterLoad=()->showWhenUnlocked(()->handleDocumentResult(request,result,data));return;
        }
        showWhenUnlocked(()->handleDocumentResult(request,result,data));
    }
    private static boolean isExternalDocument(int request){
        return request==FILE_CARD||request==GIFT_CAMERA||request==IMAGE||request==EXPORT||request==IMPORT;
    }
    private void handleDocumentResult(int request,int result,Intent data){
        if(request==FILE_CARD){writeLoveCard(result,data);return;}
        if(request==GIFT_CAMERA){handleCapture(result,data);return;}
        if(request==IMAGE){
            String group=imageGroup,record=imageRecord;imageGroup="";imageRecord="";
            if(group.isEmpty()||record.isEmpty())return;
            if(result!=RESULT_OK||data==null){openPhotoRecord(group,record);return;}
            DiaryModel ownerBook=privateGroup(group)?personalBook():model;
            JSONObject owner=ownerBook==null?null:"profile".equals(group)?ownerBook.profile():ownerBook.get(photoSection(group),record);
            if(owner==null||model.archived()){
                showWhenUnlocked(()->error(t("原记录已不存在或手帐已封存。")));return;
            }
            int slots="profile".equals(group)?1:("expensesV2".equals(group)?12:32)-array(owner,"photos").length();
            if(slots<=0){openPhotoRecord(group,record);showWhenUnlocked(()->toast(t("这条记录的照片已满。")));return;}
            ArrayList<Uri> selected=new ArrayList<>();
            int overflow=0;
            if(data.getClipData()!=null){
                int count=data.getClipData().getItemCount();overflow=Math.max(0,count-slots);
                for(int i=0;i<Math.min(count,slots);i++)selected.add(data.getClipData().getItemAt(i).getUri());
            }else if(data.getData()!=null)selected.add(data.getData());
            if(selected.isEmpty()){openPhotoRecord(group,record);return;}
            final DiaryStore source=photoStore(group);
            int skipped=overflow;busy=true;
            FILES.execute(()->{
                List<String> keys=new ArrayList<>();int failed=skipped;
                for(Uri u:selected)try{keys.add(source.savePhoto(DiaryStore.picture(this,u)));}catch(Exception e){failed++;}
                int missing=failed;runOnUiThread(()->savePhotos(group,record,source,keys,missing));
            });
            return;
        }
        if(request==EXPORT){
            if(result!=RESULT_OK||data==null||data.getData()==null){clearExportPassword();return;}
            Uri uri=data.getData();
            if(exportEncrypted&&exportPassword==null){
                exportEncrypted=false;showWhenUnlocked(()->error(t("应用已重启，未保存口令，也没有写入明文。请重新导出加密备份。")));return;
            }
            char[] password=exportPassword;exportPassword=null;exportEncrypted=false;busy=true;
            showBackupProgress(t("正在准备备份…"));
            FILES.execute(()->{
                try{
                    try(OutputStream out=getContentResolver().openOutputStream(uri,"wt")){
                        if(out==null)throw new IllegalArgumentException("无法写入文件。");
                        // Read from the durable store so a configuration recreation cannot export a stale draft.
                        disk.writeBackup(disk.load(),out,password,this::backupProgress);
                    }
                    // Record success after the destination stream has closed without error.
                    backupPrefs().edit().putLong("lastBackupAt",System.currentTimeMillis()).apply();
                    finishFile("备份已保存。",null,true);
                }catch(Exception e){finishFile(null,message(e));}
                finally{if(password!=null)Arrays.fill(password,'\0');}
            });
        }else if(request==IMPORT&&result==RESULT_OK&&data!=null&&data.getData()!=null)readImport(data.getData(),null);
    }
    private void showBackupProgress(String title){
        closeBackupProgress();
        if(!started||isLocked())return;
        android.app.Dialog dialog=protect(new android.app.Dialog(this));
        LinearLayout panel=column();
        panel.setPadding(dp(22),dp(20),dp(22),dp(22));
        panel.setBackground(round(paper,24));
        panel.addView(label(title,17,ink,true));
        fileProgressText=label(t("正在后台处理文件…"),14,muted,false);
        panel.addView(fileProgressText);
        fileProgressBar=new android.widget.ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        fileProgressBar.setIndeterminate(true);
        panel.addView(fileProgressBar,-1,dp(12));
        dialog.setContentView(panel);
        dialog.setCancelable(false);
        android.view.Window window=dialog.getWindow();
        if(window!=null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(.22f);
            window.setGravity(Gravity.BOTTOM);
        }
        dialog.show();
        if(window!=null)window.setLayout(-1,-2);
        fileProgress=dialog;
    }
    private void backupProgress(int completed,int total){
        if(total>0&&completed<total&&completed%3!=0)return;
        if(total<0&&completed%6!=0)return;
        runOnUiThread(()->{
            if(!alive()||fileProgress==null||!fileProgress.isShowing())return;
            if(total>0){
                fileProgressBar.setIndeterminate(false);fileProgressBar.setMax(total);fileProgressBar.setProgress(completed);
                fileProgressText.setText(tf("照片 %1$d / %2$d",completed,total));
            }else if(completed>0){fileProgressText.setText(tf("已检查 %1$d 张照片",completed));}
        });
    }
    private void closeBackupProgress(){
        if(fileProgress!=null){fileProgress.dismiss();fileProgress=null;}
        fileProgressBar=null;fileProgressText=null;
    }
    private void readImport(Uri uri,char[] password){
        if(busy){if(password!=null)Arrays.fill(password,'\0');toast(t("正在处理文件。"));return;}
        busy=true;showBackupProgress(t("正在检查备份…"));
        FILES.execute(()->{
            try(InputStream in=getContentResolver().openInputStream(uri)){
                DiaryStore.Imported staged=disk.readBackup(in,password,this::backupProgress);
                runOnUiThread(()->{
                    if(!alive()){FILES.execute(staged::close);return;}
                    busy=false;closeBackupProgress();
                    if(pendingImport!=null){DiaryStore.Imported old=pendingImport;FILES.execute(old::close);}
                    pendingImport=staged;
                    showWhenUnlocked(()->{if(pendingImport==staged)confirmImport(staged);});
                });
            }catch(DiaryStore.PasswordRequired required){
                runOnUiThread(()->{if(alive()){busy=false;closeBackupProgress();showWhenUnlocked(()->askPassword(false,chars->readImport(uri,chars)));}});
            }catch(Exception e){finishFile(null,message(e));}
            finally{if(password!=null)Arrays.fill(password,'\0');}
        });
    }
    private DiaryStore.Imported pendingImport;
    private void confirmImport(DiaryStore.Imported received){
        AlertDialog dialog=new PrivateBuilder().setTitle(t("恢复会替换当前手帐"))
            .setMessage(tf("备份中有 %1$d 次约会及 %2$d 张照片。不会合并。请确认已备份现有内容。",
                received.model.list("dates").size(),received.model.usedMedia().size())
                +(received.model.archived()?"\n\n"+t("这份备份已封存，恢复后只能浏览。"):""))
            .setNegativeButton(t("取消"),null).setPositiveButton(t("确认替换"),(d,w)->{
                pendingImport=null;
                if(busy||model==null||model.archived()){
                    FILES.execute(received::close);error(t("现在无法替换手帐。"));return;
                }
                busy=true;showBackupProgress(t("正在恢复备份…"));
                FILES.execute(()->{
                    try{received.apply(this::backupProgress);rememberBackupBaseline(received.model);runOnUiThread(()->{
                        if(!alive())return;busy=false;closeBackupProgress();model=received.model;photoCache.evictAll();redraw();
                        showWhenUnlocked(()->toast(t("备份已恢复。")));
                    });}catch(Exception e){finishFile(null,message(e));}finally{received.close();}
                });
            }).create();
        dialog.setOnDismissListener(d->{if(pendingImport==received){pendingImport=null;FILES.execute(received::close);}});
        showDangerConfirmation(dialog);
    }
    private void finishFile(String success,String problem){finishFile(success,problem,false);}
    private void finishFile(String success,String problem,boolean refresh){
        runOnUiThread(()->{if(!alive())return;busy=false;closeBackupProgress();
            if(refresh)redraw();
            showWhenUnlocked(()->{if(problem!=null)error(problem);else toast(success);});
        });
    }
}
