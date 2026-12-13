package app.betweenus.diary;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.function.IntConsumer;

/** Shared dock for diary pages and the secured chat activity. */
final class PartnerDock {
    private static final int[] PAGES={0,1,5,3,4};
    private static final String[] LABELS={"首页","计划","聊天","回忆","我们"};
    private static final int[] ICONS={R.drawable.tab_home,R.drawable.tab_plans,R.drawable.tab_chat,R.drawable.tab_memories,R.drawable.tab_us};
    private static final int[] FILLED={R.drawable.tab_home_filled,R.drawable.tab_plans_filled,R.drawable.tab_chat,R.drawable.tab_memories_filled,R.drawable.tab_us_filled};
    private PartnerDock(){}
    static boolean diaryPage(int page){return page==0||page==1||page==3||page==4;}
    static String contactText(String language,int index) {
        String lang=language==null?"":language;
        switch(lang){
            case "en":return new String[]{"Location","Meet up","Share a live location with your partner","Chat"}[index];
            case "zh-Hant":return new String[]{"定位","約會碰面","與另一半限時共享位置","聊天"}[index];
            case "ja":return new String[]{"位置情報","待ち合わせ","パートナーと位置情報を一時的に共有","チャット"}[index];
            case "ko":return new String[]{"위치","만남","파트너와 일정 시간 위치 공유","채팅"}[index];
            default:return new String[]{"定位","约会碰面","与另一半限时共享位置","聊天"}[index];
        }
    }
    static View create(Context ctx,int page,String lang,int[] palette,IntConsumer activate){
        final float density=ctx.getResources().getDisplayMetrics().density;
        final int accent=palette[2];
        FrameLayout frame=new FrameLayout(ctx);
        frame.setBackgroundColor(palette[0]);
        View line=new View(ctx);
        line.setBackgroundColor(palette[1]);
        line.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        frame.addView(line,new FrameLayout.LayoutParams(-1,Math.max(1,Math.round(density*.5f)),Gravity.TOP));
        LinearLayout row=new LinearLayout(ctx){
            @Override protected void onMeasure(int width,int height){
                if(MeasureSpec.getMode(width)!=MeasureSpec.UNSPECIFIED)
                    width=MeasureSpec.makeMeasureSpec(Math.min(MeasureSpec.getSize(width),dp(density,560)),MeasureSpec.getMode(width));
                super.onMeasure(width,height);
            }
        };
        row.setOrientation(LinearLayout.HORIZONTAL);row.setGravity(Gravity.CENTER);row.setBaselineAligned(false);
        row.setPadding(dp(density,6),0,dp(density,6),0);
        FrameLayout.LayoutParams rowParams=new FrameLayout.LayoutParams(-1,-2,Gravity.TOP|Gravity.CENTER_HORIZONTAL);
        rowParams.topMargin=Math.max(1,Math.round(density*.5f));
        frame.addView(row,rowParams);
        for(int i=0;i<PAGES.length;i++){
            final int dest=PAGES[i];
            boolean selected=dest==page;
            int color=selected?accent:palette[3];
            String title=dest==5?contactText(lang,3):LocalCopy.text(lang,LABELS[i]);
            LinearLayout cell=new LinearLayout(ctx);
            cell.setOrientation(LinearLayout.VERTICAL);cell.setGravity(Gravity.CENTER);
            cell.setMinimumHeight(dp(density,60));cell.setPadding(0,dp(density,4),0,dp(density,3));
            cell.setContentDescription(title);cell.setSelected(selected);cell.setFocusable(true);
            cell.setBackground(new RippleDrawable(ColorStateList.valueOf((accent&0x00ffffff)|0x21000000),
                null,rounded(Color.WHITE,dp(density,14))));
            FrameLayout tile=new FrameLayout(ctx);
            if(selected)tile.setBackground(rounded(palette[4],dp(density,14)));
            cell.addView(tile,new LinearLayout.LayoutParams(dp(density,46),dp(density,28)));
            ImageView icon=new ImageView(ctx);
            icon.setImageResource(selected?FILLED[i]:ICONS[i]);icon.setImageTintList(ColorStateList.valueOf(color));
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            tile.addView(icon,new FrameLayout.LayoutParams(dp(density,22),dp(density,22),Gravity.CENTER));
            TextView caption=new TextView(ctx);
            caption.setText(title);caption.setTextSize(11);caption.setTextColor(color);caption.setGravity(Gravity.CENTER);
            if(selected)caption.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
            caption.setIncludeFontPadding(false);caption.setMaxLines(1);caption.setEllipsize(TextUtils.TruncateAt.END);
            caption.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams label=new LinearLayout.LayoutParams(-1,-2);label.topMargin=dp(density,2);
            cell.addView(caption,label);row.addView(cell,new LinearLayout.LayoutParams(0,-2,1f));
            cell.setOnClickListener(v->{
                if(!selected)v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
                activate.accept(dest);
            });
        }
        return frame;
    }
    private static int dp(float density,int size){return Math.round(density*size);}
    private static GradientDrawable rounded(int color,int radius){
        GradientDrawable shape=new GradientDrawable();shape.setColor(color);shape.setCornerRadius(radius);return shape;
    }
}
