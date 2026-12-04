package cn.local.studyreminder;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.function.IntConsumer;

final class LearningSkyView extends View {
    private static final int GOLD = 0xfff1ce8a;
    private static final int WHITE = 0xffe9f1f5;
    private static final int CAPTION = 0xffbdd3d7;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bounds = new RectF();
    private final IntConsumer select;
    private final float density;
    private final float captionSize;
    private final float[] background = new float[150];
    private Shader skyColor, haze;
    private List<Group> groups = Collections.emptyList();
    private LocalDate date;
    private long studyMillis;
    private int pressed = -1;

    LearningSkyView(Context context, IntConsumer select) {
        super(context);
        this.select = select;
        density = getResources().getDisplayMetrics().density;
        captionSize = Math.min(17 * density, 12 * getResources().getDisplayMetrics().scaledDensity);
        Random random = new Random(812);
        for (int i = 0; i < background.length; i++) background[i] = random.nextFloat();
        setContentDescription("学习星空");
    }

    void showDay(LocalDate date, long studyMillis) {
        this.date = date;
        this.studyMillis = studyMillis;
        setClickable(false);
        String description = StatsTimeline.fullStars(studyMillis) + " 颗完整星点"
                + (StatsTimeline.partialStar(studyMillis) > 0 ? "，另有一颗部分星点" : "");
        setContentDescription("学习星图，" + description);
        invalidate();
    }

    void showGroups(List<Group> groups) {
        this.groups = groups;
        date = null;
        setClickable(true);
        setContentDescription("学习时长星图。可使用下方日期列表查看详细记录。");
        invalidate();
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        bounds.set(0, 0, width, height);
        if (width == 0 || height == 0) return;
        skyColor = new LinearGradient(0, 0, width, height, 0xff0b1420, 0xff0e2929, Shader.TileMode.CLAMP);
        haze = new RadialGradient(width * .72f, height * .42f, width * .82f,
                new int[]{0x663e6a8c, 0x002e5e56}, null, Shader.TileMode.CLAMP);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        paint.setAlpha(255);
        paint.setShader(skyColor);
        canvas.drawRoundRect(bounds, 20 * density, 20 * density, paint);
        paint.setShader(haze);
        canvas.drawRoundRect(bounds, 20 * density, 20 * density, paint);
        paint.setShader(null);
        for (int i = 0; i < background.length; i += 3) {
            paint.setColor(WHITE);
            paint.setAlpha(22 + Math.round(47 * background[i + 2]));
            canvas.drawCircle(getWidth() * (.05f + .90f * background[i]),
                    getHeight() * (.06f + .83f * background[i + 1]),
                    density * (.45f + .65f * background[i + 2]), paint);
        }
        if (date != null) drawDay(canvas);
        else for (int i = 0; i < groups.size(); i++) drawGroup(canvas, i);
    }

    private void drawDay(Canvas canvas) {
        int full = (int) Math.min(60, StatsTimeline.fullStars(studyMillis));
        float partial = StatsTimeline.partialStar(studyMillis);
        float cx = getWidth() / 2f;
        float cy = getHeight() * .46f;
        if (studyMillis == 0) {
            caption(canvas, "还没有学习星点", cx, cy, WHITE);
        } else {
            double offset = ((date.toEpochDay() * 2654435761L) & 0xffff) / 65536.0 * Math.PI * 2;
            for (int i = 0; i < full + (partial > 0 ? 1 : 0); i++) {
                double angle = offset + i * 2.399963;
                float radius = (float) Math.sqrt(i) / 7.8f;
                float x = cx + (float) Math.cos(angle) * radius * getWidth() * .41f;
                float y = cy + (float) Math.sin(angle) * radius * getHeight() * .39f;
                drawStar(canvas, x, y, density * (i < 12 ? 5 : 3.3f), i < full ? 1 : partial);
            }
        }
        caption(canvas, "每 30 分钟学习时间点亮一颗整星", cx, getHeight() - 13 * density, CAPTION);
    }

    private void drawGroup(Canvas canvas, int index) {
        Group group = groups.get(index);
        float cellWidth = getWidth() / (float) columns();
        float cellHeight = getHeight() / (float) rows();
        float x = (index % columns() + .5f) * cellWidth;
        float y = (index / columns() + .44f) * cellHeight;
        float radius = Math.min(cellWidth, cellHeight) * .34f;
        paint.setColor(0xff203d45);
        canvas.drawCircle(x, y, radius, paint);
        if (group.studyMillis > 0) {
            float learned = group.studyMillis / (float) StatsTimeline.STAR_UNIT_MS;
            int dots = 1 + Math.min(10, (int) Math.sqrt(learned));
            double offset = (group.date.toEpochDay() & 31) * .2;
            for (int i = 0; i < dots; i++) {
                double angle = offset + i * 2.399963;
                float distance = (float) Math.sqrt(i / 11.0) * radius * .8f;
                float size = i == 0 ? Math.min(9 * density, (3 + (float) Math.sqrt(learned)) * density)
                        : 2 * density;
                drawStar(canvas, x + (float) Math.cos(angle) * distance,
                        y + (float) Math.sin(angle) * distance, size, 1);
            }
        }
        caption(canvas, group.label, x, y + radius + captionSize + 2 * density,
                group.future ? 0xff839799 : WHITE);
    }

    private void caption(Canvas canvas, String caption, float x, float baseline, int color) {
        paint.setColor(color);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(captionSize);
        canvas.drawText(caption, x, baseline, paint);
    }

    private void drawStar(Canvas canvas, float x, float y, float size, float fill) {
        paint.setColor(GOLD);
        paint.setAlpha(32);
        canvas.drawCircle(x, y, size * 1.75f, paint);
        paint.setAlpha(85);
        canvas.drawCircle(x, y, size, paint);
        float core = size * .65f;
        int solid = canvas.save();
        canvas.clipRect(x - core, y - core, x - core + 2 * core * fill, y + core);
        paint.setColor(GOLD);
        canvas.drawCircle(x, y, core, paint);
        paint.setColor(WHITE);
        canvas.drawCircle(x, y, size * .25f, paint);
        canvas.restoreToCount(solid);
    }

    private int columns() { return groups.size() <= 6 ? 3 : 4; }
    private int rows() { return (groups.size() + columns() - 1) / columns(); }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (groups.isEmpty()) return super.onTouchEvent(event);
        int column = (int) (event.getX() * columns() / getWidth());
        int row = (int) (event.getY() * rows() / getHeight());
        int index = row * columns() + column;
        if (event.getX() < 0 || event.getX() >= getWidth() || event.getY() < 0 || event.getY() >= getHeight()
                || index >= groups.size() || groups.get(index).future) index = -1;
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            pressed = index;
            return index >= 0;
        }
        if (event.getActionMasked() == MotionEvent.ACTION_UP) {
            if (index >= 0 && index == pressed) performClick();
            pressed = -1;
        }
        if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) pressed = -1;
        return true;
    }

    @Override public boolean performClick() {
        super.performClick();
        if (pressed < 0 || pressed >= groups.size()) return false;
        select.accept(pressed);
        return true;
    }

    static final class Group {
        final LocalDate date;
        final String label;
        final long studyMillis;
        final boolean future;

        Group(LocalDate date, String label, long studyMillis, boolean future) {
            this.date = date;
            this.label = label;
            this.studyMillis = studyMillis;
            this.future = future;
        }
    }
}
