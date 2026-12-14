package app.betweenus.diary;

/** Policy for a previously authenticated Activity. Being unlocked is never persisted. */
final class AppLockRules {
    private AppLockRules() {}

    static int graceSeconds(int seconds) {
        return seconds==30||seconds==60||seconds==300?seconds:0;
    }

    static boolean externalInWindow(long fromLaunchMillis) {
        return fromLaunchMillis>=0&&fromLaunchMillis<120_000L;
    }

    static boolean matchesExternalResult(int launched,int returned){
        return launched>=0&&launched==returned;
    }

    /** externalReturn means a matching result from the app's own launch within two minutes. */
    static boolean shouldLock(boolean enabled,int settingSeconds,long awayMillis,boolean externalReturn) {
        if(!enabled)return false;
        if(awayMillis<0)return true;
        if(externalReturn)return false;
        return awayMillis>=graceSeconds(settingSeconds)*1000L;
    }
}
