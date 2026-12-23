package app.betweenus.diary;

import java.io.*;
import java.nio.file.Files;
import java.util.*;

public final class PrivateBackupTest {
    private interface Work {void run() throws Exception;}
    private static void check(boolean value){if(!value)throw new AssertionError();}
    private static void reject(Work work)throws Exception{
        try{work.run();throw new AssertionError();}catch(IOException expected){}
    }
    private static void recovery(){
        PrivateBackup.Schedule schedule=new PrivateBackup.Schedule();
        schedule.begin();check(!schedule.finish(100,-1));
        check(schedule.delay(200,1200)==19_900);
        schedule.connected();
        check(schedule.delay(200,1200)==1200);
        schedule.begin();schedule.connected();
        check(schedule.finish(2_000,-1)&&schedule.delay(2_000,1200)==1200);
        schedule.begin();schedule.connected();
        check(schedule.finish(4_000,429));
        schedule.connected();
        check(schedule.throttled(93_999)&&!schedule.throttled(94_000)&&schedule.delay(5_000,1200)==89_000);
        schedule.begin();check(!schedule.finish(94_001,0)&&schedule.delay(94_001,5000)==20_000);
        schedule.rateLimited(100_000);schedule.connected();
        check(schedule.delay(101_000,1200)==89_000);
    }
    public static void main(String[] args)throws Exception{
        recovery();
        String key=PrivateBackup.generate(),number="123456";
        check(PrivateBackup.validKey(key)&&!PrivateBackup.generate().equals(key));
        check(!PrivateBackup.validKey("ABCDE123".repeat(8))&&!PrivateBackup.validKey("0".repeat(63)));
        check(PrivateBackup.vault("0".repeat(64)).equals("66687aadf862bd776c8fc18b8e9f8e20089714856ee233b3902a591d0d5f2925"));
        check(AccountLocalCleanup.key("private-backup:user_a","user_a")&&!AccountLocalCleanup.key("private-backup:user_b","user_a"));
        PrivateBackup.State state=new PrivateBackup.State(number,key);
        check(!state.active("session"));
        state.grant="session";
        PrivateBackup.Tracks tracks=new PrivateBackup.Tracks();
        UUID id=UUID.randomUUID();
        tracks.put(id,Arrays.asList(new DateFootprintSampler.Point(24.0,120.0,12.4,1_700_000_000_000L),
            new DateFootprintSampler.Point(25.0,121.0,11.3,1_700_000_120_000L)));
        File metadata=File.createTempFile("test-backup-",".local");
        try{
            Files.writeString(metadata.toPath(),"private data");
            String stamp=PrivateBackup.stamp(metadata,number,tracks);
            check(stamp.equals(PrivateBackup.stamp(metadata,number,tracks,"")));
            check(!stamp.equals(PrivateBackup.stamp(metadata,number,tracks,"new local capsule")));
            check(state.due("session",stamp)&&!state.due("someone else",stamp));
            reject(()->state.accepted("*",stamp,100));
            state.accepted("\"v1\"",stamp,100);
            PrivateBackup.State stored=PrivateBackup.State.read(number,state.encode());
            check(!stored.due("session",stamp)&&stored.saved==100&&stored.etag.equals("\"v1\""));
            reject(()->PrivateBackup.State.read("654321",state.encode()));
            check(stored.due("session",PrivateBackup.stamp(metadata,number,new PrivateBackup.Tracks())));
            Files.writeString(metadata.toPath(),"changed private data");
            String changed=PrivateBackup.stamp(metadata,number,tracks);
            check(stored.due("session",changed));
            stored.conflict=true;
            check(!PrivateBackup.State.read(number,stored.encode()).due("session",changed));
        }finally{metadata.delete();}
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        PrivateBackup.prefix(bytes,number,tracks);
        byte[] data=bytes.toByteArray();
        check(PrivateBackup.prefix(new ByteArrayInputStream(data),number).get(id).get(1).lon==121.0);
        reject(()->PrivateBackup.prefix(new ByteArrayInputStream(data),"654321"));
        reject(()->PrivateBackup.prefix(new ByteArrayInputStream(data,0,data.length-1),number));
        tracks.put(id,List.of(new DateFootprintSampler.Point(99.0,0.0,1.0,100)));
        reject(()->PrivateBackup.prefix(bytes,number,tracks));
        tracks.put(id,List.of(new DateFootprintSampler.Point(49.0,1.0,1.0,100),
            new DateFootprintSampler.Point(49.0,2.0,1.0,90)));
        reject(()->PrivateBackup.prefix(bytes,number,tracks));
        OutputStream out=PrivateBackup.bounded(OutputStream.nullOutputStream());
        byte[] block=new byte[65536];
        for(int i=0;i<1024;i++)out.write(block);
        reject(()->out.write(1));
        System.out.println("PASS private key generation, raw-byte vault ID, account/session isolation, revisions, track bounds, stream limits");
    }
}
