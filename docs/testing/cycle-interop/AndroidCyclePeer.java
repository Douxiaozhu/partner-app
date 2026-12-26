package app.betweenus.diary;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.HashMap;
import org.json.JSONArray;
import org.json.JSONObject;

final class DiaryJournalProjection {static final int MAX_PLAIN=180000;}

// Synthetic v3 contract. No network, production storage, real users or key material.
public final class AndroidCyclePeer implements CycleSharing.Store {
    final String space="00000000-1234-4123-8123-000000000001";
    final HashMap<String,String> vault=new HashMap<>();
    JSONArray rows=new JSONArray();
    int writes;
    String failID;
    boolean bound=true;
    public String get(String key){return vault.get(key);}
    public void put(String k,String v){if(v==null)vault.remove(k);else vault.put(k,v);}
    public JSONObject call(String path,JSONObject body,String token)throws Exception {
        assert "mock".equals(token);
        JSONObject result=new JSONObject().put("space",space);
        if("me".equals(path))return result.put("role","owner").put("bound",bound).put("username","alpha");
        assert "entries".equals(path);
        if(body==null)return result.put("entries",rows);
        String id=body.getString("id");
        assert space.equals(body.getString("space"))&&SharedCipher.isID(id)&&!body.getBoolean("deleted");
        assert body.length()==5&&body.getString("cipher").matches("[A-Za-z0-9_-]{39,8200}");
        assert !body.toString().contains("symptoms");
        if(id.equals(failID))throw new IOException("simulated disconnect");
        int n=0;
        while(n<rows.length()&&!id.equals(rows.getJSONObject(n).getString("id")))n++;
        int base=n==rows.length()?0:rows.getJSONObject(n).getInt("version");
        assert body.getInt("base")==base;
        rows.put(n,new JSONObject().put("id",id).put("version",base+1)
            .put("deleted",0).put("cipher",body.getString("cipher")));
        writes++;
        return result.put("id",id).put("version",base+1);
    }
    void test(String step,Path file)throws Exception{
        put("last_session",new JSONObject().put("name","alpha").put("token","mock").toString());
        String circle="ab".repeat(32);
        put("circle:alpha:"+space,circle);
        CycleSharing service=new CycleSharing(this);
        CycleLog log=new CycleLog();
        LocalDate today=LocalDate.ofEpochDay(22000);
        for(int i=0;i<700;i++)log.set(LocalDate.ofEpochDay(18000+i),new CycleLog.Entry(1+i%5,1023,i%4),today);
        log.factors=7;log.stage=2;log.predict=false;
        String key="cycle-v1:alpha",scope=CycleSharing.consent("alpha",space);
        if(step.equals("start")){
            assert !service.sync(key,log,null).active&&writes==0;
            try{service.sync(key,log,"old");throw new AssertionError();}catch(CycleSharing.Failure expected){}
            assert writes==0;
            assert service.sync(key,log,space).active&&writes>2;
            int saved=writes;
            assert service.sync(key,log,null).active&&saved==writes;
            failID=CycleSharing.id(circle,space,"owner",0);
            log.stage=1;
            try{service.sync(key,log,null);throw new AssertionError();}catch(IOException expected){}
            assert writes>saved;
            System.out.println("PASS Android opt-in, no initial upload, no repeated writes, interrupted commit");
        }else{
            rows=new JSONArray(Files.readString(file));
            CycleSharing.Result state=service.sync(key,new CycleLog(),null);
            assert state.active&&state.otherDevice&&writes==0;
            assert state.peer.days().size()==4;
            assert state.peer.entry(LocalDate.ofEpochDay(18056)).test==2;
            LocalDate now=LocalDate.ofEpochDay(18060);
            assert state.peer.estimate(state.peer.history(now),now).state==CycleLog.State.PAUSED;
            CycleLog ordinary=new CycleLog(state.peer);
            ordinary.set(LocalDate.ofEpochDay(18056),new CycleLog.Entry(3,301,1),now);
            CycleLog.Estimate estimate=ordinary.estimate(ordinary.history(now),now);
            assert estimate.median==28 && estimate.window.reference.toEpochDay()==18071;
            assert estimate.window.first.toEpochDay()==18066;
            assert state.peer.entry(LocalDate.ofEpochDay(18056)).test==2;
            put(scope,"stop");failID=CycleSharing.id(circle,space,"owner",0);
            try{service.sync(key,log,null);throw new AssertionError();}catch(IOException expected){}
            assert "stop".equals(get(scope));
            failID=null;
            assert !service.sync(key,log,null).active&&get(scope)==null&&writes==1;
            bound=false;
            try{service.sync(key,log,space);throw new AssertionError();}catch(CycleSharing.Failure expected){}
            assert writes==1;
            System.out.println("PASS Swift to Android, forecast, second-device isolation, offline revoke, unbind");
        }
        Files.writeString(file,rows.toString());
    }
    public static void main(String[] args)throws Exception{new AndroidCyclePeer().test(args[0],Path.of(args[1]));}
}
