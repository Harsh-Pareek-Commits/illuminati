package dev.harsh.illuminati.spike;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextPaint;
import android.text.style.MetricAffectingSpan;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.TextView;

/**
 * One look for every screen. Two palettes: Black (true black, the default: the S25 Ultra's OLED switches
 * those pixels off) and Warm (the earlier warm dark). Inter for the interface, Source Serif for answers.
 *
 * The colours are static fields so every screen reads them directly; {@link #init} picks the palette saved
 * in Settings before any screen is built. Changing it recreates the open screens.
 */
final class Theme {
    static final String BLACK = "black", WARM = "warm";

    static int BG, SURFACE, SURFACE2, RAISED, LINE, HAIR, TEXT, SOFT, MUTED;
    static int GOLD, GOLD_DIM, GOLD_LINE, ON_GOLD;
    static int GREEN, GREEN_DIM, ORANGE, ORANGE_DIM, RED, RED_DIM;

    private static String current;

    static { apply(BLACK); }

    /** Sets the palette. Unknown names fall back to Black. */
    static void apply(String name) {
        if (WARM.equals(name)) {
            current = WARM;
            BG = c("#191816"); SURFACE = c("#221F1C"); SURFACE2 = c("#2C2925"); RAISED = c("#34302B");
            LINE = c("#3A3631"); HAIR = c("#2A2724");
            TEXT = c("#F2EEE6"); SOFT = c("#CFC9BE"); MUTED = c("#8F887D");
            GOLD = c("#E2B155"); GOLD_DIM = c("#3A3020"); GOLD_LINE = c("#6B5528"); ON_GOLD = c("#191816");
            GREEN = c("#7CC48A"); GREEN_DIM = c("#1F2E22");
            ORANGE = c("#E8955A"); ORANGE_DIM = c("#36261B");
            RED = c("#E8695E"); RED_DIM = c("#3A201E");
        } else {
            current = BLACK;
            BG = c("#000000"); SURFACE = c("#0D0D0F"); SURFACE2 = c("#17171A"); RAISED = c("#1F1F23");
            LINE = c("#2A2A30"); HAIR = c("#19191D");
            TEXT = c("#F4F4F6"); SOFT = c("#C4C4CC"); MUTED = c("#86868F");
            GOLD = c("#E9BC62"); GOLD_DIM = c("#211B10"); GOLD_LINE = c("#5A4823"); ON_GOLD = c("#000000");
            GREEN = c("#5FD18A"); GREEN_DIM = c("#0E2318");
            ORANGE = c("#F2A15F"); ORANGE_DIM = c("#2A1B0E");
            RED = c("#FF6A5F"); RED_DIM = c("#2B1210");
        }
    }

    static String current() { return current; }

    /** #RRGGBB to an opaque colour (plain Java, so the palette also loads in unit tests). */
    static int c(String hex) { return 0xFF000000 | Integer.parseInt(hex.substring(1), 16); }

    private static Typeface sans, sansMedium, sansBold, serif, serifBold, serifItalic;

    /** Loads the fonts once and applies the saved palette. Call first in every screen's onCreate. */
    static void init(Context c) {
        apply(Store.get(c).setting("theme", BLACK));
        if (sans != null) return;
        sans = load(c, "Inter_400Regular.ttf", Typeface.SANS_SERIF);
        sansMedium = load(c, "Inter_500Medium.ttf", Typeface.SANS_SERIF);
        sansBold = load(c, "Inter_600SemiBold.ttf", Typeface.DEFAULT_BOLD);
        serif = load(c, "SourceSerif4_400Regular.ttf", Typeface.SERIF);
        serifBold = load(c, "SourceSerif4_600SemiBold.ttf", Typeface.SERIF);
        serifItalic = load(c, "SourceSerif4_400Regular_Italic.ttf", Typeface.SERIF);
    }

    /** Status and navigation bars in the page colour. */
    static void window(Activity a) {
        a.getWindow().setStatusBarColor(BG);
        a.getWindow().setNavigationBarColor(BG);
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

    static GradientDrawable oval(int fill) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(fill);
        return g;
    }

    /** A line icon in a colour. */
    static ImageView icon(Context c, Icons.Kind kind, int color) {
        ImageView v = new ImageView(c);
        v.setImageDrawable(new Icons(kind, color, dp(c, 1.8f)));
        v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        v.setContentDescription(kind.name().toLowerCase(java.util.Locale.US));
        return v;
    }

    /** Colour of a model: from the registry ("color"), else a stable colour from its id. */
    static int modelColor(Models.Model m, String id) {
        if (m != null && m.color != null && !m.color.isEmpty()) {
            try { return Color.parseColor(m.color); } catch (Exception ignored) { }
        }
        float[] hsv = {Math.abs(id.hashCode()) % 360, 0.45f, 0.85f};
        return Color.HSVToColor(hsv);
    }

    /** A round badge with the model's initial: a soft disc of its colour, the initial in full colour. */
    static TextView avatar(Context c, String name, int color, int sizeDp) {
        TextView t = new TextView(c);
        String n = name == null || name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase(java.util.Locale.ROOT);
        t.setText(n);
        t.setTextColor(blend(color, 0xFFFFFFFF, 0.15f));
        t.setTypeface(sansBold);
        t.setTextSize(sizeDp * 0.42f);
        t.setGravity(Gravity.CENTER);
        t.setIncludeFontPadding(false);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(blend(BG, color, 0.24f));
        g.setStroke(dp(c, 1.5f), BG);
        t.setBackground(g);
        return t;
    }

    /** a + (b - a) * t, per channel; opaque. */
    static int blend(int a, int b, float t) {
        int r = Math.round(((a >> 16) & 0xFF) + (((b >> 16) & 0xFF) - ((a >> 16) & 0xFF)) * t);
        int g = Math.round(((a >> 8) & 0xFF) + (((b >> 8) & 0xFF) - ((a >> 8) & 0xFF)) * t);
        int bl = Math.round((a & 0xFF) + ((b & 0xFF) - (a & 0xFF)) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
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
