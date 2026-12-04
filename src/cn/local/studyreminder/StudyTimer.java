package cn.local.studyreminder;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.SystemClock;
import android.widget.Toast;
import java.time.ZoneId;

public final class StudyTimer extends BroadcastReceiver {
    static final String PHASE = "phase";
    static final String END = "end";
    private static final String REMAINING = "pausedStudyMillis";
    private static final String TIMER_BOOT = "studyTimerBoot";
    static final String COUNT_UP = "studyCountUp";
    private static final String COUNTED = "studyCountedMillis";
    private static final String STARTED = "studyCountStarted";
    static final String TRANSITION = "studyTimerTransition";
    static final String STUDY_MINUTES = "studyMinutes";
    static final String REST_MINUTES = "restMinutes";
    static final int DEFAULT_STUDY_MINUTES = 25;
    static final int DEFAULT_REST_MINUTES = 5;
    static final int IDLE = StatsTimeline.IDLE;
    static final int STUDY = StatsTimeline.STUDY;
    static final int REST = StatsTimeline.REST;
    static final int PAUSED = 3;
    private static final String ALARM = "cn.local.studyreminder.TIMER";
    private static final String EXACT_ACCESS = "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED";
    private static volatile boolean transitionQueued;
    private static volatile boolean liveTransition;

    static void start(Context context) {
        SharedPreferences prefs = Reminders.prefs(context);
        if (transitionQueued || prefs.contains(TRANSITION) || prefs.getInt(PHASE, IDLE) != IDLE) return;
        boolean countUp = countUp(prefs);
        long amount = countUp ? 0 : studyMinutes(prefs) * 60000L;
        requestTransition(context, prefs, StatsTracker.now(), STUDY, countUp, amount);
    }

    private static void startRest(Context context, int minutes) {
        StatsTimeline.Moment at = StatsTracker.now();
        long end = at.elapsed + minutes * 60000L;
        StatsTracker tracker = StatsTracker.get(context);
        tracker.phaseChanged(at, REST, end);
        Reminders.prefs(context).edit().putInt(PHASE, REST).putLong(END, end)
                .putInt(TIMER_BOOT, tracker.boot).remove(REMAINING).apply();
        schedule(context, end);
    }

    static void stop(Context context) {
        SharedPreferences prefs = Reminders.prefs(context);
        if (transitionQueued || prefs.contains(TRANSITION) || prefs.getInt(PHASE, IDLE) == IDLE) return;
        requestTransition(context, prefs, StatsTracker.now(), IDLE, false, 0);
    }

    static boolean remindersPaused(SharedPreferences prefs) {
        int phase = prefs.getInt(PHASE, IDLE);
        return phase == STUDY || phase == REST;
    }

    static boolean countUp(SharedPreferences prefs) { return prefs.getBoolean(COUNT_UP, false); }

    static int studyMinutes(SharedPreferences prefs) { return prefs.getInt(STUDY_MINUTES, DEFAULT_STUDY_MINUTES); }

    static int restMinutes(SharedPreferences prefs) { return prefs.getInt(REST_MINUTES, DEFAULT_REST_MINUTES); }

    static long displaySeconds(SharedPreferences prefs, int phase) {
        if (countUp(prefs) && phase != REST) {
            if (phase == IDLE) return 0;
            long millis = phase == PAUSED ? prefs.getLong(COUNTED, 0)
                    : countedMillis(prefs, SystemClock.elapsedRealtime());
            return millis / 1000;
        }
        if (phase == IDLE) return studyMinutes(prefs) * 60L;
        long remaining = phase == PAUSED ? prefs.getLong(REMAINING, 0)
                : Math.max(0, prefs.getLong(END, 0) - SystemClock.elapsedRealtime());
        return (remaining + 999) / 1000;
    }

    private static long countedMillis(SharedPreferences prefs, long now) {
        return prefs.getLong(COUNTED, 0) + Math.max(0, now - prefs.getLong(STARTED, now));
    }

    static void pause(Context context) {
        SharedPreferences prefs = Reminders.prefs(context);
        if (transitionQueued || prefs.contains(TRANSITION) || prefs.getInt(PHASE, IDLE) != STUDY) return;
        StatsTimeline.Moment at = StatsTracker.now();
        boolean countUp = countUp(prefs);
        long amount = countUp ? countedMillis(prefs, at.elapsed) : prefs.getLong(END, 0) - at.elapsed;
        if (!countUp && amount <= 0) {
            advanceIfDue(context);
            return;
        }
        requestTransition(context, prefs, at, PAUSED, countUp, amount);
    }

    static void resume(Context context) {
        SharedPreferences prefs = Reminders.prefs(context);
        if (transitionQueued || prefs.contains(TRANSITION) || prefs.getInt(PHASE, IDLE) != PAUSED) return;
        boolean countUp = countUp(prefs);
        long amount = prefs.getLong(countUp ? COUNTED : REMAINING, 0);
        if (countUp || amount > 0) requestTransition(context, prefs, StatsTracker.now(), STUDY, countUp, amount);
    }

    private static void requestTransition(Context context, SharedPreferences prefs, StatsTimeline.Moment at,
                                          int phase, boolean countUp, long amount) {
        if (BackupFlow.restoring || prefs.contains(BackupData.PENDING)) return;
        liveTransition = true;
        transitionQueued = true;
        StatsTracker tracker = StatsTracker.get(context);
        TimerChange change = new TimerChange(tracker.boot, at, phase, countUp, amount);
        if (!prefs.edit().putString(TRANSITION, change.encode()).commit()) {
            prefs.edit().remove(TRANSITION).apply();
            liveTransition = false;
            transitionQueued = false;
            Toast.makeText(context, "无法保存计时状态，请重试", Toast.LENGTH_SHORT).show();
            return;
        }
        queueTransition(context);
    }

    static boolean liveTransition() { return liveTransition; }

    private static void queueTransition(Context context) {
        transitionQueued = true;
        Context app = context.getApplicationContext();
        StatsTracker.get(app).completeTimerTransition(done -> {
            liveTransition = false;
            transitionQueued = false;
            if (done) advanceIfDue(app);
        });
    }

    static void finishTransition(Context context, TimerChange change, int boot) {
        SharedPreferences prefs = Reminders.prefs(context);
        SharedPreferences.Editor edit = prefs.edit().remove(TRANSITION);
        if (change.boot != boot || change.phase == IDLE) {
            cancelAlarm(context);
            edit.remove(END).remove(TIMER_BOOT).remove(STARTED);
            if (change.phase == IDLE || prefs.getInt(PHASE, IDLE) != PAUSED) {
                edit.remove(PHASE).remove(REMAINING).remove(COUNTED);
            }
        } else if (change.phase == PAUSED) {
            cancelAlarm(context);
            edit.putInt(PHASE, PAUSED).remove(END).remove(STARTED);
            if (change.countUp) edit.putLong(COUNTED, change.amount).remove(REMAINING);
            else edit.putLong(REMAINING, change.amount).remove(COUNTED);
        } else {
            Reminders.cancelJumps(context);
            edit.putInt(PHASE, STUDY).putInt(TIMER_BOOT, boot).remove(REMAINING);
            if (change.countUp) {
                cancelAlarm(context);
                edit.remove(END).putLong(STARTED, change.at.elapsed).putLong(COUNTED, change.amount);
            } else {
                schedule(context, change.deadline());
                edit.putLong(END, change.deadline()).remove(STARTED).remove(COUNTED);
            }
        }
        if (!edit.commit()) {
            prefs.edit().putString(TRANSITION, change.encode()).apply();
            throw new IllegalStateException("Unable to save timer transition");
        }
    }

    static final class TimerChange {
        final int boot, phase;
        final StatsTimeline.Moment at;
        final boolean countUp;
        final long amount;

        TimerChange(int boot, StatsTimeline.Moment at, int phase, boolean countUp, long amount) {
            this.boot = boot;
            this.at = at;
            this.phase = phase;
            this.countUp = countUp;
            this.amount = amount;
        }

        // Manual statistics can book an open span without requiring a scheduled Android alarm.
        long deadline() { return countUp ? Long.MAX_VALUE : at.elapsed + amount; }

        String encode() {
            return boot + "|" + at.elapsed + "|" + at.wall + "|" + at.zone.getId() + "|" + phase + "|" + amount
                    + "|" + countUp;
        }

        static TimerChange decode(String value) {
            String[] parts = value.split("\\|");
            return new TimerChange(Integer.parseInt(parts[0]), new StatsTimeline.Moment(Long.parseLong(parts[1]),
                    Long.parseLong(parts[2]), ZoneId.of(parts[3])), Integer.parseInt(parts[4]),
                    parts.length > 6 && Boolean.parseBoolean(parts[6]), Long.parseLong(parts[5]));
        }
    }

    private static PendingIntent pending(Context context) {
        return PendingIntent.getBroadcast(context, 1, new Intent(context, StudyTimer.class)
                .setAction(ALARM), PendingIntent.FLAG_IMMUTABLE);
    }

    private static void cancelAlarm(Context context) {
        context.getSystemService(AlarmManager.class).cancel(pending(context));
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
        if (prefs.contains(TRANSITION)) {
            if (!transitionQueued) queueTransition(context);
            return;
        }
        int phase = prefs.getInt(PHASE, IDLE);
        if (phase == STUDY && countUp(prefs)) {
            int boot = StatsTracker.get(context).boot;
            if (prefs.getInt(TIMER_BOOT, -1) != boot || prefs.getLong(STARTED, 0) > SystemClock.elapsedRealtime()) {
                stop(context);
            }
            return;
        }
        if ((phase != STUDY && phase != REST) || SystemClock.elapsedRealtime() < prefs.getLong(END, 0)) return;
        if (phase == STUDY) {
            int rest = restMinutes(prefs);
            startRest(context, rest);
            Reminders.post(context, 20, "学习时间到了", "休息 " + rest + " 分钟，起来活动一下。");
        } else {
            stop(context);
            Reminders.post(context, 20, "休息时间到了", "准备好了就开始下一轮学习。");
        }
    }

    @Override public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)) {
            restoreAfterBootBroadcast(context);
        } else if (EXACT_ACCESS.equals(action)) {
            SharedPreferences prefs = Reminders.prefs(context);
            if (!prefs.contains(TRANSITION) && remindersPaused(prefs)) {
                long end = prefs.getLong(END, 0);
                if (end != 0) schedule(context, end);
            }
        } else if (ALARM.equals(action)) {
            advanceIfDue(context);
        }
    }

    private static void restoreAfterBootBroadcast(Context context) {
        SharedPreferences prefs = Reminders.prefs(context);
        int boot = StatsTracker.get(context).boot;
        String queued = prefs.getString(TRANSITION, null);
        if (queued != null) {
            advanceIfDue(context);
        } else if (prefs.getInt(PHASE, IDLE) == PAUSED) {
            // A frozen duration is independent of the device's elapsed-realtime clock.
            prefs.edit().remove(END).remove(TIMER_BOOT).remove(STARTED).apply();
        } else if (boot >= 0 && prefs.getInt(TIMER_BOOT, -1) == boot && remindersPaused(prefs)) {
            // Android 15 can also deliver BOOT_COMPLETED after a force-stopped app is reopened.
            advanceIfDue(context);
            long end = prefs.getLong(END, 0);
            if (end > SystemClock.elapsedRealtime() && remindersPaused(prefs)) schedule(context, end);
        } else {
            stop(context);
        }
    }
}
