package cn.local.studyreminder;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class AppUsage {
    static final int ALL = 0, STUDY = 1, ENTERTAINMENT = 2;

    private AppUsage() {}

    static void create(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE app_usage (day TEXT NOT NULL, package TEXT NOT NULL, kind INTEGER NOT NULL,"
                + " millis INTEGER NOT NULL, visits INTEGER NOT NULL, PRIMARY KEY(day,package,kind))");
        db.execSQL("CREATE INDEX app_usage_trend ON app_usage(package,day)");
        db.execSQL("CREATE TABLE app_visits (boot INTEGER NOT NULL, package TEXT NOT NULL, started INTEGER NOT NULL,"
                + " UNIQUE(boot,package,started))");
    }

    static void book(SQLiteDatabase db, int boot, LocalDate day, StatsTimeline.Span span, int kind, long duration) {
        ContentValues visit = new ContentValues();
        visit.put("boot", boot);
        visit.put("package", span.packageName);
        visit.put("started", span.sessionStartWall);
        long added = db.insertWithOnConflict("app_visits", null, visit, SQLiteDatabase.CONFLICT_IGNORE) == -1 ? 0 : 1;
        String date = day.toString();
        db.execSQL("INSERT OR IGNORE INTO app_usage VALUES(?,?,?,0,0)", new Object[]{date, span.packageName, kind});
        db.execSQL("UPDATE app_usage SET millis=millis+?,visits=visits+? WHERE day=? AND package=? AND kind=?",
                new Object[]{duration, added, date, span.packageName, kind});
    }

    static List<Rank> ranks(SQLiteDatabase db, LocalDate from, LocalDate until, int filter) {
        List<Rank> results = new ArrayList<>();
        String where = filter == ALL ? "" : " AND kind=?";
        String[] args = filter == ALL ? new String[]{from.toString(), until.toString()}
                : new String[]{from.toString(), until.toString(), String.valueOf(filter)};
        try (Cursor row = db.rawQuery("SELECT package,SUM(millis),SUM(visits) FROM app_usage WHERE day>=? AND day<?"
                + where + " GROUP BY package ORDER BY SUM(millis) DESC,package", args)) {
            while (row.moveToNext()) results.add(new Rank(row.getString(0), row.getLong(1), row.getLong(2)));
        }
        return results;
    }

    static Map<LocalDate, Long> trend(SQLiteDatabase db, String pkg, LocalDate from, LocalDate until) {
        Map<LocalDate, Long> results = new LinkedHashMap<>();
        try (Cursor row = db.rawQuery("SELECT day,SUM(millis) FROM app_usage WHERE package=? AND day>=? AND day<?"
                + " GROUP BY day ORDER BY day", new String[]{pkg, from.toString(), until.toString()})) {
            while (row.moveToNext()) results.put(LocalDate.parse(row.getString(0)), row.getLong(1));
        }
        return results;
    }

    static final class Rank {
        final String packageName;
        final long millis, visits;

        Rank(String packageName, long millis, long visits) {
            this.packageName = packageName;
            this.millis = millis;
            this.visits = visits;
        }
    }
}
