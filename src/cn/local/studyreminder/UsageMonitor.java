package cn.local.studyreminder;

import android.app.Service;
import android.app.KeyguardManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public final class UsageMonitor extends Service {
    private static final long POLL_INTERVAL = 2500;
    static final String REQUESTED = "monitorRequested";
    static boolean running;
    static long lastSuccessfulSample;
    static boolean queryUnavailable;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private long cursor;
    private long groupFrom;
    private long lastWall;
    private long lastElapsed;
    private ZoneId lastZone;
    private long statsFrom;
    private boolean statsForegroundKnown;
    private String lastResumed;
    private String foreground;
    private String activity;
    private String tracked;
    private Rule rule;
    private long nextAlert;

    private final Runnable poll = this::sample;
    private final BroadcastReceiver screen = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            cursor = 0;
            foreground = null;
            lastResumed = null;
            groupFrom = System.currentTimeMillis();
            statsFrom = groupFrom;
            statsForegroundKnown = false;
            StatsTracker.get(UsageMonitor.this).recordObservation(StatsTracker.now(), java.util.Collections.emptyList());
            resetSession();
            refresh();
        }
    };
    private final SharedPreferences.OnSharedPreferenceChangeListener changes = (settings, key) -> {
        boolean groupBoundary = StudyTimer.PHASE.equals(key) || EntertainmentGroup.MEMBERS.equals(key);
        if (groupBoundary) groupFrom = System.currentTimeMillis();
        if (key != null && key.startsWith(Rule.PREFIX)) statsFrom = System.currentTimeMillis();
        if (groupBoundary || (key != null && key.equals(Rule.PREFIX + tracked))) {
            resetSession();
            refresh();
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        prefs = Reminders.prefs(this);
        groupFrom = System.currentTimeMillis();
        statsFrom = groupFrom;
        prefs.registerOnSharedPreferenceChangeListener(changes);
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screen, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(screen, filter);
        Reminders.createChannels(this);
        startForeground(10, Reminders.notification(this, Reminders.STATUS, "App 使用提醒已开启",
                "点此管理计时规则").setOngoing(true).build());
        running = true;
        lastSuccessfulSample = 0;
        queryUnavailable = false;
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (BackupFlow.restoring || prefs.contains(BackupData.PENDING) || !Reminders.hasUsageAccess(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        prefs.edit().putBoolean(REQUESTED, true).apply();
        refresh();
        return START_STICKY;
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onDestroy() {
        running = false;
        handler.removeCallbacksAndMessages(null);
        unregisterReceiver(screen);
        prefs.unregisterOnSharedPreferenceChangeListener(changes);
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    private void refresh() {
        handler.removeCallbacks(poll);
        if (getSystemService(PowerManager.class).isInteractive()) handler.post(poll);
    }

    private void resetSession() {
        tracked = null;
        rule = null;
        nextAlert = Long.MAX_VALUE;
    }

    private void sample() {
        if (BackupFlow.restoring || prefs.contains(BackupData.PENDING) || !Reminders.hasUsageAccess(this)) {
            stopSelf();
            return;
        }
        StatsTimeline.Moment now = StatsTracker.now();
        long wall = now.wall;
        long elapsed = now.elapsed;
        // Usage events use wall time. A clock adjustment must not create extra usage.
        boolean adjusted = lastWall != 0
                && Math.abs((wall - lastWall) - (elapsed - lastElapsed)) > StatsTimeline.CLOCK_TOLERANCE_MS;
        if (adjusted) {
            cursor = 0;
            groupFrom = wall;
        }
        if (adjusted || (lastZone != null && !lastZone.equals(now.zone))
                || (lastWall != 0 && elapsed - lastElapsed > StatsTimeline.MAX_POLL_GAP_MS)) {
            statsFrom = wall;
            statsForegroundKnown = false;
        }
        lastWall = wall;
        lastElapsed = elapsed;
        lastZone = now.zone;
        Set<String> members = EntertainmentGroup.members(prefs);
        EntertainmentProgress progress = members.isEmpty() ? null : EntertainmentGroup.progress(prefs, wall);
        long previousUsed = progress == null ? 0 : progress.used;
        boolean groupReminder = false;
        boolean observed = readForeground(now, canInterrupt() ? progress : null, members);
        StudyTimer.advanceIfDue(this);
        if (!observed) {
            schedulePoll();
            return;
        }
        if (!canInterrupt()) {
            resetSession();
        } else if (members.contains(foreground)) {
            resetSession();
            groupReminder = checkGroup(progress);
        } else {
            checkRule(elapsed);
        }
        if (progress != null && (previousUsed != progress.used || groupReminder)) {
            EntertainmentGroup.saveProgress(prefs, progress);
        }
        schedulePoll();
    }

    private void schedulePoll() {
        handler.removeCallbacks(poll);
        handler.postDelayed(poll, POLL_INTERVAL);
    }

    private UsageEvents queryEvents(long from, long until) {
        try {
            return getSystemService(UsageStatsManager.class).queryEvents(from, until);
        } catch (SecurityException revoked) {
            return null;
        }
    }

    private boolean readForeground(StatsTimeline.Moment now, EntertainmentProgress progress, Set<String> members) {
        long wall = now.wall;
        long end = wall - 750;
        if (cursor == 0 || cursor > end) {
            foreground = null;
            lastResumed = null;
            resetSession();
            cursor = end - 5 * 60000L;
        }
        UsageEvents events = queryEvents(cursor, end);
        if (events == null) {
            queryUnavailable = true;
            groupFrom = wall;
            statsFrom = wall;
            statsForegroundKnown = false;
            cursor = 0;
            foreground = null;
            lastResumed = null;
            resetSession();
            StatsTracker.get(this).recordObservation(now, java.util.Collections.emptyList());
            return false;
        }
        queryUnavailable = false;
        lastSuccessfulSample = wall;
        boolean unlocked = isUnlocked();
        if (!unlocked) {
            statsFrom = wall;
            statsForegroundKnown = false;
        }
        List<StatsTimeline.Span> observed = new ArrayList<>();
        long segment = cursor;
        cursor = end;
        UsageEvents.Event event = new UsageEvents.Event();
        while (events.hasNextEvent()) {
            events.getNextEvent(event);
            if (progress != null && members.contains(foreground)) {
                progress.add(Math.max(segment, groupFrom), event.getTimeStamp());
            }
            if (unlocked) addObservation(observed, now, segment, event.getTimeStamp());
            segment = event.getTimeStamp();
            String pkg = event.getPackageName();
            int type = event.getEventType();
            if (type == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                if (!Objects.equals(lastResumed, pkg)) resetSession();
                lastResumed = pkg;
                foreground = pkg;
                activity = event.getClassName();
                if (unlocked) statsForegroundKnown = true;
            } else if (type == UsageEvents.Event.MOVE_TO_BACKGROUND
                    && Objects.equals(foreground, pkg)
                    && Objects.equals(activity, event.getClassName())) {
                foreground = null;
            }
        }
        if (progress != null && members.contains(foreground)) {
            progress.add(Math.max(segment, groupFrom), end);
        }
        if (unlocked) addObservation(observed, now, segment, end);
        StatsTracker.get(this).recordObservation(now, observed);
        return true;
    }

    private void addObservation(List<StatsTimeline.Span> observed, StatsTimeline.Moment now,
                                long fromWall, long toWall) {
        long start = Math.max(fromWall, statsFrom);
        if (!statsForegroundKnown || start >= toWall) return;
        Rule current = Rule.load(prefs, foreground);
        int app = StatsTimeline.UNKNOWN_APP;
        if (current != null) {
            app = current.study ? StatsTimeline.STUDY_APP : current.studyDuringManualSession
                    ? StatsTimeline.DUAL_USE_APP : StatsTimeline.ENTERTAINMENT_APP;
        }
        observed.add(new StatsTimeline.Span(now.elapsed + (start - now.wall),
                now.elapsed + (toWall - now.wall), app));
    }

    private boolean checkGroup(EntertainmentProgress progress) {
        long interval = EntertainmentGroup.minutes(prefs) * 60000L;
        if (!progress.due(interval) || !stillInForeground(foreground)) return false;
        Rule current = Rule.load(prefs, foreground);
        if (current == null || current.study) return false;
        progress.markNotified(interval);
        if (current.action != Rule.AFTER_GAME || !Reminders.hasPendingJump(this, foreground)) {
            deliverRule(foreground, current);
        }
        return true;
    }

    private void checkRule(long now) {
        if (!Objects.equals(tracked, foreground)) {
            tracked = foreground;
            rule = Rule.load(prefs, tracked);
            nextAlert = rule == null ? Long.MAX_VALUE : now + rule.minutes * 60000L;
        }
        if (rule == null || now < nextAlert) return;
        nextAlert = rule.action != Rule.AFTER_GAME && rule.repeat
                ? now + rule.minutes * 60000L : Long.MAX_VALUE;
        deliverRule(tracked, rule);
    }

    private void deliverRule(String source, Rule current) {
        if (current.action == Rule.NOTIFY_ONLY) {
            Reminders.post(this, 21, current.study ? "该休息一下了" : "娱乐时间到了", current.message);
            return;
        }
        String available = null;
        Intent firstLaunch = null;
        for (String target : current.targets) {
            firstLaunch = OpenStudyActivity.launchIntent(this, target);
            if (firstLaunch != null) {
                available = target;
                break;
            }
        }
        boolean multiple = current.targets.size() > 1;
        Intent launch = multiple && firstLaunch != null
                ? OpenStudyActivity.route(this, source, current) : firstLaunch;
        // Keep a notification if Android silently blocks bringing the target to the front.
        Reminders.postJump(this, source, current, launch != null);
        if (current.action == Rule.JUMP_NOW && Settings.canDrawOverlays(this)
                && canInterrupt() && stillInForeground(source)
                && OpenStudyActivity.open(this, launch) && !multiple) {
            String target = available;
            handler.postDelayed(() -> {
                if (target.equals(foreground)) Reminders.cancelJump(this, source);
            }, 2 * POLL_INTERVAL);
        }
    }

    private boolean canInterrupt() {
        return prefs.getInt(StudyTimer.PHASE, StudyTimer.IDLE) == StudyTimer.IDLE
                && isUnlocked();
    }

    private boolean isUnlocked() {
        return getSystemService(PowerManager.class).isInteractive()
                && !getSystemService(KeyguardManager.class).isKeyguardLocked();
    }

    private boolean stillInForeground(String source) {
        long end = System.currentTimeMillis() + 1;
        if (cursor >= end || !Reminders.hasUsageAccess(this)) return false;
        UsageEvents latest = queryEvents(cursor, end);
        if (latest == null) return false;
        String currentActivity = activity;
        boolean active = true;
        UsageEvents.Event event = new UsageEvents.Event();
        while (latest.hasNextEvent()) {
            latest.getNextEvent(event);
            if (event.getEventType() == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                if (!source.equals(event.getPackageName())) return false;
                currentActivity = event.getClassName();
                active = true;
            } else if (event.getEventType() == UsageEvents.Event.MOVE_TO_BACKGROUND
                    && source.equals(event.getPackageName())
                    && Objects.equals(currentActivity, event.getClassName())) {
                active = false;
            }
        }
        return active;
    }
}
