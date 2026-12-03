package cn.local.studyreminder;

import android.app.Notification;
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
    private static final int HEIGHT_DP = 48;
    static boolean running;

    private SharedPreferences prefs;
    private WindowManager windows;
    private WindowManager.LayoutParams position;
    private Button button;
    private final SharedPreferences.OnSharedPreferenceChangeListener changes = (settings, key) -> {
        if (StudyTimer.PHASE.equals(key)) displayPhase();
    };

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (STOP.equals(action) || !Settings.canDrawOverlays(this)) {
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
        startForeground(NOTIFICATION_ID, Reminders.notification(this, Reminders.STATUS,
                "学习悬浮按钮已开启", "在其他 App 里也可以开始学习计时")
                .addAction(new Notification.Action.Builder(null, "开始学习", serviceAction(START_STUDY)).build())
                .addAction(new Notification.Action.Builder(null, "关闭悬浮按钮", serviceAction(STOP)).build())
                .setOngoing(true).build());
        prefs = Reminders.prefs(this);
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

    private void createButton(Context overlay) {
        position = new WindowManager.LayoutParams(dp(WIDTH_DP), dp(HEIGHT_DP),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        position.gravity = Gravity.TOP | Gravity.LEFT;
        position.setTitle("Study Reminder floating button");
        Point size = availableSize();
        moveTo(prefs.getInt("floatingX", size.x - position.width - dp(8)),
                prefs.getInt("floatingY", size.y / 3));

        button = new Button(new ContextThemeWrapper(overlay, android.R.style.Theme_Material_Light_NoActionBar));
        button.setAllCaps(false);
        button.setTextColor(Color.WHITE);
        button.setTextSize(14);
        button.setPadding(dp(4), 0, dp(4), 0);
        button.setMinWidth(0);
        button.setMinHeight(0);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(0xff205e55);
        shape.setCornerRadius(dp(24));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44ffffff), shape, null));
        button.setOnClickListener(view -> startStudy());
        button.setOnTouchListener(new Drag());
        displayPhase();
    }

    private void displayPhase() {
        int phase = prefs.getInt(StudyTimer.PHASE, StudyTimer.IDLE);
        button.setText(phase == StudyTimer.STUDY ? "学习中" : phase == StudyTimer.REST ? "休息中" : "开始学习");
    }

    private void startStudy() {
        StudyTimer.advanceIfDue(this);
        if (prefs.getInt(StudyTimer.PHASE, StudyTimer.IDLE) != StudyTimer.IDLE) {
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
        position.x = Math.max(0, Math.min(x, size.x - position.width));
        position.y = Math.max(0, Math.min(y, size.y - position.height));
        if (button != null && button.isAttachedToWindow()) windows.updateViewLayout(button, position);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (position != null) moveTo(position.x, position.y);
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

        @Override public boolean onTouch(View view, MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    startX = event.getRawX();
                    startY = event.getRawY();
                    left = position.x;
                    top = position.y;
                    dragged = false;
                    view.setPressed(true);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    int dx = Math.round(event.getRawX() - startX);
                    int dy = Math.round(event.getRawY() - startY);
                    dragged |= Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop;
                    if (dragged) {
                        view.setPressed(false);
                        moveTo(left + dx, top + dy);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    view.setPressed(false);
                    if (dragged) {
                        prefs.edit().putInt("floatingX", position.x).putInt("floatingY", position.y).apply();
                    } else {
                        view.performClick();
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    view.setPressed(false);
                    return true;
                default:
                    return false;
            }
        }
    }
}
