package app.betweenus.diary;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Native capture and presentation. The only bytes passed to transport have already been sealed. */
final class ContactMediaUi {
    static final int PHOTOS=2230,CAMERA=2231,MICROPHONE=2232;
    private static final int URI_FLAGS=Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
    private static final int VOICE_MAX=ContactMedia.MAX_VOICE_MS;
    static final class Session {
        final String identity,space,actor,peer,circle;
        final ContactMedia.Client client;
        Session(String identity,String space,String actor,String peer,String circle,ContactMedia.Client client){
            this.identity=identity;this.space=space;this.actor=actor;this.peer=peer;this.circle=circle;this.client=client;
        }
        boolean has(String sender){return actor.equals(sender)||peer.equals(sender);}
    }
    private static final class Selection {
        final String scope;
        final List<Uri> sources;
        final Uri camera;
        Selection(String scope,List<Uri> sources,Uri camera){
            this.scope=scope;this.sources=sources;this.camera=camera;
        }
    }
    private static final class Attempt {
        final ContactMedia.Batch batch;
        final String scope;
        final ContactResumePolicy.Retry retry=new ContactResumePolicy.Retry(SystemClock.elapsedRealtime());
        // Only the serial attachment executor advances the file cursor.
        int next;
        boolean uncertain;
        Attempt(String scope,ContactMedia.Batch batch){this.scope=scope;this.batch=batch;}
    }
    private static final class Tile {
        final String sender;
        final ContactMedia.Ref photo;
        boolean queued,failed;
        ContactResumePolicy.Retry retry;
        Tile(String sender,ContactMedia.Ref photo){this.sender=sender;this.photo=photo;}
    }
    private final PartnerContactActivity host;
    private final ExecutorService tasks=Executors.newSingleThreadExecutor();
    private final ExecutorService photoTasks=Executors.newSingleThreadExecutor();
    private final ThumbnailQueue queue=new ThumbnailQueue(photoTasks,24,1);
    private final LruCache<String,Bitmap> photos=new LruCache<String,Bitmap>(8*1024*1024){
        @Override protected int sizeOf(String key,Bitmap bitmap){return bitmap.getAllocationByteCount();}
    };
    private final WeakHashMap<ImageView,Tile> thumbnails=new WeakHashMap<>();
    private final Handler timer=new Handler(Looper.getMainLooper());
    private volatile Session session;
    private volatile boolean stopped;
    private boolean working;
    private Attempt pending;
    private String pickerScope, micScope;
    private int pickerRequest;
    private Uri cameraUri;
    private Selection deferred;
    private AlertDialog mediaDialog;
    private MediaRecorder recorder;
    private MediaPlayer player;
    private File recording, playback;
    private TextView voiceStatus;
    private long recordedAt;
    private int voiceDuration;
    private final Runnable meter=new Runnable(){
        @Override public void run(){
            if(recorder==null||voiceStatus==null)return;
            long elapsed=Math.min(VOICE_MAX,SystemClock.elapsedRealtime()-recordedAt);
            voiceStatus.setText(host.mediaFormat("正在录音 · %1$s",dur((int)elapsed)));
            if(elapsed>=VOICE_MAX)stopRecording();
            else timer.postDelayed(this,250);
        }
    };

    ContactMediaUi(PartnerContactActivity host){this.host=host;}
    boolean available(){return session!=null;}
    boolean voiceAvailable(){return available()&&session.client.caps.voiceMs>=500&&host.getPackageManager().hasSystemFeature(PackageManager.FEATURE_MICROPHONE);}
    boolean busy(){return working;}
    boolean canRetry(){return pending!=null&&!working;}
    void resume(Session value) {
        if(stopped)return;
        Session prior=session;session=value;
        if(prior!=null&&!prior.identity.equals(value.identity)){pending=null;photos.evictAll();}
        if(pending!=null&&!value.identity.equals(pending.scope))pending=null;
        host.mediaUpdate();
        consumePicker();
        visibleThumbnails();
    }
    private boolean foreground(Session expected){return !stopped&&expected!=null&&session==expected&&host.mediaForeground();}
    private boolean canStart(){return foreground(session)&&!working&&pending==null&&host.mediaCanStart();}
    private int dp(float n){return Math.round(n*host.getResources().getDisplayMetrics().density);}
    private String tr(String s){return host.mediaText(s);}
    private void show(String key){host.mediaStatus(tr(key));}
    private void working(boolean state){working=state;host.mediaUpdate();}
    private LinearLayout column(){
        LinearLayout layout=new LinearLayout(host);layout.setOrientation(LinearLayout.VERTICAL);return layout;
    }
    private void protect(AlertDialog dialog) {
        if(mediaDialog!=null)mediaDialog.dismiss();
        mediaDialog=dialog;
        host.trackPrivateDialog(dialog);
        dialog.show();
    }

    void choosePhotos(){
        Session current=session;
        if(!canStart())return;
        try{
            pickerScope=current.identity;pickerRequest=PHOTOS;
            host.launchPrivateExternal(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("image/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true),PHOTOS);
        }catch(RuntimeException noPicker){pickerScope=null;pickerRequest=0;show("没有可用的照片选择器。");}
    }
    void takePhoto(){
        Session current=session;
        if(!canStart())return;
        try{
            cameraUri=GiftCaptureProvider.prepare(host);pickerScope=current.identity;pickerRequest=CAMERA;
            Intent photo=new Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT,cameraUri);
            photo.setClipData(ClipData.newRawUri("partner-chat-photo",cameraUri));photo.addFlags(URI_FLAGS);
            host.launchPrivateExternal(photo,CAMERA);
        }catch(Exception failure){closeCamera(cameraUri);cameraUri=null;pickerScope=null;pickerRequest=0;show("无法打开聊天相机。");}
    }
    private void closeCamera(Uri uri){
        if(uri==null)return;
        host.revokeUriPermission(uri,URI_FLAGS);GiftCaptureProvider.forget(host,uri);
    }
    boolean activityResult(int request,int result,Intent data){
        if(request!=PHOTOS&&request!=CAMERA)return false;
        Uri capture=request==CAMERA?cameraUri:null;
        String expected=request==pickerRequest?pickerScope:null;
        pickerRequest=0;pickerScope=null;cameraUri=null;
        if(capture!=null)host.revokeUriPermission(capture,URI_FLAGS);
        if(result!=Activity.RESULT_OK||expected==null){closeCamera(capture);return true;}
        List<Uri> sources=new ArrayList<>();
        if(capture!=null&&GiftCaptureProvider.hasBytes(host,capture))sources.add(capture);
        else if(request==PHOTOS&&data!=null){
            ClipData images=data.getClipData();
            if(images!=null)for(int i=0;i<Math.min(images.getItemCount(),ContactMedia.MAX_PHOTOS+1);i++){
                Uri uri=images.getItemAt(i).getUri();
                if(uri!=null&&"content".equals(uri.getScheme())&&!sources.contains(uri))sources.add(uri);
            }
            else if(data.getData()!=null&&"content".equals(data.getData().getScheme()))sources.add(data.getData());
        }
        if(deferred!=null)closeCamera(deferred.camera);
        deferred=new Selection(expected,sources,capture);consumePicker();
        return true;
    }
    private void consumePicker(){
        Session views=session;Selection selection=deferred;
        if(selection==null||!foreground(views)||working)return;
        deferred=null;
        if(!selection.scope.equals(views.identity)){closeCamera(selection.camera);return;}
        if(selection.sources.isEmpty()){closeCamera(selection.camera);show("没有取得聊天照片。");return;}
        if(selection.sources.size()>views.client.caps.photos){
            closeCamera(selection.camera);show("一次最多发送 3 张照片。");return;
        }
        working(true);
        tasks.execute(()->{
            ContactMedia.Batch batch=null;
            try {
                List<ContactMedia.Part> sealed=new ArrayList<>();
                for(Uri uri:selection.sources){
                    if(!foreground(views))return;
                    byte[] pixels=DiaryStore.picture(host.getApplicationContext(),uri); // New JPEG after flattening orientation; EXIF/GPS is not copied.
                    try{sealed.add(ContactMedia.seal(views.circle,views.space,views.actor,UUID.randomUUID().toString(),pixels,views.client.caps.packet));}
                    finally{Arrays.fill(pixels,(byte)0);}
                }
                batch=new ContactMedia.Batch(sealed,0);
            }catch(Exception failure){/* Report a localized, non-sensitive error below. */}
            finally{
                closeCamera(selection.camera);
                ContactMedia.Batch answer=batch;
                host.runOnUiThread(()->{
                    if(!foreground(views))return;
                    working(false);
                    if(answer==null){show("无法准备聊天照片。");return;}
                    protect(host.privateDialog().setTitle(tr("发送聊天照片？"))
                        .setMessage(host.mediaFormat("将发送 %1$d 张照片。",answer.files.size()))
                        .setNegativeButton(tr("取消"),null)
                        .setPositiveButton(tr("发送"),(d,w)->uploadNew(views,answer)).create());
                });
            }
        });
    }
    void retry(){
        Session current=session;
        if(canRetry()&&foreground(current))upload(current,pending);
    }
    void connected(){
        long now=SystemClock.elapsedRealtime();
        if(pending!=null)pending.retry.connected(now);
        for(Tile tile:thumbnails.values())if(tile.retry!=null)tile.retry.connected(now);
    }
    // Invoked after a complete authenticated chat pull. Never opens the picker,
    // microphone or player, and never creates a new attachment or message identity.
    void resumeConfirmed(){
        Session current=session;
        if(!foreground(current))return;
        if(canRetry()&&current.identity.equals(pending.scope)&&host.mediaCanStart()&&
            pending.retry.take(SystemClock.elapsedRealtime()))upload(current,pending);
        visibleThumbnails();
    }
    void discard(){
        if(!working){pending=null;host.mediaUpdate();}
    }
    private void uploadNew(Session expected,ContactMedia.Batch batch){
        if(!canStart()||!foreground(expected))return;
        pending=new Attempt(expected.identity,batch);upload(expected,pending);
    }
    private void upload(Session expected,Attempt item){
        if(working||!foreground(expected)||!expected.identity.equals(item.scope)||!host.mediaCanStart())return;
        working(true);show("正在上传聊天附件…");
        tasks.execute(()->{
            String body=null;Exception error=null;
            try{
                while(item.next<item.batch.files.size()){
                    if(!foreground(expected))throw new IOException("media suspended");
                    ContactMedia.Part part=item.batch.files.get(item.next);
                    if(item.uncertain)expected.client.resumeUpload(part);
                    else{item.uncertain=true;expected.client.upload(part);}
                    item.uncertain=false;item.next++;
                }
                body=item.batch.message.body();
            }catch(Exception failure){error=failure;}
            String payload=body;Exception failed=error;
            host.runOnUiThread(()->{
                if(session!=expected||pending!=item)return;
                working(false);
                if(!foreground(expected)){item.retry.interrupted(SystemClock.elapsedRealtime());return;}
                if(payload!=null&&host.mediaCanStart()){
                    pending=null;host.mediaSend(payload);return;
                }
                if(payload!=null){item.retry.interrupted(SystemClock.elapsedRealtime());return;}
                item.retry.failed(failed,SystemClock.elapsedRealtime());
                if(failed instanceof SyncPilot.Problem){
                    SyncPilot.Problem api=(SyncPilot.Problem)failed;
                    int status=api.status;
                    if(status==404||status==410||status==409&&!"upload_pending".equals(api.code)){pending=null;host.mediaUpdate();show("聊天附件已失效，请重新选择。");return;}
                    if(status==401||status==403){pending=null;host.mediaUpdate();show("聊天附件暂不可用。");return;}
                }
                String connection=SyncPilot.connectionMessage(failed);
                show(connection==null?"附件上传未完成，可从附件菜单重试。":connection);
            });
        });
    }

    void voice(){
        Session value=session;
        if(!canStart()||!voiceAvailable())return;
        if(host.checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){
            micScope=value.identity;
            host.requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},MICROPHONE);return;
        }
        startVoice(value);
    }
    void permissionResult(int request,int[] granted){
        if(request!=MICROPHONE)return;
        String expected=micScope;micScope=null;
        if(expected==null)return;
        if(granted.length==0||granted[0]!=PackageManager.PERMISSION_GRANTED){show("麦克风权限未开启。");return;}
        // Permission may return after a background trip. Only a fresh, explicit tap starts recording.
        host.mediaUpdate();
    }
    void foregroundResumed(){consumePicker();}
    private File temporary()throws IOException {
        File dir=new File(host.getCacheDir(),"partner-chat-private-media");
        if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("media cache unavailable");
        File[] old=dir.listFiles();
        if(old!=null)for(File file:old)if(System.currentTimeMillis()-file.lastModified()>60L*60*1000)file.delete();
        return File.createTempFile("voice-",".m4a",dir);
    }
    private void startVoice(Session value){
        int max=Math.min(VOICE_MAX,value.client.caps.voiceMs)-220;
        if(!foreground(value)||max<250)return;
        AlertDialog dialog=null;
        try{
            releasePlayback();
            recording=temporary();voiceDuration=0;
            recorder=Build.VERSION.SDK_INT>=31?new MediaRecorder(host):new MediaRecorder();
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            recorder.setAudioChannels(1);recorder.setAudioEncodingBitRate(64_000);recorder.setAudioSamplingRate(44_100);
            recorder.setMaxDuration(max);recorder.setMaxFileSize(value.client.caps.packet-ContactMedia.OVERHEAD);
            recorder.setOutputFile(recording.getAbsolutePath());
            recorder.setOnInfoListener((sender,what,extra)->{if(sender==recorder&&(what==MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED||
                what==MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED))stopRecording();});
            recorder.setOnErrorListener((sender,what,extra)->{
                if(sender==recorder){if(mediaDialog!=null)mediaDialog.dismiss();cancelVoice();show("无法录制语音。");}
            });
            recorder.prepare();recorder.start();recordedAt=SystemClock.elapsedRealtime();
            voiceStatus=new TextView(host);voiceStatus.setTextSize(16);voiceStatus.setPadding(dp(22),dp(14),dp(22),dp(12));
            dialog=host.privateDialog().setTitle(tr("录制语音")).setView(voiceStatus)
                .setNeutralButton(tr("预听"),null).setNegativeButton(tr("取消"),null).setPositiveButton(tr("停止录音"),null).create();
            AlertDialog shown=dialog;
            shown.setOnDismissListener(d->{if(mediaDialog==shown)mediaDialog=null;cancelVoice();});
            protect(shown);
            shown.getButton(AlertDialog.BUTTON_NEUTRAL).setVisibility(View.GONE);
            shown.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
                if(!foreground(value))return;
                if(recorder!=null)stopRecording();
                else if(recording!=null&&voiceDuration>0&&!working){
                    File picked=recording;int duration=voiceDuration;
                    recording=null;shown.dismiss();working(true);
                    prepareVoice(value,picked,duration);
                }
            });
            shown.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->{if(recording!=null&&foreground(value))play(recording,false);});
            timer.post(meter);
        }catch(Exception e){if(dialog!=null)dialog.dismiss();cancelVoice();show("无法录制语音。");}
    }
    private void stopRecording(){
        MediaRecorder active=recorder;recorder=null;timer.removeCallbacks(meter);
        if(active==null)return;
        boolean ok=true;
        try{active.stop();}catch(RuntimeException e){ok=false;}
        finally{active.release();}
        File file=recording;AlertDialog pane=mediaDialog;Session expected=session;
        if(!ok||file==null||pane==null||!foreground(expected)){
            if(pane!=null)pane.dismiss();show("录音太短或无法读取。");return;
        }
        pane.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
        tasks.execute(()->{
            int duration=readVoiceDuration(file,expected.client.caps.voiceMs);
            host.runOnUiThread(()->{
                if(pane!=mediaDialog||recording!=file||!foreground(expected))return;
                if(duration<250){pane.dismiss();show("录音太短或无法读取。");return;}
                voiceDuration=duration;voiceStatus.setText(host.mediaFormat("录音时长 · %1$s",dur(duration)));
                pane.getButton(AlertDialog.BUTTON_POSITIVE).setText(tr("发送"));
                pane.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                pane.getButton(AlertDialog.BUTTON_NEUTRAL).setVisibility(View.VISIBLE);
            });
        });
    }
    private void prepareVoice(Session value,File file,int duration){
        tasks.execute(()->{
            ContactMedia.Batch result=null;
            try{
                if(!foreground(value)||file.length()<=0||file.length()+ContactMedia.OVERHEAD>value.client.caps.packet)return;
                byte[] clear=Files.readAllBytes(file.toPath());
                try{
                    ContactMedia.Part part=ContactMedia.seal(value.circle,value.space,value.actor,UUID.randomUUID().toString(),clear,value.client.caps.packet);
                    result=new ContactMedia.Batch(java.util.Collections.singletonList(part),duration);
                }finally{Arrays.fill(clear,(byte)0);}
            }catch(Exception ignored){}
            finally{
                file.delete();
                ContactMedia.Batch finished=result;
                host.runOnUiThread(()->{
                    if(!foreground(value))return;
                    working(false);
                    if(finished==null)show("无法录制语音。");else uploadNew(value,finished);
                });
            }
        });
    }
    private static int readVoiceDuration(File audio,int limit){
        MediaExtractor extract=new MediaExtractor();
        try{
            extract.setDataSource(audio.getAbsolutePath());
            if(extract.getTrackCount()!=1)return 0;
            MediaFormat format=extract.getTrackFormat(0);
            if(!MediaFormat.MIMETYPE_AUDIO_AAC.equals(format.getString(MediaFormat.KEY_MIME))||
                !format.containsKey(MediaFormat.KEY_DURATION))return 0;
            long microseconds=format.getLong(MediaFormat.KEY_DURATION);
            if(microseconds<=0||microseconds>1_000L*limit)return 0;
            return (int)Math.min(limit,microseconds/1000);
        }catch(Exception unreadable){return 0;}
        finally{extract.release();}
    }
    private void cancelVoice(){
        timer.removeCallbacks(meter);
        MediaRecorder active=recorder;recorder=null;
        if(active!=null){try{active.stop();}catch(RuntimeException ignored){}active.release();}
        releasePlayback();
        if(recording!=null)recording.delete();
        recording=null;voiceStatus=null;voiceDuration=0;
    }
    private String dur(int millis){return String.format(java.util.Locale.ROOT,"%d:%02d",millis/60000,millis/1000%60);}
    private void releasePlayback(){
        if(player!=null){player.release();player=null;}
        if(playback!=null){playback.delete();playback=null;}
    }
    private void play(File file,boolean temporary){
        releasePlayback();
        if(temporary)playback=file;
        try{
            MediaPlayer next=new MediaPlayer();player=next;
            next.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
            next.setDataSource(file.getAbsolutePath());
            next.setOnPreparedListener(m->{if(player==m&&host.mediaForeground())m.start();});
            next.setOnCompletionListener(m->{if(player==m)releasePlayback();});
            next.setOnErrorListener((m,x,y)->{if(player==m)releasePlayback();show("无法播放这条语音。");return true;});
            next.prepareAsync();
        }catch(Exception e){releasePlayback();show("无法播放这条语音。");}
    }

    void render(LinearLayout bubble,ContactMedia.Message message,String sender,int tint,int card,int ink){
        if(message.voice()){
            TextView voice=new TextView(host);
            voice.setText(host.mediaFormat("播放语音 · %1$s",dur(message.durationMs)));
            voice.setTextColor(ink);voice.setTextSize(15);
            voice.setPadding(dp(12),dp(9),dp(12),dp(9));voice.setMinimumHeight(dp(48));voice.setGravity(Gravity.CENTER_VERTICAL);
            voice.setBackground(shape(card,13));voice.setFocusable(true);
            voice.setOnClickListener(v->receiveVoice(sender,message));
            bubble.addView(voice,new LinearLayout.LayoutParams(-2,-2));return;
        }
        int preferred=Math.max(dp(1),Math.min(dp(228),host.getResources().getDisplayMetrics().widthPixels*62/100));
        int count=message.items.size();
        PhotoDeck stack=new PhotoDeck(count,preferred,dp(150));
        stack.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        // Draw the last card first, so both the right and lower edge of each backing card stay visible.
        ImageView[] order=new ImageView[count];
        for(int i=count-1;i>=0;i--){
            ImageView picture=tile(sender,message,i,i==0?card:tint);
            picture.setId(View.generateViewId());
            order[i]=picture;stack.addView(picture);
        }
        for(int i=1;i<count;i++)order[i].setAccessibilityTraversalAfter(order[i-1].getId());
        if(count>1){
            TextView badge=new TextView(host);
            badge.setText(Integer.toString(count));badge.setTextSize(13);
            badge.setTypeface(null,android.graphics.Typeface.BOLD);badge.setTextColor(android.graphics.Color.WHITE);
            badge.setGravity(Gravity.CENTER);badge.setBackground(shape(0xd921272d,18));
            badge.setContentDescription(host.mediaFormat("%1$d 张照片",count));
            badge.setAccessibilityTraversalAfter(order[count-1].getId());
            badge.setFocusable(true);badge.setOnClickListener(v->viewPhoto(sender,message,0));
            stack.addView(badge);
        }
        bubble.addView(stack,new LinearLayout.LayoutParams(-2,dp(150)));
    }
    private final class PhotoDeck extends FrameLayout {
        private final int count,preferredWidth,preferredHeight;
        private PhotoStackGeometry geometry;
        PhotoDeck(int count,int width,int height){
            super(host);this.count=count;preferredWidth=width;preferredHeight=height;
            setClipChildren(true);setClipToPadding(true);
        }
        @Override protected void onMeasure(int widthSpec,int heightSpec){
            int width=resolveSize(preferredWidth,widthSpec),height=resolveSize(preferredHeight,heightSpec);
            geometry=new PhotoStackGeometry(width,height,count,dp(16),dp(9));
            for(int i=0;i<count;i++)getChildAt(i).measure(
                MeasureSpec.makeMeasureSpec(geometry.cardWidth,MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(geometry.cardHeight,MeasureSpec.EXACTLY));
            View badge=getChildAt(count);
            if(badge!=null)badge.measure(
                MeasureSpec.makeMeasureSpec(Math.min(dp(48),geometry.cardWidth),MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(Math.min(dp(48),geometry.cardHeight),MeasureSpec.EXACTLY));
            setMeasuredDimension(width,height);
        }
        @Override protected void onLayout(boolean changed,int l,int t,int r,int b){
            boolean rtl=getLayoutDirection()==View.LAYOUT_DIRECTION_RTL;
            for(int i=0;i<count;i++){
                int order=count-1-i,x=geometry.left(order,rtl),y=geometry.top(order);
                getChildAt(i).layout(x,y,x+geometry.cardWidth,y+geometry.cardHeight);
            }
            View badge=getChildAt(count);
            if(badge!=null){
                int w=badge.getMeasuredWidth(),h=badge.getMeasuredHeight(),x0=geometry.left(0,rtl);
                int padX=Math.min(dp(6),Math.max(0,geometry.cardWidth-w));
                int padY=Math.min(dp(6),Math.max(0,geometry.cardHeight-h));
                int x=rtl?x0+padX:x0+geometry.cardWidth-w-padX,y=geometry.cardHeight-h-padY;
                badge.layout(x,y,x+w,y+h);
            }
        }
    }
    private ImageView tile(String sender,ContactMedia.Message msg,int index,int card){
        ImageView image=new ImageView(host);image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setBackground(shape(card,8));image.setClipToOutline(true);image.setFocusable(true);
        image.setImageResource(R.drawable.ic_photo);
        image.setContentDescription(host.mediaFormat("第 %1$d 张照片",index+1));
        image.setOnClickListener(v->viewPhoto(sender,msg,index));
        thumbnails.put(image,new Tile(sender,msg.items.get(index)));
        image.post(this::visibleThumbnails);
        return image;
    }
    private GradientDrawable shape(int color,int radius){
        GradientDrawable shape=new GradientDrawable();shape.setColor(color);shape.setCornerRadius(dp(radius));return shape;
    }
    void visibleThumbnails(){
        Session expected=session;
        if(!foreground(expected)||!host.mediaAutoloadAllowed())return;
        for(java.util.Map.Entry<ImageView,Tile> row:new ArrayList<>(thumbnails.entrySet())){
            ImageView image=row.getKey();Tile tile=row.getValue();
            if(image==null||tile.queued||!image.isShown()||!image.getGlobalVisibleRect(new Rect())||!expected.has(tile.sender))continue;
            if(tile.failed&&(tile.retry==null||!tile.retry.take(SystemClock.elapsedRealtime())))continue;
            tile.failed=false;
            String cache=expected.identity+"/"+tile.sender+"/"+tile.photo.id+"/"+tile.photo.digest;
            Bitmap ready=photos.get(cache);
            if(ready!=null){image.setImageBitmap(ready);tile.queued=true;continue;}
            tile.queued=true;
            queue.offer(()->foreground(expected),()->{
                Bitmap thumb=null;Exception failure=null;
                try{thumb=receivePhoto(expected,tile.sender,tile.photo,400);}
                catch(Exception problem){failure=problem;}
                Exception error=failure;
                Bitmap bitmap=thumb;
                host.runOnUiThread(()->{
                    if(session!=expected||thumbnails.get(image)!=tile)return;
                    if(!foreground(expected)){tile.queued=false;return;}
                    if(bitmap==null){
                        tile.failed=true;tile.queued=false;
                        long now=SystemClock.elapsedRealtime();
                        if(tile.retry==null)tile.retry=new ContactResumePolicy.Retry(now);
                        tile.retry.failed(error,now);return;
                    }
                    photos.put(cache,bitmap);image.setImageBitmap(bitmap);
                });
            },()->host.runOnUiThread(()->{tile.queued=false;}));
        }
    }
    private Bitmap receivePhoto(Session expected,String sender,ContactMedia.Ref object,int pixels)throws Exception{
        byte[] bytes=expected.client.download(expected.circle,expected.space,sender,object);
        try{
            if(bytes.length<4||bytes[0]!=(byte)255||bytes[1]!=(byte)216)throw new IOException("media not JPEG");
            BitmapFactory.Options opt=new BitmapFactory.Options();opt.inJustDecodeBounds=true;
            BitmapFactory.decodeByteArray(bytes,0,bytes.length,opt);
            if(opt.outWidth<1||opt.outHeight<1||opt.outWidth>2400||opt.outHeight>2400)throw new IOException("media dimensions");
            opt.inSampleSize=1;opt.inJustDecodeBounds=false;
            while(Math.max(opt.outWidth,opt.outHeight)/opt.inSampleSize>pixels*2)opt.inSampleSize*=2;
            return BitmapFactory.decodeByteArray(bytes,0,bytes.length,opt);
        }finally{Arrays.fill(bytes,(byte)0);}
    }
    private void viewPhoto(String sender,ContactMedia.Message msg,int index){
        Session expected=session;
        if(!foreground(expected)||!expected.has(sender)){show("聊天附件暂不可用。");return;}
        show("正在读取聊天附件…");
        tasks.execute(()->{
            Bitmap image=null;
            try{image=receivePhoto(expected,sender,msg.items.get(index),1500);}catch(Exception ignored){}
            Bitmap loaded=image;
            host.runOnUiThread(()->{
                if(!foreground(expected))return;
                if(loaded==null){show("无法读取聊天附件，附件可能已过期。");return;}
                host.mediaClearStatus();
                ImageView preview=new ImageView(host);preview.setImageBitmap(loaded);preview.setAdjustViewBounds(true);
                preview.setScaleType(ImageView.ScaleType.FIT_CENTER);preview.setContentDescription(host.mediaFormat("第 %1$d 张照片",index+1));
                AlertDialog.Builder menu=host.privateDialog().setTitle(host.mediaFormat("第 %1$d 张照片",index+1)).setView(preview)
                    .setPositiveButton(tr("关闭"),null);
                if(index>0)menu.setNeutralButton(tr("上一张照片"),(d,w)->viewPhoto(sender,msg,index-1));
                if(index+1<msg.items.size())menu.setNegativeButton(tr("下一张照片"),(d,w)->viewPhoto(sender,msg,index+1));
                protect(menu.create());
            });
        });
    }
    private void receiveVoice(String sender,ContactMedia.Message message){
        Session value=session;
        if(!foreground(value)||!value.has(sender)){show("聊天附件暂不可用。");return;}
        if(player!=null){releasePlayback();return;}
        show("正在读取聊天附件…");
        tasks.execute(()->{
            File chosen=null;
            try{
                byte[] clear=value.client.download(value.circle,value.space,sender,message.items.get(0));
                try{
                    if(!foreground(value))return;
                    chosen=temporary();
                    try(FileOutputStream out=new FileOutputStream(chosen)){out.write(clear);}
                }finally{Arrays.fill(clear,(byte)0);}
                int duration=readVoiceDuration(chosen,value.client.caps.voiceMs);
                if(duration<250||Math.abs(duration-message.durationMs)>300)throw new IOException("media duration mismatch");
                File audio=chosen;chosen=null;
                host.runOnUiThread(()->{
                    if(!foreground(value)){audio.delete();return;}
                    host.mediaClearStatus();play(audio,true);
                });
            }catch(Exception missing){host.runOnUiThread(()->{if(foreground(value))show("无法读取聊天附件，附件可能已过期。");});}
            finally{if(chosen!=null)chosen.delete();}
        });
    }
    void suspendAudio(){
        if(recorder!=null||recording!=null){if(mediaDialog!=null)mediaDialog.dismiss();cancelVoice();}
        else releasePlayback();
    }
    void invalidate(){pause();pending=null;micScope=null;}
    void pause(){
        if(working&&pending!=null)pending.retry.interrupted(SystemClock.elapsedRealtime());
        session=null;working=false;
        photos.evictAll();for(Tile tile:thumbnails.values()){tile.queued=false;tile.failed=false;}
        if(mediaDialog!=null){AlertDialog old=mediaDialog;mediaDialog=null;old.dismiss();}
        cancelVoice();
    }
    void destroy(){
        stopped=true;invalidate();
        if(deferred!=null){closeCamera(deferred.camera);deferred=null;}
        closeCamera(cameraUri);cameraUri=null;pickerRequest=0;pickerScope=null;
        tasks.shutdownNow();photoTasks.shutdownNow();
    }
}
