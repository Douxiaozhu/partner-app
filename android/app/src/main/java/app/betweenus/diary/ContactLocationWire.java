package app.betweenus.diary;
import org.json.JSONObject;
import java.io.IOException;
import java.util.UUID;

/** Synchronous wire adapter: call only on a background executor, never the UI thread. */
final class ContactLocationWire {
    interface Request { JSONObject post(String path, JSONObject body) throws Exception; }
    static final class Lease {
        final String id;
        final long expires,now;
        Lease(String id, long expires, long now) {this.id=id;this.expires=expires;this.now=now;}
    }
    static final class Point {
        final String sender,lease,cipher;
        final int tick;
        final long remainingMs;
        Point(String sender,String lease,int tick,String cipher,long remainingMs){
            this.sender=sender;this.lease=lease;this.tick=tick;this.cipher=cipher;this.remainingMs=remainingMs;
        }
    }
    final String space,peer;
    final Request request;
    ContactLocationWire(String space,String peer,Request request){this.space=space;this.peer=peer;this.request=request;}
    private JSONObject post(String action,JSONObject v)throws Exception {
        JSONObject reply=request.post("/v6/contact/location/"+action,v.put("space",space));
        if(!space.equals(reply.getString("space")))throw bad();
        return reply;
    }
    Lease start()throws Exception {
        JSONObject r=post("start",new JSONObject());
        String lease=uuid(r.getString("lease")); long expires=r.getLong("expires"),now=r.getLong("now");
        if(now<=0||expires<=now||expires-now>1800_000)throw bad();
        return new Lease(lease,expires,now);
    }
    void update(Lease lease,int seq,String cipher)throws Exception {
        JSONObject r=post("update",new JSONObject().put("lease",lease.id).put("tick",seq).put("cipher",cipher));
        if(lease.expires!=r.getLong("expires"))throw bad();
    }
    void stop(Lease lease)throws Exception {
        if(!post("stop",new JSONObject().put("lease",lease.id)).getBoolean("stopped"))throw bad();
    }
    Point peer()throws Exception {
        JSONObject r=post("peer",new JSONObject());
        if(r.isNull("point"))return null;
        JSONObject p=r.getJSONObject("point");
        long now=r.getLong("now"), avail=p.getLong("availableUntil"),received=p.getLong("received"),expires=p.getLong("expires");
        String sender=p.getString("sender");int tick=p.getInt("tick");
        if(!peer.equals(sender)||now<=0||received<=0||received>now||avail<=now||avail>expires||avail-now>45_000||tick<=0)
            throw bad();
        return new Point(sender,uuid(p.getString("lease")),tick,p.getString("cipher"),avail-now);
    }
    static boolean validFix(double lat,double lon,double accuracy,long measured){
        return Double.isFinite(lat)&&Double.isFinite(lon)&&Double.isFinite(accuracy)&&lat>=-90&&lat<=90
                &&lon>=-180&&lon<=180&&accuracy>=0&&accuracy<100_000&&measured>0&&measured<=4_102_444_800_000L;
    }
    static boolean timelyFix(long measured,long now){
        if(measured<=0||now<=0||measured>4_102_444_800_000L||now>4_102_444_830_000L)return false;
        long age=now-measured;
        return age>=-5_000&&age<=30_000;
    }
    private static String uuid(String x)throws IOException {
        try{ if(UUID.fromString(x).toString().equals(x))return x; }catch(IllegalArgumentException ignored){}
        throw bad();
    }
    private static IOException bad(){return new IOException("收到无效的位置共享响应。");}
}
