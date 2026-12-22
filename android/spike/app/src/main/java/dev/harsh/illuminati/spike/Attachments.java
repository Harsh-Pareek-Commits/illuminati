package dev.harsh.illuminati.spike;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Files you attach in a chat, turned into what the council can read, and saved in the runtime under
 * ~/.illuminati/attachments/<chat>/ (the only folder the engine reads attachments from):
 * - pictures: resized to at most 1600 px, JPEG (fewer tokens for the models that see pictures)
 * - videos: 6 stills spread over the video (no model here takes video itself)
 * - PDFs: the first 5 pages as pictures (no PDF text reader in the runtime yet)
 * - text and code files: the text, up to 200 KB
 * Anything else is refused with a reason. Each entry: {"name", "kind": "image"|"text", "path" (runtime), "label"}.
 */
final class Attachments {
    static final int MAX_SIDE = 1600, VIDEO_STILLS = 6, PDF_PAGES = 5, TEXT_MAX = 200_000;
    private static final String[] TEXT_EXT = {".txt", ".md", ".csv", ".tsv", ".json", ".yaml", ".yml", ".xml",
            ".html", ".htm", ".css", ".js", ".ts", ".tsx", ".jsx", ".py", ".java", ".kt", ".kts", ".go", ".rs",
            ".c", ".h", ".cpp", ".hpp", ".cs", ".rb", ".php", ".swift", ".sh", ".sql", ".log", ".ini", ".toml",
            ".gradle", ".properties", ".env.example", ".dart", ".lua", ".r", ".scala", ".vue", ".svelte"};

    static final class Refused extends Exception {
        Refused(String why) { super(why); }
    }

    /** The folder for one chat's attachments, as the app sees it, and as the runtime sees it. */
    static File dir(Runtime rt, String chatId) {
        return new File(rt.rootfs, "root/.illuminati/attachments/" + chatId.replaceAll("[^A-Za-z0-9_-]", ""));
    }

    static String runtimePath(Runtime rt, File f) {
        return "/" + rt.rootfs.toPath().relativize(f.toPath()).toString();
    }

    /** The app's own file for a runtime path we wrote (for thumbnails), or null. */
    static File local(Runtime rt, String runtimePath) {
        if (runtimePath == null || !runtimePath.startsWith("/root/.illuminati/attachments/") || runtimePath.contains(".."))
            return null;
        return new File(rt.rootfs, runtimePath.substring(1));
    }

    static List<JSONObject> add(Context ctx, Runtime rt, String chatId, Uri uri) throws Exception {
        ContentResolver cr = ctx.getContentResolver();
        String name = displayName(cr, uri);
        String type = String.valueOf(cr.getType(uri)).toLowerCase(Locale.ROOT);
        String lower = name.toLowerCase(Locale.ROOT);
        File d = dir(rt, chatId);
        if (!d.isDirectory() && !d.mkdirs()) throw new Refused("couldn't save " + name);
        String stem = System.currentTimeMillis() + "-" + name.replaceAll("[^A-Za-z0-9._-]", "_");
        if (stem.length() > 80) stem = stem.substring(0, 80);
        List<JSONObject> out = new ArrayList<>();
        if (type.startsWith("image/")) {
            Bitmap b = decodeImage(cr, uri);
            if (b == null) throw new Refused(name + " isn't a picture this phone can open");
            out.add(entry(name, "image", saveJpeg(b, new File(d, stem + ".jpg")), rt, name));
        } else if (type.startsWith("video/")) {
            MediaMetadataRetriever r = new MediaMetadataRetriever();
            try {
                r.setDataSource(ctx, uri);
                long ms = Long.parseLong(String.valueOf(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)));
                for (int i = 0; i < VIDEO_STILLS; i++) {
                    long at = ms * (2L * i + 1) / (2L * VIDEO_STILLS);  // middle of each sixth
                    Bitmap b = r.getFrameAtTime(at * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                    if (b == null) continue;
                    String label = name + " at " + (at / 60000) + ":" + String.format(Locale.US, "%02d", (at / 1000) % 60);
                    out.add(entry(name, "image", saveJpeg(b, new File(d, stem + "-" + i + ".jpg")), rt, label));
                }
            } catch (NumberFormatException e) {
                throw new Refused("couldn't read the length of " + name);
            } finally {
                r.release();
            }
            if (out.isEmpty()) throw new Refused("couldn't take stills from " + name);
        } else if (type.equals("application/pdf") || lower.endsWith(".pdf")) {
            try (ParcelFileDescriptor pfd = cr.openFileDescriptor(uri, "r");
                 PdfRenderer pdf = new PdfRenderer(pfd)) {
                int pages = Math.min(PDF_PAGES, pdf.getPageCount());
                for (int i = 0; i < pages; i++) {
                    try (PdfRenderer.Page p = pdf.openPage(i)) {
                        int w = 1240, h = Math.max(1, Math.round(w * (float) p.getHeight() / p.getWidth()));
                        Bitmap b = Bitmap.createBitmap(w, Math.min(h, 2400), Bitmap.Config.ARGB_8888);
                        new Canvas(b).drawColor(Color.WHITE);
                        p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                        out.add(entry(name, "image", saveJpeg(b, new File(d, stem + "-p" + (i + 1) + ".jpg")), rt,
                                name + ", page " + (i + 1) + (pdf.getPageCount() > pages && i == pages - 1
                                        ? " (first " + pages + " of " + pdf.getPageCount() + ")" : "")));
                    }
                }
            } catch (SecurityException | java.io.IOException e) {
                throw new Refused(name + " couldn't be opened (it may be password-protected)");
            }
        } else if (type.startsWith("text/") || type.contains("json") || type.contains("xml") || type.contains("javascript")
                || endsWithAny(lower, TEXT_EXT)) {
            byte[] data = read(cr, uri, TEXT_MAX + 1);
            boolean cut = data.length > TEXT_MAX;
            String text = new String(data, 0, Math.min(data.length, TEXT_MAX), java.nio.charset.StandardCharsets.UTF_8);
            if (text.indexOf('\u0000') >= 0) throw new Refused(name + " isn't a text file");
            File f = new File(d, stem + ".txt");
            try (FileOutputStream o = new FileOutputStream(f)) {
                o.write(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            out.add(entry(name, "text", f, rt, name + (cut ? " (first 200 KB)" : "")));
        } else {
            throw new Refused(name + " can't be read by the council. Pictures, videos (as stills), PDFs (as page "
                    + "pictures) and text or code files work.");
        }
        return out;
    }

    private static JSONObject entry(String name, String kind, File f, Runtime rt, String label) {
        JSONObject o = new JSONObject();
        Store.set(o, "name", name);
        Store.set(o, "kind", kind);
        Store.set(o, "path", runtimePath(rt, f));
        Store.set(o, "label", label);
        return o;
    }

    private static Bitmap decodeImage(ContentResolver cr, Uri uri) throws Exception {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        try (InputStream in = cr.openInputStream(uri)) { BitmapFactory.decodeStream(in, null, o); }
        if (o.outWidth <= 0 || o.outHeight <= 0) return null;
        int sample = 1;
        while (Math.max(o.outWidth, o.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2;
        BitmapFactory.Options d = new BitmapFactory.Options();
        d.inSampleSize = sample;
        try (InputStream in = cr.openInputStream(uri)) { return BitmapFactory.decodeStream(in, null, d); }
    }

    private static File saveJpeg(Bitmap b, File f) throws Exception {
        int side = Math.max(b.getWidth(), b.getHeight());
        if (side > MAX_SIDE) {
            float k = (float) MAX_SIDE / side;
            b = Bitmap.createScaledBitmap(b, Math.round(b.getWidth() * k), Math.round(b.getHeight() * k), true);
        }
        try (FileOutputStream o = new FileOutputStream(f)) { b.compress(Bitmap.CompressFormat.JPEG, 85, o); }
        return f;
    }

    private static byte[] read(ContentResolver cr, Uri uri, int max) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = cr.openInputStream(uri)) {
            byte[] buf = new byte[16384];
            int n;
            while (in != null && (n = in.read(buf)) > 0 && out.size() < max) out.write(buf, 0, Math.min(n, max - out.size()));
        }
        return out.toByteArray();
    }

    private static String displayName(ContentResolver cr, Uri uri) {
        try (Cursor c = cr.query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String n = c.getString(0);
                if (n != null && !n.trim().isEmpty()) return n.trim();
            }
        } catch (Exception ignored) { }
        String last = uri.getLastPathSegment();
        return last == null ? "file" : last;
    }

    private static boolean endsWithAny(String s, String[] ends) {
        for (String e : ends) if (s.endsWith(e)) return true;
        return false;
    }

    static JSONArray toArray(List<JSONObject> list) {
        JSONArray a = new JSONArray();
        for (JSONObject o : list) a.put(o);
        return a;
    }
}
