package app.betweenus.diary;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputFilter;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/** Opt-in location reading once every five foreground minutes; no contact/diary data in storage. */
public final class DateFootprintActivity extends PrivatePartnerActivity {
    static final String DATE="footprint_date", LAT="footprint_lat", LON="footprint_lon", LABEL="footprint_name";
    private static final int ASK_PERMISSION=195, COLLECT_PERMISSION=196;
    private static final ExecutorService DISK=Executors.newSingleThreadExecutor();
    private final Handler timer=new Handler(Looper.getMainLooper());
    private final DateFootprintSampler policy=new DateFootprintSampler();
    private UUID date,activeFix;
    private DateFootprintStore store;
    private List<DateFootprintSampler.Point> points=new ArrayList<>();
    private volatile boolean visible;
    private boolean recording, waiting, ready, precise, saveInFlight, manualFix;
    private TextView status;
    private Button start,end,erase,recordNow;
    private LinearLayout rows;
    private String owner;
    private long nextDue;
    private MeetLocationCollector collector;

    @Override protected void onCreate(Bundle saved){
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        try{
            String raw=getIntent().getStringExtra(DATE);
            if(raw==null||!raw.matches("[0-9a-fA-F-]{36}"))throw new IllegalArgumentException();
            date=UUID.fromString(raw);
        }catch(IllegalArgumentException invalid){finish();return;}
        LinearLayout main=PartnerContactActivity.secureColumn(this,"约会足迹采样");
        PartnerContactActivity.label(main,"默认不采集。主动开启后，仅本页在前台时采第一笔，随后每隔 5 分钟尝试采一笔；退出、锁屏或停止后不补记。");
        PartnerContactActivity.label(main,"原始点位在本机加密。仅开启个人云备份时，当前账号的历史轨迹会加密备份。只有确认的地点会写入约会。");
        status=PartnerContactActivity.label(main,"正在读取本机采样…");
        start=PartnerContactActivity.button(main,"开始五分钟采样…",this::confirmStart);start.setEnabled(false);
        end=PartnerContactActivity.button(main,"停止采样",()->stop("已停止采样。"));end.setVisibility(View.GONE);
        recordNow=PartnerContactActivity.button(main,"立即记一个点",()->requestFix(true));recordNow.setVisibility(View.GONE);
        erase=PartnerContactActivity.button(main,"清除本机采样",this::confirmErase);erase.setEnabled(false);
        ScrollView scroll=new ScrollView(this);scroll.setSaveEnabled(false);
        rows=new LinearLayout(this);rows.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(rows,new ScrollView.LayoutParams(-1,-2));main.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        collector=new MeetLocationCollector(this,COLLECT_PERMISSION,new MeetLocationCollector.Delegate(){
            @Override public void onFix(UUID id,MeetLocationFix fix){accept(id,fix);}
            @Override public void onEnd(UUID id,MeetLocationCollector.EndReason reason){
                if(!id.equals(activeFix))return;
                activeFix=null;
                if(reason==MeetLocationCollector.EndReason.PERMISSION_DENIED||reason==MeetLocationCollector.EndReason.PERMISSION_CHANGED){
                    stop("定位权限被取消或更改，采样已停止。");return;
                }
                if(visible&&recording){
                    status.setText(tr("这个间隔没有取得有效点位，等下一个间隔。"));
                    scheduleNext();rebuild();
                }
            }
        });
    }

    private String tr(String key){return LocalCopy.text(getIntent().getStringExtra("language"),key);}
    private String format(String key,Object... args){return LocalCopy.format(getIntent().getStringExtra("language"),key,args);}
    private String currentOwner()throws Exception{
        String raw=new SharedSecureStore(this).get("last_session");
        return raw==null?"offline":new JSONObject(raw).getString("name");
    }

    @Override protected void onPrivateReady(){
        if(date==null)return;
        visible=true;ready=false;
        saveInFlight=false;rebuild();
        DISK.execute(()->{
            try{
                String active=currentOwner();
                DateFootprintStore loaded=new DateFootprintStore(this,date,active);
                List<DateFootprintSampler.Point> saved=loaded.read();
                runOnUiThread(()->{
                    if(!visible)return;
                    owner=active;store=loaded;points=saved;ready=true;status.setText(tr("当前没有采样。"));rebuild();
                });
            }catch(Exception e){runOnUiThread(()->{if(visible)status.setText(tr("无法安全打开本机足迹，未改动已有数据。"));});}
        });
    }

    private void rebuild(){
        rows.removeAllViews();
        start.setEnabled(ready&&points.size()<DateFootprintSampler.MAX_POINTS&&!saveInFlight);
        start.setVisibility(recording?View.GONE:View.VISIBLE);
        end.setVisibility(recording?View.VISIBLE:View.GONE);
        recordNow.setVisibility(recording?View.VISIBLE:View.GONE);
        recordNow.setEnabled(recording&&activeFix==null&&!saveInFlight);
        erase.setEnabled(ready&&!recording&&!points.isEmpty()&&!saveInFlight);
        PartnerContactActivity.label(rows,format("%1$d 笔足迹",points.size()));
        if(points.isEmpty())return;
        DateTimeFormatter time=DateTimeFormatter.ofPattern("MM-dd HH:mm",LocalCopy.locale(getIntent().getStringExtra("language"))).withZone(ZoneId.systemDefault());
        for(int i=points.size()-1;i>=0;i--){
            DateFootprintSampler.Point p=points.get(i);
            if(p.measured>4_102_444_800_000L)continue;
            String label=time.format(Instant.ofEpochMilli(p.measured));
            Button row=PartnerContactActivity.button(rows,format("%1$s · %2$s",label,tr(p.accuracy>100?"大致位置":"位置样本")),
                ()->pick(p,label));
            row.setEnabled(!recording&&!saveInFlight);
        }
    }

    private void confirmStart(){
        if(!ready||!visible||recording||waiting||points.size()>=DateFootprintSampler.MAX_POINTS)return;
        privateDialog().setTitle(tr("为这次约会开始采样？"))
            .setMessage(tr("现在尝试记录第一笔，之后每隔 5 分钟。坐标仅保存在这台手机；要加入手帐须另行确认。"))
            .setNeutralButton(tr("大致位置"),(d,w)->prepare(false))
            .setPositiveButton(tr("精确位置"),(d,w)->prepare(true))
            .setNegativeButton(tr("取消"),null).show();
    }
    private boolean allowed(){
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED||
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)==PackageManager.PERMISSION_GRANTED;
    }
    private void prepare(boolean wantPrecise){
        if(!visible||!ready||recording||waiting)return;
        precise=wantPrecise;
        if(allowed())begin();else{
            waiting=true;
            try{requestPermissions(wantPrecise?new String[]{Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION}
                :new String[]{Manifest.permission.ACCESS_COARSE_LOCATION},ASK_PERMISSION);}
            catch(RuntimeException e){waiting=false;status.setText(tr("无法打开定位权限设置。"));}
        }
    }
    private void begin(){
        if(!visible||!ready||recording||!allowed()||!policy.start(date,SystemClock.elapsedRealtime()))return;
        recording=true;status.setText(tr("已开启采样，正在尝试获取第一个点位。"));
        nextDue=SystemClock.elapsedRealtime();
        timer.post(check);rebuild();
    }
    private final Runnable check=new Runnable(){
        @Override public void run(){
            if(!recording||!visible)return;
            if(!allowed()){stop("定位权限已关闭，采样已停止。");return;}
            if(SystemClock.elapsedRealtime()>=nextDue)requestFix(false);
            if(recording&&visible)timer.postDelayed(this,1000);
        }
    };
    private void requestFix(boolean manual){
        if(!recording||!visible||!hasWindowFocus()||saveInFlight||activeFix!=null)return;
        UUID id=UUID.randomUUID();activeFix=id;manualFix=manual;
        status.setText(tr("正在获取本机点位…"));rebuild();
        if(!collector.start(id,25,precise)&&id.equals(activeFix)){
            activeFix=null;scheduleNext();rebuild();
        }
    }
    private void scheduleNext(){nextDue=SystemClock.elapsedRealtime()+DateFootprintSampler.INTERVAL_MS;}
    private void accept(UUID id,MeetLocationFix fix){
        if(!visible||!recording||!id.equals(activeFix)||saveInFlight)return;
        DateFootprintSampler.Point point=new DateFootprintSampler.Point(fix.latitude,fix.longitude,fix.horizontalAccuracy,fix.capturedAtEpochMillis);
        if(!policy.offer(point,date,SystemClock.elapsedRealtime(),System.currentTimeMillis(),manualFix))return;
        activeFix=null;collector.stop();scheduleNext();
        saveInFlight=true;rebuild();
        final DateFootprintStore target=store;
        final String identity=owner;
        DISK.execute(()->{
            try{
                if(!identity.equals(currentOwner()))throw new IOException("owner changed");
                target.append(point);
                List<DateFootprintSampler.Point> saved=target.read();
                runOnUiThread(()->{
                    if(!visible)return;
                    saveInFlight=false;points=saved;status.setText(tr("已保存一个本机私密点位。"));
                    if(points.size()>=DateFootprintSampler.MAX_POINTS)stop("本次约会本机采样已达上限。");
                    else rebuild();
                });
            }catch(Exception e){runOnUiThread(()->{if(visible){saveInFlight=false;stop("本机写入未确认，采样已停止。");}});}
        });
    }

    private void stop(String text){
        waiting=false;recording=false;timer.removeCallbacks(check);policy.stop();activeFix=null;
        if(collector!=null)collector.stop();
        if(status!=null){status.setText(tr(text));rebuild();}
    }

    private void pick(DateFootprintSampler.Point point,String time){
        if(!visible||recording||saveInFlight)return;
        EditText name=new EditText(this);name.setSingleLine(true);name.setSaveEnabled(false);
        name.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        name.setFilters(new InputFilter[]{new InputFilter.LengthFilter(80)});name.setHint(tr("地点名称"));
        AlertDialog d=privateDialog().setTitle(tr("用这个点位更新约会地点？"))
            .setMessage(format("选中的 %1$s 点位将成为这次约会的地点。绑定后，名称及此选中坐标会同步给另一半；其他采样仍留在本机。",time))
            .setView(name).setPositiveButton(tr("确认更新"),null).setNegativeButton(tr("取消"),null).create();
        d.setOnShowListener(x->d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            if(!visible||recording||saveInFlight)return;
            String label=name.getText().toString().trim();
            if(label.isEmpty()){name.setError(tr("请填写地点名称"));return;}
            d.dismiss();
            final String expected=owner;
            DISK.execute(()->{
                boolean same;
                try{same=expected.equals(currentOwner());}catch(Exception e){same=false;}
                final boolean valid=same;
                runOnUiThread(()->{
                    if(!visible)return;
                    if(!valid){stop("账号已变化，本机采样未共享。");finish();return;}
                    setResult(RESULT_OK,new Intent().putExtra(DATE,date.toString())
                        .putExtra(LABEL,label).putExtra(LAT,point.lat).putExtra(LON,point.lon));
                    finish();
                });
            });
        }));d.show();d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }

    private void confirmErase(){
        if(!visible||!ready||recording||points.isEmpty()||saveInFlight)return;
        privateDialog().setTitle(tr("清除这次约会的本机采样？"))
            .setMessage(tr("这不会更改已经确认并保存的约会地点。"))
            .setNegativeButton(tr("取消"),null).setPositiveButton(tr("清除"),(d,w)->{
                if(!visible||recording||saveInFlight)return;
                saveInFlight=true;rebuild();
                final DateFootprintStore target=store;final String identity=owner;
                DISK.execute(()->{try{
                    if(!identity.equals(currentOwner()))throw new IOException("owner changed");
                    target.clear();
                    List<DateFootprintSampler.Point> saved=target.read();
                    runOnUiThread(()->{if(visible){saveInFlight=false;points=saved;stop(saved.isEmpty()?"已清除本机采样。":"未能确认删除。");}});
                }catch(Exception e){runOnUiThread(()->{if(visible){saveInFlight=false;stop("未能确认删除。");}});}});
            }).show();
    }

    @Override public void onWindowFocusChanged(boolean focus){
        super.onWindowFocusChanged(focus);if(collector!=null)collector.onHostWindowFocusChanged(focus);
    }
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] grants){
        super.onRequestPermissionsResult(request,permissions,grants);
        if(request==ASK_PERMISSION&&waiting){
            waiting=false;if(allowed())begin();else status.setText(tr("请先允许前台定位；不会在后台记录。"));
        }else if(collector!=null)collector.onRequestPermissionsResult(request);
    }
    @Override protected void onStop(){
        visible=false;stop("已停止采样。");
        super.onStop();
    }
}
