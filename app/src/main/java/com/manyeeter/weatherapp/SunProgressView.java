package com.manyeeter.weatherapp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;

/** Semicircular 24-hour arch that imitates the sun's path across the sky. */
public class SunProgressView extends View {
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dayPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint markerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint endPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arcRect = new RectF();
    private final float density;

    private float riseFrac = 0.25f, setFrac = 0.75f, nowFrac = 0f;
    private String riseLabel = "", setLabel = "";

    public SunProgressView(Context context) {
        this(context, null);
    }

    public SunProgressView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        float scaled = getResources().getDisplayMetrics().scaledDensity;

        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeWidth(5f * density);
        trackPaint.setStrokeCap(Paint.Cap.ROUND);

        dayPaint.setStyle(Paint.Style.STROKE);
        dayPaint.setStrokeWidth(5f * density);
        dayPaint.setStrokeCap(Paint.Cap.ROUND);

        markerPaint.setStyle(Paint.Style.FILL);
        ringPaint.setStyle(Paint.Style.FILL);
        dotPaint.setStyle(Paint.Style.FILL);

        textPaint.setStyle(Paint.Style.FILL);
        textPaint.setTextSize(11f * scaled);
        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
        textPaint.setTextAlign(Paint.Align.CENTER);

        endPaint.setStyle(Paint.Style.FILL);
        endPaint.setTextSize(9.5f * scaled);
        endPaint.setTextAlign(Paint.Align.CENTER);
    }

    /**
     * Fractions are 0..1 of the full 24-hour day. Sunrise and sunset fractions mark
     * the daylight arc; nowFraction places the sun dot. Times are drawn on the arch.
     */
    public void setSunPath(float riseFraction, float setFraction, float nowFraction,
                           String sunriseLabel, String sunsetLabel,
                           int accent, int track, int ring,
                           int labelColor, int endLabelColor) {
        riseFrac = clamp01(riseFraction);
        setFrac = clamp01(setFraction);
        nowFrac = clamp01(nowFraction);
        riseLabel = sunriseLabel != null ? sunriseLabel : "";
        setLabel = sunsetLabel != null ? sunsetLabel : "";
        dayPaint.setColor(accent);
        markerPaint.setColor(accent);
        trackPaint.setColor(track);
        ringPaint.setColor(ring);
        dotPaint.setColor(accent);
        textPaint.setColor(labelColor);
        endPaint.setColor(endLabelColor);
        invalidate();
    }

    private static float clamp01(float v) {
        return Math.max(0f, Math.min(1f, v));
    }

    private static float[] pointOnArc(float frac, float cx, float cy, float r) {
        double ang = Math.toRadians(180.0 + frac * 180.0);
        return new float[]{
                (float) (cx + r * Math.cos(ang)),
                (float) (cy + r * Math.sin(ang))
        };
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        float sidePad = 16f * density;
        float topPad = 28f * density;
        float bottomPad = 18f * density;
        float availW = w - sidePad * 2f;
        float availH = h - topPad - bottomPad;
        float r = Math.min(availW / 2f, availH);
        if (r <= 6f * density) return;
        float cx = w / 2f;
        float cy = topPad + r;
        arcRect.set(cx - r, cy - r, cx + r, cy + r);

        // Full 24-hour rail (left = 00:00, top = 12:00, right = 24:00).
        canvas.drawArc(arcRect, 180f, 180f, false, trackPaint);

        // Daylight arc between sunrise and sunset.
        float daySweep = (setFrac - riseFrac) * 180f;
        if (daySweep > 0f) {
            canvas.drawArc(arcRect, 180f + riseFrac * 180f, daySweep, false, dayPaint);
        }

        // Day bounds under the horizon ends.
        float endY = h - 3f * density;
        endPaint.setTextSize(9.5f * getResources().getDisplayMetrics().scaledDensity);
        canvas.drawText("00:00", cx - r, endY, endPaint);
        canvas.drawText("24:00", cx + r, endY, endPaint);

        // Sunrise and sunset markers with their times on the arch.
        drawMarker(canvas, riseFrac, riseLabel, cx, cy, r, w, h);
        drawMarker(canvas, setFrac, setLabel, cx, cy, r, w, h);

        // Sun dot at the current time of day.
        float[] now = pointOnArc(nowFrac, cx, cy, r);
        canvas.drawCircle(now[0], now[1], 6.5f * density, ringPaint);
        canvas.drawCircle(now[0], now[1], 4f * density, dotPaint);
    }

    private void drawMarker(Canvas canvas, float frac, String label,
                            float cx, float cy, float r, float w, float h) {
        float[] p = pointOnArc(frac, cx, cy, r);
        canvas.drawCircle(p[0], p[1], 3.2f * density, markerPaint);
        if (label.isEmpty()) return;

        double ang = Math.toRadians(180.0 + frac * 180.0);
        float off = 14f * density;
        float tx = p[0] + (float) (Math.cos(ang) * off);
        float ty = p[1] + (float) (Math.sin(ang) * off);

        float half = textPaint.measureText(label) / 2f + 2f * density;
        tx = Math.max(half, Math.min(w - half, tx));
        float baseY = ty - (textPaint.ascent() + textPaint.descent()) / 2f;
        float minY = -textPaint.ascent() + 2f * density;
        float maxY = h - endPaint.getTextSize() - 8f * density - textPaint.descent();
        baseY = Math.max(minY, Math.min(maxY, baseY));
        canvas.drawText(label, tx, baseY, textPaint);
    }
}
