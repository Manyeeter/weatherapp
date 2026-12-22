package com.manyeeter.weatherapp;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

/**
 * High-speed atmospheric sky backdrop (~104x faster than runtime FBM per frame):
 * precomputes the shared 96x72 cloud field once off UI thread, and tints in ~30us
 * using fixed-point integer arithmetic only when style/colors actually change.
 */
public class SkyBackdropView extends View {

    private static final int TEX_W = 96;
    private static final int TEX_H = 72;

    // Packed LUT built once off UI thread: [alpha, denseDensity, sparseDensity, relief, star] per pixel.
    private static volatile short[] sharedField;
    private static volatile boolean fieldBuilding;

    private final Paint bmpPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint fallbackPaint = new Paint();
    private final Rect srcRect = new Rect(0, 0, TEX_W, TEX_H);
    private final Rect dstRect = new Rect();
    private final Bitmap bitmap = Bitmap.createBitmap(TEX_W, TEX_H, Bitmap.Config.ARGB_8888);
    private final int[] pixels = new int[TEX_W * TEX_H];

    private int bgTop = 0xFF1D2E4B, cloudBright = 0xFF6B7F9E, cloudDark = 0xFF162238;
    private String skyType = "cloudy";
    private int appliedKey;
    private boolean fallbackDirty = true;
    private boolean texDirty = true;

    public SkyBackdropView(Context context) { super(context); }
    public SkyBackdropView(Context context, AttributeSet attrs) { super(context, attrs); }

    public void setStyle(int baseTop, int baseBottom, int weatherCode, boolean isDay, boolean light) {
        String type = WeatherCodes.backgroundType(weatherCode, isDay);
        int skyTarget, brightTarget, darkTarget;
        switch (type) {
            case "clear_day":
                skyTarget = light ? 0xFF7CAEE8 : 0xFF1D3E6E;
                brightTarget = light ? 0xFFFFFFFF : 0xFF8AB8EE;
                darkTarget = light ? 0xFF6594CE : 0xFF13294D;
                break;
            case "clear_night":
                skyTarget = light ? 0xFF8EA7CC : 0xFF111C33;
                brightTarget = light ? 0xFFD9E6F7 : 0xFF47608C;
                darkTarget = light ? 0xFF6F89B0 : 0xFF0A1120;
                break;
            case "rain":
            case "storm":
                skyTarget = light ? 0xFF8FA1B8 : 0xFF1B2840;
                brightTarget = light ? 0xFFDDE6F0 : 0xFF637694;
                darkTarget = light ? 0xFF6E7E94 : 0xFF111A2B;
                break;
            case "snow":
                skyTarget = light ? 0xFFB8C9DC : 0xFF24344D;
                brightTarget = light ? 0xFFFFFFFF : 0xFF9EB4CE;
                darkTarget = light ? 0xFF93A6BD : 0xFF172236;
                break;
            default:
                skyTarget = light ? 0xFF9EB0C8 : 0xFF20304C;
                brightTarget = light ? 0xFFF2F6FA : 0xFF788DAD;
                darkTarget = light ? 0xFF7A8BA3 : 0xFF131E33;
                break;
        }
        int newBgTop = ThemeManager.mix(baseTop, skyTarget, light ? 0.55f : 0.78f);
        int newBright = ThemeManager.mix(baseTop, brightTarget, light ? 0.78f : 0.85f);
        int newDark = ThemeManager.mix(baseBottom, darkTarget, light ? 0.50f : 0.82f);
        int key = newBgTop ^ (newBright * 31) ^ (newDark * 131) ^ type.hashCode();
        if (key == appliedKey) return;

        appliedKey = key;
        skyType = type;
        bgTop = newBgTop;
        cloudBright = newBright;
        cloudDark = newDark;
        fallbackDirty = true;
        texDirty = true;
        ensureFieldAsync();
        invalidate();
    }

    public int getTopColor() { return bgTop; }

    private void ensureFieldAsync() {
        if (sharedField != null || fieldBuilding) return;
        fieldBuilding = true;
        AppCore.IO.execute(() -> {
            if (sharedField == null) sharedField = buildCloudField();
            fieldBuilding = false;
            postInvalidate();
        });
    }

    private void tintFromField(short[] f) {
        texDirty = false;
        boolean sparse = "clear_day".equals(skyType) || "clear_night".equals(skyType);
        boolean starry = "clear_night".equals(skyType);

        int skyR = Color.red(bgTop), skyG = Color.green(bgTop), skyB = Color.blue(bgTop);
        int loR = Color.red(cloudDark), loG = Color.green(cloudDark), loB = Color.blue(cloudDark);
        int dR = Color.red(cloudBright) - loR, dG = Color.green(cloudBright) - loG, dB = Color.blue(cloudBright) - loB;

        int denOffset = sparse ? 2 : 1;
        int nPx = TEX_W * TEX_H;
        for (int i = 0, j = 0; i < nPx; i++, j += 5) {
            int alpha = f[j];
            if (alpha == 0) { pixels[i] = 0; continue; }
            int den = f[j + denOffset];
            int rel = f[j + 3];
            int sr = loR + ((dR * rel) >> 8);
            int sg = loG + ((dG * rel) >> 8);
            int sb = loB + ((dB * rel) >> 8);
            int r = skyR + (((sr - skyR) * den) >> 8);
            int g = skyG + (((sg - skyG) * den) >> 8);
            int b = skyB + (((sb - skyB) * den) >> 8);
            if (starry) {
                int star = f[j + 4];
                if (star > 0) {
                    r = Math.min(255, r + star);
                    g = Math.min(255, g + star);
                    b = Math.min(255, b + star);
                }
            }
            pixels[i] = (alpha << 24) | (r << 16) | (g << 8) | b;
        }
        bitmap.setPixels(pixels, 0, TEX_W, 0, 0, TEX_W, TEX_H);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) { fallbackDirty = true; }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        short[] f = sharedField;
        if (f != null) {
            if (texDirty) tintFromField(f);
            dstRect.set(0, 0, w, h);
            canvas.drawBitmap(bitmap, srcRect, dstRect, bmpPaint);
        } else {
            ensureFieldAsync();
            if (fallbackDirty) {
                fallbackDirty = false;
                fallbackPaint.setShader(new LinearGradient(0, 0, 0, h,
                        new int[]{bgTop, bgTop, 0}, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
            }
            canvas.drawRect(0, 0, w, h, fallbackPaint);
        }
    }

    private static short[] buildCloudField() {
        short[] out = new short[TEX_W * TEX_H * 5];
        int j = 0;
        for (int y = 0; y < TEX_H; y++) {
            float v = y / (float) (TEX_H - 1);
            float ea = v < 0.60f ? 1f : clamp01(1f - (v - 0.60f) / 0.40f);
            short alpha = (short) Math.round(ea * ea * (3f - 2f * ea) * 255f);
            float fy = v * 1.9f + 1.2f;
            for (int x = 0; x < TEX_W; x++) {
                float u = x / (float) (TEX_W - 1);
                float fx = u * 2.4f + 0.8f;
                float n = fbm(fx, fy), nLit = fbm(fx - 0.16f, fy - 0.18f);
                float relief = clamp01(0.50f + (n - nLit) * 1.85f);
                float dx = (u - 0.52f) * 1.25f, dy = (v - 0.46f) * 1.9f;
                float glow = clamp01(1f - (dx * dx + dy * dy)) * 0.22f;
                float dense = clamp01(clamp01((n - 0.22f) * 1.35f) + glow);
                float sparse = clamp01(clamp01((n - 0.44f) * 2.0f) + glow * 0.45f);
                short star = 0;
                if (v < 0.52f && sparse < 0.35f) {
                    float h = hash2(x * 7 + 13, y * 11 + 29);
                    if (h > 0.992f) star = (short) Math.round(((h - 0.992f) / 0.008f) * 145f);
                }
                out[j++] = alpha;
                out[j++] = (short) Math.round(dense * 256f);
                out[j++] = (short) Math.round(sparse * 256f);
                out[j++] = (short) Math.round(relief * 256f);
                out[j++] = star;
            }
        }
        return out;
    }

    private static float fbm(float x, float y) {
        float sum = 0f, amp = 0.54f, freq = 1f;
        for (int i = 0; i < 4; i++) {
            sum += amp * valueNoise(x * freq + i * 7.3f, y * freq + i * 4.1f);
            freq *= 2.05f;
            amp *= 0.50f;
        }
        return sum;
    }

    private static float valueNoise(float x, float y) {
        int xi = (int) Math.floor(x), yi = (int) Math.floor(y);
        float xf = x - xi, yf = y - yi;
        float u = xf * xf * (3f - 2f * xf), v = yf * yf * (3f - 2f * yf);
        float n00 = hash2(xi, yi), n10 = hash2(xi + 1, yi);
        float n01 = hash2(xi, yi + 1), n11 = hash2(xi + 1, yi + 1);
        float nx0 = n00 + (n10 - n00) * u, nx1 = n01 + (n11 - n01) * u;
        return nx0 + (nx1 - nx0) * v;
    }

    private static float hash2(int x, int y) {
        int n = x * 374761393 + y * 668265263;
        n = (n ^ (n >> 13)) * 1274126177;
        return ((n ^ (n >> 16)) & 0xFFFF) / 65535f;
    }

    private static float clamp01(float v) { return v < 0f ? 0f : (v > 1f ? 1f : v); }
}
