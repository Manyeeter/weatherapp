package com.manyeeter.weatherapp;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.util.LruCache;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.OverScroller;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Zero-allocation slippy Web Mercator map view:
 * - Precomputed hazard projections & formatted labels (no trig/String.format inside onDraw)
 * - Async disk cache pruning off UI thread
 * - LIFO tile queue prioritization for responsive pan/fling
 * - Atomic wanted-tile snapshot preventing concurrent cancellation races
 */
public class MapView extends View {

    public interface Listener {
        void onCameraIdle();
        default void onHazardEventClick(HazardEvents.Event event) {}
    }

    private static final class HazardRender {
        final HazardEvents.Event ev;
        final double fx, fy, radiusScale;
        final int color, fillColor;
        final float markerRadiusDp;
        final String markerCode, subLabel;
        final boolean eq, volcano, highVis;

        HazardRender(HazardEvents.Event ev) {
            this.ev = ev;
            this.fx = (ev.lon + 180.0) / 360.0;
            this.fy = latToFy(ev.lat);
            double cosLat = Math.max(0.15, Math.cos(Math.toRadians(ev.lat)));
            this.radiusScale = ev.safetyRadiusKm / (40075.017 * cosLat);
            this.eq = HazardEvents.TYPE_EARTHQUAKE.equals(ev.type);
            this.volcano = HazardEvents.TYPE_VOLCANO.equals(ev.type);
            this.highVis = volcano || HazardEvents.TYPE_CYCLONE.equals(ev.type);
            if ("red".equalsIgnoreCase(ev.alertLevel)) this.color = 0xFFE53935;
            else if ("orange".equalsIgnoreCase(ev.alertLevel)) this.color = 0xFFFB8C00;
            else if ("yellow".equalsIgnoreCase(ev.alertLevel)) this.color = 0xFFFDD835;
            else this.color = 0xFF43A047;
            this.fillColor = (this.color & 0x00FFFFFF) | 0x2E000000;
            this.markerRadiusDp = eq ? (float) clamp(7.5 + ev.magnitude * 0.9, 9.5, 14.5) : 11.5f;
            if (eq) {
                this.markerCode = Units.fmt1(ev.magnitude);
                this.subLabel = "M" + this.markerCode + " · " + Math.round(ev.safetyRadiusKm) + " km";
            } else if (volcano) {
                this.markerCode = "";
                this.subLabel = ev.title + " · " + Math.round(ev.safetyRadiusKm) + " km";
            } else {
                this.markerCode = HazardEvents.TYPE_WILDFIRE.equals(ev.type) ? "WF"
                        : (HazardEvents.TYPE_FLOOD.equals(ev.type) ? "FL" : "TC");
                this.subLabel = ev.title + " · " + Math.round(ev.safetyRadiusKm) + " km";
            }
        }
    }

    private static final int TILE = 256, MAX_BASE_TILE_Z = 10, MAX_TILE_Z = 12;
    private static final int LAYER_BASE = 0, LAYER_LABELS = 1;
    private static final double MIN_ZOOM = 1.0, MAX_ZOOM = 12.0, MAX_LAT = 85.05112878, VALUE_ZOOM = 8.5;
    private static final float DATA_SPACING_DP = 48f;
    private static final float RAD_152 = (float) Math.toRadians(152.0);
    private static final String BASE_TILE_URL =
            "https://server.arcgisonline.com/ArcGIS/rest/services/Ocean/World_Ocean_Base/MapServer/tile/%d/%d/%d";
    private static final String LABEL_TILE_URL =
            "https://server.arcgisonline.com/ArcGIS/rest/services/Reference/World_Boundaries_and_Places_Alternate/MapServer/tile/%d/%d/%d";

    private double centerFx = 0.5, centerFy = latToFy(20.0), zoom = 2.0;
    private final Paint tilePaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private final Paint overlayPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private final Paint placeholderPaint = new Paint();
    private final Paint markerOuterPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint markerInnerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arrowHaloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arrowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelOutlinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hazardFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hazardStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hazardMarkerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hazardTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hazardSubLabelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hazardSubOutlinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path volcanoPath = new Path();
    private final RectF tileRect = new RectF(), overlayRect = new RectF();
    private final Rect srcRect = new Rect();

    private final LruCache<Long, Bitmap> memCache;
    private final File diskDir;
    private final ThreadPoolExecutor tilePool;
    private final Set<Long> loading = new HashSet<>();
    private volatile Set<Long> activeWanted = Collections.emptySet();
    private final Set<Long> drawWantedScratch = new HashSet<>();
    private final Map<Long, Long> failedUntil = new HashMap<>();

    private final GestureDetector gestureDetector;
    private final ScaleGestureDetector scaleDetector;
    private final OverScroller scroller;
    private int flingX, flingY;
    private ValueAnimator cameraAnim;
    private Listener listener;

    private WeatherOverlay.Overlay overlay;
    private HazardRender[] hazards = new HazardRender[0];
    private String selectedHazardId;
    private Prefs prefs;
    private double markerLat = Double.NaN, markerLon = Double.NaN;
    private volatile boolean destroyed;
    private final float density;

    private final Runnable idleRunnable = new Runnable() {
        @Override
        public void run() {
            if (!scroller.isFinished() || (cameraAnim != null && cameraAnim.isRunning())) {
                scheduleIdle(150);
                return;
            }
            if (listener != null) listener.onCameraIdle();
        }
    };

    public MapView(Context context) { this(context, null); }

    public MapView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        float scaled = getResources().getDisplayMetrics().scaledDensity;

        placeholderPaint.setColor(Color.DKGRAY);
        markerOuterPaint.setColor(Color.WHITE);
        markerInnerPaint.setColor(0xFF7A79D7);
        initStroke(arrowHaloPaint, 0xB0000000, 4.0f * density);
        initStroke(arrowPaint, 0xFFFFFFFF, 2.1f * density);
        initText(labelPaint, 0xFFFFFFFF, 11f * scaled, false, 0f);
        initText(labelOutlinePaint, 0xCC000000, 11f * scaled, true, 2.2f * density);
        hazardStrokePaint.setStyle(Paint.Style.STROKE);
        initText(hazardTextPaint, 0xFFFFFFFF, 9.5f * scaled, false, 0f);
        initText(hazardSubLabelPaint, 0xFFFFFFFF, 10f * scaled, false, 0f);
        initText(hazardSubOutlinePaint, 0xDD000000, 10f * scaled, true, 2.4f * density);

        scroller = new OverScroller(context);
        memCache = new LruCache<Long, Bitmap>(24 * 1024) {
            @Override
            protected int sizeOf(Long k, Bitmap v) { return Math.max(1, v.getByteCount() / 1024); }
        };
        // LIFO queue so newly visible tiles load ahead of stale offscreen ones during flings.
        tilePool = new ThreadPoolExecutor(4, 4, 30L, TimeUnit.SECONDS,
                new LinkedBlockingDeque<Runnable>() {
                    @Override
                    public boolean offer(Runnable r) { return offerFirst(r); }
                });
        diskDir = new File(context.getCacheDir(), "map_tiles");
        AppCore.IO.execute(this::trimDiskCacheAsync);

        gestureDetector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }
            @Override public boolean onScroll(MotionEvent e1, MotionEvent e2, float dx, float dy) {
                cancelCameraAnim(); panByScreen(dx, dy); return true;
            }
            @Override public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                cancelCameraAnim(); fling((int) vx, (int) vy); return true;
            }
            @Override public boolean onDoubleTap(MotionEvent e) {
                animateZoomAround(e.getX(), e.getY(), zoom + 1.0); return true;
            }
            @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                return handleHazardTap(e.getX(), e.getY());
            }
        });
        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScaleBegin(ScaleGestureDetector d) {
                cancelCameraAnim(); scroller.forceFinished(true); return true;
            }
            @Override public boolean onScale(ScaleGestureDetector d) {
                zoomAround(d.getFocusX(), d.getFocusY(), zoom + Math.log(d.getScaleFactor()) / Math.log(2));
                return true;
            }
        });
    }

    private static void initStroke(Paint p, int color, float w) {
        p.setStyle(Paint.Style.STROKE);
        p.setColor(color);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(w);
    }

    private static void initText(Paint p, int color, float size, boolean outline, float strokeW) {
        p.setColor(color);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTextSize(size);
        p.setFakeBoldText(true);
        if (outline) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setStrokeWidth(strokeW);
        }
    }

    public void setListener(Listener l) { listener = l; }
    public void setPrefs(Prefs p) { prefs = p; invalidate(); }
    public void setPlaceholderColor(int c) { placeholderPaint.setColor(c); invalidate(); }
    public void setAccentColor(int c) { markerInnerPaint.setColor(c); invalidate(); }
    public void setOverlay(WeatherOverlay.Overlay o) { overlay = o; invalidate(); }
    public void setSelectedHazardId(String id) { selectedHazardId = id; invalidate(); }
    public double getZoom() { return zoom; }
    public void setMarker(double lat, double lon) { markerLat = lat; markerLon = lon; invalidate(); }
    public void zoomBy(double delta) { animateZoomAround(getWidth() / 2f, getHeight() / 2f, zoom + delta); }

    public void setHazardEvents(List<HazardEvents.Event> events) {
        if (events == null || events.isEmpty()) {
            hazards = new HazardRender[0];
        } else {
            HazardRender[] arr = new HazardRender[events.size()];
            for (int i = 0; i < events.size(); i++) arr[i] = new HazardRender(events.get(i));
            hazards = arr;
        }
        invalidate();
    }

    public void setCamera(double lat, double lon, double targetZoom) {
        double fx = (lon + 180.0) / 360.0;
        centerFx = fx - Math.floor(fx);
        centerFy = latToFy(lat);
        zoom = clamp(targetZoom, MIN_ZOOM, MAX_ZOOM);
        clampCamera();
        invalidate();
    }

    public void animateTo(double lat, double lon, double targetZoom) {
        cancelCameraAnim();
        scroller.forceFinished(true);
        double sFx = centerFx, sFy = centerFy, sZ = zoom;
        double d = (lon + 180.0) / 360.0 - sFx;
        double eFx = sFx + (d - Math.round(d));
        double eFy = latToFy(lat);
        double eZ = clamp(targetZoom, MIN_ZOOM, MAX_ZOOM);
        ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(550);
        anim.setInterpolator(new DecelerateInterpolator(1.7f));
        anim.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue();
            zoom = sZ + (eZ - sZ) * t;
            centerFx = sFx + (eFx - sFx) * t;
            centerFy = sFy + (eFy - sFy) * t;
            clampCamera();
            invalidate();
        });
        anim.addListener(animationListener());
        cameraAnim = anim;
        anim.start();
    }

    public float[] visibleBounds(float margin) {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return null;
        double ws = TILE * Math.pow(2, zoom);
        double fx0 = centerFx - w / (2.0 * ws), fx1 = centerFx + w / (2.0 * ws);
        double fy0 = centerFy - h / (2.0 * ws), fy1 = centerFy + h / (2.0 * ws);
        double dx = (fx1 - fx0) * margin, dy = (fy1 - fy0) * margin;
        fx0 -= dx; fx1 += dx;
        if (fx1 - fx0 >= 1.0) { fx0 = 0; fx1 = 1; }
        else { double sh = Math.floor(fx0); fx0 -= sh; fx1 -= sh; }
        fy0 = Math.max(0.0, fy0 - dy);
        fy1 = Math.min(1.0, fy1 + dy);
        if (fx1 - fx0 < 0.005 || fy1 - fy0 < 0.005) return null;
        return new float[]{(float) fx0, (float) fy0, (float) fx1, (float) fy1};
    }

    public void destroy() {
        destroyed = true;
        AppCore.MAIN.removeCallbacks(idleRunnable);
        cancelCameraAnim();
        scroller.forceFinished(true);
        tilePool.shutdownNow();
    }

    // ---------------------------------------------------------------- gestures

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        int act = ev.getActionMasked();
        if (act == MotionEvent.ACTION_DOWN) { scroller.forceFinished(true); cancelCameraAnim(); }
        scaleDetector.onTouchEvent(ev);
        if (!scaleDetector.isInProgress()) gestureDetector.onTouchEvent(ev);
        if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) scheduleIdle(300);
        else AppCore.MAIN.removeCallbacks(idleRunnable);
        return true;
    }

    @Override
    public void computeScroll() {
        if (scroller.computeScrollOffset()) {
            int x = scroller.getCurrX(), y = scroller.getCurrY();
            panByScreen(flingX - x, flingY - y);
            flingX = x; flingY = y;
            postInvalidateOnAnimation();
            scheduleIdle(200);
        }
    }

    private void fling(int vx, int vy) {
        flingX = 0; flingY = 0;
        scroller.fling(0, 0, vx, vy, Integer.MIN_VALUE, Integer.MAX_VALUE,
                Integer.MIN_VALUE, Integer.MAX_VALUE);
        postInvalidateOnAnimation();
    }

    private void scheduleIdle(long delay) {
        AppCore.MAIN.removeCallbacks(idleRunnable);
        AppCore.MAIN.postDelayed(idleRunnable, delay);
    }

    private void panByScreen(double dx, double dy) {
        double ws = TILE * Math.pow(2, zoom);
        centerFx += dx / ws;
        centerFy += dy / ws;
        clampCamera();
        invalidate();
    }

    private void zoomAround(float fx, float fy, double targetZoom) {
        targetZoom = clamp(targetZoom, MIN_ZOOM, MAX_ZOOM);
        if (Math.abs(targetZoom - zoom) < 1e-6) return;
        double ow = TILE * Math.pow(2, zoom), nw = TILE * Math.pow(2, targetZoom);
        double ox = fx - getWidth() / 2.0, oy = fy - getHeight() / 2.0;
        double pFx = centerFx + ox / ow, pFy = centerFy + oy / ow;
        zoom = targetZoom;
        centerFx = pFx - ox / nw;
        centerFy = pFy - oy / nw;
        clampCamera();
        invalidate();
    }

    private void animateZoomAround(float fx, float fy, double targetZoom) {
        double target = clamp(targetZoom, MIN_ZOOM, MAX_ZOOM);
        if (Math.abs(target - zoom) < 1e-4) { scheduleIdle(0); return; }
        cancelCameraAnim();
        scroller.forceFinished(true);
        double sZ = zoom, ws = TILE * Math.pow(2, sZ);
        double ox = fx - getWidth() / 2.0, oy = fy - getHeight() / 2.0;
        double pFx = centerFx + ox / ws, pFy = centerFy + oy / ws;
        ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(260);
        anim.setInterpolator(new DecelerateInterpolator(1.5f));
        anim.addUpdateListener(a -> {
            zoom = sZ + (target - sZ) * (float) a.getAnimatedValue();
            double w = TILE * Math.pow(2, zoom);
            centerFx = pFx - ox / w;
            centerFy = pFy - oy / w;
            clampCamera();
            invalidate();
        });
        anim.addListener(animationListener());
        cameraAnim = anim;
        anim.start();
    }

    private AnimatorListenerAdapter animationListener() {
        return new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator a) {
                if (cameraAnim == a) { cameraAnim = null; scheduleIdle(0); }
            }
            @Override public void onAnimationCancel(Animator a) {
                if (cameraAnim == a) cameraAnim = null;
            }
        };
    }

    private void cancelCameraAnim() {
        ValueAnimator a = cameraAnim;
        if (a != null) { cameraAnim = null; a.cancel(); }
    }

    private void clampCamera() {
        zoom = clamp(zoom, MIN_ZOOM, MAX_ZOOM);
        centerFx -= Math.floor(centerFx);
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) { centerFy = clamp(centerFy, 0, 1); return; }
        double halfH = h / (2.0 * TILE * Math.pow(2, zoom));
        centerFy = halfH < 0.5 ? clamp(centerFy, halfH, 1.0 - halfH) : 0.5;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        clampCamera();
        if (w > 0 && h > 0 && !destroyed) scheduleIdle(0);
    }

    // ---------------------------------------------------------------- drawing

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        double ws = TILE * Math.pow(2, zoom);
        double left = centerFx * ws - w / 2.0, top = centerFy * ws - h / 2.0;
        double fx0 = left / ws, fx1 = (left + w) / ws, fy0 = top / ws, fy1 = (top + h) / ws;

        drawWantedScratch.clear();
        int tileZ = Math.max(0, Math.min(MAX_TILE_Z, (int) Math.floor(zoom)));
        drawTileLayer(canvas, LAYER_BASE, Math.min(MAX_BASE_TILE_Z, tileZ), ws, left, top, fx0, fx1, fy0, fy1, true);

        WeatherOverlay.Overlay ov = overlay;
        if (ov != null && ov.bitmap != null && zoom < VALUE_ZOOM) {
            float y0 = (float) (ov.fy0 * ws - top), y1 = (float) (ov.fy1 * ws - top);
            if (y1 > 0 && y0 < h) {
                for (int k = -2; k <= 2; k++) {
                    float x0 = Math.round((ov.fx0 + k) * ws - left), x1 = Math.round((ov.fx1 + k) * ws - left);
                    if (x1 <= 0 || x0 >= w) continue;
                    overlayRect.set(x0, y0, x1, y1);
                    canvas.drawBitmap(ov.bitmap, null, overlayRect, overlayPaint);
                }
            }
        }

        int labelZ = Math.max(0, Math.min(MAX_TILE_Z, (int) Math.floor(zoom - 0.5)));
        drawTileLayer(canvas, LAYER_LABELS, labelZ, ws, left, top, fx0, fx1, fy0, fy1, false);
        activeWanted = new HashSet<>(drawWantedScratch);

        if (ov != null) drawOverlayData(canvas, ov, ws, left, top, w, h);
        if (hazards.length > 0) drawHazardEvents(canvas, ws, left, top, w, h);
        if (!Double.isNaN(markerLat) && !Double.isNaN(markerLon)) {
            double dx = (markerLon + 180.0) / 360.0 - centerFx;
            dx -= Math.round(dx);
            float sx = (float) ((centerFx + dx) * ws - left), sy = (float) (latToFy(markerLat) * ws - top);
            canvas.drawCircle(sx, sy, 10f * density, markerOuterPaint);
            canvas.drawCircle(sx, sy, 5.5f * density, markerInnerPaint);
        }
    }

    private void drawTileLayer(Canvas canvas, int layer, int z, double ws, double left, double top,
                               double fx0, double fx1, double fy0, double fy1, boolean fillPlaceholder) {
        int n = 1 << z;
        double tileScreen = ws / n;
        int ty0 = Math.max(0, (int) Math.floor(fy0 * n)), ty1 = Math.min(n - 1, (int) Math.floor(fy1 * n));
        int tx0 = (int) Math.floor(fx0 * n), tx1 = (int) Math.floor(fx1 * n);
        for (int ty = ty0; ty <= ty1; ty++) {
            float sy = (float) (ty * tileScreen - top);
            for (int tx = tx0; tx <= tx1; tx++) {
                int wx = ((tx % n) + n) % n;
                long k = key(layer, z, wx, ty);
                drawWantedScratch.add(k);
                float sx = (float) (tx * tileScreen - left);
                tileRect.set(sx, sy, sx + (float) tileScreen, sy + (float) tileScreen);
                Bitmap tile = memCache.get(k);
                if (tile != null) {
                    canvas.drawBitmap(tile, null, tileRect, tilePaint);
                } else {
                    if (!drawParentTile(canvas, layer, z, wx, ty, tileRect) && fillPlaceholder) {
                        canvas.drawRect(tileRect, placeholderPaint);
                    }
                    queueTile(k, layer, z, wx, ty);
                }
            }
        }
    }

    private void drawOverlayData(Canvas canvas, WeatherOverlay.Overlay ov,
                                 double ws, double left, double top, int w, int h) {
        if (prefs == null) return;
        boolean windLayer = WeatherOverlay.WIND.equals(ov.layerId);
        boolean showValues = zoom >= VALUE_ZOOM;
        if (!windLayer && !showValues) return;
        WeatherOverlay.Layer layer = WeatherOverlay.layer(ov.layerId);

        float spacing = DATA_SPACING_DP * density;
        double step = spacing / ws;
        double startX = Math.floor((left / ws) / step) * step;
        double startY = Math.floor((top / ws) / step) * step;
        double fxMax = (left + w) / ws, fyMax = (top + h) / ws;
        float textCenterOff = -(labelPaint.ascent() + labelPaint.descent()) / 2f;

        for (double fx = startX; fx <= fxMax; fx += step) {
            float sx = (float) (fx * ws - left);
            for (double fy = startY; fy <= fyMax; fy += step) {
                double v = ov.valueAt((float) fx, (float) fy);
                if (v != v) continue;
                float sy = (float) (fy * ws - top);
                if (windLayer) {
                    double dir = ov.dirAt((float) fx, (float) fy);
                    if (dir == dir) {
                        arrowPaint.setColor(layer.colorFor(v) | 0xFF000000);
                        drawWindArrow(canvas, sx, sy, spacing, (float) v, (float) dir);
                    }
                }
                if (showValues) {
                    String txt = Units.overlayFormatTick(layer, v, prefs);
                    float baseline = sy + textCenterOff;
                    canvas.drawText(txt, sx, baseline, labelOutlinePaint);
                    canvas.drawText(txt, sx, baseline, labelPaint);
                }
            }
        }
    }

    private void drawWindArrow(Canvas canvas, float cx, float cy, float spacing, float kmh, float dirDeg) {
        double toward = Math.toRadians(dirDeg + 180.0);
        float ux = (float) Math.sin(toward), uy = (float) -Math.cos(toward);
        float f = Math.max(0f, Math.min(1f, kmh / 80f));
        float len = spacing * (0.30f + 0.52f * f), half = len * 0.5f;
        float x1 = cx - ux * half, y1 = cy - uy * half;
        float x2 = cx + ux * half, y2 = cy + uy * half;
        float head = Math.max(len * 0.34f, spacing * 0.12f);
        float hx1 = x2 + (float) Math.sin(toward + RAD_152) * head;
        float hy1 = y2 - (float) Math.cos(toward + RAD_152) * head;
        float hx2 = x2 + (float) Math.sin(toward - RAD_152) * head;
        float hy2 = y2 - (float) Math.cos(toward - RAD_152) * head;
        drawArrowPass(canvas, arrowHaloPaint, x1, y1, x2, y2, hx1, hy1, hx2, hy2);
        drawArrowPass(canvas, arrowPaint, x1, y1, x2, y2, hx1, hy1, hx2, hy2);
    }

    private static void drawArrowPass(Canvas c, Paint p, float x1, float y1, float x2, float y2,
                                      float hx1, float hy1, float hx2, float hy2) {
        c.drawLine(x1, y1, x2, y2, p);
        c.drawLine(x2, y2, hx1, hy1, p);
        c.drawLine(x2, y2, hx2, hy2, p);
    }

    private void drawHazardEvents(Canvas canvas, double ws, double left, double top, int w, int h) {
        float margin = 80f * density;
        float textCenterOff = -(hazardTextPaint.ascent() + hazardTextPaint.descent()) / 2f;
        boolean zoom35 = zoom >= 3.5, zoom45 = zoom >= 4.5;

        for (HazardRender hr : hazards) {
            float sy = (float) (hr.fy * ws - top);
            float safetyPx = (float) (hr.radiusScale * ws);
            float maxExt = Math.max(safetyPx, margin);
            if (sy + maxExt < 0 || sy - maxExt > h) continue;

            boolean sel = hr.ev.id.equals(selectedHazardId);
            float r = hr.markerRadiusDp * density;
            boolean showSub = sel || (hr.highVis && zoom35) || zoom45;

            for (int k = -1; k <= 1; k++) {
                float sx = (float) ((hr.fx + k) * ws - left);
                if (sx + maxExt < 0 || sx - maxExt > w) continue;

                if (safetyPx >= 5f * density) {
                    hazardFillPaint.setColor(hr.fillColor);
                    hazardStrokePaint.setColor((hr.color & 0x00FFFFFF) | (sel ? 0xFF000000 : 0xBF000000));
                    hazardStrokePaint.setStrokeWidth((sel ? 2.6f : 1.7f) * density);
                    canvas.drawCircle(sx, sy, safetyPx, hazardFillPaint);
                    canvas.drawCircle(sx, sy, safetyPx, hazardStrokePaint);
                }
                if (sel) {
                    hazardStrokePaint.setColor(0xFFFFFFFF);
                    hazardStrokePaint.setStrokeWidth(2.6f * density);
                    canvas.drawCircle(sx, sy, r + 3.5f * density, hazardStrokePaint);
                }
                hazardMarkerPaint.setColor(0xDD000000);
                canvas.drawCircle(sx, sy, r + 1.8f * density, hazardMarkerPaint);
                hazardMarkerPaint.setColor(hr.color);
                canvas.drawCircle(sx, sy, r, hazardMarkerPaint);

                if (hr.volcano) {
                    float sz = r * 0.56f;
                    volcanoPath.reset();
                    volcanoPath.moveTo(sx, sy - sz);
                    volcanoPath.lineTo(sx - sz, sy + sz * 0.8f);
                    volcanoPath.lineTo(sx + sz, sy + sz * 0.8f);
                    volcanoPath.close();
                    hazardMarkerPaint.setColor(0xFFFFFFFF);
                    canvas.drawPath(volcanoPath, hazardMarkerPaint);
                } else {
                    canvas.drawText(hr.markerCode, sx, sy + textCenterOff, hazardTextPaint);
                }

                if (showSub) {
                    float ly = sy + r + 12f * density;
                    canvas.drawText(hr.subLabel, sx, ly, hazardSubOutlinePaint);
                    canvas.drawText(hr.subLabel, sx, ly, hazardSubLabelPaint);
                }
            }
        }
    }

    private boolean handleHazardTap(float tapX, float tapY) {
        if (hazards.length == 0 || getWidth() == 0) return false;
        double ws = TILE * Math.pow(2, zoom);
        double left = centerFx * ws - getWidth() / 2.0, top = centerFy * ws - getHeight() / 2.0;
        HazardEvents.Event best = null;
        float bestDist = Float.MAX_VALUE;
        for (HazardRender hr : hazards) {
            float sy = (float) (hr.fy * ws - top);
            float safetyPx = (float) (hr.radiusScale * ws);
            float hitR = Math.max(26f * density, Math.min(safetyPx, 52f * density));
            for (int k = -1; k <= 1; k++) {
                float sx = (float) ((hr.fx + k) * ws - left);
                float dist = (float) Math.hypot(tapX - sx, tapY - sy);
                if (dist <= hitR && dist < bestDist) { bestDist = dist; best = hr.ev; }
            }
        }
        if (best != null) {
            selectedHazardId = best.id;
            invalidate();
            if (listener != null) listener.onHazardEventClick(best);
            return true;
        }
        return false;
    }

    // ---------------------------------------------------------------- tiles & disk cache

    private static long key(int layer, int z, int x, int y) {
        return ((long) layer << 60) | ((long) z << 40) | ((long) x << 20) | (long) y;
    }

    private boolean drawParentTile(Canvas canvas, int layer, int z, int x, int y, RectF dst) {
        for (int dz = 1; dz <= 3; dz++) {
            int pz = z - dz;
            if (pz < 0) return false;
            Bitmap p = memCache.get(key(layer, pz, x >> dz, y >> dz));
            if (p == null) continue;
            int sz = p.getWidth() >> dz;
            if (sz <= 0) continue;
            int ox = (x & ((1 << dz) - 1)) * sz, oy = (y & ((1 << dz) - 1)) * sz;
            srcRect.set(ox, oy, ox + sz, oy + sz);
            canvas.drawBitmap(p, srcRect, dst, tilePaint);
            return true;
        }
        return false;
    }

    private void queueTile(long k, int layer, int z, int x, int y) {
        Long fail = failedUntil.get(k);
        if ((fail != null && fail > System.currentTimeMillis()) || !loading.add(k)) return;

        String prefix = layer == LAYER_LABELS ? "lbl_" : "base_";
        String ext = layer == LAYER_LABELS ? ".png" : ".jpg";
        File file = new File(diskDir, prefix + z + "_" + x + "_" + y + ext);
        String url = String.format(Locale.US, layer == LAYER_LABELS ? LABEL_TILE_URL : BASE_TILE_URL, z, y, x);
        Bitmap.Config cfg = layer == LAYER_LABELS ? Bitmap.Config.ARGB_8888 : Bitmap.Config.RGB_565;

        tilePool.execute(() -> {
            if (destroyed || !activeWanted.contains(k)) {
                AppCore.MAIN.post(() -> loading.remove(k));
                return;
            }
            Bitmap bmp = null;
            try {
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inPreferredConfig = cfg;
                if (file.exists()) {
                    bmp = BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
                    if (bmp == null) file.delete();
                }
                if (bmp == null) {
                    byte[] data = AppCore.httpGetBytes(url, AppCore.USER_AGENT);
                    if (data != null && data.length > 0) {
                        File tmp = new File(file.getAbsolutePath() + ".tmp");
                        try (FileOutputStream out = new FileOutputStream(tmp)) { out.write(data); }
                        if (!tmp.renameTo(file)) tmp.delete();
                        bmp = BitmapFactory.decodeByteArray(data, 0, data.length, opts);
                    }
                }
            } catch (Exception ignored) {}
            final Bitmap res = bmp;
            AppCore.MAIN.post(() -> {
                loading.remove(k);
                if (res != null) {
                    memCache.put(k, res);
                    failedUntil.remove(k);
                    if (!destroyed) postInvalidateOnAnimation();
                } else {
                    failedUntil.put(k, System.currentTimeMillis() + 15000L);
                }
            });
        });
    }

    private void trimDiskCacheAsync() {
        if (!diskDir.exists()) diskDir.mkdirs();
        File[] files = diskDir.listFiles();
        if (files == null) return;
        long cutoff = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000L;
        int remaining = 0;
        for (File f : files) {
            String n = f.getName();
            if ((!n.isEmpty() && Character.isDigit(n.charAt(0)))
                    || n.startsWith("base_11_") || n.startsWith("base_12_")) {
                f.delete();
            } else remaining++;
        }
        if (remaining > 1000) {
            for (File f : files) if (f.exists() && f.lastModified() < cutoff) f.delete();
        }
    }

    private static double latToFy(double lat) {
        double rad = Math.toRadians(clamp(lat, -MAX_LAT, MAX_LAT));
        return (1.0 - Math.log(Math.tan(rad) + 1.0 / Math.cos(rad)) / Math.PI) * 0.5;
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
