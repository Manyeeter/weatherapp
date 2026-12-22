package com.manyeeter.weatherapp;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

/** Color bar with cached horizontal LinearGradient shader and 3 formatted scale ticks. */
public class LegendView extends View {

    private WeatherOverlay.Layer layer;
    private Prefs prefs;
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF barRect = new RectF();
    private final String[] labels = new String[3];
    private int textColor;
    private float density;
    private int shaderWidth = -1;

    public LegendView(Context context) {
        this(context, null);
    }

    public LegendView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        labelPaint.setTextSize(10f * getResources().getDisplayMetrics().scaledDensity);
    }

    void setLayer(WeatherOverlay.Layer l, Prefs p, int color) {
        layer = l;
        prefs = p;
        textColor = color;
        if (l != null && p != null) {
            double min = l.stops[0], max = l.stops[l.stops.length - 1];
            labels[0] = Units.overlayFormatTick(l, min, p);
            labels[1] = Units.overlayFormatTick(l, (min + max) / 2.0, p);
            labels[2] = Units.overlayFormatTick(l, max, p);
        }
        shaderWidth = -1;
        invalidate();
    }

    private void buildShader(int width) {
        if (layer == null || width <= 0) return;
        double min = layer.stops[0], max = layer.stops[layer.stops.length - 1];
        int n = layer.stops.length;
        int[] colors = new int[n];
        float[] pos = new float[n];
        for (int i = 0; i < n; i++) {
            colors[i] = layer.colors[i] | 0xFF000000;
            pos[i] = (float) ((layer.stops[i] - min) / (max - min));
        }
        barPaint.setShader(new LinearGradient(0, 0, width, 0, colors, pos, Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (layer == null || prefs == null) return;
        int w = getWidth();
        if (w <= 0) return;
        if (shaderWidth != w) { buildShader(w); shaderWidth = w; }
        float barH = 10f * density;
        barRect.set(0, 0, w, barH);
        canvas.drawRoundRect(barRect, barH / 2f, barH / 2f, barPaint);

        labelPaint.setColor(textColor);
        float base = barH + 13f * density;
        labelPaint.setTextAlign(Paint.Align.LEFT);
        canvas.drawText(labels[0] == null ? "" : labels[0], 0, base, labelPaint);
        labelPaint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText(labels[1] == null ? "" : labels[1], w / 2f, base, labelPaint);
        labelPaint.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText(labels[2] == null ? "" : labels[2], w, base, labelPaint);
    }
}
