package app.betweenus.diary;

import java.util.Arrays;
import static app.betweenus.diary.ConversationLayout.Trailing.*;

public final class ConversationLayoutTest {
    private static int assertions;
    public static void main(String[] args){
        check(ConversationLayout.CHAT_HUB==5,"returns to the actual permanent Chat tab");
        check(ConversationLayout.returnToHub(true,false),"hardware back/cancel on chat reaches its hub");
        check(ConversationLayout.returnToHub(false,true),"legitimate conversation result restores hub");
        check(!ConversationLayout.returnToHub(false,false),"location activity cannot redirect to Chat");
        tail(false,false,false,false,SEND);
        tail(true,false,false,false,SEND);
        tail(false,true,false,false,RETRY);
        tail(false,false,true,false,CAMERA);
        tail(false,false,false,true,VOICE);
        tail(false,false,true,true,CAMERA,VOICE);
        tail(true,false,true,true,SEND);
        tail(false,true,true,true,RETRY);
        check(ConversationLayout.bottomSpace(24,15,0)==24,"bottom system navigation remains clear");
        check(ConversationLayout.bottomSpace(0,18,0)==18,"mandatory swipe region remains clear");
        check(ConversationLayout.bottomSpace(24,15,260)==260,"IME and bars are not counted twice");
        check(ConversationLayout.bottomSpace(0,0,0)==0,"optional insets do not create dead space");
        ContactResumePolicy.OneDraft<String> drafts=new ContactResumePolicy.OneDraft<>();
        drafts.hold("verified-account/pair/key","retained draft",5);
        drafts.expire(50);
        check("retained draft".equals(drafts.takeVerified("verified-account/pair/key",50)),"ordinary Back keeps same scope draft");
        drafts.hold("verified-account/pair/key","block wrong peer",5);
        check(drafts.takeVerified("different-account/pair/key",50)==null,"another scope never receives draft");
        drafts.hold("verified-account/pair/key","remove when idle",10);
        drafts.expire(10+ContactResumePolicy.OneDraft.TTL);
        check(drafts.takeVerified("verified-account/pair/key",11)==null,"idle clock actively releases retained draft");
        System.out.println("PASS "+assertions+" native chat layout/navigation contracts, composer capability states and ephemeral draft test cases");
    }
    private static void tail(boolean text,boolean pending,boolean camera,boolean voice,ConversationLayout.Trailing... expected){
        check(Arrays.equals(ConversationLayout.trailing(text,pending,camera,voice),expected),"trailing actions require real capabilities");
    }
    private static void check(boolean condition,String message){
        assertions++;
        if(!condition)throw new AssertionError(message);
    }
}
