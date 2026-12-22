package com.manyeeter.weatherapp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.View;

/** Multi-day high/low smooth temperature curves with cached density and single-pass y projection. */
public class DayChartView extends View {

    private float[] highs = new float[0];
    private float[] lows = new float[0];
    private int highColor = 0xFF7A79D7;
    private int lowColor = 0xFFB0AC9B;

    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final float density;
    private float[] pyBuf = new float[14];

    public DayChartView(Context context) { this(context, null); }

    public DayChartView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(2f * density);
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeJoin(Paint.Join.ROUND);
    }

    public void setData(float[] highs, float[] lows, int highColor, int lowColor) {
        this.highs = highs != null ? highs : new float[0];
        this.lows = lows != null ? lows : new float[0];
        this.highColor = highColor;
        this.lowColor = lowColor;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int n = Math.min(highs.length, lows.length);
        if (n == 0) return;
        if (pyBuf.length < n) pyBuf = new float[n];

        float min = Float.MAX_VALUE, max = -Float.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            if (highs[i] < min) min = highs[i];
            if (lows[i] < min) min = lows[i];
            if (highs[i] > max) max = highs[i];
            if (lows[i] > max) max = lows[i];
        }
        float range = Math.max(1f, max - min);
        float top = 8f * density, bottom = getHeight() - 8f * density;
        float span = bottom - top, step = getWidth() / (float) n, dotR = 3.5f * density;

        for (int s = 0; s < 2; s++) {
            float[] values = s == 0 ? highs : lows;
            int color = s == 0 ? highColor : lowColor;
            linePaint.setColor(color);
            dotPaint.setColor(color);

            path.reset();
            for (int i = 0; i < n; i++) {
                float x = step * (i + 0.5f);
                float y = bottom - (values[i] - min) / range * span;
                pyBuf[i] = y;
                if (i == 0) path.moveTo(x, y);
                else {
                    float px = step * (i - 0.5f);
                    float midX = (px + x) * 0.5f;
                    path.cubicTo(midX, pyBuf[i - 1], midX, y, x, y);
                }
            }
            canvas.drawPath(path, linePaint);
            for (int i = 0; i < n; i++) canvas.drawCircle(step * (i + 0.5f), pyBuf[i], dotR, dotPaint);
        }
    }
}
