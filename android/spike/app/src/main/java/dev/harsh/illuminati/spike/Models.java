package dev.harsh.illuminati.spike;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads the model registry (backend/illuminati/presets/models.json, packed as an asset).
 * The app has no model-specific code: every model comes from here.
 */
final class Models {
    static final String ASSET = "models.json";

    static final class Model {
        String id, name, account, version, install;
        String versionShell, loginCheckShell, tokenFile, tokenEnv, logout;
        String settingEnv = "", settingLabel = "", settingFile = "", settingPattern = "", color = "", kind = "model";
        java.util.List<String> mentions = new java.util.ArrayList<>();
        boolean council = true, user = false;
        JSONObject raw;
    }

    static String readAsset(Context ctx) throws IOException {
        try (InputStream in = ctx.getAssets().open(ASSET)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    // ---------- plug and play: your own models, merged over the built-in ones ----------

    /** Your changes from Settings: added or edited entries, hidden built-ins, council on/off. */
    static java.io.File userFile(Context ctx) { return new java.io.File(ctx.getFilesDir(), "models.user.json"); }

    static synchronized JSONObject user(Context ctx) {
        try {
            byte[] b = java.nio.file.Files.readAllBytes(userFile(ctx).toPath());
            return new JSONObject(new String(b, StandardCharsets.UTF_8));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    static synchronized void saveUser(Context ctx, JSONObject u) throws IOException {
        java.io.File f = userFile(ctx), tmp = new java.io.File(f.getPath() + ".tmp");
        java.nio.file.Files.write(tmp.toPath(), u.toString().getBytes(StandardCharsets.UTF_8));
        if (!tmp.renameTo(f)) throw new IOException("couldn't save " + f.getName());
    }

    /**
     * The registry every part of the app and the runtime uses: the built-in models.json, then your entries
     * (same id = replaces it), minus the ones you removed. Your entries carry "user": true, so the engine asks
     * for safety tests on exactly that entry; "council": false keeps a model out of the council.
     */
    static JSONObject merged(Context ctx) throws Exception {
        JSONArray base = new JSONObject(readAsset(ctx)).getJSONArray("models");
        JSONObject u = user(ctx);
        JSONArray mine = u.optJSONArray("models");
        JSONArray hidden = u.optJSONArray("hidden");
        JSONObject council = u.optJSONObject("council");
        java.util.LinkedHashMap<String, JSONObject> all = new java.util.LinkedHashMap<>();
        for (int i = 0; i < base.length(); i++) all.put(base.getJSONObject(i).getString("id"), base.getJSONObject(i));
        for (int i = 0; mine != null && i < mine.length(); i++) {
            JSONObject m = new JSONObject(mine.getJSONObject(i).toString());
            m.put("user", true);
            all.put(m.getString("id"), m);
        }
        for (int i = 0; hidden != null && i < hidden.length(); i++) all.remove(hidden.optString(i));
        JSONArray out = new JSONArray();
        for (JSONObject m : all.values()) {
            if (council != null && council.has(m.getString("id"))) m.put("council", council.getBoolean(m.getString("id")));
            out.put(m);
        }
        return new JSONObject().put("models", out);
    }

    /** Ids shipped with the app (their entries can be edited, removed and restored). */
    static java.util.Set<String> builtInIds(Context ctx) throws Exception {
        JSONArray base = new JSONObject(readAsset(ctx)).getJSONArray("models");
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (int i = 0; i < base.length(); i++) ids.add(base.getJSONObject(i).getString("id"));
        return ids;
    }

    /** Adds or replaces your entry for this id (validated first; see check). */
    static synchronized void put(Context ctx, JSONObject entry) throws Exception {
        String bad = check(entry);
        if (bad != null) throw new IllegalArgumentException(bad);
        JSONObject u = user(ctx);
        JSONArray mine = u.optJSONArray("models");
        JSONArray next = new JSONArray();
        for (int i = 0; mine != null && i < mine.length(); i++)
            if (!mine.getJSONObject(i).optString("id").equals(entry.getString("id"))) next.put(mine.getJSONObject(i));
        next.put(entry);
        u.put("models", next);
        JSONArray hidden = u.optJSONArray("hidden");
        if (hidden != null) {
            JSONArray h2 = new JSONArray();
            for (int i = 0; i < hidden.length(); i++) if (!hidden.optString(i).equals(entry.getString("id"))) h2.put(hidden.optString(i));
            u.put("hidden", h2);
        }
        saveUser(ctx, u);
    }

    /** Removes a model: your own entry goes; a built-in one is hidden (Restore brings it back). */
    static synchronized void remove(Context ctx, String id) throws Exception {
        JSONObject u = user(ctx);
        JSONArray mine = u.optJSONArray("models");
        JSONArray next = new JSONArray();
        for (int i = 0; mine != null && i < mine.length(); i++)
            if (!mine.getJSONObject(i).optString("id").equals(id)) next.put(mine.getJSONObject(i));
        u.put("models", next);
        if (builtInIds(ctx).contains(id)) {
            JSONArray hidden = u.optJSONArray("hidden");
            if (hidden == null) hidden = new JSONArray();
            hidden.put(id);
            u.put("hidden", hidden);
        }
        saveUser(ctx, u);
    }

    /** Undoes every change to the built-in models (your added models stay). */
    static synchronized void restoreBuiltIns(Context ctx) throws Exception {
        JSONObject u = user(ctx);
        java.util.Set<String> built = builtInIds(ctx);
        JSONArray mine = u.optJSONArray("models");
        JSONArray next = new JSONArray();
        for (int i = 0; mine != null && i < mine.length(); i++)
            if (!built.contains(mine.getJSONObject(i).optString("id"))) next.put(mine.getJSONObject(i));
        u.put("models", next);
        u.remove("hidden");
        saveUser(ctx, u);
    }

    static synchronized void setCouncil(Context ctx, String id, boolean on) throws Exception {
        JSONObject u = user(ctx);
        JSONObject c = u.optJSONObject("council");
        if (c == null) c = new JSONObject();
        if (on) c.remove(id); else c.put(id, false);
        u.put("council", c);
        saveUser(ctx, u);
    }

    /**
     * Why an entry can't be saved, or null. Fail closed on the rules that keep the council safe and free:
     * a plain id, a name, how to install and run it, no API-key billing, and the run command as a list.
     */
    static String check(JSONObject e) {
        String id = e.optString("id");
        if (!id.matches("[a-z0-9][a-z0-9_-]{0,23}")) return "The id must be 1 to 24 lowercase letters, digits, - or _.";
        if (e.optString("name").trim().isEmpty()) return "Give the model a name.";
        if (!"tool".equals(e.optString("kind", "model"))) {
            JSONArray cmd = e.optJSONArray("command");
            if (cmd == null || cmd.length() == 0) return "Add the command that asks the model a question.";
        }
        if (e.optString("install").trim().isEmpty()) return "Add the install command.";
        if (e.optJSONArray("version_command") == null) return "Add the version command.";
        String cost = e.optString("cost", "subscription");
        if (!cost.equals("subscription") && !cost.equals("free") && !cost.equals("local"))
            return "Only subscription, free or local models (no paid API keys).";
        String via = e.optString("prompt_via", "arg");
        if (!via.equals("arg") && !via.equals("stdin")) return "prompt_via must be stdin or arg.";
        String color = e.optString("color", "");
        if (!color.isEmpty() && !color.matches("#[0-9A-Fa-f]{6}")) return "Colour must look like #4C8DF6.";
        return null;
    }

    static final String[] RUN_FIELDS = {"command", "prompt_via", "effort_args", "install", "version", "version_command"};

    /**
     * The same fingerprint the engine and the safety tests record (engine.fingerprint): sha256 of Python's
     * json.dumps(run fields, sort_keys=True), first 16 hex digits. A model whose fingerprint differs from its
     * safety result changed since it was tested, so it stays out until tested again.
     */
    static String fingerprint(JSONObject e) {
        java.util.TreeMap<String, Object> keep = new java.util.TreeMap<>();
        for (String k : RUN_FIELDS) keep.put(k, e.opt(k));
        JSONArray img = e.optJSONArray("image_args");
        if (img != null && img.length() > 0) keep.put("image_args", img);
        StringBuilder b = new StringBuilder();
        pyJson(b, keep);
        try {
            byte[] d = java.security.MessageDigest.getInstance("SHA-256").digest(b.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder h = new StringBuilder();
            for (byte x : d) h.append(String.format("%02x", x));
            return h.substring(0, 16);
        } catch (Exception ex) {
            return "";
        }
    }

    /** Python's json.dumps(v, sort_keys=True) with its default separators and ensure_ascii. */
    static void pyJson(StringBuilder b, Object v) {
        if (v == null || v == JSONObject.NULL) { b.append("null"); return; }
        if (v instanceof Boolean) { b.append(((Boolean) v) ? "true" : "false"); return; }
        if (v instanceof Number) { b.append(v.toString()); return; }
        if (v instanceof JSONObject) {
            JSONObject o = (JSONObject) v;
            java.util.TreeMap<String, Object> m = new java.util.TreeMap<>();
            for (java.util.Iterator<String> it = o.keys(); it.hasNext(); ) { String k = it.next(); m.put(k, o.opt(k)); }
            v = m;
        }
        if (v instanceof java.util.Map) {
            b.append('{');
            boolean first = true;
            for (java.util.Map.Entry<?, ?> en : ((java.util.Map<?, ?>) v).entrySet()) {
                if (!first) b.append(", ");
                first = false;
                pyString(b, String.valueOf(en.getKey()));
                b.append(": ");
                pyJson(b, en.getValue());
            }
            b.append('}');
            return;
        }
        if (v instanceof JSONArray) {
            JSONArray a = (JSONArray) v;
            b.append('[');
            for (int i = 0; i < a.length(); i++) { if (i > 0) b.append(", "); pyJson(b, a.opt(i)); }
            b.append(']');
            return;
        }
        pyString(b, String.valueOf(v));
    }

    private static void pyString(StringBuilder b, String s) {
        b.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                case '\b': b.append("\\b"); break;
                case '\f': b.append("\\f"); break;
                default:
                    if (c < 0x20 || c > 0x7e) b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
            }
        }
        b.append('"');
    }

    static final String FREEAPI = "/opt/illuminati/illuminati/freeapi.py";

    /**
     * A free-key model (any OpenAI-compatible chat API with a free tier): runs through the app's own small
     * text-only client, its key saved on the phone by the sign-in step. Kept away from repo code by default,
     * because free tiers may keep prompts.
     */
    static JSONObject freeKeyEntry(String id, String name, String base, String model, String page) throws Exception {
        base = base.trim().replaceAll("/+$", "");
        if (!base.matches("https://[A-Za-z0-9.-]+(:\\d+)?(/\\S*)?")) throw new IllegalArgumentException("The address must start with https://");
        if (model.trim().isEmpty() || model.trim().matches(".*\\s.*")) throw new IllegalArgumentException("Add the model id, with no spaces.");
        String keyFile = "~/.config/illuminati/keys/" + id;
        JSONObject e = new JSONObject();
        e.put("id", id);
        e.put("name", name);
        e.put("account", "Free API key (no card)");
        e.put("sign_in_note", "You'll paste a free API key. It's checked, then saved only on this phone.");
        e.put("install", "true");
        e.put("command", new JSONArray(new String[]{"python3", FREEAPI, "ask", "--base", base, "--model", model.trim(), "--key", id}));
        e.put("prompt_via", "stdin");
        e.put("version_command", new JSONArray(new String[]{"python3", "-c", "import ssl, urllib.request"}));
        e.put("login_command", new JSONArray(new String[]{"python3", FREEAPI, "key", "--base", base, "--key", id, "--page", page.trim()}));
        e.put("login_check", new JSONArray(new String[]{"sh", "-c", "test -s " + keyFile}));
        e.put("logout", "rm -f " + keyFile + " ~/.illuminati/freeapi/" + id + ".json");
        e.put("cost", "free");
        e.put("shares_prompts", true);
        e.put("auth_error_patterns", new JSONArray(new String[]{"unauthorized", "not signed in", "invalid api key"}));
        e.put("quota_error_patterns", new JSONArray(new String[]{"rate limit", "quota", "resource_exhausted", "too many requests"}));
        return e;
    }

    /** Splits a typed command into words, keeping 'single' and "double" quoted parts together. */
    static JSONArray words(String line) {
        JSONArray out = new JSONArray();
        StringBuilder cur = new StringBuilder();
        char quote = 0;
        boolean any = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (quote != 0) {
                if (ch == quote) quote = 0; else cur.append(ch);
            } else if (ch == '\'' || ch == '"') { quote = ch; any = true; }
            else if (Character.isWhitespace(ch)) { if (any || cur.length() > 0) { out.put(cur.toString()); cur.setLength(0); any = false; } }
            else cur.append(ch);
        }
        if (any || cur.length() > 0) out.put(cur.toString());
        return out;
    }

    static List<Model> load(Context ctx) throws Exception {
        JSONArray arr = merged(ctx).getJSONArray("models");
        List<Model> out = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            Model m = new Model();
            m.id = o.getString("id");
            m.name = o.getString("name");
            m.account = o.optString("account", "");
            m.version = o.optString("version", "");
            m.install = o.optString("install", "true");
            m.versionShell = o.has("version_command") ? shell(o.getJSONArray("version_command")) : "true";
            m.loginCheckShell = o.has("login_check") ? shell(o.getJSONArray("login_check")) : "false";
            m.tokenFile = o.optString("login_token_file", "");
            m.tokenEnv = o.optString("token_env", "");
            m.logout = o.optString("logout", "");
            m.color = o.optString("color", "");
            m.kind = o.optString("kind", "model");
            m.council = o.optBoolean("council", true);
            m.user = o.optBoolean("user", false);
            m.raw = o;
            org.json.JSONArray ms = o.optJSONArray("mentions");
            m.mentions.add(m.id.toLowerCase());
            for (int k = 0; ms != null && k < ms.length(); k++) m.mentions.add(ms.optString(k).toLowerCase());
            JSONObject st = o.optJSONObject("setting");
            if (st != null) {
                m.settingEnv = st.optString("env", "");
                m.settingLabel = st.optString("label", "");
                m.settingFile = st.optString("file", "");
                m.settingPattern = st.optString("pattern", "");
            }
            out.add(m);
        }
        return out;
    }

    /** Joins an argv list into one shell command, quoting every argument. */
    static String shell(JSONArray argv) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < argv.length(); i++) {
            if (i > 0) sb.append(' ');
            sb.append('\'').append(argv.getString(i).replace("'", "'\\''")).append('\'');
        }
        return sb.toString();
    }
}
