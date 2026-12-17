package com.nejuni.mus;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

/**
 * Interactive thin rounded-capsule slider matching juni-font's ThinSlider visual in mus colors:
 * expands subtly while dragging, smooth touch/drag response, zero external dependencies.
 */
final class SeekCapsule extends View {
    interface Listener {
        void onChanged(float fraction, boolean fromUser);

        void onStartTracking();

        void onStopTracking(float fraction);
    }

    private final float d;
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private float value;
    private boolean dragging;
    private Listener listener;

    SeekCapsule(Context c, int activeColor, int trackColor) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
        fill.setColor(activeColor);
        track.setColor(trackColor);
    }

    void setListener(Listener l) {
        listener = l;
    }

    void setColors(int activeColor, int trackColor) {
        fill.setColor(activeColor);
        track.setColor(trackColor);
        invalidate();
    }

    void setValue(float v) {
        if (dragging) return;
        v = Math.max(0f, Math.min(1f, v));
        if (Math.abs(v - value) > 0.001f) {
            value = v;
            invalidate();
        }
    }

    boolean isDragging() {
        return dragging;
    }

    float currentValue() {
        return value;
    }

    private float fractionForX(float x) {
        float w = getWidth();
        if (w <= 0) return 0f;
        return Math.max(0f, Math.min(1f, x / w));
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (!isEnabled()) return false;
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                dragging = true;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                if (listener != null) listener.onStartTracking();
                value = fractionForX(ev.getX());
                if (listener != null) listener.onChanged(value, true);
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                value = fractionForX(ev.getX());
                if (listener != null) listener.onChanged(value, true);
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                value = fractionForX(ev.getX());
                dragging = false;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                if (listener != null) listener.onStopTracking(value);
                invalidate();
                return true;
        }
        return super.onTouchEvent(ev);
    }

    @Override
    protected void onDraw(Canvas cv) {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float barH = (dragging ? 9f : 5.5f) * d;
        float cy = h / 2f;
        float top = cy - barH / 2f;
        float bot = cy + barH / 2f;
        float rad = barH / 2f;
        rect.set(0f, top, w, bot);
        cv.drawRoundRect(rect, rad, rad, track);
        if (value > 0f) {
            float fw = Math.max(barH, w * value);
            rect.set(0f, top, Math.min(w, fw), bot);
            cv.drawRoundRect(rect, rad, rad, fill);
        }
    }
}
