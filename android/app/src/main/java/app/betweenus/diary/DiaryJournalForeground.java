package app.betweenus.diary;

import android.content.Context;
import org.json.JSONObject;
import org.json.JSONArray;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.BooleanSupplier;

final class DiaryJournalForeground {
    static String agreement(String u,String s){return JournalBinding.agreement(u,s);}
    static final class Result {
        final DiaryStore mirror; final String status; final boolean detached, more;
        Result(DiaryStore d,String text,boolean gone){this(d,text,gone,false);}
        Result(DiaryStore d,String text,boolean gone,boolean more){mirror=d;status=text;detached=gone;this.more=more;}
    }
    private final Context app;
    private final BooleanSupplier running;
    private final SharedSecureStore vault;
    private final JournalBinding binding;
    private String user,token,space,circle;
    private String retainedScope="";
    private long cursor;
    private final Map<String,DiaryJournalInbox.Entry> inbox=new TreeMap<>();
    private final DiaryJournalMediaMemo mediaMemo=new DiaryJournalMediaMemo();
    private String receivingScope;
    DiaryJournalForeground(Context app,BooleanSupplier running){
        this.app=app.getApplicationContext();this.running=running;
        vault=new SharedSecureStore(this.app);
        binding=new JournalBinding(vault::get,vault::put,ReminderReceiver.class);
    }
    private static IOException stale(){return new IOException("同步已暂停。原手帐没有改动。");}
    // /me can reconcile a pending join before a circle or agreement exists.
    // Check again after anonymous probing, immediately before each HTTP attempt.
    private void activeAccount()throws Exception {
        if(!running.getAsBoolean()||(!binding.enabled(user)&&vault.get(JournalBinding.pending(user))==null))throw stale();
        binding.current(user,token);
        if(!running.getAsBoolean())throw stale();
    }
    private void active()throws Exception {
        if(!running.getAsBoolean())throw stale();
        String raw=vault.get("last_session");
        if(raw==null)throw stale();
        JSONObject current=new JSONObject(raw);
        if(!user.equals(current.optString("name"))||!token.equals(current.optString("token"))||
            !circle.equals(vault.get("circle:"+user+":"+space))||
            !binding.accepted(user,space)||!running.getAsBoolean())throw stale();
    }
    private JSONObject verify(JSONObject response)throws Exception {
        if(!space.equals(response.opt("space")) || !(response.opt("consented") instanceof Boolean)||
            !(response.opt("ready") instanceof Boolean)||!(response.opt("imported") instanceof Boolean)||!(response.opt("live") instanceof Boolean))throw stale();
        active();return response;
    }
    Result step(String requested,String requestedAccount)throws Exception {
        if(!running.getAsBoolean())throw stale();
        String saved=vault.get("last_session");
        if(saved==null){ReminderReceiver.detach(app,null,true);return detached("");}
        JSONObject localSession=new JSONObject(saved);
        user=SharedCipher.username(localSession.getString("name"));token=SharedCipher.key(localSession.getString("token"));
        if(!binding.enabled(user)&&vault.get(JournalBinding.pending(user))==null){ReminderReceiver.detach(app,null,true);return detached("");}
        JSONObject pair;
        try{pair=SyncPilot.sharedCall("me",null,token,this::activeAccount);}
        catch(SyncPilot.Problem p){
            if(p.endsJournalSession()){
                if(!running.getAsBoolean())throw stale();
                synchronized(ReminderReceiver.class){
                    binding.current(user,token);
                    ReminderReceiver.detach(app,user,false);
                }
                if("login_required".equals(p.code))return detached("登录已失效，请重新登录。");
            }
            throw p;
        }
        if(!running.getAsBoolean())throw stale();
        space=pair.optString("space","");
        if(!(pair.opt("bound") instanceof Boolean)){ReminderReceiver.detach(app,user,false);throw stale();}
        binding.observe(user,token,pair);
        if(!pair.optBoolean("bound")){ReminderReceiver.detach(app,null,true);return detached("");}
        if(!SharedCipher.isID(space)){ReminderReceiver.detach(app,user,false);throw stale();}
        ReminderReceiver.confirmPair(app,user,space);
        circle=vault.get("circle:"+user+":"+space);
        if(circle==null){ReminderReceiver.detach(app,user,false);return detached("请先恢复共同空间密钥。");}
        SharedCipher.key(circle);
        if(!binding.accepted(user,space)){ReminderReceiver.detach(app,user,false);return detached("");}
        active();
        if(!retainedScope.equals(user+":"+space+":"+circle)){retainedScope=user+":"+space+":"+circle;inbox.clear();mediaMemo.clear();cursor=0;}
        if(requested!=null){
            if(!requested.equals(space)||!user.equals(requestedAccount))throw new IOException("绑定已变化，没有覆盖本机记录。");
            if(!retainedScope.equals(receivingScope)){
                inbox.clear();cursor=0;receivingScope=retainedScope;
            }
            try{
                Result result=receiveFromStart();
                if(result.mirror!=null)receivingScope=null;
                return result;
            }catch(Exception failed){
                receivingScope=null;inbox.clear();cursor=0;throw failed;
            }
        }
        if(receivingScope!=null){receivingScope=null;inbox.clear();cursor=0;}
        JSONObject state=verify(SyncPilot.journalStatus(token,this::active));
        if(!state.getBoolean("consented"))state=verify(SyncPilot.journalConsent(token,space,this::active));
        if(!state.getBoolean("ready")){ReminderReceiver.detach(app,user,false);return new Result(null,"正在等另一半确认共享历史。",false);}
        if(!state.getBoolean("imported")){
            if(!seed())return new Result(null,"正在同步你的历史记录和照片；已完成的部分会自动续上。",false,true);
            active();state=verify(SyncPilot.journalFinishImport(token,space,this::active));
            if(!state.getBoolean("imported"))throw stale();
        }
        if(!state.getBoolean("live")){ReminderReceiver.detach(app,user,false);return new Result(null,"你的历史已上传，正在等另一半完成。",false);}
        DiaryStore mirror=new DiaryStore(app,user,space);
        DiaryStore.MirrorRead prior=mirror.readMirror();
        if(prior.checkpoint==null&&!"empty".equals(prior.stamp))throw new IOException("共同手帐已有本机记录，本次没有覆盖。");
        if(!loadPages(8))return new Result(null,"正在下载并核对共同手帐…",false,true);
        return reconcile(mirror,prior);
    }
    private Result detached(String status){
        retainedScope="";inbox.clear();mediaMemo.clear();cursor=0;circle=null;token=null;
        return new Result(null,status,true);
    }
    private Result receiveFromStart()throws Exception {
        JSONObject status=verify(SyncPilot.journalStatus(token,this::active));
        if(!status.getBoolean("live")){ReminderReceiver.detach(app,user,false);throw new IOException("双方完成首次同步后，才能从头接收。");}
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
                if(seed==null||!(seed.startsWith(fingerprint(old)+":")||seed.startsWith("topo:"+fingerprint(old)+":")))throw pending;
            }
        }
        if(!loadPages(8))return new Result(null,"正在从头下载并核对云端记录。",false,true);
        Map<String,String> digests=new HashMap<>();
        for(DiaryJournalProjection.Row row:local.rows.values())
            digests.put(DiaryJournalCipher.identity(circle,row.collection,row.stable),DiaryJournalDelta.digest(row));
        Map<String,Integer> revisions=new HashMap<>();
        for(DiaryJournalInbox.Entry row:inbox.values())if(!"media".equals(row.collection))revisions.put(row.id,row.version);
        if(previous.checkpoint!=null&&previous.checkpoint.optLong("cursor",-1)>cursor)throw stale();
        DiaryJournalDelta.ReceiveGate allowed=DiaryJournalDelta.receiveGate(
            bases(previous,new DiaryJournalOutbox(new File(app.getNoBackupFilesDir(),"journal-live"),user,space)),digests,revisions);
        if(allowed==DiaryJournalDelta.ReceiveGate.INCOMPLETE)throw new IOException("云端记录不完整，没有覆盖本机记录。");
        if(allowed!=DiaryJournalDelta.ReceiveGate.ALLOW)throw pending;
        return install(mirror,previous,true,Collections.emptyMap(),new JSONObject());
    }
    private boolean loadPages(int limit)throws Exception {
        for(int index=0;index<limit;index++){
            active();
            DiaryJournalInbox.Page page=DiaryJournalInbox.read(SyncPilot.journalPull(token,space,cursor,this::active),space,circle,cursor,inbox);
            active();
            for(DiaryJournalInbox.Entry row:page.entries)inbox.put(row.id,row);
            cursor=page.cursor;
            if(inbox.size()>8192)throw stale();
            if(!page.more)return true;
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
        try{return SyncPilot.journalPush(token,space,op.getString("id"),op.getInt("base"),op.getString("cipher"),false,this::active);}
        catch(SyncPilot.Problem problem){
            if(!"edit_conflict".equals(problem.code))throw problem;
            if(!loadPages(8))throw new IOException("正在核对之前发送的记录。本机已保留。");
            String id=op.getString("id");
            DiaryJournalInbox.Entry e=inbox.get(id);
            JSONObject expected=new JSONObject(DiaryJournalCipher.open(circle,space,id,1,op.getString("cipher")));
            if(e!=null&&!e.deleted&&e.version==1){
                if("profile".equals(e.collection))return DiaryModel.object("id",id,"version",1,"seq",e.seq);
                DiaryJournalProjection.Row local=new DiaryJournalProjection.Row(expected.getString("collection"),e.stable,expected.getJSONObject("value"));
                if(Objects.equals(DiaryJournalDelta.digest(local),DiaryJournalDelta.digest(new DiaryJournalProjection.Row(e.collection,e.stable,e.value))))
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
        if(before!=null&&before.version>op.getInt("base"))throw new ChangedRemote();
        try{return SyncPilot.journalPush(token,space,id,op.getInt("base"),op.getString("cipher"),op.getBoolean("deleted"),this::active);}
        catch(SyncPilot.Problem problem){
            if(!"edit_conflict".equals(problem.code))throw problem;
            if(!loadPages(8))throw new IOException("正在核对上次发送的改动，本机记录已保留。");
            active();
            proof=DiaryJournalSender.acknowledgedInInbox(space,circle,op,inbox.get(id));
            if(proof==null)throw new ChangedRemote();
            return proof;
        }
    }
    private static final class ChangedRemote extends IOException {}
    private static List<DiaryJournalProjection.Row> ordered(Collection<DiaryJournalProjection.Row> rows){
        List<DiaryJournalProjection.Row> list=new ArrayList<>(rows);
        list.sort(Comparator.comparingInt((DiaryJournalProjection.Row row)->DiaryJournalDelta.sendOrder(row,false))
            .thenComparing(row->row.collection).thenComparing(row->row.stable));
        return list;
    }
    private boolean seed()throws Exception {
        active();
        DiaryStore source=new DiaryStore(app);
        DiaryJournalProjection.Projection projection=DiaryJournalProjection.collect(source.load());
        String fingerprint=fingerprint(projection), name="journal-seed:"+user+":"+space;
        String prior=vault.get(name);int position=0;boolean topological=prior==null||prior.startsWith("topo:");
        if(prior!=null){
            String[] parts=(topological?prior.substring(5):prior).split(":",-1);
            if(parts.length!=2||!parts[0].equals(fingerprint)||!parts[1].matches("0|[1-9][0-9]{0,4}"))
                throw new IOException("首次同步期间原手帐又有修改，没有覆盖任何记录。");
            position=Integer.parseInt(parts[1]);
        }else{active();vault.put(name,"topo:"+fingerprint+":0");}
        String seedBasis=(topological?"topo:":"")+fingerprint;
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
                active();vault.put(name,seedBasis+":"+offset);sent++;
            }
        }
        for(DiaryJournalProjection.Row packet:topological?ordered(projection.rows.values()):projection.rows.values()){
            if(offset++<position)continue;
            if(sent>=budget)return false;
            active();sender.enqueue(packet,0,false);
            if(sender.flush(1)!=1)throw stale();
            active();vault.put(name,seedBasis+":"+offset);sent++;
        }
        if(offset<position||!outbox.pending().isEmpty()||!fingerprint.equals(fingerprint(DiaryJournalProjection.collect(source.load()))))throw stale();
        return true;
    }

    private JSONObject bases(DiaryStore.MirrorRead prior,DiaryJournalOutbox queue)throws Exception {
        JSONObject old=prior.checkpoint==null?new JSONObject():prior.checkpoint.optJSONObject("records");
        if(old==null)throw stale();
        JSONObject applied=new JSONObject(old.toString());
        for(JSONObject accepted:queue.accepted().values()){
            JSONObject clear=DiaryJournalSender.clearOperation(space,circle,accepted);
            if("media".equals(clear.getString("collection")))continue;
            String key=accepted.getString("id");
            int version=accepted.getInt("base")+1;
            JSONObject current=applied.optJSONObject(key);
            if(current!=null&&current.getInt("version")>=version)continue;
            DiaryJournalInbox.Entry verified=inbox.get(key);
            if(verified==null||verified.version<version)throw stale();
            JSONObject exact=DiaryModel.object("version",version);
            // JSON null (not a missing key) represents accepted removal or a cleared profile.
            String digest=DiaryJournalSender.operationDigest(space,circle,accepted);
            exact.put("digest",digest==null?JSONObject.NULL:digest);
            applied.put(key,exact);
        }
        return applied;
    }
    private static String nullableDigest(JSONObject record)throws Exception {
        return record==null||record.isNull("digest")?null:record.getString("digest");
    }
    private DiaryJournalProjection.Row removal(DiaryJournalInbox.Entry remote){
        return new DiaryJournalProjection.Row(remote.collection,remote.stable,DiaryModel.object("id",remote.stable));
    }
    private static void referencedPhotos(DiaryJournalProjection.Row row,Set<String> names)throws Exception{
        if("profile".equals(row.collection)){
            for(String key:new String[]{"firstPhoto","secondPhoto"})if(row.value.has(key))names.add(row.value.getString(key));
        }
        JSONArray photos=row.value.optJSONArray("photos");
        if(photos!=null)for(int index=0;index<photos.length();index++)names.add(photos.getString(index));
    }
    private void refreshPending(DiaryJournalOutbox queue,DiaryJournalSender sender,DiaryJournalProjection.Projection local,
        Map<String,DiaryJournalProjection.Row> locals)throws Exception {
        for(DiaryJournalOutbox.Superseded previous:queue.superseded()){
            active();
            JSONObject queued=previous.operation;
            DiaryJournalInbox.Entry remote=inbox.get(queued.getString("id"));
            if(remote==null||remote.version<=queued.getInt("base"))continue;
            boolean accepted=!privateUpload(queued,local)&&DiaryJournalSender.acknowledgedInInbox(space,circle,queued,remote)!=null;
            queue.finishSuperseded(previous,accepted);
        }
        for(JSONObject queued:queue.pending().values()){
            active();
            if(privateUpload(queued,local)){queue.quarantine(queued);continue;}
            String key=queued.getString("id");int base=queued.getInt("base");
            DiaryJournalInbox.Entry remote=inbox.get(key);
            JSONObject proof=DiaryJournalSender.acknowledgedInInbox(space,circle,queued,remote);
            if(proof!=null){if(!sender.confirm(queued,proof))throw stale();continue;}
            int revision=remote==null?0:remote.version;
            if(revision<base)throw stale();
            if(revision>base){
                // This packet can no longer be applied. Keep its sealed bytes, never force it over the peer.
                queue.quarantine(queued);continue;
            }
            JSONObject clear=DiaryJournalSender.clearOperation(space,circle,queued);
            if("media".equals(clear.getString("collection")))continue;
            DiaryJournalProjection.Row current=locals.get(key);
            if("profile".equals(clear.getString("collection"))&&current==null&&base>0)current=DiaryJournalDelta.emptyProfile();
            String actual=current==null?null:DiaryJournalDelta.digest(current);
            String cloud=remote==null||remote.deleted?null:DiaryJournalDelta.digest(remote.record());
            boolean deleted=current==null;
            if(Objects.equals(actual,cloud))sender.replaceUnaccepted(queued,null,false,revision);
            else if(deleted!=queued.getBoolean("deleted")||
                !Objects.equals(actual,DiaryJournalSender.operationDigest(space,circle,queued)))
                sender.replaceUnaccepted(queued,deleted?removal(remote):current,deleted,revision);
        }
    }

    /** Compares each row independently, preserving unsolved rows on this device. */
    private Result reconcile(DiaryStore mirror,DiaryStore.MirrorRead prior)throws Exception {
        active();
        DiaryJournalProjection.Projection local=DiaryJournalProjection.collect(prior.model);
        Map<String,DiaryJournalProjection.Row> localRows=new TreeMap<>();
        for(DiaryJournalProjection.Row row:local.rows.values())localRows.put(DiaryJournalCipher.identity(circle,row.collection,row.stable),row);
        DiaryJournalOutbox queue=new DiaryJournalOutbox(new File(app.getNoBackupFilesDir(),"journal-live"),user,space);
        DiaryJournalSender sender=new DiaryJournalSender(space,circle,queue,op->pushLive(op,local),running,true);
        refreshPending(queue,sender,local,localRows);
        JSONObject applied=bases(prior,queue);
        Set<String> keys=new TreeSet<>(inbox.keySet());keys.addAll(localRows.keySet());
        for(Iterator<?> i=applied.keys();i.hasNext();)keys.add((String)i.next());
        List<DiaryJournalProjection.Row> pendingRows=new ArrayList<>();
        List<DiaryJournalInbox.Entry> removals=new ArrayList<>();
        Set<String> stageNewPhotoIDs=new TreeSet<>();
        Map<String,DiaryJournalProjection.Row> conflicts=new HashMap<>();
        for(String key:keys){
            DiaryJournalInbox.Entry remote=inbox.get(key);
            if(remote!=null&&("media".equals(remote.collection)||DiaryJournalProjection.privateGift(remote.collection,remote.value)))continue;
            DiaryJournalProjection.Row mine=localRows.get(key);
            JSONObject former=applied.optJSONObject(key);
            int baseVersion=former==null?0:former.getInt("version");
            String basis=nullableDigest(former);
            int cloud=remote==null?0:remote.version;
            String digest=mine==null?null:DiaryJournalDelta.digest(mine);
            boolean equals=mine==null?(remote==null||remote.deleted||"profile".equals(remote.collection)&&DiaryJournalDelta.blankProfile(remote.value)):
                (remote!=null&&!remote.deleted&&Objects.equals(digest,DiaryJournalDelta.digest(remote.record())));
            DiaryJournalDelta.Next plan=DiaryJournalDelta.plan(baseVersion,basis,cloud,remote!=null&&remote.deleted,digest,equals);
            if(plan==DiaryJournalDelta.Next.CONFLICT){conflicts.put(key,mine);continue;}
            if(plan==DiaryJournalDelta.Next.PUSH){pendingRows.add(mine);referencedPhotos(mine,stageNewPhotoIDs);}
            if(plan==DiaryJournalDelta.Next.DELETE){
                if(remote==null||remote.deleted)throw stale();
                if("profile".equals(remote.collection))pendingRows.add(DiaryJournalDelta.emptyProfile());
                else removals.add(remote);
            }
        }
        // If a parent deletion is unsafe, hold its entire mixed local/cloud component.
        // Recheck after each expansion: an intended child deletion can itself become blocked.
        boolean expanded;
        do{
            if(!conflicts.isEmpty()){
                expandConflictComponent(conflicts,localRows);
                pendingRows.removeIf(row->conflictRow(conflicts,row));
                removals.removeIf(row->conflicts.containsKey(row.id));
            }
            removals.sort(Comparator.comparingInt((DiaryJournalInbox.Entry e)->DiaryJournalDelta.sendOrder(removal(e),true))
                .thenComparing(e->e.collection).thenComparing(e->e.stable));
            Set<String> deleting=new HashSet<>();
            expanded=false;
            for(DiaryJournalInbox.Entry row:removals){
                if(DiaryJournalRelations.wouldOrphan(row,inbox.values(),deleting,conflicts,pendingRows)){
                    conflicts.put(row.id,localRows.get(row.id));
                    expanded=true;
                }else deleting.add(row.id);
            }
        }while(expanded);
        stageNewPhotoIDs.clear();
        for(DiaryJournalProjection.Row row:pendingRows)referencedPhotos(row,stageNewPhotoIDs);
        try {
            int sent=0;
            // Upload dependent photos, then parent records, then entries using those parents.
            for(String id:stageNewPhotoIDs){
                String stored=local.photos.get(id);
                DiaryJournalMediaMemo.Stamp stamp=photoStamp(mirror,stored);
                DiaryJournalMediaMemo.Check cached=mediaMemo.check(id,stored,stamp,inbox::get);
                if(cached==DiaryJournalMediaMemo.Check.COMPLETE)continue;
                if(cached==DiaryJournalMediaMemo.Check.CONFLICT)throw mediaConflict();
                byte[] bytes=mirror.syncPhoto(stored);
                Map<String,String> expected=new LinkedHashMap<>();
                List<DiaryJournalProjection.Row> pieces=new ArrayList<>();
                try{
                    DiaryJournalProjection.photoRows(id,bytes,piece->{
                        String key=DiaryJournalCipher.identity(circle,piece.collection,piece.stable);
                        pieces.add(piece);expected.put(key,DiaryJournalDelta.digest(piece));
                    });
                }finally{Arrays.fill(bytes,(byte)0);}
                DiaryJournalMediaMemo.Stamp after=photoStamp(mirror,stored);
                mediaMemo.remember(id,stored,stamp,after,expected);
                Iterator<Map.Entry<String,String>> checked=expected.entrySet().iterator();
                for(DiaryJournalProjection.Row piece:pieces){
                    Map.Entry<String,String> description=checked.next();
                    DiaryJournalInbox.Entry previous=inbox.get(description.getKey());
                    if(previous!=null){
                        if(!mediaMemo.matches(previous,description.getValue()))throw mediaConflict();
                        continue;
                    }
                    if(sent==8)return workRemaining("正在同步新的照片。");
                    send(sender,queue,piece,0,false);sent++;
                }
            }
            for(DiaryJournalProjection.Row row:ordered(pendingRows)){
                if(sent==8)break;
                DiaryJournalInbox.Entry known=inbox.get(DiaryJournalCipher.identity(circle,row.collection,row.stable));
                send(sender,queue,row,known==null?0:known.version,false);sent++;
            }
            removals.sort(Comparator.comparingInt((DiaryJournalInbox.Entry e)->DiaryJournalDelta.sendOrder(removal(e),true))
                .thenComparing(e->e.collection).thenComparing(e->e.stable));
            Set<String> deletedThisBatch=new HashSet<>();
            for(DiaryJournalInbox.Entry gone:removals){
                if(sent==8)break;
                // Do not assume an unsent child deletion has already succeeded.
                if(DiaryJournalRelations.wouldOrphan(gone,inbox.values(),deletedThisBatch,conflicts,pendingRows)){
                    return workRemaining("云端有新改动，正在核对版本。");
                }
                send(sender,queue,removal(gone),gone.version,true);sent++;deletedThisBatch.add(gone.id);
            }
            if(sent>0)return workRemaining("正在发送共同手帐里的改动。");
        }catch(ChangedRemote moved){
            return workRemaining("云端有新改动，正在核对版本。");
        }
        if(DiaryJournalDelta.checkpointCurrent(prior.checkpoint,cursor,inbox.values(),conflicts.keySet())){
            queue.pruneAccepted(prior.checkpoint.getJSONObject("records"));
            active();mirror.activateReminders(token,circle);
            return new Result(mirror,conflicts.isEmpty()?"共同手帐已同步。":conflictNotice(),false);
        }
        Result result=install(mirror,prior,false,conflicts,applied);
        queue.pruneAccepted(mirror.readMirror().checkpoint.getJSONObject("records"));
        return result;
    }
    private boolean conflictRow(Map<String,DiaryJournalProjection.Row> conflicts,DiaryJournalProjection.Row check){
        for(DiaryJournalProjection.Row row:conflicts.values())
            if(row!=null&&row.collection.equals(check.collection)&&row.stable.equals(check.stable))return true;
        return false;
    }
    private void expandConflictComponent(Map<String,DiaryJournalProjection.Row> frozen,Map<String,DiaryJournalProjection.Row> local)throws Exception{
        Map<String,Set<String>> edges=new HashMap<>();
        Map<String,String> places=new HashMap<>(),dates=new HashMap<>();
        Map<List<String>,String> placeGroup=new HashMap<>();
        for(Map.Entry<String,DiaryJournalProjection.Row> item:local.entrySet()){
            DiaryJournalProjection.Row row=item.getValue();
            rememberVertex(places,dates,placeGroup,edges,item.getKey(),row);
        }
        for(DiaryJournalInbox.Entry row:inbox.values()){
            if(row.deleted||"media".equals(row.collection)||DiaryJournalProjection.privateGift(row.collection,row.value))continue;
            rememberVertex(places,dates,placeGroup,edges,row.id,row.record());
        }
        for(Map.Entry<String,DiaryJournalProjection.Row> item:local.entrySet())
            relate(edges,places,dates,item.getKey(),item.getValue().value);
        for(DiaryJournalInbox.Entry row:inbox.values())
            if(!row.deleted&&!"media".equals(row.collection)&&!DiaryJournalProjection.privateGift(row.collection,row.value))relate(edges,places,dates,row.id,row.value);
        ArrayDeque<String> work=new ArrayDeque<>(frozen.keySet());
        while(!work.isEmpty()){
            for(String next:edges.getOrDefault(work.remove(),Collections.emptySet())){
                if(!frozen.containsKey(next)){frozen.put(next,local.get(next));work.add(next);}
            }
        }
    }
    private static void rememberVertex(Map<String,String> places,Map<String,String> dates,Map<List<String>,String> groups,
        Map<String,Set<String>> edges,String key,DiaryJournalProjection.Row row){
        if("dates".equals(row.collection))dates.put(row.stable,key);
        if(!"places".equals(row.collection))return;
        places.put(row.stable,key);
        String primary=groups.putIfAbsent(DiaryJournalProjection.placeKey(row.value),key);
        if(primary!=null)edge(edges,key,primary);
    }
    private static void relate(Map<String,Set<String>> edges,Map<String,String> places,Map<String,String> dates,String key,JSONObject value){
        edge(edges,key,places.get(value.optString("place")));
        edge(edges,key,dates.get(value.optString("dateLink")));
        edge(edges,key,dates.get(value.optString("dateID")));
    }
    private static void edge(Map<String,Set<String>> edges,String left,String right){
        if(right==null||left.equals(right))return;
        edges.computeIfAbsent(left,k->new HashSet<>()).add(right);
        edges.computeIfAbsent(right,k->new HashSet<>()).add(left);
    }
    private static IOException mediaConflict(){return new IOException("照片编号冲突，未覆盖旧照片。");}
    private static DiaryJournalMediaMemo.Stamp photoStamp(DiaryStore store,String id){
        try{return DiaryJournalMediaMemo.Stamp.from(store.syncPhotoStamp(id));}
        catch(IOException|UnsupportedOperationException unavailable){return null;}
    }
    private void send(DiaryJournalSender sender,DiaryJournalOutbox queue,DiaryJournalProjection.Row row,int base,boolean deleted)throws Exception {
        active();
        String id=DiaryJournalCipher.identity(circle,row.collection,row.stable);
        if(queue.operation(id)==null)sender.enqueue(row,base,deleted);
        JSONObject packet=queue.operation(id);
        if(packet==null||packet.getInt("base")!=base||packet.getBoolean("deleted")!=deleted)throw stale();
        sender.sendOne(packet);
    }
    private static Result workRemaining(String text){return new Result(null,text,false,true);}
    private static String conflictNotice(){return "有记录在两部手机上同时修改。双方版本均保留，其他记录继续同步。";}
    private Result install(DiaryStore mirror,DiaryStore.MirrorRead prior,boolean rebuild,
        Map<String,DiaryJournalProjection.Row> conflicts,JSONObject applied)throws Exception {
        List<DiaryJournalProjection.Row> records=new ArrayList<>();
        Map<String,List<DiaryJournalInbox.Entry>> chunks=new HashMap<>();
        for(DiaryJournalInbox.Entry row:inbox.values())if(!row.deleted){
            if("media".equals(row.collection))chunks.computeIfAbsent(row.value.getString("id"),k->new ArrayList<>()).add(row);
            else if(!conflicts.containsKey(row.id))records.add(row.record());
        }
        for(DiaryJournalProjection.Row row:conflicts.values())if(row!=null)records.add(row);
        Set<String> available=new HashSet<>(chunks.keySet());
        // A legacy capsule can have local-only photos in this mirror. The other
        // device cannot supply their chunks, and must never be asked to do so.
        Set<String> privatePhotos=DiaryJournalProjection.capsulePhotos(prior.model);
        available.addAll(privatePhotos);
        if(rebuild||!conflicts.isEmpty())available.addAll(prior.model.usedMedia());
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
            if(conflicts.containsKey(row.id)){JSONObject base=applied.optJSONObject(row.id);if(base!=null)revisions.put(row.id,base);continue;}
            JSONObject rec=DiaryModel.object("version",row.version);
            DiaryModel.put(rec,"digest",digests.get(row.id));revisions.put(row.id,rec);
        }
        JSONObject next=DiaryModel.object("schema",4,"cursor",cursor,"records",revisions);
        File scratch=Files.createTempDirectory(app.getNoBackupFilesDir().toPath(),"journal-sync-").toFile();
        Map<String,File> incoming=new HashMap<>();
        try{
            for(String addressed:candidate.usedMedia()){
                active();
                if(privatePhotos.contains(addressed)&&!normalized.photos.containsKey(DiaryJournalProjection.id(addressed)))continue;
                List<DiaryJournalInbox.Entry> parts=chunks.get(DiaryJournalProjection.id(addressed));
                if(parts==null){
                    if((!conflicts.isEmpty()||rebuild&&!normalized.photos.containsKey(DiaryJournalProjection.id(addressed)))&&prior.model.usedMedia().contains(addressed))continue;
                    throw new IOException("正在等另一端发齐照片，没有覆盖本机数据。");
                }
                File staged=new File(scratch,addressed+".jpg");incoming.put(addressed,staged);
                try(OutputStream out=new FileOutputStream(staged)){DiaryJournalInbox.writePhoto(DiaryJournalProjection.id(addressed),parts,out);}
            }
            active();JSONObject status=verify(SyncPilot.journalStatus(token,this::active));
            if(!status.getBoolean("live")){ReminderReceiver.detach(app,user,false);throw stale();}
            mirror.installMirror(candidate,incoming,prior.stamp,next);
        }finally{
            for(File file:incoming.values())file.delete();scratch.delete();
        }
        active();mirror.activateReminders(token,circle);
        return new Result(mirror,rebuild?"已从头接收云端记录。":conflicts.isEmpty()?"共同手帐已同步。":conflictNotice(),false);
    }
}
