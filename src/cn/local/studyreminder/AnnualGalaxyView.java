package cn.local.studyreminder;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import java.util.function.IntConsumer;

final class AnnualGalaxyView extends View {
    // January starts near the core. The remaining months follow a fixed spiral outwards.
    private static final float[] X = {.49f, .69f, .78f, .65f, .42f, .22f, .16f, .24f, .44f, .67f, .86f, .83f};
    private static final float[] Y = {.43f, .39f, .54f, .68f, .70f, .59f, .41f, .25f, .15f, .14f, .25f, .80f};
    private static final String[] LABELS = {"1月", "2月", "3月", "4月", "5月", "6月",
            "7月", "8月", "9月", "10月", "11月", "12月"};
    private final IntConsumer openMonth;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Path clip = new Path();
    private final RectF area = new RectF(), destination = new RectF();
    private final RadialGradient glow = new RadialGradient(0, 0, 1,
            new int[]{0xffa9e6ff, 0x005dbaba}, null, Shader.TileMode.CLAMP);
    private final float density, labelSize;
    private final int touchSlop;
    private AnnualStudy year;
    private Bitmap background, region;
    private long strongest;
    private int revision, pressed = -1;
    private float downX, downY;

    AnnualGalaxyView(Context context, IntConsumer openMonth) {
        super(context);
        this.openMonth = openMonth;
        density = getResources().getDisplayMetrics().density;
        labelSize = Math.min(16 * density, 12 * getResources().getDisplayMetrics().scaledDensity);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        setContentDescription("年度银河。可使用下方月份列表查看各月的学习时长。");
    }

    void show(AnnualStudy study) {
        year = study;
        strongest = 0;
        for (int i = 0; i < LABELS.length; i++) strongest = Math.max(strongest, year.month(i).studyMillis);
        invalidate();
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        area.set(0, 0, width, height);
        clip.reset();
        clip.addRoundRect(area, 20 * density, 20 * density, Path.Direction.CW);
        loadArt(width, height);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (getWidth() > 0 && background == null) loadArt(getWidth(), getHeight());
    }

    @Override protected void onDetachedFromWindow() {
        revision++;
        pressed = -1;
        background = region = null;
        super.onDetachedFromWindow();
    }

    private void loadArt(int width, int height) {
        if (width <= 0 || height <= 0) return;
        int request = ++revision;
        AnnualGalaxyArt.load(getResources(), R.drawable.sky_year_background, width, height, image -> {
            if (request != revision || !isAttachedToWindow()) return;
            background = image;
            invalidate();
        });
        int regionSize = Math.round(56 * density);
        AnnualGalaxyArt.load(getResources(), R.drawable.sky_year_region, regionSize, regionSize, image -> {
            if (request != revision || !isAttachedToWindow()) return;
            region = image;
            invalidate();
        });
    }

    @Override protected void onDraw(Canvas canvas) {
        int frame = canvas.save();
        canvas.clipPath(clip);
        canvas.drawColor(0xff0b1420);
        if (background != null) {
            float scale = Math.max(area.width() / background.getWidth(), area.height() / background.getHeight());
            float width = background.getWidth() * scale, height = background.getHeight() * scale;
            destination.set(area.centerX() - width / 2, area.centerY() - height / 2,
                    area.centerX() + width / 2, area.centerY() + height / 2);
            paint.setAlpha(255);
            canvas.drawBitmap(background, null, destination, paint);
            canvas.drawColor(0x58071321);
        }
        if (year != null) for (int i = 0; i < LABELS.length; i++) drawMonth(canvas, i);
        canvas.restoreToCount(frame);
    }

    private void drawMonth(Canvas canvas, int index) {
        AnnualStudy.Month month = year.month(index);
        float x = area.width() * X[index], y = area.height() * Y[index];
        if (month.status == AnnualStudy.Status.STUDIED) {
            float strength = (float) Math.sqrt(month.studyMillis / (double) strongest);
            drawRegion(canvas, x, y, strength);
        } else {
            paint.setColor(month.status == AnnualStudy.Status.FUTURE ? 0xff7b8d9c : 0xffb6ccd5);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(density);
            canvas.drawCircle(x, y, 5 * density, paint);
            paint.setStyle(Paint.Style.FILL);
        }
        float labelY = y + 15 * density;
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(labelSize);
        float half = paint.measureText(LABELS[index]) / 2 + 6 * density;
        paint.setColor(0xea091725);
        destination.set(x - half, labelY - labelSize / 2 - 2 * density,
                x + half, labelY + labelSize / 2 + 2 * density);
        canvas.drawRoundRect(destination, 7 * density, 7 * density, paint);
        paint.setColor(month.status == AnnualStudy.Status.FUTURE ? 0xffa4b4c0 : 0xfff0f6fa);
        canvas.drawText(LABELS[index], x, labelY - (paint.ascent() + paint.descent()) / 2, paint);
    }

    private void drawRegion(Canvas canvas, float x, float y, float strength) {
        float radius = (12 + 14 * strength) * density;
        int state = canvas.save();
        canvas.translate(x, y);
        canvas.scale(radius, radius);
        paint.setShader(glow);
        paint.setAlpha(Math.round(115 + 125 * strength));
        canvas.drawCircle(0, 0, 1, paint);
        paint.setShader(null);
        canvas.restoreToCount(state);
        if (region != null) {
            destination.set(x - radius, y - radius, x + radius, y + radius);
            paint.setAlpha(Math.round(130 + 125 * strength));
            canvas.drawBitmap(region, null, destination, paint);
        }
        paint.setColor(0xffe9faff);
        canvas.drawCircle(x, y, 2 * density, paint);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getX();
                downY = event.getY();
                pressed = hitMonth(downX, downY);
                return pressed >= 0;
            case MotionEvent.ACTION_MOVE:
                if (Math.hypot(event.getX() - downX, event.getY() - downY) > touchSlop) pressed = -1;
                return true;
            case MotionEvent.ACTION_UP:
                if (pressed >= 0 && hitMonth(event.getX(), event.getY()) == pressed) performClick();
                pressed = -1;
                return true;
            case MotionEvent.ACTION_CANCEL:
                pressed = -1;
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    @Override public boolean performClick() {
        super.performClick();
        if (pressed < 0) return false;
        openMonth.accept(pressed);
        return true;
    }

    private int hitMonth(float x, float y) {
        if (year == null) return -1;
        int closest = -1;
        double distance = 25 * density;
        for (int i = 0; i < LABELS.length; i++) {
            double next = Math.hypot(x - area.width() * X[i], y - area.height() * Y[i]);
            if (next >= distance) continue;
            closest = i;
            distance = next;
        }
        return closest < 0 || year.month(closest).status == AnnualStudy.Status.FUTURE ? -1 : closest;
    }
}
