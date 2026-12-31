package io.github.burimbasic.roadsigns;

import android.content.Context;
import android.graphics.*;
import android.os.SystemClock;
import android.view.View;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class SignView extends View {
    static final int MIN_SIZE_PX = 36;
    static final int MAX_SIZE_PX = 200;
    static final int DEFAULT_SIZE_PX = 80;

    static int clampSize(int size) {
        return Math.max(MIN_SIZE_PX, Math.min(MAX_SIZE_PX, size));
    }

    static int stripWidth(int size, List<String> signs, boolean showSpeed) {
        int width = showSpeed ? size : 0;
        for (String code : signs) {
            if (width > 0) width += gap(size);
            width += tileWidth(code, size);
        }
        return Math.max(1, width);
    }

    private static int tileWidth(String code, int size) {
        return PointSignDisplay.namedTown(code) ? (size * 3 + 1) / 2 : size;
    }

    static int stripHeight(int size, boolean badgeSpace) {
        return StreetPlaqueLayout.windowHeight(size, badgeSpace ? badgeBand(size) : 0);
    }

    // Window sizing and plaque drawing both run on the overlay's main thread.
    private static final Typeface TYPE = Typeface.create("sans-serif-condensed", Typeface.BOLD);
    private static final Paint MEASURE = new Paint(Paint.ANTI_ALIAS_FLAG);
    static { MEASURE.setTypeface(TYPE); }

    static int plaqueWidth(int size, RoadLabels.Road road) {
        if (road == null) return 0;
        MEASURE.setTextSize(StreetPlaqueLayout.height(size) * .66f);
        return StreetPlaqueLayout.width(size, MEASURE.measureText(road.label()));
    }

    private static int badgeBand(int size) { return Math.max(15, size * 43 / 100); }

    static float slotCenter(int width, int size, int fromRight) {
        return DriveDisplay.slotCenter(width, size, gap(size), fromRight, false);
    }

    private static int gap(int size) {
        return StreetPlaqueLayout.gap(size);
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Typeface type = TYPE;
    private final RectF bounds = new RectF();
    private final Path railway = new Path();
    private final SignArtwork artwork;
    private List<String> signs = Collections.emptyList();
    private List<Slide> tiles = Collections.emptyList();
    private long stripChanged;
    private int retainedWidth;
    private int size;
    private boolean preview;
    private int speed = -1;
    private int warning;
    private boolean badgeSpace;
    private String camera;
    private boolean cameraWanted, toll;
    private boolean fromLeft, showSpeed;
    private StreetPlaqueLayout.Window geometry;
    private float cameraStart;
    private long cameraChanged;
    private static final long CAMERA_SLIDE_MS = 320;
    private float numberY;
    private final BadgePainter badges = new BadgePainter();
    private LiveBadge.Weather weather;
    private LiveBadge.ConnectionIcon connection = LiveBadge.ConnectionIcon.HIDDEN;
    private int traffic, wifiLevel;
    private long warningSince;
    private RoadLabels.Plaque plaque;

    SignView(Context context) {
        super(context);
        artwork = SignArtwork.load(context);
        paint.setFilterBitmap(true);
    }

    boolean showSigns(List<String> signs, int size, boolean preview, boolean showSpeed, int speed,
            int warning, boolean badgeSpace, String camera, boolean toll, LiveBadge.Weather weather,
            LiveBadge.ConnectionIcon connection, int traffic, int wifiLevel, RoadLabels.Plaque plaque,
            StreetPlaqueLayout.Window geometry) {
        this.plaque = plaque;
        this.geometry = geometry;
        boolean rearrange = this.size != size || this.fromLeft != geometry.fromLeft
                || this.showSpeed != showSpeed || !this.signs.equals(signs);
        if (rearrange) updateStrip(signs, size, showSpeed, geometry.fromLeft);
        this.size = size;
        this.preview = preview;
        this.speed = speed;
        this.showSpeed = showSpeed;
        this.badgeSpace = badgeSpace;
        this.fromLeft = geometry.fromLeft;
        this.toll = toll;
        boolean wanted = camera != null;
        if (wanted != cameraWanted) {
            long now = SystemClock.uptimeMillis();
            cameraStart = cameraPosition(now);
            cameraChanged = now;
            cameraWanted = wanted;
        }
        if (wanted) this.camera = camera;
        this.weather = weather;
        this.connection = connection;
        this.traffic = traffic;
        this.wifiLevel = wifiLevel;
        if (warning != this.warning) warningSince = SystemClock.uptimeMillis();
        this.warning = warning;
        invalidate();
        return rearrange;
    }

    boolean hasTiles() {
        return !signs.isEmpty() || (!tiles.isEmpty() && SystemClock.uptimeMillis() - stripChanged < PointSignDisplay.SLIDE_MS);
    }

    int transitionWidth(int proposedSize) {
        int target = stripWidth(proposedSize, signs, showSpeed);
        return proposedSize == size && SystemClock.uptimeMillis() - stripChanged < PointSignDisplay.SLIDE_MS
                ? Math.max(target, retainedWidth) : target;
    }

    private void updateStrip(List<String> target, int newSize, boolean showSpeed, boolean left) {
        long now = SystemClock.uptimeMillis();
        boolean sameSpace = size == newSize && fromLeft == left;
        float phase = sameSpace ? stripPhase(now) : 1;
        retainedWidth = sameSpace ? transitionWidth(newSize) : stripWidth(newSize, target, showSpeed);
        List<Slide> next = new ArrayList<>();
        float edge = showSpeed ? newSize + gap(newSize) : 0;
        float neighbor = showSpeed ? newSize / 2f : 0;
        for (String code : target) {
            float center = edge + tileWidth(code, newSize) / 2f;
            Slide existing = sameSpace ? slideFor(code) : null;
            next.add(new Slide(code, existing == null ? neighbor : existing.position(phase), center,
                    existing == null ? 0 : existing.reveal(phase), 1));
            edge += tileWidth(code, newSize) + gap(newSize);
            neighbor = center;
        }
        if (sameSpace) for (Slide previous : tiles) {
            if (target.contains(previous.code) || previous.reveal(phase) <= 0) continue;
            float anchor = showSpeed ? newSize / 2f : 0;
            float position = previous.position(phase);
            for (Slide remaining : next) {
                if (remaining.to < position && remaining.to > anchor) anchor = remaining.to;
            }
            next.add(new Slide(previous.code, position, anchor, previous.reveal(phase), 0));
        }
        signs = new ArrayList<>(target);
        tiles = next;
        stripChanged = now;
    }

    private Slide slideFor(String code) {
        for (Slide tile : tiles) if (tile.code.equals(code)) return tile;
        return null;
    }

    private float stripPhase(long now) {
        float t = Math.min(1f, (now - stripChanged) / (float) PointSignDisplay.SLIDE_MS);
        return t * t * (3 - 2 * t);
    }

    private float screenX(float fromEdge) { return geometry.signX(fromEdge); }

    private static final class Slide {
        final String code;
        final float from, to, start, end;

        Slide(String code, float from, float to, float start, float end) {
            this.code = code;
            this.from = from;
            this.to = to;
            this.start = start;
            this.end = end;
        }

        float position(float f) { return from + (to - from) * f; }
        float reveal(float f) { return start + (end - start) * f; }
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float radius = size / 2f - 1;
        if (radius <= 0) return;
        int top = badgeSpace ? badgeBand(size) : 0;
        numberY = top + size / 2f;
        long now = SystemClock.uptimeMillis();
        float fraction = stripPhase(now);
        float speedCenter = screenX(size / 2f);
        float nextCenter = (showSpeed ? size + gap(size) : 0) + size / 2f;
        float limitCenter = screenX(nextCenter);
        long half = DriveDisplay.blinkHalfPeriod(warning);
        long phase = half == 0 ? 0 : now - warningSince;
        boolean limitVisible = half == 0 || (phase / half % 2 == 0);
        boolean hasLimit = false;
        List<Slide> drawOrder = new ArrayList<>(tiles);
        Collections.sort(drawOrder, (a, b) -> Float.compare(b.position(fraction), a.position(fraction)));
        boolean crosswalk = false;
        for (Slide tile : drawOrder) {
            if (RoadRules.isCrosswalk(tile.code) && (tile.end > 0 || tile.reveal(fraction) > 0)) crosswalk = true;
        }
        for (Slide tile : drawOrder) {
            boolean limit = tile.code.startsWith("speed=");
            float center = screenX(tile.position(fraction));
            if (limit && tile.end > 0) { limitCenter = center; hasLimit = true; }
            float reveal = tile.reveal(fraction);
            if (tile.code.isEmpty() || reveal <= 0 || limit && !limitVisible
                    || crosswalk && RoadRules.isBump(tile.code)) continue;
            float r = tileWidth(tile.code, size) / 2f - 1;
            int saved = canvas.save();
            canvas.clipRect(center - r * reveal, top, center + r * reveal, top + size);
            drawSign(canvas, tile.code, center, r);
            canvas.restoreToCount(saved);
        }
        if (showSpeed) {
            if (speed < 0) ring(canvas, speedCenter, radius, Color.BLACK);
            else drawNumber(canvas, Integer.toString(speed), speedCenter, radius, Color.BLACK,
                    warning == 2 ? 0xffc51a20 : Color.BLACK);
            if (top > 0) badges.conditions(canvas, speedCenter, size, top, weather, connection, traffic, wifiLevel);
        }
        if (fraction < 1) postInvalidateOnAnimation();
        else for (int i = tiles.size() - 1; i >= 0; i--) {
            if (tiles.get(i).end == 0) tiles.remove(i);
        }
        if (top > 0) {
            boolean cameraVisible = camera != null && (cameraWanted || cameraPosition(now) > 0);
            if (!cameraVisible) camera = null;
            switch (LiveBadge.limitIcon(cameraVisible, toll, hasLimit)) {
                case CAMERA: drawCamera(canvas, limitCenter, top); break;
                case TOLL: badges.toll(canvas, limitCenter, size, top); break;
                default: break;
            }
        }
        if (plaque != null) drawRoadPlaque(canvas, top + size + gap(size));
        if (hasLimit && half != 0) postInvalidateDelayed(half - phase % half);
        if (preview) {
            paint.setColor(0xfff5dd9f);
            float labelHeight = Math.max(8, size * .15f);
            float labelWidth = labelHeight * 3.1f;
            float mid = screenX(geometry.signWidth / 2f);
            canvas.drawRect(mid - labelWidth / 2, top + size - labelHeight,
                    mid + labelWidth / 2, top + size, paint);
            drawText(canvas, "TEST", mid, top + size - labelHeight / 2, labelHeight * .82f);
        }
    }

    private void drawRoadPlaque(Canvas canvas, float top) {
        StreetPlaqueLayout plate = StreetPlaqueLayout.place(size, geometry);
        float height = StreetPlaqueLayout.height(size);
        int border = plaque.road.route() ? Color.WHITE : 0xff24313b;
        int fill = plaque.road.motorway() ? 0xff197044 : plaque.road.route() ? 0xff1a4b83 : Color.WHITE;
        bounds.set(plate.left, top, plate.left + plate.width, top + height);
        paint.setColor(border);
        canvas.drawRoundRect(bounds, 3, 3, paint);
        bounds.inset(1, 1);
        paint.setColor(fill);
        canvas.drawRoundRect(bounds, 2, 2, paint);

        float padding = StreetPlaqueLayout.padding(size);
        float baseline = top + height / 2;
        drawPlaqueText(canvas, plaque.road.label(), plate.streetCenter(), baseline,
                plate.streetWidth - 2 * padding, height, border);
        if (!plaque.number.isEmpty()) {
            float divider = plate.left + plate.streetWidth;
            paint.setColor(border);
            paint.setStrokeWidth(1);
            canvas.drawLine(divider, top + padding, divider, top + height - padding, paint);
            drawPlaqueText(canvas, plaque.number, plate.houseCenter(), baseline,
                    plate.width - plate.streetWidth - padding, height, border);
        }
    }

    private void drawPlaqueText(Canvas canvas, String label, float x, float y, float available,
            float height, int color) {
        if (available < 1) return;
        paint.setColor(color);
        paint.setTypeface(type);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(height * .66f);
        float measured = paint.measureText(label);
        if (measured > available) paint.setTextSize(Math.max(height * .42f, paint.getTextSize() * available / measured));
        if (paint.measureText(label) > available) {
            int length = paint.breakText(label, true, Math.max(0, available - paint.measureText("…")), null);
            label = label.substring(0, length) + "…";
        }
        canvas.drawText(label, x, y - (paint.ascent() + paint.descent()) / 2, paint);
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
        if (RoadRules.UNKNOWN_RAILWAY_CROSSING.equals(sign)) {
            drawRailwayCrossing(canvas, x, y, r);
            return;
        }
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

    private void drawRailwayCrossing(Canvas canvas, float x, float y, float r) {
        railwayTriangle(x, y, r);
        paint.setColor(0xffc51a20);
        canvas.drawPath(railway, paint);
        railwayTriangle(x, y + r * .05f, r * .78f);
        paint.setColor(Color.WHITE);
        canvas.drawPath(railway, paint);

        paint.setColor(0xff202020);
        bounds.set(x - r * .26f, y - r * .22f, x + r * .26f, y + r * .35f);
        canvas.drawRoundRect(bounds, r * .10f, r * .10f, paint);
        paint.setStrokeWidth(r * .06f);
        canvas.drawLine(x - r * .15f, y + r * .33f, x - r * .28f, y + r * .49f, paint);
        canvas.drawLine(x + r * .15f, y + r * .33f, x + r * .28f, y + r * .49f, paint);
        paint.setColor(Color.WHITE);
        canvas.drawRect(x - r * .16f, y - r * .12f, x + r * .16f, y + r * .05f, paint);
        canvas.drawCircle(x - r * .13f, y + r * .22f, r * .045f, paint);
        canvas.drawCircle(x + r * .13f, y + r * .22f, r * .045f, paint);
    }

    private void railwayTriangle(float x, float y, float r) {
        railway.reset();
        railway.moveTo(x, y - r * .90f);
        railway.lineTo(x + r, y + r * .78f);
        railway.lineTo(x - r, y + r * .78f);
        railway.close();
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
