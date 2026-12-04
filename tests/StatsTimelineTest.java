package cn.local.studyreminder;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import cn.local.studyreminder.StatsTimeline.Manual;
import cn.local.studyreminder.StatsTimeline.Moment;
import cn.local.studyreminder.StatsTimeline.Span;

public final class StatsTimelineTest {
    private static final long MINUTE = 60000;
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    public static void main(String[] args) {
        classifyOverlaps();
        classifyPauseAcrossMidnight();
        keepBookedTimeWhenEntertainmentReplacesStudy();
        splitCalendarDays();
        detectClockChanges();
        resumeObservationAfterPollGap();
        countForegroundVisitsAcrossActivityChanges();
        testStarBoundaries();
        System.out.println("StatsTimeline tests passed.");
    }

    private static void classifyOverlaps() {
        Moment zero = new Moment(0, Instant.parse("2026-12-04T02:00:00Z").toEpochMilli(), SHANGHAI);
        Moment restStart = new Moment(25 * MINUTE, zero.wallAt(25 * MINUTE), SHANGHAI);
        Manual study = new Manual(zero, 25 * MINUTE, StatsTimeline.STUDY);
        Manual rest = new Manual(restStart, 30 * MINUTE, StatsTimeline.REST);
        Totals totals = new Totals(25 * MINUTE, 5 * MINUTE);
        java.util.List<Manual> manual = Arrays.asList(study, rest);
        StatsTimeline.classify(new Span(0, 10 * MINUTE, StatsTimeline.DUAL_USE_APP), zero, manual, totals::add);
        StatsTimeline.classify(new Span(10 * MINUTE, 15 * MINUTE, StatsTimeline.ENTERTAINMENT_APP),
                zero, manual, totals::add);
        StatsTimeline.classify(new Span(15 * MINUTE, 24 * MINUTE, StatsTimeline.STUDY_APP), zero, manual, totals::add);
        StatsTimeline.classify(new Span(24 * MINUTE, 28 * MINUTE, StatsTimeline.DUAL_USE_APP), zero, manual, totals::add);
        StatsTimeline.classify(new Span(30 * MINUTE, 33 * MINUTE, StatsTimeline.STUDY_APP), zero, manual, totals::add);
        StatsTimeline.classify(new Span(33 * MINUTE, 35 * MINUTE, StatsTimeline.DUAL_USE_APP), zero,
                Collections.emptyList(), totals::add);
        equal(20 * MINUTE, totals.manualStudy);
        equal(3 * MINUTE, totals.autoStudy);
        equal(2 * MINUTE, totals.rest);
        equal(10 * MINUTE, totals.entertainment);
    }

    private static void splitCalendarDays() {
        // 23:55 China time, crossing both month and year boundary.
        Moment midnight = new Moment(0, Instant.parse("2026-12-31T15:55:00Z").toEpochMilli(), SHANGHAI);
        Map<LocalDate, Long> days = new LinkedHashMap<>();
        StatsTimeline.byDay(midnight, 0, 12 * MINUTE, days::put);
        equal(2, days.size());
        equal(5 * MINUTE, days.get(LocalDate.of(2026, 12, 31)));
        equal(7 * MINUTE, days.get(LocalDate.of(2027, 1, 1)));

        ZoneId dstZone = ZoneId.of("America/New_York");
        Moment daylight = new Moment(0, Instant.parse("2026-03-08T05:00:00Z").toEpochMilli(), dstZone);
        days.clear();
        StatsTimeline.byDay(daylight, 0, 24 * 60 * MINUTE, days::put);
        equal(23 * 60 * MINUTE, days.get(LocalDate.of(2026, 3, 8)));
        equal(60 * MINUTE, days.get(LocalDate.of(2026, 3, 9)));
    }

    private static void classifyPauseAcrossMidnight() {
        Moment start = new Moment(0, Instant.parse("2026-12-31T15:58:00Z").toEpochMilli(), SHANGHAI);
        Moment resumed = new Moment(4 * MINUTE, start.wallAt(4 * MINUTE), SHANGHAI);
        java.util.List<Manual> sessions = Arrays.asList(new Manual(start, MINUTE, StatsTimeline.STUDY),
                new Manual(resumed, 5 * MINUTE, StatsTimeline.STUDY));
        Map<LocalDate, Long> automatic = new LinkedHashMap<>();
        StatsTimeline.classify(new Span(0, 5 * MINUTE, StatsTimeline.STUDY_APP), start, sessions,
                (day, from, end, auto, play, replaced, anchor) -> {
                    if (auto) automatic.merge(day, end - from, Long::sum);
                });
        equal(MINUTE, automatic.get(LocalDate.of(2026, 12, 31)));
        equal(2 * MINUTE, automatic.get(LocalDate.of(2027, 1, 1)));
        Totals totals = new Totals(2 * MINUTE, 0);
        StatsTimeline.classify(new Span(MINUTE, 4 * MINUTE, StatsTimeline.DUAL_USE_APP),
                start, sessions, totals::add);
        equal(3 * MINUTE, totals.entertainment);
        equal(2 * MINUTE, totals.manualStudy);
    }

    private static void detectClockChanges() {
        Moment first = new Moment(1000, 10000, SHANGHAI);
        if (!first.agreesWith(new Moment(2000, 11000, SHANGHAI))) throw new AssertionError("Stable clock");
        if (first.agreesWith(new Moment(2000, 8000, SHANGHAI))) throw new AssertionError("Clock rollback");
        if (first.agreesWith(new Moment(2000, 11000, ZoneId.of("UTC")))) throw new AssertionError("Timezone change");
    }

    private static void resumeObservationAfterPollGap() {
        StatsTimeline.ObservationWindow window = new StatsTimeline.ObservationWindow();
        long wall = Instant.parse("2026-12-04T02:00:00Z").toEpochMilli();
        window.invalidate(wall);
        window.begin(new Moment(0, wall, SHANGHAI));
        window.observeForeground();
        long limit = StatsTimeline.MAX_POLL_GAP_MS;
        window.begin(new Moment(limit, wall + limit, SHANGHAI));
        equal(wall, window.start(wall, wall + limit));

        long gap = 2 * limit + 1;
        if (window.begin(new Moment(gap, wall + gap, SHANGHAI))) throw new AssertionError("No clock jump");
        if (window.foregroundKnown()) throw new AssertionError("Trusted stale foreground after gap");
        long after = wall + gap + 2500;
        equal(after, window.start(wall + limit, after));
        window.observeForeground();
        equal(wall + gap, window.start(wall + limit, after));
        equal(wall + gap + 1000, window.start(wall + gap + 1000, after));

        if (window.begin(new Moment(gap + 2500, after, ZoneId.of("UTC")))) {
            throw new AssertionError("Zone change should retain the platform query cursor");
        }
        if (window.foregroundKnown()) throw new AssertionError("Trusted old foreground after zone change");
        window.observeForeground();
        long rollback = after - MINUTE;
        if (!window.begin(new Moment(gap + 5000, rollback, ZoneId.of("UTC")))) {
            throw new AssertionError("Clock rollback should restart the platform query");
        }
        if (window.foregroundKnown()) throw new AssertionError("Trusted old foreground after clock rollback");
        window.observeForeground();
        equal(rollback, window.start(rollback - 3000, rollback + 1000));
    }

    private static void keepBookedTimeWhenEntertainmentReplacesStudy() {
        long wall = Instant.parse("2026-12-31T15:59:00Z").toEpochMilli();
        Moment study = new Moment(0, wall, SHANGHAI);
        Moment observed = new Moment(0, wall + 900, ZoneId.of("UTC"));
        Manual session = new Manual(study, 2 * MINUTE, StatsTimeline.STUDY);
        Map<LocalDate, Long> starts = new LinkedHashMap<>();
        StatsTimeline.classify(new Span(0, 2 * MINUTE, StatsTimeline.ENTERTAINMENT_APP),
                observed, Collections.singletonList(session), (day, from, end, auto, play, replaced, anchor) -> {
                    if (auto || !play || replaced != StatsTimeline.STUDY) throw new AssertionError("Wrong correction");
                    equal(MINUTE, end - from);
                    starts.put(day, anchor.wallAt(from));
                });
        equal(wall, starts.get(LocalDate.of(2026, 12, 31)));
        equal(wall + MINUTE, starts.get(LocalDate.of(2027, 1, 1)));
    }

    private static void testStarBoundaries() {
        int[] minutes = {0, 29, 30, 31, 60};
        int[] full = {0, 0, 1, 1, 2};
        for (int i = 0; i < minutes.length; i++) {
            equal(full[i], StatsTimeline.fullStars(minutes[i] * MINUTE));
            float expected = (minutes[i] % 30) / 30f;
            if (Math.abs(expected - StatsTimeline.partialStar(minutes[i] * MINUTE)) > .00001f) {
                throw new AssertionError("Partial star at " + minutes[i] + " minutes");
            }
        }
    }

    private static void countForegroundVisitsAcrossActivityChanges() {
        StatsTimeline.AppVisit visit = new StatsTimeline.AppVisit();
        visit.enter("com.example.video", 1000);
        visit.leave(3000);
        visit.enter("com.example.video", 3020);
        equal(1000, visit.started);
        visit.enter("com.example.reader", 5000);
        equal(5000, visit.started);
        visit.enter("com.example.video", 7000);
        equal(7000, visit.started);
        visit.leave(8000);
        visit.enter("com.example.video", 20000);
        equal(20000, visit.started);
        visit.reset();
        visit.enter("com.example.video", 30000);
        equal(30000, visit.started);
        Span span = new Span(100, 500, StatsTimeline.ENTERTAINMENT_APP, "com.example.video", visit.started);
        Span clipped = span.from(200);
        if (!span.packageName.equals(clipped.packageName)) throw new AssertionError("Clipping lost the App source");
        equal(visit.started, clipped.sessionStartWall);
    }

    private static void equal(long expected, long actual) {
        if (expected != actual) throw new AssertionError("Expected " + expected + ", got " + actual);
    }

    private static final class Totals {
        long manualStudy, autoStudy, entertainment, rest;

        Totals(long manualStudy, long rest) {
            this.manualStudy = manualStudy;
            this.rest = rest;
        }

        void add(LocalDate day, long from, long end, boolean automatic, boolean play, int replacedPhase, Moment anchor) {
            long millis = end - from;
            if (automatic) autoStudy += millis;
            if (play) entertainment += millis;
            if (play && replacedPhase == StatsTimeline.STUDY) manualStudy -= millis;
            if (play && replacedPhase == StatsTimeline.REST) rest -= millis;
        }
    }
}
