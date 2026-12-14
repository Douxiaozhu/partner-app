package app.betweenus.diary;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;

/** Private reminder routing never carries a session, key, title or contact identity in a notification. */
final class ReminderAuthority {
    static final String LOCAL="local";
    static final long MAX_AGE=24L*60*60*1000;
    private ReminderAuthority(){}
    static String hash(String label,String value){
        try{return Base64.getUrlEncoder().withoutPadding().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(("partner-reminder-v1\n"+label+"\n"+value).getBytes(StandardCharsets.UTF_8)));}
        catch(java.security.NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }
    static String mirrorTag(String owner,String space){return hash("diary",owner+"/"+space);}
    static boolean live(String savedOwner,String currentOwner,String savedSession,String currentToken,
                        String savedCircle,String currentCircle,boolean consent,long at,long now){
        return consent&&savedOwner!=null&&savedOwner.equals(currentOwner)&&currentToken!=null&&currentCircle!=null&&
            hash("session",currentToken).equals(savedSession)&&hash("circle",currentCircle).equals(savedCircle)&&
            at>0&&now>=at&&now-at<MAX_AGE;
    }
    static boolean canRoute(String active,String shown,String clicked){
        return active!=null&&active.equals(clicked)&&active.equals(shown);
    }
}
