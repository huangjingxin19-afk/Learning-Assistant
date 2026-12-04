package cn.local.studyreminder;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import cn.local.studyreminder.StatsTimeline.Moment;

/** Detailed intervals booked in the same transaction as the daily statistics. */
final class ActivityHistory {
    static final int MANUAL_STUDY = 1, AUTO_STUDY = 2, REST = 3, ENTERTAINMENT = 4;

    private ActivityHistory() {}

    static void create(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE activity_history (id INTEGER PRIMARY KEY, day TEXT NOT NULL,"
                + " boot INTEGER, started INTEGER NOT NULL, ended INTEGER NOT NULL CHECK(ended>started),"
                + " wall INTEGER NOT NULL, zone TEXT NOT NULL, kind INTEGER NOT NULL CHECK(kind BETWEEN 1 AND 4),"
                + " package_name TEXT)");
        db.execSQL("CREATE INDEX activity_history_day ON activity_history(day,wall,id)");
        db.execSQL("CREATE INDEX activity_history_end ON activity_history(boot,kind,ended)");
    }

    static void book(SQLiteDatabase db, int boot, LocalDate day, Moment anchor, long from, long end, int kind) {
        book(db, boot, day, anchor, from, end, kind, null);
    }

    static void book(SQLiteDatabase db, int boot, LocalDate day, Moment anchor, long from, long end, int kind,
                     String source) {
        long wall = anchor.wallAt(from);
        String zone = anchor.zone.getId();
        String date = day.toString();
        try (Cursor previous = db.rawQuery("SELECT id FROM activity_history WHERE boot=? AND kind=?"
                + " AND ended=? AND day=? AND zone=? AND wall+(ended-started)=CAST(? AS INTEGER)"
                + " AND COALESCE(package_name,'')=? LIMIT 1",
                new String[]{str(boot), str(kind), str(from), date, zone, str(wall), source == null ? "" : source})) {
            if (previous.moveToFirst()) {
                db.execSQL("UPDATE activity_history SET ended=? WHERE id=?", new Object[]{end, previous.getLong(0)});
                return;
            }
        }
        insert(db, date, boot, from, end, wall, zone, kind, source);
    }

    static void removeOverlap(SQLiteDatabase db, int boot, long from, long end, int kind) {
        rewriteOverlap(db, boot, from, end, kind, null);
    }

    static void assignStudySource(SQLiteDatabase db, int boot, long from, long end, String source) {
        rewriteOverlap(db, boot, from, end, MANUAL_STUDY, source);
    }

    private static void rewriteOverlap(SQLiteDatabase db, int boot, long from, long end, int kind, String source) {
        List<Slice> overlapping = new ArrayList<>();
        String needsSource = source == null ? "" : " AND package_name IS NULL";
        try (Cursor rows = db.rawQuery("SELECT id,day,started,ended,wall,zone,package_name FROM activity_history"
                + " WHERE boot=? AND kind=? AND ended>? AND started<?" + needsSource + " ORDER BY started",
                new String[]{str(boot), str(kind), str(from), str(end)})) {
            while (rows.moveToNext()) {
                overlapping.add(new Slice(rows));
            }
        }
        for (Slice row : overlapping) {
            db.delete("activity_history", "id=?", new String[]{str(row.id)});
            if (row.start < from) {
                insert(db, row.day, boot, row.start, from, row.wall, row.zone, kind, row.source);
            }
            if (source != null) {
                Moment anchor = new Moment(row.start, row.wall, ZoneId.of(row.zone));
                book(db, boot, LocalDate.parse(row.day), anchor, Math.max(from, row.start),
                        Math.min(end, row.end), kind, source);
            }
            if (row.end > end) {
                insert(db, row.day, boot, end, row.end, row.wall + end - row.start, row.zone, kind, row.source);
            }
        }
    }

    static void restore(SQLiteDatabase db, String day, long wall, long duration, String zone, int kind, String source) {
        // Restored rows belong to a different observation history and cannot be corrected by live polls.
        insert(db, day, null, 0, duration, wall, zone, kind, source);
    }

    private static void insert(SQLiteDatabase db, String day, Integer boot, long from, long end,
                               long wall, String zone, int kind, String source) {
        db.execSQL("INSERT INTO activity_history(day,boot,started,ended,wall,zone,kind,package_name)"
                + " VALUES(?,?,?,?,?,?,?,?)", new Object[]{day, boot, from, end, wall, zone, kind, source});
    }

    static Page read(SQLiteDatabase db, LocalDate day, int limit) {
        List<Entry> entries = new ArrayList<>();
        String date = day.toString();
        long detailed = 0;
        try (Cursor total = db.rawQuery("SELECT COALESCE(SUM(ended-started),0) FROM activity_history WHERE day=?",
                new String[]{date})) {
            if (total.moveToFirst()) detailed = total.getLong(0);
        }
        try (Cursor rows = db.rawQuery("SELECT wall,ended-started,zone,kind,package_name FROM activity_history"
                + " WHERE day=? ORDER BY wall,id LIMIT ?", new String[]{date, str(limit + 1)})) {
            while (rows.moveToNext()) entries.add(new Entry(rows.getLong(0), rows.getLong(1),
                    rows.getString(2), rows.getInt(3), rows.getString(4)));
        }
        boolean more = entries.size() > limit;
        if (more) entries.remove(limit);
        return new Page(entries, detailed, more);
    }

    private static String str(long number) { return Long.toString(number); }

    private static final class Slice {
        final long id, start, end, wall;
        final String day, zone, source;

        Slice(Cursor row) {
            id = row.getLong(0);
            day = row.getString(1);
            start = row.getLong(2);
            end = row.getLong(3);
            wall = row.getLong(4);
            zone = row.getString(5);
            source = row.getString(6);
        }
    }

    static final class Entry {
        final long wall, duration;
        final String zone, source;
        final int kind;

        Entry(long wall, long duration, String zone, int kind, String source) {
            this.wall = wall;
            this.duration = duration;
            this.zone = zone;
            this.kind = kind;
            this.source = source;
        }
    }

    static final class Page {
        static final Page EMPTY = new Page(java.util.Collections.emptyList(), 0, false);
        final List<Entry> entries;
        final long detailed;
        final boolean more;

        Page(List<Entry> entries, long detailed, boolean more) {
            this.entries = entries;
            this.detailed = detailed;
            this.more = more;
        }
    }
}
