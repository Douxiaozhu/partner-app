package app.betweenus.diary;

import android.content.Context;
import android.graphics.Matrix;
import android.graphics.drawable.Drawable;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.ViewConfiguration;
import android.widget.ImageView;
import java.util.function.IntConsumer;

/** One zoomable photo page. At fit zoom one finger swipes; when zoomed it pans. */
final class ZoomPhotoView extends ImageView {
    private static final float MAX_ZOOM=4f;
    private final Matrix matrix=new Matrix();
    private final ScaleGestureDetector scaler;
    private final GestureDetector taps;
    private final IntConsumer pageDelta;
    private final float swipeSlop;
    private float zoom=1f,x,y,lastX,lastY,firstX,firstY;
    private boolean multi,doubleTapped;
    ZoomPhotoView(Context context,IntConsumer pageDelta){
        super(context);this.pageDelta=pageDelta;
        setScaleType(ScaleType.MATRIX);
        setFocusable(true);
        swipeSlop=Math.max(ViewConfiguration.get(context).getScaledTouchSlop()*3,
            42f*getResources().getDisplayMetrics().density);
        scaler=new ScaleGestureDetector(context,new ScaleGestureDetector.SimpleOnScaleGestureListener(){
            @Override public boolean onScale(ScaleGestureDetector detector){
                changeZoom(zoom*detector.getScaleFactor(),detector.getFocusX(),detector.getFocusY());return true;
            }
        });
        scaler.setQuickScaleEnabled(false);
        taps=new GestureDetector(context,new GestureDetector.SimpleOnGestureListener(){
            @Override public boolean onDown(MotionEvent event){return true;}
            @Override public boolean onDoubleTap(MotionEvent event){
                doubleTapped=true;
                changeZoom(zoom>1.02f?1f:2f,event.getX(),event.getY());return true;
            }
            @Override public boolean onSingleTapConfirmed(MotionEvent e){return performClick();}
        });
        setClickable(true);
    }
    private void changeZoom(float desired,float focusX,float focusY){
        float next=Math.max(1f,Math.min(MAX_ZOOM,desired)), ratio=next/zoom;
        x=focusX-(focusX-x)*ratio;y=focusY-(focusY-y)*ratio;zoom=next;
        updateImage();
    }
    @Override protected void onSizeChanged(int w,int h,int ow,int oh){
        super.onSizeChanged(w,h,ow,oh);updateImage();
    }
    @Override public void setImageBitmap(android.graphics.Bitmap bitmap){
        super.setImageBitmap(bitmap);
        if(matrix!=null)updateImage();
    }
    private void updateImage(){
        Drawable drawable=getDrawable();
        if(drawable==null||drawable.getIntrinsicWidth()<=0||drawable.getIntrinsicHeight()<=0||getWidth()==0||getHeight()==0)return;
        float w=drawable.getIntrinsicWidth(),h=drawable.getIntrinsicHeight();
        float coefficient=Math.min(getWidth()/w,getHeight()/h)*zoom;
        float drawnWidth=w*coefficient,drawnHeight=h*coefficient;
        x=drawnWidth<=getWidth()?(getWidth()-drawnWidth)*.5f:Math.min(0,Math.max(getWidth()-drawnWidth,x));
        y=drawnHeight<=getHeight()?(getHeight()-drawnHeight)*.5f:Math.min(0,Math.max(getHeight()-drawnHeight,y));
        matrix.reset();matrix.postScale(coefficient,coefficient);matrix.postTranslate(x,y);setImageMatrix(matrix);
    }
    @Override public boolean performClick(){super.performClick();return true;}
    @Override public boolean onTouchEvent(MotionEvent e){
        int action=e.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN){
            firstX=lastX=e.getX();firstY=lastY=e.getY();multi=false;doubleTapped=false;
        }else if(action==MotionEvent.ACTION_POINTER_DOWN){multi=true;}
        scaler.onTouchEvent(e);taps.onTouchEvent(e);
        if(action==MotionEvent.ACTION_MOVE&&!multi&&zoom>1.02f){
            x+=e.getX()-lastX;y+=e.getY()-lastY;updateImage();
        }
        lastX=e.getX();lastY=e.getY();
        if(action==MotionEvent.ACTION_UP&&!multi&&!doubleTapped&&zoom<=1.02f){
            float dx=e.getX()-firstX,dy=e.getY()-firstY;
            if(Math.abs(dx)>swipeSlop&&Math.abs(dx)>Math.abs(dy)*1.3f)pageDelta.accept(dx<0?1:-1);
        }
        return true;
    }
}
