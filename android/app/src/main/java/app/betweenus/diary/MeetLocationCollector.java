package app.betweenus.diary;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Foreground-only location sensor for user-authorized, separately authenticated sessions. */
final class MeetLocationCollector {
    enum EndReason { STOPPED, BACKGROUND, EXPIRED, PERMISSION_DENIED, PERMISSION_CHANGED, UNAVAILABLE }
    interface Delegate {
        void onFix(UUID sessionId, MeetLocationFix fix);
        void onEnd(UUID sessionId, EndReason reason);
    }
    private static final long MS_TO_NS = 1_000_000L;
    private static final long UPDATE_INTERVAL_MS = 4_000L;
    private final Activity host;
    private final LocationManager sensor;
    private final int permissionRequestCode;
    private final Delegate delegate;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Session session;
    private LocationListener listener;

    private static final class Session {
        final UUID id;
        final long startNanos, deadlineNanos;
        final boolean preferPrecise;
        boolean waitingPermission;
        int activePermissionLevel;
        long lastFixNanos, lastSentNanos;

        Session(UUID id, int durationSeconds, boolean preferPrecise) {
            this.id = id;
            this.preferPrecise = preferPrecise;
            this.startNanos = SystemClock.elapsedRealtimeNanos();
            this.deadlineNanos = startNanos + durationSeconds * 1_000_000_000L;
        }
    }

    MeetLocationCollector(Activity host, int permissionRequestCode, Delegate delegate) {
        this.host = Objects.requireNonNull(host);
        this.sensor = (LocationManager) host.getSystemService(Context.LOCATION_SERVICE);
        this.permissionRequestCode = permissionRequestCode;
        this.delegate = Objects.requireNonNull(delegate);
    }

    /** Call in the foreground, only from the user's explicit share button/confirmation. */
    boolean start(UUID id, int durationSeconds, boolean preferPrecise) {
        checkMain();
        if (id == null || session != null || durationSeconds < 1 || durationSeconds > 1_800
                || host.isFinishing() || host.isDestroyed()) {
            return false;
        }
        Session current = new Session(id, durationSeconds, preferPrecise);
        session = current;
        main.postDelayed(pulse, 1_000);
        if (permissionLevel() == 0) {
            current.waitingPermission = true;
            // Android 12+ requires requesting both together when fine is needed.
            String[] permissions = preferPrecise
                    ? new String[]{ Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION }
                    : new String[]{ Manifest.permission.ACCESS_COARSE_LOCATION };
            try {
                host.requestPermissions(permissions, permissionRequestCode);
            } catch (RuntimeException unavailable) {
                finish(EndReason.UNAVAILABLE);
            }
        } else {
            begin(current); // Existing approximate permission is honored, never silently upgraded.
        }
        return session == current;
    }

    /** Call from the Activity's ordinary permission callback. */
    boolean onRequestPermissionsResult(int requestCode) {
        checkMain();
        if (permissionRequestCode != requestCode) return false;
        Session current = session;
        if (current == null || !current.waitingPermission) return true;
        current.waitingPermission = false;
        if (permissionLevel() == 0) {
            finish(EndReason.PERMISSION_DENIED);
        } else if (host.hasWindowFocus()) {
            begin(current);
        }
        // If the dialog still has focus, onHostWindowFocusChanged(true) begins it.
        return true;
    }

    void onHostWindowFocusChanged(boolean hasFocus) {
        checkMain();
        Session current = session;
        if (current == null || !hasFocus || current.waitingPermission) return;
        if (listener == null) begin(current);
        else verify(current);
    }

    void onHostStopped() {
        checkMain();
        finish(EndReason.BACKGROUND);
    }

    /** Call on lock, explicit stop, unlink, or account changes. */
    void stop() {
        checkMain();
        finish(EndReason.STOPPED);
    }

    private int permissionLevel() {
        if (host.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) return 2;
        if (host.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) return 1;
        return 0;
    }

    private final Runnable pulse = new Runnable() {
        @Override public void run() {
            Session current = session;
            if (current == null || !verify(current)) return;
            if (listener != null && !hasProviderFor(current)) {
                finish(EndReason.UNAVAILABLE);
                return;
            }
            main.postDelayed(this, 1_000);
        }
    };

    private boolean verify(Session current) {
        if (current != session) return false;
        if (SystemClock.elapsedRealtimeNanos() >= current.deadlineNanos) {
            finish(EndReason.EXPIRED);
            return false;
        }
        if (host.isFinishing() || host.isDestroyed()) {
            finish(EndReason.BACKGROUND);
            return false;
        }
        int level = permissionLevel();
        if (current.activePermissionLevel != 0 && current.activePermissionLevel != level) {
            finish(level == 0 ? EndReason.PERMISSION_DENIED : EndReason.PERMISSION_CHANGED);
            return false;
        }
        return true;
    }

    private boolean eligible(String provider, Session current) {
        if (LocationManager.NETWORK_PROVIDER.equals(provider)) return true;
        if (Build.VERSION.SDK_INT >= 31 && "fused".equals(provider)) return true;
        // Approximate-only sessions must never acquire a fix via GPS.
        return current.preferPrecise && current.activePermissionLevel == 2 && LocationManager.GPS_PROVIDER.equals(provider);
    }

    private boolean hasProviderFor(Session current) {
        if (sensor == null) return false;
        try {
            for (String provider : sensor.getProviders(true)) if (eligible(provider, current)) return true;
        } catch (RuntimeException unavailable) {
            return false;
        }
        return false;
    }

    private void begin(final Session current) {
        if (!verify(current) || listener != null || !host.hasWindowFocus()) return;
        current.activePermissionLevel = permissionLevel();
        if (current.activePermissionLevel == 0) { finish(EndReason.PERMISSION_DENIED); return; }
        if (sensor == null) { finish(EndReason.UNAVAILABLE); return; }
        LocationListener next = new LocationListener() {
            @Override public void onLocationChanged(Location fix) { accept(current, fix); }
            @Override public void onStatusChanged(String provider, int status, Bundle extras) {}
            @Override public void onProviderEnabled(String provider) {}
            @Override public void onProviderDisabled(String provider) {
                if (session == current && !hasProviderFor(current)) finish(EndReason.UNAVAILABLE);
            }
        };
        listener = next;
        int registered = 0;
        try {
            List<String> available = sensor.getProviders(true);
            for (String provider : available) {
                if (!eligible(provider, current)) continue;
                try {
                    sensor.requestLocationUpdates(provider, UPDATE_INTERVAL_MS, 0, next, Looper.getMainLooper());
                    registered++;
                } catch (IllegalArgumentException unreliableProvider) {
                    // Another framework provider may still be able to supply a fix.
                }
            }
        } catch (SecurityException revoked) {
            finish(EndReason.PERMISSION_DENIED);
            return;
        } catch (RuntimeException unstableProvider) {
            finish(EndReason.UNAVAILABLE);
            return;
        }
        if (registered == 0) finish(EndReason.UNAVAILABLE);
    }

    private void accept(Session current, Location location) {
        if (!verify(current) || !host.hasWindowFocus() || location == null || !location.hasAccuracy()) return;
        long now = SystemClock.elapsedRealtimeNanos();
        long captured = location.getElapsedRealtimeNanos();
        if (captured <= current.lastFixNanos
                || (current.lastSentNanos != 0 && now - current.lastSentNanos < UPDATE_INTERVAL_MS * MS_TO_NS)) return;
        MeetLocationFix fix = MeetLocationFix.validate(location.getLatitude(), location.getLongitude(),
                location.getAccuracy(), location.getTime(), captured, current.startNanos,
                now, !current.preferPrecise || current.activePermissionLevel < 2);
        if (fix == null || !ContactLocationWire.timelyFix(fix.capturedAtEpochMillis,System.currentTimeMillis())) return;
        current.lastFixNanos = captured;
        current.lastSentNanos = now;
        delegate.onFix(current.id, fix);
    }

    private void finish(EndReason reason) {
        Session ending = session;
        if (ending == null) return;
        session = null;
        main.removeCallbacks(pulse);
        LocationListener endingListener = listener;
        listener = null;
        if (sensor != null && endingListener != null) {
            try { sensor.removeUpdates(endingListener); }
            catch (RuntimeException ignored) { /* Any late callbacks are generation-checked. */ }
        }
        delegate.onEnd(ending.id, reason);
    }

    private static void checkMain() {
        if (Looper.myLooper() != Looper.getMainLooper()) throw new IllegalStateException("Main thread only");
    }
}
