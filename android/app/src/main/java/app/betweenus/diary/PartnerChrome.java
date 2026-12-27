package app.betweenus.diary;

import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.StateListAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.view.animation.DecelerateInterpolator;

/** Small native primitives for the diary, forms and dock. No overlays or gesture interception. */
final class PartnerChrome {
    private PartnerChrome() {}

    static int dp(View view, float value) {
        return Math.round(view.getResources().getDisplayMetrics().density * value);
    }

    /** Give a long title room before scaling type. Tab positions stay stable across selections. */
    static void fitTabs(LinearLayout row,TextView[] labels,int space,float textSp){
        float density=row.getResources().getDisplayMetrics().density;
        int count=labels.length,minimum=Math.min(space/count,dp(row,48));
        float preferred=android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,
            textSp,row.getResources().getDisplayMetrics());
        Paint measure=new Paint(Paint.ANTI_ALIAS_FLAG);
        measure.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        int[] need=new int[count];
        float size=preferred;
        int total,largest;
        for(;;){
            measure.setTextSize(size);total=0;largest=0;
            for(int i=0;i<count;i++){
                need[i]=Math.max(minimum,(int)Math.ceil(measure.measureText(labels[i].getText().toString()))+dp(row,8));
                total+=need[i];largest=Math.max(largest,need[i]);
            }
            if(total<=space||size<=dp(row,11))break;
            size=Math.max(dp(row,11),size-density*.5f);
        }
        boolean equal=largest*count<=space||total>space;
        for(int i=0;i<count;i++){
            labels[i].setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,size);
            // The weights distribute the remaining space equally.
            ((LinearLayout.LayoutParams)row.getChildAt(i).getLayoutParams()).width=equal?0:need[i];
        }
    }

    static int role(int icon, int theme, boolean dark) {
        int color;
        if (icon == R.drawable.ic_settings) color = 0xff667185;
        else if (icon == R.drawable.ic_cycle || icon == R.drawable.ic_heart) color = 0xffcc315d;
        else if (icon == R.drawable.ic_chart || icon == R.drawable.ic_photo || icon == R.drawable.ic_journal) color = 0xff5956c9;
        else if (icon == R.drawable.ic_sparkle || icon == R.drawable.ic_calendar ||
                 icon == R.drawable.ic_people || icon == R.drawable.summary_sliders) color = 0xff1267cd;
        else if (icon == R.drawable.ic_wallet || icon == R.drawable.ic_check) color = 0xff168054;
        else if (icon == R.drawable.ic_footprint || icon == R.drawable.tab_live_location) color = 0xff087b88;
        else if (icon == R.drawable.ic_star || icon == R.drawable.ic_clock) color = 0xffad5900;
        else if (icon == R.drawable.ic_playlist) color = 0xffce3046;
        else return theme;
        return dark ? DiaryColor.mix(color, Color.WHITE, 0.46) : color;
    }

    static GradientDrawable surface(View view, int base, int end, float radius, int rim) {
        GradientDrawable shape = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{base, end});
        shape.setCornerRadius(dp(view, radius));
        if (rim != Color.TRANSPARENT) shape.setStroke(Math.max(1, dp(view, .5f)), rim);
        return shape;
    }

    static void fill(View view, int color, int ink, int radius, boolean primary) {
        int bottom = primary ? DiaryColor.mix(color, Color.BLACK, .07) : color;
        GradientDrawable shape = surface(view, color, bottom, radius, primary ? 0x11000000 : 0);
        GradientDrawable mask = surface(view, Color.WHITE, Color.WHITE, radius, 0);
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(ink & 0xffffff | 0x24000000), shape, mask));
        press(view);
    }

    /** Preserve accessibility actions, the OS animator scale and the parent's scroll cancellation. */
    static void press(View view) {
        if (!ValueAnimator.areAnimatorsEnabled()) return;
        StateListAnimator state = new StateListAnimator();
        state.addState(new int[]{android.R.attr.state_enabled, android.R.attr.state_pressed}, scale(view, .975f, 80));
        state.addState(new int[]{}, scale(view, 1f, 145));
        view.setStateListAnimator(state);
    }

    private static AnimatorSet scale(View view, float target, int duration) {
        AnimatorSet set = new AnimatorSet();
        set.playTogether(ObjectAnimator.ofFloat(view, View.SCALE_X, target),
                         ObjectAnimator.ofFloat(view, View.SCALE_Y, target));
        set.setDuration(duration);
        set.setInterpolator(new DecelerateInterpolator());
        return set;
    }

    /** Scalable illustration for the relationship summary, independent of account photos. */
    static final class Together extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path heart = new Path(), star = new Path();
        private final int color;
        Together(Context context, int color) {
            super(context);
            this.color = color;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            heart.moveTo(0, 19);
            heart.cubicTo(-4, 16, -23, 4, -23, -8);
            heart.cubicTo(-23, -22, -7, -25, 0, -14);
            heart.cubicTo(7, -25, 23, -22, 23, -8);
            heart.cubicTo(23, 4, 4, 16, 0, 19);
            heart.close();
            star.moveTo(0, -7); star.quadTo(1, -1, 6, 0); star.quadTo(1, 1, 0, 7);
            star.quadTo(-1, 1, -6, 0); star.quadTo(-1, -1, 0, -7); star.close();
        }
        private void stamp(Canvas canvas, Path path, float x, float y, float size, int angle, int alpha) {
            canvas.save(); canvas.translate(x, y); canvas.rotate(angle); canvas.scale(size, size);
            paint.setAlpha(alpha); canvas.drawPath(path, paint); canvas.restore();
        }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float size = Math.min(getWidth(), getHeight()) / 96f;
            canvas.save();
            canvas.translate(getWidth() / 2f, getHeight() / 2f); canvas.scale(size, size);
            paint.setColor(color); paint.setAlpha(50); paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(1f);
            canvas.drawCircle(0, 0, 45, paint);
            paint.setStyle(Paint.Style.FILL); paint.setAlpha(25); canvas.drawCircle(0, 0, 38, paint);
            stamp(canvas, heart, -15, -5, .8f, -18, 110);
            stamp(canvas, heart, 11, 9, 1f, 14, 255);
            stamp(canvas, star, 25, -29, 1f, 0, 255);
            stamp(canvas, star, -34, 21, .7f, 0, 180);
            canvas.restore();
        }
    }
}
