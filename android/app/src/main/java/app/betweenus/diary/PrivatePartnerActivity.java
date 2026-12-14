package app.betweenus.diary;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.Toast;

/** Shared in-memory resume lock for private secondary screens. Never saves form data or unlocks to disk. */
abstract class PrivatePartnerActivity extends Activity {
    private static final String GATE="betweenus_private_entry";
    private static final String PROCESS_GATE=java.util.UUID.randomUUID().toString();
    private static final int VERIFY_DEVICE=1815;
    private boolean opened,front,authenticating,privateReady;
    private Runnable unregisterBack;
    private final java.util.List<AlertDialog> privateWindows=new java.util.ArrayList<>();
    private long away=-1;
    private View shield,underlay;
    private int oldAccessibility;

    static Intent fromUnlockedMain(Intent input){return input.putExtra(GATE,PROCESS_GATE);}
    @Override protected void onCreate(Bundle saved){
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        // Only a fresh launch routed from the already checked MainActivity is exempt.
        opened=saved==null&&PROCESS_GATE.equals(getIntent().getStringExtra(GATE));
        getIntent().removeExtra(GATE);
        if(android.os.Build.VERSION.SDK_INT>=33)unregisterBack=Back.register(this,this::privateBack);
    }
    @Override protected void onStart(){
        super.onStart();front=true;
        SharedPreferences privacy=getSharedPreferences("privacy",MODE_PRIVATE);
        boolean enabled=privacy.getBoolean("lock",false);
        boolean verify=enabled&&(!opened||away>=0&&AppLockRules.shouldLock(true,privacy.getInt("graceSeconds",0),
            SystemClock.elapsedRealtime()-away,false));
        if(authenticating)return;
        if(!verify){ready();return;}
        dismissPrivateDialogs();
        cover();
        getWindow().getDecorView().post(()->{
            if(!front||isFinishing()||isDestroyed()||authenticating)return;
            KeyguardManager manager=getSystemService(KeyguardManager.class);
            try{
                Intent credential=manager==null?null:manager.createConfirmDeviceCredentialIntent(
                    LocalCopy.text(getIntent().getStringExtra("language"),"验证身份"),"Partner");
                if(credential==null)throw new IllegalStateException("device credential unavailable");
                authenticating=true;startActivityForResult(credential,VERIFY_DEVICE);
            }catch(RuntimeException denied){
                authenticating=false;
                Toast.makeText(this,LocalCopy.text(getIntent().getStringExtra("language"),"无法打开系统身份验证。"),Toast.LENGTH_SHORT).show();
                finish();
            }
        });
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request!=VERIFY_DEVICE)return;
        authenticating=false;
        if(result!=RESULT_OK){finish();return;}
        opened=true;away=-1;
        if(front)ready();
    }
    private void ready(){
        if(!front||isFinishing()||isDestroyed())return;
        opened=true;away=-1;
        if(shield!=null){
            ((ViewGroup)shield.getParent()).removeView(shield);
            shield=null;
            if(underlay!=null)underlay.setImportantForAccessibility(oldAccessibility);
        }
        privateReady=true;
        onPrivateReady();
    }
    private void cover(){
        if(shield!=null)return;
        FrameLayout content=findViewById(android.R.id.content);
        if(content==null)return;
        underlay=content.getChildAt(0);
        if(underlay!=null){
            oldAccessibility=underlay.getImportantForAccessibility();
            underlay.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        }
        shield=new View(this);shield.setBackgroundColor(Color.BLACK);shield.setClickable(true);
        shield.setFocusableInTouchMode(true);shield.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        shield.setContentDescription(LocalCopy.text(getIntent().getStringExtra("language"),"应用锁"));
        content.addView(shield,new FrameLayout.LayoutParams(-1,-1));shield.requestFocus();
    }
    @Override protected void onStop(){
        front=false;privateReady=false;dismissPrivateDialogs();
        if(!authenticating)away=SystemClock.elapsedRealtime();
        if(getSharedPreferences("privacy",MODE_PRIVATE).getBoolean("lock",false))cover();
        super.onStop();
    }
    protected abstract void onPrivateReady();
    protected final boolean isPrivateReady(){return privateReady&&front&&!isFinishing()&&!isDestroyed();}
    protected void privateBack(){finish();}
    @Override public void onBackPressed(){privateBack();}
    @Override protected void onDestroy(){
        if(unregisterBack!=null)unregisterBack.run();
        dismissPrivateDialogs();
        super.onDestroy();
    }
    private static final class Back{
        static Runnable register(Activity host,Runnable action){
            android.window.OnBackInvokedDispatcher dispatcher=host.getOnBackInvokedDispatcher();
            android.window.OnBackInvokedCallback callback=action::run;
            dispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,callback);
            return ()->dispatcher.unregisterOnBackInvokedCallback(callback);
        }
    }
    protected final void trackPrivateDialog(AlertDialog dialog){
        privateWindows.removeIf(d->!d.isShowing());
        if(dialog.getWindow()!=null)dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        privateWindows.add(dialog);
    }
    private void dismissPrivateDialogs(){
        for(AlertDialog dialog:new java.util.ArrayList<>(privateWindows))dialog.dismiss();
        privateWindows.clear();
    }
    /** Dialogs are their own Windows: the Activity flag alone does not protect their contents. */
    protected final AlertDialog.Builder privateDialog(){
        return new AlertDialog.Builder(this){
            @Override public AlertDialog create(){
                AlertDialog d=super.create();
                trackPrivateDialog(d);
                return d;
            }
            @Override public AlertDialog show(){AlertDialog d=create();if(isPrivateReady())d.show();return d;}
        };
    }
}
