package dev.harsh.illuminati.spike;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/**
 * The Illuminati mark, drawn in code with the same geometry as the launcher icon
 * (res/drawable/ic_launcher_foreground.xml): three gold strokes, an open triangle, around one eye.
 * withTile draws it on the icon's dark rounded tile with its glow; otherwise it's the bare mark.
 */
final class Logo extends Drawable {
    // A square of the icon's 108-unit grid that frames the mark.
    private static final float X0 = 29, Y0 = 27, SIZE = 50;
    private final boolean withTile;
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path tri = new Path(), eye = new Path();

    Logo(boolean withTile) {
        this.withTile = withTile;
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        fill.setStyle(Paint.Style.FILL);
        tri.moveTo(51.42f, 34.81f); tri.lineTo(35.49f, 62.46f);
        tri.moveTo(38.09f, 66.95f); tri.lineTo(69.91f, 66.95f);
        tri.moveTo(72.51f, 62.46f); tri.lineTo(56.58f, 34.81f);
        eye.moveTo(45.49f, 55.48f); eye.quadTo(54f, 48.08f, 62.51f, 55.48f);
        eye.quadTo(54f, 62.88f, 45.49f, 55.48f); eye.close();
    }

    @Override
    public void draw(Canvas c) {
        float w = getBounds().width(), h = getBounds().height(), side = Math.min(w, h);
        if (side <= 0) return;
        float s = side / SIZE;
        c.save();
        c.translate(getBounds().left + (w - side) / 2f, getBounds().top + (h - side) / 2f);
        if (withTile) {
            fill.setShader(new RadialGradient(side / 2f, side * 0.48f, side * 0.75f,
                    new int[]{0xFF2B200D, 0xFF0C0A07, 0xFF000000}, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
            c.drawRoundRect(new RectF(0, 0, side, side), side * 0.28f, side * 0.28f, fill);
            fill.setShader(null);
        }
        c.scale(s, s);
        c.translate(-X0, -Y0);
        if (withTile) {
            fill.setShader(new RadialGradient(54f, 55.48f, 14.8f, 0x52E9BC62, 0x00E9BC62, Shader.TileMode.CLAMP));
            c.drawCircle(54f, 55.48f, 14.8f, fill);
        }
        stroke.setShader(new LinearGradient(36.24f, 28.84f, 73.24f, 70.28f,
                new int[]{0xFFFFE6A8, 0xFFE9BC62, 0xFFB27C27}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        stroke.setStrokeWidth(3.1f);
        c.drawPath(tri, stroke);
        stroke.setStrokeWidth(1.63f);
        c.drawPath(eye, stroke);
        fill.setShader(new RadialGradient(52.8f, 54f, 4.4f, new int[]{0xFFFFF1CC, 0xFFF0C56A, 0xFFA8701F},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(54f, 55.48f, 3.4f, fill);
        fill.setShader(null);
        fill.setColor(0xFFFFF8E6);
        c.drawCircle(52.82f, 54.3f, 0.89f, fill);
        c.restore();
    }

    @Override public void setAlpha(int a) { stroke.setAlpha(a); fill.setAlpha(a); invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter f) { stroke.setColorFilter(f); fill.setColorFilter(f); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
