package cn.local.studyreminder;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.SystemClock;

public final class StudyTimer extends BroadcastReceiver {
    static final String PHASE = "phase";
    static final String END = "end";
    static final String STUDY_MINUTES = "studyMinutes";
    static final String REST_MINUTES = "restMinutes";
    static final int DEFAULT_STUDY_MINUTES = 25;
    static final int DEFAULT_REST_MINUTES = 5;
    static final int IDLE = StatsTimeline.IDLE;
    static final int STUDY = StatsTimeline.STUDY;
    static final int REST = StatsTimeline.REST;
    private static final String ALARM = "cn.local.studyreminder.TIMER";
    private static final String EXACT_ACCESS = "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED";

    static void start(Context context, int studyMinutes, int restMinutes) {
        if (BackupFlow.restoring || Reminders.prefs(context).contains(BackupData.PENDING)) return;
        Reminders.prefs(context).edit().putInt(STUDY_MINUTES, studyMinutes)
                .putInt(REST_MINUTES, restMinutes).apply();
        setPhase(context, STUDY, studyMinutes);
        Reminders.cancelJumps(context);
    }

    private static void setPhase(Context context, int phase, int minutes) {
        StatsTimeline.Moment at = StatsTracker.now();
        long end = at.elapsed + minutes * 60000L;
        StatsTracker.get(context).phaseChanged(at, phase, end);
        Reminders.prefs(context).edit().putInt(PHASE, phase).putLong(END, end).apply();
        schedule(context, end);
    }

    static void stop(Context context) {
        StatsTracker.get(context).phaseChanged(StatsTracker.now(), IDLE, 0);
        Reminders.prefs(context).edit().remove(PHASE).remove(END).apply();
        context.getSystemService(AlarmManager.class).cancel(pending(context));
    }

    private static PendingIntent pending(Context context) {
        return PendingIntent.getBroadcast(context, 1, new Intent(context, StudyTimer.class)
                .setAction(ALARM), PendingIntent.FLAG_IMMUTABLE);
    }

    private static void schedule(Context context, long end) {
        AlarmManager manager = context.getSystemService(AlarmManager.class);
        if (Build.VERSION.SDK_INT < 31 || manager.canScheduleExactAlarms()) {
            try {
                manager.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, end, pending(context));
                return;
            } catch (SecurityException ignored) {
                // The user can revoke exact alarm access while the app is running.
            }
        }
        manager.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, end, pending(context));
    }

    static void advanceIfDue(Context context) {
        SharedPreferences prefs = Reminders.prefs(context);
        int phase = prefs.getInt(PHASE, IDLE);
        if (phase == IDLE || SystemClock.elapsedRealtime() < prefs.getLong(END, 0)) return;
        if (phase == STUDY) {
            int rest = prefs.getInt(REST_MINUTES, DEFAULT_REST_MINUTES);
            setPhase(context, REST, rest);
            Reminders.post(context, 20, "学习时间到了", "休息 " + rest + " 分钟，起来活动一下。");
        } else {
            stop(context);
            Reminders.post(context, 20, "休息时间到了", "准备好了就开始下一轮学习。");
        }
    }

    @Override public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)) {
            stop(context);
        } else if (EXACT_ACCESS.equals(action)) {
            long end = Reminders.prefs(context).getLong(END, 0);
            if (end != 0) schedule(context, end);
        } else if (ALARM.equals(action)) {
            advanceIfDue(context);
        }
    }
}
