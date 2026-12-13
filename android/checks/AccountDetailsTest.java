package app.betweenus.diary;

import org.json.JSONObject;

public final class AccountDetailsTest {
    static int total;
    static void check(boolean value) {total++;if(!value)throw new AssertionError("account case "+total);}
    interface Action {void run()throws Exception;}
    static void reject(Action a)throws Exception {
        try {a.run();throw new AssertionError("accepted invalid account data");}
        catch(IllegalArgumentException|SyncPilot.Problem expected) {total++;}
    }
    public static void main(String[] args)throws Exception {
        check(AccountDetails.needsOnboarding(false,false,false));
        check(!AccountDetails.needsOnboarding(true,false,false));
        check(!AccountDetails.needsOnboarding(false,true,false));
        check(!AccountDetails.needsOnboarding(false,false,true));
        check(AccountDetails.name("  双方都叫小满  ").equals("双方都叫小满"));
        check(AccountDetails.name("é").equals("é"));
        check(AccountDetails.name("💗").equals("💗"));
        reject(()->AccountDetails.name("x\ny"));
        reject(()->AccountDetails.name("M\u202E"));
        reject(()->AccountDetails.name(" "));
        reject(()->AccountDetails.name("012345678901234567890123456789012"));
        check(AccountDetails.number("123456").equals("123456"));
        check(AccountDetails.number("987654321987").equals("987654321987"));
        for(String bad:new String[]{"","0123456","12345","1234567890123","１２３４５６","123 456","12E345","A12345"})
            reject(()->AccountDetails.number(bad));
        check(AccountDetails.identifier("  Old_User ").equals("old_user"));
        check(AccountDetails.identifier(" 999999 ").equals("999999"));
        AccountDetails profile=AccountDetails.create("小满","123456",null);
        check(profile.wire().isNull("avatar"));
        check(AccountDetails.read(profile.wire()).complete());
        check(!AccountDetails.read(new JSONObject().put("displayName",JSONObject.NULL).put("accountNumber",JSONObject.NULL)
            .put("avatar",JSONObject.NULL)).complete());
        for(String bad:new String[]{"data:image/jpeg;base64,/9j/2Q==","/9j/2Q==","not-base64","a".repeat(100004)})
            reject(()->AccountDetails.checkedAvatar(bad));
        reject(()->AccountDetails.read(new JSONObject()));
        System.out.println("AccountDetailsTest: "+total+" account checks passed");
    }
}
