package dev.harsh.illuminati.spike;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Prepares a screen a model built (HTML and CSS) for the chat's WebView: scripts and frames removed (the WebView
 * runs none anyway), a viewport set so the page is laid out at the width it was designed for (390 px for a phone
 * unless the page says otherwise). Pure Java, no Android, so it can be checked anywhere.
 */
final class Screens {
    static final int PHONE = 390;
    private static final Pattern SCRIPT = Pattern.compile("(?is)<script\\b.*?(</script\\s*>|$)");
    private static final Pattern FRAME = Pattern.compile("(?is)<(iframe|frame|object|embed)\\b[^>]*>(.*?</\\1\\s*>)?");
    private static final Pattern REFRESH = Pattern.compile("(?is)<meta[^>]+http-equiv\\s*=\\s*[\"']?refresh[^>]*>");
    private static final Pattern VIEWPORT = Pattern.compile("(?is)<meta[^>]+name\\s*=\\s*[\"']?viewport[^>]*>");
    private static final Pattern WIDTH = Pattern.compile("(?i)width\\s*=\\s*(\\d{3,4})");

    private Screens() { }

    static String page(String html) {
        String h = html == null ? "" : html;
        h = SCRIPT.matcher(h).replaceAll("");
        h = FRAME.matcher(h).replaceAll("");
        h = REFRESH.matcher(h).replaceAll("");
        Matcher vp = VIEWPORT.matcher(h);
        String meta = "<meta name=\"viewport\" content=\"width=" + PHONE + "\">";
        if (vp.find()) {
            Matcher w = WIDTH.matcher(vp.group());
            int width = w.find() ? clamp(Integer.parseInt(w.group(1))) : PHONE;
            h = h.substring(0, vp.start()) + "<meta name=\"viewport\" content=\"width=" + width + "\">" + h.substring(vp.end());
        } else {
            String lower = h.toLowerCase(Locale.ROOT);
            int head = lower.indexOf("<head");
            int headEnd = head >= 0 ? h.indexOf('>', head) : -1;
            if (headEnd >= 0) h = h.substring(0, headEnd + 1) + meta + h.substring(headEnd + 1);
            else h = "<!doctype html><html><head><meta charset=\"utf-8\">" + meta + "</head><body style=\"margin:0\">" + h + "</body></html>";
        }
        return h;
    }

    /** The CSS width the page is laid out at (from its viewport, as set by page()). */
    static int viewportWidth(String page) {
        Matcher vp = VIEWPORT.matcher(page == null ? "" : page);
        if (!vp.find()) return PHONE;
        Matcher w = WIDTH.matcher(vp.group());
        return w.find() ? clamp(Integer.parseInt(w.group(1))) : PHONE;
    }

    private static int clamp(int w) {
        return Math.max(320, Math.min(1600, w));
    }
}
