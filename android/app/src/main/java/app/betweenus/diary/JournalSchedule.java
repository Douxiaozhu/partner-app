package app.betweenus.diary;

/** Main-thread policy. The serial worker also checks its foreground lease before each operation. */
final class JournalSchedule {
    private volatile long foreground;
    private long runningForeground;
    private long edits, startedEdits;
    private long nextPoll, rateLimit, nextManual;
    private int networkFailures;
    private boolean wakePending;
    private Object network;
    private boolean validated;

    void stopped() {
        foreground++;
        network=null;
    }

    void wake() {
        wakePending=true;
        nextPoll=0;
    }

    void saved() {
        edits++;
        wake();
    }

    boolean throttled(long now) { return now < rateLimit; }

    // Manual refresh may skip the polling interval, never server backoff. Join
    // any current request without scheduling an extra pull on its completion.
    boolean requestNow(long now,boolean inFlight) {
        if (throttled(now) || now < nextManual) return false;
        nextManual=now+1_500L;
        if (!inFlight) wake();
        return true;
    }

    // A usable default network may never be marked VALIDATED. Neither signal
    // proves that the journal service is reachable; it only schedules a pull.
    boolean networkChanged(Object current, boolean internet, boolean verified) {
        if (!internet) {
            if (current.equals(network)) network=null;
            return false;
        }
        boolean changed=!current.equals(network) || (verified && !validated);
        network=current;
        validated=verified;
        if (changed) wake();
        return changed;
    }

    long remaining(long now) {
        return Math.max(0,Math.max(nextPoll,rateLimit)-now);
    }

    void begin() {
        runningForeground=foreground;
        startedEdits=edits;
        wakePending=false;
    }

    boolean active() { return runningForeground==foreground; }
    boolean canDisplay() { return active() && startedEdits==edits; }

    long finish(long now,boolean throttled,boolean networkFailure,boolean more) {
        // A wake arriving while a request is in flight survives its completion.
        // Server throttling always wins, including across stop/start transitions.
        if (throttled) rateLimit=now+70_000L;
        if (active()) {
            networkFailures=networkFailure ? Math.min(2,networkFailures+1) : 0;
            nextPoll=now+((wakePending || more) ? 225L : (16_000L << networkFailures));
        }
        return remaining(now);
    }
}
