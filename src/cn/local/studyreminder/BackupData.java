package cn.local.studyreminder;

import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;
import cn.local.studyreminder.GrowthRules.Constellation;

final class BackupData {
    static final String PENDING = "backupRestorePending";
    private static final String FORMAT = "cn.local.studyreminder.backup";
    private static final int VERSION = 4;
    private static final Constellation[] LEGACY = {Constellation.CYGNUS, Constellation.ORION};
    private static final String[] MINUTE_KEYS = {StudyTimer.STUDY_MINUTES, StudyTimer.REST_MINUTES,
            EntertainmentGroup.MINUTES, DailyGoal.MINUTES};

    final JSONObject file, settings;
    final JSONArray days;
    final JSONArray activity;
    final JSONArray appUsage;
    private final Map<Constellation, GrowthStore.Progress> progress = new EnumMap<>(Constellation.class);
    private final String firstDay, selected;

    private BackupData(JSONObject file) throws JSONException {
        this.file = file;
        long version = integer(file.get("version"));
        if (!FORMAT.equals(file.getString("format")) || version < 1 || version > VERSION) {
            throw new JSONException("Unsupported backup");
        }
        firstDay = date(file.get("firstDay"));
        days = file.getJSONArray("days");
        Map<String, long[]> remaining = new HashMap<>();
        long total = 0;
        for (int i = 0; i < days.length(); i++) {
            JSONArray row = days.getJSONArray(i);
            if (row.length() != 6) throw new JSONException("Invalid day");
            long[] durations = new long[5];
            if (remaining.put(date(row.get(0)), durations) != null) throw new JSONException("Duplicate day");
            for (int j = 1; j < row.length(); j++) {
                long millis = integer(row.get(j));
                if (millis < 0) throw new JSONException("Invalid duration");
                durations[j - 1] = millis;
                total = Math.addExact(total, millis);
            }
        }
        activity = version >= 3 ? file.getJSONArray("activity") : new JSONArray();
        for (int i = 0; i < activity.length(); i++) {
            JSONArray row = activity.getJSONArray(i);
            if (row.length() != 5 && (version < 4 || row.length() != 6)) throw new JSONException("Invalid activity");
            if (row.length() == 6) packageName(row.get(5));
            String day = date(row.get(0));
            long wall = integer(row.get(1));
            long duration = integer(row.get(2));
            Object zoneId = row.get(3);
            long kind = integer(row.get(4));
            if (!(zoneId instanceof String) || kind < ActivityHistory.MANUAL_STUDY
                    || kind > ActivityHistory.ENTERTAINMENT || duration <= 0) throw new JSONException("Invalid activity");
            ZoneId zone = ZoneId.of((String) zoneId);
            long[] available = remaining.get(day);
            int category = (int) kind - 1;
            if (available == null || available[category] < duration
                    || !Instant.ofEpochMilli(wall).atZone(zone).toLocalDate().toString().equals(day)
                    || !Instant.ofEpochMilli(Math.addExact(wall, duration - 1)).atZone(zone)
                            .toLocalDate().toString().equals(day)) {
                throw new JSONException("Activity is outside the daily statistics");
            }
            available[category] -= duration;
        }
        appUsage = version >= 4 ? file.getJSONArray("appUsage") : new JSONArray();
        Set<String> appDays = new HashSet<>();
        for (int i = 0; i < appUsage.length(); i++) {
            JSONArray row = appUsage.getJSONArray(i);
            if (row.length() != 5) throw new JSONException("Invalid App usage");
            String day = date(row.get(0));
            packageName(row.get(1));
            long kind = integer(row.get(2));
            long millis = integer(row.get(3));
            long visits = integer(row.get(4));
            long[] available = remaining.get(day);
            if ((kind != AppUsage.STUDY && kind != AppUsage.ENTERTAINMENT) || millis <= 0
                    || visits < 0 || visits > millis || available == null || available[4] < millis
                    || !appDays.add(day + "|" + row.getString(1) + "|" + kind)) {
                throw new JSONException("App usage is outside the observed daily time");
            }
            available[4] -= millis;
        }
        JSONObject growth = file.getJSONObject("growth");
        Constellation[] entries = version == 1 ? LEGACY : Constellation.values();
        if (!growth.has("selected") || growth.length() != entries.length + 1) {
            throw new JSONException("Unexpected constellation data");
        }
        selected = growth.isNull("selected") ? null : growth.getString("selected");
        for (Constellation constellation : entries) {
            JSONArray entry = growth.getJSONArray(constellation.id);
            long millis = integer(entry.get(0));
            long stage = integer(entry.get(1));
            if (entry.length() != 2 || millis == Long.MIN_VALUE || stage < GrowthRules.stage(millis)
                    || stage > GrowthRules.ASCEND || (selected == null && (millis != 0 || stage != 0))) {
                throw new JSONException("Invalid growth data");
            }
            progress.put(constellation, new GrowthStore.Progress(millis, (int) stage));
        }
        if (selected != null && !progress.containsKey(Constellation.find(selected))) {
            throw new JSONException("Invalid selected constellation");
        }
        settings = file.getJSONObject("settings");
        validateSettings(settings);
    }

    static BackupData parse(String contents) throws JSONException {
        // This format has shallow nesting. Reject deeply nested files before JSONTokener recurses.
        int depth = 0;
        char quote = 0;
        for (int i = 0; i < contents.length(); i++) {
            char c = contents.charAt(i);
            if (quote != 0) {
                if (c == '\\') i++;
                else if (c == quote) quote = 0;
            } else if (c == '"') {
                quote = c;
            } else if (c == '\'' || c == '/' || c == '#') {
                throw new JSONException("Invalid document");
            } else if (c == '{' || c == '[') {
                if (++depth > 12) throw new JSONException("Excessive nesting");
            } else if (c == '}' || c == ']') {
                if (--depth < 0) throw new JSONException("Invalid document");
            }
        }
        if (depth != 0 || quote != 0) throw new JSONException("Incomplete document");
        JSONTokener input = new JSONTokener(contents);
        Object data = input.nextValue();
        if (!(data instanceof JSONObject) || input.nextClean() != 0) throw new JSONException("Invalid document");
        return new BackupData((JSONObject) data);
    }

    static BackupData capture(SQLiteDatabase db, GrowthStore.Snapshot snapshot, SharedPreferences prefs)
            throws JSONException {
        String first;
        try (Cursor meta = db.rawQuery("SELECT first_day FROM stats_metadata WHERE id=1", null)) {
            if (!meta.moveToFirst()) throw new JSONException("Missing statistics start");
            first = meta.getString(0);
        }
        JSONArray days = new JSONArray();
        try (Cursor rows = db.rawQuery("SELECT day,manual_study,auto_study,rest,entertainment,observed"
                + " FROM daily_usage ORDER BY day", null)) {
            while (rows.moveToNext()) {
                JSONArray day = new JSONArray().put(rows.getString(0));
                for (int i = 1; i < 6; i++) day.put(rows.getLong(i));
                days.put(day);
            }
        }
        JSONArray activity = new JSONArray();
        try (Cursor rows = db.rawQuery("SELECT day,wall,ended-started,zone,kind,package_name FROM activity_history"
                + " ORDER BY day,wall,id", null)) {
            while (rows.moveToNext()) {
                JSONArray interval = new JSONArray().put(rows.getString(0)).put(rows.getLong(1))
                        .put(rows.getLong(2)).put(rows.getString(3)).put(rows.getInt(4));
                if (!rows.isNull(5)) interval.put(rows.getString(5));
                activity.put(interval);
            }
        }
        JSONArray appUsage = new JSONArray();
        try (Cursor rows = db.rawQuery("SELECT day,package,kind,millis,visits FROM app_usage ORDER BY day,package,kind",
                null)) {
            while (rows.moveToNext()) appUsage.put(new JSONArray().put(rows.getString(0)).put(rows.getString(1))
                    .put(rows.getInt(2)).put(rows.getLong(3)).put(rows.getLong(4)));
        }
        JSONObject growth = new JSONObject().put("selected",
                snapshot.active == null ? JSONObject.NULL : snapshot.active);
        // Export net progress at the snapshot time without settling live correction buckets.
        Map<String, Long> pending = new HashMap<>();
        try (Cursor rows = db.rawQuery("SELECT constellation,SUM(delta) FROM growth_pending GROUP BY constellation", null)) {
            while (rows.moveToNext()) pending.put(rows.getString(0), rows.getLong(1));
        }
        for (Constellation constellation : Constellation.values()) {
            GrowthStore.Progress progress = snapshot.progress(constellation.id);
            long millis = Math.addExact(progress.millis, pending.getOrDefault(constellation.id, 0L));
            growth.put(constellation.id,
                    new JSONArray().put(millis).put(Math.max(progress.stage, GrowthRules.stage(millis))));
        }
        JSONObject settings = new JSONObject();
        Map<String, ?> saved = prefs.getAll();
        for (String key : MINUTE_KEYS) if (saved.containsKey(key)) settings.put(key, saved.get(key));
        if (StudyTimer.countUp(prefs)) settings.put(StudyTimer.COUNT_UP, true);
        settings.put("members", new JSONArray(EntertainmentGroup.members(prefs)));
        JSONObject rules = new JSONObject();
        for (Map.Entry<String, ?> value : saved.entrySet()) {
            String key = value.getKey();
            if (key.startsWith(Rule.PREFIX)) {
                rules.put(key.substring(Rule.PREFIX.length()), new JSONObject((String) value.getValue()));
            }
        }
        settings.put("rules", rules);
        return new BackupData(new JSONObject().put("format", FORMAT).put("version", VERSION)
                .put("firstDay", first).put("days", days).put("activity", activity)
                .put("appUsage", appUsage).put("growth", growth).put("settings", settings));
    }

    int ruleCount() { return settings.optJSONObject("rules").length(); }

    void replaceHistory(SQLiteDatabase db, int boot, long elapsed) throws JSONException {
        db.delete("daily_usage", null, null);
        db.delete("manual_spans", null, null);
        db.delete("activity_history", null, null);
        db.delete("app_usage", null, null);
        db.delete("app_visits", null, null);
        db.delete("growth_pending", null, null);
        db.delete("growth_progress", null, null);
        db.delete("growth_selections", null, null);
        for (int i = 0; i < days.length(); i++) {
            JSONArray row = days.getJSONArray(i);
            Object[] values = new Object[6];
            for (int j = 0; j < values.length; j++) values[j] = row.get(j);
            db.execSQL("INSERT INTO daily_usage VALUES(?,?,?,?,?,?)", values);
        }
        for (int i = 0; i < activity.length(); i++) {
            JSONArray row = activity.getJSONArray(i);
            ActivityHistory.restore(db, row.getString(0), row.getLong(1), row.getLong(2), row.getString(3),
                    row.getInt(4), row.length() == 6 ? row.getString(5) : null);
        }
        for (int i = 0; i < appUsage.length(); i++) {
            JSONArray row = appUsage.getJSONArray(i);
            db.execSQL("INSERT INTO app_usage VALUES(?,?,?,?,?)", new Object[]{row.getString(0), row.getString(1),
                    row.getInt(2), row.getLong(3), row.getLong(4)});
        }
        for (Map.Entry<Constellation, GrowthStore.Progress> entry : progress.entrySet()) {
            GrowthStore.Progress value = entry.getValue();
            db.execSQL("INSERT INTO growth_progress VALUES(?,?,?)",
                    new Object[]{entry.getKey().id, value.millis, value.stage});
        }
        if (selected != null) {
            db.execSQL("INSERT INTO growth_selections(boot,elapsed,constellation) VALUES(?,?,?)",
                    new Object[]{boot, elapsed, selected});
        }
        db.execSQL("INSERT OR REPLACE INTO stats_metadata VALUES(1,?,1)", new Object[]{firstDay});
        db.execSQL("INSERT OR REPLACE INTO tracking_state VALUES(1,?,?)", new Object[]{boot, elapsed});
        db.execSQL("INSERT OR REPLACE INTO restore_settings VALUES(1,?)", new Object[]{settings.toString()});
    }

    static void applySettings(SharedPreferences prefs, JSONObject settings) throws JSONException {
        SharedPreferences.Editor edit = prefs.edit();
        for (String key : prefs.getAll().keySet()) if (key.startsWith(Rule.PREFIX)) edit.remove(key);
        for (String key : MINUTE_KEYS) {
            if (settings.has(key)) edit.putInt(key, settings.getInt(key));
            else edit.remove(key);
        }
        if (settings.optBoolean(StudyTimer.COUNT_UP)) edit.putBoolean(StudyTimer.COUNT_UP, true);
        else edit.remove(StudyTimer.COUNT_UP);
        Set<String> members = new HashSet<>();
        JSONArray groups = settings.getJSONArray("members");
        for (int i = 0; i < groups.length(); i++) members.add(groups.getString(i));
        edit.putStringSet(EntertainmentGroup.MEMBERS, members);
        EntertainmentGroup.clearProgress(edit);
        JSONObject rules = settings.getJSONObject("rules");
        for (Iterator<String> keys = rules.keys(); keys.hasNext();) {
            String id = keys.next();
            edit.putString(Rule.PREFIX + id, rules.getJSONObject(id).toString());
        }
        if (!edit.commit()) throw new IllegalStateException("Unable to save restored settings");
    }

    private static void validateSettings(JSONObject settings) throws JSONException {
        if (settings.has(StudyTimer.COUNT_UP) && !(settings.get(StudyTimer.COUNT_UP) instanceof Boolean)) {
            throw new JSONException("Invalid timer mode");
        }
        for (String key : MINUTE_KEYS) {
            if (!settings.has(key)) continue;
            long minutes = integer(settings.get(key));
            int max = DailyGoal.MINUTES.equals(key) ? DailyGoal.MAX_MINUTES : 240;
            if (minutes < 1 || minutes > max) throw new JSONException("Invalid minutes");
        }
        validatePackages(settings.getJSONArray("members"));
        JSONObject rules = settings.getJSONObject("rules");
        for (Iterator<String> keys = rules.keys(); keys.hasNext();) {
            String id = keys.next();
            packageName(id);
            JSONObject rule = rules.getJSONObject(id);
            long minutes = integer(rule.get("minutes"));
            long action = rule.has("action") ? integer(rule.get("action")) : Rule.NOTIFY_ONLY;
            if (minutes < 1 || minutes > 240 || action < 0 || action >= Rule.ACTION_LABELS.length
                    || !(rule.get("study") instanceof Boolean) || !(rule.get("repeat") instanceof Boolean)
                    || !(rule.get("message") instanceof String)
                    || (rule.has("studyDuringManualSession") && !(rule.get("studyDuringManualSession") instanceof Boolean))) {
                throw new JSONException("Invalid rule");
            }
            if (rule.has("targets")) validatePackages(rule.getJSONArray("targets"));
            if (rule.has("target") && !rule.getString("target").isEmpty()) packageName(rule.get("target"));
        }
    }

    private static String date(Object value) throws JSONException {
        if (!(value instanceof String) || ((String) value).length() != 10
                || LocalDate.parse((String) value).getYear() < 1) throw new JSONException("Invalid date");
        return (String) value;
    }

    private static long integer(Object value) throws JSONException {
        if (!(value instanceof Long || value instanceof Integer)) throw new JSONException("Expected integer");
        return ((Number) value).longValue();
    }

    private static void packageName(Object value) throws JSONException {
        if (!(value instanceof String) || !((String) value).matches("[a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+)*")) {
            throw new JSONException("Invalid package name");
        }
    }

    private static void validatePackages(JSONArray values) throws JSONException {
        for (int i = 0; i < values.length(); i++) packageName(values.get(i));
    }
}
