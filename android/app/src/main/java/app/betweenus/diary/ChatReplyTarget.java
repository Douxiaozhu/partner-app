package app.betweenus.diary;

import java.util.List;
import java.util.function.Function;

/** Retain the existing quote wire; don't guess if older same-text messages are ambiguous. */
final class ChatReplyTarget {
    private ChatReplyTarget(){}
    static ContactChat.Message match(List<ContactChat.Message> rows,long reference,String stableID,
                                     String quote,Function<ContactChat.Message,String> summary){
        ContactChat.Message unique=null;
        boolean ambiguous=false;
        for(ContactChat.Message row:rows){
            if(row.seq>=reference)continue;
            if(stableID!=null){
                if(stableID.equals(row.id))return row;
                continue;
            }
            if(!quote.equals(ContactChat.excerpt(summary.apply(row))))continue;
            if(unique!=null)ambiguous=true;else unique=row;
        }
        return ambiguous?null:unique;
    }
    static boolean swipe(float dx,float dy,float threshold){
        return dx>=threshold&&dx>=Math.abs(dy)*1.55f;
    }
}
