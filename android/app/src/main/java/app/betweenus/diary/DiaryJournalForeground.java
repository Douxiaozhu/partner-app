package app.betweenus.diary;

import android.content.Context;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.BooleanSupplier;

final class DiaryJournalForeground {
    static String agreement(String u,String s){return "journal-agree:"+u+":"+s;}
    static final class Result {
        final DiaryStore mirror; final String status; final boolean detached;
        Result(DiaryStore d,String text,boolean gone){mirror=d;status=text;detached=gone;}
    }
    private final Context app;
    private final BooleanSupplier running;
    private final SharedSecureStore vault;
    private String user,token,space,circle;
    private String retainedScope="";
    private long cursor;
    private final Map<String,DiaryJournalInbox.Entry> inbox=new TreeMap<>();
    private String receivingScope;
    private boolean complete;
    DiaryJournalForeground(Context app,BooleanSupplier running){this.app=app.getApplicationContext();this.running=running;vault=new SharedSecureStore(this.app);}
    private static IOException stale(){return new IOException("同步已暂停。原手帐没有改动。");}
    private void active()throws Exception {
        if(!running.getAsBoolean())throw stale();
        String raw=vault.get("last_session");
        if(raw==null)throw stale();
        JSONObject current=new JSONObject(raw);
        if(!user.equals(current.optString("name"))||!token.equals(current.optString("token"))||
            !"yes-v1".equals(vault.get(agreement(user,space))))throw stale();
    }
    private JSONObject verify(JSONObject response)throws Exception {
        if(!space.equals(response.opt("space")) || !(response.opt("consented") instanceof Boolean)||
            !(response.opt("ready") instanceof Boolean)||!(response.opt("imported") instanceof Boolean)||!(response.opt("live") instanceof Boolean))throw stale();
        active();return response;
    }
    Result step(String requested,String requestedAccount)throws Exception {
        if(!running.getAsBoolean())throw stale();
        String saved=vault.get("last_session");
        if(saved==null)return detached("");
        JSONObject localSession=new JSONObject(saved);
        user=SharedCipher.username(localSession.getString("name"));token=SharedCipher.key(localSession.getString("token"));
        if(!"yes-v1".equals(vault.get("journal-enabled:"+user)))return detached("");
        JSONObject pair;
        try{pair=SyncPilot.sharedCall("me",null,token);}
        catch(SyncPilot.Problem p){if(p.status==401)return detached("登录已失效，请重新登录。");throw p;}
        space=pair.optString("space","");
        if(!pair.optBoolean("bound")||!SharedCipher.isID(space))return detached("");
        circle=vault.get("circle:"+user+":"+space);
        if(circle==null)return detached("请先恢复共同空间密钥。");
        SharedCipher.key(circle);
        if(!"yes-v1".equals(vault.get(agreement(user,space))))return detached("");
        active();
        if(!retainedScope.equals(user+":"+space+":"+circle)){retainedScope=user+":"+space+":"+circle;inbox.clear();cursor=0;complete=false;}
        if(requested!=null){
            if(!requested.equals(space)||!user.equals(requestedAccount))throw new IOException("绑定已变化，没有覆盖本机记录。");
            if(!retainedScope.equals(receivingScope)){
                inbox.clear();cursor=0;complete=false;receivingScope=retainedScope;
            }
            try{
                Result result=receiveFromStart();
                if(result.mirror!=null)receivingScope=null;
                return result;
            }catch(Exception failed){
                receivingScope=null;inbox.clear();cursor=0;complete=false;throw failed;
            }
        }
        if(receivingScope!=null){receivingScope=null;inbox.clear();cursor=0;complete=false;}
        JSONObject state=verify(SyncPilot.journalStatus(token));
        if(!state.getBoolean("consented"))state=verify(SyncPilot.journalConsent(token,space));
        if(!state.getBoolean("ready"))return new Result(null,"正在等另一半确认共享历史。",false);
        if(!state.getBoolean("imported")){
            if(!seed())return new Result(null,"正在同步你的历史记录和照片；已完成的部分会自动续上。",false);
            active();state=verify(SyncPilot.journalFinishImport(token,space));
            if(!state.getBoolean("imported"))throw stale();
        }
        if(!state.getBoolean("live"))return new Result(null,"你的历史已上传，正在等另一半完成。",false);
        DiaryStore mirror=new DiaryStore(app,user,space);
        DiaryStore.MirrorRead prior=mirror.readMirror();
        if(prior.checkpoint==null&&!"empty".equals(prior.stamp))throw new IOException("共同手帐已有本机记录，本次没有覆盖。");
        if(!loadPages(8))return new Result(null,"正在下载并核对共同手帐…",false);
        return reconcile(mirror,prior);
    }
    private Result detached(String status){
        retainedScope="";inbox.clear();cursor=0;complete=false;circle=null;token=null;
        return new Result(null,status,true);
    }
    private Result receiveFromStart()throws Exception {
        JSONObject status=verify(SyncPilot.journalStatus(token));
        if(!status.getBoolean("live"))throw new IOException("双方完成首次同步后，才能从头接收。");
        DiaryStore mirror=new DiaryStore(app,user,space);
        DiaryStore.MirrorRead previous=mirror.readMirror();
        DiaryJournalProjection.Projection local=DiaryJournalProjection.collect(previous.model);
        IOException pending=new IOException("这台手机有未同步或未核对的改动，已停止重新接收。本机记录未被覆盖。");
        for(String group:new String[]{"journal-live","journal-bootstrap"}){
            DiaryJournalOutbox outbox=new DiaryJournalOutbox(new File(app.getNoBackupFilesDir(),group),user,space);
            if(!outbox.pending().isEmpty())throw pending;
        }
        if(previous.checkpoint==null){
            if(!local.rows.isEmpty()||!local.photos.isEmpty())throw pending;
            DiaryJournalProjection.Projection old=DiaryJournalProjection.collect(new DiaryStore(app).load());
            if(!old.rows.isEmpty()||!old.photos.isEmpty()){
                String seed=vault.get("journal-seed:"+user+":"+space);
                if(seed==null||!seed.startsWith(fingerprint(old)+":"))throw pending;
            }
        }
        if(!loadPages(8))return new Result(null,"正在从头下载并核对云端记录。",false);
        Map<String,String> digests=new HashMap<>();
        for(DiaryJournalProjection.Row row:local.rows.values())
            digests.put(DiaryJournalCipher.identity(circle,row.collection,row.stable),DiaryJournalDelta.digest(row));
        Map<String,Integer> revisions=new HashMap<>();
        for(DiaryJournalInbox.Entry row:inbox.values())if(!"media".equals(row.collection))revisions.put(row.id,row.version);
        if(previous.checkpoint!=null&&previous.checkpoint.optLong("cursor",-1)>cursor)throw stale();
        DiaryJournalDelta.ReceiveGate allowed=DiaryJournalDelta.receiveGate(
            previous.checkpoint==null?new JSONObject():previous.checkpoint.optJSONObject("records"),digests,revisions);
        if(allowed==DiaryJournalDelta.ReceiveGate.INCOMPLETE)throw new IOException("云端记录不完整，没有覆盖本机记录。");
        if(allowed!=DiaryJournalDelta.ReceiveGate.ALLOW)throw pending;
        return install(mirror,previous,true);
    }
    private boolean loadPages(int limit)throws Exception {
        for(int index=0;index<limit;index++){
            active();
            DiaryJournalInbox.Page page=DiaryJournalInbox.read(SyncPilot.journalPull(token,space,cursor),space,circle,cursor,inbox);
            active();
            for(DiaryJournalInbox.Entry row:page.entries)inbox.put(row.id,row);
            cursor=page.cursor;complete=!page.more;
            if(inbox.size()>8192)throw stale();
            if(complete)return true;
        }
        return false;
    }
    private static String fingerprint(DiaryJournalProjection.Projection projection)throws Exception {
        MessageDigest d=MessageDigest.getInstance("SHA-256");
        for(DiaryJournalProjection.Row row:projection.rows.values()){
            d.update(DiaryJournalDelta.digest(row).getBytes(StandardCharsets.UTF_8));d.update((byte)0);
        }
        for(Map.Entry<String,String> p:projection.photos.entrySet()){
            d.update(p.getKey().getBytes(StandardCharsets.UTF_8));d.update((byte)0);
            d.update(p.getValue().getBytes(StandardCharsets.UTF_8));d.update((byte)0);
        }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(d.digest());
    }
    private boolean privateUpload(JSONObject op,DiaryJournalProjection.Projection safe)throws Exception {
        if(op.getBoolean("deleted"))return false;
        JSONObject packet=new JSONObject(DiaryJournalCipher.open(circle,space,op.getString("id"),
            op.getInt("base")+1,op.getString("cipher")));
        String table=packet.getString("collection");JSONObject value=packet.getJSONObject("value");
        return DiaryJournalProjection.privateGift(table,value)||
           ("media".equals(table)&&!safe.photos.containsKey(DiaryJournalProjection.id(value.opt("id"))));
    }
    private void guardUpload(JSONObject op,DiaryJournalProjection.Projection safe)throws Exception {
        if(privateUpload(op,safe))throw new IOException("已停止发送旧版私密资料。");
    }
    private JSONObject pushSeed(JSONObject op,DiaryJournalProjection.Projection safe)throws Exception {
        active();guardUpload(op,safe);
        try{return SyncPilot.journalPush(token,space,op.getString("id"),op.getInt("base"),op.getString("cipher"),false);}
        catch(SyncPilot.Problem problem){
            if(!"edit_conflict".equals(problem.code))throw problem;
            if(!loadPages(8))throw new IOException("正在核对之前发送的记录。本机已保留。");
            String id=op.getString("id");
            DiaryJournalInbox.Entry e=inbox.get(id);
            JSONObject expected=new JSONObject(DiaryJournalCipher.open(circle,space,id,1,op.getString("cipher")));
            if(e!=null&&!e.deleted&&e.version==1){
                if("profile".equals(e.collection))return DiaryModel.object("id",id,"version",1,"seq",e.seq);
                DiaryJournalProjection.Row local=new DiaryJournalProjection.Row(expected.getString("collection"),e.stable,expected.getJSONObject("value"));
                if(DiaryJournalDelta.digest(local).equals(DiaryJournalDelta.digest(new DiaryJournalProjection.Row(e.collection,e.stable,e.value))))
                    return DiaryModel.object("id",id,"version",1,"seq",e.seq);
            }
            throw new IOException("两边有同一条历史但内容不同。没有覆盖，请保留原手帐。");
        }
    }
    private JSONObject pushLive(JSONObject op,DiaryJournalProjection.Projection local)throws Exception {
        active();guardUpload(op,local);
        String id=op.getString("id");
        JSONObject proof=DiaryJournalSender.acknowledgedInInbox(space,circle,op,inbox.get(id));
        if(proof!=null)return proof;
        DiaryJournalInbox.Entry before=inbox.get(id);
        if(before!=null&&before.version>op.getInt("base"))throw unconfirmed();
        try{return SyncPilot.journalPush(token,space,id,op.getInt("base"),op.getString("cipher"),op.getBoolean("deleted"));}
        catch(SyncPilot.Problem problem){
            if(!"edit_conflict".equals(problem.code))throw problem;
            if(!loadPages(8))throw new IOException("正在核对上次发送的改动，本机记录已保留。");
            active();
            proof=DiaryJournalSender.acknowledgedInInbox(space,circle,op,inbox.get(id));
            if(proof==null)throw unconfirmed();
            return proof;
        }
    }
    private static IOException unconfirmed(){
        return new IOException("云端已有不同版本，未覆盖本机或对方的改动。");
    }
    private boolean seed()throws Exception {
        active();
        DiaryStore source=new DiaryStore(app);
        DiaryJournalProjection.Projection projection=DiaryJournalProjection.collect(source.load());
        String fingerprint=fingerprint(projection), name="journal-seed:"+user+":"+space;
        String prior=vault.get(name);int position=0;
        if(prior!=null){
            String[] parts=prior.split(":",-1);
            if(parts.length!=2||!parts[0].equals(fingerprint)||!parts[1].matches("0|[1-9][0-9]{0,4}"))
                throw new IOException("首次同步期间原手帐又有修改，没有覆盖任何记录。");
            position=Integer.parseInt(parts[1]);
        }else{active();vault.put(name,fingerprint+":0");}
        DiaryJournalOutbox outbox=new DiaryJournalOutbox(new File(app.getNoBackupFilesDir(),"journal-bootstrap"),user,space);
        DiaryJournalSender sender=new DiaryJournalSender(space,circle,outbox,op->pushSeed(op,projection),running);
        int offset=0,sent=0;final int budget=8;
        for(Map.Entry<String,String> photo:projection.photos.entrySet()){
            active();
            byte[] jpeg=source.syncPhoto(photo.getValue());
            int count=(jpeg.length+DiaryJournalProjection.CHUNK-1)/DiaryJournalProjection.CHUNK;
            if(offset+count<=position){offset+=count;continue;}
            for(int i=0;i<count;i++){
                if(offset++<position)continue;
                if(sent>=budget)return false;
                active();
                int start=i*DiaryJournalProjection.CHUNK;
                byte[] piece=Arrays.copyOfRange(jpeg,start,Math.min(jpeg.length,start+DiaryJournalProjection.CHUNK));
                DiaryJournalProjection.Row packet=new DiaryJournalProjection.Row("media",photo.getKey()+":"+i,
                    DiaryModel.object("id",photo.getKey(),"index",i,"count",count,"data",Base64.getEncoder().encodeToString(piece)));
                sender.enqueue(packet,0,false);
                if(sender.flush(1)!=1)throw stale();
                active();vault.put(name,fingerprint+":"+offset);sent++;
            }
        }
        for(DiaryJournalProjection.Row packet:projection.rows.values()){
            if(offset++<position)continue;
            if(sent>=budget)return false;
            active();sender.enqueue(packet,0,false);
            if(sender.flush(1)!=1)throw stale();
            active();vault.put(name,fingerprint+":"+offset);sent++;
        }
        if(offset<position||!outbox.pending().isEmpty()||!fingerprint.equals(fingerprint(DiaryJournalProjection.collect(source.load()))))throw stale();
        return true;
    }

    /** Builds a whole validated checkpoint; never writes partial graphs or drops local pending edits. */
    private Result reconcile(DiaryStore mirror,DiaryStore.MirrorRead prior)throws Exception {
        active();
        DiaryJournalProjection.Projection local=DiaryJournalProjection.collect(prior.model);
        Map<String,DiaryJournalProjection.Row> localRows=new TreeMap<>();
        for(DiaryJournalProjection.Row row:local.rows.values())localRows.put(DiaryJournalCipher.identity(circle,row.collection,row.stable),row);
        DiaryJournalOutbox queue=new DiaryJournalOutbox(new File(app.getNoBackupFilesDir(),"journal-live"),user,space);
        for(JSONObject queued:queue.pending().values()){
            active();
            if(privateUpload(queued,local))queue.quarantine(queued);
        }
        DiaryJournalSender sender=new DiaryJournalSender(space,circle,queue,op->pushLive(op,local),running);
        if(!queue.pending().isEmpty()){sender.flush(8);return new Result(null,"正在补传上次的改动。",false);}
        JSONObject applied=prior.checkpoint==null?new JSONObject():prior.checkpoint.optJSONObject("records");
        if(applied==null)throw stale();
        Set<String> keys=new TreeSet<>(inbox.keySet());keys.addAll(localRows.keySet());
        for(Iterator<?> i=applied.keys();i.hasNext();)keys.add((String)i.next());
        List<DiaryJournalProjection.Row> pendingRows=new ArrayList<>();
        List<DiaryJournalInbox.Entry> removals=new ArrayList<>();
        Set<String> stageNewPhotoIDs=new TreeSet<>();
        for(String key:keys){
            DiaryJournalInbox.Entry remote=inbox.get(key);
            if(remote!=null&&("media".equals(remote.collection)||DiaryJournalProjection.privateGift(remote.collection,remote.value)))continue;
            DiaryJournalProjection.Row mine=localRows.get(key);
            JSONObject former=applied.optJSONObject(key);
            int baseVersion=former==null?0:former.getInt("version");
            String basis=former==null||former.isNull("digest")?null:former.getString("digest");
            int cloud=remote==null?0:remote.version;
            String digest=mine==null?null:DiaryJournalDelta.digest(mine);
            boolean equals=mine==null?(remote==null||remote.deleted):(remote!=null&&!remote.deleted&&digest.equals(DiaryJournalDelta.digest(remote.record())));
            DiaryJournalDelta.Next plan=DiaryJournalDelta.plan(baseVersion,basis,cloud,remote!=null&&remote.deleted,digest,equals);
            if(plan==DiaryJournalDelta.Next.CONFLICT)throw new IOException("你和另一半改了同一条记录。两边的记录都保留，没有互相覆盖。");
            if(plan==DiaryJournalDelta.Next.PUSH){pendingRows.add(mine);stageNewPhotoIDs.addAll(local.photos.keySet());}
            if(plan==DiaryJournalDelta.Next.DELETE){
                if(remote==null||remote.deleted)throw stale();
                removals.add(remote);
            }
        }
        if(!pendingRows.isEmpty()||!removals.isEmpty()){
            int sent=0;
            // JPEG IDs are immutable. Send newly referenced bytes before sending metadata referring to them.
            for(String id:stageNewPhotoIDs){
                byte[] bytes=mirror.syncPhoto(local.photos.get(id));
                List<DiaryJournalProjection.Row> pieces=new ArrayList<>();
                DiaryJournalProjection.photoRows(id,bytes,pieces::add);
                for(DiaryJournalProjection.Row piece:pieces){
                    String rowID=DiaryJournalCipher.identity(circle,piece.collection,piece.stable);
                    DiaryJournalInbox.Entry previous=inbox.get(rowID);
                    if(previous!=null){
                        if(previous.deleted||!DiaryJournalDelta.digest(piece).equals(DiaryJournalDelta.digest(new DiaryJournalProjection.Row(previous.collection,previous.stable,previous.value))))
                            throw new IOException("照片编号冲突，未覆盖旧照片。");
                        continue;
                    }
                    if(sent==8)return new Result(null,"正在同步新的照片。",false);
                    active();sender.enqueue(piece,0,false);sender.flush(1);sent++;
                }
            }
            for(DiaryJournalProjection.Row row:pendingRows){
                if(sent==8)break;
                DiaryJournalInbox.Entry known=inbox.get(DiaryJournalCipher.identity(circle,row.collection,row.stable));
                active();sender.enqueue(row,known==null?0:known.version,false);sender.flush(1);sent++;
            }
            for(DiaryJournalInbox.Entry gone:removals){
                if(sent==8)break;
                active();sender.enqueue(gone.record(),gone.version,true);sender.flush(1);sent++;
            }
            return new Result(null,"正在发送共同手帐里的改动。",false);
        }
        if(prior.checkpoint!=null&&prior.checkpoint.optLong("cursor",-1)==cursor)
            return new Result(mirror,"共同手帐已同步。",false);
        return install(mirror,prior,false);
    }
    private Result install(DiaryStore mirror,DiaryStore.MirrorRead prior,boolean rebuild)throws Exception {
        List<DiaryJournalProjection.Row> records=new ArrayList<>();
        Map<String,List<DiaryJournalInbox.Entry>> chunks=new HashMap<>();
        for(DiaryJournalInbox.Entry row:inbox.values())if(!row.deleted){
            if("media".equals(row.collection))chunks.computeIfAbsent(row.value.getString("id"),k->new ArrayList<>()).add(row);
            else records.add(row.record());
        }
        Set<String> available=new HashSet<>(chunks.keySet());
        if(rebuild)available.addAll(prior.model.usedMedia());
        DiaryModel candidate=DiaryJournalProjection.candidate(records,prior.model,available);
        if(rebuild){
            for(JSONObject gift:prior.model.list("expensesV2"))
                if(DiaryJournalProjection.privateGift("expensesV2",gift))candidate.diary.getJSONArray("expensesV2").put(gift);
            for(String photo:candidate.usedMedia())DiaryModel.put(candidate.media,photo,photo);
            candidate.validateReferences();
        }
        DiaryJournalProjection.Projection normalized=DiaryJournalProjection.collect(candidate);
        JSONObject revisions=new JSONObject();
        Map<String,String> digests=new HashMap<>();
        for(DiaryJournalProjection.Row row:normalized.rows.values())
            digests.put(DiaryJournalCipher.identity(circle,row.collection,row.stable),DiaryJournalDelta.digest(row));
        for(DiaryJournalInbox.Entry row:inbox.values())if(!"media".equals(row.collection)){
            JSONObject rec=DiaryModel.object("version",row.version);
            DiaryModel.put(rec,"digest",digests.get(row.id));revisions.put(row.id,rec);
        }
        JSONObject next=DiaryModel.object("schema",4,"cursor",cursor,"records",revisions);
        File scratch=Files.createTempDirectory(app.getNoBackupFilesDir().toPath(),"journal-sync-").toFile();
        Map<String,File> incoming=new HashMap<>();
        try{
            for(String addressed:candidate.usedMedia()){
                active();
                List<DiaryJournalInbox.Entry> parts=chunks.get(DiaryJournalProjection.id(addressed));
                if(parts==null){
                    if(rebuild&&!normalized.photos.containsKey(DiaryJournalProjection.id(addressed))&&prior.model.usedMedia().contains(addressed))continue;
                    throw new IOException("正在等另一端发齐照片，没有覆盖本机数据。");
                }
                File staged=new File(scratch,addressed+".jpg");incoming.put(addressed,staged);
                try(OutputStream out=new FileOutputStream(staged)){DiaryJournalInbox.writePhoto(DiaryJournalProjection.id(addressed),parts,out);}
            }
            active();JSONObject status=verify(SyncPilot.journalStatus(token));
            if(!status.getBoolean("live"))throw stale();
            mirror.installMirror(candidate,incoming,prior.stamp,next);
        }finally{
            for(File file:incoming.values())file.delete();scratch.delete();
        }
        return new Result(mirror,rebuild?"已从头接收云端记录。":"共同手帐已同步。",false);
    }
}
