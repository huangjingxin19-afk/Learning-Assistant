package cn.local.studyreminder;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

final class EntertainmentProgress {
    final LocalDate day;
    private final long dayStart;
    long used;
    long notified;

    EntertainmentProgress(long now, ZoneId zone, String savedDay, long used, long notified) {
        day = Instant.ofEpochMilli(now).atZone(zone).toLocalDate();
        dayStart = day.atStartOfDay(zone).toInstant().toEpochMilli();
        if (day.toString().equals(savedDay)) {
            this.used = used;
            this.notified = notified;
        }
    }

    void add(long from, long to) {
        used += Math.max(0, to - Math.max(from, dayStart));
    }

    boolean due(long interval) {
        return used - notified >= interval;
    }

    void markNotified(long interval) {
        notified += (used - notified) / interval * interval;
    }
}
