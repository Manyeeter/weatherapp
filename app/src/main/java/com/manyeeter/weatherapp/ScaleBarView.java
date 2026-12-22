package com.manyeeter.weatherapp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

/** Rounded colour scale with a marker dot and cached shader. */
public class ScaleBarView extends View {
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private float fraction;
    private int[] colors = {0xFF4CAF50, 0xFFFF9800, 0xFFF44336};
    private int cachedW = -1;

    public ScaleBarView(Context context) { this(context, null); }

    public ScaleBarView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
    }

    public void setScale(float fraction, int[] colors, int ringColor, int dotColor) {
        this.fraction = Math.max(0f, Math.min(1f, fraction));
        if (colors != null && colors.length >= 2) {
            this.colors = colors;
            cachedW = -1;
        }
        ringPaint.setColor(ringColor);
        dotPaint.setColor(dotColor);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float knobR = 6.5f * density, barH = 6f * density;
        float left = knobR, right = getWidth() - knobR;
        if (right <= left) return;
        float cy = getHeight() / 2f;
        if (cachedW != getWidth()) {
            cachedW = getWidth();
            barPaint.setShader(new LinearGradient(left, cy, right, cy, colors, null, Shader.TileMode.CLAMP));
        }
        canvas.drawRoundRect(left, cy - barH / 2f, right, cy + barH / 2f, barH / 2f, barH / 2f, barPaint);
        float x = left + (right - left) * fraction;
        canvas.drawCircle(x, cy, knobR, ringPaint);
        canvas.drawCircle(x, cy, 3f * density, dotPaint);
    }
}
