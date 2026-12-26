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
    private final RectF bounds = new RectF();
    private final SignArtwork artwork;
    private java.util.List<String> signs = java.util.Collections.emptyList();
    private int size;
    private boolean preview;

    SignView(Context context) {
        super(context);
        artwork = SignArtwork.load(context);
        paint.setFilterBitmap(true);
    }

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
        String legend = SignArtwork.numericLegend(sign);
        String template = SignArtwork.template(sign);
        if (!template.isEmpty()) {
            drawArtwork(canvas, template, x, r);
            drawVariableLegend(canvas, template, legend, x, y, r);
            return;
        }
        if (legend != null) {
            ring(canvas, x, r);
            paint.setTypeface(type);
            paint.setTextSize(r);
            float measured = paint.measureText(legend);
            drawText(canvas, legend, x, y, measured > r * 1.36f ? r * r * 1.36f / measured : r);
            return;
        }
        drawArtwork(canvas, SignArtwork.code(sign), x, r);
    }

    private void drawArtwork(Canvas canvas, String id, float x, float r) {
        float y = size / 2f;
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

}
