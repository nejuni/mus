package com.nejuni.mus;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.widget.OverScroller;

import java.util.ArrayList;
import java.util.List;

/**
 * Low-RAM synced & unsynced lyrics surface inspired by juni-font:
 * - Large bold focused line with distance-based dimming for inactive lines.
 * - Instrumental gap animated dots, duet right-alignment, RTL detection.
 * - Smooth spring-like auto-follow paused while scrolling manually, plus tap-to-seek on any synced line.
 */
final class LyricsView extends View {
    interface SeekListener {
        void onSeekToLine(long timeMs);
    }

    private static final long BROWSE_HOLD_MS = 2800L;

    private final float d;
    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint emptyPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final OverScroller scroller;
    private final GestureDetector detector;
    private VelocityTracker velocity;

    private Lyrics.Result data = Lyrics.Result.EMPTY;
    private long posMs;
    private boolean playing;
    private SeekListener seekListener;

    private final ArrayList<StaticLayout> layouts = new ArrayList<>();
    private final ArrayList<Integer> ys = new ArrayList<>();
    private final ArrayList<Integer> heights = new ArrayList<>();
    private int totalH;
    private int measuredW;
    private float scrollY;
    private float targetScrollY;
    private int lastActiveIdx = -2;
    private boolean autoFollow = true;
    private long browseUntilElapsed;
    private boolean dragging;
    private float lastTouchY;

    LyricsView(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        textPaint.setTextSize(24f * c.getResources().getDisplayMetrics().scaledDensity);
        textPaint.setColor(Color.WHITE);
        emptyPaint.setTextSize(15f * c.getResources().getDisplayMetrics().scaledDensity);
        emptyPaint.setColor(MainActivity.DIM);
        emptyPaint.setTextAlign(Paint.Align.CENTER);
        dotPaint.setColor(Color.WHITE);
        scroller = new OverScroller(c);
        setVerticalFadingEdgeEnabled(true);
        setFadingEdgeLength(Math.round(40 * d));

        detector = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onSingleTapUp(MotionEvent e) {
                if (!data.synced || data.lines.isEmpty() || seekListener == null) return false;
                float hitY = e.getY() + scrollY;
                for (int i = 0; i < data.lines.size(); i++) {
                    int top = ys.get(i);
                    int bot = top + heights.get(i);
                    if (hitY >= top - 8 * d && hitY <= bot + 8 * d) {
                        Lyrics.Line line = data.lines.get(i);
                        autoFollow = true;
                        browseUntilElapsed = 0L;
                        lastActiveIdx = -2;
                        seekListener.onSeekToLine(line.timeMs);
                        invalidate();
                        return true;
                    }
                }
                return false;
            }
        });
    }

    void setSeekListener(SeekListener l) {
        seekListener = l;
    }

    void setLyrics(Lyrics.Result res) {
        Lyrics.Result next = res == null ? Lyrics.Result.EMPTY : res;
        if (next == data) return;
        data = next;
        lastActiveIdx = -2;
        scrollY = 0f;
        targetScrollY = 0f;
        autoFollow = true;
        browseUntilElapsed = 0L;
        rebuildLayouts();
        invalidate();
    }

    void updatePlayback(long positionMs, boolean isPlaying) {
        this.posMs = Math.max(0L, positionMs);
        this.playing = isPlaying;
        if (data.synced) {
            int idx = Lyrics.activeIndex(data, this.posMs);
            if (idx != lastActiveIdx) {
                lastActiveIdx = idx;
                if (autoFollow && idx >= 0 && idx < ys.size()) {
                    targetScrollY = focusYFor(idx);
                }
                invalidate();
            } else if (isPlaying && idx >= 0 && idx < data.lines.size()
                    && (data.lines.get(idx).isGap || data.wordSynced)) {
                invalidate();
            }
        }
    }

    private float focusYFor(int idx) {
        int h = getHeight();
        if (h <= 0 || idx < 0 || idx >= ys.size()) return 0f;
        float desired = ys.get(idx) - h * 0.34f + heights.get(idx) * 0.5f;
        return clampScroll(desired);
    }

    private float clampScroll(float v) {
        int max = Math.max(0, totalH - getHeight());
        return Math.max(0f, Math.min(max, v));
    }

    private void rebuildLayouts() {
        layouts.clear();
        ys.clear();
        heights.clear();
        totalH = 0;
        int w = getWidth();
        if (w <= 0 || data.lines.isEmpty()) return;
        measuredW = w;
        int padX = Math.round(24 * d);
        int textW = Math.max(Math.round(80 * d), w - padX * 2);
        int topPad = Math.round(getHeight() > 0 ? Math.min(120 * d, getHeight() * 0.22f) : 48 * d);
        int gapPad = Math.round(20 * d);
        int y = topPad;

        for (int i = 0; i < data.lines.size(); i++) {
            Lyrics.Line line = data.lines.get(i);
            int lh;
            StaticLayout sl = null;
            if (line.isGap) {
                lh = Math.round(32 * d);
            } else {
                Layout.Alignment align = (line.rightAligned ^ line.rtl)
                        ? Layout.Alignment.ALIGN_OPPOSITE : Layout.Alignment.ALIGN_NORMAL;
                sl = StaticLayout.Builder.obtain(line.text, 0, line.text.length(), textPaint, textW)
                        .setAlignment(align)
                        .setLineSpacing(2f * d, 1.08f)
                        .build();
                lh = sl.getHeight();
            }
            layouts.add(sl);
            ys.add(y);
            heights.add(lh);
            y += lh + gapPad;
        }
        int bottomPad = Math.round(getHeight() > 0 ? Math.max(80 * d, getHeight() * 0.45f) : 120 * d);
        totalH = y + bottomPad;
        if (data.synced) {
            int idx = Lyrics.activeIndex(data, posMs);
            if (idx >= 0) {
                targetScrollY = focusYFor(idx);
                scrollY = targetScrollY;
            }
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w != measuredW || h != oldh) rebuildLayouts();
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (data.lines.isEmpty()) return super.onTouchEvent(ev);
        detector.onTouchEvent(ev);
        if (velocity == null) velocity = VelocityTracker.obtain();
        velocity.addMovement(ev);

        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (!scroller.isFinished()) scroller.abortAnimation();
                dragging = true;
                autoFollow = false;
                browseUntilElapsed = SystemClock.elapsedRealtime() + BROWSE_HOLD_MS;
                lastTouchY = ev.getY();
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            case MotionEvent.ACTION_MOVE:
                float dy = lastTouchY - ev.getY();
                lastTouchY = ev.getY();
                scrollY = clampScroll(scrollY + dy);
                targetScrollY = scrollY;
                browseUntilElapsed = SystemClock.elapsedRealtime() + BROWSE_HOLD_MS;
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                velocity.computeCurrentVelocity(1000);
                int vy = (int) -velocity.getYVelocity();
                velocity.recycle();
                velocity = null;
                int max = Math.max(0, totalH - getHeight());
                scroller.fling(0, Math.round(scrollY), 0, vy, 0, 0, 0, max);
                browseUntilElapsed = SystemClock.elapsedRealtime() + BROWSE_HOLD_MS;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                postInvalidateOnAnimation();
                return true;
        }
        return true;
    }

    @Override
    protected void onDraw(Canvas cv) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        if (data.lines.isEmpty()) {
            String msg = "No embedded or .lrc lyrics for this track";
            float y = h * 0.44f - (emptyPaint.descent() + emptyPaint.ascent()) / 2f;
            cv.drawText(msg, w / 2f, y, emptyPaint);
            return;
        }

        boolean needsMoreFrames = false;
        if (!dragging) {
            if (!scroller.isFinished() && scroller.computeScrollOffset()) {
                scrollY = clampScroll(scroller.getCurrY());
                targetScrollY = scrollY;
                needsMoreFrames = true;
            } else if (data.synced) {
                if (!autoFollow && SystemClock.elapsedRealtime() >= browseUntilElapsed) {
                    autoFollow = true;
                    int idx = Lyrics.activeIndex(data, posMs);
                    if (idx >= 0) targetScrollY = focusYFor(idx);
                }
                if (autoFollow) {
                    float diff = targetScrollY - scrollY;
                    if (Math.abs(diff) > 0.7f) {
                        scrollY += diff * 0.18f;
                        needsMoreFrames = true;
                    } else if (scrollY != targetScrollY) {
                        scrollY = targetScrollY;
                    }
                } else {
                    needsMoreFrames = true;
                }
            }
        }

        int padX = Math.round(24 * d);
        int activeIdx = data.synced ? Lyrics.activeIndex(data, posMs) : -1;
        boolean browsing = !autoFollow;

        cv.save();
        cv.translate(padX, -scrollY);
        for (int i = 0; i < data.lines.size(); i++) {
            int top = ys.get(i);
            int lh = heights.get(i);
            if (top + lh < scrollY - 24 * d) continue;
            if (top > scrollY + h + 24 * d) break;

            Lyrics.Line line = data.lines.get(i);
            float alpha;
            if (!data.synced) {
                alpha = 0.88f;
            } else if (browsing) {
                alpha = (i == activeIdx) ? 1f : 0.56f;
            } else if (i == activeIdx) {
                alpha = 1f;
            } else {
                int dist = Math.abs(i - (activeIdx < 0 ? 0 : activeIdx));
                alpha = dist == 1 ? 0.36f : (dist == 2 ? 0.24f : 0.16f);
            }

            if (line.isGap) {
                if (i == activeIdx) {
                    long span = Math.max(1000L, line.endMs - line.timeMs);
                    float prog = Math.max(0f, Math.min(1f, (posMs - line.timeMs) / (float) span));
                    float cy = top + lh / 2f;
                    float dotR = 4f * d;
                    float gap = 14f * d;
                    float startX = line.rightAligned ? (w - padX * 2 - gap * 2 - 4 * d) : (dotR + 2 * d);
                    for (int k = 0; k < 3; k++) {
                        float t = Math.max(0f, Math.min(1f, prog * 3f - k));
                        dotPaint.setAlpha(Math.round((0.25f + 0.70f * t) * 255));
                        float r = dotR * (0.85f + 0.25f * t);
                        cv.drawCircle(startX + k * gap, cy, r, dotPaint);
                    }
                    if (playing) needsMoreFrames = true;
                }
                continue;
            }

            StaticLayout sl = layouts.get(i);
            if (sl == null) continue;
            cv.save();
            cv.translate(0f, top);
            if (data.synced && i == activeIdx && !line.words.isEmpty()) {
                // Draw base dimmed active line then lit progress overlay
                textPaint.setColor(0x88FFFFFF);
                sl.draw(cv);
                float lineProg = wordProgress(line, posMs);
                textPaint.setColor(Color.WHITE);
                cv.save();
                int clipW = Math.round(sl.getWidth() * lineProg);
                if (line.rtl) {
                    cv.clipRect(sl.getWidth() - clipW, 0, sl.getWidth(), sl.getHeight());
                } else {
                    cv.clipRect(0, 0, clipW, sl.getHeight());
                }
                sl.draw(cv);
                cv.restore();
                if (playing) needsMoreFrames = true;
            } else {
                int a = Math.round(alpha * 255f);
                textPaint.setColor(Color.argb(a, 255, 255, 255));
                sl.draw(cv);
            }
            cv.restore();
        }
        cv.restore();

        if (needsMoreFrames) postInvalidateOnAnimation();
    }

    private static float wordProgress(Lyrics.Line line, long now) {
        if (line.words.isEmpty()) return 1f;
        int totalChars = 0;
        for (Lyrics.Word w : line.words) totalChars += w.text.length();
        if (totalChars <= 0) return 1f;
        float lit = 0f;
        for (Lyrics.Word w : line.words) {
            if (now >= w.endMs) {
                lit += w.text.length();
            } else if (now > w.startMs) {
                float p = (now - w.startMs) / (float) Math.max(1L, w.endMs - w.startMs);
                lit += w.text.length() * p;
            }
        }
        return Math.max(0f, Math.min(1f, lit / totalChars));
    }

    @Override
    protected float getTopFadingEdgeStrength() {
        return scrollY > 1f ? 1f : 0f;
    }

    @Override
    protected float getBottomFadingEdgeStrength() {
        return scrollY < Math.max(0, totalH - getHeight()) - 1f ? 1f : 0f;
    }
}
