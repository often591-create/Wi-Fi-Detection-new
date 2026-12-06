package app.wifianalyzer.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;

/** Holds the current tab. A short sideways drag moves one tab, and the pages follow the finger. */
@SuppressLint("ViewConstructor")
final class SwipeHost extends FrameLayout {
    interface Pager {
        /** The view of the tab {@code step} places away, or null past either end. */
        View neighbour(int step);
        void move(int step);
    }

    private final Pager pager;
    private final int slop, commit, fling;
    private View active, other;
    private ValueAnimator anim;
    private VelocityTracker speed;
    private float downX, downY, startX;
    private boolean dragging, blocked;
    /** +1 when the other page sits to the right of the active one, -1 when to the left. */
    private int side;

    SwipeHost(Context c, Pager pager) {
        super(c);
        this.pager = pager;
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
        fling = ViewConfiguration.get(c).getScaledMinimumFlingVelocity() * 4;
        commit = Ui.dp(c, 32);
    }

    /** Shows {@code v}; {@code dir} is +1 to slide in from the right, -1 from the left, 0 for no animation. */
    void show(View v, int dir) {
        boolean dragged = v == other && anim == null;
        if (!dragged) settle();
        if (v == active) return;
        View old = active;
        if (!dragged) attach(v);
        active = v;
        other = old;
        if (old == null || dir == 0 || getWidth() == 0 || !isShown()) {
            v.setTranslationX(0);
            drop();
            return;
        }
        float from = dragged ? v.getTranslationX() : dir * getWidth();
        side = -dir;
        slide(from, 0);
    }

    private void attach(View v) {
        if (v.getParent() != null) ((ViewGroup) v.getParent()).removeView(v);
        addView(v, new LayoutParams(-1, -1));
    }

    private void drop() {
        if (other != null) {
            removeView(other);
            other.setTranslationX(0);
            other = null;
        }
    }

    private void place(float x) {
        if (active != null) active.setTranslationX(x);
        if (other != null) other.setTranslationX(x + side * getWidth());
    }

    private void slide(float from, float to) {
        int w = Math.max(1, getWidth());
        place(from);
        anim = ValueAnimator.ofFloat(from, to);
        anim.setDuration(120 + (long) (160 * Math.min(1f, Math.abs(to - from) / w)));
        anim.setInterpolator(new DecelerateInterpolator(1.6f));
        anim.addUpdateListener(a -> place((Float) a.getAnimatedValue()));
        anim.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator a) {
                anim = null;
                if (active != null) active.setTranslationX(0);
                drop();
            }
        });
        anim.start();
    }

    /** Jumps to the end of whatever is moving. */
    private void settle() {
        if (anim != null) anim.end();
        if (active != null) active.setTranslationX(0);
        drop();
    }

    /** True if something under the finger scrolls sideways itself. */
    private static boolean scrollsSideways(View v, float x, float y, int direction) {
        if (v.canScrollHorizontally(direction)) return true;
        if (!(v instanceof ViewGroup)) return false;
        ViewGroup g = (ViewGroup) v;
        for (int i = 0; i < g.getChildCount(); i++) {
            View c = g.getChildAt(i);
            float cx = x + g.getScrollX() - c.getLeft(), cy = y + g.getScrollY() - c.getTop();
            if (c.getVisibility() == VISIBLE && cx >= 0 && cy >= 0 && cx < c.getWidth() && cy < c.getHeight()
                    && scrollsSideways(c, cx, cy, direction)) return true;
        }
        return false;
    }

    private void track(MotionEvent e) {
        if (speed == null) speed = VelocityTracker.obtain();
        speed.addMovement(e);
    }

    private void release() {
        if (speed != null) speed.recycle();
        speed = null;
        dragging = false;
    }

    private boolean startsDrag(MotionEvent e) {
        float dx = e.getX() - downX, dy = e.getY() - downY;
        if (blocked || active == null || Math.abs(dx) <= slop || Math.abs(dx) <= Math.abs(dy) * 1.3f) return false;
        if (scrollsSideways(active, downX, downY, dx < 0 ? 1 : -1)) {
            blocked = true;
            return false;
        }
        settle();
        dragging = true;
        side = 0;
        startX = downX + Math.signum(dx) * slop;
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
        return true;
    }

    private void down(MotionEvent e) {
        release();
        downX = e.getX();
        downY = e.getY();
        blocked = false;
        track(e);
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                down(e);
                return false;
            case MotionEvent.ACTION_MOVE:
                track(e);
                return startsDrag(e);
            case MotionEvent.ACTION_POINTER_DOWN:
                blocked = true;
                return false;
            default:
                return false;
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                // Reached only when no child took the touch.
                return true;
            case MotionEvent.ACTION_MOVE:
                track(e);
                if (!dragging && !startsDrag(e)) return true;
                drag(e.getX() - startX);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (dragging) finishDrag(e);
                release();
                return true;
            default:
                return true;
        }
    }

    private void drag(float dx) {
        int want = dx < 0 ? 1 : -1;
        if (want != side) {
            drop();
            side = want;
            View n = pager.neighbour(want);
            if (n != null) {
                attach(n);
                other = n;
            }
        }
        // Past the first or last tab the page only gives a little.
        place(other == null ? dx / 4 : dx);
    }

    private void finishDrag(MotionEvent e) {
        if (active == null) return;
        speed.addMovement(e);
        speed.computeCurrentVelocity(1000);
        float x = active.getTranslationX(), v = speed.getXVelocity();
        boolean flung = Math.abs(v) > fling && Math.signum(v) == Math.signum(x);
        boolean reversed = Math.abs(v) > fling && Math.signum(v) == -Math.signum(x);
        if (e.getActionMasked() == MotionEvent.ACTION_UP && other != null && !reversed
                && (flung || Math.abs(x) > commit - slop)) {
            pager.move(side);
        } else {
            slide(x, 0);
        }
    }
}
