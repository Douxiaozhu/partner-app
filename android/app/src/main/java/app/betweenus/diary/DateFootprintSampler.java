package app.betweenus.diary;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/** Private, foreground-only sampling policy. Contains no networking or diary sync. */
final class DateFootprintSampler {
    static final long INTERVAL_MS=300_000, MAX_FIX_AGE_MS=30_000;
    static final int MAX_POINTS=96;
    static final class Point {
        final double lat,lon,accuracy;
        final long measured;
        Point(double lat,double lon,double accuracy,long measured){
            this.lat=lat;this.lon=lon;this.accuracy=accuracy;this.measured=measured;
        }
    }
    private final List<Point> points=new ArrayList<>();
    private UUID date;
    private long due=-1,lastMeasured;
    boolean start(UUID date, long elapsed){
        if(date==null||due>=0||elapsed<0||elapsed>Long.MAX_VALUE-INTERVAL_MS||
            this.date!=null&&!this.date.equals(date)||points.size()>=MAX_POINTS)return false;
        this.date=date;
        due=elapsed;
        return true;
    }
    void stop(){due=-1;}
    List<Point> points(){return Collections.unmodifiableList(new ArrayList<>(points));}
    boolean offer(Point p, UUID date, long elapsed, long wall){
        return offer(p,date,elapsed,wall,false);
    }
    boolean offer(Point p,UUID date,long elapsed,long wall,boolean manual){
        if(p==null||this.date==null||!this.date.equals(date)||due<0||elapsed<0||!manual&&elapsed<due||
            elapsed>Long.MAX_VALUE-INTERVAL_MS||points.size()>=MAX_POINTS||
            !ContactLocationWire.validFix(p.lat,p.lon,p.accuracy,p.measured)||
            p.measured<=lastMeasured||!ContactLocationWire.timelyFix(p.measured,wall))return false;
        points.add(p);
        lastMeasured=p.measured;
        due=points.size()==MAX_POINTS?-1:elapsed+INTERVAL_MS;
        return true;
    }
}
