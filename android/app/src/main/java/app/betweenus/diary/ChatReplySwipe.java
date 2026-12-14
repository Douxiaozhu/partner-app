package app.betweenus.diary;

import android.content.Context;
import android.os.Build;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.widget.FrameLayout;

/** Child taps/long-press and parent vertical scrolling remain normal until a clear rightward drag. */
final class ChatReplySwipe extends FrameLayout {
    private final Runnable reply;
    private float x,y;
    private boolean eligible,dragging;
    ChatReplySwipe(Context c,Runnable reply){super(c);this.reply=reply;}
    private float dp(float px){return px*getResources().getDisplayMetrics().density;}
    @Override public boolean onInterceptTouchEvent(MotionEvent event){
        int action=event.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN){
            x=event.getRawX();y=event.getRawY();dragging=false;
            int left=(int)dp(24),right=left;
            if(Build.VERSION.SDK_INT>=29){
                WindowInsets insets=getRootWindowInsets();
                if(insets!=null){
                    android.graphics.Insets gesture=insets.getSystemGestureInsets();
                    left=Math.max(left,gesture.left);right=Math.max(right,gesture.right);
                }
            }
            int windowWidth=getResources().getDisplayMetrics().widthPixels;
            eligible=x>=left&&x<=windowWidth-right;
        }else if(eligible&&action==MotionEvent.ACTION_MOVE){
            float dx=event.getRawX()-x,dy=event.getRawY()-y;
            if(ChatReplyTarget.swipe(dx,dy,dp(32))){
                dragging=true;
                getParent().requestDisallowInterceptTouchEvent(true);
                drag(dx);return true;
            }
            if(Math.abs(dy)>dp(13)&&Math.abs(dy)>=Math.abs(dx)||dx< -dp(12))eligible=false;
        }else if(action==MotionEvent.ACTION_POINTER_DOWN||action==MotionEvent.ACTION_CANCEL)eligible=false;
        return false;
    }
    @Override public boolean onTouchEvent(MotionEvent event){
        if(!dragging)return super.onTouchEvent(event);
        final int action=event.getActionMasked();
        final float dx=event.getRawX()-x,dy=event.getRawY()-y;
        if(action==MotionEvent.ACTION_MOVE)drag(dx);
        if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL||action==MotionEvent.ACTION_POINTER_DOWN){
            boolean accepted=action==MotionEvent.ACTION_UP&&ChatReplyTarget.swipe(dx,dy,dp(52));
            dragging=false;eligible=false;
            View content=getChildAt(0);
            if(content!=null)content.animate().translationX(0).setDuration(120).start();
            if(accepted){performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);reply.run();}
        }
        return true;
    }
    private void drag(float dx){
        View content=getChildAt(0);
        if(content!=null){content.animate().cancel();content.setTranslationX(Math.max(0,Math.min(dp(32),dx*.4f)));}
    }
}
