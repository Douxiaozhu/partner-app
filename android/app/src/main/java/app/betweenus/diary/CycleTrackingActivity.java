package app.betweenus.diary;

import android.animation.ValueAnimator;
import android.app.AlertDialog;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Private day log. No partner, calendar, location or network integration. */
public final class CycleTrackingActivity extends PrivatePartnerActivity {
    private static final String[] FLOWS = {"未记录","有出血","量少","量中","量多","点滴出血"};
    private static final String[] SYMPTOMS = {"腹部绞痛","腰背痛","头痛","乳房胀痛","腹胀","疲劳","食欲变化","情绪变化","恶心","痤疮"};
    private static final String[] TESTS = {"未记录","阴性","阳性","结果不明确"};
    private static final String[] FACTORS = {"怀孕","哺乳","使用避孕措施"};
    private static final String[] STAGES = {"未记录","围绝经期","绝经期"};
    private static final String PRIVACY = "默认仅在本机保存。可选择与当前伴侣加密共享，不进入手帐备份或 AI 聊天。";
    private static final int RED = 0xffff6759;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private int bg,ink,soft,muted,blue,purple,blush,lilac,divider;
    private String language;
    private Locale locale;
    private final java.util.Map<String, DateTimeFormatter> dateFormats = new java.util.HashMap<>();
    private ScrollView screen;
    private LinearLayout body;
    private CycleLog log;
    private SharedSecureStore.CycleVersion version;
    private LocalDate today,selected;
    private boolean expanded,busy;
    private int epoch;
    private AlertDialog current;
    private final Runnable midnight = () -> {
        if (isPrivateReady()) {
            if (!LocalDate.now().equals(today)) { closeDialog(); selected = null; load(); }
            else scheduleMidnight();
        }
    };

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        language = getIntent().getStringExtra("language");
        if(!LocalCopy.supported(language)) language="zh-Hans";
        locale = LocalCopy.locale(language);
        chatPilot = AccountActivity.chatBuild(this);
        boolean dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        bg = dark ? 0xff000000 : Color.WHITE;
        ink = dark ? Color.WHITE : 0xff101012;
        muted = dark ? 0xffb4b4bd : 0xff72727a;
        soft = dark ? 0xff1c1c1e : 0xfff2f2f7;
        divider = dark ? 0xff404044 : 0xffe6e6ea;
        purple = dark ? 0xffc78aff : 0xff9030ec;
        blue = dark ? 0xff55a9ff : 0xff007aff;
        blush = dark ? 0xff341d1c : 0xfffff1f0;
        lilac = dark ? 0xff291a39 : 0xfff6eeff;
        LinearLayout root = column();
        root.setBackgroundColor(bg);
        root.setOnApplyWindowInsetsListener((v,insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets pad = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(pad.left,pad.top,pad.right,pad.bottom);
                return WindowInsets.CONSUMED;
            }
            v.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),
                insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());
            return insets.consumeSystemWindowInsets();
        });
        LinearLayout bar = row();
        inset(bar,15,6);
        bar.addView(icon(R.drawable.ic_back,"返回",this::finish),dp(48),dp(48));
        TextView title = text(t("经期追踪"),17,ink,true);
        title.setGravity(Gravity.CENTER);
        bar.addView(title,weight());
        bar.addView(icon(R.drawable.ic_cycle_add,"添加经期",() -> calendar(selected)),dp(48),dp(48));
        root.addView(bar,-1,-2);
        screen = new ScrollView(this);
        screen.setFillViewport(true);
        body = column();
        screen.addView(body);
        root.addView(screen,new LinearLayout.LayoutParams(-1,0,1));
        setContentView(root);
        root.requestApplyInsets();
        WindowChrome.appearance(getWindow(),dark);
    }

    @Override protected void onPrivateReady() { load(); }
    @Override protected void onStop() {
        cancelInsight();
        clearSharing();
        epoch++;
        closeDialog();
        screen.removeCallbacks(midnight);
        body.removeAllViews();
        version = null;
        log = null;
        super.onStop();
    }
    @Override protected void onDestroy() { io.shutdown(); sharing.shutdownNow();analysis.shutdownNow();closer.shutdown(); super.onDestroy(); }
    private void closeDialog() {
        if (current != null) current.dismiss();
        current = null;
    }
    private void scheduleMidnight() {
        java.time.ZoneId zone = java.time.ZoneId.systemDefault();
        long delay = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - System.currentTimeMillis();
        screen.removeCallbacks(midnight);
        screen.postDelayed(midnight,Math.max(1000, Math.min(60000, delay + 200)));
    }
    private void load() {
        clearSharing();
        cancelInsight();
        int ticket = ++epoch;
        busy = true;
        body.removeAllViews();
        android.widget.ProgressBar spinner = new android.widget.ProgressBar(this);
        LinearLayout.LayoutParams placement = new LinearLayout.LayoutParams(dp(36),dp(36));
        placement.gravity = Gravity.CENTER_HORIZONTAL;
        placement.topMargin = dp(40);
        body.addView(spinner, placement);
        today = LocalDate.now();
        if (selected == null) selected = today;
        scheduleMidnight();
        io.execute(() -> {
            try {
                SharedSecureStore.CycleVersion saved = new SharedSecureStore(getApplicationContext()).loadCycle();
                CycleLog data = CycleLog.decode(saved.json);
                runOnUiThread(() -> {
                    if (!isPrivateReady() || ticket != epoch) return;
                    busy = false;
                    version = saved;
                    log = data;
                    render();sync(null);
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (!isPrivateReady() || ticket != epoch) return;
                    busy = false;
                    version = null;
                    log = null;
                    body.removeAllViews();
                    note(body,"无法读取本机记录。原数据未改动。");
                    action(body,t("重试"),this::load);
                });
            }
        });
    }
    private boolean ready() { return isPrivateReady() && !busy && log != null && version != null; }
    private void commit(CycleLog next) {
        if (!ready()) return;
        if (!today.equals(LocalDate.now())) { selected = null; load(); return; }
        cancelInsight();
        int ticket = ++epoch;
        SharedSecureStore.CycleVersion base = version;
        busy = true;
        io.execute(() -> {
            try {
                SharedSecureStore.CycleVersion saved = new SharedSecureStore(getApplicationContext()).replaceCycle(base,next.encode());
                runOnUiThread(() -> {
                    if (!isPrivateReady() || ticket != epoch) return;
                    busy = false;
                    version = saved;
                    log = next;
                    render();sync(null);
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (!isPrivateReady() || ticket != epoch) return;
                    Toast.makeText(this,t("保存失败，请重新打开后再试。"),Toast.LENGTH_LONG).show();
                    load();
                });
            }
        });
    }

    private String t(String key) { return LocalCopy.text(language,key); }
    private String date(LocalDate day,String skeleton) {
        DateTimeFormatter formatter = dateFormats.get(skeleton);
        if (formatter == null) {
            String pattern = android.text.format.DateFormat.getBestDateTimePattern(locale, skeleton);
            formatter = DateTimeFormatter.ofPattern(pattern, locale);
            dateFormats.put(skeleton, formatter);
        }
        return day.format(formatter);
    }
    private int dp(float value) { return Math.round(value*getResources().getDisplayMetrics().density); }
    private LinearLayout.LayoutParams weight() { return new LinearLayout.LayoutParams(0,-2,1); }
    private LinearLayout column() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        return box;
    }
    private LinearLayout row() {
        LinearLayout box = new LinearLayout(this);
        box.setGravity(Gravity.CENTER_VERTICAL);
        return box;
    }
    private void inset(View v,int x,int y) { v.setPadding(dp(x),dp(y),dp(x),dp(y)); }
    private void gap(LinearLayout box,int h) { box.addView(new View(this),-1,dp(h)); }
    private GradientDrawable shape(int color,int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setCornerRadius(dp(radius)); d.setColor(color); return d;
    }
    private TextView text(String label,int size,int color,boolean strong) {
        TextView v = new TextView(this);
        v.setText(label); v.setTextSize(size); v.setTextColor(color);
        if (strong) v.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        return v;
    }
    private ImageView icon(int resource,String label,Runnable task) {
        ImageView v = new ImageView(this);
        v.setImageResource(resource); v.setColorFilter(ink); inset(v,10,10);
        PartnerChrome.fill(v,soft,ink,24,false); v.setContentDescription(t(label));
        v.setOnClickListener(ignored -> task.run());
        return v;
    }
    private void action(LinearLayout box,String title,Runnable task) {
        TextView v = text(title,16,blue,true);
        v.setGravity(Gravity.CENTER_VERTICAL); v.setMinHeight(dp(48));
        PartnerChrome.fill(v,Color.TRANSPARENT,blue,18,false);
        v.setOnClickListener(ignored -> task.run());
        box.addView(v);
    }
    private void note(LinearLayout box,String key) {
        TextView v = text(t(key),13,muted,false);
        inset(v,12,10);
        box.addView(v,-1,-2);
    }
    private LinearLayout card(LinearLayout box,int surface) {
        LinearLayout tile = column();
        tile.setBackground(shape(surface,22)); box.addView(tile,-1,-2);
        return tile;
    }
    private void caption(LinearLayout box,String title,int color) {
        TextView v = text("●  "+t(title),12,color,true);
        v.setPadding(dp(18),dp(12),0,dp(6)); box.addView(v);
    }
    private void field(LinearLayout tile,String key,String detail,int color,String subtitle,Runnable task) {
        LinearLayout line = row();
        inset(line,17,13);
        line.setMinimumHeight(dp(56));
        boolean stack=!detail.isEmpty() && getResources().getConfiguration().fontScale>=1.25f;
        if(stack)line.setOrientation(LinearLayout.VERTICAL);
        LinearLayout names = column();
        names.addView(text(t(key),16,ink,true));
        if (subtitle != null) { gap(names,4); names.addView(text(t(subtitle),14,muted,false)); }
        line.addView(names,stack?new LinearLayout.LayoutParams(-1,-2):weight());
        TextView label = text(detail.isEmpty() ? "+" : detail,detail.isEmpty()?22:16,color,true);
        if(stack)gap(line,6);
        else label.setMaxWidth(getResources().getDisplayMetrics().widthPixels*2/5);
        if(detail.isEmpty()){
            label.setGravity(Gravity.CENTER);
            label.setBackground(shape((color&0x00ffffff)|0x19000000,16));
            label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            line.addView(label,dp(32),dp(32));
        }else{
            label.setGravity(stack?Gravity.START:Gravity.END);
            line.addView(label);
        }
        if(Build.VERSION.SDK_INT>=28)line.setScreenReaderFocusable(true);
        PartnerChrome.fill(line,Color.TRANSPARENT,color,18,false);
        line.setOnClickListener(v -> { if (ready()) task.run(); });
        tile.addView(line,-1,-2);
    }
    private String summary(int flags,String[] list) {
        if (flags == 0) return "";
        String first = t(list[Integer.numberOfTrailingZeros(flags)]);
        int extra = Integer.bitCount(flags)-1;
        return extra == 0 ? first : t("{0}，还有 {1} 个").replace("{0}",first).replace("{1}",String.valueOf(extra));
    }

    private void render() {
        if (!ready()) return;
        body.removeAllViews();
        ArrayList<CycleLog.Period> periods = log.history(today);
        CycleLog.Estimate estimate = log.estimate(periods,today);
        CycleLog.Entry entry = log.entry(selected);
        gap(body,24);
        TextView currentDay = text(date(selected,selected.getYear()==today.getYear()?"MMMd":"yMMMd")+(today.equals(selected)?" "+t("今天"):""),20,ink,true);
        currentDay.setGravity(Gravity.CENTER);
        currentDay.setMinHeight(dp(48));
        currentDay.setOnClickListener(v -> move(today));
        currentDay.setContentDescription(currentDay.getText()+" · "+t("回到今天"));
        body.addView(currentDay,-1,-2);
        TextView pointer = text("▼",12,ink,false);
        pointer.setGravity(Gravity.CENTER); body.addView(pointer,-1,-2);
        body.addView(new Timeline(estimate),-1,-2);
        gap(body,18);
        if (estimate.window!=null && estimate.window.contains(selected)) {
            TextView caption=text(t(selected.equals(estimate.window.reference)?"估算排卵日":"预计易孕窗口"),15,blue,true);
            caption.setGravity(Gravity.CENTER);body.addView(caption,-1,-2);gap(body,12);
        } else if (estimate.contains(selected)) {
            TextView caption=text(t("预计开始范围"),15,RED,true);
            caption.setGravity(Gravity.CENTER);body.addView(caption,-1,-2);gap(body,12);
        }
        View dividerLine = new View(this);
        dividerLine.setBackgroundColor(divider);body.addView(dividerLine,-1,1);
        LinearLayout section = column();
        inset(section,16,6);body.addView(section,-1,-2);
        LinearLayout head = row();inset(head,16,0);
        head.addView(text(t("记录"),22,ink,true),weight());
        action(head,t("选项"),this::options);section.addView(head);
        if (selected.isAfter(today)) note(section,"未来日期仅供查看。");
        else {
            caption(section,"出血",RED);
            field(card(section,blush),"经期",entry.flow==0?"":t(FLOWS[entry.flow]),RED,null,() -> edit(0));
            caption(section,"其他数据",purple);
            LinearLayout info = card(section,lilac);
            field(info,"症状",summary(entry.symptoms,SYMPTOMS),purple,null,() -> edit(1));
            View separator = new View(this);separator.setBackgroundColor(divider);info.addView(separator,-1,1);
            field(info,"妊娠测试结果",entry.test==0?"":t(TESTS[entry.test]),purple,null,() -> edit(2));
        }
        gap(section,24);
        field(card(section,soft),"月经周期因素",summary(log.factors,FACTORS),ink,"添加怀孕、哺乳或避孕信息",() -> edit(3));
        gap(section,10);
        field(card(section,soft),"绝经阶段",log.stage==0?"":t(STAGES[log.stage]),ink,"添加围绝经期或绝经期信息",() -> edit(4));
        note(section,"轻扫切换日期，轻点选中的圆圈标记或取消经期。");
        overview(periods,estimate);
        panel=card(body,soft);inset(panel,16,12);showPanel();
        gap(body,18);
    }

    private final ExecutorService analysis=Executors.newSingleThreadExecutor();
    private final ExecutorService closer=Executors.newSingleThreadExecutor();
    private PartnerAI.DirectCall pendingInsight;
    private AIChat.Insight.Focus focus;
    private boolean failedInsight;

    private void cancelInsight(){
        if(pendingInsight!=null) pendingInsight.cancel(closer);
        pendingInsight=null;focus=null;failedInsight=false;
    }

    private void windowCard(LinearLayout tile,CycleLog.Window window,boolean peer){
        tile.addView(text(t("预计易孕窗口"),17,blue,true));gap(tile,7);
        tile.addView(text(date(window.first,"MMMd")+" – "+date(window.reference,"MMMd"),17,ink,true));
        String reference=t("估算排卵日")+" · "+date(window.reference,"MMMd");
        if(peer) tile.addView(text(reference,15,ink,false));
        else action(tile,reference,()->{move(window.reference);screen.smoothScrollTo(0,0);});
        tile.addView(text(t("日历估算无法确认排卵，不能用于避孕或诊断。"),13,muted,false));
        if(peer) return;
        gap(tile,12);
        tile.addView(text(t(focus==null?"本机周期分析":"DeepSeek 选取的重点"),16,ink,true));
        AIChat.Insight bands=new AIChat.Insight(window.intervals>=5,window.spread>3,window.difference,language);
        String[] notes={
            t("依据最近 {0} 个完整周期间隔。").replace("{0}",Integer.toString(window.intervals)),
            t("最长与最短间隔相差 {0} 天。").replace("{0}",Integer.toString(window.spread)),
            t(bands.trend.equals("shorter")?"最近一次间隔比中位数短。":
                bands.trend.equals("longer")?"最近一次间隔比中位数长。":"最近一次间隔接近中位数。")
        };
        if(focus!=null){gap(tile,6);tile.addView(text(notes[focus.ordinal()],15,blue,true));}
        for(AIChat.Insight.Focus kind:AIChat.Insight.Focus.values()){
            if(kind==focus)continue;
            gap(tile,6);tile.addView(text(notes[kind.ordinal()],15,ink,false));
        }
        if(failedInsight)note(tile,"在线分析不可用，已保留本机结果。");
        if(pendingInsight!=null){
            LinearLayout working=row();
            working.addView(new android.widget.ProgressBar(this),dp(32),dp(32));
            action(working,t("取消"),()->{cancelInsight();render();});
            tile.addView(working);
        } else if(focus==null && chatPilot!=null) {
            action(tile,t(failedInsight?"重试":"用 DeepSeek 分析"),()->{
                int ticket=epoch;
                current=privateDialog().setTitle(t("用 DeepSeek 分析"))
                    .setMessage(t("仅本次经 Cloudflare 向 DeepSeek 发送周期数量分组、波动分组和长短趋势。语言只发给 Cloudflare。不发日期、流量、症状或伴侣记录。模型只选择解读重点，日期始终在本机估算。"))
                    .setNegativeButton(t("取消"),null)
                    .setPositiveButton(t("同意并分析一次"),(d,n)->analyze(bands,ticket)).show();
            });
        }
    }
    private AIChat.Pilot chatPilot;
    private void analyze(AIChat.Insight bands,int ticket){
        if(!ready()||ticket!=epoch||pendingInsight!=null||!today.equals(LocalDate.now()))return;
        PartnerAI.DirectCall call=new PartnerAI.DirectCall();
        failedInsight=false;pendingInsight=call;render();
        analysis.execute(()->{
            AIChat.Insight.Focus result;
            try{result=call.prioritize(chatPilot,bands);}catch(Exception unavailable){result=null;}
            final AIChat.Insight.Focus value=result;
            runOnUiThread(()->{
                if(!ready()||epoch!=ticket||call!=pendingInsight)return;
                pendingInsight=null;focus=value;failedInsight=value==null;render();
            });
        });
    }

    private void overview(ArrayList<CycleLog.Period> periods,CycleLog.Estimate estimate) {
        LinearLayout area = column();area.setBackgroundColor(soft);inset(area,20,20);body.addView(area,-1,-2);
        area.addView(text(t("摘要"),22,ink,true));gap(area,12);
        LinearLayout summary = card(area,bg);inset(summary,16,16);
        summary.addView(text(t("下次月经"),17,RED,true));gap(summary,8);
        String status;
        switch (estimate.state) {
            case PAUSED: status = t("已暂停预测。请查看选项和周期因素。"); break;
            case FEW: status = t("记录至少三次经期的开始日后显示估算。"); break;
            case UNEVEN: status = t("近期记录间隔差异较大，暂不预测。"); break;
            case EXPIRED: status = t("预计范围已过，请核对或补记经期。"); break;
            default:
                summary.addView(text(date(estimate.from,"yMMMd")+" – "+date(estimate.to,"yMMMd"),17,ink,true));
                status = t("预计开始范围 · 周期间隔中位数 {0} 天").replace("{0}",String.valueOf(estimate.median));
        }
        summary.addView(text(status,15,ink,false));
        if (estimate.state == CycleLog.State.RANGE)
            action(summary,t("查看预测日期"),() -> { move(estimate.from.isBefore(today)?today:estimate.from);screen.smoothScrollTo(0,0); });
        gap(summary,10);
        summary.addView(text(t("按最近最多六个周期间隔估算，仅供参考，不能用于避孕或诊断。"),13,muted,false));
        if(estimate.window!=null){
            gap(area,12);
            LinearLayout tile=card(area,bg);inset(tile,16,14);
            windowCard(tile,estimate.window,false);
        } else if(estimate.state==CycleLog.State.RANGE) {
            note(area,"至少记录四次经期且间隔较稳定时，才显示易孕窗口。");
        }
        gap(area,20);
        LinearLayout header = row();
        header.addView(text(t("经期历史"),18,ink,true),weight());
        if (periods.size()>3) action(header,t(expanded?"收起":"显示全部"),() -> { expanded = !expanded; render(); });
        area.addView(header);gap(area,10);
        LinearLayout list = card(area,bg);
        if (periods.isEmpty()) {inset(list,15,0);action(list,t("添加经期"),() -> calendar(today));}
        for (int i=periods.size()-1; i>=0 && (expanded || i>=periods.size()-3); i--) {
            CycleLog.Period period = periods.get(i);
            LinearLayout line = row();inset(line,16,16);
            line.addView(text("●  ",14,RED,false));
            line.addView(text(date(period.start,"yMMMd"),16,ink,false),weight());
            line.addView(text(t("已记录 {0} 天").replace("{0}",String.valueOf(period.count))+"  ›",14,muted,false));
            line.setOnClickListener(v -> calendar(period.start));
            list.addView(line);
        }
        note(area,PRIVACY);
    }

    private void move(LocalDate day) {
        if (!ready() || day.isBefore(CycleLog.EARLIEST) || day.isAfter(today.plusDays(90))) return;
        selected = day;
        render();
    }

    private final class Marker extends View {
        final boolean period,forecast,fertile,reference;
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        Marker(boolean period,CycleLog.Estimate estimate,LocalDate day) {
            super(CycleTrackingActivity.this);
            this.period=period;forecast=estimate.contains(day);paint.setColor(RED);
            fertile=estimate.window!=null && estimate.window.contains(day);
            reference=fertile && estimate.window.reference.equals(day);
        }
        @Override protected void onDraw(Canvas canvas) {
            float r = Math.min(getWidth(),getHeight())/2f;
            if (period) canvas.drawCircle(r,r,r,paint);
            else if (forecast) {
                Path circle = new Path();circle.addCircle(r,r,r,Path.Direction.CW);
                canvas.save();canvas.clipPath(circle);
                canvas.drawColor(0x18ff6759);paint.setStrokeWidth(dp(2));
                for (int x=(int)(-2*r); x<=2*r; x+=dp(5)) canvas.drawLine(x,2*r,x+2*r,0,paint);
                canvas.restore();
            } else if(fertile){
                paint.setStyle(Paint.Style.FILL);paint.setColor(0x382bc9f5);
                canvas.drawCircle(r,r,r,paint);
                if(reference){
                    paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(2));paint.setColor(blue);
                    canvas.drawCircle(r,r,r-dp(1),paint);
                }
            }
        }
    }
    private String accessibility(LocalDate day,CycleLog.Entry item,CycleLog.Estimate estimate) {
        return date(day,"yMMMEd")+(item.flow>0?", "+t(FLOWS[item.flow]):"")
            +(item.extra()?", "+t("其他数据"):"")+(estimate.contains(day)&&!item.period()?", "+t("预计开始范围"):"")
            +(estimate.window!=null && estimate.window.contains(day)?", "+t(day.equals(estimate.window.reference)?"估算排卵日":"预计易孕窗口"):"");
    }

    private final class Timeline extends LinearLayout {
        float downX,downY;
        boolean swiping;
        Timeline(CycleLog.Estimate estimate) {
            super(CycleTrackingActivity.this);
            setGravity(Gravity.CENTER_VERTICAL);
            setClipChildren(false);
            for (int i=-4; i<=4; i++) {
                LocalDate day = selected.plusDays(i);
                boolean active = i==0;
                CycleLog.Entry item = log.entry(day);
                LinearLayout col = column();col.setGravity(Gravity.CENTER);
                TextView name = text(day.getDayOfWeek().getDisplayName(TextStyle.NARROW,locale),13,active?bg:muted,active);
                name.setGravity(Gravity.CENTER);
                if (active) name.setBackground(shape(ink,12));
                col.addView(name,dp(23),dp(23));gap(col,7);
                LinearLayout pill = column();pill.setGravity(Gravity.CENTER);
                pill.setBackground(shape(estimate.window!=null&&estimate.window.contains(day)?0x222bc9f5:soft,32));
                float unit = Math.min(48,getResources().getConfiguration().screenWidthDp/9f);
                int size = dp(unit*(active?0.85f:0.67f));
                pill.addView(new Marker(item.period(),estimate,day),size,size);
                gap(pill,7);
                View dot = new View(CycleTrackingActivity.this);
                if (item.extra()) dot.setBackground(shape(purple,8));
                pill.addView(dot,dp(active?12:10),dp(active?12:10));
                col.addView(pill,dp(unit*(active?1f:.89f)),dp(active?77:68));
                col.setContentDescription(accessibility(day,item,estimate));
                col.setSelected(active);
                col.setOnClickListener(v -> {
                    if (!ready()) return;
                    if (active && !day.isAfter(today)) {
                        CycleLog next = new CycleLog(log);
                        next.toggle(day,today);commit(next);
                    } else move(day);
                });
                if (day.isBefore(CycleLog.EARLIEST) || day.isAfter(today.plusDays(90))) col.setVisibility(INVISIBLE);
                addView(col,weight());
            }
        }
        @Override public boolean onInterceptTouchEvent(MotionEvent e) {
            if (e.getActionMasked()==MotionEvent.ACTION_DOWN) {downX=e.getX();downY=e.getY();swiping=false;}
            if (e.getActionMasked()==MotionEvent.ACTION_MOVE && Math.abs(e.getX()-downX)>dp(10)
                    && Math.abs(e.getX()-downX)>Math.abs(e.getY()-downY)) {
                swiping=true;getParent().requestDisallowInterceptTouchEvent(true);
            }
            return swiping;
        }
        @Override public boolean onTouchEvent(MotionEvent e) {
            if (!swiping) return super.onTouchEvent(e);
            float dx=e.getX()-downX;
            if (e.getActionMasked()==MotionEvent.ACTION_MOVE) setScrollX((int)(-dx/3));
            if (e.getActionMasked()==MotionEvent.ACTION_UP || e.getActionMasked()==MotionEvent.ACTION_CANCEL) {
                swiping=false;setScrollX(0);
                if (e.getActionMasked()==MotionEvent.ACTION_UP && Math.abs(dx)>dp(16)) {
                    int shift=Math.min(7,Math.max(1,Math.round(Math.abs(dx)/Math.max(1,getWidth()/9f))));
                    LocalDate next=selected.plusDays(dx>0?-shift:shift);
                    move(next.isBefore(CycleLog.EARLIEST)?CycleLog.EARLIEST:next.isAfter(today.plusDays(90))?today.plusDays(90):next);
                    if (ValueAnimator.areAnimatorsEnabled() && body.getChildCount()>3) {
                        View stripe=body.getChildAt(3);
                        stripe.setTranslationX(dx>0?-dp(22):dp(22));stripe.animate().translationX(0).setDuration(180);
                    }
                }
            }
            return true;
        }
    }

    private void edit(int mode) {
        if (!ready()) return;
        CycleLog next = new CycleLog(log);
        CycleLog.Entry item = next.entry(selected);
        String[] titles = {"经期","症状","妊娠测试结果","月经周期因素","绝经阶段"};
        String[] choices = new String[][]{FLOWS,SYMPTOMS,TESTS,FACTORS,STAGES}[mode];
        String[] labels = new String[choices.length];
        for (int n=0;n<labels.length;n++) labels[n]=t(choices[n]);
        int[] value = {new int[]{item.flow,item.symptoms,item.test,next.factors,next.stage}[mode]};
        AlertDialog.Builder dialog = privateDialog().setTitle(t(titles[mode])+(mode<=2?"\n"+date(selected,"yMMMEd"):""));
        if (mode==1 || mode==3) {
            boolean[] checked = new boolean[labels.length];
            for (int n=0;n<labels.length;n++) checked[n]=(value[0]&(1<<n))!=0;
            dialog.setMultiChoiceItems(labels,checked,(d,n,on) -> value[0]=on ? value[0]|(1<<n) : value[0]&~(1<<n));
        } else dialog.setSingleChoiceItems(labels,value[0],(d,n) -> value[0]=n);
        dialog.setNegativeButton(t("取消"),null).setPositiveButton(t("完成"),(d,n) -> {
            if (mode==0) item.flow=value[0];
            if (mode==1) item.symptoms=value[0];
            if (mode==2) item.test=value[0];
            if (mode==3) next.factors=value[0];
            if (mode==4) next.stage=value[0];
            if (mode<=2) next.set(selected,item,today);
            commit(next);
        });
        if (mode<=2 && (item.period() || item.extra()))
            dialog.setNeutralButton(t("删除当天所有记录"),(d,n) -> confirmErase(false));
        current=dialog.show();
    }
    private void options() {
        if (!ready()) return;
        CycleLog next = new CycleLog(log);
        current=privateDialog().setTitle(t("选项"))
            .setMultiChoiceItems(new String[]{t("月经预测")},new boolean[]{next.predict},(d,n,on) -> next.predict=on)
            .setNegativeButton(t("取消"),null).setPositiveButton(t("完成"),(d,n) -> commit(next))
            .setNeutralButton(t("清空经期追踪数据"),(d,n) -> confirmErase(true)).show();
    }
    private void confirmErase(boolean all) {
        if (!ready()) return;
        String label = t(all?"清空经期追踪数据":"删除当天所有记录");
        current=privateDialog().setTitle(label).setMessage(t("此操作无法撤销。"))
            .setNegativeButton(t("取消"),null).setPositiveButton(label,(d,n) -> {
                CycleLog next = all ? new CycleLog() : new CycleLog(log);
                if (!all) next.set(selected,new CycleLog.Entry(),today);
                commit(next);
            }).show();
    }
    private void calendar(LocalDate initial) {
        if (!ready()) return;
        CycleLog draft = new CycleLog(log);
        LinearLayout panel = column();inset(panel,12,10);
        panel.setBackgroundColor(bg);
        LocalDate first = initial.withDayOfMonth(1);
        class Grid {
            LocalDate month = first;
            void draw() {
                panel.removeAllViews();
                LinearLayout head = row();
                TextView prev = text("‹",26,blue,true), next = text("›",26,blue,true);
                prev.setGravity(Gravity.CENTER);next.setGravity(Gravity.CENTER);
                prev.setContentDescription(t("上个月"));next.setContentDescription(t("下个月"));
                prev.setOnClickListener(v->{ if(month.isAfter(CycleLog.EARLIEST)){month=month.minusMonths(1);draw();} });
                next.setOnClickListener(v->{ if(month.plusMonths(1).compareTo(today.plusDays(90))<=0){month=month.plusMonths(1);draw();} });
                head.addView(prev,dp(44),dp(44));
                TextView title = text(date(month,"yMMMM"),17,ink,true);
                title.setGravity(Gravity.CENTER);head.addView(title,weight());
                head.addView(next,dp(44),dp(44));panel.addView(head);
                int offset=month.getDayOfWeek().getValue()%7;
                LinearLayout days = row();
                for (int n=0;n<7;n++) {
                    TextView w=text(month.minusDays(offset).plusDays(n).getDayOfWeek().getDisplayName(TextStyle.NARROW,locale),12,muted,false);
                    w.setGravity(Gravity.CENTER);days.addView(w,weight());
                }
                panel.addView(days);
                CycleLog.Estimate forecast=draft.estimate(draft.history(today),today);
                int cells=(offset+month.lengthOfMonth()+6)/7*7;
                LinearLayout week=null;
                for (int i=0;i<cells;i++) {
                    if(i%7==0){week=row();panel.addView(week);}
                    FrameLayout cell = new FrameLayout(CycleTrackingActivity.this);
                    week.addView(cell,new LinearLayout.LayoutParams(0,dp(44),1f));
                    int n=i-offset+1;
                    if(n<1 || n>month.lengthOfMonth()) continue;
                    LocalDate day=month.withDayOfMonth(n);
                    CycleLog.Entry item=draft.entry(day);
                    cell.addView(new Marker(item.period(),forecast,day),new FrameLayout.LayoutParams(dp(32),dp(32),Gravity.CENTER));
                    if (day.equals(today)) {
                        View ring = new View(CycleTrackingActivity.this);
                        GradientDrawable outline = shape(Color.TRANSPARENT, 18);
                        outline.setStroke(dp(1.4f),ink);
                        ring.setBackground(outline);
                        cell.addView(ring,new FrameLayout.LayoutParams(dp(34),dp(34),Gravity.CENTER));
                    }
                    TextView num=text(String.valueOf(n),15,item.period()?Color.WHITE:day.isAfter(today)&&!forecast.contains(day)?muted:ink,true);
                    num.setGravity(Gravity.CENTER);cell.addView(num,-1,-1);
                    if(item.extra()){
                        View dot=new View(CycleTrackingActivity.this);
                        dot.setBackground(shape(purple,4));
                        cell.addView(dot,new FrameLayout.LayoutParams(dp(5),dp(5),Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL));
                    }
                    cell.setContentDescription(accessibility(day,item,forecast));
                    cell.setSelected(item.period());
                    if(!day.isAfter(today))cell.setOnClickListener(v->{draft.toggle(day,today);draw();});
                }
                action(panel,t("回到今天"),()->{month=today.withDayOfMonth(1);draw();});
                note(panel,"轻点可多选。实心为已记录，条纹为预计开始范围，紫点为其他记录。浅蓝为预计易孕窗口，蓝圈为估算排卵日。");
            }
        }
        new Grid().draw();
        ScrollView scroll = new ScrollView(this);scroll.addView(panel);
        current=privateDialog().setTitle(t("添加经期")).setView(scroll)
            .setNegativeButton(t("取消"),null).setPositiveButton(t("完成"),(d,n)->commit(draft)).show();
    }
private final ExecutorService sharing=Executors.newSingleThreadExecutor();
    private final Runnable poll=()->sync(null);
    private java.util.concurrent.Future<?> transfer;
    private int shareEpoch,shown;
    private boolean running,queued,stopping;
    private LinearLayout panel;
    private CycleSharing.Result shared;
    private String status,lastSpace;
    private void clearSharing(){
        screen.removeCallbacks(poll);shareEpoch++;
        if(transfer!=null)transfer.cancel(true);
        shared=null;panel=null;lastSpace=null;running=false;queued=false;stopping=false;status=null;shown=0;
    }
    private void sync(String agreed){
        if(!ready())return;
        if(running){queued=true;return;}
        screen.removeCallbacks(poll);
        int ticket=++shareEpoch;
        String slot=version.slot;
        CycleLog snapshot=log;
        running=true;showPanel();
        transfer=sharing.submit(()->{
            SharedSecureStore vault=new SharedSecureStore(getApplicationContext());
            CycleSharing service=new CycleSharing(new CycleSharing.Store(){
                public String get(String key)throws Exception{return vault.get(key);}
                public void put(String key,String value)throws Exception{vault.put(key,value);}
                public org.json.JSONObject call(String path,org.json.JSONObject data,String token)throws Exception{
                    return SyncPilot.sharedCall(path,data,token);
                }
            });
            try{
                CycleSharing.Result result=service.sync(slot,snapshot,agreed);
                runOnUiThread(()->complete(ticket,result,null));
            }catch(Exception failure){
                String key=failure instanceof CycleSharing.Failure?((CycleSharing.Failure)failure).key:
                    "共享暂不可用，请联网后刷新。本机记录不受影响。";
                runOnUiThread(()->complete(ticket,null,key));
            }
        });
    }
    private void complete(int ticket,CycleSharing.Result result,String error){
        if(!isPrivateReady()||ticket!=shareEpoch)return;
        running=false;
        if(result==null||shared==null||!result.space.equals(shared.space)||result.peer==null)shown=0;
        if(result!=null){lastSpace=result.active?result.space:null;stopping=false;}
        if("登录并绑定伴侣后可共享。".equals(error)){lastSpace=null;stopping=false;}
        shared=result;status=error;showPanel();
        if(queued){queued=false;sync(null);}
        else screen.postDelayed(poll,30000);
    }
    private void enable(){
        if(!ready()||shared==null||running)return;
        String space=shared.space;
        current=privateDialog().setTitle(t("共享我的全部经期记录"))
            .setMessage(t("当前绑定的伴侣可只读查看历史和后续日期、预测、流量、症状、妊娠测试、周期因素和绝经阶段。随时可以停止共享。"))
            .setNegativeButton(t("取消"),null).setPositiveButton(t("开启共享"),(d,n)->{
                if(ready()&&!running&&shared!=null&&space.equals(shared.space))sync(space);
            }).show();
    }
    private void stopSharing(){
        if(!ready()||lastSpace==null||running)return;
        try{
            String name=version.slot.substring("cycle-v1:".length());
            new SharedSecureStore(this).put(CycleSharing.consent(name,lastSpace),"stop");
            stopping=true;sync(null);
        }catch(Exception failure){note(panel,"保存失败，请重新打开后再试。");}
    }
    private void showPanel(){
        if(panel==null)return;
        panel.removeAllViews();
        LinearLayout title=row();
        title.addView(text(t("伴侣共享"),17,ink,true),weight());
        if(running)title.addView(new android.widget.ProgressBar(this),dp(28),dp(28));
        else if(version!=null&&!"cycle-v1:device-only".equals(version.slot))action(title,t("刷新"),()->sync(null));
        panel.addView(title,-1,-2);
        if(status!=null)note(panel,status);
        if(shared!=null){
            if(shared.active)note(panel,shared.otherDevice?"另一台设备正在共享。":"已与当前伴侣共享全部记录。");
            if((!shared.active||shared.otherDevice)&&!running&&!stopping)action(panel,t("共享我的全部经期记录"),this::enable);
        }
        if(stopping)note(panel,"待联网停止共享。伴侣仍可能看到上次的记录。");
        else if(lastSpace!=null&&!running)action(panel,t("停止共享"),this::stopSharing);
        if(shared==null)return;
        if(shared.peer==null){note(panel,"伴侣尚未共享");return;}
        action(panel,(shown>0?"⌄   ":"›   ")+t("伴侣的经期记录（只读）"),()->{shown=shown>0?0:30;showPanel();});
        if(shown>0)details(shared.peer);
    }
    private String all(String[] labels,int flags){
        ArrayList<String> items=new ArrayList<>();
        for(int i=0;i<labels.length;i++)if((flags&(1<<i))!=0)items.add(t(labels[i]));
        return android.text.TextUtils.join(" · ",items);
    }
    private void line(String key,String detail){
        panel.addView(text(t(key)+" · "+detail,15,ink,false),-1,-2);
    }
    private void details(CycleLog peer){
        CycleLog.Estimate estimate=peer.estimate(peer.history(today),today);
        panel.addView(text(t("下次月经"),16,RED,true));
        switch(estimate.state){
            case PAUSED:note(panel,"已暂停预测。请查看选项和周期因素。");break;
            case FEW:note(panel,"记录至少三次经期的开始日后显示估算。");break;
            case UNEVEN:note(panel,"近期记录间隔差异较大，暂不预测。");break;
            case EXPIRED:note(panel,"预计范围已过，请核对或补记经期。");break;
            default:
                panel.addView(text(date(estimate.from,"yMMMd")+" – "+date(estimate.to,"yMMMd"),16,ink,true));
                panel.addView(text(t("预计开始范围 · 周期间隔中位数 {0} 天").replace("{0}",String.valueOf(estimate.median)),14,muted,false));
        }
        if(estimate.window!=null)windowCard(panel,estimate.window,true);
        if(peer.factors!=0)line("月经周期因素",all(FACTORS,peer.factors));
        if(peer.stage!=0)line("绝经阶段",t(STAGES[peer.stage]));
        int n=0;
        for(LocalDate day:peer.days()){
            if(++n>shown){action(panel,t("查看更多"),()->{shown+=30;showPanel();});break;}
            gap(panel,12);panel.addView(text(date(day,"yMMMd"),16,ink,true));
            CycleLog.Entry e=peer.entry(day);
            if(e.flow!=0)line("出血",t(FLOWS[e.flow]));
            if(e.symptoms!=0)line("症状",all(SYMPTOMS,e.symptoms));
            if(e.test!=0)line("妊娠测试结果",t(TESTS[e.test]));
        }
    }
}
