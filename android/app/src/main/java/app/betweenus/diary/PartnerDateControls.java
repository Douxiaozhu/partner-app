package app.betweenus.diary;

import android.content.Context;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.CalendarView;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.NumberPicker;
import android.widget.TextView;
import android.widget.TimePicker;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.Locale;

/** A transient date/time draft. Parent form values change only when Done is tapped. */
final class PartnerDateControls extends FrameLayout {
    private final CalendarView grid;
    private final NumberPicker yearWheel, monthWheel, dayWheel;
    private final TimePicker time;
    private final TextView summary;
    private final ZoneId zone;
    private final DateTimeFormatter format;
    private LocalDate day;
    private int mode;

    PartnerDateControls(Context context, ZoneId zone, String language, LocalDate initial,
                        int hour, int minute, boolean withClock, TextView summary) {
        super(context);
        this.zone=zone;
        this.summary=summary;
        day=initial;
        Locale locale=LocalCopy.locale(language);
        format=DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale);
        setSaveFromParentEnabled(false);
        LayoutInflater inflater=LayoutInflater.from(context);
        grid=new CalendarView(context);
        grid.setFirstDayOfWeek(java.util.Calendar.getInstance(locale).getFirstDayOfWeek());
        grid.setDate(atNoon(),false,true);
        // Native DatePicker can inherit the system locale and show a second, clipped calendar.
        // Use the platform's number wheels and keep month labels in the diary's chosen language.
        LinearLayout wheels=new LinearLayout(context);
        wheels.setGravity(Gravity.CENTER);
        wheels.setBaselineAligned(false);
        yearWheel=wheel(LocalCopy.text(language,"年份"),Math.min(1900,day.getYear()),Math.max(2100,day.getYear()));
        yearWheel.setWrapSelectorWheel(false);
        monthWheel=wheel(LocalCopy.text(language,"月份"),1,12);
        String[] months=new String[12];
        for(int i=0;i<12;i++)months[i]=java.time.Month.of(i+1)
            .getDisplayName(java.time.format.TextStyle.SHORT,locale);
        monthWheel.setDisplayedValues(months);
        dayWheel=wheel(LocalCopy.text(language,"几号"),1,day.lengthOfMonth());
        for(char field:android.text.format.DateFormat.getDateFormatOrder(context)){
            NumberPicker picker=field=='y'?yearWheel:field=='M'?monthWheel:dayWheel;
            wheels.addView(picker,new LinearLayout.LayoutParams(0,-2,1f));
        }
        time=withClock?(TimePicker)inflater.inflate(R.layout.partner_time_wheels,this,false):null;
        grid.setOnDateChangeListener((v,y,m,d)->{
            if(mode==0)select(y,m,d);
        });
        addView(grid,new LayoutParams(-1,-2,Gravity.CENTER));
        addView(wheels,new LayoutParams(-1,-2,Gravity.CENTER));
        if(time!=null){
            time.setIs24HourView(true);
            time.setHour(hour);time.setMinute(minute);
            time.setOnTimeChangedListener((v,h,m)->refresh());
            addView(time,new LayoutParams(-2,-2,Gravity.CENTER));
        }
        showMode(0);
    }

    private NumberPicker wheel(String label,int low,int high){
        NumberPicker picker=new NumberPicker(getContext());
        picker.setMinValue(low);picker.setMaxValue(high);
        picker.setContentDescription(label);
        picker.setOnValueChangedListener((v,oldValue,newValue)->{
            if(mode!=1)return;
            java.time.YearMonth month=java.time.YearMonth.of(yearWheel.getValue(),monthWheel.getValue());
            int date=Math.min(dayWheel.getValue(),month.lengthOfMonth());
            dayWheel.setMaxValue(month.lengthOfMonth());dayWheel.setValue(date);
            day=month.atDay(date);refresh();
        });
        return picker;
    }
    // CalendarView takes instants. Converting local noon avoids midnight changes in UTC offsets.
    private long atNoon() { return day.atTime(12,0).atZone(zone).toInstant().toEpochMilli(); }
    private void select(int year,int month,int date){
        day=LocalDate.of(year,month+1,date);
        refresh();
    }
    private void refresh(){
        String result=format.format(day);
        if(time!=null)result+=String.format(Locale.ROOT,"   %02d:%02d",hour(),minute());
        summary.setText(result);
    }
    void showMode(int next){
        clearFocus();
        mode=-1;
        if(next==0)grid.setDate(atNoon(),false,true);
        if(next==1){
            yearWheel.setValue(day.getYear());monthWheel.setValue(day.getMonthValue());
            dayWheel.setMaxValue(day.lengthOfMonth());dayWheel.setValue(day.getDayOfMonth());
        }
        mode=next;
        // Keep the sheet's height stable while the user switches between calendar and wheels.
        for(int i=0;i<getChildCount();i++)getChildAt(i).setVisibility(i==mode?View.VISIBLE:View.INVISIBLE);
        refresh();
    }
    LocalDate day(){return day;}
    int hour(){return time==null?12:time.getHour();}
    int minute(){return time==null?0:time.getMinute();}
}
