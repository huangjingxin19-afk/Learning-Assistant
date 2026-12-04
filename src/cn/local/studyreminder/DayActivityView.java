package cn.local.studyreminder;

import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

final class DayActivityView {
    static final int PAGE_SIZE = 24;
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss", java.util.Locale.ROOT);
    private static final String[] LABELS = {"手动学习", "自动学习", "休息", "娱乐"};
    private static final int[] COLORS = {0xff225b49, 0xff355982, 0xff685485, 0xff865126};

    private final MainActivity activity;
    private final TextView status;
    private final LinearLayout list;
    private final Button more;
    private final List<TextView[]> rows = new ArrayList<>();

    DayActivityView(MainActivity activity, LinearLayout parent, Runnable loadMore) {
        this.activity = activity;
        LinearLayout card = activity.card(parent, MainActivity.SURFACE);
        activity.text(card, "活动时间轴", 17, MainActivity.INK, true);
        status = activity.label(card, "正在读取活动明细…");
        list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        card.addView(list);
        more = activity.control("加载更多", MainActivity.PALE_GREEN, MainActivity.GREEN, loadMore);
        more.setVisibility(View.GONE);
        card.addView(more, new LinearLayout.LayoutParams(-1, -2));
    }

    void show(LocalDate day, ActivityHistory.Page page, StatsTracker.Day total) {
        long summary = total.study() + total.rest + total.entertainment;
        if (page.entries.isEmpty()) {
            setText(status, summary > 0 ? "这一天只有统计汇总" : "暂无活动明细");
            status.setVisibility(View.VISIBLE);
        } else if (page.detailed != summary) {
            setText(status, "部分时长只有统计汇总");
            status.setVisibility(View.VISIBLE);
        } else {
            status.setVisibility(View.GONE);
        }
        for (int i = 0; i < page.entries.size(); i++) {
            ActivityHistory.Entry entry = page.entries.get(i);
            TextView[] row = i < rows.size() ? rows.get(i) : addRow();
            int kind = entry.kind - 1;
            setText(row[0], entry.source == null ? LABELS[kind] : LABELS[kind] + "  ·  " + activity.appName(entry.source));
            row[0].setTextColor(COLORS[kind]);
            ZoneId zone = ZoneId.of(entry.zone);
            ZonedDateTime start = Instant.ofEpochMilli(entry.wall).atZone(zone);
            ZonedDateTime end = Instant.ofEpochMilli(entry.wall + entry.duration).atZone(zone);
            String until = end.toLocalDate().equals(day) ? clock(end) : "24:00";
            setText(row[1], clock(start) + " – " + until + "  ·  " + SkyScreen.duration(entry.duration));
        }
        while (rows.size() > page.entries.size()) {
            int last = rows.size() - 1;
            rows.remove(last);
            list.removeViewAt(last);
        }
        more.setVisibility(page.more ? View.VISIBLE : View.GONE);
    }

    void loadFailed() {
        setText(status, "暂时无法读取活动明细");
        status.setVisibility(View.VISIBLE);
    }

    private TextView[] addRow() {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, activity.dp(10), 0, activity.dp(6));
        list.addView(row);
        TextView[] labels = {activity.text(row, "", 15, MainActivity.INK, true), activity.label(row, "")};
        rows.add(labels);
        return labels;
    }

    private static String clock(ZonedDateTime time) {
        boolean repeated = time.getZone().getRules().getValidOffsets(time.toLocalDateTime()).size() > 1;
        return CLOCK.format(time) + (repeated ? " " + time.getOffset().getId() : "");
    }

    private static void setText(TextView view, String text) {
        if (!android.text.TextUtils.equals(view.getText(), text)) view.setText(text);
    }
}
