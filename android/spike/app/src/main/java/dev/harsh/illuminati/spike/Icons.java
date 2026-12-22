package dev.harsh.illuminati.spike;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/**
 * Line icons drawn in code on a 24-unit grid (round caps and joins, one stroke width), so they stay crisp at
 * any size and follow the theme's colours. No image files, no icon library.
 */
final class Icons extends Drawable {
    enum Kind { BACK, CHEVRON, DOWN, PLUS, SEND, STOP, SETTINGS, SYNC, CODE, BRANCH, EDIT, COPY, SHARE, SPARK, CHECK, CHAT, MENU, FOLDER, MIC }

    private final Kind kind;
    private final float strokePx;
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path lines = new Path();   // stroked
    private final Path solid = new Path();   // filled

    Icons(Kind kind, int color, float strokePx) {
        this.kind = kind;
        this.strokePx = strokePx;
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        stroke.setColor(color);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(color);
        build();
    }

    /** The shape, in grid units. */
    private void build() {
        Path p = lines;
        switch (kind) {
            case BACK: poly(15, 5, 8, 12, 15, 19); break;
            case CHEVRON: poly(9, 5, 16, 12, 9, 19); break;
            case DOWN: poly(6, 9, 12, 15, 18, 9); break;
            case PLUS: poly(12, 5, 12, 19); poly(5, 12, 19, 12); break;
            case MIC:  // microphone: capsule, cradle, stand
                p.addRoundRect(new RectF(9, 3, 15, 14), 3, 3, Path.Direction.CW);
                p.addArc(new RectF(5.5f, 5, 18.5f, 17.5f), 10, 160);
                poly(12, 17.5f, 12, 21); poly(9, 21, 15, 21);
                break;
            case SEND: poly(12, 19, 12, 5); poly(6, 11, 12, 5, 18, 11); break;
            case STOP: solid.addRoundRect(new RectF(7, 7, 17, 17), 2, 2, Path.Direction.CW); break;
            case SETTINGS:  // three sliders
                poly(4, 7, 20, 7); poly(4, 12, 20, 12); poly(4, 17, 20, 17);
                dot(9, 7); dot(15, 12); dot(7, 17);
                break;
            case SYNC: {
                RectF o = new RectF(5, 5, 19, 19);
                p.addArc(o, -40, 150);
                p.addArc(o, 140, 150);
                poly(5.5f, 9.2f, 6.1f, 13.3f, 9.6f, 11.4f);    // arrow head at the end of the lower arc
                poly(18.5f, 14.8f, 17.9f, 10.7f, 14.4f, 12.6f); // and of the upper arc
                break;
            }
            case CODE: poly(8, 7, 3, 12, 8, 17); poly(16, 7, 21, 12, 16, 17); poly(14, 5, 10, 19); break;
            case BRANCH:
                p.addCircle(6, 5, 2, Path.Direction.CW);
                p.addCircle(6, 19, 2, Path.Direction.CW);
                p.addCircle(18, 7, 2, Path.Direction.CW);
                poly(6, 7, 6, 17);
                p.moveTo(18, 9); p.cubicTo(18, 14, 8, 12, 6.6f, 17.2f);
                break;
            case EDIT:
                p.moveTo(4, 20); p.lineTo(4.6f, 16.2f); p.lineTo(15.5f, 5.3f);
                p.quadTo(17, 3.8f, 18.5f, 5.3f); p.quadTo(20.2f, 7, 18.7f, 8.5f);
                p.lineTo(7.8f, 19.4f); p.close();
                poly(13.5f, 7.3f, 16.7f, 10.5f);
                break;
            case COPY:
                p.addRoundRect(new RectF(9, 9, 20, 20), 2.5f, 2.5f, Path.Direction.CW);
                p.moveTo(15, 9); p.lineTo(15, 6.5f); p.quadTo(15, 4, 12.5f, 4);
                p.lineTo(6.5f, 4); p.quadTo(4, 4, 4, 6.5f); p.lineTo(4, 12.5f);
                p.quadTo(4, 15, 6.5f, 15); p.lineTo(9, 15);
                break;
            case SHARE:
                poly(12, 15, 12, 4); poly(8, 8, 12, 4, 16, 8);
                p.moveTo(7, 11); p.lineTo(6, 11); p.quadTo(4.5f, 11, 4.5f, 12.5f); p.lineTo(4.5f, 18.5f);
                p.quadTo(4.5f, 20, 6, 20); p.lineTo(18, 20); p.quadTo(19.5f, 20, 19.5f, 18.5f);
                p.lineTo(19.5f, 12.5f); p.quadTo(19.5f, 11, 18, 11); p.lineTo(17, 11);
                break;
            case SPARK:  // four-pointed star
                solid.moveTo(12, 2.5f); solid.quadTo(13.2f, 10.8f, 21.5f, 12); solid.quadTo(13.2f, 13.2f, 12, 21.5f);
                solid.quadTo(10.8f, 13.2f, 2.5f, 12); solid.quadTo(10.8f, 10.8f, 12, 2.5f); solid.close();
                break;
            case CHECK: poly(5, 12.5f, 10, 17.5f, 19, 7); break;
            case MENU: poly(4, 7, 20, 7); poly(4, 12, 20, 12); poly(4, 17, 14, 17); break;
            case FOLDER:
                p.moveTo(3.5f, 7); p.quadTo(3.5f, 5, 5.5f, 5); p.lineTo(9.5f, 5); p.lineTo(11.5f, 7.5f);
                p.lineTo(18.5f, 7.5f); p.quadTo(20.5f, 7.5f, 20.5f, 9.5f); p.lineTo(20.5f, 17);
                p.quadTo(20.5f, 19, 18.5f, 19); p.lineTo(5.5f, 19); p.quadTo(3.5f, 19, 3.5f, 17); p.close();
                break;
            case CHAT:
                p.moveTo(5, 5); p.lineTo(19, 5); p.quadTo(21, 5, 21, 7); p.lineTo(21, 15);
                p.quadTo(21, 17, 19, 17); p.lineTo(11, 17); p.lineTo(7, 20.5f); p.lineTo(7, 17);
                p.lineTo(5, 17); p.quadTo(3, 17, 3, 15); p.lineTo(3, 7); p.quadTo(3, 5, 5, 5); p.close();
                break;
        }
    }

    /** An open polyline through x,y pairs. */
    private void poly(float... xy) {
        lines.moveTo(xy[0], xy[1]);
        for (int i = 2; i + 1 < xy.length; i += 2) lines.lineTo(xy[i], xy[i + 1]);
    }

    private void dot(float x, float y) { solid.addCircle(x, y, 2.2f, Path.Direction.CW); }

    @Override
    public void draw(Canvas c) {
        float w = getBounds().width(), h = getBounds().height();
        float s = Math.min(w, h) / 24f;
        if (s <= 0) return;
        c.save();
        c.translate(getBounds().left + (w - 24 * s) / 2f, getBounds().top + (h - 24 * s) / 2f);
        c.scale(s, s);
        stroke.setStrokeWidth(strokePx / s);  // keep the stroke width in pixels whatever the size
        c.drawPath(lines, stroke);
        c.drawPath(solid, fill);
        c.restore();
    }

    @Override public void setAlpha(int a) { stroke.setAlpha(a); fill.setAlpha(a); invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter f) { stroke.setColorFilter(f); fill.setColorFilter(f); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
