package app.betweenus.diary;

/** Main-thread policy. The serial worker also checks its foreground lease before each operation. */
final class JournalSchedule {
    /** Dialogs may have their own dismissal listeners. Retire old references
     * without replacing those listeners or dropping forms hidden for a picker. */
    static <T> boolean hasOpenDialogs(java.util.List<T> tracked,java.util.List<T> suspended,
                                      java.util.function.Predicate<T> showing){
        tracked.removeIf(d->!showing.test(d)&&!suspended.contains(d));
        return !tracked.isEmpty();
    }
    private volatile long foreground;
    private long runningForeground;
    private long edits, startedEdits;
    private long nextPoll, rateLimit, nextManual;
    // A short outage gets one early retry, followed by the same bounded
    // delays as the iPhone. A successful poll returns to the normal interval.
    private static final long[] DELAY_MS={16_000L,6_000L,16_000L,32_000L,64_000L};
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
        if (changed) {networkFailures=0;wake();}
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
            // A failure from the previous link must not consume the new link's first retry.
            networkFailures=networkFailure && !wakePending && !throttled
                ? Math.min(DELAY_MS.length-1,networkFailures+1) : 0;
            nextPoll=now+((wakePending || more) ? 225L : DELAY_MS[networkFailures]);
        }
        return remaining(now);
    }
}
