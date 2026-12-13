package app.betweenus.diary;

import static app.betweenus.diary.Enrollment.Step.*;
import static app.betweenus.diary.Enrollment.Field.*;

public final class EnrollmentTest {
    private static int total;
    private static void check(Enrollment.Step step,String name,String id,String first,String again,Enrollment.Field expected) {
        char[] a=first.toCharArray(),b=again.toCharArray();
        Enrollment.Issue result=Enrollment.check(step,name,id,a,b);
        if((result==null?null:result.field)!=expected || (result!=null&&result.message.isEmpty()) ||
            !java.util.Arrays.equals(a,first.toCharArray())||!java.util.Arrays.equals(b,again.toCharArray()))
            throw new AssertionError("Form check "+total);
        AccountPassword.clear(a);AccountPassword.clear(b);total++;
    }
    public static void main(String[] args) {
        String p="abcdefghijkl", number="123456";
        check(IDENTITY," ","","","",NAME);
        check(IDENTITY,"one","012345","","",NUMBER);
        check(IDENTITY,"one","1234567890123","","",NUMBER);
        check(IDENTITY,"木木",number,"","",null);
        check(PASSWORD,"木木",number,"01234","01234",SECRET);
        check(PASSWORD,"木木",number,"061428","061428",null);
        check(PASSWORD,"木木",number,"061428","061429",CONFIRM);
        check(PASSWORD,"木木",number,"12345🌐","12345🌐",null);
        check(LOGIN,"",number,"061428","",null);
        check(LOGIN,"",number,"12345","",SECRET);
        check(PASSWORD,"木木",number,p,p+"x",CONFIRM);
        check(PASSWORD,"木木",number,p,p,null);
        check(PASSWORD,"木木",number,"é"+p,"e\u0301"+p,null);
        check(PASSWORD,"木木",number,"中".repeat(86),p,SECRET);
        check(LOGIN,"",number,p,"",null);
        check(LOGIN,"","12345",p,"",NUMBER);
        check(RECOVERY,"","guest_1","a".repeat(64),"",null);
        check(RECOVERY,"",number,"a".repeat(63),"",SECRET);
        check(RECOVERY,"","!!!","a".repeat(64),"",NUMBER);
        System.out.println(total+" enrollment validation and field preservation checks passed");
    }
}
