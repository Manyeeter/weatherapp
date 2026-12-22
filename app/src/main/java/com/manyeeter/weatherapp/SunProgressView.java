package com.manyeeter.weatherapp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

/** Track that shows how far the sun has moved between sunrise and sunset. */
public class SunProgressView extends View {
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private float fraction = 0f;

    public SunProgressView(Context context) {
        this(context, null);
    }

    public SunProgressView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        trackPaint.setStyle(Paint.Style.FILL);
        fillPaint.setStyle(Paint.Style.FILL);
        ringPaint.setStyle(Paint.Style.FILL);
    }

    /** fraction in 0..1; accent colours the fill and dot, track is the rail, ring the dot edge. */
    public void setProgress(float fraction, int accent, int track, int ring) {
        this.fraction = Math.max(0f, Math.min(1f, fraction));
        fillPaint.setColor(accent);
        trackPaint.setColor(track);
        ringPaint.setColor(ring);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float knobR = 6.5f * density;
        float barH = 5f * density;
        float left = knobR;
        float right = getWidth() - knobR;
        if (right <= left) return;
        float cy = getHeight() / 2f;

        canvas.drawRoundRect(left, cy - barH / 2f, right, cy + barH / 2f,
                barH / 2f, barH / 2f, trackPaint);

        float x = left + (right - left) * fraction;
        if (x > left) {
            canvas.drawRoundRect(left, cy - barH / 2f, x, cy + barH / 2f,
                    barH / 2f, barH / 2f, fillPaint);
        }
        canvas.drawCircle(x, cy, knobR, ringPaint);
        canvas.drawCircle(x, cy, 4f * density, fillPaint);
    }
}
