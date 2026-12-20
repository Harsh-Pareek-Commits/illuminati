package dev.harsh.illuminati.spike;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/**
 * The Illuminati mark, drawn in code with the same geometry as the launcher icon
 * (res/drawable/ic_launcher_foreground.xml): a triangle woven with an eye around a ring pupil, stone-white.
 * At each crossing the band on top is redrawn over a gap in the page colour, so it reads as woven.
 * withTile puts it on the icon's black rounded tile.
 */
final class Logo extends Drawable {
    // A square of the icon's 108-unit grid that frames the mark.
    private static final float X0 = 27.5f, Y0 = 30f, SIZE = 53f;
    private static final float W = 4.266f, GAP = 0.869f, PUPIL_W = 2.765f;
    /** Crossings, from the icon: the band on top, trim for the gap, trim for the band (fractions of its length). */
    private static final float[][] CROSS = {
            {0, 0.1509f, 0.4091f, 0.1057f, 0.4543f},  // left leg over the upper arc
            {3, 0.0679f, 0.2825f, 0.0304f, 0.3201f},  // lower arc over the left leg
            {2, 0.5145f, 0.7291f, 0.4769f, 0.7666f},  // upper arc over the right leg
            {1, 0.5784f, 0.8366f, 0.5332f, 0.8818f},  // right leg over the lower arc
    };

    private final boolean withTile;
    private final Integer gapColor;  // the colour behind the mark; null = the page colour
    private final Paint band = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gap = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tile = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path tri = new Path(), eye = new Path(), pupil = new Path();
    private final Path[] bands = new Path[4];       // left leg, right leg, upper arc, lower arc (open)
    private final Path[] gaps = new Path[4], tops = new Path[4];

    Logo(boolean withTile) { this(withTile, null); }

    Logo(boolean withTile, Integer gapColor) {
        this.withTile = withTile;
        this.gapColor = gapColor;
        for (Paint p : new Paint[]{band, gap}) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeJoin(Paint.Join.MITER);
            p.setStrokeMiter(4f);
            p.setStrokeCap(Paint.Cap.BUTT);
        }
        band.setShader(new LinearGradient(34, 36, 76, 74, new int[]{0xFFF5F3EF, 0xFFDEDAD3, 0xFFA9A59E},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        gap.setStrokeWidth(W + 2 * GAP);
        tile.setColor(0xFF000000);

        tri.moveTo(54f, 37.015f); tri.lineTo(75.37f, 72.368f); tri.lineTo(32.63f, 72.368f); tri.close();
        eye.moveTo(32.117f, 56.568f); eye.quadTo(54f, 35.712f, 75.883f, 56.568f);
        eye.quadTo(54f, 77.424f, 32.117f, 56.568f); eye.close();
        pupil.addCircle(54f, 56.172f, 4.74f, Path.Direction.CW);

        for (int i = 0; i < 4; i++) bands[i] = new Path();
        bands[0].moveTo(54f, 37.015f); bands[0].lineTo(32.63f, 72.368f);
        bands[1].moveTo(54f, 37.015f); bands[1].lineTo(75.37f, 72.368f);
        bands[2].moveTo(32.117f, 56.568f); bands[2].quadTo(54f, 35.712f, 75.883f, 56.568f);
        bands[3].moveTo(32.117f, 56.568f); bands[3].quadTo(54f, 77.424f, 75.883f, 56.568f);
        for (int i = 0; i < CROSS.length; i++) {
            float[] c = CROSS[i];
            PathMeasure m = new PathMeasure(bands[(int) c[0]], false);
            float len = m.getLength();
            gaps[i] = new Path();
            tops[i] = new Path();
            m.getSegment(c[1] * len, c[2] * len, gaps[i], true);
            m.getSegment(c[3] * len, c[4] * len, tops[i], true);
        }
    }

    @Override
    public void draw(Canvas c) {
        float w = getBounds().width(), h = getBounds().height(), side = Math.min(w, h);
        if (side <= 0) return;
        c.save();
        c.translate(getBounds().left + (w - side) / 2f, getBounds().top + (h - side) / 2f);
        if (withTile) c.drawRoundRect(new RectF(0, 0, side, side), side * 0.28f, side * 0.28f, tile);
        gap.setColor(withTile ? 0xFF000000 : gapColor != null ? gapColor : Theme.BG);
        float pad = withTile ? 0.18f : 0f;  // the tile leaves a margin around the mark
        float s = side * (1 - 2 * pad) / SIZE;
        c.translate(side * pad, side * pad);
        c.scale(s, s);
        c.translate(-X0, -Y0);
        band.setStrokeWidth(W);
        c.drawPath(tri, band);
        c.drawPath(eye, band);
        for (int i = 0; i < CROSS.length; i++) {
            c.drawPath(gaps[i], gap);
            c.drawPath(tops[i], band);
        }
        band.setStrokeWidth(PUPIL_W);
        c.drawPath(pupil, band);
        c.restore();
    }

    @Override public void setAlpha(int a) { band.setAlpha(a); gap.setAlpha(a); tile.setAlpha(a); invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter f) { band.setColorFilter(f); gap.setColorFilter(f); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
