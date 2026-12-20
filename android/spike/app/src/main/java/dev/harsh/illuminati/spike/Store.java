package dev.harsh.illuminati.spike;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Projects, their chats and messages, plus small settings. One JSON file in app-private storage,
 * written atomically. Every method is synchronized: the council thread appends while the UI reads.
 */
final class Store {
    private static Store inst;
    private final File file;
    private JSONObject root;

    static synchronized Store get(Context ctx) {
        if (inst == null) inst = new Store(ctx.getApplicationContext());
        return inst;
    }

    private Store(Context ctx) {
        file = new File(ctx.getFilesDir(), "store.json");
        try {
            root = new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
        } catch (Exception e) {
            root = new JSONObject();
        }
        if (root.optJSONArray("projects") == null) set(root, "projects", new JSONArray());
        if (root.optJSONObject("settings") == null) set(root, "settings", new JSONObject());
        if (projects().isEmpty()) newProject("General", "");
    }

    // ---------- projects ----------

    synchronized List<JSONObject> projects() {
        List<JSONObject> out = new ArrayList<>();
        JSONArray a = root.optJSONArray("projects");
        for (int i = 0; i < a.length(); i++) out.add(a.optJSONObject(i));
        return out;
    }

    synchronized JSONObject project(String id) {
        for (JSONObject p : projects()) if (p.optString("id").equals(id)) return p;
        return null;
    }

    synchronized JSONObject newProject(String name, String instructions) {
        JSONObject p = new JSONObject();
        set(p, "id", UUID.randomUUID().toString());
        set(p, "name", name);
        set(p, "instructions", instructions);
        set(p, "updated", System.currentTimeMillis());
        set(p, "chats", new JSONArray());
        root.optJSONArray("projects").put(p);
        save();
        return p;
    }

    synchronized void updateProject(String id, String name, String instructions) {
        JSONObject p = project(id);
        if (p == null) return;
        set(p, "name", name);
        set(p, "instructions", instructions);
        save();
    }

    /** Connects (or, with null repo, disconnects) a GitHub repo to a project. */
    synchronized void setRepo(String id, String repo, String path, String branch) {
        JSONObject p = project(id);
        if (p == null) return;
        if (repo == null) { p.remove("repo"); p.remove("repoPath"); p.remove("branch"); p.remove("sync"); }
        else { set(p, "repo", repo); set(p, "repoPath", path); set(p, "branch", branch); }
        save();
    }

    /** The last auto-sync result for every project using this repo copy (shown on the code card and in chats). */
    synchronized void setSync(String repoPath, JSONObject result) {
        if (repoPath == null || repoPath.isEmpty()) return;
        boolean any = false;
        for (JSONObject p : projects()) {
            if (!repoPath.equals(p.optString("repoPath"))) continue;
            set(p, "sync", result);
            any = true;
        }
        if (any) save();
    }

    synchronized void deleteProject(String id) {
        JSONArray a = root.optJSONArray("projects");
        for (int i = 0; i < a.length(); i++)
            if (a.optJSONObject(i).optString("id").equals(id)) { a.remove(i); break; }
        if (a.length() == 0) newProject("General", "");
        save();
    }

    // ---------- chats ----------

    synchronized List<JSONObject> chats(String projectId) {
        List<JSONObject> out = new ArrayList<>();
        JSONObject p = project(projectId);
        if (p == null) return out;
        JSONArray a = p.optJSONArray("chats");
        for (int i = a.length() - 1; i >= 0; i--) out.add(a.optJSONObject(i)); // newest first
        return out;
    }

    synchronized JSONObject chat(String chatId) {
        for (JSONObject p : projects()) {
            JSONArray a = p.optJSONArray("chats");
            for (int i = 0; i < a.length(); i++)
                if (a.optJSONObject(i).optString("id").equals(chatId)) return a.optJSONObject(i);
        }
        return null;
    }

    synchronized JSONObject projectOfChat(String chatId) {
        for (JSONObject p : projects()) {
            JSONArray a = p.optJSONArray("chats");
            for (int i = 0; i < a.length(); i++)
                if (a.optJSONObject(i).optString("id").equals(chatId)) return p;
        }
        return null;
    }

    synchronized JSONObject newChat(String projectId) {
        JSONObject c = new JSONObject();
        set(c, "id", UUID.randomUUID().toString());
        set(c, "title", "New chat");
        set(c, "updated", System.currentTimeMillis());
        set(c, "messages", new JSONArray());
        project(projectId).optJSONArray("chats").put(c);
        save();
        return c;
    }

    synchronized void deleteChat(String chatId) {
        JSONObject p = projectOfChat(chatId);
        if (p == null) return;
        JSONArray a = p.optJSONArray("chats");
        for (int i = 0; i < a.length(); i++)
            if (a.optJSONObject(i).optString("id").equals(chatId)) { a.remove(i); break; }
        save();
    }

    /** A copy of the chat's messages, safe to read while the council keeps appending. */
    synchronized List<JSONObject> messages(String chatId) {
        List<JSONObject> out = new ArrayList<>();
        JSONObject c = chat(chatId);
        if (c == null) return out;
        JSONArray a = c.optJSONArray("messages");
        for (int i = 0; i < a.length(); i++) {
            try { out.add(new JSONObject(a.optJSONObject(i).toString())); } catch (JSONException ignored) { }
        }
        return out;
    }

    synchronized void addMessage(String chatId, JSONObject msg) {
        JSONObject c = chat(chatId);
        if (c == null) return;
        set(msg, "at", System.currentTimeMillis());
        c.optJSONArray("messages").put(msg);
        set(c, "updated", System.currentTimeMillis());
        if ("New chat".equals(c.optString("title")) && "user".equals(msg.optString("role"))) {
            String t = msg.optString("text").replaceAll("\\s+", " ").trim();
            set(c, "title", t.length() > 48 ? t.substring(0, 48) + "…" : t);
        }
        JSONObject p = projectOfChat(chatId);
        if (p != null) set(p, "updated", System.currentTimeMillis());
        save();
    }

    /** Adds or changes one field of a message, found by its timestamp. */
    synchronized void patchMessage(String chatId, long at, String key, Object value) {
        JSONObject c = chat(chatId);
        if (c == null) return;
        JSONArray a = c.optJSONArray("messages");
        for (int i = 0; i < a.length(); i++) {
            JSONObject m = a.optJSONObject(i);
            if (m.optLong("at") == at) { set(m, key, value); save(); return; }
        }
    }

    /** The last final answer in this chat, passed to the next question as context. */
    synchronized String lastFinal(String chatId) {
        List<JSONObject> m = messages(chatId);
        for (int i = m.size() - 1; i >= 0; i--)
            if ("final".equals(m.get(i).optString("role")) && !m.get(i).optString("final").isEmpty())
                return m.get(i).optString("final");
        return "";
    }

    // ---------- usage ----------

    /** Counts one model call for today, and keeps the newest plan-limit info the model reported. */
    synchronized void addUsage(String model, JSONObject ev) {
        JSONObject all = root.optJSONObject("usage");
        if (all == null) { all = new JSONObject(); set(root, "usage", all); }
        JSONObject u = all.optJSONObject(model);
        String today = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(new java.util.Date());
        if (u == null || !today.equals(u.optString("day"))) {
            JSONObject fresh = new JSONObject();
            set(fresh, "day", today);
            if (u != null && u.has("limits")) set(fresh, "limits", u.opt("limits"));
            if (u != null && u.has("limitsAt")) set(fresh, "limitsAt", u.optLong("limitsAt"));
            u = fresh;
            set(all, model, u);
        }
        set(u, "calls", u.optInt("calls") + 1);
        set(u, "input", u.optLong("input") + ev.optLong("input"));
        set(u, "output", u.optLong("output") + ev.optLong("output"));
        if (ev.optJSONArray("limits") != null) { set(u, "limits", ev.optJSONArray("limits")); set(u, "limitsAt", System.currentTimeMillis()); }
        save();
    }

    /** The newest plan-and-limits report for a model (from its own tool). */
    synchronized void setPlan(String model, JSONObject report) {
        JSONObject all = root.optJSONObject("plans");
        if (all == null) { all = new JSONObject(); set(root, "plans", all); }
        set(all, model, report);
        set(root, "plansAt", System.currentTimeMillis());
        save();
    }

    synchronized JSONObject plan(String model) {
        JSONObject all = root.optJSONObject("plans");
        JSONObject p = all == null ? null : all.optJSONObject(model);
        try { return p == null ? new JSONObject() : new JSONObject(p.toString()); } catch (JSONException e) { return new JSONObject(); }
    }

    synchronized long plansAt() { return root.optLong("plansAt"); }

    synchronized void markPlansStale() { set(root, "plansAt", 0L); save(); }

    synchronized JSONObject usage(String model) {
        JSONObject all = root.optJSONObject("usage");
        JSONObject u = all == null ? null : all.optJSONObject(model);
        try { return u == null ? new JSONObject() : new JSONObject(u.toString()); } catch (JSONException e) { return new JSONObject(); }
    }

    // ---------- settings ----------

    synchronized String setting(String key, String def) {
        return root.optJSONObject("settings").optString(key, def);
    }

    synchronized void setSetting(String key, String value) {
        set(root.optJSONObject("settings"), key, value);
        save();
    }

    // ---------- io ----------

    private void save() {
        File tmp = new File(file.getPath() + ".tmp");
        try (FileOutputStream os = new FileOutputStream(tmp)) {
            os.write(root.toString().getBytes(StandardCharsets.UTF_8));
            os.getFD().sync();
        } catch (IOException e) {
            return;
        }
        //noinspection ResultOfMethodCallIgnored
        tmp.renameTo(file);
    }

    static void set(JSONObject o, String k, Object v) {
        try { o.put(k, v); } catch (JSONException ignored) { }
    }
}
