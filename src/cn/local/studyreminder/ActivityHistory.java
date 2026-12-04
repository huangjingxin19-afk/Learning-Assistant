package cn.local.studyreminder;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.time.LocalDate;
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
                + " wall INTEGER NOT NULL, zone TEXT NOT NULL, kind INTEGER NOT NULL CHECK(kind BETWEEN 1 AND 4))");
        db.execSQL("CREATE INDEX activity_history_day ON activity_history(day,wall,id)");
        db.execSQL("CREATE INDEX activity_history_end ON activity_history(boot,kind,ended)");
    }

    static void book(SQLiteDatabase db, int boot, LocalDate day, Moment anchor, long from, long end, int kind) {
        long wall = anchor.wallAt(from);
        String zone = anchor.zone.getId();
        String date = day.toString();
        try (Cursor previous = db.rawQuery("SELECT id FROM activity_history WHERE boot=? AND kind=?"
                + " AND ended=? AND day=? AND zone=? AND wall+(ended-started)=CAST(? AS INTEGER) LIMIT 1",
                new String[]{str(boot), str(kind), str(from), date, zone, str(wall)})) {
            if (previous.moveToFirst()) {
                db.execSQL("UPDATE activity_history SET ended=? WHERE id=?", new Object[]{end, previous.getLong(0)});
                return;
            }
        }
        insert(db, date, boot, from, end, wall, zone, kind);
    }

    static void removeOverlap(SQLiteDatabase db, int boot, long from, long end, int kind) {
        List<Object[]> overlapping = new ArrayList<>();
        try (Cursor rows = db.rawQuery("SELECT id,day,started,ended,wall,zone FROM activity_history"
                + " WHERE boot=? AND kind=? AND ended>? AND started<?",
                new String[]{str(boot), str(kind), str(from), str(end)})) {
            while (rows.moveToNext()) {
                overlapping.add(new Object[]{rows.getLong(0), rows.getString(1), rows.getLong(2),
                        rows.getLong(3), rows.getLong(4), rows.getString(5)});
            }
        }
        for (Object[] row : overlapping) {
            long start = (long) row[2];
            long stop = (long) row[3];
            db.execSQL("DELETE FROM activity_history WHERE id=?", new Object[]{row[0]});
            if (start < from) insert(db, (String) row[1], boot, start, from, (long) row[4], (String) row[5], kind);
            if (stop > end) {
                insert(db, (String) row[1], boot, end, stop, (long) row[4] + (end - start), (String) row[5], kind);
            }
        }
    }

    static void restore(SQLiteDatabase db, String day, long wall, long duration, String zone, int kind) {
        // Restored rows belong to a different observation history and cannot be corrected by live polls.
        insert(db, day, null, 0, duration, wall, zone, kind);
    }

    private static void insert(SQLiteDatabase db, String day, Integer boot, long from, long end,
                               long wall, String zone, int kind) {
        db.execSQL("INSERT INTO activity_history(day,boot,started,ended,wall,zone,kind) VALUES(?,?,?,?,?,?,?)",
                new Object[]{day, boot, from, end, wall, zone, kind});
    }

    static Page read(SQLiteDatabase db, LocalDate day, int limit) {
        List<Entry> entries = new ArrayList<>();
        String date = day.toString();
        long detailed = 0;
        try (Cursor total = db.rawQuery("SELECT COALESCE(SUM(ended-started),0) FROM activity_history WHERE day=?",
                new String[]{date})) {
            if (total.moveToFirst()) detailed = total.getLong(0);
        }
        try (Cursor rows = db.rawQuery("SELECT wall,ended-started,zone,kind FROM activity_history"
                + " WHERE day=? ORDER BY wall,id LIMIT ?", new String[]{date, str(limit + 1)})) {
            while (rows.moveToNext()) entries.add(new Entry(rows.getLong(0), rows.getLong(1),
                    rows.getString(2), rows.getInt(3)));
        }
        boolean more = entries.size() > limit;
        if (more) entries.remove(limit);
        return new Page(entries, detailed, more);
    }

    private static String str(long number) { return Long.toString(number); }

    static final class Entry {
        final long wall, duration;
        final String zone;
        final int kind;

        Entry(long wall, long duration, String zone, int kind) {
            this.wall = wall;
            this.duration = duration;
            this.zone = zone;
            this.kind = kind;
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
