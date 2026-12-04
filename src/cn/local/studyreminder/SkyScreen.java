package cn.local.studyreminder;

import android.os.Bundle;
import android.os.SystemClock;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import cn.local.studyreminder.StatsTracker.Day;
import cn.local.studyreminder.StatsTracker.Snapshot;

final class SkyScreen {
    private enum Range { DAY, WEEK, MONTH }

    private final MainActivity activity;
    private final StatsTracker tracker;
    private final GrowthScreen growth;
    private final ArrayDeque<Selection> parents = new ArrayDeque<>();
    private Selection selection = new Selection(Range.DAY, LocalDate.now(), null);
    private LinearLayout root;
    private LearningSkyView sky;
    private TextView study, breakdown, other, coverage;
    private List<Period> periods;
    private final List<TextView> rows = new ArrayList<>();
    private long lastQuery;
    private int revision;
    private LocalDate renderedToday;

    SkyScreen(MainActivity activity, Bundle saved) {
        this.activity = activity;
        tracker = StatsTracker.get(activity);
        growth = new GrowthScreen(activity, tracker, saved, this::render);
        if (saved != null && saved.containsKey("skySelection")) {
            selection = Selection.restore(saved.getString("skySelection"));
            ArrayList<String> history = saved.getStringArrayList("skyParents");
            if (history != null) for (String parent : history) parents.addLast(Selection.restore(parent));
        }
    }

    void save(Bundle state) {
        growth.save(state);
        state.putString("skySelection", selection.encode());
        ArrayList<String> history = new ArrayList<>();
        for (Selection parent : parents) history.add(parent.encode());
        state.putStringArrayList("skyParents", history);
    }

    void show(LinearLayout content) {
        root = content;
        render();
    }

    boolean back() {
        if (growth.back()) return true;
        if (parents.isEmpty()) return false;
        selection = parents.pop();
        render();
        return true;
    }

    private void render() {
        revision++;
        renderedToday = LocalDate.now();
        root.removeAllViews();
        rows.clear();
        if (growth.isOpen()) {
            growth.show(root);
            return;
        }
        activity.row(activity.card(root, MainActivity.SURFACE), null, "星座图鉴",
                "选择一座星座培养", growth::open);
        LinearLayout tabs = new LinearLayout(activity);
        root.addView(tabs);
        Range[] ranges = Range.values();
        String[] labels = {"日", "周", "月"};
        for (int i = 0; i < ranges.length; i++) {
            Range range = ranges[i];
            boolean selected = range == selection.range;
            Button tab = activity.control(labels[i], selected ? MainActivity.PALE_GREEN : MainActivity.SURFACE,
                    MainActivity.GREEN, () -> {
                        if (selection.range == range) return;
                        parents.clear();
                        selection = new Selection(range, selection.date, null);
                        render();
                    });
            tab.setSelected(selected);
            tabs.addView(tab, new LinearLayout.LayoutParams(0, -2, 1));
        }

        LocalDate from = selection.start();
        LocalDate until = selection.end();
        LinearLayout dates = new LinearLayout(activity);
        dates.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(dates);
        Button previous = dateButton(dates, "‹", "上一个" + labels[selection.range.ordinal()], () -> shift(-1));
        TextView periodLabel = activity.text(dates, rangeLabel(from, until), 15, MainActivity.INK, true);
        periodLabel.setGravity(Gravity.CENTER);
        periodLabel.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        Button next = dateButton(dates, "›", "下一个" + labels[selection.range.ordinal()], () -> shift(1));
        previous.setEnabled(from.getYear() > 1900);
        next.setEnabled(!until.isAfter(LocalDate.now()));

        periods = children(from, until);
        sky = new LearningSkyView(activity, index -> open(periods.get(index)));
        root.addView(sky, new LinearLayout.LayoutParams(-1, activity.dp(235)));
        LinearLayout totals = activity.card(root, MainActivity.SURFACE);
        study = activity.text(totals, "正在读取记录…", 22, MainActivity.INK, true);
        breakdown = activity.label(totals, "");
        other = activity.label(totals, "");
        coverage = activity.label(totals, "");
        if (!periods.isEmpty()) {
            LinearLayout datesList = activity.card(root, MainActivity.SURFACE);
            activity.text(datesList, selection.range == Range.MONTH ? "按周查看" : "按日查看",
                    17, MainActivity.INK, true);
            for (Period period : periods) {
                if (period.from.isAfter(LocalDate.now())) {
                    rows.add(activity.label(datesList, shortRange(period.from, period.until) + " · 尚未到达"));
                } else {
                    rows.add(activity.row(datesList, null, shortRange(period.from, period.until), "正在读取…",
                            () -> open(period)));
                }
            }
        }
        load(from, until);
    }

    void refresh() {
        if (root == null || !root.isAttachedToWindow()) return;
        if (growth.isOpen()) {
            growth.refresh();
            return;
        }
        if (!LocalDate.now().equals(renderedToday)) render();
        else if (SystemClock.elapsedRealtime() - lastQuery >= 5000) load(selection.start(), selection.end());
    }

    private void load(LocalDate from, LocalDate until) {
        lastQuery = SystemClock.elapsedRealtime();
        LinearLayout target = root;
        int request = revision;
        tracker.query(from, until, snapshot -> {
            if (request != revision || !target.isAttachedToWindow()) return;
            if (snapshot == null) {
                study.setText("暂时无法读取学习记录");
                return;
            }
            update(snapshot, from, until);
        });
    }

    private void update(Snapshot snapshot, LocalDate from, LocalDate until) {
        Day total = new Day();
        snapshot.days.values().forEach(total::add);
        boolean hasData = !snapshot.days.isEmpty();
        study.setText(!hasData ? emptyLabel(from, until, snapshot.firstDay) : "学习 " + duration(total.study()));
        breakdown.setText(hasData
                ? "手动 " + duration(total.manualStudy) + "  ·  自动 " + duration(total.autoStudy) : "");
        long activityTime = total.study() + total.entertainment;
        String ratio = activityTime == 0 ? "—" : Math.round(100.0 * total.study() / activityTime) + "%";
        other.setText("娱乐 " + (hasData ? duration(total.entertainment) : "—")
                + "  ·  休息 " + (hasData ? duration(total.rest) : "—") + "  ·  学习占比 " + ratio);
        coverage.setText("统计自 " + snapshot.firstDay + " 起。已观测前台 " + duration(total.observed)
                + "，其余时段的自动记录可能不完整。");

        if (selection.range == Range.DAY) {
            sky.showDay(from, total.study());
            return;
        }
        List<LearningSkyView.Group> groups = new ArrayList<>();
        for (int i = 0; i < periods.size(); i++) {
            Period period = periods.get(i);
            long studyMillis = 0;
            boolean recorded = false;
            for (LocalDate day = period.from; day.isBefore(period.until); day = day.plusDays(1)) {
                Day record = snapshot.days.get(day);
                if (record == null) continue;
                recorded = true;
                studyMillis += record.study();
            }
            boolean future = period.from.isAfter(LocalDate.now());
            String detail = recorded ? duration(studyMillis) + " 学习"
                    : emptyLabel(period.from, period.until, snapshot.firstDay);
            if (!future) rows.get(i).setText(detail);
            groups.add(new LearningSkyView.Group(period.from, shortDate(period.from), studyMillis, future));
        }
        sky.showGroups(groups);
    }

    private Button dateButton(LinearLayout parent, String label, String description, Runnable click) {
        Button button = activity.control(label, MainActivity.SURFACE, MainActivity.GREEN, click);
        button.setContentDescription(description);
        parent.addView(button, new LinearLayout.LayoutParams(activity.dp(48), -2));
        return button;
    }

    private void shift(int count) {
        LocalDate from = selection.start();
        LocalDate target;
        switch (selection.range) {
            case MONTH: target = from.plusMonths(count); break;
            case WEEK:
                target = count < 0 ? from.minusDays(1) : selection.end();
                if (selection.month != null && !selection.month.equals(YearMonth.from(target))) {
                    selection = new Selection(Range.WEEK, target, null);
                    render();
                    return;
                }
                break;
            default: target = from.plusDays(count);
        }
        selection = new Selection(selection.range, target, selection.month);
        render();
    }

    private void open(Period period) {
        if (period.from.isAfter(LocalDate.now())) return;
        parents.push(selection);
        selection = selection.range == Range.MONTH
                ? new Selection(Range.WEEK, period.from, YearMonth.from(period.from))
                : new Selection(Range.DAY, period.from, null);
        render();
    }

    private List<Period> children(LocalDate from, LocalDate until) {
        List<Period> children = new ArrayList<>();
        if (selection.range == Range.DAY) return children;
        for (LocalDate day = from; day.isBefore(until);) {
            LocalDate end = selection.range == Range.WEEK ? day.plusDays(1)
                    : day.with(TemporalAdjusters.next(DayOfWeek.MONDAY));
            if (end.isAfter(until)) end = until;
            children.add(new Period(day, end));
            day = end;
        }
        return children;
    }

    private String rangeLabel(LocalDate from, LocalDate until) {
        if (selection.range == Range.MONTH) return from.getYear() + " 年 " + from.getMonthValue() + " 月";
        return from.getYear() + " 年 " + shortRange(from, until);
    }

    private static String shortRange(LocalDate from, LocalDate until) {
        LocalDate last = until.minusDays(1);
        return shortDate(from) + (from.equals(last) ? "" : " – " + shortDate(last));
    }

    private static String shortDate(LocalDate day) { return day.getMonthValue() + "/" + day.getDayOfMonth(); }

    private static String emptyLabel(LocalDate from, LocalDate until, LocalDate first) {
        if (from.isAfter(LocalDate.now())) return "尚未到达";
        if (!until.isAfter(first)) return "早于统计起始日";
        return "无可用记录";
    }

    private static String duration(long millis) {
        if (millis == 0) return "0 分钟";
        long seconds = millis / 1000;
        if (seconds == 0) return "不足 1 秒";
        if (seconds < 60) return seconds + " 秒";
        long minutes = seconds / 60;
        String remaining = String.format(Locale.ROOT, "%d 分 %02d 秒", minutes % 60, seconds % 60);
        return minutes < 60 ? remaining : minutes / 60 + " 小时 " + remaining;
    }

    private static final class Period {
        final LocalDate from, until;

        Period(LocalDate from, LocalDate until) {
            this.from = from;
            this.until = until;
        }
    }

    private static final class Selection {
        final Range range;
        final LocalDate date;
        final YearMonth month;

        Selection(Range range, LocalDate date, YearMonth month) {
            this.range = range;
            this.date = date;
            this.month = month;
        }

        LocalDate start() {
            if (range == Range.MONTH) return date.withDayOfMonth(1);
            if (range == Range.DAY) return date;
            LocalDate monday = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            return month != null && monday.isBefore(month.atDay(1)) ? month.atDay(1) : monday;
        }

        LocalDate end() {
            if (range == Range.MONTH) return start().plusMonths(1);
            if (range == Range.DAY) return date.plusDays(1);
            LocalDate monday = date.with(TemporalAdjusters.next(DayOfWeek.MONDAY));
            LocalDate monthEnd = month == null ? monday : month.plusMonths(1).atDay(1);
            return monday.isAfter(monthEnd) ? monthEnd : monday;
        }

        String encode() { return range.name() + "|" + date + "|" + (month == null ? "" : month); }

        static Selection restore(String value) {
            String[] pieces = value.split("\\|", -1);
            return new Selection(Range.valueOf(pieces[0]), LocalDate.parse(pieces[1]),
                    pieces[2].isEmpty() ? null : YearMonth.parse(pieces[2]));
        }
    }
}
