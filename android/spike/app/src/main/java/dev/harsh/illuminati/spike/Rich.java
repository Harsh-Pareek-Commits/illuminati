package dev.harsh.illuminati.spike;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Splits an answer into what the chat shows: Markdown text (tables included, drawn as tables), choice cards
 * from a ```choices JSON block (only when a model asks the user to pick an option), screens from a ```screen
 * block (a page the app renders into a picture) and older ```svg drawings. Pure Java, no Android.
 */
final class Rich {
    static final int TEXT = 0, CARDS = 1, PICTURE = 2, SCREEN = 3;
    static final int SVG_MAX = 200_000;
    static final int SCREEN_MAX = 120_000;

    static final class Card {
        String title = "", subtitle = "", image = "";
        List<String> points = new ArrayList<>();
        boolean pick;
    }

    static final class Seg {
        final int kind;
        final String text;
        final List<Card> cards;

        Seg(String text) { kind = TEXT; this.text = text; cards = null; }

        Seg(List<Card> cards) { kind = CARDS; text = null; this.cards = cards; }

        Seg(int kind, String text) { this.kind = kind; this.text = text; cards = null; }
    }

    static List<Seg> split(String md) {
        List<Seg> out = new ArrayList<>();
        if (md == null) return out;
        String[] lines = md.split("\n", -1);
        StringBuilder text = new StringBuilder();
        int i = 0;
        while (i < lines.length) {
            String l = lines[i];
            String t = l.trim();
            if (t.startsWith("```choices")) {
                StringBuilder json = new StringBuilder();
                int j = i + 1;
                while (j < lines.length && !lines[j].trim().startsWith("```")) json.append(lines[j++]).append('\n');
                List<Card> cards = j < lines.length ? choices(json.toString()) : null;
                if (cards != null && !cards.isEmpty()) {
                    flush(out, text);
                    out.add(new Seg(cards));
                    i = j + 1;
                    continue;
                }
            } else if (t.startsWith("```svg")) {  // a picture the model drew
                StringBuilder svg = new StringBuilder();
                int j = i + 1;
                while (j < lines.length && !lines[j].trim().startsWith("```")) svg.append(lines[j++]).append('\n');
                String v = svg.toString().trim();
                if (j < lines.length && v.startsWith("<svg") && v.endsWith("</svg>") && v.length() <= SVG_MAX) {
                    flush(out, text);
                    out.add(new Seg(PICTURE, v));
                    i = j + 1;
                    continue;
                }
            } else if (t.startsWith("```screen")) {  // a screen the model built as a page
                StringBuilder html = new StringBuilder();
                int j = i + 1;
                while (j < lines.length && !lines[j].trim().equals("```")) html.append(lines[j++]).append('\n');
                String v = html.toString().trim();
                if (j < lines.length && v.contains("<") && v.length() <= SCREEN_MAX) {
                    flush(out, text);
                    out.add(new Seg(SCREEN, v));
                    i = j + 1;
                    continue;
                }
            } else if (t.startsWith("```")) {  // a code block: keep as is
                int j = i + 1;
                while (j < lines.length && !lines[j].trim().startsWith("```")) j++;
                for (int k = i; k <= Math.min(j, lines.length - 1); k++) text.append(lines[k]).append('\n');
                i = j + 1;
                continue;
            }
            text.append(l).append('\n');
            i++;
        }
        flush(out, text);
        return out;
    }

    /** Markdown with any choices block turned into a plain list (for previews and copying). */
    static String toMarkdown(String md) {
        StringBuilder b = new StringBuilder();
        for (Seg s : split(md)) {
            if (s.kind == TEXT) { b.append(s.text).append("\n\n"); continue; }
            if (s.kind == PICTURE || s.kind == SCREEN) { b.append("(a picture)\n\n"); continue; }
            for (Card c : s.cards) {
                b.append("- **").append(c.title).append("**");
                if (!c.subtitle.isEmpty()) b.append(": ").append(c.subtitle);
                if (c.pick) b.append(" (recommended)");
                b.append('\n');
            }
            b.append('\n');
        }
        return b.toString().trim();
    }

    private static void flush(List<Seg> out, StringBuilder text) {
        String t = text.toString().trim();
        if (!t.isEmpty()) out.add(new Seg(t));
        text.setLength(0);
    }

    static List<Card> choices(String json) {
        List<Card> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(json.trim());
            boolean picked = false;
            for (int i = 0; i < a.length() && out.size() < 12; i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null || o.optString("title").trim().isEmpty()) continue;
                Card c = new Card();
                c.title = clip(o.optString("title"), 80);
                c.subtitle = clip(o.optString("subtitle"), 160);
                JSONArray p = o.optJSONArray("points");
                for (int k = 0; p != null && k < p.length() && k < 6; k++)
                    if (!p.optString(k).trim().isEmpty()) c.points.add(clip(p.optString(k), 160));
                c.pick = o.optBoolean("pick") && !picked;  // at most one recommendation
                picked |= c.pick;
                String img = o.optString("image").trim();
                if (img.matches("https://[^\\s\"'<>]{4,500}")) c.image = img;  // https only
                out.add(c);
            }
        } catch (Exception bad) {
            return null;  // not valid JSON: the block stays as text
        }
        return out;
    }

    private static String clip(String s, int n) {
        s = s.trim();
        return s.length() > n ? s.substring(0, n - 1) + "\u2026" : s;
    }
}
