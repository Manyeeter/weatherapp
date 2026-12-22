package com.manyeeter.weatherapp;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Pull-down-to-refresh page container. Dragging down while the page is scrolled to
 * the top reveals an indicator; releasing past the threshold triggers a refresh.
 */
public class PullRefreshLayout extends FrameLayout {

    public interface OnRefreshListener {
        void onRefresh();
    }

    private static final int MAX_PULL_DP = 120;
    private static final int THRESHOLD_DP = 64;

    private ScrollView scroll;
    private TextView indicator;
    private OnRefreshListener listener;
    private final int touchSlop;
    private final int maxPull;
    private final int threshold;
    private int colorTextSoft;
    private int colorAccent;

    private float startY;
    private float startX;
    private boolean dragging;
    private boolean refreshing;
    private float pull;
    private ValueAnimator animator;
    private boolean indicatorVisible;
    private boolean indicatorArmed;
    private static final PathInterpolator PULL_CURVE =
            new PathInterpolator(0.2f, 0f, 0f, 1f);

    public PullRefreshLayout(Context context) {
        this(context, null);
    }

    public PullRefreshLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
        ViewConfiguration vc = ViewConfiguration.get(context);
        touchSlop = vc.getScaledTouchSlop();
        float density = getResources().getDisplayMetrics().density;
        maxPull = Math.round(MAX_PULL_DP * density);
        threshold = Math.round(THRESHOLD_DP * density);
    }

    public void setOnRefreshListener(OnRefreshListener l) {
        listener = l;
    }

    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();
        bindViews(findViewById(R.id.pageScroll), findViewById(R.id.pullIndicator),
                ThemeManager.colors(getContext()));
    }

    public void bindViews(ScrollView scrollView, TextView indicatorView, ThemeManager.Colors c) {
        scroll = scrollView;
        indicator = indicatorView;
        colorTextSoft = c.textSoft;
        colorAccent = c.accent;
        if (indicator != null) {
            indicator.setVisibility(View.INVISIBLE);
            indicator.setTextColor(colorTextSoft);
        }
    }

    public boolean isRefreshing() {
        return refreshing;
    }

    /** Ends the refreshing state and retracts the indicator. */
    public void finishRefresh() {
        if (!refreshing) return;
        refreshing = false;
        animatePullTo(0f, true);
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            cancelAnimator();
            startY = ev.getY();
            startX = ev.getX();
            dragging = false;
            return false;
        }
        if (action == MotionEvent.ACTION_MOVE && !refreshing && !dragging && scroll != null) {
            float dy = ev.getY() - startY;
            float dx = ev.getX() - startX;
            if (scroll.getScrollY() <= 0 && dy > touchSlop && dy > Math.abs(dx) * 1.4f) {
                dragging = true;
                startY = ev.getY();
                startX = ev.getX();
                pull = 0f;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            startY = ev.getY();
            startX = ev.getX();
            cancelAnimator();
            return true;
        }
        if (action == MotionEvent.ACTION_MOVE) {
            if (!dragging) return true;
            float dy = Math.max(0f, ev.getY() - startY);
            // Resistance: the more you pull, the slower the page moves.
            pull = maxPull * (1f - (float) Math.exp(-dy / (maxPull * 1.2f)));
            updateIndicator();
            return true;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
            if (dragging) {
                dragging = false;
                if (action == MotionEvent.ACTION_UP && pull >= threshold && listener != null) {
                    refreshing = true;
                    if (indicator != null) {
                        indicator.setText(R.string.refreshing);
                        indicator.setTextColor(colorAccent);
                    }
                    animatePullTo(threshold, false);
                    listener.onRefresh();
                } else if (!refreshing && pull > 0f) {
                    animatePullTo(0f, true);
                }
            }
            return true;
        }
        return super.onTouchEvent(ev);
    }

    private void updateIndicator() {
        if (scroll != null) scroll.setTranslationY(pull);
        if (indicator == null) return;
        boolean visible = pull > 0f || refreshing;
        // Only touch layout-affecting state when it changes, so each drag frame stays cheap.
        if (visible != indicatorVisible) {
            indicatorVisible = visible;
            indicator.setVisibility(visible ? View.VISIBLE : View.INVISIBLE);
        }
        int h = indicator.getHeight();
        if (h <= 0) h = Math.round(24 * getResources().getDisplayMetrics().density);
        indicator.setTranslationY(Math.max(0f, (pull - h) * 0.5f));
        indicator.setAlpha(Math.min(1f, pull / Math.max(1f, h * 0.6f)));
        if (!refreshing) {
            boolean armed = pull >= threshold;
            if (armed != indicatorArmed) {
                indicatorArmed = armed;
                indicator.setText(armed
                        ? R.string.release_to_refresh : R.string.pull_to_refresh);
                indicator.setTextColor(colorTextSoft);
            }
        }
    }

    private void animatePullTo(final float target, final boolean reset) {
        cancelAnimator();
        final float from = pull;
        if (from == target) {
            pull = target;
            updateIndicator();
            if (reset) resetContent();
            return;
        }
        animator = ValueAnimator.ofFloat(from, target);
        animator.setDuration(200);
        animator.setInterpolator(PULL_CURVE);
        animator.addUpdateListener(a -> {
            pull = (float) a.getAnimatedValue();
            updateIndicator();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                animator = null;
                if (reset) resetContent();
            }
        });
        animator.start();
    }

    private void cancelAnimator() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
    }

    private void resetContent() {
        pull = 0f;
        indicatorVisible = false;
        indicatorArmed = false;
        if (scroll != null) scroll.setTranslationY(0f);
        if (indicator != null) {
            indicator.setVisibility(View.INVISIBLE);
            indicator.setAlpha(0f);
            indicator.setTranslationY(0f);
            indicator.setText(R.string.pull_to_refresh);
            indicator.setTextColor(colorTextSoft);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelAnimator();
        super.onDetachedFromWindow();
    }
}
