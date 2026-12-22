package com.manyeeter.weatherapp;

import android.animation.ValueAnimator;
import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;
import android.widget.HorizontalScrollView;

/**
 * Small horizontal pager with drag-to-swipe and snap animation. Keeps one child per
 * saved-location tab. Horizontal scrollers inside a page (the hourly strip) keep their
 * own horizontal gestures.
 */
public class SwipePager extends ViewGroup {

    public interface OnPageChangedListener {
        void onPageChanged(int index);
    }

    private OnPageChangedListener listener;
    private final int touchSlop;
    private final int minFlingVelocity;

    private float downX;
    private float downY;
    private int startScrollX;
    private boolean dragging;
    private boolean ignoreGesture;
    private int activePointerId = -1;
    private VelocityTracker velocityTracker;
    private ValueAnimator animator;
    private int currentItem = 0;
    private static final PathInterpolator SNAP_CURVE =
            new PathInterpolator(0f, 0f, 0.2f, 1f);

    public SwipePager(Context context) {
        this(context, null);
    }

    public SwipePager(Context context, AttributeSet attrs) {
        super(context, attrs);
        ViewConfiguration vc = ViewConfiguration.get(context);
        touchSlop = vc.getScaledTouchSlop();
        minFlingVelocity = Math.max(400, vc.getScaledMinimumFlingVelocity() * 4);
    }

    public void setOnPageChangedListener(OnPageChangedListener l) {
        listener = l;
    }

    public int getCurrentItem() {
        return currentItem;
    }

    public int getPageCount() {
        return getChildCount();
    }

    public void clearPages() {
        cancelAnimation();
        currentItem = 0;
        removeAllViews();
        scrollTo(0, 0);
    }

    public void setCurrentItem(int index, boolean animate) {
        if (getChildCount() == 0) return;
        index = Math.max(0, Math.min(index, getChildCount() - 1));
        int old = currentItem;
        currentItem = index;
        if (getWidth() == 0) {
            requestLayout();
        } else if (animate) {
            animateScrollTo(index * getWidth(), 0f);
        } else {
            cancelAnimation();
            scrollTo(index * getWidth(), 0);
        }
        if (old != index && listener != null) listener.onPageChanged(index);
    }

    private void cancelAnimation() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
    }

    private void animateScrollTo(int targetX, float velocityX) {
        cancelAnimation();
        final int startX = getScrollX();
        if (startX == targetX) return;
        int width = Math.max(1, getWidth());
        int distance = Math.abs(targetX - startX);
        float fraction = Math.min(1f, distance / (float) width);
        int duration = Math.round(170 + 150 * fraction);
        // A faster flick settles faster, so the motion matches the finger speed.
        float speed = Math.abs(velocityX);
        if (speed > 1f) {
            int bySpeed = Math.round(distance / speed * 1000f);
            duration = Math.min(duration, Math.max(140, bySpeed));
        }
        animator = ValueAnimator.ofInt(startX, targetX);
        animator.setDuration(duration);
        animator.setInterpolator(SNAP_CURVE);
        animator.addUpdateListener(a -> scrollTo((int) a.getAnimatedValue(), 0));
        animator.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                if (animator == animation) animator = null;
            }
        });
        animator.start();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        int width = getMeasuredWidth();
        int height = getMeasuredHeight();
        for (int i = 0; i < getChildCount(); i++) {
            getChildAt(i).measure(
                    MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
        }
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int width = getWidth();
        int height = getHeight();
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            child.layout(i * width, 0, (i + 1) * width, height);
        }
        boolean settling = animator != null && animator.isRunning();
        if (!dragging && !settling) {
            int max = Math.max(0, width * (getChildCount() - 1));
            int desired = Math.min(currentItem * width, max);
            if (getScrollX() != desired) scrollTo(desired, 0);
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            if (animator != null && animator.isRunning()) {
                // Let the snap finish instead of jumping to the page.
                resetTracking();
                ignoreGesture = true;
                return false;
            }
            resetTracking();
            downX = ev.getX();
            downY = ev.getY();
            activePointerId = ev.getPointerId(0);
            ignoreGesture = getChildCount() <= 1 || isInsideHorizontalScroller(ev.getX(), ev.getY());
            return false;
        }
        if (getChildCount() <= 1 || ignoreGesture) return false;
        if (action == MotionEvent.ACTION_MOVE) {
            return tryStartDrag(ev);
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            resetTracking();
        }
        return false;
    }

    private boolean tryStartDrag(MotionEvent ev) {
        if (activePointerId == -1) return false;
        int idx = ev.findPointerIndex(activePointerId);
        if (idx < 0) return false;
        float x = ev.getX(idx);
        float y = ev.getY(idx);
        float dx = x - downX;
        float dy = y - downY;
        if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.4f) {
            dragging = true;
            startScrollX = getScrollX();
            initVelocityTracker();
            velocityTracker.addMovement(ev);
            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
            return true;
        }
        return false;
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            if (animator != null && animator.isRunning()) {
                ignoreGesture = true;
                return false;
            }
            resetTracking();
            downX = ev.getX();
            downY = ev.getY();
            activePointerId = ev.getPointerId(0);
            startScrollX = getScrollX();
            ignoreGesture = getChildCount() <= 1 || isInsideHorizontalScroller(ev.getX(), ev.getY());
            return !ignoreGesture;
        }
        if (ignoreGesture) return false;
        initVelocityTracker();
        velocityTracker.addMovement(ev);

        switch (action) {
            case MotionEvent.ACTION_MOVE: {
                int idx = ev.findPointerIndex(activePointerId);
                if (idx < 0) return false;
                if (!dragging) {
                    if (!tryStartDrag(ev)) return true;
                }
                float dx = ev.getX(idx) - downX;
                int raw = (int) (startScrollX - dx);
                int max = Math.max(0, getWidth() * (getChildCount() - 1));
                scrollTo(Math.max(0, Math.min(max, raw)), 0);
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                if (dragging) {
                    int idx = ev.findPointerIndex(activePointerId);
                    float dx = idx >= 0 ? ev.getX(idx) - downX : 0;
                    float vx = velocityTracker != null
                            ? velocityTracker.getXVelocity(activePointerId) : 0;
                    int width = Math.max(1, getWidth());
                    int target = currentItem;
                    if (dx < 0 && (Math.abs(dx) > width * 0.18f || vx < -minFlingVelocity)) {
                        target = currentItem + 1;
                    } else if (dx > 0 && (Math.abs(dx) > width * 0.18f || vx > minFlingVelocity)) {
                        target = currentItem - 1;
                    }
                    target = Math.max(0, Math.min(target, getChildCount() - 1));
                    dragging = false;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                    int old = currentItem;
                    currentItem = target;
                    if (old != target && listener != null) listener.onPageChanged(target);
                    animateScrollTo(target * width, vx);
                }
                resetTracking();
                return true;
            }
            default:
                return true;
        }
    }

    private void resetTracking() {
        dragging = false;
        activePointerId = -1;
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
    }

    private void initVelocityTracker() {
        if (velocityTracker == null) {
            velocityTracker = VelocityTracker.obtain();
        }
    }

    /**
     * True if the touch point lands inside a horizontally scrollable view on the current
     * page (for example the hourly forecast strip).
     */
    private boolean isInsideHorizontalScroller(float x, float y) {
        int scrollX = getScrollX();
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            int left = child.getLeft() - scrollX;
            int right = child.getRight() - scrollX;
            if (x >= left && x < right && y >= child.getTop() && y < child.getBottom()) {
                float cx = x - left;
                float cy = y - child.getTop();
                return containsHorizontalScroller(child, cx, cy);
            }
        }
        return false;
    }

    private boolean containsHorizontalScroller(View view, float x, float y) {
        if (view instanceof HorizontalScrollView) return true;
        if (!(view instanceof ViewGroup)) return false;
        ViewGroup group = (ViewGroup) view;
        for (int i = group.getChildCount() - 1; i >= 0; i--) {
            View child = group.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE) continue;
            float cx = x + group.getScrollX() - child.getLeft();
            float cy = y + group.getScrollY() - child.getTop();
            if (cx >= 0 && cx < child.getWidth() && cy >= 0 && cy < child.getHeight()) {
                if (containsHorizontalScroller(child, cx, cy)) return true;
            }
        }
        return false;
    }
}
