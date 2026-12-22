package dev.harsh.illuminati.spike;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Splits an answer into what the chat shows: Markdown text, and choice cards. Cards come from a
 * ```choices JSON block the models are asked to write, or from a Markdown table (one card per row),
 * because tables don't fit a phone screen. Pure Java, no Android, so it can be checked anywhere.
 */
final class Rich {
    static final int TEXT = 0, CARDS = 1, PICTURE = 2;
    static final int SVG_MAX = 200_000;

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
            } else if (t.startsWith("```")) {  // a code block: keep as is, never read tables inside it
                int j = i + 1;
                while (j < lines.length && !lines[j].trim().startsWith("```")) j++;
                for (int k = i; k <= Math.min(j, lines.length - 1); k++) text.append(lines[k]).append('\n');
                i = j + 1;
                continue;
            } else if (t.startsWith("|") && i + 1 < lines.length && isRule(lines[i + 1])) {
                List<String> head = cells(t);
                List<List<String>> rows = new ArrayList<>();
                int j = i + 2;
                while (j < lines.length && lines[j].trim().startsWith("|")) { rows.add(cells(lines[j].trim())); j++; }
                List<Card> cards = tableCards(head, rows);
                if (!cards.isEmpty()) {
                    flush(out, text);
                    out.add(new Seg(cards));
                    i = j;
                    continue;
                }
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
            if (s.kind == PICTURE) { b.append("(a picture)\n\n"); continue; }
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

    static List<Card> tableCards(List<String> head, List<List<String>> rows) {
        List<Card> out = new ArrayList<>();
        if (head.size() < 2 || rows.isEmpty()) return out;  // a one-column table reads fine as text
        for (List<String> r : rows) {
            if (r.isEmpty() || unmark(r.get(0)).isEmpty()) continue;
            Card c = new Card();
            c.title = clip(unmark(r.get(0)), 80);
            for (int k = 1; k < head.size() && k < r.size(); k++) {
                String v = unmark(r.get(k));
                if (!v.isEmpty()) c.points.add(clip(unmark(head.get(k)) + ": " + v, 200));
            }
            out.add(c);
        }
        return out;
    }

    private static boolean isRule(String l) {
        String t = l.trim();
        return t.startsWith("|") && t.contains("-") && t.replaceAll("[|:\\-\\s]", "").isEmpty();
    }

    private static List<String> cells(String row) {
        String r = row.trim();
        if (r.startsWith("|")) r = r.substring(1);
        if (r.endsWith("|")) r = r.substring(0, r.length() - 1);
        List<String> out = new ArrayList<>();
        for (String c : r.split("(?<!\\\\)\\|", -1)) out.add(c.trim().replace("\\|", "|"));
        return out;
    }

    static String unmark(String s) {
        return s.replaceAll("\\[([^\\]]*)\\]\\([^)]*\\)", "$1").replaceAll("[*_`]+", "").replace("<br>", " ").trim();
    }

    private static String clip(String s, int n) {
        s = s.trim();
        return s.length() > n ? s.substring(0, n - 1) + "\u2026" : s;
    }
}
