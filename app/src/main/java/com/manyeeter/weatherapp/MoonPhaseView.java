package com.manyeeter.weatherapp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

/** Moon disk with zero per-frame allocations in onDraw. */
public class MoonPhaseView extends View {
    private final Paint litPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint darkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();
    private final RectF oval = new RectF();
    private final float density;
    private float phase = 0.5f;

    public MoonPhaseView(Context context) { this(context, null); }

    public MoonPhaseView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
    }

    public void setPhase(float phase, int litColor, int darkColor) {
        this.phase = phase;
        litPaint.setColor(litColor);
        darkPaint.setColor(darkColor);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float r = Math.min(getWidth(), getHeight()) / 2f - 2f * density;
        if (r <= 0) return;
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        double p = WeatherCodes.moonCycle(phase);
        boolean waxing = p < 0.5;
        float cosA = (float) Math.cos(2 * Math.PI * p);

        clip.reset();
        clip.addCircle(cx, cy, r, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(clip);
        canvas.drawCircle(cx, cy, r, darkPaint);
        canvas.save();
        if (waxing) canvas.clipRect(cx, cy - r, cx + r, cy + r);
        else canvas.clipRect(cx - r, cy - r, cx, cy + r);
        canvas.drawCircle(cx, cy, r, litPaint);
        canvas.restore();

        float rx = r * Math.abs(cosA);
        if (rx > 0.01f) {
            canvas.save();
            if ((cosA >= 0) == waxing) canvas.clipRect(cx, cy - r, cx + r, cy + r);
            else canvas.clipRect(cx - r, cy - r, cx, cy + r);
            oval.set(cx - rx, cy - r, cx + rx, cy + r);
            canvas.drawOval(oval, cosA >= 0 ? darkPaint : litPaint);
            canvas.restore();
        }
        canvas.restore();
    }
}
