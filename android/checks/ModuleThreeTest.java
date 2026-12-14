package app.betweenus.diary;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;

public final class ModuleThreeTest {
    private static int checks;
    private static void check(boolean ok,String label){
        checks++;
        if(!ok)throw new AssertionError(label);
    }
    public static void main(String[] args)throws Exception{
        String tag=ReminderAuthority.mirrorTag("alice","current-space"), old=ReminderAuthority.mirrorTag("alice","old-space");
        String session=ReminderAuthority.hash("session","current-session"), circle=ReminderAuthority.hash("circle","current-key");
        long at=50,now=60;
        check(!tag.contains("alice")&&!tag.equals(old),"no account text/space collision in tap");
        check(ReminderAuthority.live("alice","alice",session,"current-session",circle,"current-key",true,at,now),"live authorized diary");
        check(!ReminderAuthority.live("alice","bobby",session,"current-session",circle,"current-key",true,at,now),"account switch");
        check(!ReminderAuthority.live("alice","alice",session,"changed-token",circle,"current-key",true,at,now),"session change");
        check(!ReminderAuthority.live("alice","alice",session,"current-session",circle,"changed-key",true,at,now),"key change invalidates");
        check(!ReminderAuthority.live("alice","alice",session,"current-session",circle,"current-key",false,at,now),"missing consent");
        check(!ReminderAuthority.live("alice","alice",session,"current-session",circle,"current-key",true,at,at-1),"clock rolled back");
        check(!ReminderAuthority.live("alice","alice",session,"current-session",circle,"current-key",true,at,at+ReminderAuthority.MAX_AGE),"expired");
        check(!ReminderAuthority.canRoute(tag,ReminderAuthority.LOCAL,tag),"cold start waits for specific mirror");
        check(!ReminderAuthority.canRoute(tag,tag,old)&&!ReminderAuthority.canRoute(null,tag,tag),"stale and revoked deep link");
        check(ReminderAuthority.canRoute(tag,tag,tag),"current tap routes");
        AppLockTrips trips=new AppLockTrips();
        AppLockTrips.Pass correct=trips.issue(16,"AccountActivity",null);
        check(trips.enter("random",16,"AccountActivity")==null,"unverified fresh activity must auth");
        check(trips.enter(correct.token,18,"AccountActivity")==null,"different task never enters");
        check(trips.enter(correct.token,16,"ContactActivity")==null,"different route never enters");
        check(!trips.consumeReturn(correct),"unfinished route not enough");
        check(trips.enter(correct.token,16,"AccountActivity")==correct,"one legitimate trip");
        check(trips.enter(correct.token,16,"AccountActivity")==null,"non-replayable intent");
        check(new AppLockTrips().enter(correct.token,16,"AccountActivity")==null,"new process never grants");
        AppLockTrips.Pass child=trips.issue(16,"ContactActivity",correct);
        check(trips.enter(child.token,16,"ContactActivity")==child,"nested authenticated route");
        trips.depart(child);
        check(trips.consumeReturn(child)&&!trips.consumeReturn(child),"single validated return");
        trips.revoke(correct);
        check(!trips.valid(child),"background invalidates nested passes");
        AppLockTrips.Pass screen=trips.issue(16,"ContactActivity",null);
        trips.enter(screen.token,16,"ContactActivity");trips.depart(screen);trips.screenOff();
        check(!trips.consumeReturn(screen),"screen off invalidates even a finished trip");
        check(AppLockRules.externalInWindow(119_999)&&!AppLockRules.externalInWindow(120_000),"picker/chooser lease bound");
        Path root=Files.createTempDirectory("partner-cleanup-fixture");
        try{
            String space="3c62d064-fe2e-4728-aed1-f8520863dbb1",
                person="94aec1fd-64ad-403f-bcd4-85f645b4b122", peer="44ba2697-1a4f-4330-a043-c1fa78ef29f5";
            String hash=AccountLocalCleanup.chatHash(space,person,peer);
            String untouched=AccountLocalCleanup.chatHash(space,peer,person);
            check(hash.equals(ContactChat.fingerprint("partner-android-chat-history-v1\n"+space+"\n"+person+"\n"+peer)),"legacy and new chat paths");
            check(AccountLocalCleanup.chatHash(space,person,"../bad")==null,"reject unverified legacy path");
            check(AccountLocalCleanup.key("chat-cache:alice:"+hash,"alice")&&!AccountLocalCleanup.key("chat-cache:alice_2:"+hash,"alice")&&
                !AccountLocalCleanup.key("last_session","alice"),"exact account preference scope");
            for(String group:Arrays.asList("paired-journal-v4","journal-v4-outbox","journal-live/journal-v4-outbox",
                "journal-bootstrap/journal-v4-outbox","private-date-footprints-v1")){
                fixture(root.resolve(group+"/alice/item/row"));
                fixture(root.resolve(group+"/bobby/item/row"));
            }
            fixture(root.resolve("between-us.json"));
            fixture(root.resolve("encrypted-chat-v1/"+hash+".sealed"));
            fixture(root.resolve("encrypted-chat-v1/"+hash+".appended"));
            fixture(root.resolve("encrypted-chat-v1/"+untouched+".sealed"));
            AccountLocalCleanup.diary(root,"alice");
            AccountLocalCleanup.chat(root,Collections.singleton(hash));
            for(String group:Arrays.asList("paired-journal-v4","journal-v4-outbox","journal-live/journal-v4-outbox",
                "journal-bootstrap/journal-v4-outbox","private-date-footprints-v1")){
                check(!Files.exists(root.resolve(group+"/alice")),"scoped deletion "+group);
                check(Files.exists(root.resolve(group+"/bobby/item/row")),"other user's untouched "+group);
            }
            check(Files.exists(root.resolve("between-us.json")),"private diary untouched");
            check(!Files.exists(root.resolve("encrypted-chat-v1/"+hash+".sealed")),"legacy cache removed");
            check(!Files.exists(root.resolve("encrypted-chat-v1/"+hash+".appended")),"append cache removed");
            check(Files.exists(root.resolve("encrypted-chat-v1/"+untouched+".sealed")),"unknown chat untouched");
            Files.createSymbolicLink(root.resolve("paired-journal-v4/alice"),root.resolve("paired-journal-v4/bobby"));
            AccountLocalCleanup.diary(root,"alice");
            check(Files.exists(root.resolve("paired-journal-v4/bobby/item/row")),"never follow an account symlink");
        }finally{
            try(java.util.stream.Stream<Path> tree=Files.walk(root)){
                for(Path p:(Iterable<Path>)tree.sorted(java.util.Comparator.reverseOrder())::iterator)Files.deleteIfExists(p);
            }
        }
        System.out.println("Android Module III: "+checks+" scoped reminders, app-lock trips and account-cleanup assertions passed");
    }
    private static void fixture(Path file)throws java.io.IOException{
        Files.createDirectories(file.getParent());Files.write(file,new byte[]{1});
    }
}
