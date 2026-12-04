package cn.local.studyreminder;

public final class GrowthRulesTest {
    private static final long HOUR = 3600000L;

    public static void main(String[] args) {
        verifyBoundary(HOUR, GrowthRules.SLEEP, GrowthRules.WAKE);
        verifyBoundary(5 * HOUR, GrowthRules.WAKE, GrowthRules.AWAKE);
        verifyBoundary(15 * HOUR, GrowthRules.AWAKE, GrowthRules.ASCEND);
        if (GrowthRules.stage(40 * HOUR) != GrowthRules.ASCEND) throw new AssertionError("Stage overflow");
        if (GrowthRules.valid(null) || GrowthRules.valid("unknown")) throw new AssertionError("Unknown constellation");
        GrowthRules.Constellation[] constellations = GrowthRules.Constellation.values();
        if (constellations.length != 16 || !GrowthRules.valid("cygnus") || !GrowthRules.valid("orion")) {
            throw new AssertionError("Incomplete constellation catalog");
        }
        java.util.Set<String> names = new java.util.HashSet<>();
        for (GrowthRules.Constellation constellation : constellations) {
            if (GrowthRules.Constellation.find(constellation.id) != constellation || !names.add(constellation.name)) {
                throw new AssertionError("Duplicate constellation " + constellation.id);
            }
        }
        long boundary = GrowthRules.BUCKET_MS;
        if (GrowthRules.bucketEnd(boundary - 1) != boundary
                || GrowthRules.bucketEnd(boundary) != boundary * 2
                || GrowthRules.SETTLE_DELAY_MS <= StatsTimeline.MAX_POLL_GAP_MS) {
            throw new AssertionError("Invalid settlement windows");
        }
        System.out.println("GrowthRules tests passed.");
    }

    private static void verifyBoundary(long millis, int before, int after) {
        if (GrowthRules.stage(millis - 1000) != before || GrowthRules.stage(millis - 1) != before
                || GrowthRules.stage(millis) != after || GrowthRules.stage(millis + 1) != after) {
            throw new AssertionError("Incorrect growth threshold at " + millis);
        }
    }
}
