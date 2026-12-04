package cn.local.studyreminder;

import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import cn.local.studyreminder.GrowthRules.Constellation;
import java.util.Locale;

final class GrowthScreen {
    private static final String COLLECTION = "";
    private static final String[] STAGES = {"沉睡", "苏醒", "觉醒", "升华"};
    private static final String[] PORTRAITS = {"sleep", "wake", "awake", "ascend"};
    private static final Constellation[] CONSTELLATIONS = Constellation.values();

    private final MainActivity activity;
    private final StatsTracker tracker;
    private final Runnable render;
    private String route;
    private LinearLayout root;
    private TextView status, phase, duration, goal;
    private final TextView[] summaries = new TextView[CONSTELLATIONS.length];
    private ImageView portrait;
    private ProgressBar bar;
    private Button choose;
    private GrowthStore.Snapshot snapshot;
    private int revision, portraitStage = -1, collectionScroll;
    private long lastQuery;
    private boolean choosing;

    GrowthScreen(MainActivity activity, StatsTracker tracker, Bundle saved, Runnable render) {
        this.activity = activity;
        this.tracker = tracker;
        this.render = render;
        if (saved != null) {
            String page = saved.getString("growthRoute");
            if (COLLECTION.equals(page) || GrowthRules.valid(page)) route = page;
            collectionScroll = saved.getInt("growthScroll");
        }
    }

    void save(Bundle state) {
        state.putString("growthRoute", route);
        state.putInt("growthScroll", collectionScroll);
    }

    boolean isOpen() { return route != null; }

    void open() { go(COLLECTION); }

    private void go(String page) {
        if (COLLECTION.equals(route) && page != null && root.getParent() instanceof ScrollView) {
            collectionScroll = ((ScrollView) root.getParent()).getScrollY();
        }
        int offset = COLLECTION.equals(page) && route != null ? collectionScroll : 0;
        route = page;
        render.run();
        if (root != null && root.getParent() instanceof ScrollView) {
            ScrollView scroll = (ScrollView) root.getParent();
            int requested = revision;
            scroll.post(() -> {
                if (requested == revision && java.util.Objects.equals(page, route)) scroll.scrollTo(0, offset);
            });
        }
    }

    boolean back() {
        if (!isOpen()) return false;
        go(COLLECTION.equals(route) ? null : COLLECTION);
        return true;
    }

    void show(LinearLayout content) {
        root = content;
        revision++;
        if (COLLECTION.equals(route)) {
            addButton(content, "返回学习星空", false, this::back);
            heading(content, "星座图鉴");
            status = activity.label(content, "正在读取培养进度…");
            for (int i = 0; i < CONSTELLATIONS.length; i++) showEntry(content, CONSTELLATIONS[i], i);
        } else {
            showDetails(content, Constellation.find(route));
        }
        if (snapshot != null) update();
        load(null);
    }

    private void showEntry(LinearLayout content, Constellation constellation, int index) {
        LinearLayout card = activity.card(content, MainActivity.SURFACE);
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(activity.dp(78));
        card.addView(row);
        ImageView thumb = new ImageView(activity);
        thumb.setScaleType(ImageView.ScaleType.FIT_CENTER);
        thumb.setPadding(activity.dp(4), activity.dp(4), activity.dp(4), activity.dp(4));
        thumb.setBackground(night());
        thumb.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(thumb, new LinearLayout.LayoutParams(activity.dp(72), activity.dp(72)));
        int requested = revision;
        int edge = activity.dp(72) - thumb.getPaddingLeft() - thumb.getPaddingRight();
        SkyArt.load(activity.getResources(), drawable(constellation, "thumbnail"), edge, edge, image -> {
            if (requested == revision && COLLECTION.equals(route)) thumb.setImageBitmap(image);
        });
        LinearLayout labels = new LinearLayout(activity);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setPadding(activity.dp(14), 0, 0, 0);
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        activity.text(labels, constellation.name, 18, MainActivity.INK, true);
        summaries[index] = activity.label(labels, "正在读取…");
        activity.text(row, "›", 24, MainActivity.GREEN, false)
                .setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.setFocusable(true);
        row.setOnClickListener(view -> go(constellation.id));
    }

    private void showDetails(LinearLayout content, Constellation constellation) {
        addButton(content, "返回星座图鉴", false, this::back);
        heading(content, constellation.name);
        portrait = new ImageView(activity) {
            @Override protected void onDraw(Canvas canvas) {
                if (portraitStage == GrowthRules.SLEEP) {
                    // Reinforce thin source strokes after downscaling to phone sizes.
                    float stroke = getResources().getDisplayMetrics().density * .65f;
                    for (int direction = 0; direction < 4; direction++) {
                        int saved = canvas.save();
                        float shift = direction % 2 == 0 ? stroke : -stroke;
                        canvas.translate(direction < 2 ? shift : 0, direction < 2 ? 0 : shift);
                        super.onDraw(canvas);
                        canvas.restoreToCount(saved);
                    }
                }
                super.onDraw(canvas);
            }
        };
        portraitStage = -1;
        portrait.setBackground(night());
        portrait.setScaleType(ImageView.ScaleType.FIT_CENTER);
        portrait.setPadding(activity.dp(12), activity.dp(12), activity.dp(12), activity.dp(12));
        content.addView(portrait, new LinearLayout.LayoutParams(-1, activity.dp(220)));
        portrait.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (view == portrait && portraitStage >= 0
                    && (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop)) {
                loadPortrait(constellation);
            }
        });

        LinearLayout progress = activity.card(content, MainActivity.SURFACE);
        phase = activity.text(progress, "正在读取培养进度…", 21, MainActivity.INK, true);
        duration = activity.label(progress, "");
        bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setProgressTintList(ColorStateList.valueOf(MainActivity.GREEN));
        bar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        progress.addView(bar, new LinearLayout.LayoutParams(-1, activity.dp(18)));
        goal = activity.label(progress, "");
        choose = addButton(progress, "开始培养", true, () -> choose(constellation));
        choose.setEnabled(false);
        activity.label(content, "累计 1 小时苏醒、5 小时觉醒、15 小时升华。");
    }

    void refresh() {
        if (root != null && root.isAttachedToWindow() && !choosing
                && SystemClock.elapsedRealtime() - lastQuery >= 5000) load(null);
    }

    private void load(String selected) {
        lastQuery = SystemClock.elapsedRealtime();
        int requested = revision;
        LinearLayout target = root;
        java.util.function.Consumer<GrowthStore.Snapshot> callback = result -> {
            if (selected != null) choosing = false;
            if (result != null) snapshot = result;
            if (requested != revision || !isOpen() || !target.isAttachedToWindow()) return;
            if (result != null) {
                update();
            } else {
                setText(COLLECTION.equals(route) ? status : phase, "暂时无法读取培养进度");
                if (!COLLECTION.equals(route)) choose.setEnabled(snapshot != null);
            }
        };
        if (selected == null) tracker.queryGrowth(callback);
        else tracker.selectConstellation(selected, callback);
    }

    private void update() {
        if (COLLECTION.equals(route)) {
            Constellation active = Constellation.find(snapshot.active);
            setText(status, active == null
                    ? "选择第一座星座，已有学习时长会一次性计入它。"
                    : "正在培养 " + active.name + "。新学习记录结算后更新进度。");
            for (int i = 0; i < CONSTELLATIONS.length; i++) {
                Constellation constellation = CONSTELLATIONS[i];
                GrowthStore.Progress entry = snapshot.progress(constellation.id);
                String selected = constellation == active ? "  ·  正在培养" : "";
                setText(summaries[i], STAGES[entry.stage] + "  ·  " + format(entry.millis) + selected);
            }
            return;
        }
        Constellation art = Constellation.find(route);
        GrowthStore.Progress entry = snapshot.progress(art.id);
        boolean active = art.id.equals(snapshot.active);
        boolean ascended = entry.stage == GrowthRules.ASCEND;
        setPortrait(art, entry.stage);
        setText(phase, STAGES[entry.stage] + (active ? "  ·  正在培养" : ""));
        setText(duration, "已累计 " + format(entry.millis));
        long next = GrowthRules.threshold(ascended ? GrowthRules.ASCEND : entry.stage + 1);
        bar.setProgress(ascended ? 1000 : (int) Math.max(0, Math.min(1000, entry.millis * 1000.0 / next)));
        setText(goal, ascended ? "升华已收录至图鉴" : "再学习 " + format(next - entry.millis)
                + "即可" + STAGES[entry.stage + 1]);
        setText(choose, active ? (ascended ? "选择下一座" : "正在培养")
                : snapshot.active == null ? "开始培养" : "切换到" + art.name);
        choose.setEnabled(!choosing && (!active || ascended));
    }

    private void choose(Constellation art) {
        if (snapshot == null || choosing) return;
        if (art.id.equals(snapshot.active)) {
            open();
            return;
        }
        String description = snapshot.active == null
                ? "已有学习时长会一次性计入" + art.name + "。"
                : "从现在开始，新的学习时长将计入" + art.name + "，原星座保留已累计的进度。";
        new AlertDialog.Builder(activity).setTitle("培养" + art.name + "？")
                .setMessage(description).setNegativeButton("取消", null)
                .setPositiveButton("确认培养", (dialog, which) -> {
                    choosing = true;
                    choose.setEnabled(false);
                    load(art.id);
                }).show();
    }

    private void setPortrait(Constellation art, int stage) {
        if (stage == portraitStage) return;
        portraitStage = stage;
        portrait.setImageDrawable(null);
        portrait.setContentDescription(art.name + " · " + STAGES[stage]);
        if (stage == GrowthRules.SLEEP) {
            ColorMatrix matrix = new ColorMatrix();
            matrix.setScale(1.35f, 1.35f, 1.35f, 2.4f);
            portrait.setColorFilter(new ColorMatrixColorFilter(matrix));
        } else {
            portrait.clearColorFilter();
        }
        loadPortrait(art);
    }

    private void loadPortrait(Constellation constellation) {
        ImageView target = portrait;
        int stage = portraitStage;
        int width = target.getWidth() - target.getPaddingLeft() - target.getPaddingRight();
        int height = target.getHeight() - target.getPaddingTop() - target.getPaddingBottom();
        SkyArt.load(activity.getResources(), drawable(constellation, PORTRAITS[stage]), width, height, image -> {
            if (target == portrait && stage == portraitStage && constellation.id.equals(route)) {
                target.setImageBitmap(image);
            }
        });
    }

    private int drawable(Constellation constellation, String suffix) {
        return activity.getResources().getIdentifier("sky_" + constellation.id + "_" + suffix,
                "drawable", activity.getPackageName());
    }

    private void heading(LinearLayout content, String title) {
        TextView heading = activity.text(content, title, 22, MainActivity.INK, true);
        heading.setPadding(0, activity.dp(12), 0, activity.dp(6));
        if (android.os.Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
    }

    private Button addButton(LinearLayout content, String text, boolean primary, Runnable click) {
        Button button = activity.control(text, primary ? MainActivity.GREEN : MainActivity.PALE_GREEN,
                primary ? MainActivity.SURFACE : MainActivity.GREEN, click);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = activity.dp(7);
        content.addView(button, params);
        return button;
    }

    private GradientDrawable night() {
        GradientDrawable sky = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xff0b1420, 0xff163539});
        sky.setCornerRadius(activity.dp(18));
        return sky;
    }

    private static void setText(TextView view, String text) {
        if (!android.text.TextUtils.equals(view.getText(), text)) view.setText(text);
    }

    private static String format(long millis) {
        long seconds = Math.max(0, millis) / 1000;
        if (millis > 0 && seconds == 0) return "不足 1 秒";
        if (seconds < 60) return seconds + " 秒";
        long minutes = seconds / 60;
        return (minutes >= 60 ? minutes / 60 + " 小时 " : "")
                + String.format(Locale.ROOT, "%d 分 %02d 秒", minutes % 60, seconds % 60);
    }

}
