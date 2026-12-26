package io.github.burimbasic.roadsigns;

import android.content.Context;
import android.graphics.*;
import android.view.View;

final class SignView extends View {
    static final int MIN_SIZE_PX = 36;
    static final int MAX_SIZE_PX = 200;
    static final int DEFAULT_SIZE_PX = 80;

    static int clampSize(int size) {
        return Math.max(MIN_SIZE_PX, Math.min(MAX_SIZE_PX, size));
    }

    static int stripWidth(int size, int count) {
        return size * count + gap(size) * (count - 1);
    }

    private static int gap(int size) {
        return Math.max(4, size / 12);
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Typeface type = Typeface.create("sans-serif-condensed", Typeface.BOLD);
    private final RectF car = new RectF();
    private RoadRules rules = RoadRules.NONE;
    private int size;
    private boolean preview;

    SignView(Context context) { super(context); }

    void showSigns(RoadRules rules, int size, boolean preview) {
        this.rules = rules;
        this.size = size;
        this.preview = preview;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float radius = size / 2f - 1;
        if (radius <= 0) return;
        float center = size / 2f;
        if (rules.speed > 0) {
            ring(canvas, center, radius);
            drawText(canvas, Integer.toString(rules.speed), center, size / 2f,
                    radius * (rules.speed >= 100 ? .83f : 1.04f));
            center += size + gap(size);
        }
        if (rules.noOvertaking) {
            ring(canvas, center, radius);
            drawCar(canvas, center - radius * .29f, radius, 0xffc51a20);
            drawCar(canvas, center + radius * .29f, radius, 0xff161616);
            center += size + gap(size);
        }
        if (rules.weightTenths > 0) {
            ring(canvas, center, radius);
            int whole = rules.weightTenths / 10;
            int decimal = rules.weightTenths % 10;
            String weight = (decimal == 0 ? Integer.toString(whole) : whole + "." + decimal) + " t";
            drawText(canvas, weight, center, size / 2f, radius * (weight.length() > 4 ? .52f : .69f));
        }
        if (preview) {
            paint.setColor(0xfff5dd9f);
            float labelHeight = Math.max(8, size * .15f);
            float labelWidth = labelHeight * 3.1f;
            float mid = getWidth() / 2f;
            canvas.drawRect(mid - labelWidth / 2, size - labelHeight,
                    mid + labelWidth / 2, size, paint);
            drawText(canvas, "TEST", mid, size - labelHeight / 2, labelHeight * .82f);
        }
    }

    private void ring(Canvas canvas, float x, float r) {
        float y = size / 2f;
        paint.setColor(Color.WHITE);
        canvas.drawCircle(x, y, r, paint);
        paint.setColor(0xffc51a20);
        canvas.drawCircle(x, y, r * .96f, paint);
        paint.setColor(Color.WHITE);
        canvas.drawCircle(x, y, r * .76f, paint);
    }

    private void drawText(Canvas canvas, String text, float x, float y, float textSize) {
        paint.setColor(0xff161616);
        paint.setTypeface(type);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(textSize);
        canvas.drawText(text, x, y - (paint.ascent() + paint.descent()) / 2, paint);
    }

    private void drawCar(Canvas canvas, float x, float r, int color) {
        float y = size / 2f;
        paint.setColor(color);
        car.set(x - r * .17f, y - r * .37f, x + r * .17f, y + r * .19f);
        canvas.drawRoundRect(car, r * .09f, r * .09f, paint);
        car.set(x - r * .24f, y - r * .08f, x + r * .24f, y + r * .33f);
        canvas.drawRoundRect(car, r * .06f, r * .06f, paint);
        canvas.drawRect(x - r * .20f, y + r * .24f, x - r * .10f, y + r * .40f, paint);
        canvas.drawRect(x + r * .10f, y + r * .24f, x + r * .20f, y + r * .40f, paint);
        paint.setColor(Color.WHITE);
        canvas.drawRect(x - r * .12f, y - r * .19f, x + r * .12f, y - r * .09f, paint);
    }
}
