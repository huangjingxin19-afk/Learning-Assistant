package cn.local.studyreminder;

final class GrowthRules {
    static final String CYGNUS = "cygnus", ORION = "orion";
    static final int SLEEP = 0, WAKE = 1, AWAKE = 2, ASCEND = 3;
    private static final long HOUR = 3600000L;
    private static final long[] THRESHOLDS = {0, HOUR, 5 * HOUR, 15 * HOUR};
    static final long BUCKET_MS = 5000;
    // UsageMonitor can deliver corrections after StudyTimer has booked the same elapsed time.
    static final long SETTLE_DELAY_MS = StatsTimeline.MAX_POLL_GAP_MS + 5000;

    private GrowthRules() {}

    static boolean valid(String id) { return CYGNUS.equals(id) || ORION.equals(id); }

    static int stage(long millis) {
        for (int stage = ASCEND; stage > SLEEP; stage--) {
            if (millis >= THRESHOLDS[stage]) return stage;
        }
        return SLEEP;
    }

    static long threshold(int stage) { return THRESHOLDS[stage]; }

    static long bucketEnd(long elapsed) { return (elapsed / BUCKET_MS + 1) * BUCKET_MS; }
}
