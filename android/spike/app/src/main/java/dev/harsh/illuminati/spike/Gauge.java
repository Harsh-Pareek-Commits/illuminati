package dev.harsh.illuminati.spike;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/** A ring that fills clockwise from the top to show how much of a limit is left. */
final class Gauge extends Drawable {
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), arc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float fraction;
    private final RectF r = new RectF();

    Gauge(float fraction, int color, int trackColor, float strokePx) {
        this.fraction = Math.max(0f, Math.min(1f, fraction));
        for (Paint p : new Paint[]{track, arc}) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(strokePx);
            p.setStrokeCap(Paint.Cap.ROUND);
        }
        track.setColor(trackColor);
        arc.setColor(color);
    }

    @Override
    public void draw(Canvas c) {
        float sw = arc.getStrokeWidth();
        float side = Math.min(getBounds().width(), getBounds().height());
        float l = getBounds().exactCenterX() - side / 2f + sw / 2f, t = getBounds().exactCenterY() - side / 2f + sw / 2f;
        r.set(l, t, l + side - sw, t + side - sw);
        c.drawArc(r, 0, 360, false, track);
        if (fraction > 0f) c.drawArc(r, -90, Math.max(2f, 360f * fraction), false, arc);
    }

    @Override public void setAlpha(int a) { track.setAlpha(a); arc.setAlpha(a); invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter f) { track.setColorFilter(f); arc.setColorFilter(f); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
