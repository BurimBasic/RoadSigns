package io.github.burimbasic.roadsigns;

import android.content.Context;
import android.graphics.*;
import android.os.SystemClock;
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

    static int stripHeight(int size, boolean badgeSpace) {
        return size + (badgeSpace ? badgeBand(size) : 0);
    }

    private static int badgeBand(int size) { return Math.max(15, size * 43 / 100); }

    static float slotCenter(int width, int size, int fromRight) {
        return DriveDisplay.slotCenter(width, size, gap(size), fromRight, false);
    }

    private static int gap(int size) {
        return Math.max(4, size / 12);
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Typeface type = Typeface.create("sans-serif-condensed", Typeface.BOLD);
    private final RectF bounds = new RectF();
    private final SignArtwork artwork;
    private java.util.List<String> signs = java.util.Collections.emptyList();
    private int size;
    private boolean preview;
    private int speed = -1;
    private int warning;
    private boolean badgeSpace;
    private String camera;
    private boolean cameraWanted;
    private boolean fromLeft;
    private float cameraStart;
    private long cameraChanged;
    private static final long CAMERA_SLIDE_MS = 320;
    private float numberY;
    private final BadgePainter badges = new BadgePainter();
    private LiveBadge.Weather weather;
    private int traffic;
    private long warningSince;

    SignView(Context context) {
        super(context);
        artwork = SignArtwork.load(context);
        paint.setFilterBitmap(true);
    }

    void showSigns(java.util.List<String> signs, int size, boolean preview, int speed, int warning, boolean badgeSpace, String camera,
            LiveBadge.Weather weather, int traffic, boolean fromLeft) {
        this.signs = signs;
        this.size = size;
        this.preview = preview;
        this.speed = speed;
        this.badgeSpace = badgeSpace;
        this.fromLeft = fromLeft;
        boolean wanted = camera != null;
        if (wanted != cameraWanted) {
            long now = SystemClock.uptimeMillis();
            cameraStart = cameraPosition(now);
            cameraChanged = now;
            cameraWanted = wanted;
        }
        if (wanted) this.camera = camera;
        this.weather = weather;
        this.traffic = traffic;
        if (warning != this.warning) warningSince = SystemClock.uptimeMillis();
        this.warning = warning;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float radius = size / 2f - 1;
        if (radius <= 0) return;
        int top = badgeSpace ? badgeBand(size) : 0;
        numberY = top + size / 2f;
        int slot = 0;
        if (speed >= 0) {
            float center = DriveDisplay.slotCenter(getWidth(), size, gap(size), slot++, fromLeft);
            drawNumber(canvas, Integer.toString(speed), center, radius, Color.BLACK,
                    warning == 2 ? 0xffc51a20 : Color.BLACK);
            if (top > 0) badges.conditions(canvas, center, size, top, weather, traffic);
        }
        float limitCenter = DriveDisplay.slotCenter(getWidth(), size, gap(size), slot, fromLeft);
        long half = DriveDisplay.blinkHalfPeriod(warning);
        long phase = half == 0 ? 0 : SystemClock.uptimeMillis() - warningSince;
        boolean limitVisible = half == 0 || (phase / half % 2 == 0);
        boolean blinkingSign = false;
        for (String sign : signs) {
            float center = DriveDisplay.slotCenter(getWidth(), size, gap(size), slot++, fromLeft);
            boolean limit = sign.startsWith("speed=");
            if (!sign.isEmpty() && (!limit || limitVisible)) drawSign(canvas, sign, center, radius);
            blinkingSign |= limit;
        }
        if (camera != null && top > 0) drawCamera(canvas, limitCenter, top);
        if (blinkingSign && half != 0) postInvalidateDelayed(half - phase % half);
        if (preview) {
            paint.setColor(0xfff5dd9f);
            float labelHeight = Math.max(8, size * .15f);
            float labelWidth = labelHeight * 3.1f;
            float mid = getWidth() / 2f;
            canvas.drawRect(mid - labelWidth / 2, top + size - labelHeight,
                    mid + labelWidth / 2, top + size, paint);
            drawText(canvas, "TEST", mid, top + size - labelHeight / 2, labelHeight * .82f);
        }
    }

    private float cameraPosition(long now) {
        float elapsed = Math.min(1f, (now - cameraChanged) / (float) CAMERA_SLIDE_MS);
        float eased = elapsed * elapsed * (3 - 2 * elapsed);
        return cameraStart + ((cameraWanted ? 1f : 0f) - cameraStart) * eased;
    }

    private void drawCamera(Canvas canvas, float center, int top) {
        long now = SystemClock.uptimeMillis();
        float position = cameraPosition(now);
        int saved = canvas.save();
        canvas.clipRect(center - size / 2f, 0, center + size / 2f, top);
        canvas.translate(0, (1 - position) * top);
        badges.camera(canvas, center, size, top, camera);
        canvas.restoreToCount(saved);
        if (now - cameraChanged < CAMERA_SLIDE_MS) postInvalidateOnAnimation();
        else if (!cameraWanted) camera = null;
    }

    private void drawSign(Canvas canvas, String sign, float x, float r) {
        float y = numberY;
        if (RoadRules.PAID_PARKING.equals(sign)) {
            numberY = y - r * .24f;
            drawArtwork(canvas, "6.4", x, r * .70f);
            numberY = y + r * .69f;
            drawArtwork(canvas, "8.8", x, r * .65f);
            numberY = y;
            return;
        }
        if (sign.startsWith("city_begin:") || sign.startsWith("city_end:")) {
            drawCity(canvas, sign, x, y, r);
            return;
        }
        String legend = SignArtwork.numericLegend(sign);
        String template = SignArtwork.template(sign);
        if (!template.isEmpty()) {
            drawArtwork(canvas, template, x, r);
            drawVariableLegend(canvas, template, legend, x, y, r);
            return;
        }
        if (legend != null) {
            drawNumber(canvas, legend, x, r, 0xffc51a20, 0xff161616);
            return;
        }
        drawArtwork(canvas, SignArtwork.code(sign), x, r);
    }

    private void drawCity(Canvas canvas, String sign, float x, float y, float r) {
        String name = sign.substring(sign.indexOf(':') + 1).replace('_', ' ').toUpperCase(java.util.Locale.ROOT);
        paint.setColor(Color.BLACK);
        canvas.drawRect(x - r, y - .35f * r, x + r, y + .35f * r, paint);
        paint.setColor(Color.WHITE);
        canvas.drawRect(x - .95f * r, y - .30f * r, x + .95f * r, y + .30f * r, paint);
        paint.setTypeface(type);
        paint.setTextSize(.45f * r);
        float width = paint.measureText(name);
        drawText(canvas, name, x, y, width > 1.8f * r ? .81f * r * r / width : .45f * r, Color.BLACK);
        if (sign.startsWith("city_end:")) {
            paint.setColor(0xffc51a20);
            paint.setStrokeWidth(.12f * r);
            canvas.drawLine(x - .9f * r, y + .29f * r, x + .9f * r, y - .29f * r, paint);
        }
    }

    private void drawArtwork(Canvas canvas, String id, float x, float r) {
        float y = numberY;
        Bitmap bitmap = artwork.bitmap(id);
        if (bitmap == null) return;
        float scale = 2 * r / Math.max(bitmap.getWidth(), bitmap.getHeight());
        float halfWidth = bitmap.getWidth() * scale / 2;
        float halfHeight = bitmap.getHeight() * scale / 2;
        bounds.set(x - halfWidth, y - halfHeight, x + halfWidth, y + halfHeight);
        canvas.drawBitmap(bitmap, null, bounds, paint);
    }

    private void drawVariableLegend(Canvas canvas, String id, String value, float x, float y, float r) {
        switch (id) {
            case "4.6":
            case "4.7":
            case "6.2":
                Bitmap badge = artwork.bitmap(id);
                if (badge == null) break;
                paint.setColor(badge.getPixel(badge.getWidth() / 2, badge.getHeight() / 6));
                canvas.drawRect(x - .53f * r, y - .48f * r, x + .53f * r, y + .48f * r, paint);
                drawText(canvas, value, x, y, value.length() > 2 ? .54f * r : .88f * r, Color.WHITE);
                if (id.equals("4.7")) {
                    paint.setColor(0xffcd2026);
                    paint.setStrokeWidth(.12f * r);
                    canvas.drawLine(x - .66f * r, y + .66f * r, x + .66f * r, y - .66f * r, paint);
                }
                break;
            case "3.12":
                coverLegend(canvas, x, y, r, .50f, -.66f, -.06f);
                drawText(canvas, value + " т", x, y - .35f * r, .53f * r);
                break;
            case "3.13":
                coverLegend(canvas, x, y, r, .60f, -.55f, .52f);
                drawText(canvas, value, x, y - .18f * r, .69f * r);
                drawText(canvas, "м", x, y + .34f * r, .42f * r);
                break;
            case "3.14":
                coverLegend(canvas, x, y, r, .53f, -.44f, .61f);
                drawText(canvas, value, x, y - .12f * r, .65f * r);
                drawText(canvas, "м", x, y + .43f * r, .42f * r);
                break;
            case "3.15":
                coverLegend(canvas, x, y, r, .31f, .11f, .75f);
                drawText(canvas, value, x, y + .32f * r, .37f * r);
                drawText(canvas, "м", x, y + .60f * r, .29f * r);
                break;
            case "3.16":
                coverLegend(canvas, x, y, r, .49f, -.66f, -.20f);
                drawText(canvas, value + " м", x, y - .42f * r, .43f * r);
                break;
            default:
                break;
        }
    }

    private void coverLegend(Canvas canvas, float x, float y, float r, float halfWidth, float top, float bottom) {
        Path interior = new Path();
        interior.addCircle(x, y, .79f * r, Path.Direction.CW);
        int saved = canvas.save();
        canvas.clipPath(interior);
        paint.setColor(Color.WHITE);
        canvas.drawRect(x - halfWidth * r, y + top * r, x + halfWidth * r, y + bottom * r, paint);
        canvas.restoreToCount(saved);
    }

    private void drawNumber(Canvas canvas, String legend, float x, float r, int ringColor, int digitsColor) {
        ring(canvas, x, r, ringColor);
        paint.setTypeface(type);
        paint.setTextSize(r);
        float measured = paint.measureText(legend);
        drawText(canvas, legend, x, numberY, measured > r * 1.36f ? r * r * 1.36f / measured : r, digitsColor);
    }

    private void ring(Canvas canvas, float x, float r, int ringColor) {
        float y = numberY;
        paint.setColor(Color.WHITE);
        canvas.drawCircle(x, y, r, paint);
        paint.setColor(ringColor);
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

}
