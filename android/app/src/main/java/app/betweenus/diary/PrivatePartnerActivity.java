package app.betweenus.diary;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.CancellationSignal;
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
    static final String GATE="betweenus_private_entry";
    private static final int VERIFY_DEVICE=1815, EXTERNAL=1816, NESTED=1817;
    private static final AppLockTrips TRIPS=AppLockTrips.PROCESS;
    private boolean opened,front,authenticating,privateReady,returnFromExternal;
    private Runnable unregisterBack;
    private final java.util.List<AlertDialog> privateWindows=new java.util.ArrayList<>();
    private final java.util.List<AlertDialog> hiddenWindows=new java.util.ArrayList<>();
    private long away=-1,externalAt=-1,openedGeneration=-1,authGeneration=-1;
    private int externalRequest=-1;
    private AppLockTrips.Pass parentTrip,childTrip;
    private boolean nestedReturned;
    private CancellationSignal authCancellation;
    private View shield,underlay;
    private int oldAccessibility;

    private boolean lockEnabled(){return getSharedPreferences("privacy",MODE_PRIVATE).getBoolean("lock",false);}
    @Override protected void onCreate(Bundle saved){
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        DeviceAuthentication.watchScreenOff(this);
        if(saved==null&&DeviceAuthentication.interactive(this)){
            parentTrip=TRIPS.enter(getIntent().getStringExtra(GATE),getTaskId(),getClass().getName());
            if(parentTrip!=null){opened=true;openedGeneration=TRIPS.generation();}
        }
        getIntent().removeExtra(GATE);
        if(android.os.Build.VERSION.SDK_INT>=33)unregisterBack=Back.register(this,this::privateBack);
    }
    final void launchPrivateNested(Intent intent){
        if(!isPrivateReady()||intent.getComponent()==null)return;
        childTrip=TRIPS.issue(getTaskId(),intent.getComponent().getClassName(),TRIPS.valid(parentTrip)?parentTrip:null);
        if(childTrip==null)return;
        try{startActivityForResult(intent.putExtra(GATE,childTrip.token),NESTED);}
        catch(RuntimeException e){TRIPS.revoke(childTrip);childTrip=null;throw e;}
    }
    final void launchPrivateExternal(Intent intent){launchPrivateExternal(intent,EXTERNAL);}
    final void launchPrivateExternal(Intent intent,int request){
        if(!isPrivateReady())return;
        externalRequest=request;externalAt=SystemClock.elapsedRealtime();returnFromExternal=false;
        try{startActivityForResult(intent,request);}
        catch(RuntimeException failure){clearExternal();throw failure;}
    }
    private void clearExternal(){externalRequest=-1;externalAt=-1;returnFromExternal=false;}
    @Override protected void onStart(){
        super.onStart();front=true;
        if(lockEnabled())cover();
    }
    @Override protected void onPostResume(){
        super.onPostResume();
        boolean canReturn=DeviceAuthentication.interactive(this)&&openedGeneration==TRIPS.generation();
        boolean approved=canReturn&&(nestedReturned||returnFromExternal&&
            AppLockRules.externalInWindow(SystemClock.elapsedRealtime()-externalAt));
        nestedReturned=false;
        if(externalRequest!=-1)clearExternal();
        if(authenticating)return;
        SharedPreferences privacy=getSharedPreferences("privacy",MODE_PRIVATE);
        boolean verify=lockEnabled()&&(!opened||!canReturn||away>=0&&
            AppLockRules.shouldLock(true,privacy.getInt("graceSeconds",0),SystemClock.elapsedRealtime()-away,approved));
        if(!verify){ready();return;}
        TRIPS.revoke(parentTrip);
        cover();
        if(!DeviceAuthentication.interactive(this))return;
        getWindow().getDecorView().post(()->{
            if(!front||isFinishing()||isDestroyed()||authenticating||privateReady)return;
            try{
                authenticating=true;authGeneration=TRIPS.generation();
                authCancellation=DeviceAuthentication.begin(this,getIntent().getStringExtra("language"),VERIFY_DEVICE,
                    this::authenticated,()->{authenticating=false;if(front&&!isDestroyed())finish();});
            }catch(RuntimeException denied){
                authenticating=false;
                Toast.makeText(this,LocalCopy.text(getIntent().getStringExtra("language"),"无法打开系统身份验证。"),Toast.LENGTH_SHORT).show();
                finish();
            }
        });
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==VERIFY_DEVICE){
            authenticating=false;
            if(result==RESULT_OK)authenticated();else finish();
        }else if(request==externalRequest&&request>=0){
            returnFromExternal=true;
        }else if(request==NESTED){
            nestedReturned=TRIPS.consumeReturn(childTrip);
            TRIPS.revoke(childTrip);childTrip=null;
            if(result==RESULT_OK)onPrivateNestedChanged();
        }
    }
    protected void onPrivateNestedChanged(){}
    private void authenticated(){
        authenticating=false;authCancellation=null;
        if(!DeviceAuthentication.interactive(this)||authGeneration!=TRIPS.generation()||isDestroyed())return;
        opened=true;openedGeneration=TRIPS.generation();away=-1;
        if(front)ready();
    }
    @Override public void finish(){
        if(front&&privateReady&&DeviceAuthentication.interactive(this))TRIPS.depart(parentTrip);
        super.finish();
    }
    private void ready(){
        if(!front||isFinishing()||isDestroyed())return;
        opened=true;openedGeneration=TRIPS.generation();away=-1;
        if(shield!=null){
            ((ViewGroup)shield.getParent()).removeView(shield);
            shield=null;
            if(underlay!=null)underlay.setImportantForAccessibility(oldAccessibility);
        }
        privateReady=true;
        for(AlertDialog d:new java.util.ArrayList<>(hiddenWindows))
            if(d.getWindow()!=null&&d.getWindow().getDecorView().isAttachedToWindow())d.show();
        hiddenWindows.clear();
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
        front=false;privateReady=false;
        boolean awayForApprovedWindow=externalRequest>=0||TRIPS.valid(childTrip);
        if(!authenticating)away=SystemClock.elapsedRealtime();
        if(!awayForApprovedWindow&&!isFinishing())TRIPS.revoke(parentTrip);
        if(lockEnabled()){
            for(AlertDialog d:new java.util.ArrayList<>(privateWindows))
                if(d.isShowing()&&!hiddenWindows.contains(d)){hiddenWindows.add(d);d.hide();}
            cover();
        }
        super.onStop();
    }
    protected abstract void onPrivateReady();
    protected final boolean isPrivateReady(){return privateReady&&front&&!isFinishing()&&!isDestroyed()&&(!lockEnabled()||openedGeneration==TRIPS.generation());}
    protected void privateBack(){finish();}
    @Override public void onBackPressed(){privateBack();}
    @Override protected void onDestroy(){
        if(unregisterBack!=null)unregisterBack.run();
        if(authCancellation!=null)authCancellation.cancel();
        TRIPS.revoke(childTrip);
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
        privateWindows.removeIf(d->!d.isShowing()&&!hiddenWindows.contains(d));
        if(dialog.getWindow()!=null)dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        privateWindows.add(dialog);
    }
    private void dismissPrivateDialogs(){
        for(AlertDialog dialog:new java.util.ArrayList<>(privateWindows))dialog.dismiss();
        privateWindows.clear();hiddenWindows.clear();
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
