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

/** Permanent tab bar for the diary and chat hub, never the pushed conversation. */
final class PartnerDock {
    private static final int[] PAGES={0,1,5,3,4};
    private static final String[] LABELS={"首页","计划","共享","回忆","我们"};
    private static final int[] ICONS={R.drawable.tab_home,R.drawable.tab_plans,R.drawable.tab_shared,R.drawable.tab_memories,R.drawable.tab_us};
    private static final int[] FILLED={R.drawable.tab_home_filled,R.drawable.tab_plans_filled,R.drawable.tab_shared,R.drawable.tab_memories_filled,R.drawable.tab_us_filled};
    private PartnerDock(){}
    static String contactText(String language,int index) {
        String lang=language==null?"":language;
        switch(lang){
            case "en":return new String[]{"Location","Meet up","Share a live location with your partner"}[index];
            case "zh-Hant":return new String[]{"定位","約會碰面","與另一半限時共享位置"}[index];
            case "ja":return new String[]{"位置情報","待ち合わせ","パートナーと位置情報を一時的に共有"}[index];
            case "ko":return new String[]{"위치","만남","파트너와 일정 시간 위치 공유"}[index];
            default:return new String[]{"定位","约会碰面","与另一半限时共享位置"}[index];
        }
    }
    static View create(Context ctx,int page,String lang,int[] palette,IntConsumer activate){
        final float density=ctx.getResources().getDisplayMetrics().density;
        final int accent=palette[2];
        FrameLayout frame=new FrameLayout(ctx);
        // The outer view owns gesture/three-button insets. Only the raised row is interactive.
        frame.setBackgroundColor(palette[5]);
        frame.setClipToPadding(false);
        TextView[] captions=new TextView[PAGES.length];
        LinearLayout row=new LinearLayout(ctx){
            int lastSpace=-1;
            @Override protected void onMeasure(int width,int height){
                if(MeasureSpec.getMode(width)!=MeasureSpec.UNSPECIFIED){
                    int usable=Math.min(MeasureSpec.getSize(width),dp(density,560));
                    width=MeasureSpec.makeMeasureSpec(usable,MeasureSpec.getMode(width));
                    int space=usable-getPaddingLeft()-getPaddingRight();
                    if(space>0 && space!=lastSpace){
                        lastSpace=space;
                        PartnerChrome.fitTabs(this,captions,space,11.5f);
                    }
                }
                super.onMeasure(width,height);
            }
        };
        row.setOrientation(LinearLayout.HORIZONTAL);row.setGravity(Gravity.CENTER);row.setBaselineAligned(false);
        int inner=dp(density,5);
        row.setPadding(inner,inner,inner,inner);
        row.setBackground(PartnerChrome.surface(row, palette[6], palette[0], 40, palette[1]));
        row.setElevation(dp(density,4));
        FrameLayout.LayoutParams rowParams=new FrameLayout.LayoutParams(-1,-2,Gravity.TOP|Gravity.CENTER_HORIZONTAL);
        int inset=dp(density,ctx.getResources().getConfiguration().screenWidthDp<350 ? 8 : 15);
        rowParams.setMargins(inset,dp(density,7),inset,dp(density,7));
        frame.addView(row,rowParams);
        for(int i=0;i<PAGES.length;i++){
            final int dest=PAGES[i];
            boolean selected=dest==page;
            int color=selected?accent:palette[3];
            String title=LocalCopy.text(lang,LABELS[i]);
            LinearLayout cell=new LinearLayout(ctx);
            cell.setOrientation(LinearLayout.VERTICAL);cell.setGravity(Gravity.CENTER);
            cell.setMinimumHeight(dp(density,54));cell.setPadding(0,dp(density,5),0,dp(density,5));
            cell.setContentDescription(title);cell.setTooltipText(title);cell.setSelected(selected);cell.setFocusable(true);
            cell.setBackground(new RippleDrawable(ColorStateList.valueOf((accent&0x00ffffff)|0x21000000),
                selected?rounded(palette[4],dp(density,34)):null,rounded(Color.WHITE,dp(density,34))));
            PartnerChrome.press(cell);
            FrameLayout tile=new FrameLayout(ctx);
            cell.addView(tile,new LinearLayout.LayoutParams(dp(density,30),dp(density,24)));
            ImageView icon=new ImageView(ctx);
            icon.setImageResource(selected?FILLED[i]:ICONS[i]);icon.setImageTintList(ColorStateList.valueOf(color));
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            tile.addView(icon,new FrameLayout.LayoutParams(dp(density,22),dp(density,22),Gravity.CENTER));
            TextView caption=new TextView(ctx);captions[i]=caption;
            caption.setText(title);caption.setTextSize(11.5f);caption.setTextColor(color);caption.setGravity(Gravity.CENTER);
            if(selected)caption.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
            caption.setIncludeFontPadding(false);
            caption.setSingleLine();caption.setEllipsize(TextUtils.TruncateAt.END);
            caption.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams label=new LinearLayout.LayoutParams(-1,-2);label.topMargin=dp(density,2);
            cell.addView(caption,label);row.addView(cell,new LinearLayout.LayoutParams(0,-1,1f));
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
