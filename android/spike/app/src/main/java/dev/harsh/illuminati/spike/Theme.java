package dev.harsh.illuminati.spike;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.text.TextPaint;
import android.text.style.MetricAffectingSpan;
import android.view.Gravity;
import android.widget.TextView;

/** One look for every screen: warm dark palette, Inter for the interface, Source Serif for answers. */
final class Theme {
    // warm dark, like a reading room at night; gold is Illuminati's accent
    static final int BG = Color.parseColor("#191816");
    static final int SURFACE = Color.parseColor("#221F1C");
    static final int SURFACE2 = Color.parseColor("#2C2925");
    static final int RAISED = Color.parseColor("#34302B");
    static final int LINE = Color.parseColor("#3A3631");
    static final int HAIR = Color.parseColor("#2A2724");
    static final int TEXT = Color.parseColor("#F2EEE6");
    static final int SOFT = Color.parseColor("#CFC9BE");
    static final int MUTED = Color.parseColor("#8F887D");
    static final int GOLD = Color.parseColor("#E2B155");
    static final int GOLD_DIM = Color.parseColor("#3A3020");
    static final int GOLD_LINE = Color.parseColor("#6B5528");
    static final int GREEN = Color.parseColor("#7CC48A");
    static final int GREEN_DIM = Color.parseColor("#1F2E22");
    static final int ORANGE = Color.parseColor("#E8955A");
    static final int ORANGE_DIM = Color.parseColor("#36261B");
    static final int RED = Color.parseColor("#E8695E");
    static final int RED_DIM = Color.parseColor("#3A201E");

    private static Typeface sans, sansMedium, sansBold, serif, serifBold, serifItalic;

    static void init(Context c) {
        if (sans != null) return;
        sans = load(c, "Inter_400Regular.ttf", Typeface.SANS_SERIF);
        sansMedium = load(c, "Inter_500Medium.ttf", Typeface.SANS_SERIF);
        sansBold = load(c, "Inter_600SemiBold.ttf", Typeface.DEFAULT_BOLD);
        serif = load(c, "SourceSerif4_400Regular.ttf", Typeface.SERIF);
        serifBold = load(c, "SourceSerif4_600SemiBold.ttf", Typeface.SERIF);
        serifItalic = load(c, "SourceSerif4_400Regular_Italic.ttf", Typeface.SERIF);
    }

    private static Typeface load(Context c, String f, Typeface fallback) {
        try { return Typeface.createFromAsset(c.getAssets(), "fonts/" + f); } catch (Exception e) { return fallback; }
    }

    static Typeface sans() { return sans; }
    static Typeface sansMedium() { return sansMedium; }
    static Typeface sansBold() { return sansBold; }
    static Typeface serif() { return serif; }
    static Typeface serifBold() { return serifBold; }
    static Typeface serifItalic() { return serifItalic; }

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static GradientDrawable rounded(Context c, int fill, int stroke, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(c, radiusDp));
        if (stroke != 0) g.setStroke(dp(c, 1), stroke);
        return g;
    }

    /** Color of a model: from the registry ("color"), else a stable color from its id. */
    static int modelColor(Models.Model m, String id) {
        if (m != null && m.color != null && !m.color.isEmpty()) {
            try { return Color.parseColor(m.color); } catch (Exception ignored) { }
        }
        float[] hsv = {Math.abs(id.hashCode()) % 360, 0.45f, 0.85f};
        return Color.HSVToColor(hsv);
    }

    /** A round badge with the model's initial, in its color. */
    static TextView avatar(Context c, String name, int color, int sizeDp) {
        TextView t = new TextView(c);
        String n = name == null || name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase();
        t.setText(n);
        t.setTextColor(Color.WHITE);
        t.setTypeface(sansBold);
        t.setTextSize(sizeDp * 0.42f);
        t.setGravity(Gravity.CENTER);
        t.setIncludeFontPadding(false);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        g.setStroke(dp(c, 2), BG);
        t.setBackground(g);
        return t;
    }

    /** Sets a Typeface object (TypefaceSpan(Typeface) needs API 28; minSdk is 26). */
    static final class FontSpan extends MetricAffectingSpan {
        private final Typeface tf;
        FontSpan(Typeface tf) { this.tf = tf; }
        @Override public void updateDrawState(TextPaint p) { apply(p); }
        @Override public void updateMeasureState(TextPaint p) { apply(p); }
        private void apply(Paint p) { if (tf != null) p.setTypeface(tf); }
    }
}
