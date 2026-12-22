package dev.harsh.illuminati.spike;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * Connectors (MCP servers) as the app stores them, for backend/illuminati/connectors.py:
 * settings in ~/.illuminati/connectors.json, each token alone in ~/.config/illuminati/connectors/<id>, both
 * inside the app's private storage and readable by the app only. Tokens are never shown again after saving.
 */
final class Connectors {
    static final String ID_RE = "[a-z0-9][a-z0-9_-]{0,31}";

    private static File config(Runtime rt) { return new File(rt.rootfs, "root/.illuminati/connectors.json"); }

    private static File tokenFile(Runtime rt, String id) {
        return new File(rt.rootfs, "root/.config/illuminati/connectors/" + id);
    }

    static synchronized JSONArray load(Runtime rt) {
        try {
            return new JSONObject(new String(Files.readAllBytes(config(rt).toPath()), StandardCharsets.UTF_8))
                    .optJSONArray("connectors");
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    static synchronized void save(Runtime rt, JSONArray all) throws Exception {
        File f = config(rt);
        f.getParentFile().mkdirs();
        File tmp = new File(f.getPath() + ".tmp");
        try (FileOutputStream o = new FileOutputStream(tmp)) {
            o.write(new JSONObject().put("connectors", all).toString(1).getBytes(StandardCharsets.UTF_8));
        }
        privateFile(tmp);
        if (!tmp.renameTo(f)) throw new IllegalStateException("couldn't save connectors");
    }

    static boolean anyEnabled(Runtime rt) {
        JSONArray a = load(rt);
        for (int i = 0; a != null && i < a.length(); i++)
            if (a.optJSONObject(i) != null && a.optJSONObject(i).optBoolean("enabled", true)) return true;
        return false;
    }

    static List<JSONObject> list(Runtime rt) {
        List<JSONObject> out = new ArrayList<>();
        JSONArray a = load(rt);
        for (int i = 0; a != null && i < a.length(); i++) if (a.optJSONObject(i) != null) out.add(a.optJSONObject(i));
        return out;
    }

    /** Adds a server. The URL must be https; the token (optional) is saved on its own and never shown again. */
    static String add(Runtime rt, String name, String url, String token) throws Exception {
        url = url.trim();
        if (!url.matches("https://[A-Za-z0-9.-]+(:\\d+)?(/\\S*)?")) throw new IllegalArgumentException("The address must start with https://");
        if (name.trim().isEmpty()) throw new IllegalArgumentException("Give the connector a name.");
        String base = name.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
        if (base.isEmpty()) base = "connector";
        if (base.length() > 24) base = base.substring(0, 24);
        JSONArray all = load(rt);
        String id = base;
        for (int n = 2; find(all, id) != null; n++) id = base + "-" + n;
        if (token != null && !token.trim().isEmpty()) {
            File t = tokenFile(rt, id);
            t.getParentFile().mkdirs();
            try (FileOutputStream o = new FileOutputStream(t)) { o.write(token.trim().getBytes(StandardCharsets.UTF_8)); }
            privateFile(t);
        }
        JSONObject c = new JSONObject();
        c.put("id", id).put("name", name.trim()).put("url", url).put("enabled", true).put("tools", new JSONArray());
        all.put(c);
        save(rt, all);
        return id;
    }

    static void remove(Runtime rt, String id) throws Exception {
        JSONArray all = load(rt), keep = new JSONArray();
        for (int i = 0; i < all.length(); i++) if (!id.equals(all.optJSONObject(i).optString("id"))) keep.put(all.optJSONObject(i));
        save(rt, keep);
        File t = tokenFile(rt, id);
        if (t.exists() && !t.delete()) throw new IllegalStateException("couldn't delete the token");
    }

    static void setEnabled(Runtime rt, String id, boolean on) throws Exception {
        JSONArray all = load(rt);
        JSONObject c = find(all, id);
        if (c != null) { c.put("enabled", on); save(rt, all); }
    }

    /** mode: auto (runs by itself), ask (waits for your OK in the chat) or off. */
    static void setMode(Runtime rt, String id, String tool, String mode) throws Exception {
        JSONArray all = load(rt);
        JSONObject c = find(all, id);
        if (c == null) return;
        JSONArray tools = c.optJSONArray("tools");
        for (int i = 0; tools != null && i < tools.length(); i++)
            if (tool.equals(tools.optJSONObject(i).optString("name"))) tools.optJSONObject(i).put("mode", mode);
        save(rt, all);
    }

    /** What a tool does now, with the same default as connectors.py: auto only when the server marks it read-only. */
    static String modeOf(JSONObject tool) {
        String m = tool.optString("mode", "");
        if (m.equals("auto") || m.equals("ask") || m.equals("off")) return m;
        return tool.optBoolean("read_only") ? "auto" : "ask";
    }

    static JSONObject find(JSONArray all, String id) {
        for (int i = 0; all != null && i < all.length(); i++)
            if (id.equals(all.optJSONObject(i).optString("id"))) return all.optJSONObject(i);
        return null;
    }

    private static void privateFile(File f) {
        f.setReadable(false, false);
        f.setReadable(true, true);
        f.setWritable(false, false);
        f.setWritable(true, true);
    }
}
