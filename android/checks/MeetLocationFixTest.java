package app.betweenus.diary;

public final class MeetLocationFixTest {
    private static final long B = 42_000_000_000L;
    private static final long EPOCH = 1_790_000_000_000L;

    public static void main(String[] args) {
        MeetLocationFix exact = test(31.321934, -121.482947, 16, B, B, B, false);
        require(exact != null && exact.latitude == 31.321934 && !exact.approximate);
        MeetLocationFix approximate = test(31.321934, -121.482947, 16, B, B, B, true);
        require(approximate != null && approximate.latitude == 31.32
                && approximate.longitude == -121.48 && approximate.approximate && approximate.horizontalAccuracy == 4_000);
        require(test(31.321934, -121.482947, 6500, B, B, B, true).horizontalAccuracy == 6500);
        require(test(0, 0, 0, B, B, B + 30_000_000_000L, false) != null);
        require(test(0, 0, 0, B, B, B + 30_000_000_001L, false) == null);
        require(test(0, 0, 0, B - 1, B, B, false) == null);
        require(test(0, 0, 0, B + 1, B, B, false) == null);
        require(test(Double.NaN, 0, 1, B, B, B, false) == null);
        require(test(90.0001, 0, 1, B, B, B, false) == null);
        require(test(0, -180.0001, 1, B, B, B, false) == null);
        require(test(0, 0, -1, B, B, B, false) == null);
        require(test(0, 0, Double.POSITIVE_INFINITY, B, B, B, false) == null);
        require(MeetLocationFix.validate(0,0,0,Long.MAX_VALUE,B,B,B,false) == null);
        require(test(-90, 180, 0, B, B, B, true) != null);
        require(test(0,0,100_000,B,B,B,false)==null);
        System.out.println("15 Java checks passed: precise/approximate, accuracy, stale, pre-consent, future and malformed fixes");
    }

    private static MeetLocationFix test(double lat,double lon,double accuracy,long captured,long start,long now,boolean approximate) {
        return MeetLocationFix.validate(lat, lon, accuracy, EPOCH, captured, start, now, approximate);
    }

    private static void require(boolean condition) { if (!condition) throw new AssertionError(); }
}
