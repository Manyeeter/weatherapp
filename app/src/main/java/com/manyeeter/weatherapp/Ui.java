package com.manyeeter.weatherapp;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Shared UI utilities: theme chrome, view builders, bottom sheets, and FLIP reorder animations. */
public final class Ui {

    private Ui() {}

    public static int dp(Context ctx, int value) {
        return Math.round(value * ctx.getResources().getDisplayMetrics().density);
    }

    public static float dpF(Context ctx, float value) {
        return value * ctx.getResources().getDisplayMetrics().density;
    }

    public static int withAlpha(int color, float alpha) {
        int a = Math.max(0, Math.min(255, Math.round(alpha * 255f)));
        return (color & 0x00FFFFFF) | (a << 24);
    }

    public static TextView label(Context ctx, CharSequence text, int color, float sp, boolean bold) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(color);
        tv.setTextSize(sp);
        if (bold) tv.setTypeface(null, Typeface.BOLD);
        return tv;
    }

    public static TextView singleLabel(Context ctx, CharSequence text, int color, float sp, boolean bold, int gravity) {
        TextView tv = label(ctx, text, color, sp, bold);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setGravity(gravity);
        return tv;
    }

    public static ImageView icon(Context ctx, int resId, int tintColor) {
        ImageView iv = new ImageView(ctx);
        if (resId != 0) iv.setImageResource(resId);
        iv.setImageTintList(ColorStateList.valueOf(tintColor));
        return iv;
    }

    public static LinearLayout.LayoutParams lp(int w, int h, float weight, int topPx, int endPx) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h, weight);
        p.topMargin = topPx;
        p.setMarginEnd(endPx);
        return p;
    }

    public static TextView badge(Context ctx, ThemeManager.Colors colors, int sizeDp,
                                 int marginPx, String contentDesc, View.OnClickListener onClick) {
        TextView b = label(ctx, ctx.getString(R.string.tab_remove), colors.onAccent, sizeDp <= 20 ? 10 : 11, true);
        b.setGravity(Gravity.CENTER);
        b.setBackgroundResource(R.drawable.badge_bg);
        if (contentDesc != null) b.setContentDescription(contentDesc);
        int sz = dp(ctx, sizeDp);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(sz, sz, Gravity.TOP | Gravity.END);
        if (marginPx > 0) blp.setMargins(marginPx, marginPx, marginPx, marginPx);
        b.setLayoutParams(blp);
        b.setOnClickListener(onClick);
        return b;
    }

    public static Button softBtn(Context ctx, ThemeManager.Colors colors,
                                 int textRes, int descRes, View.OnClickListener onClick) {
        Button b = new Button(ctx);
        b.setText(textRes);
        b.setTextColor(colors.accent);
        b.setTextSize(20);
        b.setAllCaps(false);
        b.setMinimumHeight(dp(ctx, 48));
        b.setMinHeight(dp(ctx, 48));
        b.setStateListAnimator(null);
        b.setBackgroundResource(R.drawable.soft_button_bg);
        b.setContentDescription(ctx.getString(descRes));
        b.setOnClickListener(onClick);
        return b;
    }

    public static TextView searchRow(Context ctx, ThemeManager.Colors colors,
                                     String text, View.OnClickListener onClick) {
        TextView tv = label(ctx, text, colors.text, 15, false);
        int padH = dp(ctx, 14), padV = dp(ctx, 12);
        tv.setPadding(padH, padV, padH, padV);
        tv.setBackgroundResource(R.drawable.row_ripple_bg);
        tv.setClickable(true);
        tv.setFocusable(true);
        tv.setOnClickListener(onClick);
        return tv;
    }

    public static GradientDrawable roundedRect(int fill, int radiusPx, int strokeColor, int strokePx) {
        GradientDrawable gd = new GradientDrawable();
        gd.setCornerRadius(radiusPx);
        gd.setColor(fill);
        if (strokePx > 0) gd.setStroke(strokePx, strokeColor);
        return gd;
    }

    public static GradientDrawable gradientRect(int top, int bottom, int radiusPx,
                                                int strokeColor, int strokePx) {
        GradientDrawable gd = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, bottom});
        gd.setCornerRadius(radiusPx);
        if (strokePx > 0) gd.setStroke(strokePx, strokeColor);
        return gd;
    }

    public static void applyWindowColors(Activity act, int bg, int bgDeep, boolean light) {
        Window window = act.getWindow();
        window.setStatusBarColor(bg);
        window.setNavigationBarColor(bgDeep);
        window.getDecorView().setSystemUiVisibility(light
                ? View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR : 0);
    }

    public static void hideKeyboard(View v) {
        if (v == null) return;
        InputMethodManager imm = (InputMethodManager) v.getContext()
                .getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
    }

    public static boolean isInsideAny(Collection<? extends View> views, MotionEvent ev) {
        Rect rect = new Rect();
        int x = (int) ev.getRawX(), y = (int) ev.getRawY();
        for (View v : views) {
            if (v == null || v.getVisibility() != View.VISIBLE) continue;
            v.getGlobalVisibleRect(rect);
            if (rect.contains(x, y)) return true;
        }
        return false;
    }

    public static Map<View, int[]> capturePositions(ViewGroup container) {
        List<View> views = new java.util.ArrayList<>(container.getChildCount());
        for (int i = 0; i < container.getChildCount(); i++) views.add(container.getChildAt(i));
        return capturePositions(views);
    }

    /** Captures settled window positions; cancels running moves so drags never fight each other. */
    public static Map<View, int[]> capturePositions(Collection<View> views) {
        Map<View, int[]> pos = new HashMap<>(views.size());
        int[] loc = new int[2];
        for (View v : views) {
            if (v == null) continue;
            v.animate().cancel();
            v.setTranslationX(0f);
            v.setTranslationY(0f);
            v.setScaleX(1f);
            v.setScaleY(1f);
            v.getLocationInWindow(loc);
            pos.put(v, new int[]{loc[0], loc[1]});
        }
        return pos;
    }

    /**
     * FLIP move animation for reordered tiles. Works for direct children and for
     * tiles that are nested inside rebuilt rows (minor detail tiles).
     */
    @SuppressWarnings("unchecked")
    public static void animateFlip(ViewGroup container, Map<View, int[]> prev) {
        if (prev == null || prev.isEmpty()) return;
        boolean pending = container.getTag() instanceof Map;
        container.setTag(prev);
        if (pending) return;
        container.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                ViewTreeObserver cur = container.getViewTreeObserver();
                if (cur.isAlive()) cur.removeOnPreDrawListener(this);
                Object tag = container.getTag();
                container.setTag(null);
                if (tag instanceof Map) animateFlipNow(container, (Map<View, int[]>) tag);
                return true;
            }
        });
    }

    private static void animateFlipNow(ViewGroup container, Map<View, int[]> prev) {
        int[] loc = new int[2];
        float density = container.getResources().getDisplayMetrics().density;
        PathInterpolator ease = new PathInterpolator(0.2f, 0f, 0f, 1f);
        for (View v : prev.keySet()) {
            if (v == null || v.getParent() == null) continue;
            int[] old = prev.get(v);
            if (old == null) continue;
            v.getLocationInWindow(loc);
            float dx = old[0] - loc[0], dy = old[1] - loc[1];
            if (dx == 0f && dy == 0f) continue;
            v.animate().cancel();
            v.setTranslationX(dx);
            v.setTranslationY(dy);
            v.setScaleX(0.98f);
            v.setScaleY(0.98f);
            float distDp = (float) (Math.hypot(dx, dy) / density);
            long dur = (long) Math.max(220f, Math.min(380f, 220f + distDp * 0.8f));
            v.animate().translationX(0f).translationY(0f)
                    .scaleX(1f).scaleY(1f)
                    .setDuration(dur)
                    .setInterpolator(ease)
                    .start();
        }
    }

    public static Dialog createBottomSheet(Context ctx, View content) {
        Dialog dialog = new Dialog(ctx);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(content);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT);
            w.setGravity(Gravity.BOTTOM);
            w.setWindowAnimations(R.style.BottomSheetAnim);
        }
        return dialog;
    }

    public static final class SheetViews {
        public final Dialog dialog;
        public final ScrollView scroll;
        public final LinearLayout list;
        SheetViews(Dialog dialog, ScrollView scroll, LinearLayout list) {
            this.dialog = dialog;
            this.scroll = scroll;
            this.list = list;
        }
    }

    /** Programmatic bottom sheet modal shell replacing dialog_add_detail.xml reflection inflation. */
    public static SheetViews createSheetShell(Context ctx, ThemeManager.Colors colors,
                                              CharSequence title, CharSequence hint) {
        FrameLayout root = new FrameLayout(ctx);
        int md = dp(ctx, 16), cardPad = dp(ctx, 18), sm = dp(ctx, 8);
        root.setPadding(md, md, md, md);

        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.card_bg);
        card.setPadding(cardPad, cardPad, cardPad, cardPad);
        root.addView(card, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));

        TextView titleTv = label(ctx, title, colors.text, 16, true);
        card.addView(titleTv, lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 0, 0, dp(ctx, 48)));

        TextView hintTv = label(ctx, hint, colors.muted, 12, false);
        card.addView(hintTv, lp(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 0, dp(ctx, 4), 0));

        ScrollView scroll = new ScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout list = new LinearLayout(ctx);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));
        card.addView(scroll, lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 0, sm, 0));

        Dialog dialog = createBottomSheet(ctx, root);
        TextView close = label(ctx, ctx.getString(R.string.tab_remove), colors.onAccent, 14, true);
        close.setGravity(Gravity.CENTER);
        close.setBackgroundResource(R.drawable.badge_bg);
        close.setContentDescription(ctx.getString(R.string.details_close_desc));
        close.setOnClickListener(v -> dialog.dismiss());
        int bSz = dp(ctx, 28);
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(bSz, bSz, Gravity.TOP | Gravity.END);
        clp.setMargins(sm, sm, sm, sm);
        root.addView(close, clp);

        return new SheetViews(dialog, scroll, list);
    }

    public static void addDetailRow(LinearLayout parent, ThemeManager.Colors colors,
                                    String key, String value) {
        Context ctx = parent.getContext();
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int pv = dp(ctx, 6);
        row.setPadding(0, pv, 0, pv);
        row.addView(singleLabel(ctx, key, colors.text, 15, false, Gravity.START),
                lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f, 0, 0));
        row.addView(singleLabel(ctx, value, colors.text, 14, false, Gravity.END));
        parent.addView(row);
    }

    public static final class SheetItem {
        public final String id, label;
        public final int iconRes;
        public SheetItem(String id, String label, int iconRes) {
            this.id = id;
            this.label = label;
            this.iconRes = iconRes;
        }
    }

    public interface SheetProvider { List<SheetItem> hiddenItems(); }
    public interface SheetListener { void onPick(SheetItem item); }

    /** Shared add-item bottom sheet used for main cards, detail tiles, and map layers. */
    public static void showAddSheet(Context ctx, ThemeManager.Colors colors,
                                    int titleRes, int hintRes, int emptyRes,
                                    SheetProvider provider, SheetListener onPick) {
        SheetViews sv = createSheetShell(ctx, colors, ctx.getString(titleRes), ctx.getString(hintRes));
        int pad = dp(ctx, 12), gap = dp(ctx, 8), iconSz = dp(ctx, 20), rowH = dp(ctx, 48);

        Runnable[] refill = new Runnable[1];
        refill[0] = () -> {
            sv.list.removeAllViews();
            List<SheetItem> hidden = provider.hiddenItems();
            if (hidden.isEmpty()) {
                TextView tv = label(ctx, ctx.getString(emptyRes), colors.textSoft, 14, false);
                tv.setPadding(0, pad, 0, pad);
                sv.list.addView(tv);
                sv.scroll.getLayoutParams().height = LinearLayout.LayoutParams.WRAP_CONTENT;
                return;
            }
            sv.scroll.getLayoutParams().height = hidden.size() > 6
                    ? (rowH + gap) * 6 : LinearLayout.LayoutParams.WRAP_CONTENT;
            sv.scroll.requestLayout();

            for (SheetItem item : hidden) {
                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setBackgroundResource(R.drawable.tile_bg);
                row.setPadding(pad, dp(ctx, 10), pad, dp(ctx, 10));
                row.setLayoutParams(lp(LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 0, gap, 0));

                row.addView(icon(ctx, item.iconRes, colors.accent), lp(iconSz, iconSz, 0, 0, pad));
                row.addView(label(ctx, item.label, colors.text, 15, false),
                        lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f, 0, 0));
                TextView plus = label(ctx, ctx.getString(R.string.details_add), colors.accent, 20, false);
                plus.setPadding(dp(ctx, 8), 0, dp(ctx, 4), 0);
                row.addView(plus);

                row.setOnClickListener(v -> {
                    onPick.onPick(item);
                    refill[0].run();
                });
                sv.list.addView(row);
            }
        };
        refill[0].run();
        sv.dialog.show();
    }
}
