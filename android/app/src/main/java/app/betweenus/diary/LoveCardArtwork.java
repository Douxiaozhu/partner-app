package app.betweenus.diary;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.View;

import java.io.IOException;
import java.io.OutputStream;

/** Shared painter for on-screen preview and 1200px PNG. Only preformatted counts/captions enter. */
final class LoveCardArtwork extends View {
    private static final int WIDTH=1200,HEIGHT=930;
    static final class Copy {
        final String brand,header,value,stamp;
        final String[] labels,counts;
        Copy(String brand,String header,String value,String stamp,String[] labels,String[] counts){
            this.brand=brand;this.header=header;this.value=value;this.stamp=stamp;
            this.labels=labels.clone();this.counts=counts.clone();
        }
        String accessible(){
            StringBuilder s=new StringBuilder(brand).append(" · ").append(header).append(" ").append(value).append(" · ");
            for(int i=0;i<labels.length;i++)s.append(labels[i]).append(" ").append(counts[i]).append(" · ");
            return s.append(stamp).toString();
        }
    }
    private final Copy copy;
    private final int shade;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.SUBPIXEL_TEXT_FLAG);
    LoveCardArtwork(Context c,int shade,Copy copy){
        super(c);this.shade=shade;this.copy=copy;setContentDescription(copy.accessible());
    }
    @Override protected void onMeasure(int widthSpec,int heightSpec){
        int width=MeasureSpec.getSize(widthSpec);setMeasuredDimension(width,Math.round(width*HEIGHT/(float)WIDTH));
    }
    @Override protected void onDraw(Canvas canvas){
        super.onDraw(canvas);
        canvas.save(); canvas.scale(getWidth()/(float)WIDTH,getHeight()/(float)HEIGHT);
        draw(canvas,paint,shade,copy,true);canvas.restore();
    }
    static void write(OutputStream out,int shade,Copy copy) throws IOException{
        if(out==null)throw new IOException("没有可用的文件保存位置。");
        Bitmap image=Bitmap.createBitmap(WIDTH,HEIGHT,Bitmap.Config.ARGB_8888);
        try{
            draw(new Canvas(image),new Paint(Paint.ANTI_ALIAS_FLAG|Paint.SUBPIXEL_TEXT_FLAG),shade,copy,false);
            if(!image.compress(Bitmap.CompressFormat.PNG,100,out))throw new IOException("暂时无法生成图片，请重试。");
        }finally{image.recycle();}
    }
    private static int tint(int rgb,float white){
        return Color.rgb(Math.round(Color.red(rgb)*(1f-white)+255f*white),
                         Math.round(Color.green(rgb)*(1f-white)+255f*white),
                         Math.round(Color.blue(rgb)*(1f-white)+255f*white));
    }
    private static void draw(Canvas c,Paint p,int shade,Copy copy,boolean round){
        p.setStyle(Paint.Style.FILL);
        p.setShader(new LinearGradient(0,0,WIDTH,HEIGHT,tint(shade,.94f),tint(shade,.72f),Shader.TileMode.CLAMP));
        if(round)c.drawRoundRect(0,0,WIDTH,HEIGHT,72,72,p);else c.drawRect(0,0,WIDTH,HEIGHT,p);
        p.setShader(null);c.save();
        if(round){Path shape=new Path();shape.addRoundRect(0,0,WIDTH,HEIGHT,72,72,Path.Direction.CW);c.clipPath(shape);}
        p.setColor(0xAAFFFFFF);p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(3);
        c.drawCircle(1030,125,315,p);c.drawCircle(1030,125,285,p);
        p.setStyle(Paint.Style.FILL);
        int deep=0xFF17131B;
        line(c,p,copy.brand,76,109,43,540,true,deep);
        Path heart=new Path();heart.moveTo(1047,128);
        heart.cubicTo(1009,102,983,88,983,64);heart.cubicTo(983,37,1017,26,1047,55);
        heart.cubicTo(1077,26,1111,37,1111,64);heart.cubicTo(1111,88,1085,102,1047,128);
        heart.close();p.setColor(shade);c.drawPath(heart,p);
        line(c,p,copy.header,76,258,51,1048,false,deep);
        line(c,p,copy.value,76,399,108,1048,true,deep);
        p.setColor(0x9FFFFFFF);c.drawRoundRect(76,488,1124,765,46,46,p);
        for(int i=0;i<3;i++){
            float x=120+i*345;
            if(i>0){p.setColor(0x23000000);p.setStrokeWidth(2);c.drawLine(x-35,555,x-35,700,p);}
            line(c,p,copy.counts[i],x,612,64,240,true,deep);
            line(c,p,copy.labels[i],x,684,39,260,false,deep);
        }
        line(c,p,copy.stamp,76,863,35,1048,false,deep);
        c.restore();
    }
    private static void line(Canvas c,Paint p,String text,float x,float y,float size,float floorWidth,boolean bold,int color){
        p.setColor(color);p.setTypeface(Typeface.create(bold?"sans-serif-medium":"sans-serif",bold?Typeface.BOLD:Typeface.NORMAL));
        p.setTextSize(size);
        float w=p.measureText(text);
        if(w>floorWidth&&w>0)p.setTextSize(size*floorWidth/w);
        c.drawText(text,x,y,p);
    }
}
