package app.betweenus.diary;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;

import org.json.JSONArray;
import org.json.JSONObject;

import static app.betweenus.diary.DiaryModel.*;

public final class BackupStreamingTest {
    private static final long BASE=APPLE_EPOCH+733017600125L;
    private static final int BIG_PHOTO=6 * 1024 * 1024;
    private static int tested;
    private static final OutputStream DISCARD=new OutputStream(){
        @Override public void write(int v){}
        @Override public void write(byte[] b,int off,int len){}
    };
    interface Task { void run() throws Exception; }
    static void ck(boolean ok,String what){
        if(!ok)throw new AssertionError(what);
        System.out.println("PASS "+(++tested)+": "+what);
    }
    static void rejected(Task t,String what) {
        boolean no=false;try {t.run();}catch(Exception e){no=true;}
        ck(no,what);
    }
    static byte[] utf8(String s){return s.getBytes(StandardCharsets.UTF_8);}
    static ByteArrayInputStream bytes(String s){return new ByteArrayInputStream(utf8(s));}
    static Path fixture(int version){return Paths.get("checks","fixtures","ios-v"+version+".json");}
    static DiaryModel streamed(InputStream in) throws Exception {
        return DiaryBackup.read(in,(photo,image)->{DiaryBackup.copyPhoto(image,DISCARD);return photo;});
    }
    static void ios() throws Exception {
        for(int v=1;v<=3;v++){
            String file=new String(Files.readAllBytes(fixture(v)),StandardCharsets.UTF_8);
            DiaryModel result=DiaryModel.read(file);
            ck(result.root.getInt("version")==v && FORMAT.equals(str(result.root,"format")) &&
                time(result.profile(),"start")==BASE && time(result.list("dates").get(0),"when")==BASE+1_800_000,
                "actual Swift v"+v+" fixture version and fractional Apple dates convert exactly once");
            DiaryModel alternate=streamed(bytes(file));
            ck(alternate.root.getInt("version")==v && alternate.usedMedia().equals(result.usedMedia()) &&
                alternate.list("dates").size()==1 && alternate.list("places").size()==1,
                "streaming import supports Apple-escaped JPEG data and links in actual Swift v"+v);
            if(v>=2){
                String synthetic=v==2?"ios-v2-gift.json":"ios-v3-archive-end.json";
                JSONObject extras=new JSONObject(new String(
                    Files.readAllBytes(Paths.get("checks","fixtures",synthetic)),StandardCharsets.UTF_8));
                String photo=result.usedMedia().iterator().next();
                DiaryModel imported=streamed(bytes(extras.toString()));
                ck(imported.root.getInt("version")==v &&
                    array(imported.list("expensesV2").get(0),"photos").getString(0).equals(photo) &&
                    time(imported.list("todosV2").get(0),"due")==BASE+7_200_000,
                    "extended iOS v"+v+" gift media attaches and todo time remains exact");
                if(v==3){
                    ck(imported.archivedAt()==APPLE_EPOCH+733023600875L &&
                        time(imported.list("dates").get(0),"dateEnd")==APPLE_EPOCH+733022999625L,
                        "iOS v3 archive and date end both convert Apple epoch");
                    DiaryModel upgraded=DiaryModel.read(extras.toString());
                    DiaryModel reopened=DiaryModel.read(upgraded.root.toString());
                    ck(upgraded.archivedAt()==reopened.archivedAt() && time(upgraded.list("dates").get(0),"dateEnd")==
                        time(reopened.list("dates").get(0),"dateEnd"),"Android reopen does not convert new dates twice");
                    put(extras,"version",6);
                    rejected(()->streamed(bytes(extras.toString())),"unsupported iOS backup v6 rejected instead of downgraded");
                }
            }
        }
        String text=new String(Files.readAllBytes(fixture(1)),StandardCharsets.UTF_8);
        JSONObject corrupt=new JSONObject(text);
        JSONObject media=corrupt.getJSONObject("media");
        String key=media.keys().next(), data=media.getString(key);
        put(media,key,data+"AA");
        rejected(()->streamed(bytes(corrupt.toString())),"extra data after Base64 padding rejected");
        put(media,key,"");
        rejected(()->streamed(bytes(corrupt.toString())),"truncated JPEG rejected");
        rejected(()->streamed(bytes(text+"garbage")),"trailing data after top-level JSON rejected");
        rejected(()->streamed(bytes(text.replace("\"created\"", "\"version\":1,\"created\""))),"duplicate top-level format fields rejected");
    }

    static void nativeApple5() throws Exception {
        Path path=Paths.get("checks","fixtures","ios-v5-native.json");
        JSONObject original=new JSONObject(new String(Files.readAllBytes(path),StandardCharsets.UTF_8));
        DiaryModel recovered;
        try(InputStream in=Files.newInputStream(path)){recovered=streamed(in);}
        JSONObject date=recovered.list("dates").get(0), gift=recovered.list("expensesV2").get(0);
        ck(recovered.root.getInt("version")==3 && FORMAT.equals(str(recovered.root,"format")),
            "Apple v5 is normalized to canonical Android v3 (not reset to v1)");
        ck(recovered.archivedAt()==1768127057789L && time(date,"when")==1768123456789L &&
            time(date,"dateEnd")==1768127056789L && date.optBoolean("expenseReminder") && !date.has("endsAt"),
            "native v5 profile archive and date end are converted once");
        ck(recovered.list("dates").get(1).optBoolean("noExpense") &&
            array(date,"photoAdded").getLong(1)==1768123459789L,
            "v5 no-expense marker and per-photo Apple timestamp are preserved");
        ck("0.000001".equals(str(gift,"amount")) && "18.5".equals(str(date,"cost")) &&
            recovered.list("special").get(0).optBoolean("notify"),"numeric money, reminder aliases and ASCII micros retain value");
        ck(recovered.usedMedia().size()==1 && array(gift,"photos").length()==1 &&
            array(recovered.list("wishes").get(0),"photos").length()==1 &&
            array(recovered.list("goals").get(0),"tasks").length()==1 &&
            recovered.list("plans").get(0).optInt("durationMinutes")==75 &&
            recovered.list("journals").get(0).has("unlock"),
            "same photo can be shared by several collections and v5 optional metadata is retained");
        ck(!recovered.profile().has("locked") && !recovered.list("plans").get(0).has("calendarLink"),
            "portable backup does not import device lock or Apple Calendar authority");

        try(InputStream in=Files.newInputStream(Paths.get("checks","fixtures","ios-v4-shaped.json"))){
            DiaryModel v4=streamed(in);
            ck(!v4.archived() && v4.usedMedia().size()==1 && time(v4.list("dates").get(0),"when")==1768123456789L,
                "Apple v4 shape accepts portable dates, photos and expenses");
        }
        JSONObject snapshot=original.getJSONObject("snapshot"), rootDate=snapshot.getJSONArray("dates").getJSONObject(0);
        put(rootDate,"dateEnd",time(rootDate,"endsAt")+600);
        rejected(()->streamed(bytes(original.toString())),"v5 disagreeing date aliases fail rather than silently using one");
        rootDate.remove("dateEnd");
        JSONObject media=original.getJSONObject("media");
        String mediaID=media.keys().next(), photo=media.getString(mediaID);
        put(media,mediaID.toLowerCase(java.util.Locale.ROOT),photo);
        rejected(()->streamed(bytes(original.toString())),"duplicate UUID spelling fails in portable attachments");
        media.remove(mediaID);
        ck(streamed(bytes(original.toString())).usedMedia().contains(mediaID),"mixed-case portable image references resolve to canonical uppercase");
        put(media,id(),photo);
        rejected(()->streamed(bytes(original.toString())),"unreferenced backup photos are rejected by the portable contract");

        ByteArrayOutputStream output=new ByteArrayOutputStream();
        DiaryBackup.write(recovered,output,key->new ByteArrayInputStream(java.util.Base64.getDecoder().decode(photo)));
        DiaryModel reopened=streamed(new ByteArrayInputStream(output.toByteArray()));
        ck(reopened.archivedAt()==recovered.archivedAt() && time(reopened.list("dates").get(0),"dateEnd")==time(date,"dateEnd"),
            "canonical v3 round-trip does not convert Apple seconds twice");
        ck(new JSONObject(output.toString("UTF-8")).getJSONObject("snapshot").getJSONArray("expensesV2")
                    .getJSONObject(0).get("amount") instanceof String,
            "canonical Android file emits money as ASCII strings");
    }

    static void big() throws Exception {
        DiaryModel source=new DiaryModel();
        String rec=id();
        source.save("journals",object("id",rec,"title","大容量照片","body","test","when",BASE));
        for(int i=0;i<10;i++) source.addPhotos("journals",rec,Collections.singletonList(id()));
        Path backing=Files.createTempFile("partner-big-",".json");
        try {
            try(OutputStream wire=Files.newOutputStream(backing)){
                DiaryBackup.write(source,wire,(key)->new InputStream(){
                    int offset;
                    @Override public int read(){
                        int next=offset++;
                        return next>=BIG_PHOTO?-1:next==0?255:next==1?216:0;
                    }
                    @Override public int read(byte[] b,int off,int len) {
                        if(len==0)return 0;
                        if(offset>=BIG_PHOTO)return -1;
                        int n=Math.min(len,BIG_PHOTO-offset);
                        Arrays.fill(b,off,off+n,(byte)0);offset+=n;return n;
                    }
                });
            }
            ck(Files.size(backing)>72L*1024*1024,"streamed legacy-readable JSON export exceeds old 72 MiB ceiling");
            try(InputStream in=Files.newInputStream(backing)){
                DiaryModel backup=streamed(in);
                ck(backup.usedMedia().equals(source.usedMedia()),"over-72 MiB backup imports with tiny metadata and all photo references");
            }
        }finally {Files.deleteIfExists(backing);}
    }

    static byte[] encrypt(byte[] data,char[] password) throws Exception {
        ByteArrayOutputStream wire=new ByteArrayOutputStream();
        try(OutputStream out=BackupCipher.encrypt(wire,password)){out.write(data);}
        return wire.toByteArray();
    }
    static byte[] decrypt(byte[] wire,char[] password) throws Exception {
        ByteArrayOutputStream data=new ByteArrayOutputStream();
        try(InputStream in=BackupCipher.decrypt(new ByteArrayInputStream(wire),password)){
            byte[] scratch=new byte[8192];for(int n;(n=in.read(scratch))!=-1;)data.write(scratch,0,n);
        }
        return data.toByteArray();
    }
    static void cipher() throws Exception {
        char[] p="样例 non-ASCII 🧪 passphrase".toCharArray();
        byte[] original=new byte[BackupCipher.FRAME*2+13];
        new java.util.Random(22).nextBytes(original);
        try{
            byte[] wire=encrypt(original,p);
            ck(BackupCipher.recognizes(Arrays.copyOf(wire,BackupCipher.MAGIC_SIZE))
                && Arrays.equals(decrypt(wire,p),original),"PBKDF2/AES-GCM preserves a Unicode passphrase round trip across three frames");
            ck(!Arrays.equals(wire,encrypt(original,p)),"fresh random salt and nonce avoid deterministic encrypted exports");
            rejected(()->decrypt(wire,"错误口令".toCharArray()),"wrong backup password authenticated and rejected");
            byte[] damaged=wire.clone();damaged[100]^=0x01;
            rejected(()->decrypt(damaged,p),"ciphertext bit flip is rejected");
            byte[] shuffled=wire.clone();
            int header=BackupCipher.MAGIC_SIZE+16+8, frame=4+BackupCipher.FRAME+BackupCipher.TAG;
            System.arraycopy(wire,header+frame,shuffled,header,frame);
            System.arraycopy(wire,header,shuffled,header+frame,frame);
            rejected(()->decrypt(shuffled,p),"reordering frames is rejected by indexing and authentication");
            rejected(()->decrypt(Arrays.copyOf(wire,wire.length-20),p),"authenticated final marker detects even clean final-frame truncation");
            rejected(()->decrypt(Arrays.copyOf(wire,wire.length+1),p),"trailing data after cipher EOF is rejected");
            byte[] data=Files.readAllBytes(fixture(3));
            try(InputStream in=BackupCipher.decrypt(new ByteArrayInputStream(encrypt(data,p)),p)){
                ck(streamed(in).root.getInt("version")==3,"streamed parser authenticates entire encrypted backup before returning a model");
            }
        }finally {Arrays.fill(p,'\0');}
    }
    public static void main(String[] args) throws Exception {ios();nativeApple5();big();cipher();}
}
