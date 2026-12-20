package dev.harsh.illuminati.spike;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.View;
import android.widget.ImageView;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Pictures on choice cards, loaded only when you tap "Show picture". https only, no redirects, no cookies or
 * sign-in, at most 3 MB and 8 s, decoded small; the view stays hidden unless the picture loads.
 */
final class Images {
    private static final int MAX_BYTES = 3 * 1024 * 1024;
    private static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>(8 * 1024 * 1024) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };
    private static final ExecutorService POOL = Executors.newFixedThreadPool(2);
    private static final Handler UI = new Handler(Looper.getMainLooper());

    static void load(String url, ImageView into, Runnable ok, Runnable failed) {
        if (url == null || !url.startsWith("https://")) { failed.run(); return; }
        into.setTag(url);
        Bitmap hit = CACHE.get(url);
        if (hit != null) { show(into, url, hit, ok, failed); return; }
        POOL.execute(() -> {
            Bitmap b = fetch(url);
            if (b != null) CACHE.put(url, b);
            UI.post(() -> show(into, url, b, ok, failed));
        });
    }

    private static void show(ImageView v, String url, Bitmap b, Runnable ok, Runnable failed) {
        if (!url.equals(v.getTag())) return;
        if (b == null) { failed.run(); return; }
        v.setImageBitmap(b);
        v.setVisibility(View.VISIBLE);
        ok.run();
    }

    private static Bitmap fetch(String url) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            c.setInstanceFollowRedirects(false);  // a redirect could leave https
            c.setUseCaches(false);
            c.setRequestProperty("User-Agent", "Illuminati");
            if (c.getResponseCode() != 200) return null;
            String type = String.valueOf(c.getContentType());
            if (!type.startsWith("image/")) return null;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    if (out.size() > MAX_BYTES) return null;
                }
            }
            byte[] data = out.toByteArray();
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, o);
            int sample = 1;
            while (o.outWidth / sample > 900 || o.outHeight / sample > 900) sample *= 2;
            BitmapFactory.Options d = new BitmapFactory.Options();
            d.inSampleSize = sample;
            return BitmapFactory.decodeByteArray(data, 0, data.length, d);
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }
}
