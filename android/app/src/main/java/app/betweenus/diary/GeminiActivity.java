package app.betweenus.diary;

import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;
import android.text.InputType;
import android.text.TextUtils;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Direct QA chat. The package marker is loaded by AccountActivity, never an account or API token. */
public final class GeminiActivity extends PrivatePartnerActivity {
    private static final int PICK=9031;
    private final ExecutorService network=Executors.newFixedThreadPool(2);
    private final ExecutorService closer=Executors.newSingleThreadExecutor();
    private PartnerAI.DirectCall outgoing;
    private Runnable deadline;
    private final ExecutorService files=Executors.newSingleThreadExecutor();
    private final ArrayList<JSONArray> threads=new ArrayList<>();
    private JSONArray turns=new JSONArray();
    private String language,scope;
    private SharedSecureStore vault;
    private AccountActivity.Header profile;
    private AIChat.Pilot build;
    private FrameLayout root;
    private LinearLayout chat,list,preview;
    private ScrollView conversation;
    private TextView note,retry,diagnose,toneButton;
    private EditText input;
    private View add,submit,newChat;
    private LinearLayout historyPage,historyBar,historyRows;
    private ScrollView historyScroll;
    private EditText searchBox;
    private boolean tracking,dragging,historyOpen;
    private int scrollTurn=-1;
    private int paper,fill,ink,soft,accent,border,tone,generation,photoGeneration;
    private float downX,downY;
    private boolean storageReady,reading,busy;
    private byte[] jpeg;
    private Uri pending;
    private Future<?> request;
    private final String[] tones={"温柔真诚","轻松俏皮","具体实用"};

    private String t(String key){return LocalCopy.text(language,key);}
    private int dp(float n){return (int)(n*getResources().getDisplayMetrics().density+0.5f);}
    private LinearLayout box(boolean vertical){
        LinearLayout v=new LinearLayout(this);
        v.setOrientation(vertical?LinearLayout.VERTICAL:LinearLayout.HORIZONTAL);
        if(!vertical)v.setGravity(Gravity.CENTER_VERTICAL);
        return v;
    }
    private void pad(View v,int x,int y){v.setPadding(dp(x),dp(y),dp(x),dp(y));}
    private LinearLayout.LayoutParams flex(){return new LinearLayout.LayoutParams(0,-2,1);}
    private TextView label(String s,int size,int color){
        TextView v=new TextView(this);v.setText(s);v.setTextSize(size);v.setTextColor(color);
        v.setLineSpacing(dp(2),1);return v;
    }
    private GradientDrawable round(int color,int radius){
        GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;
    }
    private void hideKeyboard(){
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(root.getWindowToken(),0);
        input.clearFocus();
    }
    private View icon(String key,Runnable action){
        View v=new View(this){
            final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas c){
                c.save();c.translate(getWidth()/2f,getHeight()/2f);
                c.scale(getResources().getDisplayMetrics().density,getResources().getDisplayMetrics().density);
                p.setStrokeWidth(2);p.setStyle(Paint.Style.STROKE);p.setStrokeCap(Paint.Cap.ROUND);
                p.setColor(key.equals("发送")||key.equals("停止")?paper:ink);
                switch(key){
                    case "返回":c.drawLines(new float[]{3,-7,-4,0,-4,0,3,7},p);break;
                    case "聊天历史":for(int y=-6;y<=6;y+=6)c.drawLine(-9,y,y==6?3:9,y,p);break;
                    case "返回对话":c.drawLines(new float[]{-9,0,9,0,2,-7,9,0,9,0,2,7},p);break;
                    case "搜索对话":c.drawCircle(-2,-2,6.7f,p);c.drawLine(3,3,9,9,p);break;
                    case "选项":
                        p.setStyle(Paint.Style.FILL);
                        for(int i=-6;i<=6;i+=6)c.drawCircle(i,0,1.6f,p);
                        break;
                    case "新对话":
                        c.drawArc(-9,-8,8,9,-10,285,false,p);
                        c.drawLine(0,0,9,-9,p);c.drawLine(-2,2,0,1,p);break;
                    case "添加图片":c.drawLines(new float[]{-9,0,9,0,0,-9,0,9},p);break;
                    case "发送":c.drawLines(new float[]{0,8,0,-8,-7,-1,0,-8,0,-8,7,-1},p);break;
                    case "停止":p.setStyle(Paint.Style.FILL);c.drawRoundRect(-7,-7,7,7,2,2,p);break;
                    case "删除":c.drawLines(new float[]{-8,-6,8,-6,-3,-9,3,-9},p);c.drawRoundRect(-6,-6,6,9,2,2,p);break;
                    default:c.drawLines(new float[]{-6,-6,6,6,-6,6,6,-6},p);
                }
                c.restore();
            }
        };
        v.setContentDescription(t(key));v.setOnClickListener(x->action.run());
        v.setFocusable(true);
        PartnerChrome.fill(v,Color.TRANSPARENT,accent,24,false);
        return v;
    }
    private String owner() throws Exception {
        String session=vault.get("last_session");
        return session==null?"device-only":SharedCipher.username(new JSONObject(session).getString("name"));
    }
    @Override protected void onPrivateReady(){
        try {
            if(root==null){
                vault=new SharedSecureStore(this);
                scope=owner();
                profile=AccountActivity.cachedHeader(vault);
                build=AccountActivity.chatBuild(this);
                if(build==null){finish();return;}
                String lang=getIntent().getStringExtra("language");
                language=LocalCopy.supported(lang)?lang:"zh-Hans";
                layout();load();render();
            }else if(!scope.equals(owner())){finish();return;}
            if(pending!=null){Uri uri=pending;pending=null;read(uri);}
        }catch(Exception unavailable){finish();}
    }
    private void layout(){
        boolean dark=(getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES;
        paper=dark?0xff141416:Color.WHITE;fill=dark?0xff282a2e:0xfff0f4fa;
        ink=dark?0xfff2f4f6:0xff1e1f22;soft=dark?0xffbdc1c6:0xff54585f;
        accent=dark?0xffabc8ff:0xff144eab;border=dark?0xff51545c:0xffd2d6de;
        WindowChrome.appearance(getWindow(),dark);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        root=new FrameLayout(this);root.setBackgroundColor(paper);
        root.setOnApplyWindowInsetsListener((v,insets)->{
            if(Build.VERSION.SDK_INT>=30){
                Insets p=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());
                v.setPadding(p.left,p.top,p.right,p.bottom);return WindowInsets.CONSUMED;
            }
            v.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),
                insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());
            return insets.consumeSystemWindowInsets();
        });
        chat=box(true);root.addView(chat,-1,-1);
        root.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            if(historyOpen && !dragging && r-l!=or-ol)chat.setTranslationX(pageWidth());
        });
        LinearLayout bar=box(false);pad(bar,4,4);
        bar.addView(icon("返回",this::finish),dp(48),dp(48));
        bar.addView(icon("聊天历史",()->openHistory(false)),dp(48),dp(48));
        TextView title=label("DeepSeek",19,ink);title.setGravity(Gravity.CENTER);title.setMinHeight(dp(48));
        title.setContentDescription("DeepSeek · "+t("回复语气"));
        android.graphics.drawable.Drawable caret=getDrawable(R.drawable.ic_chevron).mutate();
        caret.setTint(soft);caret.setBounds(0,0,dp(12),dp(12));
        android.graphics.drawable.RotateDrawable down=new android.graphics.drawable.RotateDrawable();
        down.setDrawable(caret);down.setFromDegrees(90);down.setToDegrees(90);down.setBounds(0,0,dp(12),dp(12));
        title.setCompoundDrawablesRelative(null,null,down,null);title.setCompoundDrawablePadding(dp(4));
        PartnerChrome.fill(title,Color.TRANSPARENT,accent,24,false);
        title.setOnClickListener(v->{
            if(!busy)privateDialog().setTitle("DeepSeek Flash · "+t("回复语气"))
                .setNeutralButton(t("检查 AI 连接"),(d,i)->checkConnection())
                .setNegativeButton(t("本机回复"),(d,i)->localReply())
                .setSingleChoiceItems(new String[]{t(tones[0]),t(tones[1]),t(tones[2])},tone,
                    (d,i)->{tone=i;toneButton.setText(t(tones[i]));d.dismiss();}).show();
        });
        title.setSingleLine(true);title.setAutoSizeTextTypeUniformWithConfiguration(13,19,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        bar.addView(title,flex());
        bar.addView(icon("搜索对话",()->openHistory(true)),dp(48),dp(48));
        newChat=icon("新对话",()->select(new JSONArray()));
        bar.addView(newChat,dp(48),dp(48));
        View avatar;
        if(profile.avatar!=null){
            ImageView img=new ImageView(this);img.setImageBitmap(profile.avatar);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);avatar=img;
        }else{
            TextView dot=label(profile.name==null?"✦":profile.name.substring(0,profile.name.offsetByCodePoints(0,1)),18,accent);
            dot.setGravity(Gravity.CENTER);avatar=dot;
        }
        avatar.setBackground(round(fill,22));avatar.setClipToOutline(true);
        avatar.setContentDescription(t("账户"));
        avatar.setOnClickListener(v->privateDialog().setTitle(profile.name==null?t("本机访客"):profile.name)
            .setMessage(t("头像和名字只在本机显示。仅发送当前问题、所选图片和本对话最近两个问题。"))
            .setPositiveButton(t("关闭"),null).show());
        FrameLayout profileButton=new FrameLayout(this);
        profileButton.addView(avatar,new FrameLayout.LayoutParams(dp(36),dp(36),Gravity.CENTER));
        profileButton.setContentDescription(t("账户"));avatar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        profileButton.setOnClickListener(v->avatar.performClick());PartnerChrome.press(profileButton);
        bar.addView(profileButton,dp(48),dp(48));chat.addView(bar,-1,-2);
        conversation=new ScrollView(this);list=box(true);conversation.addView(list);
        chat.addView(conversation,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout error=box(true);pad(error,18,0);
        note=label("",13,soft);retry=label(t("重试"),14,accent);retry.setGravity(Gravity.CENTER);
        retry.setMinHeight(dp(48));retry.setMinWidth(dp(48));
        PartnerChrome.fill(retry,fill,accent,24,false);
        retry.setOnClickListener(v->send());retry.setVisibility(View.GONE);
        note.setVisibility(View.GONE);note.setGravity(Gravity.CENTER);error.addView(note,-1,-2);
        LinearLayout controls=box(false);controls.setGravity(Gravity.CENTER);
        diagnose=label(t("检查 AI 连接"),14,accent);diagnose.setVisibility(View.GONE);
        diagnose.setMinHeight(dp(48));diagnose.setGravity(Gravity.CENTER);
        diagnose.setOnClickListener(v->checkConnection());pad(diagnose,10,10);
        if(getResources().getConfiguration().fontScale>=1.3f)controls.setOrientation(LinearLayout.VERTICAL);
        controls.addView(diagnose,-2,-2);pad(retry,10,10);controls.addView(retry,-2,-2);
        error.addView(controls,-1,-2);chat.addView(error,-1,-2);
        TextView hint=label(t("经 Cloudflare 发给 DeepSeek。请勿发送私人内容。"),12,soft);
        hint.setGravity(Gravity.CENTER);pad(hint,14,5);chat.addView(hint,-1,-2);
        LinearLayout composer=box(true);pad(composer,11,9);composer.setBackground(round(fill,30));
        preview=box(false);composer.addView(preview,-1,-2);
        input=new EditText(this);input.setTextSize(17);input.setTextColor(ink);input.setHintTextColor(soft);
        input.setHint(t("问问 DeepSeek"));input.setBackground(null);input.setSaveEnabled(false);
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        input.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){}
            public void afterTextChanged(android.text.Editable s){
                if(diagnose.getVisibility()==View.VISIBLE)message(null,false);
                refreshSend();
            }
        });
        input.setMaxLines(4);input.setMinHeight(dp(44));pad(input,12,6);composer.addView(input,-1,-2);
        LinearLayout actions=box(false);add=icon("添加图片",this::pick);actions.addView(add,dp(48),dp(48));
        toneButton=label(t(tones[tone]),14,accent);
        toneButton.setMinHeight(dp(48));toneButton.setGravity(Gravity.CENTER);
        toneButton.setMinWidth(dp(48));
        toneButton.setMaxWidth(dp(Math.max(48, Math.min(165, getResources().getConfiguration().screenWidthDp-168))));
        PartnerChrome.fill(toneButton,paper,accent,24,false);
        toneButton.setSingleLine(true);toneButton.setEllipsize(TextUtils.TruncateAt.END);
        toneButton.setOnClickListener(v->title.performClick());pad(toneButton,10,4);
        actions.addView(toneButton,new LinearLayout.LayoutParams(-2,-2));
        actions.addView(new View(this),flex());
        submit=icon("发送",this::send);actions.addView(submit,dp(48),dp(48));
        composer.addView(actions,-1,-2);
        LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(-1,-2);
        cp.setMargins(dp(13),dp(1),dp(13),dp(10));chat.addView(composer,cp);
        setContentView(root);root.requestApplyInsets();
    }
    private void message(String s,boolean canRetry){
        note.setText(s);note.setVisibility(s==null?View.GONE:View.VISIBLE);
        retry.setVisibility(canRetry?View.VISIBLE:View.GONE);
        diagnose.setVisibility(View.GONE);
    }
    private void linkError(AIChat.LinkIssue issue){
        message(t(issue.key),issue.retry);
        diagnose.setVisibility(View.VISIBLE);
    }
    private AIChat.LinkIssue classify(Exception failure){
        AIChat.LinkIssue issue=AIChat.LinkIssue.classify(failure);
        if(issue==AIChat.LinkIssue.DNS||issue==AIChat.LinkIssue.UNREACHABLE||issue==AIChat.LinkIssue.TIMEOUT){
            try{
                android.net.ConnectivityManager manager=getSystemService(android.net.ConnectivityManager.class);
                if(manager!=null&&manager.getActiveNetwork()==null)return AIChat.LinkIssue.OFFLINE;
            }catch(SecurityException ignored){}
        }
        return issue;
    }
    private android.app.AlertDialog probeDialog;
    private PartnerAI.DirectCall probe;
    private Runnable probeTimeout;
    private void closeCheck(){
        if(probeTimeout!=null)root.removeCallbacks(probeTimeout);
        probeTimeout=null;
        if(probe!=null)probe.cancel(closer);
        probe=null;
    }
    private void checkConnection(){
        if(!isPrivateReady()||busy||probeDialog!=null)return;
        hideKeyboard();
        LinearLayout body=box(true);pad(body,22,12);
        ProgressBar spinner=new ProgressBar(this);
        LinearLayout.LayoutParams size=new LinearLayout.LayoutParams(dp(36),dp(36));
        size.gravity=Gravity.CENTER_HORIZONTAL;
        body.addView(spinner,size);
        TextView result=label("",17,ink);result.setGravity(Gravity.CENTER);pad(result,0,12);body.addView(result,-1,-2);
        TextView description=label(t("仅检查手机到 Cloudflare 的连接。不发送问题或图片，也不调用 DeepSeek。"),14,soft);
        description.setGravity(Gravity.CENTER);body.addView(description,-1,-2);
        TextView again=label(t("重新检查"),16,accent);again.setGravity(Gravity.CENTER);pad(again,0,14);
        body.addView(again,-1,-2);
        android.app.AlertDialog dialog=privateDialog().setTitle(t("检查 AI 连接")).setView(body)
            .setPositiveButton(t("关闭"),null).show();
        probeDialog=dialog;
        dialog.setOnDismissListener(d->{if(probeDialog==dialog){closeCheck();probeDialog=null;}});
        again.setOnClickListener(v->{
            if(probe!=null||!isPrivateReady())return;
            PartnerAI.DirectCall call=new PartnerAI.DirectCall();
            probe=call;again.setVisibility(View.GONE);spinner.setVisibility(View.VISIBLE);
            result.setText(t("正在检查 AI 服务器连接…"));
            probeTimeout=()->{
                if(probe!=call)return;
                closeCheck();spinner.setVisibility(View.GONE);again.setVisibility(View.VISIBLE);
                result.setText(t(AIChat.LinkIssue.TIMEOUT.key));
            };
            root.postDelayed(probeTimeout,10000);
            network.execute(()->{
                String summary;
                try{
                    int elapsed=call.health(build);
                    summary=t("已连接 AI 服务器，用时 {0} 毫秒。").replace("{0}",Integer.toString(elapsed));
                }catch(Exception failure){summary=t(classify(failure).key);}
                String text=summary;
                runOnUiThread(()->{
                    if(!isPrivateReady()||probe!=call||probeDialog!=dialog)return;
                    root.removeCallbacks(probeTimeout);probeTimeout=null;probe=null;
                    result.setText(text);spinner.setVisibility(View.GONE);again.setVisibility(View.VISIBLE);
                });
            });
        });
        again.performClick();
    }
    private void load(){
        try{
            String data=vault.get("ai-history:"+scope);
            JSONArray history=data==null?new JSONArray():new JSONArray(data);
            if(history.length()>20)throw new IOException();
            for(int i=0;i<history.length();i++){
                JSONArray thread=history.getJSONArray(i);
                if(thread.length()==0||thread.length()>24)throw new IOException();
                for(int k=0;k<thread.length();k++){
                    JSONObject turn=thread.getJSONObject(k);
                    turn.getString("question");turn.getString("reply");turn.getBoolean("includedImage");
                }
                threads.add(thread);
            }
            storageReady=true;
        }catch(Exception failure){threads.clear();message(t("无法读取本机记录。原数据未改动。"),false);}
    }
    private void persist(){
        if(!storageReady){message(t("无法保存本机聊天历史。"),false);return;}
        String raw=new JSONArray(threads).toString();
        files.execute(()->{
            try{
                if(scope.equals(owner()))vault.put("ai-history:"+scope,raw);
            }catch(Exception failed){runOnUiThread(()->{if(isPrivateReady())message(t("无法保存本机聊天历史。"),false);});}
        });
    }
    private void row(String text,boolean mine,boolean image){
        LinearLayout line=box(false);
        line.setPadding(dp(mine?46:18),dp(12),dp(18),dp(12));
        line.setGravity(mine?Gravity.END:Gravity.START);
        if(!mine)line.addView(label("✦",24,accent),dp(34),-2);
        TextView bubble=label((image?"▧ "+t("图片")+"\n":"")+text,17,ink);
        if(mine){pad(bubble,16,12);bubble.setBackground(round(fill,23));}
        bubble.setTextIsSelectable(true);
        if(mine)line.addView(bubble,-2,-2);
        else{
            LinearLayout answer=box(true);answer.addView(bubble,-1,-2);
            TextView copy=label(t("复制回复"),13,soft);copy.setMinHeight(dp(48));copy.setGravity(Gravity.CENTER_VERTICAL);
            copy.setOnClickListener(v->{
                if(isPrivateReady())getSystemService(android.content.ClipboardManager.class)
                    .setPrimaryClip(android.content.ClipData.newPlainText("AI",text));
            });
            answer.addView(copy,-2,-2);line.addView(answer,flex());
        }
        list.addView(line,-1,-2);
    }
    private void refreshSend(){
        if(submit==null)return;
        boolean enabled=busy||(!reading&&!question().isEmpty());
        submit.setEnabled(enabled);submit.setAlpha(enabled?1f:0.38f);
    }
    private void localReply(){
        if(!isPrivateReady()||busy)return;
        EditText local=new EditText(this);
        local.setSaveEnabled(false);local.setMaxLines(4);
        local.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        local.setText(input.getText().toString());local.setHint(t("今天想聊点什么？"));
        privateDialog().setTitle(t("本机回复")).setView(local)
            .setNegativeButton(t("取消"),null).setPositiveButton(t("发送"),(d,i)->{
                if(!isPrivateReady())return;
                String question=local.getText().toString().trim();
                AIChat.Selection choice=AIChat.select(language,question,null);
                String answer=choice==null?AIChat.fallback(language,question):choice.reply(language);
                privateDialog().setTitle(t("本机回复")).setMessage(answer).setPositiveButton(t("关闭"),null).show();
            }).show();
    }
    private void render(){
        list.removeAllViews();input.setVisibility(busy?View.GONE:View.VISIBLE);
        Configuration config=getResources().getConfiguration();
        boolean fits=config.screenWidthDp>=370 && config.fontScale<1.25f;
        newChat.setVisibility(fits&&(busy||turns.length()!=0)?View.VISIBLE:View.GONE);
        add.setEnabled(!busy&&!reading);add.setAlpha(add.isEnabled()?1f:0.35f);
        LinearLayout actions=(LinearLayout)submit.getParent();actions.removeView(submit);
        submit=busy?icon("停止",this::cancel):icon("发送",this::send);
        PartnerChrome.fill(submit,accent,paper,25,false);actions.addView(submit,dp(48),dp(48));
        refreshSend();toneButton.setEnabled(!busy);
        preview.removeAllViews();
        if(reading)preview.addView(new ProgressBar(this),dp(40),dp(40));
        else if(jpeg!=null&&!busy){
            ImageView img=new ImageView(this);img.setImageBitmap(BitmapFactory.decodeByteArray(jpeg,0,jpeg.length));
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);img.setBackground(round(soft,15));img.setClipToOutline(true);
            preview.addView(img,dp(86),dp(70));preview.addView(icon("移除图片",()->{jpeg=null;message(null,false);render();}),dp(48),dp(48));
        }
        if(turns.length()==0&&!busy){
            LinearLayout hello=box(true);hello.setGravity(Gravity.CENTER_HORIZONTAL);hello.setPadding(dp(22),dp(62),dp(22),dp(16));
            TextView star=label("✦",36,accent);
            star.getPaint().setShader(new LinearGradient(0,dp(35),dp(35),0,new int[]{0xff4285f4,0xff8b6ee9,0xffed5484},null,Shader.TileMode.CLAMP));
            star.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);hello.addView(star);
            TextView hi=label(profile.name==null?t("你好"):t("你好，{0}").replace("{0}",profile.name),34,accent);
            hi.getPaint().setShader(new LinearGradient(0,0,dp(200),0,new int[]{0xff4388fa,0xff8872ce,0xffdb7599},null,Shader.TileMode.CLAMP));
            hi.setMaxLines(2);hi.setEllipsize(TextUtils.TruncateAt.END);hi.setGravity(Gravity.CENTER);hello.addView(hi);TextView line=label(t("今天想聊点什么？"),27,ink);
            line.setPadding(0,dp(8),0,dp(24));line.setGravity(Gravity.CENTER);hello.addView(line);
            for(String key:AIChat.Question.STARTERS){
                TextView chip=label(t(key),15,ink);pad(chip,17,12);chip.setGravity(Gravity.CENTER);chip.setMinHeight(dp(48));
                PartnerChrome.fill(chip,fill,accent,26,false);
                chip.setOnClickListener(v->{input.setText(t(key));input.setSelection(input.length());input.requestFocus();
                    getSystemService(InputMethodManager.class).showSoftInput(input,0);});
                hello.addView(chip,-2,-2);hello.addView(new View(this),1,dp(12));
            }
            list.addView(hello,-1,-2);
        }else{
            for(int i=0;i<turns.length();i++){
                JSONObject item=turns.optJSONObject(i);
                row(item.optString("question"),true,item.optBoolean("includedImage"));
                row(item.optString("reply"),false,false);
            }
            if(busy){
                row(question(),true,jpeg!=null);
                ProgressBar spinner=new ProgressBar(this);spinner.setContentDescription(t("正在回复"));
                pad(spinner,8,8);list.addView(spinner,dp(48),dp(48));
            }
        }
        final int index=scrollTurn;scrollTurn=-1;
        conversation.post(()->{
            View match=index<0?null:list.getChildAt(index*2);
            conversation.scrollTo(0,match!=null?match.getTop():turns.length()==0&&!busy?0:list.getHeight());
        });
    }

    // The two full-width pages move together. A horizontal drag owns touches only
    // after the first movement is unambiguously horizontal and outside text inputs.
    private void ensureHistory(){
        if(historyPage!=null)return;
        historyPage=box(true);
        historyPage.setBackgroundColor(paper);
        historyPage.setClickable(true);
        historyPage.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        historyBar=box(false);pad(historyBar,12,6);historyPage.addView(historyBar,-1,-2);
        historyScroll=new ScrollView(this);historyRows=box(true);pad(historyRows,16,5);
        historyScroll.addView(historyRows);historyPage.addView(historyScroll,new LinearLayout.LayoutParams(-1,0,1));
        root.addView(historyPage,-1,-1);
        historyPage.setTranslationX(-pageWidth());
        historyHeader(false);
    }
    private void historyHeader(boolean search){
        if(searchBox!=null){searchBox.clearFocus();hideKeyboard();}
        searchBox=null;historyBar.removeAllViews();
        if(!search){
            historyBar.addView(icon("返回对话",this::closeHistory),dp(48),dp(48));
            TextView name=label(t("聊天历史"),22,ink);
            name.setTypeface(Typeface.DEFAULT,Typeface.BOLD);pad(name,6,0);
            historyBar.addView(name,flex());
            historyBar.addView(icon("搜索对话",()->historyHeader(true)),dp(48),dp(48));
        }else{
            LinearLayout field=box(false);field.setBackground(round(fill,26));pad(field,6,0);
            EditText box=new EditText(this);
            searchBox=box;
            box.setBackground(null);box.setTextColor(ink);box.setTextSize(16);pad(box,12,8);
            box.setSingleLine(true);box.setHint(t("搜索问题和回复"));box.setHintTextColor(soft);
            box.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            box.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH|
                    android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
            box.setSaveEnabled(false);
            box.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
            box.setOnEditorActionListener((v,action,e)->{
                if(action!=android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH)return false;
                hideKeyboard();return true;
            });
            field.addView(box,flex());
            View clear=icon("清除搜索",()->box.setText(""));clear.setVisibility(View.GONE);
            field.addView(clear,dp(48),dp(48));field.setMinimumHeight(dp(46));
            box.addTextChangedListener(new android.text.TextWatcher(){
                public void beforeTextChanged(CharSequence s,int start,int count,int after){}
                public void onTextChanged(CharSequence s,int start,int before,int count){}
                public void afterTextChanged(android.text.Editable text){
                    if(searchBox!=box)return;
                    clear.setVisibility(text.length()>0?View.VISIBLE:View.GONE);
                    filterHistory();
                }
            });
            historyBar.addView(field,flex());
            TextView cancel=label(t("取消"),16,accent);pad(cancel,9,12);
            cancel.setOnClickListener(v->historyHeader(false));historyBar.addView(cancel,-2,-2);
            box.post(()->{
                if(searchBox==box&&historyOpen&&isPrivateReady()){
                    box.requestFocus();getSystemService(InputMethodManager.class).showSoftInput(box,0);
                }
            });
        }
        filterHistory();
    }
    private static boolean pinned(JSONArray thread){return thread.optJSONObject(0).optBoolean("pinned");}
    private static String threadTitle(JSONArray thread){
        JSONObject first=thread.optJSONObject(0);
        return first.optString("customTitle",first.optString("question"));
    }
    private void changeThread(JSONArray thread,String key,Object value){
        if(!isPrivateReady()||!threads.contains(thread))return;
        try {thread.getJSONObject(0).put(key,value);}
        catch(org.json.JSONException invalid){return;}
        persist();filterHistory();
    }
    private void historyOptions(JSONArray thread){
        if(!isPrivateReady())return;
        String[] actions={t(pinned(thread)?"取消置顶":"置顶"),t("重命名"),t("删除")};
        privateDialog().setItems(actions,(d,i)->{
            if(!isPrivateReady())return;
            if(i==0){changeThread(thread,"pinned",!pinned(thread));return;}
            if(i==1){
                EditText name=new EditText(this);
                name.setSaveEnabled(false);name.setSingleLine(true);
                name.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
                name.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(48)});
                name.setText(threadTitle(thread));name.setSelectAllOnFocus(true);
                privateDialog().setView(name).setTitle(t("重命名")).setNegativeButton(t("取消"),null)
                    .setPositiveButton(t("完成"),(dialog,button)->{
                        String next=name.getText().toString().trim();
                        if(!next.isEmpty())changeThread(thread,"customTitle",next);
                    }).show();return;
            }
            privateDialog().setTitle(t("删除这段对话？")).setNegativeButton(t("取消"),null)
                .setPositiveButton(t("删除"),(dialog,button)->{
                    if(!isPrivateReady())return;
                    threads.remove(thread);
                    if(turns==thread)resetThread(new JSONArray());
                    persist();filterHistory();
                }).show();
        }).show();
    }
    private void filterHistory(){
        historyRows.removeAllViews();historyScroll.scrollTo(0,0);
        AIChat.History query=new AIChat.History(searchBox==null?"":searchBox.getText().toString());
        if(searchBox==null){
            TextView create=label("＋   "+t("新对话"),17,accent);
            pad(create,18,15);create.setBackground(round(fill,30));
            create.setOnClickListener(v->select(new JSONArray()));historyRows.addView(create,-1,-2);
        }
        int count=0;
        ArrayList<JSONArray> ordered=new ArrayList<>(threads);
        ordered.sort((a,b)->Boolean.compare(pinned(b),pinned(a)));
        for(JSONArray thread:ordered){
            AIChat.History.Hit hit=query.find(thread);
            if(hit==null)continue;
            if(count++==0){
                TextView heading=label(t(query.pattern==null?"最近的对话":"搜索结果"),14,soft);
                pad(heading,12,18);historyRows.addView(heading,-1,-2);
            }
            LinearLayout entry=box(false);
            if(thread==turns)entry.setBackground(round(fill,18));
            LinearLayout details=box(true);pad(details,14,13);details.setMinimumHeight(dp(52));
            TextView title=label((pinned(thread)?"↑  ":"")+threadTitle(thread),16,pinned(thread)?accent:ink);
            details.setOnLongClickListener(v->{historyOptions(thread);return true;});
            title.setSingleLine(true);title.setEllipsize(TextUtils.TruncateAt.END);
            title.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
            details.addView(title,-1,-2);
            String preview=hit.snippet;
            long time=thread.optJSONObject(thread.length()-1).optLong("updatedAt",0);
            if(preview==null&&time>0)preview=android.text.format.DateFormat.getMediumDateFormat(this).format(new java.util.Date(time));
            if(preview!=null){
                TextView excerpt=label(preview,14,soft);excerpt.setMaxLines(2);
                excerpt.setEllipsize(TextUtils.TruncateAt.END);excerpt.setPadding(0,dp(4),0,0);
                details.addView(excerpt,-1,-2);
            }
            details.setOnClickListener(v->{
                if(thread==turns){
                    closeHistory();
                    if(hit.index>=0){
                        View row=list.getChildAt(2*hit.index);
                        if(row!=null)conversation.post(()->conversation.scrollTo(0,row.getTop()));
                    }
                }else{
                    scrollTurn=hit.index;select(thread);
                }
            });
            entry.addView(details,flex());
            entry.addView(icon("选项",()->historyOptions(thread)),dp(46),dp(50));
            historyRows.addView(entry,-1,-2);
        }
        if(count==0){
            boolean filtering=query.pattern!=null;
            TextView symbol=label(filtering?"⌕":"✦",33,accent);symbol.setGravity(Gravity.CENTER);
            symbol.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            symbol.setPadding(0,dp(58),0,dp(12));historyRows.addView(symbol,-1,-2);
            TextView empty=label(t(filtering?"没有找到匹配的对话":"还没有对话"),19,ink);
            empty.setGravity(Gravity.CENTER);pad(empty,12,5);historyRows.addView(empty,-1,-2);
            TextView tips=label(t(filtering?"换个关键词试试":"发出问题并收到回复后，对话会出现在这里。"),14,soft);
            tips.setGravity(Gravity.CENTER);pad(tips,16,4);historyRows.addView(tips,-1,-2);
        }
        if(searchBox==null){
            TextView hint=label(t("本机保留最近 20 段对话，每段最多 24 轮，不保存图片。"),13,soft);
            pad(hint,12,count==0?52:20);historyRows.addView(hint,-1,-2);
        }
    }
    private int pageWidth(){return Math.max(1,root.getWidth()-root.getPaddingLeft()-root.getPaddingRight());}
    private void openHistory(boolean search){
        hideKeyboard();ensureHistory();
        historyOpen=true;if(search || searchBox!=null)historyHeader(search);
        settlePages();
    }
    private void closeHistory(){
        if(historyPage==null)return;
        historyOpen=false;hideKeyboard();if(searchBox!=null)searchBox.clearFocus();
        settlePages();
    }
    private void settlePages(){
        final LinearLayout page=historyPage;
        if(page==null)return;
        page.animate().cancel();chat.animate().cancel();
        chat.setImportantForAccessibility(historyOpen?View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS:View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        page.setImportantForAccessibility(!historyOpen?View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS:View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        int width=pageWidth();
        chat.animate().translationX(historyOpen?width:0).setDuration(220).start();
        page.animate().translationX(historyOpen?0:-width).setDuration(220).withEndAction(()->{
            if(historyOpen||historyPage!=page)return;
            root.removeView(page);historyPage=null;historyRows=null;historyBar=null;historyScroll=null;searchBox=null;
        }).start();
    }
    private boolean outside(View view, MotionEvent event){
        if(view==null||!view.isShown())return true;
        Rect bounds=new Rect();
        return !view.getGlobalVisibleRect(bounds)||!bounds.contains((int)event.getRawX(),(int)event.getRawY());
    }
    @Override public boolean dispatchTouchEvent(MotionEvent event){
        if(!isPrivateReady()||input==null)return super.dispatchTouchEvent(event);
        int action=event.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN){
            downX=event.getX();downY=event.getY();
            tracking=outside(input,event)&&outside(searchBox,event);dragging=false;
        }else if(tracking||dragging){
            float dx=event.getX()-downX,dy=event.getY()-downY;
            if(action==MotionEvent.ACTION_POINTER_DOWN||action==MotionEvent.ACTION_CANCEL){
                tracking=false;
                if(dragging){dragging=false;settlePages();return true;}
            }else if(action==MotionEvent.ACTION_MOVE){
                if(!dragging&&Math.max(Math.abs(dx),Math.abs(dy))>dp(16)){
                    tracking=false;
                    if((historyOpen?-dx:dx)>1.6f*Math.abs(dy)){
                        MotionEvent cancel=MotionEvent.obtain(event);cancel.setAction(MotionEvent.ACTION_CANCEL);
                        super.dispatchTouchEvent(cancel);cancel.recycle();
                        dragging=true;hideKeyboard();ensureHistory();
                        historyPage.animate().cancel();chat.animate().cancel();
                    }
                }
                if(dragging){
                    int width=pageWidth();
                    float offset=Math.max(0,Math.min(width,(historyOpen?width:0)+dx));
                    chat.setTranslationX(offset);historyPage.setTranslationX(offset-width);
                    return true;
                }
            }else if(action==MotionEvent.ACTION_UP){
                tracking=false;
                if(dragging){
                    dragging=false;
                    float scale=getResources().getDisplayMetrics().density;
                    if(AIChat.History.shouldSwitch(historyOpen,dx/scale,dy/scale,pageWidth()/scale)){
                        if(historyOpen)closeHistory();else openHistory(false);
                    }else settlePages();
                    return true;
                }
            }
        }
        return super.dispatchTouchEvent(event);
    }
    @Override protected void privateBack(){
        if(searchBox!=null&&historyOpen)historyHeader(false);
        else if(historyOpen)closeHistory();
        else finish();
    }
    private void select(JSONArray thread){
        closeHistory();hideKeyboard();resetThread(thread);
    }
    private void resetThread(JSONArray thread){
        cancel();photoGeneration++;reading=false;
        input.setText("");jpeg=null;turns=thread;message(null,false);render();
    }
    private String question(){
        String text=input.getText().toString().trim();
        return text.isEmpty()&&jpeg!=null?t("请描述这张图片。"):text;
    }
    private void send(){
        if(!isPrivateReady()||busy||reading||question().isEmpty())return;
        String text=question();boolean included=jpeg!=null;
        ArrayList<String> context=new ArrayList<>();
        for(int i=Math.max(0,turns.length()-2);i<turns.length();i++){
            JSONObject turn=turns.optJSONObject(i);
            if("deepseek".equals(turn.optString("provider")))context.add(turn.optString("question"));
        }
        AIChat.Request payload;
        try{
            payload=included?AIChat.Request.withImage(language,text,context,build,AIChat.TONES[tone],jpeg):
                AIChat.Request.ask(language,text,context,build,AIChat.TONES[tone]);
        }catch(IllegalArgumentException bad){
            message(t("请去掉私人信息、凭据或链接后再发送。"),false);return;
        }
        hideKeyboard();message(null,false);busy=true;render();
        int ticket=++generation;
        PartnerAI.DirectCall call=new PartnerAI.DirectCall();
        outgoing=call;
        deadline=()->{
            if(ticket!=generation||outgoing!=call)return;
            cancel();linkError(AIChat.LinkIssue.TIMEOUT);
        };
        root.postDelayed(deadline,45000);
        request=network.submit(()->{
            try{
                AIChat.Answer result=call.send(payload);
                JSONObject item=new JSONObject().put("question",text).put("reply",result.text).put("provider",result.live?"deepseek":"mock").put("includedImage",included).put("updatedAt",System.currentTimeMillis());
                runOnUiThread(()->{
                    if(!isPrivateReady()||ticket!=generation)return;
                    endRequest();input.setText("");jpeg=null;
                    turns.put(item);
                    if(turns.length()>24){
                        JSONObject previous=turns.optJSONObject(0),first=turns.optJSONObject(1);
                        try {
                            if(previous.has("pinned"))first.put("pinned",previous.optBoolean("pinned"));
                            if(previous.has("customTitle"))first.put("customTitle",previous.optString("customTitle"));
                        }catch(org.json.JSONException invalid){message(t("无法保存本机聊天历史。"),false);}
                        turns.remove(0);
                    }
                    threads.remove(turns);threads.add(0,turns);if(threads.size()>20)threads.remove(20);
                    persist();render();if(historyOpen)filterHistory();
                });
            }catch(Exception failed){
                AIChat.LinkIssue issue=classify(failed);
                runOnUiThread(()->{
                    if(!isPrivateReady()||ticket!=generation)return;
                    endRequest();render();linkError(issue);
                });
            }
        });
    }
    private void endRequest(){
        if(deadline!=null)root.removeCallbacks(deadline);
        deadline=null;outgoing=null;request=null;busy=false;
    }
    private void cancel(){
        generation++;
        if(outgoing!=null)outgoing.cancel(closer);
        if(request!=null)request.cancel(true);
        if(busy){endRequest();render();}
    }
    private void pick(){
        if(!isPrivateReady()||busy||reading)return;
        try{
            Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
            launchPrivateExternal(intent,PICK);
        }catch(Exception unavailable){message(t("图片无法处理，请选择较小的图片。"),false);}
    }
    @Override protected void onActivityResult(int code,int result,Intent data){
        super.onActivityResult(code,result,data);
        if(code==PICK&&result==RESULT_OK&&data!=null&&data.getData()!=null&&
                "content".equals(data.getData().getScheme()))pending=data.getData();
    }
    private void read(Uri uri){
        reading=true;jpeg=null;message(null,false);render();
        int ticket=++photoGeneration;
        files.execute(()->{
            byte[] bytes=null;
            try(InputStream in=getContentResolver().openInputStream(uri)){
                if(in!=null)bytes=image(in);
            }catch(Exception | OutOfMemoryError ignored){}
            byte[] data=bytes;
            runOnUiThread(()->{
                if(ticket!=photoGeneration||!isPrivateReady())return;
                reading=false;jpeg=data;
                if(data==null)message(t("图片无法处理，请选择较小的图片。"),false);
                render();
            });
        });
    }
    private static byte[] image(InputStream in)throws IOException {
        ByteArrayOutputStream buffer=new ByteArrayOutputStream();
        byte[] block=new byte[16384];int n;
        while((n=in.read(block))!=-1){
            if(buffer.size()+n>20_000_000)throw new IOException();
            buffer.write(block,0,n);
        }
        byte[] source=buffer.toByteArray();
        BitmapFactory.Options o=new BitmapFactory.Options();o.inJustDecodeBounds=true;
        BitmapFactory.decodeByteArray(source,0,source.length,o);
        if(o.outHeight<=0||o.outWidth<=0||Math.max(o.outWidth,o.outHeight)>32768)throw new IOException();
        o.inSampleSize=1;o.inJustDecodeBounds=false;
        while(Math.max(o.outWidth,o.outHeight)/o.inSampleSize>1920)o.inSampleSize*=2;
        Bitmap pixels=BitmapFactory.decodeByteArray(source,0,source.length,o);
        if(pixels==null)throw new IOException();
        int w=pixels.getWidth(),h=pixels.getHeight();
        float scale=Math.min(1f,960f/Math.max(w,h));Matrix transform=new Matrix();
        transform.setScale(scale,scale);
        try {
            ExifInterface exif=new ExifInterface(new ByteArrayInputStream(source));
            switch(exif.getAttributeInt(ExifInterface.TAG_ORIENTATION,1)){
                case 2: transform.postScale(-1,1);break;
                case 3: transform.postRotate(180);break;
                case 4: transform.postScale(1,-1);break;
                case 5: transform.postRotate(90);transform.postScale(-1,1);break;
                case 6: transform.postRotate(90);break;
                case 7: transform.postRotate(270);transform.postScale(-1,1);break;
                case 8: transform.postRotate(270);break;
            }
        }catch(IOException unsupported){}
        Bitmap output=Bitmap.createBitmap(pixels,0,0,w,h,transform,true);
        try{
            for(int quality:new int[]{83,71,60}){
                buffer.reset();
                if(output.compress(Bitmap.CompressFormat.JPEG,quality,buffer)&&buffer.size()<=160*1024)return buffer.toByteArray();
            }
            float shrink=Math.min(1f,640f/Math.max(output.getWidth(),output.getHeight()));
            Bitmap small=Bitmap.createScaledBitmap(output,Math.max(1,Math.round(output.getWidth()*shrink)),
                Math.max(1,Math.round(output.getHeight()*shrink)),true);
            try{
                for(int quality:new int[]{74,60,46,30}){
                    buffer.reset();
                    if(small.compress(Bitmap.CompressFormat.JPEG,quality,buffer)&&buffer.size()<=160*1024)return buffer.toByteArray();
                }
                throw new IOException();
            }finally{if(small!=output)small.recycle();}
        }finally{output.recycle();if(pixels!=output)pixels.recycle();}
    }
    @Override protected void onStop(){
        if(root!=null){
            closeCheck();tracking=false;dragging=false;
            if(historyPage!=null)closeHistory();
            if(probeDialog!=null){probeDialog.dismiss();probeDialog=null;}
            cancel();photoGeneration++;if(reading){reading=false;render();}}
        super.onStop();
    }
    @Override protected void onDestroy(){network.shutdownNow();files.shutdown();closer.shutdown();super.onDestroy();}
}
