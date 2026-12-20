package dev.harsh.illuminati.spike;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * Runs the debate engine (python3 -m illuminati.engine in the runtime) for one chat at a time per chat,
 * saves every event as a message, and tells the screens. Lives as long as the app process, so a debate
 * keeps going when you leave the chat.
 */
final class Council {
    interface Listener { void onChange(String chatId); }

    private static Council inst;
    private final Context app;
    private final Runtime runtime;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Map<String, Process> running = new ConcurrentHashMap<>();
    private final Map<String, String> status = new ConcurrentHashMap<>();
    private final Map<String, String> thinking = new ConcurrentHashMap<>();  // chat -> model id working now
    private final Set<Listener> listeners = new CopyOnWriteArraySet<>();

    static synchronized Council get(Context ctx) {
        if (inst == null) inst = new Council(ctx.getApplicationContext());
        return inst;
    }

    private Council(Context app) {
        this.app = app;
        this.runtime = new Runtime(app);
    }

    Runtime runtime() { return runtime; }

    void listen(Listener l) { listeners.add(l); }
    void unlisten(Listener l) { listeners.remove(l); }

    boolean isRunning(String chatId) { return running.containsKey(chatId) || status.containsKey(chatId); }
    String status(String chatId) { return status.getOrDefault(chatId, ""); }
    String thinkingAgent(String chatId) { return thinking.getOrDefault(chatId, ""); }

    /** Models that passed the safety tests (the engine checks this again itself: fail closed). */
    List<String> enabledModels() {
        List<String> out = new ArrayList<>();
        try {
            File caps = new File(runtime.rootfs, "root/.illuminati/capabilities.json");
            JSONObject c = new JSONObject(new String(Files.readAllBytes(caps.toPath()), StandardCharsets.UTF_8));
            for (java.util.Iterator<String> it = c.keys(); it.hasNext(); ) {
                String id = it.next();
                JSONObject m = c.optJSONObject(id);
                if (m != null && m.optBoolean("enabled")) out.add(id);
            }
        } catch (Exception ignored) { }
        return out;
    }

    void ask(String chatId, String text, String mode) { ask(chatId, text, mode, null); }

    void ask(String chatId, String text, String mode, List<String> direct) { ask(chatId, text, mode, direct, false, null); }

    private final Map<String, JSONObject> runInfo = new ConcurrentHashMap<>();  // chat -> facts for its final message

    /**
     * direct: model ids the user @mentioned (only they reply, no debate); null for the full council.
     * allowChanges: only after the user tapped "Make these changes" and confirmed; otherwise code is read-only.
     * task: what the engine is asked (defaults to the text shown in the chat).
     */
    void ask(String chatId, String text, String mode, List<String> direct, boolean allowChanges, String task) {
        if (isRunning(chatId)) return;
        Store st = Store.get(app);
        String context = st.lastFinal(chatId);
        JSONObject user = new JSONObject();
        Store.set(user, "role", "user");
        Store.set(user, "text", text);
        st.addMessage(chatId, user);
        JSONObject proj = st.projectOfChat(chatId);
        JSONObject req = new JSONObject();
        Store.set(req, "task", task != null ? task : text);
        Store.set(req, "instructions", proj == null ? "" : proj.optString("instructions"));
        Store.set(req, "context", context);
        Store.set(req, "mode", mode);
        Store.set(req, "architect", st.setting("architect", "claude"));
        Store.set(req, "history", history(st, chatId));
        if (direct != null) {
            Store.set(req, "direct", new org.json.JSONArray(direct));
            if (proj != null && !proj.optString("repoPath").isEmpty())
                Store.set(req, "repo", proj.optString("repoPath"));  // read-only context for the reply
        }
        if (direct == null && proj != null && !proj.optString("repoPath").isEmpty()) {
            for (String other : allowChanges ? running.keySet() : java.util.Collections.<String>emptySet()) {  // one change at a time per repo
                JSONObject op = st.projectOfChat(other);
                if (op != null && proj.optString("repoPath").equals(op.optString("repoPath"))) {
                    JSONObject f = new JSONObject();
                    Store.set(f, "role", "final");
                    Store.set(f, "state", "FAILED");
                    Store.set(f, "summary", "Another chat is changing this repo right now. Try again when it finishes.");
                    st.addMessage(chatId, f);
                    notifyChange(chatId);
                    return;
                }
            }
            Store.set(req, "repo", proj.optString("repoPath"));
            Store.set(req, "run_id", Long.toString(System.currentTimeMillis(), 36));
            Store.set(req, "allow_changes", allowChanges);
            JSONObject info = new JSONObject();
            Store.set(info, "code_read_only", !allowChanges);
            Store.set(info, "question", text);
            runInfo.put(chatId, info);
        } else {
            JSONObject info = new JSONObject();
            Store.set(info, "question", text);
            runInfo.put(chatId, info);
        }
        status.put(chatId, "Starting the council…");
        notifyChange(chatId);

        new Thread(() -> {
            PowerManager.WakeLock wl = ((PowerManager) app.getSystemService(Context.POWER_SERVICE))
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "illuminati:council");
            wl.acquire(45 * 60 * 1000L);
            boolean finished = false;
            try {
                runtime.refresh();
                Process p = runtime.start("cd /opt/illuminati && exec python3 -m illuminati.engine");
                running.put(chatId, p);
                try (OutputStream os = p.getOutputStream()) {
                    os.write(req.toString().getBytes(StandardCharsets.UTF_8));
                }
                StringBuilder junk = new StringBuilder();
                try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = r.readLine()) != null) {
                        JSONObject ev;
                        try { ev = new JSONObject(line); } catch (Exception notJson) {
                            if (junk.length() < 2000) junk.append(line).append('\n');
                            continue;
                        }
                        finished |= handle(chatId, ev);
                    }
                }
                p.waitFor();
                if (!finished) {
                    JSONObject f = new JSONObject();
                    Store.set(f, "role", "final");
                    Store.set(f, "state", "CANCELLED");
                    Store.set(f, "summary", junk.length() > 0 ? "The council stopped:\n" + junk.toString().trim() : "Stopped.");
                    JSONObject info = runInfo.remove(chatId);
                    if (info != null) Store.set(f, "question", info.optString("question"));
                    st.addMessage(chatId, f);
                }
            } catch (Exception e) {
                JSONObject f = new JSONObject();
                Store.set(f, "role", "final");
                Store.set(f, "state", "FAILED");
                Store.set(f, "summary", "Couldn't start the council: " + e.getMessage());
                st.addMessage(chatId, f);
            } finally {
                running.remove(chatId);
                Store.get(app).markPlansStale();  // limits moved: Home re-reads them next time
                status.remove(chatId);
                thinking.remove(chatId);
                if (wl.isHeld()) wl.release();
                notifyChange(chatId);
            }
        }).start();
    }

    /** Returns true for the final event. */
    private boolean handle(String chatId, JSONObject ev) {
        Store st = Store.get(app);
        switch (ev.optString("event")) {
            case "roles":
                status.put(chatId, "Council ready · " + ev.optString("mode") + " mode");
                break;
            case "usage":
                st.addUsage(ev.optString("agent"), ev);
                return false;
            case "thinking":
                status.put(chatId, ev.optString("name") + " is " + ev.optString("what") + "…");
                thinking.put(chatId, ev.optString("agent"));
                break;
            case "message":
                Store.set(ev, "role", "agent");
                st.addMessage(chatId, ev);
                break;
            case "note":
                JSONObject n = new JSONObject();
                Store.set(n, "role", "note");
                Store.set(n, "text", ev.optString("text"));
                st.addMessage(chatId, n);
                break;
            case "done":
                JSONObject f = new JSONObject();
                Store.set(f, "role", "final");
                Store.set(f, "state", ev.optString("state"));
                Store.set(f, "final", ev.isNull("final") ? "" : ev.optString("final"));
                Store.set(f, "summary", ev.optString("summary"));
                Store.set(f, "resolved", ev.optBoolean("resolved"));
                if (ev.optJSONObject("repo") != null) Store.set(f, "repo", ev.optJSONObject("repo"));
                JSONObject info = runInfo.remove(chatId);
                if (info != null) {
                    if (info.has("code_read_only")) Store.set(f, "code_read_only", info.optBoolean("code_read_only"));
                    Store.set(f, "question", info.optString("question"));
                }
                st.addMessage(chatId, f);
                notifyChange(chatId);
                return true;
            default:
                return false;
        }
        notifyChange(chatId);
        return false;
    }

    /**
     * The last messages of this chat, so a follow-up ("tell me now", "same for Bank Nifty") is understood:
     * your messages, the council's answers, direct replies, and failures. The new message itself is excluded.
     */
    private static org.json.JSONArray history(Store st, String chatId) {
        org.json.JSONArray out = new org.json.JSONArray();
        List<JSONObject> past = st.messages(chatId);
        for (int i = Math.max(0, past.size() - 13); i < past.size() - 1; i++) {
            JSONObject m = past.get(i);
            String role = m.optString("role"), who = null, t = "";
            if ("user".equals(role)) { who = "User"; t = m.optString("text"); }
            else if ("direct".equals(m.optString("kind"))) { who = m.optString("name"); t = m.optString("text"); }
            else if ("final".equals(role) && !"ANSWERED".equals(m.optString("state"))) {
                who = "Council";
                t = m.optString("final").isEmpty() ? "(no answer: " + m.optString("summary") + ")" : m.optString("final");
            }
            if (who == null || t.isEmpty()) continue;
            JSONObject h = new JSONObject();
            Store.set(h, "who", who);
            Store.set(h, "text", t.length() > 1500 ? t.substring(0, 1500) : t);
            out.put(h);
        }
        return out;
    }

    interface Result { void done(JSONObject result); }

    /** Runs a repo command (clone / pull / push / pr) in the runtime; the result comes back on the UI thread. */
    void repoCommand(Result cb, String... args) {
        new Thread(() -> {
            StringBuilder cmd = new StringBuilder("cd /opt/illuminati && python3 -m illuminati.repo");
            for (String a : args) cmd.append(" '").append(a.replace("'", "'\\''")).append("'");
            final StringBuilder last = new StringBuilder();
            JSONObject out;
            try {
                runtime.refresh();
                runtime.run(cmd.toString(), line -> { if (line.trim().startsWith("{")) { last.setLength(0); last.append(line); } });
                out = new JSONObject(last.length() > 0 ? last.toString() : "{\"ok\":false,\"error\":\"no answer\"}");
            } catch (Exception e) {
                out = new JSONObject();
                Store.set(out, "ok", false);
                Store.set(out, "error", String.valueOf(e.getMessage()));
            }
            JSONObject res = out;
            ui.post(() -> cb.done(res));
        }).start();
    }

    /** Runs a shell command in the runtime and returns its output lines (for gh status / repo list). */
    void shell(String command, Result cb) {
        new Thread(() -> {
            JSONObject out = new JSONObject();
            org.json.JSONArray lines = new org.json.JSONArray();
            int rc;
            try { rc = runtime.run(command, l -> lines.put(l)); } catch (Exception e) { rc = -1; }
            Store.set(out, "rc", rc);
            Store.set(out, "lines", lines);
            ui.post(() -> cb.done(out));
        }).start();
    }

    private volatile boolean refreshingPlans;

    boolean refreshingPlans() { return refreshingPlans; }

    /** Asks each model's own tool for plan and limits (rarely: on Home, after a debate, or on Refresh). */
    void refreshPlans(List<String> ids, Runnable done) {
        if (refreshingPlans || ids.isEmpty()) return;
        refreshingPlans = true;
        new Thread(() -> {
            StringBuilder cmd = new StringBuilder("cd /opt/illuminati && python3 -m illuminati.usage");
            for (String id : ids) cmd.append(" '").append(id.replaceAll("[^A-Za-z0-9_-]", "")).append("'");
            try {
                runtime.refresh();
                runtime.run(cmd.toString(), line -> {
                    try {
                        JSONObject r = new JSONObject(line);
                        if (r.has("model")) Store.get(app).setPlan(r.optString("model"), r);
                    } catch (Exception ignored) { }
                });
            } catch (Exception ignored) {
            } finally {
                refreshingPlans = false;
                ui.post(done);
            }
        }).start();
    }

    void stop(String chatId) {
        Process p = running.get(chatId);
        if (p != null) p.destroy();
    }

    private void notifyChange(String chatId) {
        ui.post(() -> { for (Listener l : listeners) l.onChange(chatId); });
    }
}
