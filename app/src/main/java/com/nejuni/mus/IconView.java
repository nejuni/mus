package com.nejuni.mus;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.CornerPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.OvalShape;
import android.view.View;

/** Minimal thin-line icon button matching the mus stroke aesthetic. */
final class IconView extends View {
    static int ICON = 0xFFBDBDBD;
    static final int FOLDER = 0, PREV = 1, NEXT = 2, STOP = 3, BACK = 4, CLOSE = 5, DRAG = 6,
            PLAY = 7, PAUSE = 8, SHUFFLE = 9, REPEAT = 10, REPEAT_ONE = 11,
            LYRICS = 12, SLEEP = 13, VOL_LOW = 14, VOL_HIGH = 15, QUEUE = 16, PLUS = 17, CHECK = 18,
            HEART = 19, HEART_FILLED = 20, INFO = 21, PLAYLIST_ADD = 22, EQ = 23,
            SETTINGS = 24, MORE = 25,
            SEARCH = 26, ALBUM = 27, ARTIST = 28, SONG = 29, PLAYLIST = 30, PLAYER = 31,
            STAR = 32, STAR_FILLED = 33, HISTORY = 34;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint txtP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rf = new RectF();
    private int type;
    private final float d;
    private float scale = 1f;
    private int color = ICON;

    IconView(Context c, String description, int type) {
        super(c);
        this.type = type;
        d = c.getResources().getDisplayMetrics().density;
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.8f * d);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setColor(color);
        fillP.setStyle(Paint.Style.FILL);
        fillP.setColor(color);
        txtP.setTextAlign(Paint.Align.CENTER);
        txtP.setFakeBoldText(true);
        txtP.setColor(color);
        setClickable(true);
        setContentDescription(description);
        setBackground(ripple());
    }

    IconView setType(int t) {
        if (this.type != t) {
            this.type = t;
            invalidate();
        }
        return this;
    }

    IconView setScale(float s) {
        scale = s;
        invalidate();
        return this;
    }

    IconView setColor(int c) {
        if (this.color != c) {
            this.color = c;
            p.setColor(c);
            fillP.setColor(c);
            txtP.setColor(c);
            invalidate();
        }
        return this;
    }

    /** Pure decoration (e.g. a drag grip or speaker icon): no ripple, no click handling. */
    IconView decorative() {
        setClickable(false);
        setBackground(null);
        return this;
    }

    static RippleDrawable ripple() {
        return new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), null, new ShapeDrawable(new OvalShape()));
    }

    @Override
    protected void onDraw(Canvas cv) {
        float u = d * scale; // 1 unit = 1dp on a 24 unit grid
        float ox = (getWidth() - 24 * u) / 2f, oy = (getHeight() - 24 * u) / 2f;
        p.setStrokeWidth(1.8f * u);
        p.setPathEffect(new CornerPathEffect(1.8f * u));
        Path a = path;
        a.reset();
        switch (type) {
            case FOLDER:
                a.moveTo(ox + 3 * u, oy + 6 * u);
                a.lineTo(ox + 9.5f * u, oy + 6 * u);
                a.lineTo(ox + 11.5f * u, oy + 8.5f * u);
                a.lineTo(ox + 21 * u, oy + 8.5f * u);
                a.lineTo(ox + 21 * u, oy + 19 * u);
                a.lineTo(ox + 3 * u, oy + 19 * u);
                a.close();
                cv.drawPath(a, p);
                break;
            case PREV:
                a.moveTo(ox + 6 * u, oy + 6 * u);
                a.lineTo(ox + 6 * u, oy + 18 * u);
                a.moveTo(ox + 18 * u, oy + 6 * u);
                a.lineTo(ox + 9 * u, oy + 12 * u);
                a.lineTo(ox + 18 * u, oy + 18 * u);
                a.close();
                cv.drawPath(a, p);
                break;
            case NEXT:
                a.moveTo(ox + 18 * u, oy + 6 * u);
                a.lineTo(ox + 18 * u, oy + 18 * u);
                a.moveTo(ox + 6 * u, oy + 6 * u);
                a.lineTo(ox + 15 * u, oy + 12 * u);
                a.lineTo(ox + 6 * u, oy + 18 * u);
                a.close();
                cv.drawPath(a, p);
                break;
            case STOP:
                a.moveTo(ox + 6.5f * u, oy + 6.5f * u);
                a.lineTo(ox + 17.5f * u, oy + 6.5f * u);
                a.lineTo(ox + 17.5f * u, oy + 17.5f * u);
                a.lineTo(ox + 6.5f * u, oy + 17.5f * u);
                a.close();
                cv.drawPath(a, p);
                break;
            case PLAY:
                a.moveTo(ox + 7.5f * u, oy + 5.5f * u);
                a.lineTo(ox + 18.5f * u, oy + 12 * u);
                a.lineTo(ox + 7.5f * u, oy + 18.5f * u);
                a.close();
                cv.drawPath(a, p);
                break;
            case PAUSE:
                a.moveTo(ox + 8 * u, oy + 6 * u);
                a.lineTo(ox + 8 * u, oy + 18 * u);
                a.moveTo(ox + 16 * u, oy + 6 * u);
                a.lineTo(ox + 16 * u, oy + 18 * u);
                cv.drawPath(a, p);
                break;
            case SHUFFLE:
                // crossed strands
                a.moveTo(ox + 4 * u, oy + 17 * u);
                a.lineTo(ox + 9 * u, oy + 17 * u);
                a.lineTo(ox + 15 * u, oy + 7 * u);
                a.lineTo(ox + 20 * u, oy + 7 * u);
                a.moveTo(ox + 17.5f * u, oy + 4.5f * u);
                a.lineTo(ox + 20 * u, oy + 7 * u);
                a.lineTo(ox + 17.5f * u, oy + 9.5f * u);

                a.moveTo(ox + 4 * u, oy + 7 * u);
                a.lineTo(ox + 9 * u, oy + 7 * u);
                a.lineTo(ox + 11 * u, oy + 10.3f * u);
                a.moveTo(ox + 13 * u, oy + 13.7f * u);
                a.lineTo(ox + 15 * u, oy + 17 * u);
                a.lineTo(ox + 20 * u, oy + 17 * u);
                a.moveTo(ox + 17.5f * u, oy + 14.5f * u);
                a.lineTo(ox + 20 * u, oy + 17 * u);
                a.lineTo(ox + 17.5f * u, oy + 19.5f * u);
                cv.drawPath(a, p);
                break;
            case REPEAT:
            case REPEAT_ONE:
                a.moveTo(ox + 5 * u, oy + 11 * u);
                a.lineTo(ox + 5 * u, oy + 7 * u);
                a.lineTo(ox + 19 * u, oy + 7 * u);
                a.moveTo(ox + 16.5f * u, oy + 4.5f * u);
                a.lineTo(ox + 19 * u, oy + 7 * u);
                a.lineTo(ox + 16.5f * u, oy + 9.5f * u);

                a.moveTo(ox + 19 * u, oy + 13 * u);
                a.lineTo(ox + 19 * u, oy + 17 * u);
                a.lineTo(ox + 5 * u, oy + 17 * u);
                a.moveTo(ox + 7.5f * u, oy + 14.5f * u);
                a.lineTo(ox + 5 * u, oy + 17 * u);
                a.lineTo(ox + 7.5f * u, oy + 19.5f * u);
                cv.drawPath(a, p);
                if (type == REPEAT_ONE) {
                    txtP.setTextSize(8.5f * u);
                    float ty = oy + 12 * u - (txtP.descent() + txtP.ascent()) / 2f;
                    cv.drawText("1", ox + 12 * u, ty, txtP);
                }
                break;
            case LYRICS:
                // speech bubble quote mark (matches Apple Music / Juni lyrics glyph)
                a.moveTo(ox + 5 * u, oy + 5 * u);
                a.lineTo(ox + 19 * u, oy + 5 * u);
                a.lineTo(ox + 19 * u, oy + 16 * u);
                a.lineTo(ox + 10 * u, oy + 16 * u);
                a.lineTo(ox + 6 * u, oy + 19.5f * u);
                a.lineTo(ox + 6 * u, oy + 16 * u);
                a.lineTo(ox + 5 * u, oy + 16 * u);
                a.close();
                // quote lines inside
                a.moveTo(ox + 9 * u, oy + 9.5f * u);
                a.lineTo(ox + 15 * u, oy + 9.5f * u);
                a.moveTo(ox + 9 * u, oy + 12.5f * u);
                a.lineTo(ox + 13 * u, oy + 12.5f * u);
                cv.drawPath(a, p);
                break;
            case SLEEP:
                // crescent moon
                a.moveTo(ox + 14.5f * u, oy + 4.5f * u);
                a.cubicTo(ox + 8.5f * u, oy + 5 * u, ox + 5 * u, oy + 10 * u, ox + 6 * u, oy + 15 * u);
                a.cubicTo(ox + 7 * u, oy + 19.5f * u, ox + 12.5f * u, oy + 21.5f * u, ox + 18.5f * u, oy + 18.5f * u);
                a.cubicTo(ox + 13.5f * u, oy + 18 * u, ox + 11.5f * u, oy + 14.5f * u, ox + 11.5f * u, oy + 11 * u);
                a.cubicTo(ox + 11.5f * u, oy + 8 * u, ox + 13 * u, oy + 6 * u, ox + 14.5f * u, oy + 4.5f * u);
                a.close();
                cv.drawPath(a, p);
                break;
            case VOL_LOW:
                a.moveTo(ox + 5 * u, oy + 9.5f * u);
                a.lineTo(ox + 8.5f * u, oy + 9.5f * u);
                a.lineTo(ox + 13 * u, oy + 6 * u);
                a.lineTo(ox + 13 * u, oy + 18 * u);
                a.lineTo(ox + 8.5f * u, oy + 14.5f * u);
                a.lineTo(ox + 5 * u, oy + 14.5f * u);
                a.close();
                cv.drawPath(a, p);
                rf.set(ox + 13 * u, oy + 8.5f * u, ox + 18 * u, oy + 15.5f * u);
                cv.drawArc(rf, -50f, 100f, false, p);
                break;
            case VOL_HIGH:
                a.moveTo(ox + 3.5f * u, oy + 9.5f * u);
                a.lineTo(ox + 7 * u, oy + 9.5f * u);
                a.lineTo(ox + 11.5f * u, oy + 6 * u);
                a.lineTo(ox + 11.5f * u, oy + 18 * u);
                a.lineTo(ox + 7 * u, oy + 14.5f * u);
                a.lineTo(ox + 3.5f * u, oy + 14.5f * u);
                a.close();
                cv.drawPath(a, p);
                rf.set(ox + 11.5f * u, oy + 8.5f * u, ox + 16.5f * u, oy + 15.5f * u);
                cv.drawArc(rf, -50f, 100f, false, p);
                rf.set(ox + 11f * u, oy + 5.5f * u, ox + 20.5f * u, oy + 18.5f * u);
                cv.drawArc(rf, -55f, 110f, false, p);
                break;
            case QUEUE:
                for (int i = 0; i < 3; i++) {
                    a.moveTo(ox + 8 * u, oy + (7 + 5 * i) * u);
                    a.lineTo(ox + 19 * u, oy + (7 + 5 * i) * u);
                    cv.drawCircle(ox + 4.8f * u, oy + (7 + 5 * i) * u, 1.1f * u, fillP);
                }
                cv.drawPath(a, p);
                break;
            case PLUS:
                a.moveTo(ox + 12 * u, oy + 5 * u);
                a.lineTo(ox + 12 * u, oy + 19 * u);
                a.moveTo(ox + 5 * u, oy + 12 * u);
                a.lineTo(ox + 19 * u, oy + 12 * u);
                cv.drawPath(a, p);
                break;
            case CHECK:
                a.moveTo(ox + 5.5f * u, oy + 12.5f * u);
                a.lineTo(ox + 10 * u, oy + 17 * u);
                a.lineTo(ox + 18.5f * u, oy + 7.5f * u);
                cv.drawPath(a, p);
                break;
            case HEART:
            case HEART_FILLED:
                a.moveTo(ox + 12 * u, oy + 19.6f * u);
                a.cubicTo(ox + 5.5f * u, oy + 14.8f * u, ox + 3.5f * u, oy + 11.2f * u, ox + 3.5f * u, oy + 8.3f * u);
                a.cubicTo(ox + 3.5f * u, oy + 5.6f * u, ox + 5.6f * u, oy + 4 * u, ox + 8.2f * u, oy + 4 * u);
                a.cubicTo(ox + 10.1f * u, oy + 4 * u, ox + 11.3f * u, oy + 5.1f * u, ox + 12 * u, oy + 6.4f * u);
                a.cubicTo(ox + 12.7f * u, oy + 5.1f * u, ox + 13.9f * u, oy + 4 * u, ox + 15.8f * u, oy + 4 * u);
                a.cubicTo(ox + 18.4f * u, oy + 4 * u, ox + 20.5f * u, oy + 5.6f * u, ox + 20.5f * u, oy + 8.3f * u);
                a.cubicTo(ox + 20.5f * u, oy + 11.2f * u, ox + 18.5f * u, oy + 14.8f * u, ox + 12 * u, oy + 19.6f * u);
                a.close();
                if (type == HEART_FILLED) {
                    cv.drawPath(a, fillP);
                } else {
                    cv.drawPath(a, p);
                }
                break;
            case STAR:
            case STAR_FILLED:
                for (int i = 0; i < 10; i++) {
                    double ang = Math.toRadians(-90 + i * 36);
                    float rad = (i % 2 == 0 ? 8.8f : 3.8f) * u;
                    float px = ox + 12 * u + (float) Math.cos(ang) * rad;
                    float py = oy + 12.7f * u + (float) Math.sin(ang) * rad;
                    if (i == 0) a.moveTo(px, py);
                    else a.lineTo(px, py);
                }
                a.close();
                if (type == STAR_FILLED) {
                    cv.drawPath(a, fillP);
                    cv.drawPath(a, p);
                } else {
                    cv.drawPath(a, p);
                }
                break;
            case INFO:
                cv.drawCircle(ox + 12 * u, oy + 12 * u, 8.5f * u, p);
                cv.drawCircle(ox + 12 * u, oy + 8.3f * u, 1.0f * u, fillP);
                a.moveTo(ox + 12 * u, oy + 11.3f * u);
                a.lineTo(ox + 12 * u, oy + 16.5f * u);
                cv.drawPath(a, p);
                break;
            case PLAYLIST_ADD:
                a.moveTo(ox + 4.5f * u, oy + 7.5f * u);
                a.lineTo(ox + 15.5f * u, oy + 7.5f * u);
                a.moveTo(ox + 4.5f * u, oy + 12 * u);
                a.lineTo(ox + 15.5f * u, oy + 12 * u);
                a.moveTo(ox + 4.5f * u, oy + 16.5f * u);
                a.lineTo(ox + 11.5f * u, oy + 16.5f * u);
                a.moveTo(ox + 17 * u, oy + 13.5f * u);
                a.lineTo(ox + 17 * u, oy + 19.5f * u);
                a.moveTo(ox + 14 * u, oy + 16.5f * u);
                a.lineTo(ox + 20 * u, oy + 16.5f * u);
                cv.drawPath(a, p);
                break;
            case EQ:
                a.moveTo(ox + 6 * u, oy + 18 * u);
                a.lineTo(ox + 6 * u, oy + 10 * u);
                a.moveTo(ox + 12 * u, oy + 18 * u);
                a.lineTo(ox + 12 * u, oy + 5.5f * u);
                a.moveTo(ox + 18 * u, oy + 18 * u);
                a.lineTo(ox + 18 * u, oy + 12.5f * u);
                cv.drawPath(a, p);
                break;
            case SETTINGS:
                float scx = ox + 12 * u, scy = oy + 12 * u;
                cv.drawCircle(scx, scy, 3.1f * u, p);
                cv.drawCircle(scx, scy, 6.8f * u, p);
                for (int k = 0; k < 8; k++) {
                    double ang = k * Math.PI / 4.0;
                    float x1 = scx + (float) Math.cos(ang) * 6.8f * u;
                    float y1 = scy + (float) Math.sin(ang) * 6.8f * u;
                    float x2 = scx + (float) Math.cos(ang) * 9.3f * u;
                    float y2 = scy + (float) Math.sin(ang) * 9.3f * u;
                    a.moveTo(x1, y1);
                    a.lineTo(x2, y2);
                }
                cv.drawPath(a, p);
                break;
            case MORE:
                cv.drawCircle(ox + 12 * u, oy + 6.5f * u, 1.35f * u, fillP);
                cv.drawCircle(ox + 12 * u, oy + 12 * u, 1.35f * u, fillP);
                cv.drawCircle(ox + 12 * u, oy + 17.5f * u, 1.35f * u, fillP);
                break;
            case SEARCH:
                cv.drawCircle(ox + 10.5f * u, oy + 10.5f * u, 6f * u, p);
                a.moveTo(ox + 15f * u, oy + 15f * u);
                a.lineTo(ox + 20 * u, oy + 20 * u);
                cv.drawPath(a, p);
                break;
            case PLAYER:
                cv.drawCircle(ox + 12 * u, oy + 12 * u, 8.5f * u, p);
                a.moveTo(ox + 10 * u, oy + 8.5f * u);
                a.lineTo(ox + 16 * u, oy + 12 * u);
                a.lineTo(ox + 10 * u, oy + 15.5f * u);
                a.close();
                cv.drawPath(a, p);
                break;
            case ALBUM:
                cv.drawCircle(ox + 12 * u, oy + 12 * u, 8.5f * u, p);
                cv.drawCircle(ox + 12 * u, oy + 12 * u, 2.4f * u, p);
                break;
            case ARTIST:
                cv.drawCircle(ox + 12 * u, oy + 8 * u, 3.6f * u, p);
                a.moveTo(ox + 5 * u, oy + 20 * u);
                a.cubicTo(ox + 5 * u, oy + 15.5f * u, ox + 8 * u, oy + 13.5f * u, ox + 12 * u, oy + 13.5f * u);
                a.cubicTo(ox + 16 * u, oy + 13.5f * u, ox + 19 * u, oy + 15.5f * u, ox + 19 * u, oy + 20 * u);
                cv.drawPath(a, p);
                break;
            case SONG:
                cv.drawCircle(ox + 9 * u, oy + 17 * u, 3f * u, p);
                a.moveTo(ox + 12 * u, oy + 17 * u);
                a.lineTo(ox + 12 * u, oy + 5 * u);
                a.lineTo(ox + 18.5f * u, oy + 7.5f * u);
                cv.drawPath(a, p);
                break;
            case PLAYLIST:
                a.moveTo(ox + 4 * u, oy + 7 * u);
                a.lineTo(ox + 14 * u, oy + 7 * u);
                a.moveTo(ox + 4 * u, oy + 11.5f * u);
                a.lineTo(ox + 14 * u, oy + 11.5f * u);
                a.moveTo(ox + 4 * u, oy + 16 * u);
                a.lineTo(ox + 9 * u, oy + 16 * u);
                cv.drawPath(a, p);
                a.reset();
                cv.drawCircle(ox + 16.2f * u, oy + 17 * u, 2.3f * u, p);
                a.moveTo(ox + 18.5f * u, oy + 17 * u);
                a.lineTo(ox + 18.5f * u, oy + 8.5f * u);
                a.lineTo(ox + 21.5f * u, oy + 10 * u);
                cv.drawPath(a, p);
                break;
            case HISTORY:
                rf.set(ox + 4.5f * u, oy + 4.5f * u, ox + 19.5f * u, oy + 19.5f * u);
                a.addArc(rf, 200f, 300f);
                a.moveTo(ox + 4.2f * u, oy + 6.5f * u);
                a.lineTo(ox + 4.8f * u, oy + 10.2f * u);
                a.lineTo(ox + 8.4f * u, oy + 9.2f * u);
                a.moveTo(ox + 12 * u, oy + 8.2f * u);
                a.lineTo(ox + 12 * u, oy + 12.2f * u);
                a.lineTo(ox + 15 * u, oy + 14.2f * u);
                cv.drawPath(a, p);
                break;
            case BACK:
                a.moveTo(ox + 15 * u, oy + 5 * u);
                a.lineTo(ox + 8 * u, oy + 12 * u);
                a.lineTo(ox + 15 * u, oy + 19 * u);
                cv.drawPath(a, p);
                break;
            case CLOSE:
                a.moveTo(ox + 7 * u, oy + 7 * u);
                a.lineTo(ox + 17 * u, oy + 17 * u);
                a.moveTo(ox + 17 * u, oy + 7 * u);
                a.lineTo(ox + 7 * u, oy + 17 * u);
                cv.drawPath(a, p);
                break;
            default: // DRAG grip
                for (int i = 0; i < 3; i++) {
                    a.moveTo(ox + 6 * u, oy + (8 + 4 * i) * u);
                    a.lineTo(ox + 18 * u, oy + (8 + 4 * i) * u);
                }
                cv.drawPath(a, p);
                break;
        }
    }
}
