package app.betweenus.diary;

public final class JournalScheduleTest {
    private static void check(boolean valid) { if(!valid)throw new AssertionError(); }
    private static void dialogs(){
        java.util.List<String> open=new java.util.ArrayList<>(java.util.Arrays.asList("dismissed","visible","picker"));
        java.util.List<String> suspended=new java.util.ArrayList<>(java.util.Collections.singleton("picker"));
        check(JournalSchedule.hasOpenDialogs(open,suspended,"visible"::equals));
        check(open.equals(java.util.Arrays.asList("visible","picker")));
        check(JournalSchedule.hasOpenDialogs(open,suspended,d->false));
        check(open.equals(java.util.Collections.singletonList("picker")));
        suspended.clear();
        check(!JournalSchedule.hasOpenDialogs(open,suspended,d->false)&&open.isEmpty());
        open.add("dismissed");
        check(!JournalSchedule.hasOpenDialogs(open,suspended,d->false)&&open.isEmpty());
    }
    private static void manualRefresh() {
        JournalSchedule poll=new JournalSchedule();
        poll.begin();
        check(poll.finish(0,false,true,false)==6000);
        check(poll.requestNow(100,false)&&poll.remaining(100)==0);
        poll.begin();
        check(!poll.requestNow(101,true));
        check(poll.finish(200,false,false,false)==16000);
        check(!poll.requestNow(500,false)&&poll.remaining(500)==15700);
        poll.begin();
        check(poll.requestNow(16220,true));
        check(poll.finish(16250,false,false,false)==16000);
        poll.begin();
        poll.saved();
        check(poll.requestNow(32270,true));
        check(poll.finish(32300,false,false,false)==225);
        poll.begin();
        check(poll.finish(32600,true,false,false)==70000);
        poll.stopped();poll.wake();
        check(poll.throttled(40000)&&!poll.requestNow(40000,false));
        check(!poll.requestNow(102599,false)&&poll.remaining(102599)==1);
        check(poll.requestNow(102600,false)&&poll.remaining(102600)==0);
    }
    public static void main(String[] args) {
        dialogs();
        manualRefresh();
        JournalSchedule poll=new JournalSchedule();
        poll.begin();
        check(poll.finish(100,false,true,false)==6000);
        check(!poll.networkChanged("wifi",false,false));
        check(poll.remaining(200)>0);
        check(poll.networkChanged("wifi",true,false));
        check(poll.remaining(200)==0);
        check(!poll.networkChanged("wifi",true,false));
        poll.begin();
        check(poll.networkChanged("wifi",true,true));
        check(!poll.networkChanged("wifi",true,true));
        check(poll.finish(300,false,true,false)==225);
        poll.begin();
        check(poll.networkChanged("mobile",true,false));
        check(!poll.networkChanged("wifi",false,false));
        check(!poll.networkChanged("mobile",true,false));
        check(poll.finish(600,false,true,false)==225);
        poll.begin();
        poll.saved();
        check(!poll.canDisplay());
        check(poll.finish(900,false,false,false)==225);
        poll.begin();
        check(poll.canDisplay());
        check(poll.finish(1200,false,false,false)==16000);
        poll.wake();
        poll.begin();
        poll.stopped();
        poll.wake();
        check(!poll.active() && !poll.canDisplay());
        check(poll.finish(1300,true,false,false)==70000);
        poll.saved();
        poll.networkChanged("wifi",true,true);
        check(poll.remaining(1400)==69900 && poll.remaining(71300)==0);
        poll.begin();
        check(poll.finish(71400,false,false,true)==225);
        poll.begin();
        check(poll.finish(72000,false,true,false)==6000);
        poll.begin();
        check(poll.finish(78000,false,true,false)==16000);
        poll.begin();
        check(poll.finish(94000,false,true,false)==32000);
        poll.begin();
        check(poll.finish(126000,false,true,false)==64000);
        poll.begin();
        check(poll.finish(190000,false,true,false)==64000);
        poll.begin();
        check(poll.networkChanged("mobile",true,true));
        check(poll.finish(254000,false,true,false)==225);
        poll.begin();
        check(poll.finish(254225,false,true,false)==6000);
        poll.begin();
        check(poll.finish(260225,false,false,false)==16000);
        poll.stopped();
        poll.wake();
        check(poll.remaining(260300)==0);
        System.out.println("PASS: manual refresh, tap coalescing, default network without validation, switching, in-flight wake, late callbacks, edit, resume and rate limit");
    }
}
