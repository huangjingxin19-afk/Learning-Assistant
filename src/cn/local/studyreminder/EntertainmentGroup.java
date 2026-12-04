package cn.local.studyreminder;

import android.content.SharedPreferences;
import java.time.ZoneId;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

final class EntertainmentGroup {
    static final String MEMBERS = "groupMembers";
    static final String MINUTES = "groupMinutes";
    private static final String DAY = "groupDay";
    private static final String USED = "groupUsedMillis";
    private static final String NOTIFIED = "groupNotifiedMillis";

    static Set<String> members(SharedPreferences prefs) {
        return prefs.getStringSet(MEMBERS, Collections.emptySet());
    }

    static int minutes(SharedPreferences prefs) {
        return prefs.getInt(MINUTES, 20);
    }

    static EntertainmentProgress progress(SharedPreferences prefs, long now) {
        return new EntertainmentProgress(now, ZoneId.systemDefault(), prefs.getString(DAY, ""),
                prefs.getLong(USED, 0), prefs.getLong(NOTIFIED, 0));
    }

    static void saveProgress(SharedPreferences prefs, EntertainmentProgress progress) {
        prefs.edit().putString(DAY, progress.day.toString()).putLong(USED, progress.used)
                .putLong(NOTIFIED, progress.notified).apply();
    }

    static void remove(SharedPreferences prefs, SharedPreferences.Editor edit, String pkg) {
        Set<String> remaining = new HashSet<>(members(prefs));
        if (remaining.remove(pkg)) edit.putStringSet(MEMBERS, remaining);
    }

    static void clearProgress(SharedPreferences.Editor edit) {
        edit.remove(DAY).remove(USED).remove(NOTIFIED);
    }
}
