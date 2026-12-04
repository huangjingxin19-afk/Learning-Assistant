package cn.local.studyreminder;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;
import android.view.ContextThemeWrapper;
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.widget.Button;
import android.widget.Toast;

public final class FloatingStudyService extends Service {
    private static final String STOP = "cn.local.studyreminder.HIDE_FLOATING_STUDY";
    private static final String START_STUDY = "cn.local.studyreminder.START_FLOATING_STUDY_TIMER";
    private static final int NOTIFICATION_ID = 11;
    private static final int WIDTH_DP = 90;
    private static final int HANDLE_WIDTH_DP = 38;
    private static final int HEIGHT_DP = 48;
    private static final int EDGE_THRESHOLD_DP = 20;
    private static final int EXPAND_MARGIN_DP = 24;
    private static final String FLOATING_X = "floatingX";
    private static final String FLOATING_Y = "floatingY";
    private static final String FLOATING_EDGE = "floatingEdge";
    private enum Edge { NONE, LEFT, RIGHT }

    static boolean running;

    private SharedPreferences prefs;
    private WindowManager windows;
    private WindowManager.LayoutParams position;
    private Button button;
    private Edge edge;
    private final SharedPreferences.OnSharedPreferenceChangeListener changes = (settings, key) -> {
        if (StudyTimer.PHASE.equals(key)) {
            displayPhase();
            getSystemService(NotificationManager.class).notify(NOTIFICATION_ID, shortcutNotification());
        }
    };

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (STOP.equals(action) || BackupFlow.restoring || Reminders.prefs(this).contains(BackupData.PENDING)
                || !Settings.canDrawOverlays(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (START_STUDY.equals(action)) {
            if (running) startStudy();
            else stopSelf();
            return START_NOT_STICKY;
        }
        if (running) return START_NOT_STICKY;
        Reminders.createChannels(this);
        prefs = Reminders.prefs(this);
        startForeground(NOTIFICATION_ID, shortcutNotification());
        Context overlay = this;
        if (Build.VERSION.SDK_INT >= 30) {
            Display display = getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
            if (display == null) {
                stopSelf();
                return START_NOT_STICKY;
            }
            overlay = createDisplayContext(display)
                    .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null);
        }
        windows = overlay.getSystemService(WindowManager.class);
        createButton(overlay);
        try {
            windows.addView(button, position);
        } catch (SecurityException | WindowManager.BadTokenException denied) {
            stopSelf();
            return START_NOT_STICKY;
        }
        prefs.registerOnSharedPreferenceChangeListener(changes);
        running = true;
        return START_NOT_STICKY;
    }

    private PendingIntent serviceAction(String action) {
        return PendingIntent.getService(this, 0, new Intent(this, FloatingStudyService.class)
                .setAction(action), PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification shortcutNotification() {
        boolean paused = prefs.getInt(StudyTimer.PHASE, StudyTimer.IDLE) == StudyTimer.PAUSED;
        return Reminders.notification(this, Reminders.STATUS, "学习悬浮按钮已开启",
                paused ? "本轮学习已暂停" : "在其他 App 里也可以开始学习计时")
                .addAction(new Notification.Action.Builder(null, paused ? "继续学习" : "开始学习",
                        serviceAction(START_STUDY)).build())
                .addAction(new Notification.Action.Builder(null, "关闭悬浮按钮", serviceAction(STOP)).build())
                .setOngoing(true).build();
    }

    private void createButton(Context overlay) {
        position = new WindowManager.LayoutParams(dp(WIDTH_DP), dp(HEIGHT_DP),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        position.gravity = Gravity.TOP | Gravity.LEFT;
        position.setTitle("Study Reminder floating button");
        if (Build.VERSION.SDK_INT >= 30) {
            position.setFitInsetsTypes(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            position.setFitInsetsIgnoringVisibility(true);
        }
        String savedEdge = prefs.getString(FLOATING_EDGE, "");
        edge = Edge.LEFT.name().equals(savedEdge) ? Edge.LEFT
                : Edge.RIGHT.name().equals(savedEdge) ? Edge.RIGHT : Edge.NONE;

        button = new Button(new ContextThemeWrapper(overlay, android.R.style.Theme_Material_Light_NoActionBar));
        button.setAllCaps(false);
        button.setTextColor(Color.WHITE);
        button.setMinWidth(0);
        button.setMinHeight(0);
        button.setGravity(Gravity.CENTER);
        button.setOnClickListener(view -> {
            if (edge == Edge.NONE) startStudy();
            else expand();
        });
        button.setOnTouchListener(new Drag());
        Point size = availableSize();
        updateAppearance();
        moveTo(prefs.getInt(FLOATING_X, size.x - position.width - dp(8)),
                prefs.getInt(FLOATING_Y, size.y / 3));
    }

    private void updateAppearance() {
        boolean expanded = edge == Edge.NONE;
        button.setTextSize(expanded ? 14 : 22);
        int padding = dp(expanded ? 4 : 0);
        button.setPadding(padding, 0, padding, 0);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(0xff205e55);
        float left = edge == Edge.LEFT ? 0 : dp(24);
        float right = edge == Edge.RIGHT ? 0 : dp(24);
        shape.setCornerRadii(new float[]{left, left, right, right, right, right, left, left});
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44ffffff), shape, null));
        button.setContentDescription(expanded ? null : "展开学习悬浮按钮");
        displayPhase();
    }

    private void displayPhase() {
        if (edge != Edge.NONE) {
            button.setText(edge == Edge.LEFT ? "›" : "‹");
            return;
        }
        int phase = prefs.getInt(StudyTimer.PHASE, StudyTimer.IDLE);
        button.setText(phase == StudyTimer.STUDY ? "学习中" : phase == StudyTimer.REST ? "休息中"
                : phase == StudyTimer.PAUSED ? "继续学习" : "开始学习");
    }

    private void startStudy() {
        StudyTimer.advanceIfDue(this);
        if (prefs.contains(StudyTimer.TRANSITION)) return;
        int phase = prefs.getInt(StudyTimer.PHASE, StudyTimer.IDLE);
        if (phase == StudyTimer.PAUSED) {
            StudyTimer.resume(this);
            return;
        }
        if (phase != StudyTimer.IDLE) {
            Toast.makeText(this, "本轮计时仍在进行", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!Reminders.canNotify(this)) {
            Toast.makeText(this, "请先开启学习休息提醒的通知权限", Toast.LENGTH_SHORT).show();
            return;
        }
        StudyTimer.start(this,
                prefs.getInt(StudyTimer.STUDY_MINUTES, StudyTimer.DEFAULT_STUDY_MINUTES),
                prefs.getInt(StudyTimer.REST_MINUTES, StudyTimer.DEFAULT_REST_MINUTES));
    }

    private Point availableSize() {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowMetrics metrics = windows.getCurrentWindowMetrics();
            Rect bounds = metrics.getBounds();
            Insets insets = metrics.getWindowInsets().getInsetsIgnoringVisibility(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            return new Point(bounds.width() - insets.left - insets.right,
                    bounds.height() - insets.top - insets.bottom);
        }
        Point size = new Point();
        windows.getDefaultDisplay().getSize(size);
        return size;
    }

    private void moveTo(int x, int y) {
        Point size = availableSize();
        position.width = Math.min(dp(edge == Edge.NONE ? WIDTH_DP : HANDLE_WIDTH_DP), Math.max(1, size.x));
        position.height = Math.min(dp(HEIGHT_DP), Math.max(1, size.y));
        int lastX = size.x - position.width;
        position.x = edge == Edge.LEFT ? 0 : clamp(edge == Edge.RIGHT ? lastX : x, lastX);
        position.y = clamp(y, size.y - position.height);
        if (button != null && button.isAttachedToWindow()) windows.updateViewLayout(button, position);
    }

    private static int clamp(int value, int upper) {
        return Math.max(0, Math.min(value, upper));
    }

    private void expand() {
        Edge previous = edge;
        edge = Edge.NONE;
        updateAppearance();
        int inset = dp(EXPAND_MARGIN_DP);
        int x = previous == Edge.LEFT ? inset : availableSize().x - dp(WIDTH_DP) - inset;
        moveTo(x, position.y);
        savePosition();
    }

    private void finishDrag(int offsetX) {
        if (edge == Edge.NONE) {
            int threshold = dp(EDGE_THRESHOLD_DP);
            int rightGap = availableSize().x - position.x - position.width;
            if (offsetX <= -threshold && position.x <= threshold) edge = Edge.LEFT;
            else if (offsetX >= threshold && rightGap <= threshold) edge = Edge.RIGHT;
            if (edge != Edge.NONE) {
                updateAppearance();
                moveTo(position.x, position.y);
            }
        }
        savePosition();
    }

    private void savePosition() {
        prefs.edit().putInt(FLOATING_X, position.x).putInt(FLOATING_Y, position.y)
                .putString(FLOATING_EDGE, edge.name()).apply();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (button != null) {
            updateAppearance();
            moveTo(position.x, position.y);
        }
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onDestroy() {
        running = false;
        if (prefs != null) prefs.unregisterOnSharedPreferenceChangeListener(changes);
        if (button != null && button.isAttachedToWindow()) windows.removeViewImmediate(button);
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    private final class Drag implements View.OnTouchListener {
        private final int touchSlop = ViewConfiguration.get(button.getContext()).getScaledTouchSlop();
        private float startX;
        private float startY;
        private int left;
        private int top;
        private boolean dragged;
        private boolean active;

        @Override public boolean onTouch(View view, MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    startX = event.getRawX();
                    startY = event.getRawY();
                    left = position.x;
                    top = position.y;
                    dragged = false;
                    active = true;
                    view.setPressed(true);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (active) dragTo(view, event);
                    return true;
                case MotionEvent.ACTION_UP:
                    if (!active) return true;
                    int offsetX = dragTo(view, event);
                    active = false;
                    view.setPressed(false);
                    if (dragged) {
                        finishDrag(offsetX);
                    } else {
                        view.performClick();
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                case MotionEvent.ACTION_POINTER_DOWN:
                    if (active && dragged) moveTo(left, top);
                    active = false;
                    view.setPressed(false);
                    return true;
                default:
                    return false;
            }
        }

        private int dragTo(View view, MotionEvent event) {
            int dx = Math.round(event.getRawX() - startX);
            int dy = Math.round(event.getRawY() - startY);
            dragged |= Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop;
            if (dragged) {
                view.setPressed(false);
                moveTo(left + dx, top + dy);
            }
            return dx;
        }
    }
}
