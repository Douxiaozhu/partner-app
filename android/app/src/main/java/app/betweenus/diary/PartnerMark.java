package app.betweenus.diary;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.view.View;
import android.view.animation.PathInterpolator;

/** Vector artwork shared by enrollment and the relationship summary. One short animation, no idle loop. */
final class PartnerMark extends View {
    private final Path heart=new Path(), shine=new Path(), glint=new Path(), tick=new Path(), shown=new Path();
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final PathMeasure measure;
    private final LinearGradient near, far;
    private final RadialGradient halo;
    private final boolean complete;
    private final int accent;
    private float progress=1f;
    private ValueAnimator arrival;

    PartnerMark(Context context,int tint,boolean dark,boolean success) {
        super(context);
        complete=success;
        accent=tint;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        heart.moveTo(0,38);
        heart.cubicTo(-5,38,-43,12,-43,-10);
        heart.cubicTo(-43,-34,-16,-43,0,-25);
        heart.cubicTo(16,-43,43,-34,43,-10);
        heart.cubicTo(43,12,5,38,0,38);
        heart.close();
        shine.moveTo(-35,-12);shine.cubicTo(-34,-23,-25,-29,-16,-27);
        glint.moveTo(0,-10);glint.quadTo(1,-1,9,0);glint.quadTo(1,1,0,10);
        glint.quadTo(-1,1,-9,0);glint.quadTo(-1,-1,0,-10);
        tick.moveTo(-15,0);tick.lineTo(-5,10);tick.lineTo(16,-12);
        measure=new PathMeasure(tick,false);
        int hot=DiaryColor.mix(tint,0xffff4065,dark?.62:.70);
        near=new LinearGradient(-10,-36,12,36,new int[]{0xffffaf98,hot,DiaryColor.mix(hot,tint,.60)},null,Shader.TileMode.CLAMP);
        far=new LinearGradient(0,-36,0,38,DiaryColor.mix(tint,0xffffdbd6,.80),DiaryColor.mix(tint,0xffea89bf,.55),Shader.TileMode.CLAMP);
        halo=new RadialGradient(90,64,63,(tint&0xffffff)|0x26000000,tint&0xffffff,Shader.TileMode.CLAMP);
    }

    void arrive() {
        if(arrival!=null)arrival.cancel();
        if(!ValueAnimator.areAnimatorsEnabled()){progress=1;invalidate();return;}
        arrival=ValueAnimator.ofFloat(0,1);
        arrival.setDuration(complete?680:580);
        arrival.setInterpolator(new PathInterpolator(.2f,.62f,.26f,1));
        arrival.addUpdateListener(a->{progress=(Float)a.getAnimatedValue();invalidate();});
        progress=0;
        arrival.start();
    }
    @Override protected void onDetachedFromWindow(){
        if(arrival!=null)arrival.cancel();
        progress=1;
        super.onDetachedFromWindow();
    }
    private void drawHeart(Canvas c,float x,float y,float size,float turn,Shader color){
        c.save();c.translate(x,y);c.rotate(turn);c.scale(size,size);
        paint.setStyle(Paint.Style.FILL);paint.setShader(color);paint.setAlpha(255);c.drawPath(heart,paint);
        paint.setShader(null);paint.setStyle(Paint.Style.STROKE);paint.setColor(0x88ffffff);
        paint.setStrokeWidth(1.15f);c.drawPath(heart,paint);
        paint.setStrokeWidth(3.6f);paint.setStrokeCap(Paint.Cap.ROUND);c.drawPath(shine,paint);c.restore();
    }
    private void star(Canvas c,float x,float y,float scale,int color){
        c.save();c.translate(x,y);c.scale(scale,scale);c.rotate((progress-1)*48);
        paint.setStyle(Paint.Style.FILL);paint.setColor(color);c.drawPath(glint,paint);c.restore();
    }
    @Override protected void onDraw(Canvas c){
        float scale=Math.min(getWidth()/180f,getHeight()/126f);
        c.save();c.translate(getWidth()/2f,getHeight()/2f);c.scale(scale,scale);c.translate(-90,-63);
        paint.setStyle(Paint.Style.FILL);paint.setShader(halo);c.drawCircle(90,64,63,paint);paint.setShader(null);
        float p=progress, settle=(float)Math.sin(p*Math.PI)*.08f;
        drawHeart(c,60+12*p,73-16*p,.52f+.30f*p+settle,-34+17*p,far);
        float x=126-19*p,y=82-12*p;
        drawHeart(c,x,y,.48f+.51f*p+settle,complete?0:32-22*p,near);
        float star=Math.max(0,(p-.46f)/.54f);
        star(c,142,22,star*.94f,accent);star(c,39,90,star*.65f,0xfff79f67);star(c,29,48,star*.39f,accent);
        if(complete){
            c.save();c.translate(x,y-3);shown.reset();measure.getSegment(0,measure.getLength()*Math.max(0,(p-.60f)/.4f),shown,true);
            paint.setColor(Color.WHITE);paint.setStyle(Paint.Style.STROKE);paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);paint.setStrokeWidth(5);c.drawPath(shown,paint);c.restore();
        }
        c.restore();
    }
}
