package cn.local.studyreminder;

import android.Manifest;
import android.app.AppOpsManager;
import android.app.ActivityOptions;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Process;
import android.service.notification.StatusBarNotification;

final class Reminders {
    static final String ALERTS = "reminders";
    static final String STATUS = "monitor";
    static final String DEFAULT_PLAY = "看了一会儿了，先去背 5 个单词。";
    static final String DEFAULT_STUDY = "学了一会儿了，休息一下吧。";
    private static final String JUMP_TAG = "jump:";
    private static final int JUMP_ID = 23;

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    static boolean hasUsageAccess(Context context) {
        AppOpsManager ops = context.getSystemService(AppOpsManager.class);
        return ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(), context.getPackageName()) == AppOpsManager.MODE_ALLOWED;
    }

    static boolean canNotify(Context context) {
        if (Build.VERSION.SDK_INT >= 33
                && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) return false;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        createChannels(context);
        return manager.areNotificationsEnabled()
                && manager.getNotificationChannel(ALERTS).getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    static void createChannels(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        NotificationChannel alerts = new NotificationChannel(ALERTS, "学习与休息提醒",
                NotificationManager.IMPORTANCE_HIGH);
        alerts.enableVibration(true);
        manager.createNotificationChannel(alerts);
        manager.createNotificationChannel(new NotificationChannel(STATUS, "使用计时状态",
                NotificationManager.IMPORTANCE_LOW));
    }

    static Notification.Builder notification(Context context, String channel, String title, String message) {
        Intent intent = new Intent(context, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent open = PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(context, channel).setSmallIcon(R.drawable.ic_bell)
                .setContentTitle(title).setContentText(message).setContentIntent(open);
    }

    static Notification.Action timerAction(Context context) {
        Intent intent = new Intent(context, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.TIMER_ENTRY, true);
        PendingIntent open = PendingIntent.getActivity(context, 2, intent, PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder(R.drawable.ic_bell, "打开计时", open).build();
    }

    static void post(Context context, int id, String title, String message) {
        if (!canNotify(context)) return;
        context.getSystemService(NotificationManager.class).notify(id,
                notification(context, ALERTS, title, message)
                        .setStyle(new Notification.BigTextStyle().bigText(message))
                        .setAutoCancel(true).build());
    }

    static void postJump(Context context, String source, Rule rule, boolean targetAvailable) {
        if (!canNotify(context)) return;
        boolean game = rule.action == Rule.AFTER_GAME;
        String title = game ? "打完这局再去学习" : "娱乐时间到了";
        String text = targetAvailable ? rule.message : rule.message + "（跳转目标不可用）";
        Notification.Builder notice = notification(context, ALERTS, title, text)
                .setStyle(new Notification.BigTextStyle().bigText(text)).setAutoCancel(true);
        if (targetAvailable) {
            Intent route = OpenStudyActivity.route(context, source, rule);
            ActivityOptions options = ActivityOptions.makeBasic();
            if (Build.VERSION.SDK_INT >= 35) {
                options.setPendingIntentCreatorBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
            }
            PendingIntent open = PendingIntent.getActivity(context, 0, route,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_CANCEL_CURRENT, options.toBundle());
            notice.setContentIntent(game ? null : open).addAction(new Notification.Action.Builder(
                    null, game ? "这局结束，去学习" : rule.targets.size() > 1 ? "选择学习 App" : "打开学习 App", open).build());
        } else if (game) {
            notice.setContentIntent(null);
        }
        context.getSystemService(NotificationManager.class).notify(JUMP_TAG + source, JUMP_ID, notice.build());
    }

    static void cancelJump(Context context, String source) {
        context.getSystemService(NotificationManager.class).cancel(JUMP_TAG + source, JUMP_ID);
    }

    static boolean hasPendingJump(Context context, String source) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        for (StatusBarNotification notice : manager.getActiveNotifications()) {
            if (notice.getId() == JUMP_ID && (JUMP_TAG + source).equals(notice.getTag())) return true;
        }
        return false;
    }

    static void cancelJumps(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        for (StatusBarNotification notice : manager.getActiveNotifications()) {
            String tag = notice.getTag();
            if (notice.getId() == JUMP_ID && tag != null && tag.startsWith(JUMP_TAG)) {
                manager.cancel(tag, JUMP_ID);
            }
        }
    }
}
