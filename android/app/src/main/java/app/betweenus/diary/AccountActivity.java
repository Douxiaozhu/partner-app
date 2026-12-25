package app.betweenus.diary;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.ArrayAdapter;
import android.widget.TextView;
import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/** Account onboarding and settings. Does not open, alter or upload any diary records. */
public final class AccountActivity extends PrivatePartnerActivity {
    private static final int PICK_AVATAR=875;
    private static final ExecutorService WORK=Executors.newSingleThreadExecutor();
    private static final String PREF="account_entry_v1", USED="activated";
    private SharedSecureStore vault;
    private ScrollView screen;
    private LinearLayout page, form, feedback, photoSlot, actions;
    private View heroTile, heroMark;
    private TextView status;
    private EditText displayEntry, numberEntry, secretEntry, verifyEntry, oldPasswordEntry;
    private Boolean passwordConfigured;
    private boolean backupLogin, editingPassword, passwordByRecovery;
    private static final int SECRET=InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD;
    private String account, token, draftAvatar;
    private AccountDetails savedProfile;
    private Bitmap avatar;
    private boolean night, login, startedFromWelcome, busy, selectingPhoto;
    private int bg, card, ink, muted, accent, soft, buttonColor;

    interface Job { Runnable run() throws Exception; }

    static boolean requiresSignIn(Activity a) {
        boolean updated=false;
        try {
            PackageInfo p=a.getPackageManager().getPackageInfo(a.getPackageName(),0);
            updated=p.firstInstallTime!=p.lastUpdateTime;
        } catch (Exception ignored) {}
        File base=a.getNoBackupFilesDir();
        boolean existing=new File(base,"between-us.json").exists()||new File(base,"between-us.json.bak").exists();
        return AccountDetails.needsOnboarding(updated,existing,a.getSharedPreferences(PREF,MODE_PRIVATE).getBoolean(USED,false));
    }

    static final class Header {
        final boolean signedIn;
        final String name, number;
        final Bitmap avatar;
        Header(boolean signedIn,String name,String number,Bitmap avatar) {
            this.signedIn=signedIn;this.name=name;this.number=number;this.avatar=avatar;
        }
    }

    static Header cachedHeader(SharedSecureStore vault) {
        try {
            String raw=vault.get("last_session");
            if (raw==null) return new Header(false,null,null,null);
            JSONObject session=new JSONObject(raw);
            String scope=SharedCipher.username(session.getString("name"));
            AccountDetails profile=readCached(vault,scope);
            if (profile==null || !profile.complete()) return new Header(true,null,null,null);
            return new Header(true,profile.displayName,profile.number,AccountAvatar.decode(profile.avatar));
        } catch (Exception ignored) { return new Header(false,null,null,null); }
    }

    private static AccountDetails readCached(SharedSecureStore vault,String scope) {
        try {
            String data=vault.get("profile:"+scope);
            return data==null?null:AccountDetails.read(new JSONObject(data));
        } catch (Exception ignored) { return null; }
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        startedFromWelcome=getIntent().getBooleanExtra("welcome",false);
        login=getIntent().getBooleanExtra("login",false);
        language=getSharedPreferences("appearance",MODE_PRIVATE).getString("language","zh-Hans");
        step=login?Enrollment.Step.LOGIN:Enrollment.Step.IDENTITY;
        if(state!=null){
            draftName=state.getString("enrollName","");draftNumber=state.getString("enrollNumber","");
            legacyID=state.getString("legacy","");
            step=Enrollment.Step.valueOf(state.getString("enrollStep",step.name()));
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT>=29) {
            getWindow().setStatusBarContrastEnforced(false);
            getWindow().setNavigationBarContrastEnforced(false);
        }
        if (Build.VERSION.SDK_INT>=30) getWindow().setDecorFitsSystemWindows(false);
        else getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        night=(getResources().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES;
        DiaryColor color=DiaryColor.fromId(getSharedPreferences("appearance",MODE_PRIVATE).getString("accent",""));
        bg=night?0xff101015:0xfff4f3f8;
        card=night?0xff25252b:Color.WHITE;
        ink=night?0xfff7f6fa:0xff1d1b22;
        muted=night?0xffc0bdca:0xff575262;
        accent=color.text(night); soft=color.surface(night);
        buttonColor=color.primary;
        vault=new SharedSecureStore(this);
        shell(); welcome(startedFromWelcome);
        readAfterRecreation=state!=null;
    }
    private boolean readAfterRecreation,resumeStarted;
    private final java.util.ArrayDeque<Runnable> deferredAccountUpdates=new java.util.ArrayDeque<>();
    @Override protected void privateBack(){if(isPrivateReady())handleBack();else finish();}
    @Override protected void onPrivateReady(){
        while(isPrivateReady()&&!deferredAccountUpdates.isEmpty())deferredAccountUpdates.removeFirst().run();
        if(resumeStarted)return;
        resumeStarted=true;
        if(startedFromWelcome&&readAfterRecreation) {
            // If the Activity was recreated while the worker was running, check its result on the same queue.
            run("正在读取账户…",()->{
                String raw=vault.get("last_session");
                if(raw==null)return ()->{};
                JSONObject info=new JSONObject(raw);
                String user=SharedCipher.username(info.getString("name")),session=SharedCipher.key(info.getString("token"));
                return ()->{account=user;token=session;setResult(RESULT_OK);success(true);};
            });
        }
        if (!startedFromWelcome) run("正在读取账户…",()->{
            String raw=vault.get("last_session");
            if (raw==null) return ()->{};
            JSONObject info=new JSONObject(raw);
            String user=SharedCipher.username(info.getString("name"));
            String session=SharedCipher.key(info.getString("token"));
            AccountDetails cached=readCached(vault,user);
            Bitmap preview=cached==null?null:AccountAvatar.decode(cached.avatar);
            return ()->{account=user;token=session;savedProfile=cached;draftAvatar=cached==null?null:cached.avatar;
                avatar=preview;profile(false);refreshProfile();};
        });
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) WindowChrome.appearance(getWindow(),night);
    }

    private void shell() {
        screen=new ScrollView(this);
        screen.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{DiaryColor.mix(bg,accent,night?.13:.085),bg,bg}));screen.setFillViewport(true);
        screen.setClipToPadding(false);screen.setVerticalScrollBarEnabled(false);
        screen.setSaveEnabled(false);
        FrameLayout frame=new FrameLayout(this);
        page=new LinearLayout(this) {
            @Override protected void onMeasure(int w,int h) {
                int available=MeasureSpec.getSize(w);
                super.onMeasure(MeasureSpec.makeMeasureSpec(Math.min(available,dp(460)),MeasureSpec.EXACTLY),h);
            }
        };
        page.setOrientation(LinearLayout.VERTICAL);page.setPadding(dp(22),dp(18),dp(22),dp(24));
        page.setFocusableInTouchMode(true);
        frame.addView(page,new FrameLayout.LayoutParams(-1,-2,Gravity.TOP|Gravity.CENTER_HORIZONTAL));
        screen.addView(frame,new ScrollView.LayoutParams(-1,-2));setContentView(screen);
        screen.setOnApplyWindowInsetsListener((view,insets)->{
            int l,r,top,b;
            if (Build.VERSION.SDK_INT>=30) {
                android.graphics.Insets safe=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
                l=safe.left;r=safe.right;top=safe.top;b=Math.max(safe.bottom,insets.getInsets(WindowInsets.Type.ime()).bottom);
            } else {
                l=insets.getSystemWindowInsetLeft();r=insets.getSystemWindowInsetRight();
                top=insets.getSystemWindowInsetTop();b=insets.getSystemWindowInsetBottom();
            }
            view.setPadding(l,top,r,b);
            return Build.VERSION.SDK_INT>=30?WindowInsets.CONSUMED:insets.consumeSystemWindowInsets();
        });
        screen.requestApplyInsets();WindowChrome.appearance(getWindow(),night);
    }

    private void hero(String banner,String title,String note,int icon) {
        page.removeAllViews();
        LinearLayout hero=column();
        hero.setPadding(dp(22),dp(19),dp(22),dp(20));hero.setBackground(round(soft,28));
        ImageView emblem=new ImageView(this);
        emblem.setImageResource(icon);emblem.setImageTintList(ColorStateList.valueOf(accent));
        emblem.setScaleType(ImageView.ScaleType.FIT_CENTER);emblem.setPadding(dp(10),dp(10),dp(10),dp(10));
        emblem.setBackground(round(card,16));emblem.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        hero.addView(emblem,new LinearLayout.LayoutParams(dp(49),dp(49)));
        heroTile=hero;heroMark=emblem;
        TextView overline=label(banner,12,accent,true);
        overline.setLetterSpacing(.11f);margin(hero,overline,14,4);
        TextView heading=label(title,30,ink,true);
        if (Build.VERSION.SDK_INT>=28) heading.setAccessibilityHeading(true);
        margin(hero,heading,0,5);hero.addView(label(note,14,muted,false));
        margin(page,hero,0,16);
        form=column();form.setBackground(round(card,25));form.setPadding(dp(16),dp(12),dp(16),dp(14));
        margin(page,form,0,8);
        feedback=column();page.addView(feedback);
        status=label("",13,accent,true);status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        margin(feedback,status,2,3);status.setVisibility(View.GONE);
        actions=column();page.addView(actions);
    }

    private Enrollment.Step step=Enrollment.Step.IDENTITY;
    private String draftName="", draftNumber="", legacyID="",language="zh-Hans";
    private boolean entering;
    private Button submitButton;
    private TextView passwordHint;
    private int direction=1;
    private String t(String key){return LocalCopy.text(language,key);}

    private void heading(String title,String detail,boolean success){
        page.removeAllViews();screen.scrollTo(0,0);
        LinearLayout top=column();top.setGravity(Gravity.CENTER_HORIZONTAL);
        PartnerMark mark=new PartnerMark(this,accent,night,success);
        top.addView(mark,new LinearLayout.LayoutParams(dp(182),dp(getResources().getConfiguration().screenHeightDp<660?91:124)));
        heroTile=top;heroMark=mark;
        if(!login&&!success){
            LinearLayout progress=new LinearLayout(this);
            boolean second=step==Enrollment.Step.PASSWORD;
            progress.setContentDescription(t(second?"第 2 步，共 2 步":"第 1 步，共 2 步"));
            for(int i=0;i<2;i++){
                View part=new View(this);part.setBackground(round(i==0||second?accent:DiaryColor.mix(bg,accent,.20),4));
                LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(dp(29),dp(4));p.setMargins(dp(2),0,dp(2),0);
                progress.addView(part,p);
                if(i==1&&second&&ValueAnimator.areAnimatorsEnabled()){
                    part.setPivotX(0);part.setScaleX(.15f);
                    part.animate().scaleX(1).setDuration(300).setInterpolator(new PathInterpolator(.2f,.8f,.2f,1)).start();
                }
            }
            top.addView(progress,new LinearLayout.LayoutParams(-2,-2));
        }
        TextView heading=label(title,29,ink,true);heading.setGravity(Gravity.CENTER);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        if(Build.VERSION.SDK_INT>=28)heading.setAccessibilityHeading(true);
        margin(top,heading,14,6);
        TextView note=label(detail,15,muted,false);note.setGravity(Gravity.CENTER);margin(top,note,0,0);
        margin(page,top,0,24);
        form=column();
        GradientDrawable surface=round(card,24);
        surface.setStroke(dp(1),DiaryColor.mix(card,ink,night?.10:.07));
        form.setBackground(surface);form.setPadding(dp(16),dp(11),dp(16),dp(12));
        margin(page,form,0,14);
        feedback=column();page.addView(feedback);
        status=label("",14,accent,true);status.setGravity(Gravity.CENTER);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        margin(feedback,status,0,9);status.setVisibility(View.GONE);
        actions=column();page.addView(actions);
    }

    private void captureInputs(){
        if(!entering)return;
        if(step==Enrollment.Step.IDENTITY&&displayEntry!=null)draftName=displayEntry.getText().toString();
        if(numberEntry!=null){
            String typed=numberEntry.getText().toString();
            if(step==Enrollment.Step.RECOVERY){
                legacyID=typed;
                if(typed.matches("[0-9]+"))draftNumber=typed;
            }else draftNumber=typed;
        }
    }
    private void moveTo(Enrollment.Step target,boolean forward){
        if(busy)return;
        captureInputs();
        if(target==Enrollment.Step.RECOVERY&&(legacyID.isEmpty()||legacyID.matches("[0-9]+")))legacyID=draftNumber;
        hideKeyboard();direction=forward?1:-1;
        step=target;welcome(true);
    }
    private void welcome(boolean animate) {
        entering=false;clearCredentialFields();editingPassword=false;submitButton=null;passwordHint=null;
        login=step==Enrollment.Step.LOGIN||step==Enrollment.Step.RECOVERY;
        backupLogin=step==Enrollment.Step.RECOVERY;
        boolean identity=step==Enrollment.Step.IDENTITY;
        String title=identity?"创建伴侣账号":!login?"设置密码":backupLogin?"备用登录":"欢迎回来";
        String note=identity?"取个名字，再选一个登录用的 ID。":!login?t("伴侣 ID")+"  ·  "+draftNumber:
            backupLogin?"使用你之前保存的恢复密钥。":"使用伴侣 ID 和密码登录。";
        heading(title,note,false);
        if(identity){
            displayEntry=field(form,"用户名","请输入用户名",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,96);
            displayEntry.setText(draftName);
        }
        if(backupLogin){
            numberEntry=field(form,"伴侣 ID 或旧版登录名","请输入",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,48);
            numberEntry.setText(legacyID.isEmpty()?draftNumber:legacyID);
            secretEntry=field(form,"备用恢复密钥","粘贴完整密钥",SECRET,96);
        }else{
            if(identity||login){
                numberEntry=field(form,"伴侣 ID",login?"请输入伴侣 ID":"6–12 位数字，不以 0 开头",InputType.TYPE_CLASS_NUMBER,32);
                numberEntry.setText(draftNumber);
            }
            if(!identity){
                secretEntry=field(form,"密码","请输入密码",SECRET,512);
                if(!login){
                    verifyEntry=field(form,"确认密码","请再次输入密码",SECRET,512);
                    passwordHint=label("至少 6 个字符",13,muted,false);
                    margin(form,passwordHint,3,4);
                }
            }
        }
        entering=true;
        connect(displayEntry,numberEntry);connect(numberEntry,secretEntry);connect(secretEntry,verifyEntry);connect(verifyEntry,null);
        button(actions,identity?"继续":login?"登录":"创建账号",true,this::authenticate);
        submitButton=(Button)actions.getChildAt(0);
        if(!login&&!identity)button(actions,"上一步",false,()->moveTo(Enrollment.Step.IDENTITY,false));
        if(login)button(actions,backupLogin?"返回密码登录":"使用备用恢复密钥",false,
            ()->moveTo(backupLogin?Enrollment.Step.LOGIN:Enrollment.Step.RECOVERY,!backupLogin));
        if(identity||login&&!backupLogin)button(actions,login?"没有账号？去注册":"已有账号？去登录",false,
            ()->moveTo(login?Enrollment.Step.IDENTITY:Enrollment.Step.LOGIN,!login));
        if(identity || login && !backupLogin) {
            AIChat.Pilot build=chatBuild(this);
            if(build!=null)button(actions,"Gemini 在线聊天",false,()->new WelcomeChat(build).show());
            button(actions,"离线体验 AI 灵感",false,this::offlineIdeas);
        }
        if(identity){
            button(actions,"隐私政策",false,()->{
                try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(SharedCipher.HOST+"/privacy")));}
                catch(android.content.ActivityNotFoundException unavailable){setStatus("没有可用的浏览器。");}
            });
            TextView link=(TextView)actions.getChildAt(actions.getChildCount()-1);
            link.setTextSize(13);link.setTextColor(muted);
        }
        button(actions,"检查同步连接",false,this::checkConnection);
        if(!startedFromWelcome)button(actions,"关闭",false,this::finish);
        page.requestFocus();
        if(animate)animateAccount();
    }

    static AIChat.Pilot chatBuild(Activity host) {
        try { return AIChat.Pilot.bundled(host.getAssets().open("PartnerQAInvite.txt")); }
        catch(java.io.IOException absent) { return null; }
    }

    // Kept separate from account work and the journal. Only the dedicated editor
    // and successfully sent questions can contribute to this request.
    private static final ExecutorService CHAT_WORK=Executors.newSingleThreadExecutor();
    private WelcomeChat welcomeChat;
    @Override protected void onStop() {
        if(welcomeChat!=null)welcomeChat.stop();
        super.onStop();
    }
    private final class WelcomeChat {
        final AIChat.Pilot build;
        final LinearLayout content=column(),messages=column();
        final ScrollView scroll=new ScrollView(AccountActivity.this);
        final EditText editor=new EditText(AccountActivity.this);
        final TextView state=label("",14,muted,false);
        final java.util.ArrayList<String> context=new java.util.ArrayList<>();
        final android.app.AlertDialog dialog;
        java.util.concurrent.Future<?> pending;
        int generation;

        WelcomeChat(AIChat.Pilot build) {
            this.build=build;
            content.setPadding(dp(18),dp(8),dp(18),0);
            scroll.addView(messages);
            content.addView(scroll,new LinearLayout.LayoutParams(-1,dp(230),1));
            intro();
            margin(content,state,5,5);
            state.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            state.setVisibility(View.GONE);
            editor.setHint(t("输入消息"));
            editor.setTextSize(16);editor.setTextColor(ink);editor.setHintTextColor(muted);
            editor.setBackground(round(soft,18));
            editor.setPadding(dp(14),dp(10),dp(14),dp(10));
            editor.setMinHeight(dp(48));editor.setMaxLines(4);
            editor.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            editor.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
            editor.setSaveEnabled(false);
            editor.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
            margin(content,editor,3,2);
            dialog=privateDialog().setTitle(t("Gemini 在线聊天")).setView(content)
                .setPositiveButton(t("发送"),null).setNeutralButton(t("清空对话"),null)
                .setNegativeButton(t("关闭"),null).create();
        }
        void intro() {
            messages.addView(label("今天想聊点什么？",19,ink,true));
            margin(messages,label("仅限在美国或日本的成年开发人员内测。",13,muted,false),8,4);
            margin(messages,label("发送本次提问和最近两条问题。请勿输入私人信息。",13,muted,false),0,4);
            margin(messages,label("Google 可能保存或人工审核问答。手帐和私聊请留在本机，不要粘贴到这里。",13,muted,false),0,8);
        }
        void show() {
            if(!isPrivateReady() || busy || welcomeChat!=null)return;
            hideKeyboard();welcomeChat=this;
            dialog.setOnDismissListener(d->{
                ++generation;
                if(pending!=null)pending.cancel(true);
                editor.setText("");messages.removeAllViews();context.clear();
                if(welcomeChat==this)welcomeChat=null;
            });
            dialog.show();
            if(dialog.getWindow()!=null)dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener(v->{if(pending==null)send();else stop();});
            dialog.getButton(android.content.DialogInterface.BUTTON_NEUTRAL).setOnClickListener(v->{
                stop();context.clear();editor.setText("");messages.removeAllViews();intro();
                state.setVisibility(View.GONE);
            });
        }
        void stop() {
            generation++;
            if(pending!=null) {
                pending.cancel(true);pending=null;
                editor.setEnabled(true);dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setText(t("发送"));
                state.setVisibility(View.GONE);
            }
        }
        void line(String text,boolean mine) {
            if(messages.getChildCount()>=60)messages.removeViews(0,2);
            TextView bubble=label("",16,mine?Color.WHITE:ink,false);
            bubble.setSaveEnabled(false);bubble.setTextIsSelectable(true);bubble.setText(text);
            bubble.setPadding(dp(12),dp(9),dp(12),dp(9));
            bubble.setBackground(round(mine?buttonColor:soft,16));
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-2,-2);
            params.gravity=mine?Gravity.END:Gravity.START;
            params.setMargins(mine?dp(24):0,dp(5),mine?0:dp(24),dp(5));
            messages.addView(bubble,params);
        }
        void send() {
            if(!isPrivateReady() || !dialog.isShowing() || pending!=null)return;
            String text=editor.getText().toString().trim();
            if(text.isEmpty())return;
            state.setVisibility(View.VISIBLE);
            if(!AIChat.Question.allowed(text,true)) {
                state.setText(t(text.length()>1200?"这段文字较长，请复制需要的部分，最多 1200 个字符。":"请去掉私人信息、凭据或链接后再发送。"));
                return;
            }
            AIChat.Request request=AIChat.Request.ask(language,text,context,build,"warm");
            int current=++generation;
            state.setText(t("正在回复…"));editor.setEnabled(false);
            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setText(t("停止回复"));
            pending=CHAT_WORK.submit(()->{
                try {
                    AIChat.Answer reply=PartnerAI.chat(request,null);
                    runOnUiThread(()->finishTurn(current,text,reply,200));
                } catch(Exception unavailable) {
                    int code=unavailable instanceof PartnerAI.Problem?((PartnerAI.Problem)unavailable).status:503;
                    runOnUiThread(()->finishTurn(current,text,null,code));
                }
            });
        }
        void finishTurn(int current,String text,AIChat.Answer reply,int code) {
            if(current!=generation || !isPrivateReady() || welcomeChat!=this || !dialog.isShowing())return;
            pending=null;editor.setEnabled(true);
            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setText(t(reply==null?"重试":"发送"));
            if(reply==null) {state.setText(t(AIChat.error(code==401?403:code)));return;}
            state.setVisibility(View.GONE);
            if(context.isEmpty())messages.removeAllViews();
            context.add(text);if(context.size()>2)context.remove(0);
            line(text,true);line(reply.text,false);editor.setText("");
            scroll.post(()->scroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    // A modal over the welcome form keeps partially entered credentials out of the preview.
    // No activity result, enrollment change, account lookup, diary or save callback.
    private void offlineIdeas() {
        if (!isPrivateReady() || busy) return;
        hideKeyboard();
        String[] titles = new String[PartnerAI.TITLES.length];
        for (int i=0; i<titles.length; i++) titles[i] = t(PartnerAI.TITLES[i]);
        privateDialog().setTitle(t("离线体验 AI 灵感"))
            .setItems(titles, (dialog, kind) -> new OfflinePreview(kind).show())
            .setNegativeButton(t("关闭"), null).show();
    }

    private final class OfflinePreview {
        final int kind;
        final LinearLayout controls = column(), results = column();
        final Spinner topic, city, budget, slot, duration, noteLanguage;
        int round;

        OfflinePreview(int kind) {
            this.kind = kind;
            controls.setBackgroundColor(bg);
            controls.setPadding(dp(18),dp(12),dp(18),dp(12));
            margin(controls, label("本机模拟，不用登录。进入手帐后才能保存计划和查看回忆。",14,muted,false),0,8);
            topic = picker(PartnerAI.PREFERENCES[kind], PartnerAI.TOPIC_LABELS[kind], 0);
            if (kind == PartnerAI.NOTE) {
                city = budget = slot = duration = null;
                noteLanguage = picker("文案语言", LocalCopy.LABELS, Math.max(0, java.util.Arrays.asList(LocalCopy.IDS).indexOf(language)));
            } else {
                noteLanguage = null;
                city = picker("约会城市", PartnerAI.CITY_LABELS, 0);
                budget = picker("两人预算", PartnerAI.BUDGET_LABELS, 1);
                slot = picker("开始时间", new String[]{"明天上午","明天下午","明天晚上"}, 1);
                duration = picker("可用时间", PartnerAI.DURATIONS, 1);
                if (kind == PartnerAI.PLACE) margin(controls, label("只提供选店或拍照思路。出发前请向商家或场馆核实地点、价格和开放时间。",13,muted,false),4,8);
            }
            controls.addView(results,-1,-2);
            reset();
        }

        Spinner picker(String name, String[] values, int initial) {
            TextView caption = label(name,13,muted,true);
            margin(controls,caption,6,0);
            Spinner choice = new Spinner(AccountActivity.this);
            choice.setId(View.generateViewId());
            caption.setLabelFor(choice.getId());
            String[] options = new String[values.length];
            for (int i=0; i<options.length; i++) options[i] = t(values[i]);
            ArrayAdapter<String> adapter = new ArrayAdapter<>(AccountActivity.this, android.R.layout.simple_spinner_item, options);
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            choice.setAdapter(adapter);
            choice.setSelection(initial);
            choice.setMinimumHeight(dp(46));
            controls.addView(choice,-1,-2);
            choice.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
                int prior = initial;
                public void onNothingSelected(android.widget.AdapterView<?> parent) {}
                public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                    if (position != prior) { prior = position; reset(); }
                }
            });
            return choice;
        }

        void reset() {
            round = 0;
            results.removeAllViews();
            button(results,"生成灵感",true,this::generate);
        }

        void generate() {
            if (!isPrivateReady()) return;
            boolean note = kind == PartnerAI.NOTE;
            java.time.ZoneId zone = java.time.ZoneId.systemDefault();
            int hour = note ? 0 : 9 + 5 * Math.max(0, slot.getSelectedItemPosition());
            long when = note ? 0 : java.time.LocalDate.now(zone).plusDays(1).atTime(hour,0).atZone(zone).toInstant().toEpochMilli();
            PartnerAI.Options input = new PartnerAI.Options(kind, Math.max(0,topic.getSelectedItemPosition()),
                note ? LocalCopy.IDS[Math.max(0,noteLanguage.getSelectedItemPosition())] : (LocalCopy.supported(language) ? language : LocalCopy.IDS[0]),
                note ? 0 : Math.max(0,city.getSelectedItemPosition()), note ? 0 : Math.max(0,budget.getSelectedItemPosition()),
                when, zone, note ? 120 : 60 * (1 + Math.max(0,duration.getSelectedItemPosition())));
            PartnerAI.Result pair = input.offline(round);
            round = (round+1)%3;
            results.removeAllViews();
            button(results,"换一组灵感",true,this::generate);
            for (int id : pair.indices) {
                TextView text = label("",16,ink,false);
                // The selected greeting language can differ from the UI language.
                text.setText(input.render(id));
                text.setTextIsSelectable(true);
                text.setLineSpacing(dp(4),1);
                text.setPadding(dp(14),dp(14),dp(14),dp(14));
                text.setBackground(round(card,16));
                margin(results,text,10,2);
            }
            results.post(() -> {
                if (isPrivateReady() && results.isAttachedToWindow())
                    results.requestRectangleOnScreen(new android.graphics.Rect(0,0,results.getWidth(),Math.min(dp(210),results.getHeight())));
            });
        }

        void show() {
            ScrollView scroll = new ScrollView(AccountActivity.this);
            scroll.addView(controls);
            privateDialog().setTitle(t(PartnerAI.TITLES[kind])).setView(scroll)
                .setNegativeButton(t("关闭"),null).show();
        }
    }

    private void connect(EditText edit,EditText next){
        if(edit==null)return;
        int action=next==null?android.view.inputmethod.EditorInfo.IME_ACTION_DONE:android.view.inputmethod.EditorInfo.IME_ACTION_NEXT;
        edit.setImeOptions(action|android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        edit.setOnEditorActionListener((v,id,event)->{
            if(busy)return true;
            if(id!=action&&id!=android.view.inputmethod.EditorInfo.IME_NULL)return false;
            if(event!=null&&event.getAction()!=android.view.KeyEvent.ACTION_DOWN)return true;
            if(next!=null)next.requestFocus();else authenticate();
            return true;
        });
        edit.addTextChangedListener(new android.text.TextWatcher(){
            @Override public void beforeTextChanged(CharSequence s,int a,int b,int c){}
            @Override public void onTextChanged(CharSequence s,int a,int b,int c){}
            @Override public void afterTextChanged(android.text.Editable s){
                if(!entering||busy)return;
                if(status.getVisibility()==View.VISIBLE)setStatus("");
                if(passwordHint==null||secretEntry==null||verifyEntry==null)return;
                char[] first=secret(secretEntry), second=secret(verifyEntry);
                try{
                    AccountPassword.validate(first);
                    boolean match=false;
                    if(second.length!=0)try{AccountPassword.confirm(first,second);match=true;}catch(IllegalArgumentException ignored){}
                    passwordHint.setText(t(match?"两次密码一致":"密码长度符合要求"));
                    passwordHint.setTextColor(accent);
                }catch(IllegalArgumentException e){
                    passwordHint.setText(t("至少 6 个字符"));passwordHint.setTextColor(muted);
                }finally{AccountPassword.clear(first);AccountPassword.clear(second);}
            }
        });
    }

    private void invalid(EditText input,String message){
        if(input==null)return;
        input.requestFocus();input.setError(t(message));
        input.setSelection(input.length());
        if(Build.VERSION.SDK_INT>=30)input.performHapticFeedback(android.view.HapticFeedbackConstants.REJECT);
        if(ValueAnimator.areAnimatorsEnabled()){
            android.animation.ObjectAnimator.ofFloat(input,View.TRANSLATION_X,0,-dp(4),dp(3),-dp(1),0).setDuration(225).start();
        }
    }

    private void success(boolean signedIn){
        entering=false;clearCredentialFields();submitButton=null;passwordHint=null;direction=1;
        heading(signedIn?"已登录":"账号已创建",signedIn?"欢迎回来":"可以在「我们」中备份恢复密钥。",true);
        form.setVisibility(View.GONE);
        button(actions,"进入伴侣",true,()->{setResult(RESULT_OK);finish();});
        if(!signedIn)button(actions,"备份备用恢复密钥",false,this::showRecovery);
        button(actions,"编辑账号资料",false,()->{profile(true);if(savedProfile==null)refreshProfile();});
        page.requestFocus();animateAccount();
        if(Build.VERSION.SDK_INT>=30)page.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM);
    }

    private void profile(boolean animate) {
        entering=false;submitButton=null;passwordHint=null;screen.scrollTo(0,0);
        clearCredentialFields();editingPassword=false;
        hero("PARTNER  ·  伴侣","我的账户",
            startedFromWelcome?"账户已准备好。可以先选一张头像，也可以直接开始。":
            "设置你的用户名和头像。账号资料仅对你自己的账号可见。",R.drawable.ic_people);
        photoSlot=column();form.addView(photoSlot);portrait();
        if (savedProfile!=null) {
            displayEntry=field(form,"用户名","请输入用户名",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,64);
            displayEntry.setText(savedProfile.displayName);
            if (savedProfile.complete()) {
                TextView n=label(t("伴侣 ID  ·  ")+savedProfile.number,14,muted,true);
                n.setTextIsSelectable(true);margin(form,n,3,8);
                numberEntry=null;
            } else {
                numberEntry=field(form,"伴侣 ID","6–12 位数字，不以 0 开头",InputType.TYPE_CLASS_NUMBER,12);
            }
            button(actions,"保存资料",true,this::saveProfile);
            if(savedProfile.complete())button(actions,Boolean.FALSE.equals(passwordConfigured)?"设置登录密码":"管理登录密码",false,()->passwordForm(false));
            else margin(form,label("保存伴侣 ID 后即可设置登录密码。",12,muted,false),2,0);
        } else {
            margin(form,label("尚未读取账号资料。联网后再编辑。",14,muted,false),4,8);
            button(actions,"重新读取资料",false,this::refreshProfile);
        }
        if (startedFromWelcome) button(actions,"进入伴侣",false,()->{setResult(RESULT_OK);finish();});
        button(actions,"备用恢复密钥",false,this::showRecovery);
        button(actions,"检查同步连接",false,this::checkConnection);
        if(!startedFromWelcome)button(actions,"返回",false,this::finish);
        page.requestFocus();
        if (animate) animateAccount();
    }

    private void checkConnection() {
        hideKeyboard();
        run("正在检查连接…",()->{
            String network=networkLabel();
            String report=network+SyncConnection.report(language,SyncPilot::checkService,SyncPilot::checkContactService,
                SyncPilot::checkMediaGate,SyncPilot.CONTACT_PREFERRED_ORIGIN==null?null:SyncPilot::checkBackupGate)
                +"\n\n"+t("账号与手帐优先线路")+" · "+SyncConnection.routeLabel(SyncPilot.accountOrigin())
                +"\n"+t("聊天优先线路")+" · "+SyncConnection.routeLabel(SyncPilot.contactOrigin());
            return ()->privateDialog().setTitle(t("检查同步连接")).setMessage(report)
                .setNeutralButton(t("重新检查"),(dialog,which)->checkConnection())
                .setPositiveButton(t("关闭"),null).show();
        });
    }

    // Display only the default transport at the start of this check. Never collect SSIDs or addresses.
    private String networkLabel() {
        try {
            android.net.ConnectivityManager cm=getSystemService(android.net.ConnectivityManager.class);
            if(cm==null)return "";
            android.net.Network active=cm.getActiveNetwork();
            if(active==null)return "";
            android.net.NetworkCapabilities caps=cm.getNetworkCapabilities(active);
            if(caps==null)return "";
            String name=caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)?"VPN":
                caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)?"Wi-Fi":
                caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR)?t("移动数据"):"";
            return name.isEmpty()?"":t("检查时的网络")+" · "+name+"\n\n";
        } catch(SecurityException unavailable){return "";}
    }

    private void portrait() {
        photoSlot.removeAllViews();
        LinearLayout row=new LinearLayout(this);row.setGravity(Gravity.CENTER_VERTICAL);
        ImageView circle=new ImageView(this);circle.setScaleType(ImageView.ScaleType.CENTER_CROP);
        circle.setBackground(round(soft,100));circle.setClipToOutline(true);
        if (avatar!=null) circle.setImageBitmap(avatar);
        else {
            circle.setImageResource(R.drawable.ic_people);circle.setImageTintList(ColorStateList.valueOf(accent));
            circle.setPadding(dp(17),dp(17),dp(17),dp(17));
        }
        circle.setContentDescription(t(avatar==null?"默认头像":"我的头像预览"));
        row.addView(circle,new LinearLayout.LayoutParams(dp(65),dp(65)));
        LinearLayout links=column();links.setPadding(dp(14),0,0,0);
        row.addView(links,new LinearLayout.LayoutParams(0,-2,1f));
        if (savedProfile!=null) {
            button(links,avatar==null?"选择头像":"更换头像",false,this::pickPhoto);
            if (draftAvatar!=null) button(links,"移除头像",false,()->{draftAvatar=null;avatar=null;portrait();setStatus("头像将在保存资料后更新。");});
        }
        margin(photoSlot,row,3,10);
        if (savedProfile!=null) margin(photoSlot,label("仅上传选中的小尺寸头像，不含定位信息。",12,muted,false),0,5);
    }

    private static char[] secret(EditText edit) {
        if(edit==null)return new char[0];
        char[] value=new char[edit.length()];edit.getText().getChars(0,value.length,value,0);
        return value;
    }
    private void clearCredentialFields() {
        for(EditText edit:new EditText[]{secretEntry,verifyEntry,oldPasswordEntry})
            if(edit!=null)edit.getText().clear();
        secretEntry=null;verifyEntry=null;oldPasswordEntry=null;
        displayEntry=null;numberEntry=null;
    }

    private void authenticate() {
        if(busy||!entering)return;
        captureInputs();
        final boolean signIn=login, legacy=login&&backupLogin;
        final String input=legacy?legacyID:draftNumber;
        final String name=draftName;
        final char[] password=secret(secretEntry), confirmation=secret(verifyEntry);
        Enrollment.Issue problem=Enrollment.check(step,name,input,password,confirmation);
        if(problem!=null||step==Enrollment.Step.IDENTITY){
            AccountPassword.clear(password);AccountPassword.clear(confirmation);
            if(problem==null){
                draftName=AccountDetails.name(name);draftNumber=AccountDetails.number(input);
                hideKeyboard();step=Enrollment.Step.PASSWORD;direction=1;welcome(true);return;
            }
            if(step==Enrollment.Step.PASSWORD&&(problem.field==Enrollment.Field.NAME||problem.field==Enrollment.Field.NUMBER))
                moveTo(Enrollment.Step.IDENTITY,false);
            EditText edit=problem.field==Enrollment.Field.NAME?displayEntry:problem.field==Enrollment.Field.NUMBER?numberEntry:
                problem.field==Enrollment.Field.SECRET?secretEntry:verifyEntry;
            invalid(edit,problem.message);return;
        }
        // Pass only validated char buffers to the worker, and wipe after use.
        secretEntry.getText().clear();if(verifyEntry!=null)verifyEntry.getText().clear();
        hideKeyboard();
        run(signIn?"正在登录…":"正在创建账户…",()->{
            try {
                String number=legacy?AccountDetails.identifier(input):AccountDetails.number(input);
                String pendingKey="pending-registration:"+number, pendingSalt="pending-password-salt:"+number;
                String key=null;
                JSONObject result;
                if(legacy){
                    key=SharedCipher.key(new String(password).trim());
                    result=SyncPilot.sharedCall("login",SyncPilot.fields("username",number,"key",key),null);
                } else if(signIn) {
                    String salt=SyncPilot.passwordSalt(number);
                    result=SyncPilot.passwordLogin(number,AccountPassword.proof(password,salt));
                    // Recover only the same request's local key after a lost registration response.
                    String stagedSalt=vault.get(pendingSalt);
                    boolean match=stagedSalt!=null && stagedSalt.equals(salt);
                    if(match)key=vault.get(pendingKey);
                } else {
                    String friendly=AccountDetails.name(name);AccountPassword.confirm(password,confirmation);
                    key=vault.get(pendingKey);
                    if(key==null){key=SharedCipher.newKey();vault.put(pendingKey,key);}
                    String salt=vault.get(pendingSalt);
                    if(salt==null){salt=AccountPassword.newSalt();vault.put(pendingSalt,salt);}
                    result=SyncPilot.registerAccount(friendly,number,key,salt,AccountPassword.proof(password,salt));
                }
                String canonical=SharedCipher.username(result.has("username")?result.getString("username"):
                    legacy&&!number.matches("[0-9]+")?number:result.getString("username"));
                String session=SharedCipher.key(result.getString("session"));
                if(key!=null)vault.put("account:"+canonical,key);
                vault.put("last_session",SyncPilot.fields("name",canonical,"token",session).toString());
                getSharedPreferences(PREF,MODE_PRIVATE).edit().putBoolean(USED,true).commit();
                if(!signIn||!legacy&&key!=null)try{vault.put(pendingKey,null);vault.put(pendingSalt,null);}catch(Exception ignored){}
                if(startedFromWelcome){
                    return ()->{account=canonical;token=session;passwordConfigured=legacy?null:Boolean.TRUE;
                        setResult(RESULT_OK);success(signIn);};
                }
                AccountDetails prefill=null;
                try {prefill=AccountDetails.read(SyncPilot.accountProfile(session));cache(canonical,prefill);}
                catch (Exception ignored) {prefill=readCached(vault,canonical);}
                final AccountDetails found=prefill;
                final Boolean configured=!legacy?Boolean.TRUE:readPasswordStatus(session);
                final Bitmap photo=found==null?null:AccountAvatar.decode(found.avatar);
                return ()->{account=canonical;token=session;savedProfile=found;passwordConfigured=configured;
                    draftAvatar=found==null?null:found.avatar;avatar=photo;
                    setResult(RESULT_OK);profile(true);
                    setStatus(signIn?"已登录。":"账户已创建。也可以保存备用恢复密钥。");};
            } finally {
                AccountPassword.clear(password);AccountPassword.clear(confirmation);
            }
        });
    }

    private static Boolean readPasswordStatus(String token) {
        try {return SyncPilot.passwordConfigured(token);}
        catch(Exception offline){return null;}
    }
    private void refreshProfile() {
        final String t=token,user=account;
        run("正在读取账户…",()->{
            AccountDetails response=AccountDetails.read(SyncPilot.accountProfile(t));
            cache(user,response);
            Bitmap preview=AccountAvatar.decode(response.avatar);
            Boolean configured=readPasswordStatus(t);
            return ()->{savedProfile=response;draftAvatar=response.avatar;avatar=preview;passwordConfigured=configured;profile(false);};
        });
    }

    private void passwordForm(boolean useRecovery) {
        if(savedProfile==null||!savedProfile.complete()||token==null)return;
        clearCredentialFields();editingPassword=true;
        boolean needsSetup=Boolean.FALSE.equals(passwordConfigured);
        passwordByRecovery=useRecovery||needsSetup;
        hero("PARTNER  ·  伴侣",needsSetup?"设置登录密码":"更改登录密码",
            "更换登录方式不会改变绑定关系或手帐。",R.drawable.ic_people);
        if(passwordByRecovery) {
            oldPasswordEntry=field(form,"备用恢复密钥","本机已保存可留空",SECRET,72);
        } else oldPasswordEntry=field(form,"当前密码","请输入当前密码",SECRET,256);
        secretEntry=field(form,"新密码","至少 6 个字符",SECRET,256);
        verifyEntry=field(form,"确认新密码","请再次输入密码",SECRET,256);
        button(actions,"保存密码",true,this::savePassword);
        if(!needsSetup)button(actions,passwordByRecovery?"使用当前密码验证":"使用恢复密钥验证",false,()->{
            hideKeyboard();passwordForm(!passwordByRecovery);
        });
        button(actions,"返回",false,()->{hideKeyboard();profile(false);});
        page.requestFocus();animateAccount();
    }
    private void savePassword() {
        if(busy||!editingPassword||savedProfile==null||token==null)return;
        final String number=savedProfile.number,t=token,user=account;
        final boolean usingRecovery=passwordByRecovery;
        final char[] newPass=secret(secretEntry),confirmation=secret(verifyEntry),prior=secret(oldPasswordEntry);
        EditText invalidField=secretEntry;
        try {
            AccountPassword.validate(newPass);invalidField=verifyEntry;
            AccountPassword.confirm(newPass,confirmation);invalidField=oldPasswordEntry;
            if(!usingRecovery)AccountPassword.validate(prior);
            else if(prior.length>0)SharedCipher.key(new String(prior));
        } catch(IllegalArgumentException issue) {
            AccountPassword.clear(newPass);AccountPassword.clear(confirmation);AccountPassword.clear(prior);
            invalid(invalidField,issue.getMessage());return;
        }
        oldPasswordEntry.getText().clear();secretEntry.getText().clear();verifyEntry.getText().clear();hideKeyboard();
        run("正在保存密码…",()->{
            try {
                AccountPassword.confirm(newPass,confirmation);
                String salt=AccountPassword.newSalt(), proof=AccountPassword.proof(newPass,salt);
                String oldProof=null,recovery=null;
                if(usingRecovery) {
                    String typed=new String(prior).trim();
                    recovery=typed.isEmpty()?vault.get("account:"+user):SharedCipher.key(typed);
                    if(recovery==null)throw new IllegalArgumentException("本机没有恢复密钥，请粘贴你之前保存的密钥。");
                } else oldProof=AccountPassword.proof(prior,SyncPilot.passwordSalt(number));
                SyncPilot.savePassword(t,number,salt,proof,oldProof,recovery);
                return ()->{passwordConfigured=true;profile(true);setStatus("登录密码已保存。");};
            } finally {
                AccountPassword.clear(newPass);AccountPassword.clear(confirmation);AccountPassword.clear(prior);
            }
        });
    }

    @Override protected void onSaveInstanceState(Bundle state){
        captureInputs();
        if(entering){
            state.putString("enrollName",draftName);state.putString("enrollNumber",draftNumber);
            state.putString("legacy",legacyID);state.putString("enrollStep",step.name());
        }
        super.onSaveInstanceState(state);
    }
    private void handleBack(){
        if(busy)return;
        if(editingPassword){hideKeyboard();profile(false);return;}
        if(entering&&step==Enrollment.Step.PASSWORD){moveTo(Enrollment.Step.IDENTITY,false);return;}
        if(entering&&step==Enrollment.Step.RECOVERY){moveTo(Enrollment.Step.LOGIN,false);return;}
        finish();
    }

    private void saveProfile() {
        if (savedProfile==null||token==null) return;
        String typedName=displayEntry.getText().toString();
        String typedNumber=numberEntry==null?savedProfile.number:numberEntry.getText().toString();
        String photo=draftAvatar,t=token,user=account;
        hideKeyboard();
        run("正在保存资料…",()->{
            AccountDetails expected=AccountDetails.create(typedName,typedNumber,photo);
            AccountDetails confirmed=AccountDetails.read(SyncPilot.updateAccountProfile(t,expected));
            if (!expected.wire().toString().equals(confirmed.wire().toString()))
                throw new SyncPilot.Problem(200,"unexpected_response");
            cache(user,confirmed);Bitmap preview=AccountAvatar.decode(confirmed.avatar);
            return ()->{savedProfile=confirmed;draftAvatar=confirmed.avatar;avatar=preview;
                setResult(RESULT_OK);profile(false);setStatus("账户资料已保存。");};
        });
    }

    private void cache(String user,AccountDetails details) {
        try {vault.put("profile:"+user,details.complete()?details.wire().toString():null);}
        catch (Exception ignored) {} // Online profile is still authoritative.
    }

    private void showRecovery() {
        final String user=account;
        run("正在读取恢复密钥…",()->{
            String key=vault.get("account:"+user);
            if (key==null) throw new IllegalArgumentException("本机没有恢复密钥，请使用已备份的密钥登录。");
            return ()->{
                android.app.AlertDialog dialog=privateDialog().setTitle(t("我的恢复密钥"))
                .setMessage(t("请存到只有你能访问的安全位置。不要发给另一半，也不要把它当作绑定码。")+"\n\n"+key)
                .setNegativeButton(t("关闭"),null)
                .setPositiveButton(t("复制"),(d,w)->{
                    android.content.ClipData data=android.content.ClipData.newPlainText("伴侣恢复密钥",key);
                    android.os.PersistableBundle flags=new android.os.PersistableBundle();
                    flags.putBoolean("android.content.extra.IS_SENSITIVE",true);data.getDescription().setExtras(flags);
                    android.content.ClipboardManager clipboard=getSystemService(android.content.ClipboardManager.class);
                    if (clipboard!=null) clipboard.setPrimaryClip(data);
                }).create();
                if(dialog.getWindow()!=null)dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
                dialog.show();
            };
        });
    }

    private void pickPhoto() {
        try {
            selectingPhoto=true;
            launchPrivateExternal(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*")
                .addCategory(Intent.CATEGORY_OPENABLE),PICK_AVATAR);
        } catch (RuntimeException noPicker) {selectingPhoto=false;setStatus("没有可用的照片选择器。");}
    }

    @Override protected void onActivityResult(int req,int result,Intent data) {
        super.onActivityResult(req,result,data);
        if(req==PICK_AVATAR)selectingPhoto=false;
        if (req!=PICK_AVATAR || result!=RESULT_OK || data==null || data.getData()==null || savedProfile==null) return;
        final Uri chosen=data.getData();
        acceptAccountUpdate(()->run("正在准备头像…",()->{
            String prepared=AccountAvatar.encode(getApplicationContext(),chosen);
            Bitmap bmp=AccountAvatar.decode(prepared);
            if (bmp==null) throw new IllegalArgumentException("无法读取头像。");
            return ()->{draftAvatar=prepared;avatar=bmp;portrait();animateEntry(photoSlot,dp(4));
                setStatus("已预览新头像，点「保存资料」上传。");};
        }));
    }

    private void acceptAccountUpdate(Runnable task){
        if(isDestroyed()||isFinishing())return;
        if(isPrivateReady())task.run();else deferredAccountUpdates.addLast(task);
    }

    private void waiting(boolean value,String label){
        busy=value;
        for(EditText edit:new EditText[]{displayEntry,numberEntry,secretEntry,verifyEntry,oldPasswordEntry})
            if(edit!=null)edit.setEnabled(!value);
        for(int i=0;i<actions.getChildCount();i++)actions.getChildAt(i).setEnabled(!value);
        if(entering&&submitButton!=null){
            String normal=step==Enrollment.Step.IDENTITY?"继续":login?"登录":"创建账号";
            submitButton.setText(t(value?label:normal));submitButton.setAlpha(value?.72f:1f);
            submitButton.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            setStatus("");
        }else setStatus(value?label:"");
    }
    private void run(String progress,Job job) {
        if (busy||!isPrivateReady()) return;
        waiting(true,progress);
        WORK.execute(()->{
            try {
                Runnable next=job.run();
                runOnUiThread(()->acceptAccountUpdate(()->{waiting(false,"");next.run();}));
            } catch (Exception failure) {
                boolean expired=failure instanceof SyncPilot.Problem &&
                    "login_required".equals(((SyncPilot.Problem)failure).code);
                if (expired) try {vault.put("last_session",null);}catch(Exception ignored) {}
                runOnUiThread(()->acceptAccountUpdate(()->{
                    waiting(false,"");
                    if(entering&&step==Enrollment.Step.PASSWORD&&failure instanceof SyncPilot.Problem){
                        String code=((SyncPilot.Problem)failure).code;
                        if("account_number_taken".equals(code)||"invalid_account_number".equals(code)||"invalid_display_name".equals(code)){
                            moveTo(Enrollment.Step.IDENTITY,false);
                            invalid("invalid_display_name".equals(code)?displayEntry:numberEntry,SyncPilot.explain(getIntent().getStringExtra("language"),failure));
                            return;
                        }
                    }
                    if(expired){token=null;account=null;savedProfile=null;avatar=null;draftAvatar=null;passwordConfigured=null;step=Enrollment.Step.LOGIN;welcome(false);}
                    setStatus(SyncPilot.explain(getIntent().getStringExtra("language"),failure));
                }));
            }
        });
    }

    private void animateAccount() {
        if (!ValueAnimator.areAnimatorsEnabled()) return;
        PathInterpolator easing=new PathInterpolator(.20f,.72f,.28f,1f);
        if(heroMark instanceof PartnerMark){
            ((PartnerMark)heroMark).arrive();
            heroTile.setAlpha(.70f);heroTile.setTranslationY(dp(5));
            heroTile.animate().alpha(1).translationY(0).setDuration(245).setInterpolator(easing).start();
            form.setAlpha(.58f);form.setTranslationX(direction*dp(10));form.setTranslationY(dp(3));
            form.animate().alpha(1).translationX(0).translationY(0).setStartDelay(16).setDuration(255).setInterpolator(easing).start();
            actions.setAlpha(.70f);actions.setTranslationY(dp(5));
            actions.animate().alpha(1).translationY(0).setStartDelay(32).setDuration(235).setInterpolator(easing).start();
            return;
        }
        heroTile.setAlpha(.82f);heroTile.setTranslationY(dp(6));
        heroTile.animate().alpha(1f).translationY(0).setDuration(285).setInterpolator(easing).start();
        heroMark.setScaleX(.88f);heroMark.setScaleY(.88f);
        heroMark.animate().scaleX(1f).scaleY(1f).setDuration(420).setInterpolator(easing).start();
        form.setAlpha(.72f);form.setTranslationY(dp(12));
        form.animate().alpha(1f).translationY(0).setStartDelay(35).setDuration(300).setInterpolator(easing).start();
        actions.setAlpha(.76f);actions.setTranslationY(dp(8));
        actions.animate().alpha(1f).translationY(0).setStartDelay(65).setDuration(290).setInterpolator(easing).start();
    }

    @Override public void finish() {
        clearCredentialFields();
        super.finish();
        if (token!=null && ValueAnimator.areAnimatorsEnabled())
            overridePendingTransition(R.anim.account_enter,R.anim.account_exit);
    }

    private void animateEntry(View view,float offset) {
        if (!ValueAnimator.areAnimatorsEnabled()) return;
        view.animate().cancel();view.setAlpha(.72f);view.setTranslationY(offset);
        view.animate().alpha(1f).translationY(0f).setDuration(245).setInterpolator(new PathInterpolator(.22f,.68f,.25f,1f)).start();
    }
    private void hideKeyboard() {
        InputMethodManager imm=getSystemService(InputMethodManager.class);
        if (imm!=null) imm.hideSoftInputFromWindow(screen.getWindowToken(),0);
    }
    private void setStatus(String value) {
        status.setText(t(value));status.setVisibility(value.isEmpty()?View.GONE:View.VISIBLE);
        if (!value.isEmpty() && screen.getHeight()>0) screen.post(()->{
            if (status!=null && status.isShown()) status.requestRectangleOnScreen(
                new android.graphics.Rect(0,0,status.getWidth(),status.getHeight()),true);
        });
    }
    private int dp(float n) { return Math.round(n*getResources().getDisplayMetrics().density); }
    private LinearLayout column() { LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);return box; }
    private GradientDrawable round(int color,int r) {GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(r));return d;}
    private TextView label(String text,int size,int color,boolean medium) {
        TextView v=new TextView(this);v.setText(t(text));v.setTextColor(color);v.setTextSize(size);
        if (medium) v.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        return v;
    }
    private void margin(LinearLayout in,View view,int top,int bottom) {
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.topMargin=dp(top);p.bottomMargin=dp(bottom);in.addView(view,p);
    }
    private EditText field(LinearLayout in,String title,String cue,int type,int max) {
        TextView label=label(title,13,ink,true);
        EditText e=new EditText(this);e.setId(View.generateViewId());label.setLabelFor(e.getId());
        margin(in,label,7,4);e.setSingleLine(true);e.setInputType(type);
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);e.setSaveEnabled(false);
        e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(max)});
        e.setTextSize(16);e.setTextColor(ink);e.setHintTextColor(muted);e.setHint(t(cue));
        e.setMinHeight(dp(50));e.setPadding(dp(13),dp(10),dp(13),dp(10));e.setBackground(round(bg,14));
        e.setOnFocusChangeListener((v,focused)->{
            GradientDrawable shape=round(focused?soft:bg,14);
            if(focused)shape.setStroke(dp(1.4f),accent);
            v.setBackground(shape);
        });
        margin(in,e,0,7);return e;
    }
    private void button(LinearLayout in,String words,boolean primary,Runnable next) {
        Button b=new Button(this);b.setMinHeight(dp(48));b.setMinimumHeight(dp(48));b.setAllCaps(false);
        b.setText(t(words));b.setTextSize(primary?17:15);b.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));b.setTextColor(primary?Color.WHITE:accent);
        b.setStateListAnimator(null);b.setPadding(dp(13),dp(8),dp(13),dp(8));
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x25532B4B),round(primary?buttonColor:Color.TRANSPARENT,24),round(Color.WHITE,24)));
        if(primary){
            b.setMinimumHeight(dp(54));b.setMinHeight(dp(54));
            b.setOnTouchListener((v,event)->{
                int state=event.getActionMasked();
                if(ValueAnimator.areAnimatorsEnabled()&&(state==0||state==1||state==3)){
                    float scale=state==0?.975f:1;
                    v.animate().scaleX(scale).scaleY(scale).setDuration(state==0?80:155).start();
                }
                return false;
            });
        }
        b.setOnClickListener(v->{if(!busy)next.run();});margin(in,b,2,2);
    }
}
