package app.betweenus.diary;

import java.io.*;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.*;
import org.json.JSONObject;

/** Account-only backup. The authenticated payload contains a bounded, versioned
 * track prefix, then the unchanged portable Android diary stream. No session
 * state, local device keys, or paired-journal metadata enters that stream. */
final class PrivateBackup {
    private PrivateBackup(){}
    private static final int MAGIC=0x50564201;
    static final int MAX_TRACKS=4096, MAX_POINTS=65536;
    static final class Tracks extends TreeMap<UUID,List<DateFootprintSampler.Point>> {}
    /** Main-thread scheduling. A new link can skip local debounce but never
     * a server rate limit, even if it arrives during the previous PUT. */
    static final class Schedule {
        private long earliest,limited;
        private boolean reconnected;
        void connected(){earliest=0;reconnected=true;}
        void begin(){reconnected=false;}
        void rateLimited(long now){limited=Math.max(limited,now+90_000L);}
        boolean throttled(long now){return now<limited;}
        long delay(long now,long requested){return Math.max(requested,Math.max(earliest,limited)-now);}
        boolean finish(long now,int result){
            if(result==429)rateLimited(now);
            earliest=reconnected?0:now+20_000L;
            return reconnected;
        }
    }
    static final class State {
        final String account,key;
        String grant,etag,stamp;
        long saved;
        boolean conflict;
        int issue;
        State(String account,String key)throws IOException{
            if(account==null||!account.matches("[1-9][0-9]{5,11}")||!validKey(key))throw new IOException("invalid backup scope");
            this.account=account;this.key=key;
        }
        static State read(String account,String text)throws Exception{
            if(text==null)return null;
            JSONObject data=new JSONObject(text);
            if(!account.equals(data.getString("account")))throw new IOException("wrong owner");
            State state=new State(account,data.getString("key"));
            if(data.has("grant"))state.grant=data.getString("grant");
            if(data.has("etag")){
                state.etag=data.getString("etag");
                state.stamp=data.getString("stamp");
                if(!PrivateBackupTransport.validETag(state.etag)||!validKey(state.stamp))throw new IOException("invalid revision");
                state.saved=data.getLong("saved");
            }
            state.conflict=data.optBoolean("conflict");state.issue=data.optInt("issue");
            return state;
        }
        String encode()throws Exception{
            return new JSONObject().put("account",account).put("key",key).put("grant",grant).put("etag",etag)
                .put("stamp",stamp).put("saved",saved).put("conflict",conflict).put("issue",issue).toString();
        }
        boolean active(String session){return grant!=null&&grant.equals(session);}
        boolean due(String session,String current){return active(session)&&!conflict&&current!=null&&!current.equals(stamp);}
        void accepted(String revision,String current,long time)throws IOException{
            if(!PrivateBackupTransport.validETag(revision)||!validKey(current))throw new IOException("invalid revision");
            etag=revision;stamp=current;conflict=false;saved=time;issue=0;
        }
    }
    static boolean validKey(String key){return key!=null&&key.matches("[0-9a-f]{64}");}
    private static String hex(byte[] bytes){
        StringBuilder text=new StringBuilder(bytes.length*2);
        for(byte b:bytes)text.append(Character.forDigit((b>>4)&15,16)).append(Character.forDigit(b&15,16));
        return text.toString();
    }
    static String generate(){
        byte[] random=new byte[32];
        try{new SecureRandom().nextBytes(random);return hex(random);}finally{Arrays.fill(random,(byte)0);}
    }
    static String vault(String key)throws Exception{
        if(!validKey(key))throw new IOException("invalid recovery key");
        byte[] raw=new byte[32];
        try{
            for(int i=0;i<raw.length;i++)raw[i]=(byte)Integer.parseInt(key.substring(i*2,i*2+2),16);
            return hex(MessageDigest.getInstance("SHA-256").digest(raw));
        }finally{Arrays.fill(raw,(byte)0);}
    }
    static class TooLarge extends IOException {}
    static OutputStream bounded(OutputStream out){
        return new FilterOutputStream(out){
            private int left=PrivateBackupTransport.MAX_BYTES;
            private void charge(int length)throws IOException{
                if(length>left)throw new TooLarge();
                if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
                left-=length;
            }
            @Override public void write(int b)throws IOException{charge(1);out.write(b);}
            @Override public void write(byte[] b,int off,int n)throws IOException{charge(n);out.write(b,off,n);}
        };
    }
    private static void verify(DateFootprintSampler.Point p,long previous)throws IOException{
        if(!ContactLocationWire.validFix(p.lat,p.lon,p.accuracy,p.measured)||p.measured<=previous)
            throw new IOException("invalid private point");
    }
    static void prefix(OutputStream stream,String account,Tracks tracks)throws IOException{
        if(tracks.size()>MAX_TRACKS)throw new TooLarge();
        DataOutputStream out=new DataOutputStream(stream);
        out.writeInt(MAGIC);out.writeUTF(account);out.writeInt(tracks.size());
        int total=0;
        for(Map.Entry<UUID,List<DateFootprintSampler.Point>> entry:tracks.entrySet()){
            UUID id=entry.getKey();out.writeLong(id.getMostSignificantBits());out.writeLong(id.getLeastSignificantBits());
            List<DateFootprintSampler.Point> points=entry.getValue();
            if(points.isEmpty()||points.size()>DateFootprintSampler.MAX_POINTS||
                (total+=points.size())>MAX_POINTS)throw new TooLarge();
            out.writeInt(points.size());
            long previous=0;
            for(DateFootprintSampler.Point point:points){
                verify(point,previous);previous=point.measured;
                out.writeDouble(point.lat);out.writeDouble(point.lon);out.writeDouble(point.accuracy);out.writeLong(point.measured);
            }
        }
    }
    static Tracks prefix(InputStream stream,String account)throws IOException{
        DataInputStream in=new DataInputStream(stream);
        if(in.readInt()!=MAGIC||!account.equals(in.readUTF()))throw new IOException("wrong owner or format");
        int count=in.readInt(),total=0;
        if(count<0||count>MAX_TRACKS)throw new IOException("invalid private tracks");
        Tracks tracks=new Tracks();
        for(int i=0;i<count;i++){
            UUID id=new UUID(in.readLong(),in.readLong());
            int n=in.readInt();
            if(tracks.containsKey(id)||n<=0||n>DateFootprintSampler.MAX_POINTS||(total+=n)>MAX_POINTS)
                throw new IOException("invalid private track");
            List<DateFootprintSampler.Point> points=new ArrayList<>();
            long previous=0;
            for(int j=0;j<n;j++){
                DateFootprintSampler.Point point=new DateFootprintSampler.Point(in.readDouble(),in.readDouble(),in.readDouble(),in.readLong());
                verify(point,previous);previous=point.measured;points.add(point);
            }
            tracks.put(id,points);
        }
        return tracks;
    }
    // Gallery files are immutable, keyed by the IDs in the atomically replaced metadata.
    static String stamp(File metadata,String account,Tracks tracks)throws Exception{
        return stamp(metadata,account,tracks,"");
    }
    static String stamp(File metadata,String account,Tracks tracks,String capsules)throws Exception{
        MessageDigest sha=MessageDigest.getInstance("SHA-256");
        prefix(new OutputStream(){
            @Override public void write(int b){sha.update((byte)b);}
            @Override public void write(byte[] data,int off,int n){sha.update(data,off,n);}
        },account,tracks);
        if(metadata.exists())try(InputStream in=new FileInputStream(metadata)){
            byte[] buffer=new byte[32768];
            int n;while((n=in.read(buffer))!=-1)sha.update(buffer,0,n);
        }
        if(!capsules.isEmpty()){
            sha.update((byte)0);
            sha.update(capsules.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        return hex(sha.digest());
    }
}
