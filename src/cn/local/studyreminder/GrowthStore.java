package cn.local.studyreminder;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.util.LinkedHashMap;
import java.util.Map;

/** Uses the statistics writer and transaction so attribution can be replayed without double-crediting. */
final class GrowthStore {
    private final int boot;

    GrowthStore(int boot) { this.boot = boot; }

    static void create(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE growth_selections (id INTEGER PRIMARY KEY, boot INTEGER NOT NULL,"
                + " elapsed INTEGER NOT NULL, constellation TEXT NOT NULL)");
        db.execSQL("CREATE INDEX growth_selection_time ON growth_selections(boot, elapsed, id)");
        db.execSQL("CREATE TABLE growth_pending (boot INTEGER NOT NULL, until_elapsed INTEGER NOT NULL,"
                + " constellation TEXT NOT NULL, delta INTEGER NOT NULL,"
                + " PRIMARY KEY(boot, until_elapsed, constellation))");
        db.execSQL("CREATE TABLE growth_progress (constellation TEXT PRIMARY KEY,"
                + " millis INTEGER NOT NULL, stage INTEGER NOT NULL)");
    }

    void select(SQLiteDatabase db, long at, String id) {
        if (!GrowthRules.valid(id)) throw new IllegalArgumentException("Unknown constellation");
        String previous = current(db);
        if (id.equals(previous)) return;
        if (previous == null) {
            try (Cursor total = db.rawQuery(
                    "SELECT COALESCE(SUM(manual_study + auto_study), 0) FROM daily_usage", null)) {
                if (total.moveToFirst()) queue(db, GrowthRules.bucketEnd(at), id, total.getLong(0));
            }
        }
        db.execSQL("INSERT INTO growth_selections(boot,elapsed,constellation) VALUES(?,?,?)",
                new Object[]{boot, at, id});
    }

    void attribute(SQLiteDatabase db, long from, long end, int sign, long now) {
        if (from >= end) return;
        String id;
        try (Cursor rows = db.rawQuery("SELECT constellation FROM growth_selections"
                + " WHERE boot<>? OR elapsed<=? ORDER BY id DESC LIMIT 1",
                new String[]{String.valueOf(boot), String.valueOf(from)})) {
            id = rows.moveToFirst() ? rows.getString(0) : null;
        }
        if (id == null) {
            // The first selection already receives existing statistics. Late events from that
            // range also belong to it, including corrections to the imported amount.
            id = first(db);
            if (id == null) return;
        }
        try (Cursor switches = db.rawQuery("SELECT elapsed,constellation FROM growth_selections"
                + " WHERE boot=? AND elapsed>? AND elapsed<? ORDER BY elapsed,id",
                new String[]{String.valueOf(boot), String.valueOf(from), String.valueOf(end)})) {
            while (switches.moveToNext()) {
                long boundary = switches.getLong(0);
                queueInterval(db, id, from, boundary, sign, now);
                from = boundary;
                id = switches.getString(1);
            }
        }
        queueInterval(db, id, from, end, sign, now);
    }

    private void queueInterval(SQLiteDatabase db, String id, long from, long end, int sign, long now) {
        long cutoff = now - GrowthRules.SETTLE_DELAY_MS;
        long matureEnd = Math.min(end, cutoff - cutoff % GrowthRules.BUCKET_MS);
        if (matureEnd > from) {
            queue(db, matureEnd, id, sign * (matureEnd - from));
            from = matureEnd;
        }
        while (from < end) {
            long bucket = GrowthRules.bucketEnd(from);
            long next = Math.min(end, bucket);
            queue(db, bucket, id, sign * (next - from));
            from = next;
        }
    }

    private void queue(SQLiteDatabase db, long bucket, String id, long delta) {
        if (delta == 0) return;
        db.execSQL("INSERT OR IGNORE INTO growth_pending VALUES(?,?,?,0)", new Object[]{boot, bucket, id});
        db.execSQL("UPDATE growth_pending SET delta=delta+? WHERE boot=? AND until_elapsed=? AND constellation=?",
                new Object[]{delta, boot, bucket, id});
    }

    void settle(SQLiteDatabase db, long now) {
        String where = "boot<>? OR until_elapsed<=?";
        String[] args = {String.valueOf(boot), String.valueOf(now - GrowthRules.SETTLE_DELAY_MS)};
        Map<String, Long> booked = new LinkedHashMap<>();
        try (Cursor rows = db.rawQuery("SELECT constellation,SUM(delta) FROM growth_pending WHERE "
                + where + " GROUP BY constellation", args)) {
            while (rows.moveToNext()) booked.put(rows.getString(0), rows.getLong(1));
        }
        if (booked.isEmpty()) return;
        db.delete("growth_pending", where, args);
        for (Map.Entry<String, Long> entry : booked.entrySet()) {
            String id = entry.getKey();
            Progress before = readProgress(db, id);
            long total = before.millis + entry.getValue();
            int stage = Math.max(before.stage, GrowthRules.stage(total));
            db.execSQL("INSERT OR REPLACE INTO growth_progress VALUES(?,?,?)", new Object[]{id, total, stage});
        }
    }

    Snapshot read(SQLiteDatabase db) {
        Map<String, Progress> progress = new LinkedHashMap<>();
        try (Cursor rows = db.rawQuery("SELECT constellation,millis,stage FROM growth_progress", null)) {
            while (rows.moveToNext()) {
                progress.put(rows.getString(0), new Progress(rows.getLong(1), rows.getInt(2)));
            }
        }
        return new Snapshot(current(db), progress);
    }

    private static Progress readProgress(SQLiteDatabase db, String id) {
        try (Cursor row = db.rawQuery("SELECT millis,stage FROM growth_progress WHERE constellation=?",
                new String[]{id})) {
            return row.moveToFirst() ? new Progress(row.getLong(0), row.getInt(1)) : Progress.EMPTY;
        }
    }

    private static String current(SQLiteDatabase db) {
        return selection(db, "DESC");
    }

    private static String first(SQLiteDatabase db) {
        return selection(db, "ASC");
    }

    private static String selection(SQLiteDatabase db, String order) {
        try (Cursor row = db.rawQuery("SELECT constellation FROM growth_selections ORDER BY id " + order
                + " LIMIT 1", null)) {
            return row.moveToFirst() ? row.getString(0) : null;
        }
    }

    static final class Progress {
        static final Progress EMPTY = new Progress(0, GrowthRules.SLEEP);
        final long millis;
        final int stage;

        Progress(long millis, int stage) {
            this.millis = millis;
            this.stage = stage;
        }
    }

    static final class Snapshot {
        final String active;
        private final Map<String, Progress> progress;

        Snapshot(String active, Map<String, Progress> progress) {
            this.active = active;
            this.progress = progress;
        }

        Progress progress(String id) { return progress.getOrDefault(id, Progress.EMPTY); }
    }
}
