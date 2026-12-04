package cn.local.studyreminder;

import android.content.BroadcastReceiver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Function;
import org.json.JSONException;
import org.json.JSONObject;
import cn.local.studyreminder.StatsTimeline.Manual;
import cn.local.studyreminder.StatsTimeline.Moment;
import cn.local.studyreminder.StatsTimeline.Span;

final class StatsTracker extends SQLiteOpenHelper {
    private static StatsTracker instance;
    private final ExecutorService writer = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    final int boot;
    private final Context context;
    private final GrowthStore growth;
    private final SharedPreferences prefs;

    static synchronized StatsTracker get(Context context) {
        if (instance == null) instance = new StatsTracker(context.getApplicationContext());
        return instance;
    }

    private StatsTracker(Context context) {
        super(context, "usage-history.db", null, 5);
        this.context = context;
        prefs = Reminders.prefs(context);
        boot = Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        growth = new GrowthStore(boot);
        IntentFilter clock = new IntentFilter(Intent.ACTION_TIME_CHANGED);
        clock.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context ignored, Intent intent) {
                recordObservation(now(), java.util.Collections.emptyList());
            }
        };
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, clock, Context.RECEIVER_NOT_EXPORTED);
        else context.registerReceiver(receiver, clock);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE daily_usage (day TEXT PRIMARY KEY, manual_study INTEGER NOT NULL DEFAULT 0,"
                + " auto_study INTEGER NOT NULL DEFAULT 0, rest INTEGER NOT NULL DEFAULT 0,"
                + " entertainment INTEGER NOT NULL DEFAULT 0, observed INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE TABLE tracking_state (id INTEGER PRIMARY KEY CHECK (id=1), boot INTEGER NOT NULL,"
                + " observed_until INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE manual_spans (id INTEGER PRIMARY KEY, boot INTEGER NOT NULL, phase INTEGER NOT NULL,"
                + " started INTEGER NOT NULL, booked INTEGER NOT NULL, deadline INTEGER NOT NULL,"
                + " wall INTEGER NOT NULL, zone TEXT NOT NULL, active INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX manual_spans_time ON manual_spans(boot, started)");
        db.execSQL("CREATE UNIQUE INDEX manual_active ON manual_spans(active) WHERE active = 1");
        db.execSQL("CREATE TABLE stats_metadata (id INTEGER PRIMARY KEY CHECK (id=1),"
                + " first_day TEXT NOT NULL, classification_version INTEGER NOT NULL)");
        GrowthStore.create(db);
        createRestoreTable(db);
        ActivityHistory.create(db);
        AppUsage.create(db);
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 1 || oldVersion > 4 || newVersion != 5) {
            throw new IllegalStateException("No migration from history version " + oldVersion);
        }
        if (oldVersion == 1) GrowthStore.create(db);
        if (oldVersion < 3) createRestoreTable(db);
        if (oldVersion < 4) ActivityHistory.create(db);
        else db.execSQL("ALTER TABLE activity_history ADD COLUMN package_name TEXT");
        AppUsage.create(db);
    }

    private static void createRestoreTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE restore_settings (id INTEGER PRIMARY KEY CHECK (id=1), payload TEXT NOT NULL)");
    }

    @Override public void onOpen(SQLiteDatabase db) {
        super.onOpen(db);
        if (!db.isReadOnly()) finishRestore(db);
    }

    private void finishRestore(SQLiteDatabase db) {
        String settings = null;
        try (Cursor pending = db.rawQuery("SELECT payload FROM restore_settings WHERE id=1", null)) {
            if (pending.moveToFirst()) settings = pending.getString(0);
        }
        if (settings != null) {
            try {
                BackupData.applySettings(prefs, new JSONObject(settings));
            } catch (JSONException invalid) {
                throw new IllegalStateException("Invalid pending restore", invalid);
            }
            db.delete("restore_settings", null, null);
        }
        if (prefs.contains(BackupData.PENDING) && !prefs.edit().remove(BackupData.PENDING).commit()) {
            throw new IllegalStateException("Unable to finish backup restore");
        }
    }

    void recoverRestore(Consumer<Boolean> callback) {
        writer.execute(() -> {
            boolean done = false;
            try {
                finishRestore(getWritableDatabase());
                done = true;
            } catch (RuntimeException error) {
                Log.e("StudyStats", "Unable to finish restored settings", error);
            }
            boolean result = done;
            main.post(() -> callback.accept(result));
        });
    }

    void backup(Consumer<BackupData> callback) {
        fetch(null, db -> {
            try {
                return BackupData.capture(db, growth.read(db), prefs);
            } catch (JSONException invalid) {
                throw new IllegalStateException("Unable to encode backup", invalid);
            }
        }, callback);
    }

    void restore(BackupData backup, Consumer<Boolean> callback) {
        writer.execute(() -> {
            boolean replaced = false;
            boolean done = false;
            SQLiteDatabase db = null;
            try {
                db = getWritableDatabase();
                finishRestore(db);
                if (!prefs.edit().putBoolean(BackupData.PENDING, true).commit()) {
                    throw new IllegalStateException("Unable to prepare restore");
                }
                db.beginTransaction();
                try {
                    backup.replaceHistory(db, boot, SystemClock.elapsedRealtime());
                    db.setTransactionSuccessful();
                } finally {
                    db.endTransaction();
                }
                replaced = true;
                finishRestore(db);
                done = true;
            } catch (RuntimeException | JSONException error) {
                Log.e("StudyStats", "Unable to restore backup", error);
                if (db != null) {
                    try {
                        finishRestore(db);
                        done = replaced;
                    } catch (RuntimeException pending) {
                        Log.e("StudyStats", "Restore will be retried on next open", pending);
                    }
                }
            }
            boolean result = done;
            main.post(() -> callback.accept(result));
        });
    }

    static Moment now() {
        return new Moment(SystemClock.elapsedRealtime(), System.currentTimeMillis(), ZoneId.systemDefault());
    }

    void phaseChanged(Moment at, int phase, long deadline) {
        submit(db -> changeManualPhase(db, at, phase, deadline));
    }

    void completeTimerTransition(Consumer<Boolean> callback) {
        writer.execute(() -> {
            boolean done = false;
            try {
                finishTimerTransition(getWritableDatabase());
                done = true;
            } catch (RuntimeException error) {
                Log.e("StudyStats", "Unable to finish timer transition", error);
            }
            boolean result = done;
            main.post(() -> callback.accept(result));
        });
    }

    private void finishTimerTransition(SQLiteDatabase db) {
        String pending = prefs.getString(StudyTimer.TRANSITION, null);
        if (pending == null) return;
        StudyTimer.TimerChange change = StudyTimer.TimerChange.decode(pending);
        if (change.boot == boot) transaction(db, change.at, () -> {
            if (change.phase == StudyTimer.PAUSED || change.phase == StudyTimer.IDLE) {
                changeManualPhase(db, change.at, StatsTimeline.IDLE, 0);
                return;
            }
            // A process stop between SQLite and preferences must not re-open an already booked span.
            try (Cursor row = db.rawQuery("SELECT 1 FROM manual_spans WHERE boot=? AND started=? AND phase=? LIMIT 1",
                    new String[]{String.valueOf(boot), String.valueOf(change.at.elapsed), String.valueOf(StatsTimeline.STUDY)})) {
                if (!row.moveToFirst()) changeManualPhase(db, change.at, StatsTimeline.STUDY, change.deadline());
            }
        });
        StudyTimer.finishTransition(context, change, boot);
    }

    private SQLiteDatabase trackingDatabase() {
        SQLiteDatabase db = getWritableDatabase();
        // Live changes are already queued behind earlier writes. Recover interrupted changes before new tracking.
        if (!StudyTimer.liveTransition()) finishTimerTransition(db);
        return db;
    }

    private void changeManualPhase(SQLiteDatabase db, Moment at, int phase, long deadline) {
        Map<LocalDate, Day> changes = new LinkedHashMap<>();
        advanceManual(db, at, changes);
        db.execSQL("UPDATE manual_spans SET active=0 WHERE active=1");
        if (phase == StatsTimeline.STUDY || phase == StatsTimeline.REST) openManual(db, at, phase, deadline);
        writeDays(db, changes);
    }

    void recordObservation(Moment at, List<Span> spans) {
        submit(db -> {
            Map<LocalDate, Day> changes = new LinkedHashMap<>();
            advanceManual(db, at, changes);
            if (!spans.isEmpty()) recordSpans(db, at, spans, changes);
            writeDays(db, changes);
        });
    }

    void query(LocalDate from, LocalDate endExclusive, Consumer<Snapshot> callback) {
        fetch(null, db -> readDays(db, from, endExclusive, 0), callback);
    }

    void queryDay(LocalDate day, LocalDate endExclusive, int limit, Consumer<Snapshot> callback) {
        fetch(null, db -> readDays(db, day, endExclusive, limit), callback);
    }

    void queryHistory(LocalDate today, Consumer<History> callback) {
        fetch(null, db -> readHistory(db, today), callback);
    }

    void queryAppRanks(LocalDate from, LocalDate until, int filter, Consumer<List<AppUsage.Rank>> callback) {
        fetch(null, db -> AppUsage.ranks(db, from, until, filter), callback);
    }

    void queryAppTrend(String pkg, LocalDate from, LocalDate until, Consumer<Map<LocalDate, Long>> callback) {
        fetch(null, db -> AppUsage.trend(db, pkg, from, until), callback);
    }

    void queryGrowth(Consumer<GrowthStore.Snapshot> callback) {
        fetch(null, growth::read, callback);
    }

    void selectConstellation(String id, Consumer<GrowthStore.Snapshot> callback) {
        fetch(id, growth::read, callback);
    }

    private <T> void fetch(String selected, Function<SQLiteDatabase, T> read, Consumer<T> callback) {
        Moment at = now();
        writer.execute(() -> {
            T snapshot = null;
            try {
                SQLiteDatabase db = trackingDatabase();
                transaction(db, at, () -> {
                    Map<LocalDate, Day> changes = new LinkedHashMap<>();
                    advanceManual(db, at, changes);
                    writeDays(db, changes);
                    if (selected != null) growth.select(db, at.elapsed, selected);
                });
                snapshot = read.apply(db);
            } catch (RuntimeException error) {
                Log.e("StudyStats", "Unable to read statistics", error);
            }
            T result = snapshot;
            main.post(() -> callback.accept(result));
        });
    }

    private interface Operation { void run(SQLiteDatabase db); }

    private void submit(Operation operation) {
        Moment submitted = now();
        writer.execute(() -> {
            try {
                SQLiteDatabase db = trackingDatabase();
                transaction(db, submitted, () -> operation.run(db));
            } catch (RuntimeException error) {
                Log.e("StudyStats", "Unable to write statistics", error);
            }
        });
    }

    private void transaction(SQLiteDatabase db, Moment at, Runnable work) {
        db.beginTransaction();
        try {
            String day = java.time.Instant.ofEpochMilli(at.wall).atZone(at.zone).toLocalDate().toString();
            db.execSQL("INSERT OR IGNORE INTO stats_metadata VALUES (1, ?, 1)", new Object[]{day});
            work.run();
            growth.settle(db, at.elapsed);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private void openManual(SQLiteDatabase db, Moment at, int phase, long deadline) {
        ContentValues row = new ContentValues();
        row.put("boot", boot);
        row.put("phase", phase);
        row.put("started", at.elapsed);
        row.put("booked", at.elapsed);
        row.put("deadline", deadline);
        row.put("wall", at.wall);
        row.put("zone", at.zone.getId());
        row.put("active", 1);
        db.insertOrThrow("manual_spans", null, row);
    }

    private void advanceManual(SQLiteDatabase db, Moment at, Map<LocalDate, Day> changes) {
        try (Cursor row = db.rawQuery("SELECT id,boot,phase,started,booked,deadline,wall,zone"
                + " FROM manual_spans WHERE active=1", null)) {
            if (!row.moveToFirst()) return;
            long id = row.getLong(0);
            int phase = row.getInt(2);
            long booked = row.getLong(4);
            long deadline = row.getLong(5);
            Moment anchor = new Moment(row.getLong(3), row.getLong(6), ZoneId.of(row.getString(7)));
            if (row.getInt(1) != boot || at.elapsed < booked) {
                db.execSQL("UPDATE manual_spans SET active=0 WHERE id=?", new Object[]{id});
                return;
            }
            if (!anchor.agreesWith(at)) {
                db.execSQL("UPDATE manual_spans SET active=0 WHERE id=?", new Object[]{id});
                if (at.elapsed < deadline) openManual(db, at, phase, deadline);
                return;
            }
            long end = Math.min(at.elapsed, deadline);
            StatsTimeline.byDayRange(anchor, booked, end, (day, from, until) -> {
                long millis = until - from;
                Day delta = day(changes, day);
                if (phase == StatsTimeline.STUDY) delta.manualStudy += millis;
                else delta.rest += millis;
                ActivityHistory.book(db, boot, day, anchor, from, until,
                        phase == StatsTimeline.STUDY ? ActivityHistory.MANUAL_STUDY : ActivityHistory.REST);
            });
            if (phase == StatsTimeline.STUDY) growth.attribute(db, booked, end, 1, at.elapsed);
            db.execSQL("UPDATE manual_spans SET booked=?, active=? WHERE id=?",
                    new Object[]{end, end == deadline ? 0 : 1, id});
        }
    }

    private void recordSpans(SQLiteDatabase db, Moment at, List<Span> spans, Map<LocalDate, Day> changes) {
        long checkpoint = 0;
        try (Cursor row = db.rawQuery("SELECT boot,observed_until FROM tracking_state WHERE id=1", null)) {
            if (row.moveToFirst() && row.getInt(0) == boot && row.getLong(1) <= at.elapsed) {
                checkpoint = row.getLong(1);
            }
        }
        long first = Math.max(checkpoint, spans.get(0).start);
        long last = spans.get(spans.size() - 1).end;
        if (last <= first) return;
        List<Manual> manual = new ArrayList<>();
        try (Cursor rows = db.rawQuery("SELECT started,booked,phase,wall,zone FROM manual_spans"
                + " WHERE boot=? AND booked>? AND started<? ORDER BY started",
                new String[]{String.valueOf(boot), String.valueOf(first), String.valueOf(last)})) {
            while (rows.moveToNext()) {
                Moment anchor = new Moment(rows.getLong(0), rows.getLong(3), ZoneId.of(rows.getString(4)));
                manual.add(new Manual(anchor, rows.getLong(1), rows.getInt(2)));
            }
        }
        long consumed = checkpoint;
        for (Span span : spans) {
            long start = Math.max(consumed, span.start);
            if (span.end <= start) continue;
            StatsTimeline.classify(span.from(start), at, manual,
                    (date, from, end, auto, entertainment, phase, anchor) -> {
                long millis = end - from;
                Day delta = day(changes, date);
                delta.observed += millis;
                if (span.packageName != null) {
                    AppUsage.book(db, boot, date, span, entertainment ? AppUsage.ENTERTAINMENT : AppUsage.STUDY, millis);
                }
                if (auto) {
                    delta.autoStudy += millis;
                    growth.attribute(db, from, end, 1, at.elapsed);
                    ActivityHistory.book(db, boot, date, anchor, from, end, ActivityHistory.AUTO_STUDY, span.packageName);
                }
                if (entertainment) {
                    delta.entertainment += millis;
                    if (phase != StatsTimeline.IDLE) {
                        ActivityHistory.removeOverlap(db, boot, from, end,
                                phase == StatsTimeline.STUDY ? ActivityHistory.MANUAL_STUDY : ActivityHistory.REST);
                    }
                    ActivityHistory.book(db, boot, date, anchor, from, end, ActivityHistory.ENTERTAINMENT, span.packageName);
                    if (phase == StatsTimeline.STUDY) {
                        delta.manualStudy -= millis;
                        growth.attribute(db, from, end, -1, at.elapsed);
                    }
                    if (phase == StatsTimeline.REST) delta.rest -= millis;
                } else if (phase == StatsTimeline.STUDY && span.packageName != null) {
                    ActivityHistory.assignStudySource(db, boot, from, end, span.packageName);
                }
            });
            consumed = span.end;
        }
        db.execSQL("INSERT OR REPLACE INTO tracking_state VALUES (1, ?, ?)", new Object[]{boot, consumed});
    }

    private static Day day(Map<LocalDate, Day> changes, LocalDate date) {
        return changes.computeIfAbsent(date, ignored -> new Day());
    }

    private static void writeDays(SQLiteDatabase db, Map<LocalDate, Day> changes) {
        for (Map.Entry<LocalDate, Day> entry : changes.entrySet()) {
            String date = entry.getKey().toString();
            Day delta = entry.getValue();
            db.execSQL("INSERT OR IGNORE INTO daily_usage(day) VALUES (?)", new Object[]{date});
            db.execSQL("UPDATE daily_usage SET manual_study=manual_study+?, auto_study=auto_study+?,"
                    + " rest=rest+?, entertainment=entertainment+?, observed=observed+? WHERE day=?",
                    new Object[]{delta.manualStudy, delta.autoStudy, delta.rest, delta.entertainment,
                            delta.observed, date});
        }
    }

    private static History readHistory(SQLiteDatabase db, LocalDate today) {
        List<HistoryYear> years = new ArrayList<>();
        long studyMillis = 0;
        long learningDays = 0;
        try (Cursor rows = db.rawQuery("SELECT CAST(substr(day,1,4) AS INTEGER) AS year,"
                + " SUM(manual_study + auto_study),"
                + " COUNT(CASE WHEN manual_study + auto_study > 0 THEN 1 END)"
                + " FROM daily_usage WHERE day<=? GROUP BY year ORDER BY year DESC",
                new String[]{today.toString()})) {
            while (rows.moveToNext()) {
                HistoryYear entry = new HistoryYear(rows.getInt(0), rows.getLong(1), rows.getLong(2));
                years.add(entry);
                studyMillis += entry.studyMillis;
                learningDays += entry.learningDays;
            }
        }
        return new History(studyMillis, learningDays, years);
    }

    static final class History {
        final long studyMillis, learningDays;
        final List<HistoryYear> years;

        History(long studyMillis, long learningDays, List<HistoryYear> years) {
            this.studyMillis = studyMillis;
            this.learningDays = learningDays;
            this.years = years;
        }
    }

    static final class HistoryYear {
        final int year;
        final long studyMillis, learningDays;

        HistoryYear(int year, long studyMillis, long learningDays) {
            this.year = year;
            this.studyMillis = studyMillis;
            this.learningDays = learningDays;
        }
    }

    private static Snapshot readDays(SQLiteDatabase db, LocalDate from, LocalDate endExclusive, int activityLimit) {
        LocalDate first = from;
        try (Cursor metadata = db.rawQuery("SELECT first_day FROM stats_metadata WHERE id=1", null)) {
            if (metadata.moveToFirst()) first = LocalDate.parse(metadata.getString(0));
        }
        Map<LocalDate, Day> days = new LinkedHashMap<>();
        try (Cursor rows = db.rawQuery("SELECT day,manual_study,auto_study,rest,entertainment,observed"
                + " FROM daily_usage WHERE day>=? AND day<? ORDER BY day",
                new String[]{from.toString(), endExclusive.toString()})) {
            while (rows.moveToNext()) {
                Day day = new Day();
                day.manualStudy = rows.getLong(1);
                day.autoStudy = rows.getLong(2);
                day.rest = rows.getLong(3);
                day.entertainment = rows.getLong(4);
                day.observed = rows.getLong(5);
                days.put(LocalDate.parse(rows.getString(0)), day);
            }
        }
        ActivityHistory.Page activity = null;
        if (activityLimit > 0) {
            activity = from.isBefore(endExclusive) ? ActivityHistory.read(db, from, activityLimit)
                    : ActivityHistory.Page.EMPTY;
        }
        return new Snapshot(first, days, activity);
    }

    static final class Day {
        long manualStudy;
        long autoStudy;
        long rest;
        long entertainment;
        long observed;

        long study() { return manualStudy + autoStudy; }

        void add(Day day) {
            manualStudy += day.manualStudy;
            autoStudy += day.autoStudy;
            rest += day.rest;
            entertainment += day.entertainment;
            observed += day.observed;
        }
    }

    static final class Snapshot {
        final LocalDate firstDay;
        final Map<LocalDate, Day> days;
        final ActivityHistory.Page activity;

        Snapshot(LocalDate firstDay, Map<LocalDate, Day> days, ActivityHistory.Page activity) {
            this.firstDay = firstDay;
            this.days = days;
            this.activity = activity;
        }
    }
}
