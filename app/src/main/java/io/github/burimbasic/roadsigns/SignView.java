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
    private java.util.List<String> signs = java.util.Collections.emptyList();
    private int size;
    private boolean preview;

    SignView(Context context) { super(context); }

    void showSigns(java.util.List<String> signs, int size, boolean preview) {
        this.signs = signs;
        this.size = size;
        this.preview = preview;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float radius = size / 2f - 1;
        if (radius <= 0) return;
        float center = size / 2f;
        for (String sign : signs) {
            drawSign(canvas, sign, center, radius);
            center += size + gap(size);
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

    private void drawSign(Canvas canvas, String sign, float x, float r) {
        float y = size / 2f;
        if (sign.startsWith("speed=")) {
            String speed = sign.substring(6);
            ring(canvas, x, r);
            drawText(canvas, speed, x, y, r * (speed.length() >= 3 ? .83f : 1.04f));
        } else if (sign.equals("overtaking=") || sign.equals("RU:3.20")) {
            ring(canvas, x, r);
            drawCar(canvas, x - r * .29f, r, 0xffc51a20);
            drawCar(canvas, x + r * .29f, r, 0xff161616);
        } else if (sign.startsWith("weight=")) {
            int tenths = Integer.parseInt(sign.substring(7));
            String weight = (tenths % 10 == 0 ? Integer.toString(tenths / 10) : tenths / 10 + "." + tenths % 10) + " t";
            ring(canvas, x, r);
            drawText(canvas, weight, x, y, r * (weight.length() > 4 ? .52f : .69f));
        } else if (RoadRules.isStop(sign)) {
            polygon(canvas, x, y, r, 8, Math.PI / 8, Color.WHITE);
            polygon(canvas, x, y, r * .91f, 8, Math.PI / 8, 0xffc51a20);
            drawText(canvas, "STOP", x, y, r * .64f, Color.WHITE);
        } else if (RoadRules.isYield(sign)) {
            polygon(canvas, x, y - r * .16f, r, 3, Math.PI / 2, 0xffc51a20);
            polygon(canvas, x, y - r * .16f, r * .68f, 3, Math.PI / 2, Color.WHITE);
        } else {
            // Use an explicit map label for codes without a verified pictogram.
            paint.setColor(0xff263c49);
            car.set(x - r, y - r * .64f, x + r, y + r * .64f);
            canvas.drawRoundRect(car, r * .16f, r * .16f, paint);
            drawText(canvas, "MAP SIGN", x, y - r * .25f, r * .30f, Color.WHITE);
            String label = sign.replace('_', ' ');
            paint.setTypeface(type);
            paint.setTextSize(r * .51f);
            int length = paint.breakText(label, true, r * 1.78f, null);
            if (length < label.length()) {
                int second = paint.breakText(label.substring(length), true, r * 1.78f, null);
                drawText(canvas, label.substring(0, length), x, y + r * .17f, r * .51f, Color.WHITE);
                drawText(canvas, label.substring(length, length + second), x, y + r * .47f, r * .41f, Color.WHITE);
            } else {
                drawText(canvas, label, x, y + r * .26f, r * .51f, Color.WHITE);
            }
        }
    }

    private void polygon(Canvas canvas, float x, float y, float radius, int sides, double start, int color) {
        Path path = new Path();
        for (int i = 0; i < sides; i++) {
            double angle = start + i * 2 * Math.PI / sides;
            float px = x + radius * (float) Math.cos(angle);
            float py = y + radius * (float) Math.sin(angle);
            if (i == 0) path.moveTo(px, py);
            else path.lineTo(px, py);
        }
        path.close();
        paint.setColor(color);
        canvas.drawPath(path, paint);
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
        drawText(canvas, text, x, y, textSize, 0xff161616);
    }

    private void drawText(Canvas canvas, String text, float x, float y, float textSize, int color) {
        paint.setColor(color);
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
