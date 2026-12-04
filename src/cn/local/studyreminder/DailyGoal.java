package cn.local.studyreminder;

import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.os.SystemClock;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import java.time.LocalDate;

final class DailyGoal {
    static final String MINUTES = "dailyGoalMinutes";
    static final int MAX_MINUTES = 1440;

    private final MainActivity activity;
    private final SharedPreferences prefs;
    private final StatsTracker tracker;
    private TextView todayLabel, detail;
    private ProgressBar progress;
    private LocalDate date;
    private long lastQuery, studyMillis;
    private boolean ready, failed;

    DailyGoal(MainActivity activity) {
        this.activity = activity;
        prefs = Reminders.prefs(activity);
        tracker = StatsTracker.get(activity);
    }

    void show(LinearLayout root) {
        LinearLayout card = activity.card(root, MainActivity.SURFACE);
        todayLabel = activity.text(card, "今日学习", 17, MainActivity.INK, true);
        detail = activity.label(card, "");
        progress = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(1000);
        progress.setProgressTintList(ColorStateList.valueOf(MainActivity.GREEN));
        progress.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        card.addView(progress, new LinearLayout.LayoutParams(-1, activity.dp(12)));
        card.addView(activity.control("设置每日目标", MainActivity.SURFACE, MainActivity.GREEN, this::edit));
        date = null;
        refresh();
    }

    void refresh() {
        if (todayLabel == null || !todayLabel.isAttachedToWindow()) return;
        LocalDate today = LocalDate.now();
        long now = SystemClock.elapsedRealtime();
        if (!today.equals(date)) {
            date = today;
            ready = failed = false;
            update();
        } else if (now - lastQuery < 5000) {
            return;
        }
        lastQuery = now;
        TextView target = todayLabel;
        tracker.query(today, today.plusDays(1), snapshot -> {
            if (target != todayLabel || !target.isAttachedToWindow() || !today.equals(date)) return;
            failed = snapshot == null;
            if (!failed) {
                StatsTracker.Day day = snapshot.days.get(today);
                studyMillis = day == null ? 0 : day.study();
                ready = true;
            }
            update();
        });
    }

    private void update() {
        int minutes = prefs.getInt(MINUTES, 0);
        long goal = minutes * 60000L;
        todayLabel.setText(ready ? "今日学习 " + SkyScreen.duration(studyMillis) : "今日学习");
        progress.setVisibility(ready && goal > 0 ? View.VISIBLE : View.GONE);
        if (failed) detail.setText("暂时无法读取今日学习记录");
        else if (!ready) detail.setText("正在读取今日记录…");
        else if (goal == 0) detail.setText("尚未设置每日目标");
        else {
            progress.setProgress((int) Math.min(1000, Math.floor(studyMillis * 1000.0 / goal)));
            long remaining = goal - studyMillis;
            detail.setText(remaining <= 0 ? "已达成每日目标 · " + minutes + " 分钟"
                    : "目标 " + minutes + " 分钟 · 还差 " + ((remaining + 59999) / 60000) + " 分钟");
        }
    }

    private void edit() {
        int saved = prefs.getInt(MINUTES, 0);
        EditText input = new EditText(activity);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setHint("1–1440");
        if (saved > 0) input.setText(String.valueOf(saved));
        AlertDialog.Builder builder = new AlertDialog.Builder(activity).setTitle("每日目标（分钟）")
                .setView(input).setNegativeButton("取消", null).setPositiveButton("保存", null);
        if (saved > 0) builder.setNeutralButton("关闭目标", (dialog, which) -> {
            prefs.edit().remove(MINUTES).apply();
            update();
        });
        AlertDialog dialog = builder.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                int minutes = Integer.parseInt(input.getText().toString().trim());
                if (minutes >= 1 && minutes <= MAX_MINUTES) {
                    prefs.edit().putInt(MINUTES, minutes).apply();
                    update();
                    dialog.dismiss();
                    return;
                }
            } catch (NumberFormatException ignored) {}
            input.setError("请输入 1–1440 分钟");
        });
    }
}
