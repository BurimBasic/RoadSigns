package io.github.burimbasic.roadsigns;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;

/** Draws an indicator in the exact horizontal footprint of its sign. */
final class BadgePainter {
    private static final int BACKGROUND = 0xff102530;
    private static final int ICON = 0xffe6f4ff;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bounds = new RectF();
    private final Path path = new Path();

    BadgePainter() {
        paint.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
    }

    void camera(Canvas canvas, float center, int size, int band, String label) {
        float height = band * .85f, icon = height * .60f, gap = height * .12f, pad = height * .14f;
        float font = height * .53f;
        paint.setTextSize(font);
        float textWidth = paint.measureText(label);
        float width = 2 * pad + icon + gap + textWidth;
        int saved = begin(canvas, center, size, height, width);
        float x = pad, y = (height - icon) / 2;
        paint.setColor(Color.WHITE);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(icon * .10f);
        path.reset();
        path.moveTo(x, y + icon * .20f);
        path.lineTo(x + icon * .25f, y + icon * .20f);
        path.lineTo(x + icon * .38f, y);
        path.lineTo(x + icon * .66f, y);
        path.lineTo(x + icon * .80f, y + icon * .20f);
        path.lineTo(x + icon, y + icon * .20f);
        path.lineTo(x + icon, y + icon * .80f);
        path.lineTo(x, y + icon * .80f);
        path.close();
        canvas.drawPath(path, paint);
        canvas.drawCircle(x + icon * .51f, y + icon * .48f, icon * .16f, paint);
        paint.setStyle(Paint.Style.FILL);
        text(canvas, label, pad + icon + gap + textWidth / 2, height / 2, font, Color.WHITE);
        canvas.restoreToCount(saved);
    }

    void toll(Canvas canvas, float center, int size, int band) {
        float height = band * .85f, width = height * 2.15f;
        int saved = begin(canvas, center, size, height, width);
        paint.setColor(Color.WHITE);
        paint.setStrokeWidth(height * .07f);
        paint.setStyle(Paint.Style.STROKE);
        float road = height * .63f;
        canvas.drawLine(road - height * .31f, height * .76f, road - height * .15f, height * .24f, paint);
        canvas.drawLine(road + height * .31f, height * .76f, road + height * .15f, height * .24f, paint);
        for (int i = 0; i < 3; i++) {
            float y = height * (.27f + .19f * i);
            canvas.drawLine(road, y, road, y + height * .07f, paint);
        }
        // Draw the ruble as paths so KitKat's font does not need the glyph.
        float x = height * 1.36f, y = height * .25f, base = height * .77f;
        path.reset();
        path.moveTo(x, base);
        path.lineTo(x, y);
        path.lineTo(x + height * .21f, y);
        path.cubicTo(x + height * .41f, y, x + height * .41f, y + height * .25f,
                x + height * .21f, y + height * .25f);
        path.lineTo(x - height * .07f, y + height * .25f);
        path.moveTo(x - height * .07f, y + height * .39f);
        path.lineTo(x + height * .23f, y + height * .39f);
        canvas.drawPath(path, paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.restoreToCount(saved);
    }

    void conditions(Canvas canvas, float center, int size, int band, LiveBadge.Weather weather,
            LiveBadge.ConnectionIcon connection, int level, int wifiLevel) {
        if (connection == LiveBadge.ConnectionIcon.HIDDEN) return;
        float height = band * .85f, pad = height * .13f, gap = height * .10f;
        float icon = height * .59f, font = height * .51f, light = height * .62f;
        paint.setTextSize(font);
        float degrees = weather == null ? 0 : paint.measureText(weather.degrees);
        float width = 2 * pad + light + (weather == null ? 0 : icon + 2 * gap + degrees);
        int saved = begin(canvas, center, size, height, width);
        float x = pad;
        if (weather != null) {
            weatherIcon(canvas, weather.icon, x + icon / 2, height / 2, icon / 2);
            text(canvas, weather.degrees, x + icon + gap + degrees / 2, height / 2, font, Color.WHITE);
            x += icon + 2 * gap + degrees;
        }
        if (connection == LiveBadge.ConnectionIcon.TRAFFIC) {
            trafficLight(canvas, x + light / 2, height / 2, height, light, level);
        } else {
            wifi(canvas, x + light / 2, height / 2, light, wifiLevel);
        }
        canvas.restoreToCount(saved);
    }

    private int begin(Canvas canvas, float center, int size, float height, float width) {
        int saved = canvas.save();
        float scale = LiveBadge.fit(size, width);
        float half = (size - 2f) / 2;
        canvas.clipRect(center - half, 0, center + half, height);
        canvas.translate(center - width * scale / 2, (height - height * scale) / 2);
        canvas.scale(scale, scale);
        box(canvas, 0, 0, width, height, height * .20f, BACKGROUND);
        return saved;
    }

    private void trafficLight(Canvas canvas, float x, float y, float height, float width, int level) {
        float half = width / 2;
        box(canvas, x - half, y - height * .45f, x + half, y + height * .45f, width * .23f, 0xff141a1e);
        paint.setColor(0xff65727c);
        canvas.drawCircle(x, y - height * .32f, height * .05f, paint);
        canvas.drawCircle(x, y + height * .32f, height * .05f, paint);
        paint.setColor(LiveBadge.congestionColor(level));
        canvas.drawCircle(x, y, width * .45f, paint);
        text(canvas, Integer.toString(level), x, y, width * (level == 10 ? .58f : .68f), 0xff151515);
    }

    private void wifi(Canvas canvas, float x, float y, float width, int level) {
        float origin = y + width * .37f;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(width * .095f);
        for (int ring = 1; ring <= 3; ring++) {
            float radius = width * (.16f + .18f * ring);
            bounds.set(x - radius, origin - radius, x + radius, origin + radius);
            paint.setColor(ring <= level ? ICON : 0xff687781);
            canvas.drawArc(bounds, 226, 88, false, paint);
        }
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(level > 0 ? ICON : 0xff687781);
        canvas.drawCircle(x, origin, width * .08f, paint);
        if (level == LiveBadge.WIFI_DISCONNECTED) {
            float half = width * .44f;
            paint.setStrokeWidth(width * .19f);
            paint.setColor(BACKGROUND);
            canvas.drawLine(x - half, y - half, x + half, y + half, paint);
            paint.setStrokeWidth(width * .08f);
            paint.setColor(ICON);
            canvas.drawLine(x - half, y - half, x + half, y + half, paint);
        }
    }

    private void weatherIcon(Canvas canvas, LiveBadge.Icon icon, float x, float y, float r) {
        paint.setColor(ICON);
        paint.setStrokeWidth(r * .17f);
        if (icon == LiveBadge.Icon.SNOW) {
            for (int i = 0; i < 3; i++) {
                double angle = Math.PI * i / 3;
                float dx = (float) Math.cos(angle) * r, dy = (float) Math.sin(angle) * r;
                canvas.drawLine(x - dx, y - dy, x + dx, y + dy, paint);
            }
        } else if (icon == LiveBadge.Icon.SUN) {
            canvas.drawCircle(x, y, r * .42f, paint);
            for (int i = 0; i < 8; i++) {
                double angle = Math.PI * i / 4;
                float dx = (float) Math.cos(angle) * r, dy = (float) Math.sin(angle) * r;
                canvas.drawLine(x + dx * .65f, y + dy * .65f, x + dx, y + dy, paint);
            }
        } else if (icon == LiveBadge.Icon.MOON) {
            canvas.drawCircle(x, y, r * .78f, paint);
            paint.setColor(BACKGROUND);
            canvas.drawCircle(x + r * .37f, y - r * .32f, r * .70f, paint);
        } else if (icon == LiveBadge.Icon.FOG) {
            for (int i = -1; i <= 1; i++) canvas.drawLine(x - r * .82f, y + i * r * .44f, x + r * .82f, y + i * r * .44f, paint);
        } else {
            canvas.drawCircle(x - r * .49f, y, r * .43f, paint);
            canvas.drawCircle(x, y - r * .27f, r * .55f, paint);
            canvas.drawCircle(x + r * .48f, y, r * .44f, paint);
            canvas.drawRect(x - r * .50f, y, x + r * .50f, y + r * .43f, paint);
            if (icon == LiveBadge.Icon.RAIN) {
                for (int i = -1; i <= 1; i++) canvas.drawLine(x + i * r * .43f, y + r * .59f,
                        x + i * r * .43f - r * .15f, y + r * .93f, paint);
            } else if (icon == LiveBadge.Icon.STORM) {
                paint.setColor(LiveBadge.YELLOW);
                canvas.drawLine(x + r * .21f, y + r * .42f, x - r * .21f, y + r * .72f, paint);
                canvas.drawLine(x - r * .21f, y + r * .72f, x + r * .18f, y + r * .72f, paint);
                canvas.drawLine(x + r * .18f, y + r * .72f, x - r * .13f, y + r, paint);
            }
        }
    }

    private void box(Canvas canvas, float l, float t, float r, float b, float corner, int color) {
        paint.setColor(color);
        bounds.set(l, t, r, b);
        canvas.drawRoundRect(bounds, corner, corner, paint);
    }

    private void text(Canvas canvas, String label, float x, float y, float size, int color) {
        paint.setColor(color);
        paint.setTextSize(size);
        canvas.drawText(label, x, y - (paint.ascent() + paint.descent()) / 2, paint);
    }
}
