package cn.local.studyreminder;

import android.os.Bundle;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import cn.local.studyreminder.StatsTracker.Day;
import cn.local.studyreminder.StatsTracker.History;
import cn.local.studyreminder.StatsTracker.HistoryYear;
import cn.local.studyreminder.StatsTracker.Snapshot;

final class SkyScreen {
    private enum Range { DAY, WEEK, MONTH, YEAR, HISTORY }

    private final MainActivity activity;
    private final StatsTracker tracker;
    private final GrowthScreen growth;
    private final AppUsageScreen appUsage;
    private final ArrayDeque<Selection> parents = new ArrayDeque<>();
    private Selection selection = new Selection(Range.YEAR, LocalDate.now(), null);
    private LinearLayout root;
    private LearningSkyView sky;
    private AnnualGalaxyView galaxy;
    private LinearLayout annualEmpty;
    private TextView annualEmptyMessage;
    private TextView study, breakdown, other, coverage;
    private DayActivityView dayActivity;
    private int activityLimit;
    private TextView historyDays, historyStatus;
    private LinearLayout historyYears;
    private final Map<Integer, TextView> historyRows = new LinkedHashMap<>();
    private List<Period> periods;
    private final List<TextView> rows = new ArrayList<>();
    private long lastQuery;
    private int revision;
    private LocalDate renderedToday;

    SkyScreen(MainActivity activity, Bundle saved) {
        this.activity = activity;
        tracker = StatsTracker.get(activity);
        growth = new GrowthScreen(activity, tracker, saved, this::render);
        appUsage = new AppUsageScreen(activity, tracker, saved, () -> {
            render();
            scrollToTop();
        });
        if (saved != null && saved.containsKey("skySelection")) {
            selection = Selection.restore(saved.getString("skySelection"));
            ArrayList<String> history = saved.getStringArrayList("skyParents");
            if (history != null) for (String parent : history) parents.addLast(Selection.restore(parent));
        }
    }

    void save(Bundle state) {
        growth.save(state);
        appUsage.save(state);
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
        if (appUsage.back()) return true;
        if (parents.isEmpty()) return false;
        selection = parents.pop();
        render();
        scrollToTop();
        return true;
    }

    private void render() {
        revision++;
        renderedToday = LocalDate.now();
        root.removeAllViews();
        rows.clear();
        historyRows.clear();
        if (growth.isOpen()) {
            growth.show(root);
            return;
        }
        if (appUsage.isOpen()) {
            appUsage.show(root, selection.start(), selection.end(), renderedToday);
            return;
        }
        if (selection.range == Range.HISTORY) {
            renderHistory();
            return;
        }
        if (selection.range == Range.YEAR && parents.isEmpty()) {
            LinearLayout entries = new LinearLayout(activity);
            root.addView(entries);
            entries.addView(activity.control("星座图鉴", MainActivity.SURFACE, MainActivity.GREEN, growth::open),
                    new LinearLayout.LayoutParams(0, -2, 1));
            LinearLayout.LayoutParams historyEntry = new LinearLayout.LayoutParams(0, -2, 1);
            historyEntry.setMarginStart(activity.dp(8));
            entries.addView(activity.control("累计学习", MainActivity.SURFACE, MainActivity.GREEN,
                    () -> drillDown(new Selection(Range.HISTORY, selection.date, null))), historyEntry);
        } else {
            activity.row(activity.card(root, MainActivity.SURFACE), null, "星座图鉴",
                    "选择一座星座培养", growth::open);
        }
        LinearLayout tabs = new LinearLayout(activity);
        root.addView(tabs);
        Range[] ranges = {Range.DAY, Range.WEEK, Range.MONTH, Range.YEAR};
        String[] labels = {"日", "周", "月", "年"};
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
        next.setEnabled(!until.isAfter(renderedToday));

        periods = children(from, until);
        sky = null;
        galaxy = null;
        annualEmpty = null;
        annualEmptyMessage = null;
        dayActivity = null;
        if (selection.range == Range.YEAR) {
            galaxy = new AnnualGalaxyView(activity, index -> open(periods.get(index)));
            root.addView(galaxy, new LinearLayout.LayoutParams(-1, activity.dp(350)));
        } else {
            sky = new LearningSkyView(activity, index -> open(periods.get(index)));
            root.addView(sky, new LinearLayout.LayoutParams(-1, activity.dp(235)));
        }
        LinearLayout totals = activity.card(root, MainActivity.SURFACE);
        study = activity.text(totals, "正在读取记录…", 22, MainActivity.INK, true);
        breakdown = activity.label(totals, "");
        other = activity.label(totals, "");
        coverage = activity.label(totals, "");
        if (selection.range == Range.DAY || selection.range == Range.WEEK) {
            root.addView(activity.control("App 使用统计", MainActivity.SURFACE, MainActivity.GREEN, appUsage::open));
        }
        if (selection.range == Range.DAY) {
            activityLimit = DayActivityView.PAGE_SIZE;
            dayActivity = new DayActivityView(activity, root, () -> {
                activityLimit += DayActivityView.PAGE_SIZE;
                load(from, until);
            });
        }
        if (selection.range == Range.YEAR) addAnnualEmpty();
        if (!periods.isEmpty()) {
            LinearLayout datesList = activity.card(root, MainActivity.SURFACE);
            String heading = selection.range == Range.YEAR ? "按月查看"
                    : selection.range == Range.MONTH ? "按周查看" : "按日查看";
            activity.text(datesList, heading, 17, MainActivity.INK, true);
            for (Period period : periods) {
                String title = selection.range == Range.YEAR ? period.from.getMonthValue() + " 月"
                        : shortRange(period.from, period.until);
                if (period.from.isAfter(renderedToday)) {
                    rows.add(activity.label(datesList, title + " · 尚未到达"));
                } else {
                    rows.add(activity.row(datesList, null, title, "正在读取…", () -> open(period)));
                }
            }
        }
        load(from, until);
    }

    private void renderHistory() {
        root.addView(activity.control("返回星空", MainActivity.SURFACE, MainActivity.GREEN, () -> back()));
        LinearLayout totals = activity.card(root, MainActivity.SURFACE);
        study = activity.text(totals, "正在读取记录…", 22, MainActivity.INK, true);
        historyDays = activity.label(totals, "");
        historyStatus = activity.label(totals, "");
        historyStatus.setVisibility(View.GONE);

        LinearLayout years = activity.card(root, MainActivity.SURFACE);
        activity.text(years, "历年学习", 17, MainActivity.INK, true);
        historyYears = new LinearLayout(activity);
        historyYears.setOrientation(LinearLayout.VERTICAL);
        years.addView(historyYears);
        loadHistory();
    }

    private void loadHistory() {
        lastQuery = SystemClock.elapsedRealtime();
        LinearLayout target = root;
        int request = revision;
        tracker.queryHistory(renderedToday, history -> {
            if (request != revision || !target.isAttachedToWindow()) return;
            if (history == null) {
                historyStatus.setText("暂时无法读取学习记录");
                historyStatus.setVisibility(View.VISIBLE);
                return;
            }
            updateHistory(history);
        });
    }

    private void updateHistory(History history) {
        study.setText("累计学习 " + exactDuration(history.studyMillis));
        historyDays.setText("学习 " + history.learningDays + " 天");
        historyStatus.setText("暂无统计记录");
        historyStatus.setVisibility(history.years.isEmpty() ? View.VISIBLE : View.GONE);

        int current = renderedToday.getYear();
        Map<Integer, String> details = new LinkedHashMap<>();
        details.put(current, "无记录");
        for (HistoryYear year : history.years) {
            details.put(year.year, "学习 " + exactDuration(year.studyMillis) + "  ·  " + year.learningDays + " 天");
        }
        if (!historyRows.keySet().equals(details.keySet())) {
            historyYears.removeAllViews();
            historyRows.clear();
            for (int year : details.keySet()) {
                historyRows.put(year, activity.row(historyYears, null, year + " 年", "",
                        () -> drillDown(new Selection(Range.YEAR, LocalDate.of(year, 1, 1), null))));
            }
        }
        details.forEach((year, detail) -> historyRows.get(year).setText(detail));
    }

    private void addAnnualEmpty() {
        annualEmpty = activity.card(root, MainActivity.SURFACE);
        annualEmpty.setOrientation(LinearLayout.HORIZONTAL);
        annualEmpty.setGravity(Gravity.CENTER_VERTICAL);
        annualEmpty.setVisibility(View.GONE);
        ImageView telescope = new ImageView(activity);
        telescope.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int width = activity.dp(56);
        int height = activity.dp(72);
        LinearLayout.LayoutParams icon = new LinearLayout.LayoutParams(width, height);
        icon.setMarginEnd(activity.dp(12));
        annualEmpty.addView(telescope, icon);
        annualEmptyMessage = activity.label(annualEmpty, "");
        annualEmptyMessage.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        int request = revision;
        SkyArt.load(activity.getResources(), R.drawable.sky_year_telescope, width, height, bitmap -> {
            if (revision == request) telescope.setImageBitmap(bitmap);
        });
    }

    void refresh() {
        if (root == null || !root.isAttachedToWindow()) return;
        if (growth.isOpen()) {
            growth.refresh();
            return;
        }
        if (!LocalDate.now().equals(renderedToday)) render();
        else if (appUsage.isOpen()) appUsage.refresh();
        else if (SystemClock.elapsedRealtime() - lastQuery >= 5000) {
            if (selection.range == Range.HISTORY) loadHistory();
            else load(selection.start(), selection.end());
        }
    }

    private void load(LocalDate from, LocalDate until) {
        lastQuery = SystemClock.elapsedRealtime();
        LinearLayout target = root;
        int request = revision;
        LocalDate tomorrow = renderedToday.plusDays(1);
        LocalDate readUntil = until.isAfter(tomorrow) ? tomorrow : until;
        DayActivityView timeline = dayActivity;
        int limit = activityLimit;
        Consumer<Snapshot> callback = snapshot -> {
            if (request != revision || !target.isAttachedToWindow() || limit != activityLimit) return;
            if (snapshot == null) {
                study.setText("暂时无法读取学习记录");
                if (timeline != null) timeline.loadFailed();
                return;
            }
            update(snapshot, from, until);
        };
        if (timeline == null) tracker.query(from, readUntil, callback);
        else tracker.queryDay(from, readUntil, limit, callback);
    }

    private void update(Snapshot snapshot, LocalDate from, LocalDate until) {
        Day total = new Day();
        snapshot.days.values().forEach(total::add);
        AnnualStudy year = selection.range == Range.YEAR
                ? AnnualStudy.from(from.getYear(), renderedToday, snapshot.days, Day::study) : null;
        boolean hasData = !snapshot.days.isEmpty();
        study.setText(year != null ? "全年学习 " + exactDuration(year.studyMillis)
                : !hasData ? emptyLabel(from, until, snapshot.firstDay)
                        : "学习 " + (selection.range == Range.MONTH ? exactDuration(total.study()) : duration(total.study())));
        breakdown.setText(hasData
                ? "手动 " + duration(total.manualStudy) + "  ·  自动 " + duration(total.autoStudy) : "");
        long activityTime = total.study() + total.entertainment;
        String ratio = activityTime == 0 ? "—" : Math.round(100.0 * total.study() / activityTime) + "%";
        other.setText("娱乐 " + (hasData ? duration(total.entertainment) : "—")
                + "  ·  休息 " + (hasData ? duration(total.rest) : "—") + "  ·  学习占比 " + ratio);
        coverage.setText("统计自 " + snapshot.firstDay + " 起。已观测前台 " + duration(total.observed)
                + "，其余时段的自动记录可能不完整。");

        if (year != null) {
            galaxy.show(year);
            annualEmpty.setVisibility(year.studyMillis == 0 ? View.VISIBLE : View.GONE);
            annualEmptyMessage.setText(year.hasRecords ? "这一年暂无学习时长" : "这一年暂无统计记录");
            for (int i = 0; i < periods.size(); i++) {
                AnnualStudy.Month month = year.month(i);
                switch (month.status) {
                    case STUDIED:
                    case ZERO: rows.get(i).setText("学习 " + exactDuration(month.studyMillis)); break;
                    case MISSING: rows.get(i).setText("无记录"); break;
                    case FUTURE: break;
                }
            }
            return;
        }

        if (selection.range == Range.DAY) {
            sky.showDay(from, total.study());
            dayActivity.show(from, snapshot.activity, total);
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
            case YEAR: target = from.plusYears(count); break;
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
        switch (selection.range) {
            case YEAR: drillDown(new Selection(Range.MONTH, period.from, null)); break;
            case MONTH: drillDown(new Selection(Range.WEEK, period.from, YearMonth.from(period.from))); break;
            default: drillDown(new Selection(Range.DAY, period.from, null));
        }
    }

    private void drillDown(Selection child) {
        parents.push(selection);
        selection = child;
        render();
        scrollToTop();
    }

    private void scrollToTop() {
        if (root.getParent() instanceof ScrollView) ((ScrollView) root.getParent()).scrollTo(0, 0);
    }

    private List<Period> children(LocalDate from, LocalDate until) {
        List<Period> children = new ArrayList<>();
        if (selection.range == Range.DAY) return children;
        for (LocalDate day = from; day.isBefore(until);) {
            LocalDate end = selection.range == Range.YEAR ? day.plusMonths(1)
                    : selection.range == Range.WEEK ? day.plusDays(1)
                    : day.with(TemporalAdjusters.next(DayOfWeek.MONDAY));
            if (end.isAfter(until)) end = until;
            children.add(new Period(day, end));
            day = end;
        }
        return children;
    }

    private String rangeLabel(LocalDate from, LocalDate until) {
        if (selection.range == Range.YEAR) return from.getYear() + " 年";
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

    static String duration(long millis) {
        return duration(millis, false);
    }

    private static String exactDuration(long millis) {
        return duration(millis, true);
    }

    private static String duration(long millis, boolean exact) {
        if (millis == 0) return "0 分钟";
        long seconds = millis / 1000;
        long remainder = millis % 1000;
        if (seconds == 0 && !exact) return "不足 1 秒";
        String fraction = exact && remainder != 0 ? String.format(Locale.ROOT, ".%03d", remainder) : "";
        if (seconds < 60) return seconds + fraction + " 秒";
        long minutes = seconds / 60;
        String remaining = String.format(Locale.ROOT, "%d 分 %02d%s 秒", minutes % 60, seconds % 60, fraction);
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
            if (range == Range.YEAR) return date.withDayOfYear(1);
            if (range == Range.MONTH) return date.withDayOfMonth(1);
            if (range == Range.DAY) return date;
            LocalDate monday = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            return month != null && monday.isBefore(month.atDay(1)) ? month.atDay(1) : monday;
        }

        LocalDate end() {
            if (range == Range.YEAR) return start().plusYears(1);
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
