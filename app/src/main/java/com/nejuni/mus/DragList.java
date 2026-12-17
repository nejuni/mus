package com.nejuni.mus;

import android.content.Context;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.ListView;

/**
 * ListView with drag-to-reorder (right-hand grip strip) and optional horizontal swipe-to-remove.
 */
final class DragList extends ListView {
    interface Cb {
        void onMove(int from, int to);

        /** pos = item being dragged, or -1 when the drag ended. */
        void onDrag(int pos);
    }

    interface SwipeCb {
        boolean canSwipe(int pos);

        void onSwipeDismiss(int pos);
    }

    private Cb cb;
    private SwipeCb swipeCb;
    private int pos = -1;
    private int swipePos = -1;
    private boolean swiping;
    private View swipeView;
    private float lastY, downX, downY;
    private final int zone, edge, speed, touchSlop;
    private VelocityTracker vt;

    private final Runnable scroller = new Runnable() {
        @Override
        public void run() {
            if (pos < 0) return;
            if (lastY < edge) scrollListBy(-speed);
            else if (lastY > getHeight() - edge) scrollListBy(speed);
            step();
            postOnAnimation(this);
        }
    };

    DragList(Context c) {
        super(c);
        float d = c.getResources().getDisplayMetrics().density;
        zone = Math.round(44 * d);
        edge = Math.round(64 * d);
        speed = Math.round(10 * d);
        touchSlop = ViewConfiguration.get(c).getScaledTouchSlop();
    }

    void setCb(Cb c) {
        cb = c;
    }

    void setSwipeCb(SwipeCb s) {
        swipeCb = s;
    }

    private void step() {
        if (cb == null || pos < 0) return;
        int y = (int) Math.max(0, Math.min(lastY, getHeight() - 1));
        int t = pointToPosition(getWidth() / 2, y);
        if (t != INVALID_POSITION && t != pos) {
            int prev = pos;
            pos = t;
            cb.onMove(prev, t);
            cb.onDrag(pos);
        }
    }

    private void end() {
        removeCallbacks(scroller);
        pos = -1;
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
        if (cb != null) cb.onDrag(-1);
    }

    private void clearSwipeState() {
        swipePos = -1;
        swiping = false;
        swipeView = null;
        if (vt != null) {
            vt.recycle();
            vt = null;
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        int act = ev.getActionMasked();
        if (act == MotionEvent.ACTION_DOWN) {
            if (cb != null && ev.getX() > getWidth() - zone) {
                int p = pointToPosition((int) ev.getX(), (int) ev.getY());
                if (p != INVALID_POSITION) {
                    pos = p;
                    lastY = ev.getY();
                    cb.onDrag(pos);
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    postOnAnimation(scroller);
                    return true;
                }
            }
            if (swipeCb != null) {
                int p = pointToPosition((int) ev.getX(), (int) ev.getY());
                if (p != INVALID_POSITION && swipeCb.canSwipe(p)) {
                    swipePos = p;
                    swipeView = getChildAt(p - getFirstVisiblePosition());
                    downX = ev.getX();
                    downY = ev.getY();
                    swiping = false;
                    if (vt == null) vt = VelocityTracker.obtain();
                    vt.addMovement(ev);
                }
            }
        } else if (act == MotionEvent.ACTION_MOVE && swipePos >= 0 && swipeView != null) {
            float dx = ev.getX() - downX;
            float dy = ev.getY() - downY;
            if (!swiping && Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.35f) {
                swiping = true;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                MotionEvent cancel = MotionEvent.obtain(ev);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                super.onInterceptTouchEvent(cancel);
                cancel.recycle();
                return true;
            }
            if (Math.abs(dy) > touchSlop * 1.4f && !swiping) {
                clearSwipeState();
            }
        } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
            if (!swiping) clearSwipeState();
        }
        return pos >= 0 || swiping || super.onInterceptTouchEvent(ev);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (pos >= 0) {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    lastY = ev.getY();
                    postOnAnimation(scroller);
                    break;
                case MotionEvent.ACTION_MOVE:
                    lastY = ev.getY();
                    step();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    end();
                    break;
                default:
                    break;
            }
            return true;
        }
        if (swipeCb != null && swipePos >= 0 && swipeView != null) {
            if (vt != null) vt.addMovement(ev);
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_MOVE:
                    float dx = ev.getX() - downX;
                    float dy = ev.getY() - downY;
                    if (!swiping) {
                        if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.35f) {
                            swiping = true;
                            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                        } else if (Math.abs(dy) > touchSlop * 1.4f) {
                            clearSwipeState();
                            return super.onTouchEvent(ev);
                        }
                    }
                    if (swiping) {
                        int w = Math.max(1, getWidth());
                        swipeView.setTranslationX(dx);
                        swipeView.setAlpha(Math.max(0.18f, 1f - Math.abs(dx) / (w * 0.72f)));
                        return true;
                    }
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (swiping) {
                        final View targetView = swipeView;
                        final int dismissIdx = swipePos;
                        float dxEnd = ev.getX() - downX;
                        float vx = 0f;
                        if (vt != null) {
                            vt.computeCurrentVelocity(1000);
                            vx = vt.getXVelocity();
                        }
                        int w = Math.max(1, getWidth());
                        boolean dismiss = ev.getActionMasked() == MotionEvent.ACTION_UP
                                && (Math.abs(dxEnd) > w * 0.30f || Math.abs(vx) > 900f);
                        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                        clearSwipeState();
                        if (dismiss) {
                            float outX = (dxEnd == 0f ? vx : dxEnd) >= 0f ? w : -w;
                            targetView.animate().translationX(outX).alpha(0f).setDuration(150L)
                                    .withEndAction(new Runnable() {
                                        @Override
                                        public void run() {
                                            targetView.setTranslationX(0f);
                                            targetView.setAlpha(1f);
                                            if (swipeCb != null) swipeCb.onSwipeDismiss(dismissIdx);
                                        }
                                    }).start();
                        } else {
                            targetView.animate().translationX(0f).alpha(1f).setDuration(140L).start();
                        }
                        return true;
                    }
                    clearSwipeState();
                    break;
                default:
                    break;
            }
        }
        return super.onTouchEvent(ev);
    }
}
