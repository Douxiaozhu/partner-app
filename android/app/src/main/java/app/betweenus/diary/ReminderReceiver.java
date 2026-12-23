package app.betweenus.diary;

import android.Manifest;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.service.notification.StatusBarNotification;
import android.util.AtomicFile;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class ReminderReceiver extends BroadcastReceiver {
    private static final int TODO=ReminderQueue.TODO, EXPENSE=ReminderQueue.EXPENSE, ANNIVERSARY=ReminderQueue.ANNIVERSARY;
    private static final String OLD_TODO_CHANNEL="between_us_reminders";
    private static final String[] CHANNEL={"partner_todo_reminders_v2","partner_date_expenses","partner_anniversaries"};
    private static final String[] CHANNEL_LABEL={"待办提醒","约会开支提醒","纪念日提醒"};
    private static final String[] TICK={"app.betweenus.diary.REMINDER","app.betweenus.diary.DATE_EXPENSE_REMINDER","app.betweenus.diary.ANNIVERSARY_REMINDER"};
    private static final String[] PREF={"todo-reminder-delivered","expense-reminder-delivered","anniversary-reminder-delivered"};
    private static final int[] NOTICE={562,563,565};
    private static final int[] SUMMARY_NOTICE={567,-1,568};
    private static final String[] GROUP={"partner-todos",null,"partner-anniversaries"};
    private static final String EXPENSE_TAG="expense-reminder:";
    private static final long KEEP_SENT=48L*60*60*1000;
    private static final int INDEX_LIMIT=32*1024*1024;
    private static final ExecutorService BACKGROUND=Executors.newSingleThreadExecutor(r -> new Thread(r,"partner-reminder"));
    private static final String DELIVERY_PREFS="reminder_delivery", EXACT_KEY="exact_enabled";
    private static final int TEST_NOTICE=569;
    static final int REQUEST_PERMISSION=401;

    @Override public void onReceive(Context context,Intent call) {
        String action=call.getAction();
        if (!acceptedAction(action)) return;
        PendingResult work=goAsync();
        Context app=context.getApplicationContext();
        BACKGROUND.execute(() -> {
            try { process(app); }
            finally { work.finish(); }
        });
    }

    private static boolean acceptedAction(String action) {
        return Intent.ACTION_BOOT_COMPLETED.equals(action) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
            || Intent.ACTION_TIME_CHANGED.equals(action) || Intent.ACTION_TIMEZONE_CHANGED.equals(action)
            || (Build.VERSION.SDK_INT>=31 && AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED.equals(action))
            || TICK[TODO].equals(action) || TICK[EXPENSE].equals(action) || TICK[ANNIVERSARY].equals(action);
    }

    static void reschedule(Context context) {
        Context app=context.getApplicationContext();
        BACKGROUND.execute(() -> process(app));
    }

    /** Legacy call sites can request background reconciliation without reading or writing the diary on UI. */
    static void schedule(Context context,DiaryModel ignored) { reschedule(context); }

    static final String TAP_SCOPE="reminderDiary", TAP_CAPABILITY="reminderCapability", TAP_RECORD="reminderRecord";
    interface Snapshot { DiaryModel load() throws Exception; }
    private static final String SCOPE_PREFS="reminder_scope_v1";
    private static SharedPreferences selection(Context c){return c.getSharedPreferences(SCOPE_PREFS,Context.MODE_PRIVATE);}
    private static AtomicFile indexFile(DiaryStore source) {
        return new AtomicFile(new File(source.reminderBase().getParentFile(),ReminderIndex.FILE_NAME));
    }

    /** Caller holds storage IO. Background delivery checks the authorized store again before reading. */
    static synchronized void activate(Context c,DiaryStore source,Snapshot snapshot,String token,String circle)throws Exception{
        if(!source.isMirror()||token==null||circle==null)return;
        SharedSecureStore vault=new SharedSecureStore(c);
        String raw=vault.get("last_session");
        JSONObject session=raw==null?new JSONObject():new JSONObject(raw);
        String owner=source.reminderOwner(),space=source.reminderSpace();
        if(!owner.equals(session.optString("name"))||!token.equals(session.optString("token"))||
            !circle.equals(vault.get("circle:"+owner+":"+space))||
            !"yes-v1".equals(vault.get(DiaryJournalForeground.agreement(owner,space))))return;
        SharedPreferences prefs=selection(c);
        boolean changed=!source.reminderTag().equals(prefs.getString("tag",null))||active(c)==null;
        if(changed)clearAlarmsAndNotices(c);
        long now=System.currentTimeMillis();
        // A same-scope heartbeat does not continuously read or rewrite the unchanged index.
        if(!changed&&now-prefs.getLong("checked",0)<60_000)return;
        {
            if(!prefs.edit().putString("owner",owner).putString("space",space).putString("tag",source.reminderTag())
                .putString("session",ReminderAuthority.hash("session",token)).putString("circle",ReminderAuthority.hash("circle",circle))
                .putLong("checked",now).commit()){clearAlarmsAndNotices(c);return;}
        }
        if(findCurrent(source)==null)refresh(c,source,snapshot.load());
        else if(changed)reschedule(c);
    }

    /** A known sign-out, revoked session or changed pair cannot leave mirror alarms behind. */
    static synchronized void detach(Context c,String owner,boolean allowLocal) {
        SharedPreferences prefs=selection(c);
        if(owner!=null&&!owner.equals(prefs.getString("owner",null)))return;
        if(!prefs.contains("tag")&&allowLocal)return;
        clearAlarmsAndNotices(c);
        SharedPreferences.Editor next=prefs.edit().clear();
        if(!allowLocal)next.putString("tag","blocked");
        next.commit();
        reschedule(c);
    }

    static synchronized void forgetDelivery(Context c,String owner,String space){
        String tag=ReminderAuthority.mirrorTag(owner,space);
        for(String kind:PREF)c.deleteSharedPreferences(kind+"-"+tag);
    }
    static synchronized void confirmPair(Context c,String owner,String space){
        SharedPreferences prefs=selection(c);
        if(prefs.contains("owner")&&(!owner.equals(prefs.getString("owner",null))||!space.equals(prefs.getString("space",null))))
            detach(c,null,false);
    }

    private static DiaryStore active(Context c) {
        try{
            SharedPreferences prefs=selection(c);
            String savedTag=prefs.getString("tag",null);
            if(savedTag==null)return new DiaryStore(c);
            String owner=prefs.getString("owner",null),space=prefs.getString("space",null);
            if(owner==null||!SharedCipher.isID(space)||!owner.equals(SharedCipher.username(owner)))return null;
            SharedSecureStore vault=new SharedSecureStore(c);
            String raw=vault.get("last_session");
            JSONObject session=raw==null?new JSONObject():new JSONObject(raw);
            String circle=vault.get("circle:"+owner+":"+space);
            if(!ReminderAuthority.live(owner,session.optString("name"),prefs.getString("session",null),session.optString("token",null),
                prefs.getString("circle",null),circle,"yes-v1".equals(vault.get(DiaryJournalForeground.agreement(owner,space))),
                prefs.getLong("checked",0),System.currentTimeMillis()))return null;
            DiaryStore store=new DiaryStore(c,owner,space);
            return store.reminderTag().equals(savedTag)&&store.reminderBase().isFile()?store:null;
        }catch(Exception invalid){return null;}
    }
    private static String capability(Context c){
        SharedPreferences prefs=selection(c);
        String key=prefs.getString("tap",null);
        if(key!=null)return key;
        key=java.util.UUID.randomUUID().toString();
        return prefs.edit().putString("tap",key).commit()?key:null;
    }
    static synchronized String activeTapScope(Context c,String proof){
        if(proof==null||!proof.equals(selection(c).getString("tap",null)))return null;
        DiaryStore source=active(c);
        return source==null?null:source.reminderTag();
    }

    static synchronized void refresh(Context context,DiaryStore source,DiaryModel diary) {
        AtomicFile file=indexFile(source);
        ReminderIndex index;
        try {
            if(source.isMirror()&&!source.reminderBase().isFile()){file.delete();return;}
            File base=source.reminderBase();
            index=ReminderIndex.fromDiary(diary,ZoneId.systemDefault(),base.length(),base.lastModified());
            byte[] bytes=index.root.toString().getBytes(StandardCharsets.UTF_8);
            if(bytes.length>INDEX_LIMIT) throw new IllegalStateException("提醒索引过大");
            FileOutputStream out=null;
            try {
                out=file.startWrite();
                out.write(bytes);
                file.finishWrite(out);
                out=null;
            } finally { if(out!=null) file.failWrite(out); }
        } catch(Exception problem) {
            // Never deliver using an index known to be out of sync with the durable diary.
            file.delete();
            return;
        }
        DiaryStore allowed=active(context);
        if(allowed==null||!allowed.reminderTag().equals(source.reminderTag()))return;
        try { reconcile(context,index,source.reminderTag(),System.currentTimeMillis(),false); }
        catch(RuntimeException ignored) { }
    }

    private static ReminderIndex findCurrent(DiaryStore source) {
        if(source==null)return null;
        File base=source.reminderBase();
        long length=base.length(), modified=base.lastModified();
        try(InputStream in=indexFile(source).openRead()) {
            String json=new String(DiaryStore.readBounded(in,INDEX_LIMIT),StandardCharsets.UTF_8);
            ReminderIndex index=ReminderIndex.read(json,length,modified);
            return base.length()==length&&base.lastModified()==modified?index:null;
        }catch(Exception unusable){return null;}
    }

    private static void clearAlarmsAndNotices(Context c){
        AlarmManager alarms=c.getSystemService(AlarmManager.class);
        NotificationManager nm=c.getSystemService(NotificationManager.class);
        if(nm!=null)nm.cancelAll();
        if(alarms!=null)for(int kind=TODO;kind<=ANNIVERSARY;kind++){
            PendingIntent current=alarm(c,kind,PendingIntent.FLAG_NO_CREATE);
            if(current!=null)alarms.cancel(current);
        }
    }
    private static void process(Context context) {
        try {
            ensureChannels(context);
            DiaryStore selected;
            synchronized(ReminderReceiver.class) {
                selected=active(context);
                if(selected==null){clearAlarmsAndNotices(context);return;}
                ReminderIndex index=findCurrent(selected);
                if(index!=null){reconcile(context,index,selected.reminderTag(),System.currentTimeMillis(),true);return;}
                clearAlarmsAndNotices(context);
            }
            // Only the private diary may be used for upgrade recovery. A corrupt/missing paired
            // index cannot trigger a mirror load on cold start; the authorized UI rebuilds it.
            if(selected.isMirror())return;
            selected.load();
            synchronized(ReminderReceiver.class) {
                DiaryStore current=active(context);
                ReminderIndex index=findCurrent(current);
                if(index!=null&&selected.reminderTag().equals(current.reminderTag()))
                    reconcile(context,index,current.reminderTag(),System.currentTimeMillis(),true);
            }
        }catch(Exception ignored){}
    }

    private static void reconcile(Context c,ReminderIndex index,String scope,long now,boolean deliver) {
        AlarmManager alarms=c.getSystemService(AlarmManager.class);
        NotificationManager nm=c.getSystemService(NotificationManager.class);
        ZoneId zone=ZoneId.systemDefault();
        if(index.archived() && nm!=null) nm.cancelAll();
        else if(nm!=null && locked(c)) clearVisibleNotices(nm);
        for(int kind=TODO;kind<=ANNIVERSARY;kind++) {
            PendingIntent current=alarm(c,kind,PendingIntent.FLAG_NO_CREATE);
            if(alarms!=null && current!=null) alarms.cancel(current);
            if(index.archived()) continue;
            List<ReminderQueue.Entry> queue=index.entries(kind,now,zone);
            SharedPreferences sent=c.getSharedPreferences(ReminderAuthority.LOCAL.equals(scope)?PREF[kind]:PREF[kind]+"-"+scope,Context.MODE_PRIVATE);
            purgeDeliveryState(sent,queue,now);
            if(kind==EXPENSE) clearOldExpenses(nm,queue,now);
            else clearOldGrouped(c,nm,kind,queue,now,sent,scope);
            boolean posting=canPost(c,nm,kind);
            if(posting&&deliver)post(c,nm,kind,queue,ReminderQueue.due(queue,now,sent::contains),sent,now,scope);
            long next=posting?ReminderQueue.next(queue,now,sent::contains):Long.MAX_VALUE;
            if(kind==TODO&&!ReminderAuthority.LOCAL.equals(scope)){
                long expiry=selection(c).getLong("checked",0)+ReminderAuthority.MAX_AGE;
                if(expiry>now)next=Math.min(next,expiry);
            }
            if(alarms!=null && next!=Long.MAX_VALUE)
                scheduleAlarm(c,alarms,next,alarm(c,kind,PendingIntent.FLAG_UPDATE_CURRENT));
        }
    }

    private static PendingIntent alarm(Context c,int kind,int flags) {
        return PendingIntent.getBroadcast(c,77+kind,new Intent(c,ReminderReceiver.class).setAction(TICK[kind]),
            flags|PendingIntent.FLAG_IMMUTABLE);
    }

    static boolean exactEnabled(Context context) {
        return context.getSharedPreferences(DELIVERY_PREFS,Context.MODE_PRIVATE).getBoolean(EXACT_KEY,false);
    }

    static void setExactEnabled(Context context,boolean enabled) {
        context.getSharedPreferences(DELIVERY_PREFS,Context.MODE_PRIVATE).edit().putBoolean(EXACT_KEY,enabled).apply();
        reschedule(context);
    }

    static boolean exactPermission(Context context) {
        AlarmManager alarms=context.getSystemService(AlarmManager.class);
        return exactPermission(alarms);
    }

    private static boolean exactPermission(AlarmManager alarms) {
        return Build.VERSION.SDK_INT>=31 && alarms!=null && alarms.canScheduleExactAlarms();
    }

    private static void scheduleAlarm(Context c,AlarmManager alarms,long next,PendingIntent request) {
        if(ReminderQueue.useExactAlarms(exactEnabled(c),Build.VERSION.SDK_INT,exactPermission(alarms))) {
            try {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,next,request);
                return;
            } catch(SecurityException ignored) { /* Permission changed between check and scheduling. */ }
        }
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,next,request);
    }

    static String channelID(int kind) { return CHANNEL[kind]; }
    static String channelLabel(int kind) { return CHANNEL_LABEL[kind]; }

    private static String language(Context c){
        return c.getSharedPreferences("appearance",Context.MODE_PRIVATE).getString("language","zh-Hans");
    }
    static void loadCopy(Context c){
        try{
            LocalCopy.loadIfNeeded(()->{
                try(InputStream in=c.getResources().openRawResource(R.raw.partner_copy)){
                    return DiaryStore.readBounded(in,2*1024*1024);
                }
            });
        }catch(Exception ignored){} // Keep the fallback text and allow a later retry.
    }
    private static String tr(Context c,String key){
        loadCopy(c);
        return LocalCopy.text(language(c),key);
    }
    static void ensureChannels(Context context) {
        NotificationManager nm=context.getSystemService(NotificationManager.class);
        if(nm==null)return;
        for(int kind=TODO;kind<=ANNIVERSARY;kind++){
            NotificationChannel existing=nm.getNotificationChannel(CHANNEL[kind]);
            String label=tr(context,CHANNEL_LABEL[kind]);
            if(existing==null || existing.getName()==null || !label.contentEquals(existing.getName()))
                nm.createNotificationChannel(new NotificationChannel(CHANNEL[kind],label,
                    kind==TODO?NotificationManager.IMPORTANCE_HIGH:NotificationManager.IMPORTANCE_DEFAULT));
        }
        if(nm.getNotificationChannel(OLD_TODO_CHANNEL)!=null)
            nm.deleteNotificationChannel(OLD_TODO_CHANNEL);
    }

    private static boolean canPost(Context c,NotificationManager nm,int kind) {
        if(nm==null || (Build.VERSION.SDK_INT>=33 && c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                !=PackageManager.PERMISSION_GRANTED) || !nm.areNotificationsEnabled()) return false;
        NotificationChannel channel=nm.getNotificationChannel(CHANNEL[kind]);
        return channel!=null && channel.getImportance()!=NotificationManager.IMPORTANCE_NONE;
    }

    private static void clearVisibleNotices(NotificationManager nm) {
        for(StatusBarNotification n:nm.getActiveNotifications())
            if((n.getId()==NOTICE[TODO] || n.getId()==NOTICE[EXPENSE] || n.getId()==NOTICE[ANNIVERSARY]
                    || n.getId()==SUMMARY_NOTICE[TODO] || n.getId()==SUMMARY_NOTICE[ANNIVERSARY] || n.getId()==TEST_NOTICE)
                    && n.getNotification().visibility!=Notification.VISIBILITY_SECRET)
                nm.cancel(n.getTag(),n.getId());
    }

    private static void clearOldGrouped(Context c,NotificationManager nm,int kind,List<ReminderQueue.Entry> queue,
                                        long now,SharedPreferences sent,String scope) {
        if(nm==null)return;
        Set<String> current=new HashSet<>();
        for(ReminderQueue.Entry entry:queue)
            if(entry.at>=now-ReminderQueue.CATCH_UP && entry.at<=now) current.add(entry.token());
        for(StatusBarNotification row:nm.getActiveNotifications()) {
            if(row.getId()==NOTICE[kind] && (row.getTag()==null || !current.contains(row.getTag())))
                nm.cancel(row.getTag(),row.getId());
            if(row.getId()!=SUMMARY_NOTICE[kind])continue;
            // Only update a summary that is still visible. Clearing the shade must not replay a notice.
            int count=ReminderQueue.unhandledCount(queue,now,sent::contains);
            if(count==0)nm.cancel(SUMMARY_NOTICE[kind]);
            else if(row.getNotification().number!=count && canPost(c,nm,kind)) {
                try { publishSummary(c,nm,kind,count,reminderTap(c,kind,scope)); }
                catch(RuntimeException ignored) { /* A failed redraw does not stop next alarms. */ }
            }
        }
    }

    private static void clearOldExpenses(NotificationManager nm,List<ReminderQueue.Entry> queue,long now) {
        if(nm==null)return;
        Set<String> current=new HashSet<>();
        for(ReminderQueue.Entry e:queue) if(e.at>=now-ReminderQueue.CATCH_UP) current.add(EXPENSE_TAG+e.token());
        for(StatusBarNotification n:nm.getActiveNotifications())
            if(n.getId()==NOTICE[EXPENSE] && n.getTag()!=null && n.getTag().startsWith(EXPENSE_TAG) && !current.contains(n.getTag()))
                nm.cancel(n.getTag(),NOTICE[EXPENSE]);
    }

    private static void purgeDeliveryState(SharedPreferences sent,List<ReminderQueue.Entry> queue,long now) {
        Set<String> live=new HashSet<>();
        boolean indexed=false;
        SharedPreferences.Editor remove=null;
        for(Map.Entry<String,?> row:sent.getAll().entrySet())
            if(!(row.getValue() instanceof Long) || (Long)row.getValue()<now-KEEP_SENT) {
                if(!indexed) {
                    for(ReminderQueue.Entry e:queue) live.add(e.token());
                    indexed=true;
                }
                // If the user moves their clock backwards, an unchanged record still won't notify twice.
                if(row.getValue() instanceof Long && live.contains(row.getKey())) continue;
                if(remove==null)remove=sent.edit();
                remove.remove(row.getKey());
            }
        if(remove!=null)remove.apply();
    }

    private static PendingIntent reminderTap(Context c,int kind,String scope) {return reminderTap(c,kind,scope,null);}
    private static PendingIntent reminderTap(Context c,int kind,String scope,String id) {
        Uri.Builder route=new Uri.Builder().scheme("partner-local").authority(kind==TODO?"todo-reminder":"anniversary-reminder").appendPath(scope);
        if(id!=null)route.appendPath(id);
        return PendingIntent.getActivity(c,kind==TODO?0:566,new Intent(c,MainActivity.class)
            .setData(route.build())
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(TAP_SCOPE,scope).putExtra(TAP_CAPABILITY,capability(c)).putExtra(TAP_RECORD,id)
            .putExtra(kind==TODO?"todo":"anniversary",true),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
    }

    private static void forget(SharedPreferences sent,List<ReminderQueue.Entry> entries) {
        SharedPreferences.Editor undo=sent.edit();
        for(ReminderQueue.Entry e:entries) undo.remove(e.token());
        undo.apply();
    }

    private static boolean remember(SharedPreferences sent,List<ReminderQueue.Entry> entries,long now) {
        SharedPreferences.Editor add=sent.edit();
        for(ReminderQueue.Entry e:entries) add.putLong(e.token(),now);
        if(add.commit())return true;
        // commit() can have changed the in-memory preferences before the disk write failed.
        forget(sent,entries);
        return false;
    }

    private static void publishSummary(Context c,NotificationManager nm,int kind,int count,PendingIntent tap) {
        String caption=locked(c)?tr(c,"你有一条新提醒。"):
            LocalCopy.format(language(c),"%1$d 条提醒待处理",count);
        nm.notify(SUMMARY_NOTICE[kind],builder(c,kind,caption,tap)
            .setGroup(GROUP[kind]).setGroupSummary(true).setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN)
            .setNumber(locked(c)?0:count).build());
    }

    private static void postGrouped(Context c,NotificationManager nm,int kind,List<ReminderQueue.Entry> queue,
                                    List<ReminderQueue.Entry> due,SharedPreferences sent,long now,String scope) {
        PendingIntent tap=reminderTap(c,kind,scope);
        String description=tr(c,locked(c)?"你有一条新提醒。":kind==TODO?"有一项待办到时间了。":"今天有一个纪念日。");
        int indiv=ReminderQueue.individualCount(due.size()), shown=0;
        for(int i=0;i<indiv;i++) {
            ReminderQueue.Entry e=due.get(i);
            List<ReminderQueue.Entry> one=Collections.singletonList(e);
            Notification notice=builder(c,kind,description,reminderTap(c,kind,scope,e.id)).setGroup(GROUP[kind])
                .setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN).build();
            if(!remember(sent,one,now))break;
            try { nm.notify(e.token(),NOTICE[kind],notice);shown++; }
            catch(RuntimeException problem) { forget(sent,one);break; }
        }
        // The summary represents the overflow. Mark it sent only if the grouped summary can be delivered.
        List<ReminderQueue.Entry> overflow=shown==indiv?due.subList(indiv,due.size()):Collections.emptyList();
        boolean counted=!overflow.isEmpty() && remember(sent,overflow,now);
        if(shown==0 && !counted)return;
        try { publishSummary(c,nm,kind,ReminderQueue.unhandledCount(queue,now,sent::contains),tap); }
        catch(RuntimeException problem) { if(counted)forget(sent,overflow); }
    }

    private static void post(Context c,NotificationManager nm,int kind,List<ReminderQueue.Entry> queue,
                             List<ReminderQueue.Entry> due,SharedPreferences sent,long now,String scope) {
        if(due.isEmpty())return;
        if(kind!=EXPENSE) {
            postGrouped(c,nm,kind,queue,due,sent,now,scope);
            return;
        }
        int delivered=0;
        for(ReminderQueue.Entry e:due) {
            if(delivered>=ReminderQueue.MAX_INDIVIDUAL)break;
            Uri link=new Uri.Builder().scheme("partner-local").authority("expense-reminder").appendPath(scope).appendPath(e.id).build();
            Intent open=new Intent(c,MainActivity.class).setData(link)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(TAP_SCOPE,scope).putExtra(TAP_CAPABILITY,capability(c)).putExtra("expenseDate",e.id);
            PendingIntent tap=PendingIntent.getActivity(c,564,open,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            Notification notice=builder(c,kind,tr(c,locked(c)?"你有一条新提醒。":"约会已结束，记一下这次的开支吧。"),tap).build();
            if(!sent.edit().putLong(e.token(),now).commit())return;
            try { nm.notify(EXPENSE_TAG+e.token(),NOTICE[EXPENSE],notice); }
            catch(RuntimeException problem) {
                sent.edit().remove(e.token()).apply();
                return;
            }
            delivered++;
        }
    }

    static void sendTestNotice(Context context,java.util.function.Consumer<Boolean> completion) {
        Context app=context.getApplicationContext();
        BACKGROUND.execute(()->{
            boolean accepted=false;
            try {
                ensureChannels(app);
                NotificationManager nm=app.getSystemService(NotificationManager.class);
                // Use the normal Todo channel and visibility, but never modify diary or dedupe state.
                // Serialize with archive cancellation so a queued test cannot appear after archiving.
                synchronized(ReminderReceiver.class) {
                    DiaryStore source=active(app);
                    ReminderIndex index=findCurrent(source);
                    if(index!=null && !index.archived() && canPost(app,nm,TODO)) {
                        nm.notify(TEST_NOTICE,builder(app,TODO,tr(app,locked(app)?"你有一条新提醒。":"这是一条测试提醒。"),
                            reminderTap(app,TODO,source.reminderTag())).build());
                        accepted=true;
                    }
                }
            } catch(RuntimeException ignored) { }
            completion.accept(accepted);
        });
    }

    private static boolean locked(Context c) {
        return c.getSharedPreferences("privacy",Context.MODE_PRIVATE).getBoolean("lock",false);
    }

    private static Notification.Builder builder(Context c,int kind,String description,PendingIntent tap) {
        return new Notification.Builder(c,CHANNEL[kind]).setSmallIcon(R.drawable.launcher_partner_monochrome)
            .setContentTitle(tr(c,"伴侣")).setContentText(description)
            .setVisibility(locked(c)?Notification.VISIBILITY_SECRET:Notification.VISIBILITY_PRIVATE)
            .setContentIntent(tap).setAutoCancel(true).setOnlyAlertOnce(kind==EXPENSE);
    }
}
