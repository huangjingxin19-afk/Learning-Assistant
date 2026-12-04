package cn.local.studyreminder;

import android.content.res.ColorStateList;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import cn.local.studyreminder.AppPicker.Entry;

final class AppUsageScreen {
    private static final String[] FILTERS = {"全部", "学习", "娱乐"};
    private final MainActivity activity;
    private final StatsTracker tracker;
    private final Runnable render;
    private final Map<String, TextView> rankRows = new LinkedHashMap<>();
    private final Map<LocalDate, TextView> dayRows = new LinkedHashMap<>();
    private final Map<LocalDate, ProgressBar> bars = new LinkedHashMap<>();
    private boolean open;
    private String packageName;
    private int filter, trendDays = 7, revision;
    private long lastQuery;
    private LocalDate from, until, trendEnd;
    private LinearLayout root, content;
    private TextView status;

    AppUsageScreen(MainActivity activity, StatsTracker tracker, Bundle saved, Runnable render) {
        this.activity = activity;
        this.tracker = tracker;
        this.render = render;
        if (saved != null) {
            open = saved.getBoolean("appUsageOpen");
            packageName = saved.getString("appUsagePackage");
            filter = saved.getInt("appUsageFilter");
            trendDays = saved.getInt("appUsageTrend", 7);
        }
    }

    void save(Bundle state) {
        state.putBoolean("appUsageOpen", open);
        state.putString("appUsagePackage", packageName);
        state.putInt("appUsageFilter", filter);
        state.putInt("appUsageTrend", trendDays);
    }

    boolean isOpen() { return open; }

    void open() {
        open = true;
        filter = AppUsage.ALL;
        render.run();
    }

    boolean back() {
        if (!open) return false;
        if (packageName == null) open = false;
        else packageName = null;
        render.run();
        return true;
    }

    void show(LinearLayout root, LocalDate from, LocalDate until, LocalDate today) {
        this.root = root;
        this.from = from;
        LocalDate tomorrow = today.plusDays(1);
        this.until = until.isAfter(tomorrow) ? tomorrow : until;
        trendEnd = this.until.minusDays(1);
        revision++;
        rankRows.clear();
        dayRows.clear();
        bars.clear();
        root.addView(activity.control(packageName == null ? "返回学习星空" : "返回 App 排行",
                MainActivity.SURFACE, MainActivity.GREEN, this::back));
        LinearLayout card = activity.card(root, MainActivity.SURFACE);
        if (packageName == null) {
            activity.text(card, "App 使用统计", 22, MainActivity.INK, true);
            activity.label(card, from.equals(until.minusDays(1)) ? from.toString()
                    : from + " – " + until.minusDays(1));
            LinearLayout choices = choiceRow(card);
            for (int i = 0; i < FILTERS.length; i++) {
                int selected = i;
                addChoice(choices, FILTERS[i], filter == i, () -> {
                    filter = selected;
                    render.run();
                });
            }
            activity.label(card, "统计已配置规则且观测到的前台使用。次数按会话开始统计。");
        } else {
            activity.text(card, activity.appName(packageName), 22, MainActivity.INK, true);
            activity.label(card, "截至 " + trendEnd + " 的每日使用时长");
            LinearLayout choices = choiceRow(card);
            addChoice(choices, "最近 7 天", trendDays == 7, () -> changeTrend(7));
            addChoice(choices, "最近 30 天", trendDays == 30, () -> changeTrend(30));
        }
        status = activity.label(card, "正在读取 App 用量…");
        content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        card.addView(content);
        if (packageName != null) addTrendRows();
        load();
    }

    void refresh() {
        if (root != null && root.isAttachedToWindow() && SystemClock.elapsedRealtime() - lastQuery >= 5000) load();
    }

    private void load() {
        lastQuery = SystemClock.elapsedRealtime();
        int request = revision;
        LinearLayout target = content;
        if (packageName == null) {
            tracker.queryAppRanks(from, until, filter, rows -> {
                if (request == revision && target.isAttachedToWindow()) showRanks(rows);
            });
        } else {
            tracker.queryAppTrend(packageName, trendEnd.minusDays(trendDays - 1), trendEnd.plusDays(1), days -> {
                if (request == revision && target.isAttachedToWindow()) showTrend(days);
            });
        }
    }

    private void showRanks(List<AppUsage.Rank> ranks) {
        if (ranks == null) {
            message("暂时无法读取 App 用量");
            return;
        }
        message(ranks.isEmpty() ? "所选范围暂无 App 使用记录" : "");
        List<String> packages = new ArrayList<>();
        for (AppUsage.Rank rank : ranks) packages.add(rank.packageName);
        if (!packages.equals(new ArrayList<>(rankRows.keySet()))) {
            content.removeAllViews();
            rankRows.clear();
            for (String pkg : packages) {
                Entry entry = activity.entry(pkg);
                rankRows.put(pkg, activity.row(content, entry, activity.appName(pkg), "", () -> {
                    packageName = pkg;
                    trendDays = 7;
                    render.run();
                }));
            }
        }
        for (AppUsage.Rank rank : ranks) {
            setText(rankRows.get(rank.packageName), SkyScreen.duration(rank.millis) + "  ·  " + rank.visits + " 次");
        }
    }

    private void addTrendRows() {
        for (int i = 0; i < trendDays; i++) {
            LocalDate day = trendEnd.minusDays(i);
            dayRows.put(day, activity.label(content, day.toString()));
            ProgressBar bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
            bar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            bar.setMax(1000);
            bar.setProgressTintList(ColorStateList.valueOf(MainActivity.GREEN));
            content.addView(bar, new LinearLayout.LayoutParams(-1, activity.dp(12)));
            bars.put(day, bar);
        }
    }

    private void showTrend(Map<LocalDate, Long> days) {
        if (days == null) {
            message("暂时无法读取 App 用量");
            return;
        }
        message(days.isEmpty() ? "所选范围暂无 App 使用记录" : "");
        long peak = 1;
        for (long millis : days.values()) peak = Math.max(peak, millis);
        for (Map.Entry<LocalDate, TextView> row : dayRows.entrySet()) {
            LocalDate day = row.getKey();
            Long millis = days.get(day);
            setText(row.getValue(), day + "  ·  " + (millis == null ? "无记录" : SkyScreen.duration(millis)));
            bars.get(day).setProgress(millis == null ? 0 : (int) Math.max(1, 1000.0 * millis / peak));
        }
    }

    private void changeTrend(int days) {
        trendDays = days;
        render.run();
    }

    private LinearLayout choiceRow(LinearLayout parent) {
        LinearLayout choices = new LinearLayout(activity);
        parent.addView(choices);
        return choices;
    }

    private void addChoice(LinearLayout parent, String label, boolean selected, Runnable action) {
        Button button = activity.control(label, selected ? MainActivity.PALE_GREEN : MainActivity.SURFACE,
                MainActivity.GREEN, action);
        button.setSelected(selected);
        parent.addView(button, new LinearLayout.LayoutParams(0, -2, 1));
    }

    private void message(String text) {
        setText(status, text);
        status.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private static void setText(TextView view, String text) {
        if (!android.text.TextUtils.equals(view.getText(), text)) view.setText(text);
    }
}
