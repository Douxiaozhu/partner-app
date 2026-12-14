package app.betweenus.diary;

/** Pure, short-lived location value. There is deliberately no persistence API. */
final class MeetLocationFix {
    final double latitude, longitude, horizontalAccuracy;
    final boolean approximate;
    final long capturedAtEpochMillis;

    private MeetLocationFix(double latitude, double longitude, double horizontalAccuracy,
                            boolean approximate, long capturedAtEpochMillis) {
        this.latitude = latitude;
        this.longitude = longitude;
        this.horizontalAccuracy = horizontalAccuracy;
        this.approximate = approximate;
        this.capturedAtEpochMillis = capturedAtEpochMillis;
    }

    static MeetLocationFix validate(double latitude, double longitude, double horizontalAccuracy,
                     long capturedAtEpochMillis, long capturedElapsedNanos, long startElapsedNanos,
                     long nowElapsedNanos, boolean approximate) {
        if (!ContactLocationWire.validFix(latitude,longitude,horizontalAccuracy,capturedAtEpochMillis)
                || startElapsedNanos <= 0 || capturedElapsedNanos < startElapsedNanos
                || nowElapsedNanos < capturedElapsedNanos || nowElapsedNanos - capturedElapsedNanos > 30_000_000_000L) {
            return null;
        }
        if (approximate) {
            // Extra protection against releasing a precise sample during a permission downgrade.
            return new MeetLocationFix(approximateCoordinate(latitude), approximateCoordinate(longitude),
                    Math.max(4_000d, horizontalAccuracy), true, capturedAtEpochMillis);
        }
        return new MeetLocationFix(latitude, longitude, horizontalAccuracy, false, capturedAtEpochMillis);
    }

    private static double approximateCoordinate(double degrees) {
        return Math.copySign(Math.floor(Math.abs(degrees) * 50 + 0.5) / 50, degrees);
    }
}
