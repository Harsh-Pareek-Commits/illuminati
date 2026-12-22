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
    interface Listener {
        void onChange(String chatId);
        /** A repo copy started or finished syncing with GitHub. */
        default void onRepoSync(String repoPath) { }
    }

    private static Council inst;
    private final Context app;
    private final Runtime runtime;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Map<String, Process> running = new ConcurrentHashMap<>();
    private final Map<String, String> status = new ConcurrentHashMap<>();
    private final Map<String, String> thinking = new ConcurrentHashMap<>();  // chat -> model id working now
    private final Set<Listener> listeners = new CopyOnWriteArraySet<>();
    private final Map<String, Object> repoLocks = new ConcurrentHashMap<>();       // one git operation per repo copy
    private final Set<String> syncing = ConcurrentHashMap.newKeySet();
    private final Set<String> changing = ConcurrentHashMap.newKeySet();             // repo copies with a change run
    private final Map<String, Long> lastSync = new ConcurrentHashMap<>();           // repo copy -> last good sync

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

    /**
     * The council: models that passed the safety tests and are switched on in Settings, in registry order.
     * Mirrors the engine's rule (which checks again itself: fail closed). A model you added or edited counts
     * only once its tests ran on that exact entry.
     */
    List<String> enabledModels() {
        List<String> out = new ArrayList<>();
        try {
            JSONObject c = caps();
            for (Models.Model m : Models.load(app)) {
                JSONObject t = c.optJSONObject(m.id);
                if (t == null || !t.optBoolean("enabled") || !m.council || "tool".equals(m.kind)) continue;
                if (!tested(m, t)) continue;
                out.add(m.id);
            }
        } catch (Exception ignored) { }
        return out;
    }

    /** Same rule as engine.usable: the safety result's fingerprint must match the entry as it is now. */
    static boolean tested(Models.Model m, JSONObject t) {
        if (t == null || !t.optBoolean("enabled")) return false;
        if (t.has("fingerprint")) return t.optString("fingerprint").equals(Models.fingerprint(m.raw));
        return !m.user;
    }

    /** Safety results per model (written by the in-app safety tests). */
    JSONObject caps() {
        try {
            File f = new File(runtime.rootfs, "root/.illuminati/capabilities.json");
            return new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    /** After a model's entry changes in Settings, its old safety pass no longer counts: it must be tested again. */
    void forgetTests(String id) {
        try {
            File f = new File(runtime.rootfs, "root/.illuminati/capabilities.json");
            if (!f.exists()) return;
            JSONObject c = caps();
            JSONObject t = c.optJSONObject(id);
            if (t == null) return;
            t.put("enabled", false);
            t.put("note", "changed in Settings: run the safety tests again");
            Files.write(f.toPath(), c.toString(2).getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) { }
    }

    /** Rewrites the runtime's registry after a change in Settings. */
    void registryChanged() {
        if (!runtime.isExtracted()) return;  // refresh() writes it once the runtime is set up
        new Thread(() -> { try { runtime.writeRegistry(); } catch (Exception ignored) { } }).start();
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
        ask(chatId, text, mode, direct, allowChanges, task, null);
    }

    /** attachments: files from the chat box (Attachments.add), kept on your message and sent to the engine. */
    void ask(String chatId, String text, String mode, List<String> direct, boolean allowChanges, String task,
             org.json.JSONArray attachments) {
        ask(chatId, text, mode, direct, allowChanges, task, attachments, null);
    }

    /** approvedCalls: connector calls you allowed on an earlier card; they run first, exactly as shown. */
    void ask(String chatId, String text, String mode, List<String> direct, boolean allowChanges, String task,
             org.json.JSONArray attachments, org.json.JSONArray approvedCalls) {
        if (isRunning(chatId)) return;
        boolean hasFiles = attachments != null && attachments.length() > 0;
        Store st = Store.get(app);
        String context = st.lastFinal(chatId);
        JSONObject user = new JSONObject();
        Store.set(user, "role", "user");
        Store.set(user, "text", text);
        if (hasFiles) Store.set(user, "attachments", attachments);
        st.addMessage(chatId, user);
        JSONObject proj = st.projectOfChat(chatId);
        JSONObject req = new JSONObject();
        Store.set(req, "task", task != null ? task : text);
        Store.set(req, "question", text);
        org.json.JSONArray sendFiles = withEarlierPictures(st, chatId, attachments);
        if (sendFiles.length() > 0) Store.set(req, "attachments", sendFiles);
        if (Connectors.anyEnabled(runtime)) Store.set(req, "use_connectors", true);
        if (approvedCalls != null && approvedCalls.length() > 0) Store.set(req, "approved_calls", approvedCalls);
        Store.set(req, "instructions", proj == null ? "" : proj.optString("instructions"));
        Store.set(req, "context", context);
        Store.set(req, "mode", mode);
        Store.set(req, "architect", st.setting("architect", "claude"));
        // Settings -> Council roles: picked critics (none = all others), each model's role, rules for everyone
        org.json.JSONArray critics = new org.json.JSONArray();
        for (String c : st.setting("critics", "").split(",")) if (!c.trim().isEmpty()) critics.put(c.trim());
        if (critics.length() > 0) Store.set(req, "critics", critics);
        String rules = st.setting("councilRules", "").trim();
        if (!rules.isEmpty()) Store.set(req, "rules", rules);
        try {
            JSONObject roles = new JSONObject(st.setting("roles", "{}"));
            if (roles.length() > 0) Store.set(req, "roles", roles);
        } catch (Exception ignored) { }
        Store.set(req, "history", history(st, chatId));
        Store.set(req, "earlier", earlier(st, chatId));          // index of turns before the recent messages
        if (proj != null) Store.set(req, "project_memory", projectMemory(st, proj, chatId));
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
            if (hasFiles) Store.set(info, "attachments", attachments);
            if (direct != null) Store.set(info, "direct", new org.json.JSONArray(direct));
            if (approvedCalls != null) Store.set(info, "approved_calls", approvedCalls);
            if (task != null) Store.set(info, "task", task);
            runInfo.put(chatId, info);
        } else {
            JSONObject info = new JSONObject();
            Store.set(info, "question", text);
            if (hasFiles) Store.set(info, "attachments", attachments);
            if (direct != null) Store.set(info, "direct", new org.json.JSONArray(direct));
            if (approvedCalls != null) Store.set(info, "approved_calls", approvedCalls);
            if (task != null) Store.set(info, "task", task);
            runInfo.put(chatId, info);
        }
        status.put(chatId, "Starting the council…");
        notifyChange(chatId);
        final String repoPath = req.optString("repo", "");
        final boolean changeRun = allowChanges && !repoPath.isEmpty();

        new Thread(() -> {
            PowerManager.WakeLock wl = ((PowerManager) app.getSystemService(Context.POWER_SERVICE))
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "illuminati:council");
            wl.acquire(45 * 60 * 1000L);
            boolean finished = false;
            try {
                if (!repoPath.isEmpty()) pullFirst(chatId, repoPath, changeRun);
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
                if (changeRun) changing.remove(repoPath);
                running.remove(chatId);
                Store.get(app).markPlansStale();  // limits moved: Home re-reads them next time
                status.remove(chatId);
                thinking.remove(chatId);
                if (wl.isHeld()) wl.release();
                notifyChange(chatId);
            }
        }).start();
    }

    /**
     * Every chat in a code project starts from the newest code: sync first (skipped if a sync finished in the
     * last 15 seconds). New commits or a failure are noted in the chat; an up-to-date copy says nothing.
     */
    private void pullFirst(String chatId, String repoPath, boolean changeRun) {
        long since = System.currentTimeMillis() - lastSync.getOrDefault(repoPath, 0L);
        if (since < 15_000 && !changeRun) return;
        status.put(chatId, "Getting the latest code from GitHub…");
        notifyChange(chatId);
        JSONObject r = syncNow(repoPath, changeRun);
        String text = null;
        if (!r.optBoolean("ok")) {
            text = "Couldn't reach GitHub, so the council is reading the copy on your phone"
                    + (r.optString("error").isEmpty() ? "." : " (" + firstLine(r.optString("error")) + ").");
        } else if (r.optBoolean("changed")) {
            int n = r.optInt("new");
            text = "Pulled " + n + (n == 1 ? " new commit" : " new commits") + " on " + r.optString("branch")
                    + ": now at " + r.optString("head");
        }
        // A kept, unpushed change is shown on the code card; a note in every chat would only repeat it.
        boolean keptChange = r.optString("on").startsWith("illuminati/");
        if (r.optBoolean("ok") && !r.optString("note").isEmpty() && !keptChange)
            text = (text == null ? "" : text + ". ") + r.optString("note");
        if (text != null) {
            JSONObject n = new JSONObject();
            Store.set(n, "role", "note");
            Store.set(n, "text", text);
            Store.get(app).addMessage(chatId, n);
        }
        status.put(chatId, "Starting the council…");
        notifyChange(chatId);
    }

    private static String firstLine(String s) {
        String t = s.trim();
        int i = t.indexOf('\n');
        t = i < 0 ? t : t.substring(0, i);
        return t.length() > 140 ? t.substring(0, 140) + "…" : t;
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
                if (!ev.optString("gist").isEmpty()) Store.set(f, "gist", ev.optString("gist"));  // chat memory
                if (ev.optJSONObject("approval") != null) Store.set(f, "approval", ev.optJSONObject("approval"));
                if (ev.optJSONObject("repo") != null) Store.set(f, "repo", ev.optJSONObject("repo"));
                JSONObject info = runInfo.remove(chatId);
                if (info != null) {
                    if (info.has("code_read_only")) Store.set(f, "code_read_only", info.optBoolean("code_read_only"));
                    Store.set(f, "question", info.optString("question"));
                    if (info.optJSONArray("attachments") != null) Store.set(f, "attachments", info.optJSONArray("attachments"));
                    for (String k : new String[]{"direct", "approved_calls"})
                        if (info.optJSONArray(k) != null) Store.set(f, k, info.optJSONArray(k));
                    if (!info.optString("task").isEmpty()) Store.set(f, "task", info.optString("task"));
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
        for (int i = Math.max(0, past.size() - RECENT); i < past.size() - 1; i++) {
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

    /**
     * The files sent with this message, plus, when it has no picture, the pictures of the latest earlier message
     * that had some ("make it blue" after a photo), marked earlier. Only recent messages count.
     */
    static org.json.JSONArray withEarlierPictures(Store st, String chatId, org.json.JSONArray attachments) {
        org.json.JSONArray out = new org.json.JSONArray();
        boolean hasPicture = false;
        for (int i = 0; attachments != null && i < attachments.length(); i++) {
            JSONObject a = attachments.optJSONObject(i);
            if (a == null) continue;
            out.put(a);
            if ("image".equals(a.optString("kind"))) hasPicture = true;
        }
        if (hasPicture) return out;
        List<JSONObject> past = st.messages(chatId);
        for (int i = past.size() - 2; i >= Math.max(0, past.size() - 1 - RECENT); i--) {  // the new message is last
            JSONObject m = past.get(i);
            org.json.JSONArray files = "user".equals(m.optString("role")) ? m.optJSONArray("attachments") : null;
            if (files == null) continue;
            int added = 0;
            for (int j = 0; j < files.length(); j++) {
                JSONObject a = files.optJSONObject(j);
                if (a == null || !"image".equals(a.optString("kind"))) continue;
                try {
                    JSONObject e = new JSONObject(a.toString());
                    e.put("earlier", true);
                    out.put(e);
                    added++;
                } catch (Exception ignored) { }
            }
            if (added > 0) break;
        }
        return out;
    }

    static final int RECENT = 13;  // messages sent in full (history); older turns go as a short index

    /** A short summary of an answer: the engine's gist when it made one, else its first words. */
    static String gistOf(JSONObject finalMsg) {
        String g = finalMsg.optString("gist");
        if (!g.isEmpty()) return g;
        String t = finalMsg.optString("final").replaceAll("```[\\s\\S]*?```", " ").replaceAll("[#*_`>|]+", "")
                .replaceAll("\\s+", " ").trim();
        return t.length() > 280 ? t.substring(0, 280) + "\u2026" : t;
    }

    /**
     * The chat's memory: every turn older than the recent messages, as question + the answer's gist. Read by
     * the architect and @mentioned models on every turn, so a long chat keeps its context for few tokens.
     */
    static org.json.JSONArray earlier(Store st, String chatId) {
        org.json.JSONArray out = new org.json.JSONArray();
        List<JSONObject> past = st.messages(chatId);
        int end = Math.max(0, past.size() - RECENT);
        JSONObject cur = null;
        for (int i = 0; i < end; i++) {
            JSONObject m = past.get(i);
            if ("user".equals(m.optString("role"))) {
                if (cur != null) out.put(cur);
                cur = new JSONObject();
                String q = m.optString("text");
                Store.set(cur, "q", q.length() > 200 ? q.substring(0, 200) : q);
            } else if (cur != null && "final".equals(m.optString("role")) && !m.optString("final").isEmpty()) {
                Store.set(cur, "a", gistOf(m));
            }
        }
        if (cur != null) out.put(cur);
        return out;
    }

    /** The project's other chats: title and the gist of each one's latest answer (most recent chats first). */
    static org.json.JSONArray projectMemory(Store st, JSONObject proj, String chatId) {
        org.json.JSONArray out = new org.json.JSONArray();
        for (JSONObject c : st.chats(proj.optString("id"))) {
            if (out.length() >= 8) break;
            if (c.optString("id").equals(chatId)) continue;
            List<JSONObject> ms = st.messages(c.optString("id"));
            String g = "";
            for (int i = ms.size() - 1; i >= 0 && g.isEmpty(); i--)
                if ("final".equals(ms.get(i).optString("role")) && !ms.get(i).optString("final").isEmpty()) g = gistOf(ms.get(i));
            if (g.isEmpty()) continue;
            JSONObject e = new JSONObject();
            Store.set(e, "title", c.optString("title"));
            Store.set(e, "gist", g);
            out.put(e);
        }
        return out;
    }

    interface Result { void done(JSONObject result); }

    boolean isSyncing(String repoPath) { return repoPath != null && syncing.contains(repoPath); }

    /**
     * Brings a repo copy up to date with GitHub in the background, unless it synced less than minAgeMs ago.
     * Used while the app is open (every couple of minutes) so the copy follows GitHub without a tap.
     */
    void syncRepo(String repoPath, long minAgeMs) {
        if (repoPath == null || repoPath.isEmpty() || syncing.contains(repoPath)) return;
        if (System.currentTimeMillis() - lastSync.getOrDefault(repoPath, 0L) < minAgeMs) return;
        new Thread(() -> syncNow(repoPath, false)).start();
    }

    /**
     * Fetches and fast-forwards the default branch (repo.py sync). Never loses local work: unpushed changes
     * stay checked out, and while a change run uses this copy the checkout is never switched (--stay).
     * markChanging: register a change run on this copy, inside the same lock, so no later sync switches it.
     * Blocking; returns the result (ok false with an error when GitHub can't be reached).
     */
    JSONObject syncNow(String repoPath, boolean markChanging) {
        Object lock = repoLocks.computeIfAbsent(repoPath, k -> new Object());
        synchronized (lock) {
            syncing.add(repoPath);
            notifySync(repoPath);
            JSONObject out;
            try {
                String cmd = "cd /opt/illuminati && python3 -m illuminati.repo sync '" + repoPath.replace("'", "'\\''") + "'"
                        + (changing.contains(repoPath) ? " --stay" : "");
                final StringBuilder last = new StringBuilder();
                runtime.refresh();
                runtime.run(cmd, line -> { if (line.trim().startsWith("{")) { last.setLength(0); last.append(line); } });
                out = new JSONObject(last.length() > 0 ? last.toString() : "{\"ok\":false,\"error\":\"no answer\"}");
            } catch (Exception e) {
                out = new JSONObject();
                Store.set(out, "ok", false);
                Store.set(out, "error", String.valueOf(e.getMessage()));
            }
            long now = System.currentTimeMillis();
            Store.set(out, "at", now);
            if (out.optBoolean("ok")) lastSync.put(repoPath, now);
            if (markChanging) changing.add(repoPath);
            Store.get(app).setSync(repoPath, out);
            syncing.remove(repoPath);
            notifySync(repoPath);
            return out;
        }
    }

    private void notifySync(String repoPath) {
        ui.post(() -> { for (Listener l : listeners) l.onRepoSync(repoPath); });
    }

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
