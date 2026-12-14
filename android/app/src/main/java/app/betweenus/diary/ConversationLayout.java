package app.betweenus.diary;

/** Decisions shared by native layout and host-side regression tests. */
final class ConversationLayout {
    static final int CHAT_HUB=5;
    static final String RETURN_TO_HUB="partner.returnToChatHub";
    enum Trailing { SEND, RETRY, CAMERA, VOICE }
    private ConversationLayout(){}
    static boolean returnToHub(boolean launchedFromHub,boolean finishedConversation){
        return launchedFromHub||finishedConversation;
    }
    static Trailing[] trailing(boolean message,boolean retry,boolean camera,boolean voice){
        if(retry)return new Trailing[]{Trailing.RETRY};
        if(message||!camera&&!voice)return new Trailing[]{Trailing.SEND};
        if(camera&&voice)return new Trailing[]{Trailing.CAMERA,Trailing.VOICE};
        return new Trailing[]{camera?Trailing.CAMERA:Trailing.VOICE};
    }
    static int bottomSpace(int bars,int gestures,int keyboard){
        return Math.max(0,Math.max(bars,Math.max(gestures,keyboard)));
    }
}
