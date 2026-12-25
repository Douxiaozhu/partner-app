package app.betweenus.diary;

import java.io.IOException;
import java.util.HashMap;
import java.util.Objects;
import org.json.JSONArray;
import org.json.JSONObject;

/** Opt-in snapshots live outside the diary journal, backups and AI transport. */
final class CycleSharing {
    interface Store {
        String get(String key) throws Exception;
        void put(String key,String value) throws Exception;
        JSONObject call(String path,JSONObject data,String token) throws Exception;
    }
    static final class Failure extends IOException {
        final String key;
        Failure(String key){this.key=key;}
    }
    static final class Result {
        final String space;
        final CycleLog peer;
        final boolean active,otherDevice;
        Result(String space,CycleLog peer,boolean active,boolean otherDevice){
            this.space=space;this.peer=peer;this.active=active;this.otherDevice=otherDevice;
        }
    }
    static String consent(String name,String space){return "cycleShare:"+name+":"+space;}
    static String id(String circle,String space,String role,int slot)throws Exception{
        String hex=DiaryJournalCipher.identity(circle,"cycle-v1",space+":"+role+":"+slot);
        return hex.substring(0,8)+"-"+hex.substring(8,12)+"-4"+hex.substring(13,16)+"-8"+
            hex.substring(17,20)+"-"+hex.substring(20,32);
    }
    private final Store store;
    private final HashMap<String,JSONObject> rows=new HashMap<>();
    private String space,circle,role,token,slot,permission,session,name;
    CycleSharing(Store store){this.store=store;}
    private String address(String who,int number)throws Exception{return id(circle,space,who,number);}
    private int version(String address)throws Exception {
        JSONObject row=rows.get(address);
        return row==null?0:row.getInt("version");
    }
    private String read(String address,String key)throws Exception{
        JSONObject row=rows.get(address);
        if(row==null||row.getInt("deleted")!=0)throw new IOException();
        return SharedCipher.open(space,address,key,row.getString("cipher"));
    }
    private String root(String who)throws Exception {
        String key=address(who,0);
        return rows.containsKey(key)?read(key,circle):"C0";
    }
    private CycleLog snapshot(String header,String who)throws Exception{
        if("C0".equals(header))return null;
        if(header.startsWith("C1:"))return CycleLog.decode(header.substring(3));
        String[] fields=header.split(":",-1);
        if(fields.length!=4||!"C2".equals(fields[0]))throw new IOException();
        int bank=Integer.parseInt(fields[1]),count=Integer.parseInt(fields[2]);
        if(bank<0||bank>1||count<2||count>22)throw new IOException();
        StringBuilder json=new StringBuilder();
        for(int i=1;i<=count;i++)json.append(read(address(who,bank*22+i),fields[3]));
        return CycleLog.decode(json.toString());
    }
    private void check()throws Exception{
        if(Thread.currentThread().isInterrupted()||!session.equals(store.get("last_session"))||
            !circle.equals(store.get("circle:"+name+":"+space))||!Objects.equals(permission,store.get(slot)))
            throw new IOException();
    }
    private int write(int number,String value,String key)throws Exception{
        check();
        String id=address(role,number);
        int base=version(id);
        JSONObject data=new JSONObject().put("space",space).put("id",id).put("base",base)
            .put("deleted",false).put("cipher",SharedCipher.seal(space,id,key,value));
        JSONObject reply=store.call("entries",data,token);
        if(!id.equals(reply.getString("id"))||reply.getInt("version")!=base+1)throw new IOException();
        return base+1;
    }
    Result sync(String expectedSlot,CycleLog log,String agreed)throws Exception{
        rows.clear();
        Failure unpaired=new Failure("登录并绑定伴侣后可共享。");
        session=store.get("last_session");
        if(session==null)throw unpaired;
        JSONObject auth=new JSONObject(session);
        name=SharedCipher.username(auth.getString("name"));
        if(!("cycle-v1:"+name).equals(expectedSlot))throw unpaired;
        token=auth.getString("token");
        JSONObject me=store.call("me",null,token);
        space=me.optString("space","");role=me.optString("role","");
        if(!me.optBoolean("bound")||!SharedCipher.isID(space)||(!"owner".equals(role)&&!"mate".equals(role))
            ||(!me.isNull("username")&&!name.equals(me.getString("username")))||(agreed!=null&&!agreed.equals(space)))
            throw unpaired;
        circle=store.get("circle:"+name+":"+space);
        if(circle==null)throw new Failure("请先恢复当前双人空间的密钥。");
        JSONObject feed=store.call("entries",null,token);
        JSONArray entries=feed.getJSONArray("entries");
        if(!space.equals(feed.getString("space"))||entries.length()>100)throw new IOException();
        for(int i=0;i<entries.length();i++){
            JSONObject row=entries.getJSONObject(i);
            if(row.getInt("version")<1||row.getInt("version")>1_000_000_000||
                    rows.put(row.getString("id"),row)!=null)throw new IOException();
        }
        slot=consent(name,space);permission=store.get(slot);
        check();
        String original=root(role);
        int version=version(address(role,0));
        boolean active=!"C0".equals(original),otherDevice=active&&!String.valueOf(version).equals(permission);
        if("stop".equals(permission)){
            if(active)write(0,"C0",circle);
            check();store.put(slot,null);active=false;otherDevice=false;
        }else if(agreed!=null||(active&&!otherDevice)){
            CycleLog previous=snapshot(original,role);
            String json=log.encode();
            if(previous==null||!Objects.equals(json,previous.encode())){
                if(json==null)json="{\"v\":1,\"predict\":true,\"factors\":0,\"stage\":0,\"days\":[]}";
                if(json.length()>22*5500)throw new Failure("共享空间容量不足，未上传新记录。");
                String header="C1:"+json;
                if(json.length()>5500){
                    // Alternate banks. A partial upload cannot make a partial calendar visible.
                    int bank=original.startsWith("C2:0:")?1:0,count=(json.length()+5499)/5500;
                    String key=SharedCipher.newKey();
                    for(int i=0;i<count;i++)
                        write(bank*22+i+1,json.substring(i*5500,Math.min(json.length(),i*5500+5500)),key);
                    header="C2:"+bank+":"+count+":"+key;
                }
                version=write(0,header,circle);
            }
            check();store.put(slot,String.valueOf(version));active=true;otherDevice=false;
        }else if(!active&&permission!=null)store.put(slot,null);
        String mate="owner".equals(role)?"mate":"owner";
        return new Result(space,snapshot(root(mate),mate),active,otherDevice);
    }
}
