package app.betweenus.diary;

public final class AppLockRulesTest {
    private static int checks;
    private static void check(boolean passed){
        if(!passed)throw new AssertionError("Lock case "+(checks+1));
        checks++;
    }
    public static void main(String[] args){
        if(!AppLockRules.matchesExternalResult(301,301)||AppLockRules.matchesExternalResult(301,302)||AppLockRules.matchesExternalResult(-1,-1))
            throw new AssertionError("only a result from the exact active picker can unlock its suspended form");

        check(!AppLockRules.shouldLock(false,0,999999L,false));
        check(AppLockRules.shouldLock(true,0,0,false));
        check(!AppLockRules.shouldLock(true,30,29999,false));
        check(AppLockRules.shouldLock(true,30,30000,false));
        check(!AppLockRules.shouldLock(true,60,59999,false));
        check(!AppLockRules.shouldLock(true,300,299999,false));
        check(AppLockRules.shouldLock(true,300,300000,false));
        check(AppLockRules.shouldLock(true,17,1,false));
        check(!AppLockRules.shouldLock(true,0,119999,true));
        check(AppLockRules.shouldLock(true,0,120000,false));
        check(AppLockRules.externalInWindow(119999));
        check(!AppLockRules.externalInWindow(120000));
        check(!AppLockRules.externalInWindow(-1));
        check(AppLockRules.shouldLock(true,300,-1,true));
        System.out.println(checks+" app lock checks passed");
    }
}
