package cn.local.studyreminder;

final class GrowthRules {
    enum Constellation {
        CYGNUS("cygnus", "天鹅座"), ORION("orion", "猎户座"),
        LEO("leo", "狮子座"), PEGASUS("pegasus", "飞马座"), LYRA("lyra", "天琴座"),
        SCORPIUS("scorpius", "天蝎座"), DRACO("draco", "天龙座"), PHOENIX("phoenix", "凤凰座"),
        AQUILA("aquila", "天鹰座"), ANDROMEDA("andromeda", "仙女座"), CASSIOPEIA("cassiopeia", "仙后座"),
        LUPUS("lupus", "豺狼座"), CETUS("cetus", "鲸鱼座"), VIRGO("virgo", "室女座"),
        URSA_MAJOR("ursa_major", "大熊座"), CORONA_BOREALIS("corona_borealis", "北冕座");

        final String id, name;

        Constellation(String id, String name) {
            this.id = id;
            this.name = name;
        }

        static Constellation find(String id) {
            for (Constellation candidate : values()) if (candidate.id.equals(id)) return candidate;
            return null;
        }
    }
    static final int SLEEP = 0, WAKE = 1, AWAKE = 2, ASCEND = 3;
    private static final long HOUR = 3600000L;
    private static final long[] THRESHOLDS = {0, HOUR, 5 * HOUR, 15 * HOUR};
    static final long BUCKET_MS = 5000;
    // UsageMonitor can deliver corrections after StudyTimer has booked the same elapsed time.
    static final long SETTLE_DELAY_MS = StatsTimeline.MAX_POLL_GAP_MS + 5000;

    private GrowthRules() {}

    static boolean valid(String id) { return Constellation.find(id) != null; }

    static int stage(long millis) {
        for (int stage = ASCEND; stage > SLEEP; stage--) {
            if (millis >= THRESHOLDS[stage]) return stage;
        }
        return SLEEP;
    }

    static long threshold(int stage) { return THRESHOLDS[stage]; }

    static long bucketEnd(long elapsed) { return (elapsed / BUCKET_MS + 1) * BUCKET_MS; }
}
