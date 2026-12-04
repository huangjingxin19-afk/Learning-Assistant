package cn.local.studyreminder;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

/** Converts reliable elapsed-time intervals to local calendar days. */
final class StatsTimeline {
    static final int IDLE = 0, STUDY = 1, REST = 2;
    static final int UNKNOWN_APP = 0, STUDY_APP = 1, ENTERTAINMENT_APP = 2, DUAL_USE_APP = 3;
    static final long CLOCK_TOLERANCE_MS = 1500;
    static final long MAX_POLL_GAP_MS = 10000;
    static final long STAR_UNIT_MS = 30 * 60 * 1000L;

    private StatsTimeline() {}

    static final class Moment {
        final long elapsed;
        final long wall;
        final ZoneId zone;

        Moment(long elapsed, long wall, ZoneId zone) {
            this.elapsed = elapsed;
            this.wall = wall;
            this.zone = zone;
        }

        long wallAt(long time) { return wall + (time - elapsed); }

        boolean agreesWith(Moment later) {
            return zone.equals(later.zone)
                    && Math.abs(wallAt(later.elapsed) - later.wall) <= CLOCK_TOLERANCE_MS;
        }
    }

    static final class ObservationWindow {
        private Moment previous;
        private long cutoff;
        private boolean foregroundKnown;

        // A wall-clock jump also requires restarting the platform event query.
        boolean begin(Moment now) {
            Moment last = previous;
            previous = now;
            if (last == null) return false;
            boolean clockChanged = Math.abs(now.wall - last.wallAt(now.elapsed)) > CLOCK_TOLERANCE_MS;
            if (clockChanged || !last.zone.equals(now.zone) || now.elapsed - last.elapsed > MAX_POLL_GAP_MS) {
                invalidate(now.wall);
            }
            return clockChanged;
        }

        void invalidate(long wall) {
            cutoff = wall;
            foregroundKnown = false;
        }

        void observeForeground() { foregroundKnown = true; }

        boolean foregroundKnown() { return foregroundKnown; }

        long start(long from, long end) {
            return foregroundKnown ? Math.max(from, cutoff) : end;
        }
    }

    static final class Span {
        final long start;
        final long end;
        final int app;
        final String packageName;
        final long sessionStartWall;

        Span(long start, long end, int app) {
            this(start, end, app, null, 0);
        }

        Span(long start, long end, int app, String packageName, long sessionStartWall) {
            this.start = start;
            this.end = end;
            this.app = app;
            this.packageName = packageName;
            this.sessionStartWall = sessionStartWall;
        }

        Span from(long start) {
            return new Span(start, end, app, packageName, sessionStartWall);
        }
    }

    /** Keep the same visit across activity changes within one foreground app. */
    static final class AppVisit {
        private String packageName;
        private long leftAt;
        long started;

        void enter(String next, long at) {
            if (!next.equals(packageName) || (leftAt != 0 && at - leftAt > 1000)) started = at;
            packageName = next;
            leftAt = 0;
        }

        void leave(long at) { leftAt = at; }

        void reset() {
            packageName = null;
            leftAt = 0;
        }
    }

    static final class Manual {
        final Moment anchor;
        final long end;
        final int phase;

        Manual(Moment anchor, long end, int phase) {
            this.anchor = anchor;
            this.end = end;
            this.phase = phase;
        }
    }

    interface DayConsumer { void add(LocalDate day, long millis); }
    interface DayRangeConsumer { void add(LocalDate day, long from, long end); }
    interface ObservationConsumer {
        void add(LocalDate day, long from, long end, boolean automaticStudy, boolean entertainment, int manualPhase,
                 Moment anchor);
    }

    static void byDay(Moment anchor, long from, long to, DayConsumer consumer) {
        byDayRange(anchor, from, to, (day, start, end) -> consumer.add(day, end - start));
    }

    static void byDayRange(Moment anchor, long from, long to, DayRangeConsumer consumer) {
        while (from < to) {
            LocalDate day = Instant.ofEpochMilli(anchor.wallAt(from)).atZone(anchor.zone).toLocalDate();
            long nextMidnight = day.plusDays(1).atStartOfDay(anchor.zone).toInstant().toEpochMilli();
            long end = Math.min(to, anchor.elapsed + (nextMidnight - anchor.wall));
            consumer.add(day, from, end);
            from = end;
        }
    }

    static void classify(Span span, Moment anchor, List<Manual> manual, ObservationConsumer consumer) {
        long from = span.start;
        for (Manual entry : manual) {
            long begin = Math.max(from, entry.anchor.elapsed);
            long end = Math.min(span.end, entry.end);
            if (begin >= end) continue;
            classifyPart(span.app, anchor, from, begin, IDLE, consumer);
            classifyPart(span.app, entry.anchor, begin, end, entry.phase, consumer);
            from = end;
        }
        classifyPart(span.app, anchor, from, span.end, IDLE, consumer);
    }

    private static void classifyPart(int app, Moment anchor, long from, long end, int phase,
                                     ObservationConsumer consumer) {
        boolean entertainment = app == ENTERTAINMENT_APP || (app == DUAL_USE_APP && phase != STUDY);
        boolean automaticStudy = phase == IDLE && app == STUDY_APP;
        byDayRange(anchor, from, end, (day, start, finish) ->
                consumer.add(day, start, finish, automaticStudy, entertainment, phase, anchor));
    }

    static long fullStars(long millis) { return millis / STAR_UNIT_MS; }
    static float partialStar(long millis) { return (millis % STAR_UNIT_MS) / (float) STAR_UNIT_MS; }
}
