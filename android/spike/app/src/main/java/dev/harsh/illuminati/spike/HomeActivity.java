package dev.harsh.illuminati.spike;

import static dev.harsh.illuminati.spike.Theme.BG;
import static dev.harsh.illuminati.spike.Theme.GOLD;
import static dev.harsh.illuminati.spike.Theme.GOLD_DIM;
import static dev.harsh.illuminati.spike.Theme.GREEN;
import static dev.harsh.illuminati.spike.Theme.GREEN_DIM;
import static dev.harsh.illuminati.spike.Theme.HAIR;
import static dev.harsh.illuminati.spike.Theme.LINE;
import static dev.harsh.illuminati.spike.Theme.MUTED;
import static dev.harsh.illuminati.spike.Theme.ON_GOLD;
import static dev.harsh.illuminati.spike.Theme.ORANGE;
import static dev.harsh.illuminati.spike.Theme.ORANGE_DIM;
import static dev.harsh.illuminati.spike.Theme.RAISED;
import static dev.harsh.illuminati.spike.Theme.RED;
import static dev.harsh.illuminati.spike.Theme.RED_DIM;
import static dev.harsh.illuminati.spike.Theme.SOFT;
import static dev.harsh.illuminati.spike.Theme.SURFACE;
import static dev.harsh.illuminati.spike.Theme.SURFACE2;
import static dev.harsh.illuminati.spike.Theme.TEXT;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.LeadingMarginSpan;
import android.text.style.MetricAffectingSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.TypefaceSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The app: projects -> chats -> a chat with the council. Settings (setup, sign-in, safety tests) is MainActivity. */
public class HomeActivity extends Activity implements Council.Listener {

    private enum Screen { PROJECTS, PROJECT, CHAT, DIFF }

    private static final String[] SUGGESTIONS = {
            "Plan a 3-day budget trip to Udaipur",
            "Poke holes in my business idea",
            "Design a home server for media and backups",
    };

    private Screen screen = Screen.PROJECTS;
    private String projectId, chatId;
    private FrameLayout frame;
    private Store store;
    private Council council;
    private final Map<String, Models.Model> models = new HashMap<>();
    private final Set<String> collapsedTurns = new HashSet<>();  // debates are shown unless you hide them
    private final List<ObjectAnimator> pulses = new ArrayList<>();
    private LinearLayout msgList;
    private View lastUserView, lastAnswerView;  // where to scroll: your last question, the latest answer
    private ScrollView msgScroll;
    private ImageView sendBtn;
    private TextView modePill;
    private final Handler ticker = new Handler(Looper.getMainLooper());
    private final List<Object[]> syncLabels = new ArrayList<>();  // {repoPath, TextView, View dot} on this screen
    /** While the app is open, each connected repo is checked against GitHub this often (a fetch; cheap if nothing changed). */
    private static final long SYNC_EVERY_MS = 2 * 60_000L;
    private final Runnable syncTick = new Runnable() {
        @Override public void run() {
            for (JSONObject p : store.projects()) council.syncRepo(p.optString("repoPath"), 60_000L);
            ticker.postDelayed(this, SYNC_EVERY_MS);
        }
    };
    private EditText input;
    private boolean focusInput;
    private String pendingText;  // an idea tapped on Home, put in the composer of the new chat
    private JSONObject diffMsg;  // the final message whose code change the diff screen shows

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        // Screens are saved by drawing their WebView; this makes it draw the whole page, not just what's visible.
        try { android.webkit.WebView.enableSlowWholeDocumentDraw(); } catch (Throwable ignored) { }
        Theme.init(this);
        Theme.window(this);
        store = Store.get(this);
        council = Council.get(this);
        try { for (Models.Model m : Models.load(this)) models.put(m.id, m); } catch (Exception ignored) { }
        frame = new FrameLayout(this);
        frame.setBackgroundColor(BG);
        setContentView(frame);
        if (b != null) {
            projectId = b.getString("p");
            chatId = b.getString("c");
            try { screen = Screen.valueOf(b.getString("s", "PROJECTS")); } catch (Exception ignored) { }
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("p", projectId);
        out.putString("c", chatId);
        out.putString("s", screen.name());
    }

    private String themeShown;

    @Override protected void onResume() {
        super.onResume();
        if (themeShown != null && !themeShown.equals(store.setting("theme", Theme.BLACK))) { recreate(); return; }
        Theme.init(this);
        themeShown = Theme.current();
        frame.setBackgroundColor(BG);
        council.listen(this);
        show(false);
        ticker.removeCallbacks(syncTick);
        ticker.post(syncTick);  // repos follow GitHub while the app is open, no tap needed
    }

    @Override protected void onPause() {
        super.onPause();
        stopSpeech(true);
        council.unlisten(this);
        stopPulses();
        ticker.removeCallbacks(syncTick);
    }

    @Override
    public void onRepoSync(String repoPath) {
        for (Object[] l : syncLabels) if (repoPath.equals(l[0])) paintSync((String) l[0], (TextView) l[1], (View) l[2]);
    }

    @Override
    public void onBackPressed() {
        if (drawer != null) closeDrawer(null);
        else if (screen == Screen.DIFF) go(Screen.CHAT);
        else if (screen == Screen.CHAT) go(Screen.PROJECT);
        else if (screen == Screen.PROJECT) go(Screen.PROJECTS);
        else super.onBackPressed();
    }

    @Override
    public void onChange(String id) {
        if (screen == Screen.CHAT && id.equals(chatId)) renderMessages(true);
        else if (screen != Screen.CHAT) show(false);
    }

    private void go(Screen s) {
        hideKeyboard();
        screen = s;
        show(true);
    }

    private void show(boolean animate) {
        if (screen == Screen.CHAT && store.chat(chatId) == null) screen = Screen.PROJECT;
        if (screen == Screen.PROJECT && store.project(projectId) == null) screen = Screen.PROJECTS;
        stopPulses();
        frame.removeAllViews();
        drawer = null;
        syncLabels.clear();
        msgList = null;
        View v;
        switch (screen) {
            case PROJECT: v = projectScreen(); break;
            case CHAT: v = chatScreen(); break;
            case DIFF: v = diffMsg == null ? chatScreen() : diffScreen(); break;
            default: v = projectsScreen();
        }
        frame.addView(v);
        if (animate) {
            v.setAlpha(0f);
            v.setTranslationY(dp(8));
            v.animate().alpha(1f).translationY(0).setDuration(180).start();
        }
    }

    // ================= home: projects =================

    private View projectsScreen() {
        FrameLayout stage = new FrameLayout(this);
        View glow = new View(this);
        GradientDrawable light = new GradientDrawable();
        light.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        light.setGradientCenter(0.5f, 0f);
        light.setGradientRadius(dp(320));
        light.setColors(new int[]{(Theme.TEXT & 0x00FFFFFF) | 0x14000000, 0x00000000});
        glow.setBackground(light);
        stage.addView(glow, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(360)));

        LinearLayout page = column();
        page.setPadding(dp(18), dp(12), dp(18), dp(36));
        stage.addView(page, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout bar = row();
        bar.addView(iconButton(Icons.Kind.MENU, v -> openDrawer()));
        LinearLayout brand = row();
        brand.setGravity(Gravity.CENTER);
        ImageView logo = new ImageView(this);
        logo.setImageDrawable(new Logo(false));
        brand.addView(logo, new LinearLayout.LayoutParams(dp(28), dp(28)));
        TextView name = sans("Illuminati", 17, TEXT, Theme.sansBold());
        name.setPadding(dp(8), 0, 0, 0);
        brand.addView(name);
        bar.addView(brand, weight());
        bar.addView(iconButton(Icons.Kind.SETTINGS, v -> startActivity(new Intent(this, MainActivity.class))));
        page.addView(bar);

        List<String> on = council.enabledModels();
        List<String> order = on.isEmpty() ? new ArrayList<>() : councilOrder(on);

        TextView hello = sans(greeting(), 30, TEXT, Theme.serif());
        page.addView(gap(hello, 30, 0));
        page.addView(gap(briefCard(order), 18, 0));

        if (on.isEmpty()) {
            LinearLayout c = card(24);
            ImageView mark = new ImageView(this);
            mark.setImageDrawable(new Logo(true));
            c.addView(mark, new LinearLayout.LayoutParams(dp(52), dp(52)));
            c.addView(gap(sans("Set up your council", 19, TEXT, Theme.sansBold()), 16, 0));
            c.addView(gap(sans("Install the models, sign in, and pass the safety tests. It takes about 15 minutes, once.",
                    14, SOFT, Theme.sans()), 6, 16));
            c.addView(pill("Open Settings", true, v -> startActivity(new Intent(this, MainActivity.class))));
            page.addView(gap(c, 14, 0));
        } else {
            JSONObject target = newChatProject();
            LinearLayout nc = row();
            nc.setPadding(dp(18), dp(16), dp(14), dp(16));
            nc.setBackground(Theme.rounded(this, GOLD, 0, 22));
            ImageView plus = Theme.icon(this, Icons.Kind.PLUS, ON_GOLD);
            nc.addView(plus, new LinearLayout.LayoutParams(dp(22), dp(22)));
            LinearLayout t = column();
            t.setPadding(dp(12), 0, dp(8), 0);
            t.addView(sans("New chat", 17, ON_GOLD, Theme.sansBold()));
            TextView in = sans("in " + target.optString("name") + "  \u00B7  tap to change", 12.5f,
                    Theme.blend(ON_GOLD, GOLD, 0.35f), Theme.sansMedium());
            in.setSingleLine(true);
            in.setEllipsize(TextUtils.TruncateAt.END);
            t.addView(in);
            nc.addView(t, weight());
            nc.addView(avatarStack(order, 26));
            nc.setOnClickListener(v -> startChat(target.optString("id"), null));
            in.setOnClickListener(v -> pickNewChatProject());
            page.addView(gap(nc, 14, 0));

            LinearLayout ideas = row();
            for (String s : SUGGESTIONS) {
                TextView chip = sans(s, 13.5f, SOFT, Theme.sans());
                chip.setPadding(dp(14), dp(10), dp(14), dp(10));
                chip.setBackground(Theme.rounded(this, SURFACE, LINE, 18));
                chip.setOnClickListener(v -> startChat(target.optString("id"), s));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.rightMargin = dp(8);
                ideas.addView(chip, lp);
            }
            android.widget.HorizontalScrollView ideaScroll = new android.widget.HorizontalScrollView(this);
            ideaScroll.setHorizontalScrollBarEnabled(false);
            ideaScroll.addView(ideas);
            page.addView(gap(ideaScroll, 12, 0));

            page.addView(gap(usageSection(order), 30, 0));
        }
        return scroll(stage);
    }

    /** A short brief built on the phone (no model call): what's running, where you left off, repos, council. */
    private View briefCard(List<String> order) {
        LinearLayout c = card(22);
        c.addView(label("BRIEF"));
        List<String[]> lines = new ArrayList<>();  // {icon kind, text, colour flag}
        List<JSONObject[]> recent = recentChats();
        int live = 0;
        String liveTitle = "";
        for (JSONObject[] pc : recent) if (council.isRunning(pc[1].optString("id"))) { live++; liveTitle = pc[1].optString("title"); }
        if (live > 0) lines.add(new String[]{"SPARK", live == 1 ? "The council is working on \u201C" + liveTitle + "\u201D" : "The council is working in " + live + " chats", "gold"});
        if (!recent.isEmpty()) {
            JSONObject[] last = recent.get(0);
            String st = lastState(last[1].optString("id"));
            lines.add(new String[]{"CHAT", "Last: \u201C" + clip(last[1].optString("title"), 48) + "\u201D in " + last[0].optString("name")
                    + (st.isEmpty() ? "" : "  \u00B7  " + st.toLowerCase(java.util.Locale.ROOT)) + "  \u00B7  " + ago(last[1].optLong("updated")), ""});
        }
        int repos = 0, offline = 0;
        for (JSONObject p : store.projects()) {
            if (p.optString("repoPath").isEmpty()) continue;
            repos++;
            JSONObject s = p.optJSONObject("sync");
            if (s != null && !s.optBoolean("ok")) offline++;
        }
        if (repos > 0) lines.add(new String[]{"BRANCH", offline > 0 ? offline + " of " + repos + (repos == 1 ? " repo" : " repos") + " couldn't reach GitHub"
                : repos + (repos == 1 ? " repo" : " repos") + " following GitHub", offline > 0 ? "warn" : ""});
        int low = 0;
        for (String id : order) for (int left : limitsLeft(id)) if (left < 15) { low++; break; }
        if (low > 0) lines.add(new String[]{"STOP", low == 1 ? "1 model is close to its plan limit" : low + " models are close to their plan limits", "warn"});
        int chats = 0;
        for (JSONObject p : store.projects()) chats += p.optJSONArray("chats").length();
        lines.add(new String[]{"FOLDER", store.projects().size() + (store.projects().size() == 1 ? " project" : " projects") + "  \u00B7  "
                + chats + (chats == 1 ? " chat" : " chats") + (order.isEmpty() ? "" : "  \u00B7  " + order.size() + " in the council"), ""});
        for (String[] l : lines) {
            LinearLayout r = row();
            r.setPadding(0, dp(10), 0, 0);
            r.setGravity(Gravity.TOP);
            int col = "gold".equals(l[2]) ? GOLD : "warn".equals(l[2]) ? ORANGE : SOFT;
            ImageView ic = Theme.icon(this, Icons.Kind.valueOf(l[0]), col);
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(16), dp(16));
            ip.topMargin = dp(2);
            r.addView(ic, ip);
            TextView t = sans(l[1], 14, "".equals(l[2]) ? SOFT : col, Theme.sans());
            t.setPadding(dp(10), 0, 0, 0);
            t.setLineSpacing(0, 1.15f);
            r.addView(t, weight());
            c.addView(r);
        }
        if (!recent.isEmpty()) {
            JSONObject[] last = recent.get(0);
            TextView go = sans("Continue", 13.5f, GOLD, Theme.sansMedium());
            withIcon(go, Icons.Kind.CHEVRON, GOLD, true);
            go.setPadding(0, dp(14), 0, 0);
            go.setOnClickListener(v -> { projectId = last[0].optString("id"); chatId = last[1].optString("id"); go(Screen.CHAT); });
            c.addView(go);
        }
        return c;
    }

    /** The one limit to watch (under 15% left), in a sentence, or null. */
    private String tightestLimit(List<String> ids) {
        String who = null, name = "";
        int min = 101;
        Object at = null;
        for (String id : ids) {
            JSONArray limits = store.plan(id).optJSONArray("limits");
            for (int i = 0; limits != null && i < limits.length(); i++) {
                JSONObject l = limits.optJSONObject(i);
                int left = l.optInt("left", -1);
                if (left >= 0 && left < min) { min = left; who = nice(id); name = l.optString("name"); at = l.opt("resets_at"); }
            }
        }
        if (who == null || min >= 15) return null;
        String when = resetLine(at, "");
        String limit = name.toLowerCase(java.util.Locale.ROOT).replace(" limit", "");
        return who + (min == 0 ? " has used all of its " : " has " + min + "% left of its ") + limit + " limit"
                + (when.startsWith("Resets in") ? ". It " + when.substring(0, 1).toLowerCase() + when.substring(1).replace("  \u00B7  ", ", at ") + "." : ".");
    }

    /** "% left" for each limit a model reports. */
    private List<Integer> limitsLeft(String id) {
        List<Integer> out = new ArrayList<>();
        JSONArray limits = store.plan(id).optJSONArray("limits");
        for (int i = 0; limits != null && i < limits.length(); i++) {
            int left = limits.optJSONObject(i).optInt("left", -1);
            if (left >= 0) out.add(left);
        }
        return out;
    }

    /** Every chat that has messages, with its project, most recently used first. */
    private List<JSONObject[]> recentChats() {
        List<JSONObject[]> recent = new ArrayList<>();
        for (JSONObject p : store.projects())
            for (JSONObject c : store.chats(p.optString("id")))
                if (!store.messages(c.optString("id")).isEmpty()) recent.add(new JSONObject[]{p, c});
        recent.sort((x, y) -> Long.compare(y[1].optLong("updated"), x[1].optLong("updated")));
        return recent;
    }

    private List<JSONObject> projectsByUse() {
        List<JSONObject> ps = new ArrayList<>(store.projects());
        ps.sort((x, y) -> Long.compare(y.optLong("updated"), x.optLong("updated")));
        return ps;
    }

    /** New chats from Home go to the project you picked, else the one used last. */
    private JSONObject newChatProject() {
        JSONObject p = store.project(store.setting("newChatProject", ""));
        return p != null ? p : projectsByUse().get(0);
    }

    private void pickNewChatProject() {
        List<JSONObject> ps = projectsByUse();
        String[] names = new String[ps.size()];
        for (int i = 0; i < ps.size(); i++) names[i] = ps.get(i).optString("name");
        dialog().setTitle("Start new chats in").setItems(names, (d, i) -> {
            store.setSetting("newChatProject", ps.get(i).optString("id"));
            show(false);
        }).show();
    }

    // ================= usage =================

    /** Plan and limits per model as rings (% left), plus today's calls and tokens. */
    private View usageSection(List<String> ids) {
        LinearLayout box = column();
        long at = store.plansAt();
        boolean busy = council.refreshingPlans();
        LinearLayout head = row();
        head.setPadding(dp(4), 0, 0, dp(10));
        head.addView(sans("Usage", 18, TEXT, Theme.sansBold()));
        TextView when = sans(busy ? "Checking\u2026" : at > 0 ? "updated " + ago(at) : "", 12.5f, MUTED, Theme.sans());
        when.setPadding(dp(8), dp(3), 0, 0);
        head.addView(when, weight());
        TextView refresh = smallPill("Refresh", Icons.Kind.SYNC, v -> { if (!council.refreshingPlans()) council.refreshPlans(ids, this::plansRefreshed); show(false); });
        ((LinearLayout.LayoutParams) refresh.getLayoutParams()).rightMargin = 0;
        head.addView(refresh);
        box.addView(head);
        String tight = tightestLimit(ids);
        if (tight != null) {
            TextView t = sans(tight, 13.5f, ORANGE, Theme.sansMedium());
            t.setPadding(dp(14), dp(10), dp(14), dp(10));
            t.setBackground(Theme.rounded(this, Theme.ORANGE_DIM, 0, 14));
            box.addView(t);
            ((LinearLayout.LayoutParams) t.getLayoutParams()).bottomMargin = dp(10);
        }
        for (int n = 0; n < ids.size(); n++) {
            String id = ids.get(n);
            JSONObject p = store.plan(id);
            JSONObject u = store.usage(id);
            String today = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(new java.util.Date());
            boolean fresh = today.equals(u.optString("day"));
            int calls = fresh ? u.optInt("calls") : 0;
            long tokens = fresh ? u.optLong("input") + u.optLong("output") : 0;

            LinearLayout c = card(22);
            LinearLayout top = row();
            top.addView(Theme.avatar(this, nice(id), color(id), 34), new LinearLayout.LayoutParams(dp(34), dp(34)));
            LinearLayout who = column();
            who.setPadding(dp(12), 0, dp(8), 0);
            who.addView(sans(nice(id), 15.5f, TEXT, Theme.sansMedium()));
            who.addView(gap(sans(calls + (calls == 1 ? " call" : " calls") + " today" + (tokens > 0 ? "  \u00B7  " + compact(tokens) + " tokens" : ""),
                    12.5f, MUTED, Theme.sans()), 2, 0));
            top.addView(who, weight());
            String plan = p.optString("plan", "");
            if (!plan.isEmpty() && !"null".equals(plan)) top.addView(chip(plan, GOLD, GOLD_DIM));
            c.addView(top);

            JSONArray limits = p.optJSONArray("limits");
            JSONArray lines = p.optJSONArray("lines");
            JSONArray notes = p.optJSONArray("notes");
            List<JSONObject> rows = new ArrayList<>();  // limits with a % left, nearest window first (usage.py sorts)
            for (int i = 0; limits != null && i < limits.length(); i++) {
                JSONObject l = limits.optJSONObject(i);
                if (l != null && l.optInt("left", -1) >= 0) rows.add(l);
            }
            boolean hasNotes = notes != null && notes.length() > 0;
            boolean hasLines = lines != null && lines.length() > 0;
            boolean more = rows.size() > 1 || (!rows.isEmpty() && (hasNotes || hasLines)) || (rows.isEmpty() && hasNotes && hasLines);
            boolean open = more && openUsage.contains(id);
            if (more) {  // dropdown: the summary stays one line; the rest opens under it
                View chev = Theme.icon(this, Icons.Kind.DOWN, SOFT);
                chev.setRotation(open ? 180 : 0);
                chev.setContentDescription(open ? "Hide details" : "Show all limits");
                LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(dp(22), dp(22));
                cl.leftMargin = dp(8);
                top.addView(chev, cl);
                c.setClickable(true);
                c.setOnClickListener(v -> {
                    if (!openUsage.remove(id)) openUsage.add(id);
                    show(false);
                });
            }

            if (!rows.isEmpty()) {
                JSONObject first = rows.get(0);
                if (!open) {
                    c.addView(gap(limitLine(first.optInt("left"), first.optString("name"), first.opt("resets_at"),
                            first.optString("detail")), 14, 0));
                } else {
                    for (int i = 0; i < rows.size(); i++) {
                        JSONObject l = rows.get(i);
                        c.addView(gap(limitRow(l.optInt("left"), l.optString("name"), l.opt("resets_at"), l.optString("detail")),
                                i == 0 ? 18 : 16, 0));
                    }
                }
                c.setPadding(dp(18), dp(16), dp(18), dp(18));
            } else if (hasNotes) {
                c.addView(gap(sans(notes.optString(0), 12.5f, MUTED, Theme.sans()), 12, 0));
            } else if (hasLines) {
                c.addView(gap(linesBox(lines, open ? 14 : 3), 14, 0));
            } else {
                String msg = !p.optString("error").isEmpty() && !p.isNull("error") ? "Couldn't read limits: " + p.optString("error")
                        : p.length() == 0 ? (busy ? "Checking\u2026" : "Tap Refresh to check plan and limits")
                        : "No limits reported by " + nice(id);
                c.addView(gap(sans(msg, 12.5f, MUTED, Theme.sans()), 12, 0));
            }
            if (open) {
                for (int i = rows.isEmpty() ? 1 : 0; hasNotes && i < notes.length(); i++)
                    c.addView(gap(sans(notes.optString(i), 12.5f, MUTED, Theme.sans()), i == 0 ? 14 : 4, 0));
                if (hasLines && !rows.isEmpty()) c.addView(gap(linesBox(lines, 14), 14, 0));
            }
            box.addView(gap(c, n == 0 ? 0 : 10, 0));
        }
        if (!busy && (at == 0 || System.currentTimeMillis() - at > 10 * 60_000)) {
            council.refreshPlans(ids, this::plansRefreshed);  // stale: check once now (never more than every 10 min)
        }
        return box;
    }

    /** Models whose usage dropdown is open (kept while the app is open). */
    private final java.util.Set<String> openUsage = new java.util.HashSet<>();

    /** The closed dropdown: one limit as a single small line (name, % left, a thin bar, reset time). */
    private View limitLine(int leftPercent, String name, Object resetsAt, String detail) {
        int col = leftPercent < 15 ? RED : leftPercent < 40 ? ORANGE : GREEN;
        LinearLayout v = column();
        LinearLayout top = row();
        TextView n = sans(name.isEmpty() ? "Limit" : name, 13, SOFT, Theme.sansMedium());
        n.setSingleLine(true);
        n.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(n, weight());
        top.addView(sans(leftPercent + "% left", 13, col, Theme.sansBold()));
        v.addView(top);
        LinearLayout track = new LinearLayout(this);
        track.setOrientation(LinearLayout.HORIZONTAL);
        track.setBackground(Theme.rounded(this, SURFACE2, 0, 2));
        if (leftPercent > 0) {
            View fill = new View(this);
            fill.setBackground(Theme.rounded(this, col, 0, 2));
            track.addView(fill, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, leftPercent));
        }
        if (leftPercent < 100) track.addView(new View(this), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 100 - leftPercent));
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4));
        tp.topMargin = dp(6);
        v.addView(track, tp);
        String when = resetLine(resetsAt, detail);
        if (!when.isEmpty()) {
            TextView w = sans(when, 11.5f, MUTED, Theme.sans());
            w.setSingleLine(true);
            w.setEllipsize(TextUtils.TruncateAt.END);
            v.addView(gap(w, 4, 0));
        }
        return v;
    }

    /** A tool's own text rows (when they couldn't be read as limits), up to maxLines. */
    private View linesBox(JSONArray lines, int maxLines) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < lines.length() && i < maxLines; i++) b.append(i == 0 ? "" : "\n").append(lines.optString(i));
        TextView t = sans(b.toString(), 12, SOFT, Theme.sans());
        t.setTypeface(Typeface.MONOSPACE);
        t.setPadding(dp(12), dp(10), dp(12), dp(10));
        t.setBackground(Theme.rounded(this, BG, HAIR, 12));
        return t;
    }

    /**
     * One limit as a row: its name and the % left (large, coloured by how much is left), a bar, and when it
     * resets in your time ("Resets in 1 h 5 m · 7:20 PM").
     */
    private View limitRow(int leftPercent, String name, Object resetsAt, String detail) {
        int col = leftPercent < 15 ? RED : leftPercent < 40 ? ORANGE : GREEN;
        LinearLayout v = column();
        LinearLayout top = row();
        top.setGravity(Gravity.BOTTOM);
        TextView n = sans(name.isEmpty() ? "Limit" : name, 14, SOFT, Theme.sansMedium());
        n.setSingleLine(true);
        n.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(n, weight());
        TextView pct = sans(leftPercent + "%", 20, col, Theme.sansBold());
        pct.setIncludeFontPadding(false);
        top.addView(pct);
        TextView lt = sans(" left", 12.5f, MUTED, Theme.sans());
        lt.setPadding(0, 0, 0, dp(2));
        top.addView(lt);
        v.addView(top);

        LinearLayout track = new LinearLayout(this);
        track.setOrientation(LinearLayout.HORIZONTAL);
        track.setBackground(Theme.rounded(this, SURFACE2, 0, 4));
        if (leftPercent > 0) {
            View fill = new View(this);
            fill.setBackground(Theme.rounded(this, col, 0, 4));
            track.addView(fill, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, leftPercent));
        }
        if (leftPercent < 100) track.addView(new View(this), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 100 - leftPercent));
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8));
        tp.topMargin = dp(8);
        v.addView(track, tp);

        String when = resetLine(resetsAt, detail);
        if (!when.isEmpty()) v.addView(gap(sans(when, 12, MUTED, Theme.sans()), 6, 0));
        return v;
    }

    /** "Resets in 1 h 5 m · 7:20 PM", "Resets in 6 days · Sun 27 Dec, 12:30 PM", in the phone's time zone. */
    private String resetLine(Object resetsAt, String detail) {
        if (!(resetsAt instanceof Number)) {
            String d = detail == null ? "" : detail.replaceAll("\\s*·\\s*(\\d+h\\s*)?(\\d+m\\s*)?of\\s+\\S+.*$", "")
                    .replaceAll("\\s*·\\s*day\\s+\\d+\\s+of\\s+\\d+.*$", "").trim();
            return d.isEmpty() ? "" : Character.toUpperCase(d.charAt(0)) + d.substring(1);
        }
        long v = ((Number) resetsAt).longValue();
        long when = v > 1_000_000_000L ? v * 1000 : System.currentTimeMillis() + v * 1000;  // epoch s or seconds-from-now
        long ms = when - System.currentTimeMillis();
        if (ms <= 0) return "Resetting now";
        long min = (ms + 59_999) / 60_000;
        String rel = min < 60 ? min + " min" : min < 24 * 60 ? (min / 60) + " h" + (min % 60 == 0 ? "" : " " + (min % 60) + " m")
                : ((min + 12 * 60) / (24 * 60)) + " days";
        if (rel.equals("1 days")) rel = "1 day";
        java.text.DateFormat clock = android.text.format.DateFormat.getTimeFormat(this);
        String at = clock.format(new java.util.Date(when));
        if (min >= 24 * 60)
            at = new java.text.SimpleDateFormat("EEE d MMM", java.util.Locale.getDefault()).format(new java.util.Date(when)) + ", " + at;
        return "Resets in " + rel + "  \u00B7  " + at;
    }

    // ================= side menu: projects and chats =================

    private FrameLayout drawer;

    /** The left menu: New chat, then Projects and Chats (last used on top), each list scrolling on its own. */
    private void openDrawer() {
        if (drawer != null) return;
        hideKeyboard();
        drawer = new FrameLayout(this);
        View scrim = new View(this);
        scrim.setBackgroundColor(0x99000000);
        scrim.setOnClickListener(v -> closeDrawer(null));
        drawer.addView(scrim, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout panel = column();
        panel.setBackgroundColor(SURFACE);
        panel.setPadding(0, dp(14), 0, dp(10));
        panel.setClickable(true);

        LinearLayout head = row();
        head.setPadding(dp(18), 0, dp(12), 0);
        ImageView logo = new ImageView(this);
        logo.setImageDrawable(new Logo(false, SURFACE));
        head.addView(logo, new LinearLayout.LayoutParams(dp(28), dp(28)));
        TextView name = sans("Illuminati", 17, TEXT, Theme.sansBold());
        name.setPadding(dp(8), 0, 0, 0);
        head.addView(name, weight());
        head.addView(iconButton(Icons.Kind.BACK, v -> closeDrawer(null)));
        panel.addView(head);

        View nc = iconPill("New chat", Icons.Kind.PLUS, true, v -> closeDrawer(() -> startChat(newChatProject().optString("id"), null)));
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        np.setMargins(dp(16), dp(16), dp(16), dp(6));
        panel.addView(nc, np);

        // Projects
        List<JSONObject> ps = projectsByUse();
        panel.addView(drawerHead("Projects", ps.size(), v -> closeDrawer(() -> editProject(null))));
        LinearLayout plist = column();
        for (JSONObject p : ps) {
            String pid = p.optString("id");
            int k = p.optJSONArray("chats").length();
            View r = drawerRow(miniTile(p.optString("name"), !p.optString("repo").isEmpty()), p.optString("name"),
                    k + (k == 1 ? " chat" : " chats") + "  \u00B7  " + ago(p.optLong("updated")),
                    screen == Screen.PROJECT && pid.equals(projectId));
            r.setOnClickListener(v -> closeDrawer(() -> { projectId = pid; go(Screen.PROJECT); }));
            plist.addView(r);
        }
        panel.addView(listScroll(plist), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 2));

        // Chats
        List<JSONObject[]> chats = recentChats();
        panel.addView(drawerHead("Chats", chats.size(), null));
        LinearLayout clist = column();
        if (chats.isEmpty()) {
            TextView none = sans("No chats yet", 13.5f, MUTED, Theme.sans());
            none.setPadding(dp(20), dp(8), dp(20), dp(8));
            clist.addView(none);
        }
        for (JSONObject[] pc : chats) {
            String cid = pc[1].optString("id"), pid = pc[0].optString("id");
            boolean live = council.isRunning(cid);
            View r = drawerRow(null, pc[1].optString("title"),
                    pc[0].optString("name") + "  \u00B7  " + (live ? "debating now" : ago(pc[1].optLong("updated"))),
                    screen == Screen.CHAT && cid.equals(chatId));
            r.setOnClickListener(v -> closeDrawer(() -> { projectId = pid; chatId = cid; go(Screen.CHAT); }));
            clist.addView(r);
        }
        panel.addView(listScroll(clist), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 3));

        View hair = new View(this);
        hair.setBackgroundColor(HAIR);
        panel.addView(hair, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        View settings = drawerRow(iconTile(Icons.Kind.SETTINGS, SOFT, SURFACE2), "Settings", "Models, sign-in, appearance", false);
        settings.setOnClickListener(v -> closeDrawer(() -> startActivity(new Intent(this, MainActivity.class))));
        panel.addView(settings);

        int w = Math.min(dp(320), Math.round(getResources().getDisplayMetrics().widthPixels * 0.86f));
        drawer.addView(panel, new FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START));
        frame.addView(drawer, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        scrim.setAlpha(0f);
        scrim.animate().alpha(1f).setDuration(180).start();
        panel.setTranslationX(-w);
        panel.animate().translationX(0).setDuration(220).setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
    }

    private void closeDrawer(Runnable after) {
        FrameLayout d = drawer;
        if (d == null) { if (after != null) after.run(); return; }
        drawer = null;
        View scrim = d.getChildAt(0), panel = d.getChildAt(1);
        scrim.animate().alpha(0f).setDuration(160).start();
        panel.animate().translationX(-panel.getWidth()).setDuration(180).withEndAction(() -> {
            frame.removeView(d);
            if (after != null) after.run();
        }).start();
    }

    private View drawerHead(String title, int count, View.OnClickListener onNew) {
        LinearLayout h = row();
        h.setPadding(dp(20), dp(18), dp(14), dp(6));
        TextView t = label(title.toUpperCase(java.util.Locale.ROOT) + "  \u00B7  " + count);
        h.addView(t, weight());
        if (onNew != null) {
            FrameLayout add = new FrameLayout(this);
            add.addView(Theme.icon(this, Icons.Kind.PLUS, GOLD), new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
            add.setOnClickListener(onNew);
            add.setContentDescription("New project");
            h.addView(add, new LinearLayout.LayoutParams(dp(32), dp(28)));
        }
        return h;
    }

    private View drawerRow(View lead, String title, String sub, boolean current) {
        LinearLayout r = row();
        r.setPadding(dp(lead == null ? 20 : 16), dp(10), dp(16), dp(10));
        if (lead != null) {
            lead.setLayoutParams(new LinearLayout.LayoutParams(dp(36), dp(36)));
            r.addView(lead);
        }
        LinearLayout c = column();
        c.setPadding(lead == null ? 0 : dp(12), 0, 0, 0);
        TextView t = sans(title, 14.5f, current ? GOLD : TEXT, Theme.sansMedium());
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        c.addView(t);
        TextView s = sans(sub, 12, MUTED, Theme.sans());
        s.setSingleLine(true);
        s.setEllipsize(TextUtils.TruncateAt.END);
        c.addView(gap(s, 2, 0));
        r.addView(c, weight());
        r.setBackground(current ? Theme.rounded(this, GOLD_DIM, 0, 0) : ripple(0));
        return r;
    }

    /** A small letter tile for the menu: gold for code projects. */
    private View miniTile(String name, boolean code) {
        TextView t = sans(name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase(java.util.Locale.ROOT), 15,
                code ? GOLD : SOFT, Theme.serifBold());
        t.setGravity(Gravity.CENTER);
        t.setIncludeFontPadding(false);
        t.setBackground(Theme.rounded(this, code ? GOLD_DIM : SURFACE2, code ? Theme.GOLD_LINE : 0, 10));
        return t;
    }

    private ScrollView listScroll(View v) {
        ScrollView s = new ScrollView(this);
        s.setVerticalScrollBarEnabled(true);
        s.setScrollbarFadingEnabled(true);
        s.addView(v);
        return s;
    }

    /** A new chat in a project, the keyboard up, and optionally text ready to send. */
    private void startChat(String pid, String text) {
        projectId = pid;
        chatId = store.newChat(projectId).optString("id");
        focusInput = true;
        pendingText = text;
        go(Screen.CHAT);
    }

    /** A section title, an optional count and an optional "New" button. */
    private View sectionHead(String title, String count, View.OnClickListener onNew) {
        LinearLayout head = row();
        head.setPadding(dp(4), 0, 0, 0);
        head.addView(sans(title, 18, TEXT, Theme.sansBold()));
        if (count != null) {
            TextView c = sans(count, 13, MUTED, Theme.sansMedium());
            c.setPadding(dp(8), dp(2), 0, 0);
            head.addView(c);
        }
        head.addView(spacer(), spacerParams());
        if (onNew != null) {
            TextView add = smallPill("New", Icons.Kind.PLUS, onNew);
            ((LinearLayout.LayoutParams) add.getLayoutParams()).rightMargin = 0;
            head.addView(add);
        }
        return head;
    }

    private void plansRefreshed() { if (screen == Screen.PROJECTS) show(false); }

    private static String windowName(int minutes) {
        if (minutes <= 0) return "Plan limit";
        if (minutes % 10080 == 0) return minutes / 10080 == 1 ? "Weekly limit" : (minutes / 10080) + "-week limit";
        if (minutes % 1440 == 0) return minutes / 1440 == 1 ? "Daily limit" : (minutes / 1440) + "-day limit";
        if (minutes % 60 == 0) return (minutes / 60) + "-hour limit";
        return minutes + "-minute limit";
    }

    private static String resetText(Object resetsAt) {
        if (!(resetsAt instanceof Number)) return "";
        long v = ((Number) resetsAt).longValue();
        long when = v > 1_000_000_000L ? v * 1000 : System.currentTimeMillis() + v * 1000;  // epoch s or seconds-from-now
        if (when < System.currentTimeMillis()) return "";
        return "  \u00B7  resets " + DateUtils.getRelativeTimeSpanString(when, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS);
    }

    private static String compact(long n) {
        if (n >= 1_000_000) return String.format(java.util.Locale.US, "%.1fM", n / 1e6);
        if (n >= 1_000) return String.format(java.util.Locale.US, "%.1fk", n / 1e3);
        return Long.toString(n);
    }

    private String greeting() {
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        return h < 5 ? "Late night thinking" : h < 12 ? "Good morning" : h < 17 ? "Good afternoon" : "Good evening";
    }

    private String architect(List<String> on) {
        String a = store.setting("architect", "claude");
        return on.contains(a) ? a : on.get(0);
    }

    private List<String> councilOrder(List<String> on) {
        List<String> order = new ArrayList<>();
        String arch = architect(on);
        order.add(arch);
        for (String id : on) if (!id.equals(arch)) order.add(id);
        return order;
    }

    private void pickArchitect(List<String> on) {
        String[] names = new String[on.size()];
        for (int i = 0; i < on.size(); i++) names[i] = nice(on.get(i));
        dialog().setTitle("Who designs the answer?")
                .setItems(names, (d, i) -> { store.setSetting("architect", on.get(i)); show(false); })
                .show();
    }

    private void editProject(JSONObject p) {
        LinearLayout box = column();
        box.setPadding(dp(22), dp(10), dp(22), 0);
        EditText name = field("Name", false);
        EditText instr = field("What is this project about? Goals, context, constraints, tone\u2026", true);
        if (p != null) { name.setText(p.optString("name")); instr.setText(p.optString("instructions")); }
        box.addView(name);
        box.addView(gap(instr, 12, 0));
        dialog().setTitle(p == null ? "New project" : "Edit project")
                .setView(box)
                .setPositiveButton("Save", (d, w) -> {
                    String n = name.getText().toString().trim();
                    if (n.isEmpty()) n = "Untitled";
                    if (p == null) { projectId = store.newProject(n, instr.getText().toString().trim()).optString("id"); go(Screen.PROJECT); }
                    else { store.updateProject(p.optString("id"), n, instr.getText().toString().trim()); show(false); }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // ================= one project =================

    private View projectScreen() {
        JSONObject p = store.project(projectId);
        LinearLayout page = column();
        page.setPadding(dp(20), dp(14), dp(20), dp(32));
        LinearLayout bar = row();
        bar.addView(iconButton(Icons.Kind.BACK, v -> go(Screen.PROJECTS)));
        bar.addView(spacer(), spacerParams());
        bar.addView(iconButton(Icons.Kind.EDIT, v -> editProject(p)));
        page.addView(bar);

        LinearLayout head = row();
        head.setPadding(0, dp(22), 0, 0);
        head.addView(tile(p.optString("name"), false));
        TextView title = sans(p.optString("name"), 28, TEXT, Theme.serif());
        title.setPadding(dp(14), 0, 0, 0);
        head.addView(title, weight());
        page.addView(head);

        String instr = p.optString("instructions").trim();
        LinearLayout ins = card(18);
        ins.addView(label("INSTRUCTIONS"));
        TextView it = instr.isEmpty() ? sans("Add instructions so the council knows what this project is about", 14.5f, GOLD, Theme.sans())
                : sans(clip(instr, 260), 15, SOFT, Theme.serifItalic());
        it.setLineSpacing(0, 1.22f);
        ins.addView(gap(it, 8, 0));
        ins.setOnClickListener(v -> editProject(p));
        page.addView(gap(ins, 20, 0));

        page.addView(gap(codeCard(p), 12, 0));

        page.addView(gap(iconPill("New chat", Icons.Kind.PLUS, true, v -> {
            chatId = store.newChat(projectId).optString("id");
            focusInput = true;
            go(Screen.CHAT);
        }), 20, 0));

        List<JSONObject> chats = store.chats(projectId);
        if (!chats.isEmpty()) {
            page.addView(gap(sectionHead("Chats", String.valueOf(chats.size()), null), 30, 10));
            LinearLayout list = card(20);
            list.setPadding(0, dp(4), 0, dp(4));
            for (int i = 0; i < chats.size(); i++) {
                JSONObject c = chats.get(i);
                String id = c.optString("id");
                if (i > 0) list.addView(divider(62));
                boolean live = council.isRunning(id);
                String st = live ? "Debating now" : lastState(id);
                View r = listRow(iconTile(Icons.Kind.CHAT, live ? GOLD : SOFT, live ? GOLD_DIM : SURFACE2), c.optString("title"),
                        (st.isEmpty() ? "" : st + "  \u00B7  ") + ago(c.optLong("updated")), live);
                r.setOnClickListener(v -> { chatId = id; go(Screen.CHAT); });
                r.setOnLongClickListener(v -> { confirm("Delete this chat?", null, () -> { store.deleteChat(id); show(false); }); return true; });
                list.addView(r);
            }
            page.addView(list);
        } else {
            TextView none = sans("No chats yet. Start one and the council gets to work.", 14, MUTED, Theme.sans());
            none.setGravity(Gravity.CENTER);
            page.addView(gap(none, 28, 0));
        }
        return scroll(page);
    }

    private String lastState(String id) {
        List<JSONObject> m = store.messages(id);
        for (int i = m.size() - 1; i >= 0; i--)
            if ("final".equals(m.get(i).optString("role"))) return shortState(m.get(i).optString("state"));
        return "";
    }

    // ================= chat =================

    private View chatScreen() {
        JSONObject c = store.chat(chatId);
        LinearLayout root = column();

        LinearLayout bar = row();
        bar.setPadding(dp(14), dp(10), dp(16), dp(10));
        bar.addView(iconButton(Icons.Kind.BACK, v -> go(Screen.PROJECT)));
        LinearLayout heads = column();
        heads.setPadding(dp(12), 0, dp(10), 0);
        TextView title = sans(c.optString("title"), 16, TEXT, Theme.sansMedium());
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        heads.addView(title);
        JSONObject proj = store.projectOfChat(chatId);
        String repoPath = proj == null ? "" : proj.optString("repoPath");
        if (!repoPath.isEmpty()) heads.addView(gap(syncLine(repoPath, 11.5f), 2, 0));
        else if (proj != null) heads.addView(gap(sans(proj.optString("name"), 11.5f, MUTED, Theme.sans()), 2, 0));
        bar.addView(heads, weight());
        List<String> on = council.enabledModels();
        if (!on.isEmpty()) bar.addView(avatarStack(councilOrder(on), 24));
        root.addView(bar);
        View hair = new View(this);
        hair.setBackgroundColor(HAIR);
        root.addView(hair, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        msgList = column();
        msgList.setPadding(dp(18), dp(6), dp(18), dp(20));
        msgScroll = new ScrollView(this);
        msgScroll.setVerticalScrollBarEnabled(false);
        msgScroll.addView(msgList);
        // The messages, with a small round arrow that appears when you scroll up and jumps back to the latest.
        android.widget.FrameLayout frame = new android.widget.FrameLayout(this);
        frame.addView(msgScroll, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        ImageView jump = new ImageView(this);
        jump.setImageDrawable(new Icons(Icons.Kind.DOWN, TEXT, dp(2f)));
        jump.setBackground(Theme.oval(RAISED));
        jump.setPadding(dp(9), dp(9), dp(9), dp(9));
        jump.setElevation(dp(4));
        jump.setContentDescription("Go to the latest message");
        jump.setVisibility(View.GONE);
        jump.setOnClickListener(v -> scrollToLatest(true));
        android.widget.FrameLayout.LayoutParams jl = new android.widget.FrameLayout.LayoutParams(dp(40), dp(40),
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        jl.bottomMargin = dp(10);
        frame.addView(jump, jl);
        jumpBtn = jump;
        msgScroll.setOnScrollChangeListener((v, x, y, ox, oy) -> updateJump());
        root.addView(frame, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        LinearLayout dock = column();
        dock.setPadding(dp(12), dp(4), dp(12), dp(12));
        LinearLayout box = column();
        box.setPadding(dp(16), dp(12), dp(8), dp(8));
        box.setBackground(Theme.rounded(this, SURFACE, LINE, 24));
        input = new EditText(this);
        input.setHint("Ask the council, or @mention one model\u2026");
        input.setHintTextColor(MUTED);
        input.setTextColor(TEXT);
        input.setTextSize(16);
        input.setTypeface(Theme.sans());
        input.setBackground(null);
        input.setPadding(0, dp(4), 0, dp(4));
        input.setMaxLines(7);
        if (pendingText != null) { input.setText(pendingText); input.setSelection(pendingText.length()); pendingText = null; }
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        box.addView(input);
        if (!String.valueOf(chatId).equals(pendingChat)) { pending.clear(); pendingChat = chatId; }  // files stay with their chat
        pendingRow = row();
        pendingRow.setPadding(0, 0, 0, dp(6));
        android.widget.HorizontalScrollView pendingScroll = new android.widget.HorizontalScrollView(this);
        pendingScroll.setHorizontalScrollBarEnabled(false);
        pendingScroll.addView(pendingRow);
        box.addView(pendingScroll, 0);
        paintPending();
        LinearLayout tools = row();
        tools.setPadding(0, dp(6), 0, 0);
        ImageView attach = Theme.icon(this, Icons.Kind.PLUS, SOFT);
        attach.setPadding(dp(8), dp(8), dp(8), dp(8));
        attach.setBackground(Theme.oval(SURFACE2));
        attach.setContentDescription("Attach pictures, videos or files");
        attach.setOnClickListener(v -> pickFiles());
        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(dp(34), dp(34));
        al.rightMargin = dp(8);
        tools.addView(attach, al);
        micBtn = Theme.icon(this, Icons.Kind.MIC, SOFT);
        micBtn.setPadding(dp(8), dp(8), dp(8), dp(8));
        micBtn.setBackground(Theme.oval(SURFACE2));
        micBtn.setContentDescription("Speak your message");
        micBtn.setOnClickListener(v -> toggleSpeech());
        LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(dp(34), dp(34));
        ml.rightMargin = dp(8);
        tools.addView(micBtn, ml);
        modePill = sans("", 13, SOFT, Theme.sansMedium());
        modePill.setPadding(dp(12), dp(7), dp(10), dp(7));
        modePill.setBackground(Theme.rounded(this, SURFACE2, 0, 12));
        modePill.setOnClickListener(v -> pickMode());
        updateModePill();
        tools.addView(modePill);
        tools.addView(spacer(), spacerParams());
        sendBtn = sendCircle();
        sendBtn.setOnClickListener(v -> { if (council.isRunning(chatId)) council.stop(chatId); else send(); });
        tools.addView(sendBtn, new LinearLayout.LayoutParams(dp(40), dp(40)));
        box.addView(tools);
        LinearLayout mentionBar = row();
        mentionBar.setPadding(dp(4), 0, 0, dp(8));
        mentionBar.setVisibility(View.GONE);
        android.widget.HorizontalScrollView mentionScroll = new android.widget.HorizontalScrollView(this);
        mentionScroll.setHorizontalScrollBarEnabled(false);
        mentionScroll.addView(mentionBar);
        dock.addView(mentionScroll);
        dock.addView(box);
        root.addView(dock);
        setupMentions(mentionBar);

        renderMessages(false);
        scrollToLatest(false);  // a chat always opens at the latest message
        if (focusInput) {
            focusInput = false;
            input.requestFocus();
            input.postDelayed(() -> ((InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE))
                    .showSoftInput(input, InputMethodManager.SHOW_IMPLICIT), 250);
        }
        return root;
    }

    private static final Pattern MENTION = Pattern.compile("(?<![\\w.])@([A-Za-z][\\w-]*)");

    /** Model ids @mentioned in the text, in order. @all / @council (or none) means the whole council. */
    private List<String> mentioned(String text) {
        List<String> ids = new ArrayList<>();
        Matcher m = MENTION.matcher(text);
        while (m.find()) {
            String w = m.group(1).toLowerCase();
            if (w.equals("all") || w.equals("council") || w.equals("everyone")) return new ArrayList<>();
            for (Models.Model mm : models.values())
                if (!"tool".equals(mm.kind) && mm.mentions.contains(w) && !ids.contains(mm.id)) ids.add(mm.id);
        }
        return ids;
    }

    /** Shows model chips while you type "@...", and fills in the name you tap. */
    private void setupMentions(LinearLayout bar) {
        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(android.text.Editable e) {
                int cur = input.getSelectionStart();
                String before = cur < 0 ? "" : e.subSequence(0, cur).toString();
                Matcher m = Pattern.compile("(?:^|\\s)@([A-Za-z]*)$").matcher(before);
                bar.removeAllViews();
                if (!m.find()) { bar.setVisibility(View.GONE); return; }
                String typed = m.group(1).toLowerCase();
                int start = cur - typed.length() - 1;
                for (String id : council.enabledModels()) {
                    Models.Model mm = models.get(id);
                    if (mm == null || "tool".equals(mm.kind)) continue;
                    String handle = mm.mentions.size() > 1 ? mm.mentions.get(1) : mm.id;
                    boolean match = typed.isEmpty();
                    for (String a : mm.mentions) match |= a.startsWith(typed);
                    if (!match) continue;
                    LinearLayout chip = row();
                    chip.setPadding(dp(6), dp(5), dp(12), dp(5));
                    chip.setBackground(Theme.rounded(HomeActivity.this, SURFACE2, LINE, 16));
                    chip.addView(Theme.avatar(HomeActivity.this, mm.name, color(id), 22), new LinearLayout.LayoutParams(dp(22), dp(22)));
                    TextView n = sans(mm.name, 13, TEXT, Theme.sansMedium());
                    n.setPadding(dp(8), 0, 0, 0);
                    chip.addView(n);
                    chip.setOnClickListener(v -> {
                        String now = input.getText().toString();
                        int c2 = Math.min(input.getSelectionStart(), now.length());
                        String ins = "@" + handle + " ";
                        String next = now.substring(0, Math.max(0, start)) + ins + now.substring(c2);
                        input.setText(next);
                        input.setSelection(Math.min(next.length(), Math.max(0, start) + ins.length()));
                    });
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    lp.rightMargin = dp(8);
                    bar.addView(chip, lp);
                }
                bar.setVisibility(bar.getChildCount() > 0 ? View.VISIBLE : View.GONE);
            }
        });
    }

    private void updateModePill() {
        String m = store.setting("mode", "standard");
        modePill.setText(m.equals("quick") ? "Quick" : m.equals("deep") ? "Deep" : "Standard");
        withIcon(modePill, Icons.Kind.DOWN, MUTED, true);
    }

    private void pickMode() {
        String[] ids = {"quick", "standard", "deep"};
        String[] labels = {"Quick  \u00B7  1 critic, up to 2 rounds", "Standard  \u00B7  2 critics, up to 3 rounds",
                "Deep  \u00B7  2 critics, up to 5 rounds"};
        dialog().setTitle("How hard should they think?")
                .setItems(labels, (d, i) -> { store.setSetting("mode", ids[i]); updateModePill(); })
                .show();
    }

    private void send() {
        String t = input.getText().toString().trim();
        if (t.isEmpty() && !pending.isEmpty()) t = "Have a look at " + (pending.size() == 1 ? "this." : "these.");
        if (t.isEmpty() || council.isRunning(chatId)) return;
        if (preparing > 0) { toast("Still preparing your files\u2026"); return; }
        if (council.enabledModels().isEmpty()) { toast("No model has passed the safety tests yet. Open Settings."); return; }
        List<String> direct = mentioned(t);
        input.setText("");
        hideKeyboard();
        org.json.JSONArray files = pending.isEmpty() ? null : Attachments.toArray(pending);
        pending.clear();
        paintPending();
        council.ask(chatId, t, store.setting("mode", "standard"), direct.isEmpty() ? null : direct, false, null, files);
        renderMessages(true);
    }

    // ---------- attachments ----------

    private static final int PICK_FILES = 41;
    private final List<JSONObject> pending = new ArrayList<>();  // prepared files waiting for Send
    private volatile int preparing;
    private LinearLayout pendingRow;
    private String pendingChat;

    // ---------- speaking instead of typing ----------
    // The phone's own speech service turns speech into text; the words land in the chat box for you to check and
    // send. Nothing is sent by itself. The app keeps no audio.
    private static final int MIC_PERMISSION = 7302, SPEAK_INTENT = 7303;
    private android.speech.SpeechRecognizer speech;
    private ImageView micBtn;
    private boolean listening;
    private String speechBefore = "", speechAfter = "";

    private void toggleSpeech() {
        if (listening) { stopSpeech(false); return; }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, MIC_PERMISSION);
            return;
        }
        startSpeech();
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] perms, int[] results) {
        super.onRequestPermissionsResult(request, perms, results);
        if (request != MIC_PERMISSION) return;
        if (results.length > 0 && results[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) startSpeech();
        else speechByDialog();  // the phone's own speech screen needs no microphone permission for this app
    }

    private void startSpeech() {
        if (input == null) return;
        if (!android.speech.SpeechRecognizer.isRecognitionAvailable(this)) { speechByDialog(); return; }
        if (speech == null) {
            speech = android.speech.SpeechRecognizer.createSpeechRecognizer(this);
            speech.setRecognitionListener(new android.speech.RecognitionListener() {
                @Override public void onReadyForSpeech(android.os.Bundle b) { paintMic(true); }
                @Override public void onBeginningOfSpeech() { }
                @Override public void onRmsChanged(float db) {
                    if (micBtn != null && listening) {
                        float s = 1f + Math.max(0f, Math.min(db, 10f)) / 40f;  // a gentle pulse with your voice
                        micBtn.setScaleX(s);
                        micBtn.setScaleY(s);
                    }
                }
                @Override public void onBufferReceived(byte[] b) { }
                @Override public void onEndOfSpeech() { }
                @Override public void onError(int error) {
                    boolean nothing = error == android.speech.SpeechRecognizer.ERROR_NO_MATCH
                            || error == android.speech.SpeechRecognizer.ERROR_SPEECH_TIMEOUT;
                    stopSpeech(true);
                    if (error == android.speech.SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) speechByDialog();
                    else if (error == android.speech.SpeechRecognizer.ERROR_NETWORK
                            || error == android.speech.SpeechRecognizer.ERROR_NETWORK_TIMEOUT)
                        toast("Speech needs a connection right now. Try again, or type.");
                    else if (nothing) toast("I didn't catch that. Tap the microphone and speak again.");
                    else if (error != android.speech.SpeechRecognizer.ERROR_CLIENT) toast("Speech stopped. Tap the microphone to try again.");
                }
                @Override public void onResults(android.os.Bundle b) {
                    putSpeech(first(b), true);
                    stopSpeech(true);
                }
                @Override public void onPartialResults(android.os.Bundle b) { putSpeech(first(b), false); }
                @Override public void onEvent(int t, android.os.Bundle b) { }
            });
        }
        String now = input.getText().toString();
        int at = Math.max(0, Math.min(input.getSelectionStart(), now.length()));
        speechBefore = now.substring(0, at);
        speechAfter = now.substring(at);
        Intent i = new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(android.speech.RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        i.putExtra(android.speech.RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
        i.putExtra("android.speech.extra.SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS", 2500L);  // room to pause
        listening = true;
        paintMic(true);
        input.setHint("Listening\u2026 speak now");
        try { speech.startListening(i); } catch (Exception e) { stopSpeech(true); speechByDialog(); }
    }

    private static String first(android.os.Bundle b) {
        java.util.ArrayList<String> r = b == null ? null : b.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION);
        return r == null || r.isEmpty() ? "" : r.get(0);
    }

    /** Your words go where the cursor was, keeping what you'd typed before and after. */
    private void putSpeech(String said, boolean last) {
        if (input == null || said == null || said.trim().isEmpty()) return;
        String gap = speechBefore.isEmpty() || speechBefore.endsWith(" ") || speechBefore.endsWith("\n") ? "" : " ";
        String words = said.trim();
        if (speechBefore.trim().isEmpty() || speechBefore.trim().matches("(?s).*[.!?]$"))
            words = Character.toUpperCase(words.charAt(0)) + words.substring(1);
        String head = speechBefore + gap + words;
        String tail = speechAfter.isEmpty() || speechAfter.startsWith(" ") ? speechAfter : " " + speechAfter;
        input.setText(head + tail);
        input.setSelection(Math.min(head.length(), input.length()));
        if (last) { speechBefore = head; speechAfter = tail; }
    }

    /** quietly=false (you tapped the microphone again): stop listening and keep what you said, which still
     *  arrives in onResults. quietly=true: drop the recognizer (results came, an error, or you left the chat). */
    private void stopSpeech(boolean quietly) {
        boolean was = listening;
        listening = false;
        if (speech != null) {
            try {
                if (was && !quietly) speech.stopListening();
                else { speech.cancel(); speech.destroy(); speech = null; }
            } catch (Exception ignored) { speech = null; }
        }
        paintMic(false);
        if (input != null) input.setHint("Ask the council, or @mention one model\u2026");
    }

    private void paintMic(boolean on) {
        if (micBtn == null) return;
        micBtn.setImageDrawable(new Icons(Icons.Kind.MIC, on ? ON_GOLD : SOFT, dp(2f)));
        micBtn.setBackground(Theme.oval(on ? GOLD : SURFACE2));
        if (!on) { micBtn.setScaleX(1f); micBtn.setScaleY(1f); }
    }

    /** No speech service the app can use directly: the phone's own speech screen, if it has one. */
    private void speechByDialog() {
        Intent i = new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Speak your message");
        if (input != null) {
            String now = input.getText().toString();
            int at = Math.max(0, Math.min(input.getSelectionStart(), now.length()));
            speechBefore = now.substring(0, at);
            speechAfter = now.substring(at);
        }
        try { startActivityForResult(i, SPEAK_INTENT); }
        catch (Exception e) { toast("This phone has no speech service. Install or turn on Google voice typing to speak messages."); }
    }

    private void pickFiles() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try { startActivityForResult(i, PICK_FILES); } catch (Exception e) { toast("No file picker on this phone."); }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == SPEAK_INTENT) {
            if (result == RESULT_OK && data != null) {
                java.util.ArrayList<String> r = data.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS);
                if (r != null && !r.isEmpty()) putSpeech(r.get(0), true);
            }
            return;
        }
        if (request != PICK_FILES || result != RESULT_OK || data == null || chatId == null) return;
        List<android.net.Uri> uris = new ArrayList<>();
        if (data.getClipData() != null)
            for (int k = 0; k < data.getClipData().getItemCount(); k++) uris.add(data.getClipData().getItemAt(k).getUri());
        else if (data.getData() != null) uris.add(data.getData());
        String chat = chatId;
        preparing++;
        paintPending();
        new Thread(() -> {
            List<JSONObject> got = new ArrayList<>();
            List<String> refused = new ArrayList<>();
            for (android.net.Uri u : uris) {
                try { got.addAll(Attachments.add(this, council.runtime(), chat, u)); }
                catch (Attachments.Refused r) { refused.add(r.getMessage()); }
                catch (Exception e) { refused.add("A file couldn't be read: " + e.getMessage()); }
            }
            runOnUiThread(() -> {
                preparing--;
                if (chat.equals(pendingChat)) pending.addAll(got);
                int pics = 0;
                for (JSONObject o : pending) if ("image".equals(o.optString("kind"))) pics++;
                if (pics > 6) toast("The council looks at the first 6 pictures in a message.");
                if (!refused.isEmpty()) dialog().setTitle("Not attached").setMessage(String.join("\n\n", refused))
                        .setPositiveButton("OK", null).show();
                paintPending();
            });
        }).start();
    }

    /** The files waiting in the chat box, each with an x to take it out. */
    private void paintPending() {
        LinearLayout r = pendingRow;
        if (r == null) return;
        r.removeAllViews();
        for (JSONObject o : new ArrayList<>(pending)) {
            View chip = attachmentChip(o, v -> { pending.remove(o); paintPending(); });
            r.addView(chip);
        }
        if (preparing > 0) r.addView(sans("Preparing\u2026", 12.5f, MUTED, Theme.sans()));
        ((View) r.getParent()).setVisibility(pending.isEmpty() && preparing == 0 ? View.GONE : View.VISIBLE);
    }

    /** A small tile for one attachment: a thumbnail for pictures, a name for text; remove is optional. */
    private View attachmentChip(JSONObject o, View.OnClickListener remove) {
        LinearLayout c = row();
        c.setPadding(dp(4), dp(4), dp(remove == null ? 10 : 4), dp(4));
        c.setBackground(Theme.rounded(this, SURFACE2, HAIR, 12));
        java.io.File f = Attachments.local(council.runtime(), o.optString("path"));
        if ("image".equals(o.optString("kind")) && f != null && f.isFile()) {
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            android.graphics.BitmapFactory.Options op = new android.graphics.BitmapFactory.Options();
            op.inSampleSize = 8;
            iv.setImageBitmap(android.graphics.BitmapFactory.decodeFile(f.getPath(), op));
            iv.setClipToOutline(true);
            iv.setBackground(Theme.rounded(this, SURFACE, 0, 8));
            c.addView(iv, new LinearLayout.LayoutParams(dp(36), dp(36)));
        } else {
            ImageView iv = Theme.icon(this, Icons.Kind.COPY, SOFT);
            iv.setPadding(dp(8), dp(8), dp(8), dp(8));
            c.addView(iv, new LinearLayout.LayoutParams(dp(36), dp(36)));
        }
        TextView n = sans(o.optString("label", o.optString("name")), 12, SOFT, Theme.sans());
        n.setSingleLine(true);
        n.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        n.setMaxWidth(dp(150));
        n.setPadding(dp(8), 0, dp(4), 0);
        c.addView(n);
        if (remove != null) {
            TextView x = sans("\u2715", 13, MUTED, Theme.sans());
            x.setPadding(dp(6), dp(4), dp(6), dp(4));
            x.setContentDescription("Remove");
            x.setOnClickListener(remove);
            c.addView(x);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(6);
        c.setLayoutParams(lp);
        return c;
    }

    private ImageView jumpBtn;

    /** To the very end of the chat: the latest message. */
    private void scrollToLatest(boolean smooth) {
        ScrollView sv = msgScroll;
        if (sv == null) return;
        afterLayout(() -> {
            int bottom = Math.max(0, msgList.getHeight() - sv.getHeight() + sv.getPaddingBottom());
            if (smooth) sv.smoothScrollTo(0, bottom); else sv.scrollTo(0, bottom);
            updateJump();
        });
    }

    /** Shows the jump arrow once you are more than about a screen's third above the latest message. */
    private void updateJump() {
        ScrollView sv = msgScroll;
        ImageView j = jumpBtn;
        if (sv == null || j == null || msgList == null) return;
        int below = msgList.getHeight() - (sv.getScrollY() + sv.getHeight());
        boolean show = below > Math.max(dp(160), sv.getHeight() / 3);
        int want = show ? View.VISIBLE : View.GONE;
        if (j.getVisibility() != want) j.setVisibility(want);
    }

    private void renderMessages(boolean scrollDown) {
        if (msgList == null) return;
        stopPulses();
        boolean busy = council.isRunning(chatId);
        sendBtn.setImageDrawable(new Icons(busy ? Icons.Kind.STOP : Icons.Kind.SEND, busy ? RED : ON_GOLD, dp(2.2f)));
        sendBtn.setBackground(Theme.oval(busy ? RED_DIM : GOLD));
        sendBtn.setContentDescription(busy ? "Stop" : "Send");
        msgList.removeAllViews();
        lastUserView = null;
        lastAnswerView = null;
        List<JSONObject> msgs = store.messages(chatId);
        if (msgs.isEmpty()) { msgList.addView(emptyState()); return; }
        List<List<JSONObject>> turns = new ArrayList<>();
        for (JSONObject m : msgs) {
            if ("user".equals(m.optString("role")) || turns.isEmpty()) turns.add(new ArrayList<>());
            turns.get(turns.size() - 1).add(m);
        }
        for (int t = 0; t < turns.size(); t++) renderTurn(t, turns.get(t), busy && t == turns.size() - 1);
        if (!scrollDown) return;
        View answer = lastAnswerView;
        if (busy || answer == null) msgScroll.post(() -> msgScroll.fullScroll(View.FOCUS_DOWN));
        else afterLayout(() -> msgScroll.smoothScrollTo(0, Math.max(0, topIn(answer) - dp(12))));
    }

    private View emptyState() {
        LinearLayout e = column();
        e.setGravity(Gravity.CENTER_HORIZONTAL);
        e.setPadding(dp(8), dp(48), dp(8), 0);
        ImageView logo = new ImageView(this);
        logo.setImageDrawable(new Logo(true));
        e.addView(logo, new LinearLayout.LayoutParams(dp(60), dp(60)));
        TextView h = sans("What should the council work on?", 26, TEXT, Theme.serif());
        h.setGravity(Gravity.CENTER);
        e.addView(gap(h, 18, 8));
        TextView sub = sans("One model drafts, the others challenge it, and it\u2019s revised until they agree.",
                14, MUTED, Theme.sans());
        sub.setGravity(Gravity.CENTER);
        sub.setLineSpacing(0, 1.2f);
        e.addView(gap(sub, 0, 24));
        for (String s : SUGGESTIONS) {
            TextView chip = sans(s, 14, SOFT, Theme.sans());
            chip.setPadding(dp(16), dp(13), dp(16), dp(13));
            chip.setBackground(Theme.rounded(this, SURFACE, HAIR, 14));
            chip.setOnClickListener(v -> { input.setText(s); input.setSelection(s.length()); input.requestFocus(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(8);
            e.addView(chip, lp);
        }
        return e;
    }

    private void renderTurn(int index, List<JSONObject> turn, boolean live) {
        JSONObject fin = null;
        List<JSONObject> debate = new ArrayList<>();
        for (JSONObject m : turn) {
            String r = m.optString("role");
            if ("user".equals(r)) {
                lastUserView = userBubble(m.optString("text"));
                msgList.addView(lastUserView);
                org.json.JSONArray files = m.optJSONArray("attachments");
                if (files != null && files.length() > 0) msgList.addView(sentFiles(files));
            }
            else if ("final".equals(r)) fin = m;
            else debate.add(m);
        }
        String key = chatId + ":" + index;
        boolean direct = fin != null && "ANSWERED".equals(fin.optString("state"));
        for (JSONObject m : debate) direct |= "direct".equals(m.optString("kind")) || "picture".equals(m.optString("kind"));
        boolean open = direct || !collapsedTurns.contains(key);

        if (open || live) {
            LinearLayout flow = column();
            flow.setPadding(0, dp(14), 0, 0);
            for (JSONObject m : debate) {
                if ("revision".equals(m.optString("kind")))
                    flow.addView(roundDivider(m.optBoolean("final") ? "Final touches" : "Round " + m.optInt("version")));
                flow.addView(agentBubble(m));
            }
            if (live) flow.addView(thinkingRow());
            msgList.addView(flow);
        }
        if (fin != null && !live && !"ANSWERED".equals(fin.optString("state"))) {
            lastAnswerView = answerBlock(fin, debate, key, open);
            msgList.addView(lastAnswerView);
        }
    }

    /** Your attachments under your message, right-aligned and scrollable. */
    private View sentFiles(org.json.JSONArray files) {
        LinearLayout row = row();
        for (int i = 0; i < files.length(); i++) {
            JSONObject o = files.optJSONObject(i);
            if (o != null) row.addView(attachmentChip(o, null));
        }
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.addView(row);
        LinearLayout wrap = new LinearLayout(this);
        wrap.setGravity(Gravity.END);
        wrap.setPadding(dp(56), dp(6), 0, 0);
        wrap.addView(hs);
        return wrap;
    }

    private View userBubble(String s) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setGravity(Gravity.END);
        wrap.setPadding(dp(56), dp(22), 0, 0);
        TextView t = sans("", 15.5f, TEXT, Theme.sans());
        SpannableStringBuilder sb = new SpannableStringBuilder(s);
        Matcher mm = MENTION.matcher(s);
        while (mm.find()) {
            sb.setSpan(new ForegroundColorSpan(GOLD), mm.start(), mm.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.setSpan(new Theme.FontSpan(Theme.sansBold()), mm.start(), mm.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        t.setText(sb);
        t.setTextIsSelectable(true);
        t.setLineSpacing(0, 1.15f);
        t.setPadding(dp(16), dp(11), dp(16), dp(11));
        GradientDrawable g = new GradientDrawable();
        g.setColor(Theme.RAISED);
        float r = dp(20);
        g.setCornerRadii(new float[]{r, r, r, r, dp(6), dp(6), r, r});
        t.setBackground(g);
        wrap.addView(t);
        return wrap;
    }

    /**
     * The exact connector call a model wants to make, with Allow and Don't. Allow runs exactly what is shown
     * (the engine runs approved calls first and only for tools that aren't off); Don't tells the model to go on
     * without it. Only the latest card has buttons.
     */
    private View approvalCard(JSONObject f, JSONObject a, boolean latest) {
        LinearLayout box = column();
        box.setPadding(dp(14), dp(12), dp(14), dp(12));
        box.setBackground(Theme.rounded(this, SURFACE2, ORANGE_DIM, 14));
        String who = nice(a.optString("agent"));
        box.addView(sans(who + " wants to use " + a.optString("connector_name") + ": " + a.optString("tool"), 14.5f, TEXT, Theme.sansMedium()));
        String args;
        try { args = a.optJSONObject("arguments") == null ? "{}" : a.optJSONObject("arguments").toString(2); }
        catch (Exception e) { args = String.valueOf(a.opt("arguments")); }
        if (args.length() > 1500) args = args.substring(0, 1500) + "\n\u2026";
        TextView t = sans(args, 12, SOFT, Theme.sans());
        t.setTypeface(Typeface.MONOSPACE);
        t.setTextIsSelectable(true);
        t.setPadding(dp(10), dp(8), dp(10), dp(8));
        t.setBackground(Theme.rounded(this, BG, HAIR, 10));
        box.addView(gap(t, 8, 0));
        if (latest && !council.isRunning(chatId)) {
            box.addView(gap(sans("It runs only if you allow it, exactly as shown.", 12, MUTED, Theme.sans()), 8, 0));
            LinearLayout btns = row();
            String q = f.optString("task", f.optString("question"));
            org.json.JSONArray before = f.optJSONArray("approved_calls");
            List<String> direct = new ArrayList<>();
            org.json.JSONArray d = f.optJSONArray("direct");
            for (int i = 0; d != null && i < d.length(); i++) direct.add(d.optString(i));
            View allow = pill("Allow once", true, v -> {
                org.json.JSONArray calls = new org.json.JSONArray();
                for (int i = 0; before != null && i < before.length(); i++) calls.put(before.opt(i));
                JSONObject c = new JSONObject();
                Store.set(c, "connector", a.optString("connector"));
                Store.set(c, "tool", a.optString("tool"));
                Store.set(c, "arguments", a.optJSONObject("arguments") == null ? new JSONObject() : a.optJSONObject("arguments"));
                calls.put(c);
                council.ask(chatId, "Allowed " + a.optString("connector_name") + ": " + a.optString("tool"),
                        store.setting("mode", "standard"), direct.isEmpty() ? null : direct, false, q,
                        f.optJSONArray("attachments"), calls);
                renderMessages(true);
            });
            View deny = pill("Don't", false, v -> {
                council.ask(chatId, "Not allowed: " + a.optString("connector_name") + ": " + a.optString("tool"),
                        store.setting("mode", "standard"), direct.isEmpty() ? null : direct, false,
                        q + "\n\n(The user didn't allow " + a.optString("tool") + ". Answer without it, and don't ask for it again.)",
                        f.optJSONArray("attachments"), before);
                renderMessages(true);
            });
            btns.addView(allow);
            View sp = new View(this);
            btns.addView(sp, new LinearLayout.LayoutParams(dp(8), 1));
            btns.addView(deny);
            box.addView(gap(btns, 10, 0));
        }
        return box;
    }

    private View answerBlock(JSONObject f, List<JSONObject> debate, String key, boolean open) {
        String state = f.optString("state");
        String answer = f.optString("final");
        boolean good = "CONVERGED".equals(state) || f.optBoolean("resolved");
        LinearLayout b = column();
        b.setPadding(dp(16), dp(14), dp(16), dp(14));
        b.setBackground(Theme.rounded(this, Theme.SURFACE, answer.isEmpty() ? RED_DIM : good ? Theme.GOLD_LINE : ORANGE_DIM, 20));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(open ? 4 : 18);
        b.setLayoutParams(lp);

        LinearLayout head = row();
        int accent = answer.isEmpty() ? RED : GOLD;
        head.addView(Theme.icon(this, Icons.Kind.SPARK, accent), new LinearLayout.LayoutParams(dp(16), dp(16)));
        TextView ht = sans("Council answer", 13.5f, accent, Theme.sansBold());
        ht.setPadding(dp(8), 0, 0, 0);
        head.addView(ht, weight());
        head.addView(stateChip(state, debate, f.optBoolean("resolved")));
        b.addView(head);

        String summary = f.optString("summary");
        JSONObject approval = f.optJSONObject("approval");
        if (approval != null) {  // a model asked for a connector tool that waits for your OK
            List<JSONObject> all = store.messages(chatId);
            JSONObject lastMsg = all.isEmpty() ? null : all.get(all.size() - 1);
            boolean latest = lastMsg != null && lastMsg.optJSONObject("approval") != null
                    && lastMsg.optJSONObject("approval").toString().equals(approval.toString());
            b.addView(gap(approvalCard(f, approval, latest), 10, 0));
            summary = "";
        }
        if (!summary.isEmpty() && (answer.isEmpty() || !good)) {
            TextView s = sans(summary, 13.5f, answer.isEmpty() ? RED : MUTED, Theme.sans());
            s.setLineSpacing(0, 1.2f);
            b.addView(gap(s, 8, 0));
        }
        if (!answer.isEmpty()) b.addView(gap(richText(answer, 16, TEXT), 12, 0));
        JSONObject repo = f.optJSONObject("repo");
        if (repo != null) b.addView(gap(codeChangeBlock(f, repo), 14, 0));
        boolean failedRun = answer.isEmpty() && !f.optString("question").isEmpty()
                && ("FAILED".equals(state) || "CANCELLED".equals(state) || state.startsWith("PAUSED"));
        if (failedRun) {
            String q = f.optString("question");
            b.addView(gap(pill("Try again", true, v -> {
                if (council.isRunning(chatId)) { toast("Wait for the council to finish."); return; }
                council.ask(chatId, q, store.setting("mode", "standard"), null, false, null, f.optJSONArray("attachments"));
                renderMessages(true);
            }), 12, 0));
        }
        if (f.optBoolean("code_read_only") && !answer.isEmpty()) {
            TextView note = sans("Read-only: the council looked at your code and changed nothing.", 12, MUTED, Theme.sans());
            b.addView(gap(note, 12, 0));
            TextView make = pill("Make these changes", false, v -> confirmChanges(f));
            b.addView(gap(make, 10, 0));
        }
        LinearLayout actions = row();
        actions.setPadding(0, dp(14), 0, 0);
        if (!answer.isEmpty() && repo == null) {
            actions.addView(smallPill("Copy", Icons.Kind.COPY, v -> {
                ((ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("answer", answer));
                toast("Copied");
            }));
            actions.addView(smallPill("Share", Icons.Kind.SHARE, v -> {
                Intent share = new Intent(Intent.ACTION_SEND);
                share.setType("text/plain");
                share.putExtra(Intent.EXTRA_TEXT, answer);
                startActivity(Intent.createChooser(share, "Share the answer"));
            }));
        }
        if (!debate.isEmpty()) {
            actions.addView(smallPill(open ? "Hide the conversation" : "Show the conversation",
                    v -> { if (!collapsedTurns.remove(key)) collapsedTurns.add(key); renderMessages(false); }));
        }
        b.addView(actions);
        return b;
    }

    private View stateChip(String state, List<JSONObject> debate, boolean resolved) {
        int rounds = 0;
        for (JSONObject m : debate) if ("review".equals(m.optString("kind"))) rounds = Math.max(rounds, m.optInt("version"));
        String text;
        int fg, bg;
        switch (state) {
            case "CONVERGED":
                text = "Agreed" + (rounds > 1 ? " in " + rounds + " rounds" : "");
                fg = GREEN; bg = GREEN_DIM; break;
            case "ROUND_LIMIT_REACHED":
                if (resolved) { text = "Final points worked in"; fg = GOLD; bg = GOLD_DIM; }
                else { text = "Still some disagreement"; fg = ORANGE; bg = ORANGE_DIM; }
                break;
            case "PARTIAL_REVIEW": text = "Partly reviewed"; fg = ORANGE; bg = ORANGE_DIM; break;
            case "PAUSED_AUTH": text = "Needs sign-in"; fg = RED; bg = RED_DIM; break;
            case "PAUSED_QUOTA": text = "Plan limit hit"; fg = RED; bg = RED_DIM; break;
            case "CANCELLED": text = "Stopped"; fg = MUTED; bg = SURFACE2; break;
            case "NEEDS_DECISION": text = "Waiting for your OK"; fg = ORANGE; bg = ORANGE_DIM; break;
            default: text = "Failed"; fg = RED; bg = RED_DIM;
        }
        TextView c = sans(text, 12, fg, Theme.sansMedium());
        c.setPadding(dp(10), dp(4), dp(10), dp(4));
        c.setBackground(Theme.rounded(this, bg, 0, 12));
        return c;
    }

    private static String shortState(String s) {
        switch (s) {
            case "CONVERGED": return "Agreed";
            case "ROUND_LIMIT_REACHED": return "Round limit";
            case "PARTIAL_REVIEW": return "Partly reviewed";
            case "PAUSED_AUTH": return "Needs sign-in";
            case "PAUSED_QUOTA": return "Plan limit";
            case "CANCELLED": return "Stopped";
            case "FAILED": return "Failed";
            case "ANSWERED": return "Replied";
            default: return "";
        }
    }

    // ================= code: repo connection, change summary, diff =================

    private View codeCard(JSONObject p) {
        LinearLayout c = card(18);
        String pid = p.optString("id");
        if (p.optString("repo").isEmpty()) {
            LinearLayout r = row();
            r.addView(iconTile(Icons.Kind.CODE, GOLD, GOLD_DIM));
            TextView h = sans("Code", 15.5f, TEXT, Theme.sansMedium());
            h.setPadding(dp(14), 0, 0, 0);
            r.addView(h, weight());
            c.addView(r);
            c.addView(gap(sans("Connect a GitHub repo and the council can read your code and advise. It changes "
                    + "code only when you tap Make these changes and confirm.", 14, SOFT, Theme.sans()), 12, 14));
            c.addView(iconPill("Connect a GitHub repo", Icons.Kind.BRANCH, false, v -> connectRepo(pid)));
            return c;
        }
        LinearLayout r = row();
        r.addView(iconTile(Icons.Kind.CODE, GOLD, GOLD_DIM));
        LinearLayout t = column();
        t.setPadding(dp(14), 0, 0, 0);
        TextView name = sans(p.optString("repo"), 15.5f, TEXT, Theme.sansMedium());
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        t.addView(name);
        t.addView(gap(sans("Read-only  \u00B7  changes only when you approve", 12.5f, MUTED, Theme.sans()), 2, 0));
        r.addView(t, weight());
        r.addView(chip(p.optString("branch", "main"), SOFT, SURFACE2));
        c.addView(r);

        LinearLayout status = row();
        status.setPadding(dp(12), dp(10), dp(12), dp(10));
        status.setBackground(Theme.rounded(this, BG, HAIR, 12));
        status.addView(syncLine(p.optString("repoPath"), 12.5f), weight());
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sl.topMargin = dp(14);
        c.addView(status, sl);
        TextView how = sans("Follows GitHub by itself: checked every 2 minutes while Illuminati is open, and "
                + "always right before a chat starts.", 12, MUTED, Theme.sans());
        how.setLineSpacing(0, 1.15f);
        c.addView(gap(how, 8, 0));

        LinearLayout acts = row();
        acts.setPadding(0, dp(12), 0, 0);
        acts.addView(smallPill("Sync now", Icons.Kind.SYNC, v -> {
            String path = p.optString("repoPath");
            if (council.isSyncing(path)) return;
            new Thread(() -> council.syncNow(path, false)).start();
        }));
        acts.addView(smallPill("Disconnect", null, v -> dialog().setTitle("Disconnect " + p.optString("repo") + "?")
                .setMessage("The council stops reading this repo. The copy on the phone stays; connect again to reuse it.")
                .setPositiveButton("Disconnect", (d, w) -> { store.setRepo(pid, null, null, null); show(false); })
                .setNegativeButton("Cancel", null).show()));
        c.addView(acts);
        return c;
    }

    /** "Synced 2 min ago · a1b2c3d Fix strikes" with a status dot; kept current while the screen is open. */
    private View syncLine(String repoPath, float sp) {
        LinearLayout r = row();
        View dot = new View(this);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(dp(7), dp(7));
        dl.rightMargin = dp(7);
        r.addView(dot, dl);
        TextView t = sans("", sp, MUTED, Theme.sans());
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        r.addView(t, weight());
        paintSync(repoPath, t, dot);
        syncLabels.add(new Object[]{repoPath, t, dot});
        return r;
    }

    private void paintSync(String repoPath, TextView t, View dot) {
        JSONObject p = null;
        for (JSONObject x : store.projects()) if (repoPath.equals(x.optString("repoPath"))) { p = x; break; }
        JSONObject s = p == null ? null : p.optJSONObject("sync");
        int col;
        String text;
        if (council.isSyncing(repoPath)) { text = "Checking GitHub for new commits\u2026"; col = GOLD; }
        else if (s == null) { text = "Not synced yet  \u00B7  syncs when a chat starts"; col = MUTED; }
        else if (s.optBoolean("ok") && s.optString("on").startsWith("illuminati/")) {
            text = "Reading your unpushed change on " + s.optString("on") + "  \u00B7  " + s.optString("branch")
                    + " is up to date underneath";
            col = GOLD;
        } else if (s.optBoolean("ok")) {
            String head = s.optString("head");
            text = "Up to date  \u00B7  " + ago(s.optLong("at")) + (head.isEmpty() ? "" : "  \u00B7  " + head);
            col = GREEN;
        } else { text = "Couldn't reach GitHub  \u00B7  " + ago(s.optLong("at")) + "  \u00B7  using the phone's copy"; col = ORANGE; }
        t.setText(text);
        t.setTextColor(col == GREEN ? MUTED : col);
        dot.setBackground(Theme.oval(col));
    }

    private void connectRepo(String pid) {
        toast("Checking GitHub\u2026");
        council.shell("gh auth status -h github.com >/dev/null 2>&1 && gh repo list --limit 200 --json nameWithOwner "
                + "--jq '.[].nameWithOwner'", res -> {
            if (res.optInt("rc") != 0) {
                dialog().setTitle("Sign in to GitHub first")
                        .setMessage("Open Settings, set up the runtime if asked (it adds GitHub), then tap \u201CSign in to GitHub\u201D.")
                        .setPositiveButton("Open Settings", (d, w) -> startActivity(new Intent(this, MainActivity.class)))
                        .setNegativeButton("Cancel", null).show();
                return;
            }
            JSONArray lines = res.optJSONArray("lines");
            List<String> repos = new ArrayList<>();
            for (int i = 0; lines != null && i < lines.length(); i++) {
                String l = lines.optString(i).trim();
                if (l.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) repos.add(l);
            }
            repos.add(0, "Type owner/repo\u2026");
            dialog().setTitle("Which repo?").setItems(repos.toArray(new String[0]), (d, i) -> {
                if (i > 0) { cloneRepo(pid, repos.get(i)); return; }
                EditText e = field("owner/repo", false);
                LinearLayout box = column();
                box.setPadding(dp(22), dp(8), dp(22), 0);
                box.addView(e);
                dialog().setTitle("GitHub repo").setView(box).setPositiveButton("Connect", (d2, w) -> {
                    String name = e.getText().toString().trim();
                    if (name.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) cloneRepo(pid, name);
                    else toast("Use the form owner/repo");
                }).setNegativeButton("Cancel", null).show();
            }).show();
        });
    }

    private void cloneRepo(String pid, String name) {
        String path = "/root/repos/" + pid.replaceAll("[^A-Za-z0-9-]", "");
        AlertDialog wait = dialog().setTitle("Downloading " + name).setMessage("This takes a moment for big repos\u2026")
                .setCancelable(false).show();
        council.shell("rm -rf '" + path + "' && mkdir -p /root/repos", r0 -> council.repoCommand(res -> {
            wait.dismiss();
            if (res.optBoolean("ok")) {
                store.setRepo(pid, name, path, res.optString("branch", "main"));
                toast("Connected " + name);
                council.syncRepo(path, 0);  // records the first "Up to date" right away
                show(false);
            } else {
                dialog().setTitle("Couldn't download " + name).setMessage(res.optString("error"))
                        .setPositiveButton("OK", null).show();
            }
        }, "clone", name, path));
    }

    private View filesLine(JSONArray files) {
        int n = files == null ? 0 : files.length();
        int add = 0, del = 0;
        for (int i = 0; i < n; i++) {
            add += parseIntSafe(files.optJSONObject(i).optString("added"));
            del += parseIntSafe(files.optJSONObject(i).optString("removed"));
        }
        SpannableStringBuilder sb = new SpannableStringBuilder(n + (n == 1 ? " file changed   " : " files changed   "));
        int s0 = sb.length();
        sb.append("+").append(String.valueOf(add));
        sb.setSpan(new ForegroundColorSpan(GREEN), s0, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.append("  ");
        int s1 = sb.length();
        sb.append("\u2212").append(String.valueOf(del));
        sb.setSpan(new ForegroundColorSpan(RED), s1, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        TextView t = sans("", 12.5f, MUTED, Theme.sansMedium());
        t.setText(sb);
        return t;
    }

    private static int parseIntSafe(String s) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return 0; }
    }

    /** Inside the council answer: the files changed, View diff, Push, Open pull request. */
    private View codeChangeBlock(JSONObject f, JSONObject repo) {
        LinearLayout box = column();
        box.setPadding(dp(14), dp(12), dp(14), dp(12));
        box.setBackground(Theme.rounded(this, BG, HAIR, 14));
        JSONArray files = repo.optJSONArray("files");
        int n = files == null ? 0 : files.length();
        if (n == 0) {
            box.addView(sans("No code change was needed.", 13.5f, MUTED, Theme.sans()));
            return box;
        }
        box.addView(filesLine(files));
        boolean sensitive = false;
        for (int i = 0; i < n; i++) {
            JSONObject fi = files.optJSONObject(i);
            sensitive |= fi.optBoolean("sensitive");
            TextView t = sans((fi.optBoolean("sensitive") ? "\u26A0 " : "") + fi.optString("path"), 12.5f,
                    fi.optBoolean("sensitive") ? ORANGE : SOFT, Theme.sans());
            t.setTypeface(Typeface.MONOSPACE);
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.START);
            box.addView(gap(t, 6, 0));
        }
        if (sensitive) box.addView(gap(sans("\u26A0 marks build, CI or config files. Check those closely before pushing.",
                12, ORANGE, Theme.sans()), 8, 0));
        String branch = repo.optString("branch");
        String pr = f.optString("pr");
        boolean pushed = f.optBoolean("pushed");
        LinearLayout acts = row();
        acts.setPadding(0, dp(12), 0, 0);
        acts.addView(smallPill("View diff", Icons.Kind.CODE, v -> { diffMsg = f; go(Screen.DIFF); }));
        if (!pr.isEmpty()) {
            acts.addView(smallPill("Open pull request \u2197", v -> startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(pr)))));
        } else if (pushed) {
            acts.addView(smallPill("Create pull request", v -> createPr(f, repo)));
        } else {
            acts.addView(smallPill("Push branch", Icons.Kind.BRANCH, v -> pushChange(f, repo)));
        }
        box.addView(acts);
        TextView st = sans(!pr.isEmpty() ? "Pull request open" : pushed ? "Pushed to " + branch : "On the phone only, branch " + branch,
                12, pushed ? GREEN : MUTED, Theme.sans());
        box.addView(gap(st, 8, 0));
        return box;
    }

    /** Code is only ever changed after this question, asked every time. */
    private void confirmChanges(JSONObject f) {
        JSONObject p = store.projectOfChat(chatId);
        if (p == null || p.optString("repoPath").isEmpty()) { toast("This project has no repo connected."); return; }
        if (council.isRunning(chatId)) { toast("Wait for the council to finish."); return; }
        dialog().setTitle("Let the council change the code?")
                .setMessage("The architect writes the changes from this answer, the critics review the diff, and "
                        + "everything stays on a new branch on your phone. Your main branch isn't touched, and "
                        + "nothing goes to GitHub until you tap Push and confirm.")
                .setPositiveButton("Make the changes", (d, w) -> {
                    String q = f.optString("question");
                    String task = "Make the code changes recommended in the council's answer below"
                            + (q.isEmpty() ? "" : ", for the user's request: \"" + q + "\"")
                            + ".\n\nThe council's answer:\n" + f.optString("final");
                    council.ask(chatId, "Make these changes", store.setting("mode", "standard"), null, true, task);
                    renderMessages(true);
                })
                .setNegativeButton("Not now", null).show();
    }

    private void pushChange(JSONObject f, JSONObject repo) {
        JSONObject p = store.projectOfChat(chatId);
        if (p == null || p.optString("repoPath").isEmpty()) { toast("This project has no repo connected."); return; }
        String branch = repo.optString("branch");
        String title = clip(firstLine(f.optString("final")), 70);
        dialog().setTitle("Push to GitHub?")
                .setMessage("Commits the change and pushes branch " + branch + " to " + p.optString("repo")
                        + ". Your main branch is not touched.")
                .setPositiveButton("Push", (d, w) -> {
                    toast("Pushing\u2026");
                    long at = f.optLong("at");
                    council.repoCommand(res -> {
                        if (res.optBoolean("ok")) { store.patchMessage(chatId, at, "pushed", true); toast("Pushed " + branch); }
                        else dialog().setTitle("Push failed").setMessage(res.optString("error")).setPositiveButton("OK", null).show();
                        renderMessages(false);
                    }, "push", p.optString("repoPath"), branch, title.isEmpty() ? "Change from the Illuminati council" : title);
                })
                .setNegativeButton("Cancel", null).show();
    }

    private void createPr(JSONObject f, JSONObject repo) {
        JSONObject p = store.projectOfChat(chatId);
        if (p == null) return;
        String branch = repo.optString("branch");
        String title = clip(firstLine(f.optString("final")), 70);
        String body = f.optString("final") + "\n\n---\nProposed and reviewed by the Illuminati council ("
                + stateWords(f) + ").";
        dialog().setTitle("Open a pull request?")
                .setMessage("Opens a pull request from " + branch + " into " + p.optString("branch", "main") + " on " + p.optString("repo") + ".")
                .setPositiveButton("Open PR", (d, w) -> {
                    long at = f.optLong("at");
                    council.repoCommand(res -> {
                        if (res.optBoolean("ok")) { store.patchMessage(chatId, at, "pr", res.optString("url")); toast("Pull request opened"); }
                        else dialog().setTitle("Couldn't open the PR").setMessage(res.optString("error")).setPositiveButton("OK", null).show();
                        renderMessages(false);
                    }, "pr", p.optString("repoPath"), branch, title.isEmpty() ? "Change from the Illuminati council" : title, body);
                })
                .setNegativeButton("Cancel", null).show();
    }

    private static String firstLine(String s) {
        for (String l : s.split("\n")) {
            String t = l.replaceAll("^[#*\\s-]+", "").trim();
            if (!t.isEmpty()) return t;
        }
        return "";
    }

    private static String stateWords(JSONObject f) {
        return "CONVERGED".equals(f.optString("state")) ? "all critics agreed"
                : f.optBoolean("resolved") ? "last points worked in by the architect" : "not fully agreed";
    }

    private View diffScreen() {
        LinearLayout root = column();
        LinearLayout bar = row();
        bar.setPadding(dp(16), dp(12), dp(16), dp(10));
        bar.addView(iconButton(Icons.Kind.BACK, v -> go(Screen.CHAT)));
        JSONObject repo = diffMsg.optJSONObject("repo");
        TextView title = sans("Changes  \u00B7  " + (repo == null ? "" : repo.optString("branch")), 15, TEXT, Theme.sansMedium());
        title.setPadding(dp(12), 0, 0, 0);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        bar.addView(title, weight());
        root.addView(bar);
        String diff = repo == null ? "" : repo.optString("diff");
        SpannableStringBuilder sb = new SpannableStringBuilder();
        for (String line : diff.split("\n")) {
            int st = sb.length();
            sb.append(line.isEmpty() ? " " : line).append('\n');
            int fg = SOFT, bg = 0;
            if (line.startsWith("diff --git")) { fg = GOLD; }
            else if (line.startsWith("+++") || line.startsWith("---") || line.startsWith("index ")) { fg = MUTED; }
            else if (line.startsWith("@@")) { fg = Theme.MUTED; bg = Theme.SURFACE2; }
            else if (line.startsWith("+")) { fg = GREEN; bg = GREEN_DIM; }
            else if (line.startsWith("-")) { fg = RED; bg = RED_DIM; }
            sb.setSpan(new ForegroundColorSpan(fg), st, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (bg != 0) sb.setSpan(new BackgroundColorSpan(bg), st, sb.length() - 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        TextView code = sans("", 12, SOFT, Theme.sans());
        code.setTypeface(Typeface.MONOSPACE);
        code.setText(sb.length() == 0 ? "No changes." : sb);
        code.setHorizontallyScrolling(true);
        code.setTextIsSelectable(true);
        code.setPadding(dp(16), dp(8), dp(16), dp(24));
        android.widget.HorizontalScrollView h = new android.widget.HorizontalScrollView(this);
        h.addView(code);
        ScrollView v = new ScrollView(this);
        v.addView(h);
        root.addView(v, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        return root;
    }

    private View roundDivider(String label) {
        LinearLayout r = row();
        r.setPadding(0, dp(6), 0, dp(14));
        View l1 = new View(this), l2 = new View(this);
        l1.setBackgroundColor(HAIR);
        l2.setBackgroundColor(HAIR);
        r.addView(l1, new LinearLayout.LayoutParams(0, dp(1), 1));
        TextView t = sans(label, 12, MUTED, Theme.sansMedium());
        t.setPadding(dp(12), 0, dp(12), 0);
        r.addView(t);
        r.addView(l2, new LinearLayout.LayoutParams(0, dp(1), 1));
        return r;
    }

    /** One council member speaking: avatar, name, and what they said, in their own words. */
    private View agentBubble(JSONObject m) {
        if ("note".equals(m.optString("role"))) {
            TextView n = sans(m.optString("text"), 12.5f, MUTED, Theme.sans());
            n.setGravity(Gravity.CENTER);
            n.setPadding(dp(16), dp(2), dp(16), dp(14));
            return n;
        }
        String agent = m.optString("agent");
        String kind = m.optString("kind");
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setPadding(0, 0, dp(18), dp(14));
        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(dp(30), dp(30));
        al.topMargin = dp(2);
        r.addView(Theme.avatar(this, m.optString("name"), color(agent), 30), al);

        LinearLayout col = column();
        col.setPadding(dp(10), 0, 0, 0);
        SpannableStringBuilder hd = new SpannableStringBuilder(m.optString("name"));
        hd.setSpan(new Theme.FontSpan(Theme.sansBold()), 0, hd.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        hd.setSpan(new ForegroundColorSpan(Theme.blend(color(agent), TEXT, 0.35f)), 0, hd.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        boolean code = m.has("files") || "scout".equals(kind);
        if ("direct".equals(kind)) code = false;
        String what = "scout".equals(kind) ? "reading the project" : "draft".equals(kind) ? (code ? "first change" : "first draft")
                : "revision".equals(kind) ? (code ? "updated the change" : "revised the answer") : "";
        if (!what.isEmpty()) hd.append("  \u00B7  ").append(what);
        col.addView(sans("", 12.5f, MUTED, Theme.sans()));
        ((TextView) col.getChildAt(0)).setText(hd);

        LinearLayout bubble = column();
        bubble.setPadding(dp(14), dp(11), dp(14), dp(12));
        GradientDrawable g = new GradientDrawable();
        g.setColor(SURFACE);
        g.setStroke(dp(1), HAIR);
        float rr = dp(18);
        g.setCornerRadii(new float[]{dp(5), dp(5), rr, rr, rr, rr, rr, rr});
        bubble.setBackground(g);

        if ("review".equals(kind)) {
            boolean ok = "approved".equals(m.optString("verdict"));
            TextView chip = sans(ok ? "Agrees" : "Has concerns", 11.5f, ok ? GREEN : ORANGE, Theme.sansMedium());
            chip.setPadding(dp(9), dp(3), dp(9), dp(3));
            chip.setBackground(Theme.rounded(this, ok ? GREEN_DIM : ORANGE_DIM, 0, 10));
            LinearLayout chipRow = row();
            chipRow.addView(chip);
            bubble.addView(chipRow);
            String said = m.optString("text");
            if (said.isEmpty()) said = spokenIssues(m.optJSONArray("issues"), ok);
            TextView t = sans(said, 14.5f, TEXT, Theme.sans());
            t.setLineSpacing(dp(1), 1.2f);
            t.setTextIsSelectable(true);
            bubble.addView(gap(t, 8, 0));
        } else if ("revision".equals(kind)) {
            String reply = m.optString("reply");
            if (!reply.isEmpty()) {
                TextView t = sans(reply, 14.5f, TEXT, Theme.sans());
                t.setLineSpacing(dp(1), 1.2f);
                t.setTextIsSelectable(true);
                bubble.addView(t);
            }
            bubble.addView(gap(answerPreview(code ? "Updated plan" : "Revised answer", m.optString("text")), reply.isEmpty() ? 0 : 10, 0));
            if (code) bubble.addView(gap(filesLine(m.optJSONArray("files")), 8, 0));
        } else if ("picture".equals(kind)) {  // made with the model's own plan
            TextView t = sans(m.optString("text"), 14, SOFT, Theme.sans());
            t.setLineSpacing(dp(1), 1.15f);
            bubble.addView(t);
            org.json.JSONArray imgs = m.optJSONArray("images");
            for (int i = 0; imgs != null && i < imgs.length(); i++) bubble.addView(gap(madePicture(imgs.optString(i)), 10, 0));
        } else if ("direct".equals(kind)) {
            bubble.addView(richText(m.optString("text"), 15.5f, TEXT));
            String reply = m.optString("text");
            TextView copy = sans("Copy", 12.5f, GOLD, Theme.sansMedium());
            copy.setPadding(0, dp(8), 0, 0);
            copy.setOnClickListener(v -> {
                ((ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("reply", reply));
                toast("Copied");
            });
            bubble.addView(copy);
        } else if ("scout".equals(kind)) {
            TextView t = sans(m.optString("text"), 14.5f, TEXT, Theme.sans());
            t.setLineSpacing(dp(1), 1.2f);
            bubble.addView(t);
            JSONArray fs = m.optJSONArray("files");
            if (fs != null && fs.length() > 0) {
                StringBuilder b = new StringBuilder();
                for (int i = 0; i < fs.length(); i++) b.append(i == 0 ? "" : "\n").append(fs.optString(i));
                TextView list = sans(b.toString(), 12.5f, MUTED, Theme.sans());
                list.setTypeface(Typeface.MONOSPACE);
                bubble.addView(gap(list, 8, 0));
            }
        } else {
            bubble.addView(answerPreview(null, m.optString("text")));
            if (code) bubble.addView(gap(filesLine(m.optJSONArray("files")), 8, 0));
        }
        col.addView(gap(bubble, 5, 0));
        r.addView(col, weight());
        return r;
    }

    /** Older reviews have no spoken message: say the points in plain words, without labels. */
    private static String spokenIssues(JSONArray issues, boolean ok) {
        if (issues == null || issues.length() == 0) return ok ? "Looks good to me." : "I have concerns.";
        StringBuilder b = new StringBuilder(ok ? "Looks good. Small things: " : "I'd change a few things. ");
        for (int i = 0; i < issues.length(); i++) {
            String p = issues.optJSONObject(i).optString("problem").trim();
            if (p.isEmpty()) continue;
            b.append(p).append(p.endsWith(".") ? " " : ". ");
        }
        return b.toString().trim();
    }

    /**
     * An answer as the chat shows it: Markdown text (tables drawn as tables), options as swipeable cards only
     * where a model wrote a choices block, and screens (a page a model built) shown as pictures.
     */
    private View richText(String md, float size, int color) {
        LinearLayout box = column();
        int n = 0;
        for (Rich.Seg seg : Rich.split(md)) {
            View v;
            if (seg.kind == Rich.CARDS) {
                v = cardStrip(seg.cards);
            } else if (seg.kind == Rich.PICTURE) {
                v = pictureView(seg.text);
            } else if (seg.kind == Rich.SCREEN) {
                v = screenView(seg.text);
            } else {
                TextView t = sans("", size, color, Theme.serif());
                t.setLineSpacing(dp(2), 1.12f);
                Md.render(t, seg.text);
                t.setTextIsSelectable(true);
                v = t;
            }
            box.addView(gap(v, n == 0 ? 0 : 14, 0));
            n++;
        }
        return box;
    }

    /**
     * A picture a model drew (SVG). AndroidSVG draws it natively: no scripts run and nothing is fetched.
     * Tap to save it to the phone's Pictures as a PNG.
     */
    private View pictureView(String svgText) {
        LinearLayout box = column();
        try {
            com.caverock.androidsvg.SVG svg = com.caverock.androidsvg.SVG.getFromString(svgText);
            float vw = svg.getDocumentViewBox() != null ? svg.getDocumentViewBox().width() : svg.getDocumentWidth();
            float vh = svg.getDocumentViewBox() != null ? svg.getDocumentViewBox().height() : svg.getDocumentHeight();
            if (vw <= 0 || vh <= 0) { vw = 1; vh = 1; }
            int w = getResources().getDisplayMetrics().widthPixels - dp(40);
            int h = Math.min(Math.round(w * vh / vw), dp(520));
            svg.setDocumentWidth("100%");
            svg.setDocumentHeight("100%");
            android.graphics.Picture pic = svg.renderToPicture(w, h);
            ImageView iv = new ImageView(this);
            iv.setLayerType(View.LAYER_TYPE_SOFTWARE, null);
            iv.setImageDrawable(new android.graphics.drawable.PictureDrawable(pic));
            iv.setBackground(Theme.rounded(this, SURFACE, LINE, 14));
            iv.setPadding(dp(8), dp(8), dp(8), dp(8));
            iv.setContentDescription("Picture drawn by the council");
            box.addView(iv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h + dp(16)));
            TextView save = sans("Save picture", 12.5f, GOLD, Theme.sansMedium());
            save.setPadding(0, dp(8), 0, 0);
            save.setOnClickListener(v -> savePicture(svgText));
            box.addView(save);
        } catch (Exception bad) {
            TextView t = sans("A picture was drawn here, but it couldn't be shown.", 13, MUTED, Theme.sans());
            box.addView(t);
        }
        return box;
    }

    /**
     * A screen a model built as a page (HTML and CSS), shown as a picture at its real proportions. The WebView
     * runs no scripts, loads nothing from the network or the phone, follows no links and takes no touches (the
     * chat still scrolls). Save draws it into a PNG in Pictures/Illuminati.
     */
    private View screenView(String html) {
        LinearLayout box = column();
        android.webkit.WebView web;
        try {
            web = new android.webkit.WebView(this);
        } catch (Exception noWebView) {
            box.addView(sans("This screen can't be shown: the phone's WebView is missing or updating.", 12.5f, MUTED, Theme.sans()));
            return box;
        }
        android.webkit.WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(false);
        ws.setBlockNetworkLoads(true);
        ws.setBlockNetworkImage(true);
        ws.setAllowFileAccess(false);
        ws.setAllowContentAccess(false);
        ws.setDomStorageEnabled(false);
        ws.setGeolocationEnabled(false);
        ws.setUseWideViewPort(true);
        ws.setLoadWithOverviewMode(true);
        ws.setSupportZoom(false);
        ws.setBuiltInZoomControls(false);
        ws.setDisplayZoomControls(false);
        web.setVerticalScrollBarEnabled(false);
        web.setHorizontalScrollBarEnabled(false);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setLongClickable(false);
        web.setHapticFeedbackEnabled(false);
        web.setOnTouchListener((v, e) -> true);  // a picture: no taps, links or text selection
        String page = Screens.page(html);
        int cssWidth = Screens.viewportWidth(page);
        int w = getResources().getDisplayMetrics().widthPixels - dp(40);
        int start = Math.round(w * (cssWidth <= 500 ? 844f / 390f : 800f / 1280f));
        web.setWebViewClient(new android.webkit.WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(android.webkit.WebView v, android.webkit.WebResourceRequest r) {
                return true;  // no navigation away from the screen
            }

            @Override
            public android.webkit.WebResourceResponse shouldInterceptRequest(android.webkit.WebView v,
                                                                             android.webkit.WebResourceRequest r) {
                if (r.getUrl() != null && "data".equals(r.getUrl().getScheme())) return null;  // inline pictures only
                return new android.webkit.WebResourceResponse("text/plain", "utf-8",
                        new java.io.ByteArrayInputStream(new byte[0]));
            }

            @Override
            public void onPageFinished(android.webkit.WebView v, String url) {
                v.postDelayed(() -> fitScreen(v, cssWidth), 120);
                v.postDelayed(() -> fitScreen(v, cssWidth), 700);  // after fonts and late layout
            }
        });
        web.setClipToOutline(true);
        web.setBackground(Theme.rounded(this, SURFACE, LINE, 14));
        box.addView(web, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, start));
        web.loadDataWithBaseURL("about:blank", page, "text/html", "utf-8", null);
        TextView save = sans("Save picture", 12.5f, GOLD, Theme.sansMedium());
        save.setPadding(0, dp(8), 0, 0);
        save.setOnClickListener(v -> saveScreen(web));
        box.addView(save);
        return box;
    }

    /** Sizes a screen's WebView to its whole page, so it reads as one picture. */
    private void fitScreen(android.webkit.WebView v, int cssWidth) {
        if (v.getWidth() <= 0 || v.getContentHeight() <= 0) return;
        float scale = v.getWidth() / (float) Math.max(1, cssWidth);
        int h = Math.min(Math.round(v.getContentHeight() * scale), v.getWidth() * 6);
        ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (lp != null && h > 0 && Math.abs(lp.height - h) > 2) {
            lp.height = h;
            v.setLayoutParams(lp);
        }
    }

    private void saveScreen(android.webkit.WebView web) {
        if (android.os.Build.VERSION.SDK_INT < 29) { toast("Saving pictures needs Android 10 or newer."); return; }
        if (web.getWidth() <= 0 || web.getHeight() <= 0) { toast("The screen isn't ready yet."); return; }
        android.graphics.Bitmap bmp;
        try {
            bmp = android.graphics.Bitmap.createBitmap(web.getWidth(), web.getHeight(), android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Canvas cv = new android.graphics.Canvas(bmp);
            cv.drawColor(android.graphics.Color.WHITE);
            web.draw(cv);
        } catch (Throwable e) {
            toast("Couldn't save the picture: " + e.getMessage());
            return;
        }
        android.graphics.Bitmap shot = bmp;
        new Thread(() -> {
            try {
                android.content.ContentValues values = new android.content.ContentValues();
                values.put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "illuminati-screen-" + System.currentTimeMillis() + ".png");
                values.put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png");
                values.put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Illuminati");
                android.net.Uri uri = getContentResolver().insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                if (uri == null) throw new IllegalStateException("no space in Pictures");
                try (java.io.OutputStream o = getContentResolver().openOutputStream(uri)) {
                    shot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, o);
                }
                runOnUiThread(() -> toast("Saved to Pictures/Illuminati"));
            } catch (Exception e) {
                runOnUiThread(() -> toast("Couldn't save the picture: " + e.getMessage()));
            } finally {
                shot.recycle();
            }
        }).start();
    }

    /** A picture file a model made, shown at the bubble's width, with Save. Only files the engine kept are read. */
    private View madePicture(String runtimePath) {
        LinearLayout box = column();
        java.io.File f = Attachments.local(council.runtime(), runtimePath);
        android.graphics.Bitmap bmp = null;
        if (f != null && f.isFile() && f.length() < 16L * 1024 * 1024) {
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeFile(f.getPath(), o);
            int sample = 1;
            while (o.outWidth / sample > 1400) sample *= 2;
            android.graphics.BitmapFactory.Options d = new android.graphics.BitmapFactory.Options();
            d.inSampleSize = sample;
            bmp = android.graphics.BitmapFactory.decodeFile(f.getPath(), d);
        }
        if (bmp == null) {
            box.addView(sans("The picture is no longer on the phone.", 12.5f, MUTED, Theme.sans()));
            return box;
        }
        ImageView iv = new ImageView(this);
        iv.setAdjustViewBounds(true);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setImageBitmap(bmp);
        iv.setClipToOutline(true);
        iv.setBackground(Theme.rounded(this, BG, HAIR, 12));
        box.addView(iv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView save = sans("Save picture", 12.5f, GOLD, Theme.sansMedium());
        save.setPadding(0, dp(8), 0, 0);
        java.io.File file = f;
        save.setOnClickListener(v -> saveFileToPictures(file));
        box.addView(save);
        return box;
    }

    private void saveFileToPictures(java.io.File f) {
        if (android.os.Build.VERSION.SDK_INT < 29) { toast("Saving pictures needs Android 10 or newer."); return; }
        new Thread(() -> {
            try {
                String name = f.getName().toLowerCase(java.util.Locale.ROOT);
                String mime = name.endsWith(".png") ? "image/png" : name.endsWith(".webp") ? "image/webp" : "image/jpeg";
                android.content.ContentValues values = new android.content.ContentValues();
                values.put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "illuminati-" + f.getName());
                values.put(android.provider.MediaStore.Images.Media.MIME_TYPE, mime);
                values.put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Illuminati");
                android.net.Uri uri = getContentResolver().insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                if (uri == null) throw new IllegalStateException("no space in Pictures");
                try (java.io.OutputStream o = getContentResolver().openOutputStream(uri)) {
                    java.nio.file.Files.copy(f.toPath(), o);
                }
                runOnUiThread(() -> toast("Saved to Pictures/Illuminati"));
            } catch (Exception e) {
                runOnUiThread(() -> toast("Couldn't save the picture: " + e.getMessage()));
            }
        }).start();
    }

    private void savePicture(String svgText) {
        if (android.os.Build.VERSION.SDK_INT < 29) { toast("Saving pictures needs Android 10 or newer."); return; }
        new Thread(() -> {
            try {
                com.caverock.androidsvg.SVG svg = com.caverock.androidsvg.SVG.getFromString(svgText);
                float vw = svg.getDocumentViewBox() != null ? svg.getDocumentViewBox().width() : 1024;
                float vh = svg.getDocumentViewBox() != null ? svg.getDocumentViewBox().height() : 1024;
                int w = 1600, h = Math.max(1, Math.min(4000, Math.round(1600 * vh / Math.max(1f, vw))));
                svg.setDocumentWidth(w);
                svg.setDocumentHeight(h);
                android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888);
                android.graphics.Canvas cv = new android.graphics.Canvas(bmp);
                cv.drawColor(android.graphics.Color.WHITE);
                svg.renderToCanvas(cv);
                android.content.ContentValues values = new android.content.ContentValues();
                values.put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "illuminati-" + System.currentTimeMillis() + ".png");
                values.put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png");
                values.put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Illuminati");
                android.net.Uri uri = getContentResolver().insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                if (uri == null) throw new IllegalStateException("no space in Pictures");
                try (java.io.OutputStream o = getContentResolver().openOutputStream(uri)) {
                    bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, o);
                }
                runOnUiThread(() -> toast("Saved to Pictures/Illuminati"));
            } catch (Exception e) {
                runOnUiThread(() -> toast("Couldn't save the picture: " + e.getMessage()));
            }
        }).start();
    }

    /** Cards side by side, swiped left and right; each settles at a card's edge. */
    private View cardStrip(List<Rich.Card> cards) {
        LinearLayout strip = column();
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setClipToPadding(false);
        LinearLayout row = row();
        row.setGravity(Gravity.TOP);
        int w = Math.min(dp(300), Math.round(getResources().getDisplayMetrics().widthPixels * 0.72f));
        for (int i = 0; i < cards.size(); i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = i == cards.size() - 1 ? 0 : dp(10);
            row.addView(choiceCard(cards.get(i)), lp);
        }
        hs.addView(row);
        int step = w + dp(10);
        hs.setOnTouchListener((v, e) -> {
            if (e.getAction() == android.view.MotionEvent.ACTION_UP || e.getAction() == android.view.MotionEvent.ACTION_CANCEL) {
                hs.postDelayed(() -> hs.smoothScrollTo(Math.round((float) hs.getScrollX() / step) * step, 0), 80);
            }
            return false;
        });
        strip.addView(hs);
        if (cards.size() > 1) {
            TextView hint = sans(cards.size() + " options  \u00B7  swipe to see all", 11.5f, MUTED, Theme.sans());
            strip.addView(gap(hint, 6, 0));
        }
        return strip;
    }

    private View choiceCard(Rich.Card c) {
        LinearLayout card = column();
        card.setBackground(Theme.rounded(this, SURFACE, c.pick ? Theme.GOLD_LINE : LINE, 16));
        card.setClipToOutline(true);
        // Pictures load only when you tap: the address comes from model text, so nothing is fetched unasked,
        // and never in code projects (a picture address could carry code out of the chat).
        JSONObject proj = chatId == null ? null : store.projectOfChat(chatId);
        boolean codeProject = proj != null && !proj.optString("repoPath").isEmpty();
        ImageView img = null;
        TextView show = null;
        if (!c.image.isEmpty() && !codeProject) {
            img = new ImageView(this);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            img.setBackgroundColor(SURFACE2);
            img.setVisibility(View.GONE);
            card.addView(img, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(130)));
            String host = android.net.Uri.parse(c.image).getHost();
            show = sans("Show picture" + (host == null ? "" : " from " + host), 12, GOLD, Theme.sansMedium());
        }
        LinearLayout body = column();
        body.setPadding(dp(14), dp(12), dp(14), dp(14));
        if (c.pick) body.addView(gap(chip("Recommended", GOLD, GOLD_DIM), 0, 8));
        TextView title = sans(c.title, 15.5f, TEXT, Theme.sansBold());
        body.addView(title);
        if (!c.subtitle.isEmpty()) body.addView(gap(sans(c.subtitle, 13, SOFT, Theme.sans()), 4, 0));
        for (String p : c.points) {
            LinearLayout r = row();
            r.setGravity(Gravity.TOP);
            r.addView(sans("\u2022", 13, GOLD, Theme.sansBold()));
            TextView t = sans(p, 13, SOFT, Theme.sans());
            t.setPadding(dp(8), 0, 0, 0);
            r.addView(t, weight());
            body.addView(gap(r, 6, 0));
        }
        if (show != null) {
            ImageView into = img;
            TextView s2 = show;
            show.setOnClickListener(v -> { s2.setText("Loading\u2026"); Images.load(c.image, into, () -> s2.setVisibility(View.GONE),
                    () -> s2.setText("The picture couldn't be loaded")); });
            body.addView(gap(show, 10, 0));
        }
        card.addView(body);
        card.setOnLongClickListener(v -> {
            ((ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(
                    ClipData.newPlainText("option", c.title + (c.subtitle.isEmpty() ? "" : ": " + c.subtitle)));
            toast("Copied " + c.title);
            return true;
        });
        return card;
    }

    /** A draft inside a bubble: serif, first lines only, tap to read all. */
    private View answerPreview(String label, String text) {
        LinearLayout box = column();
        if (label != null) {
            box.setPadding(dp(12), dp(10), dp(12), dp(10));
            box.setBackground(Theme.rounded(this, BG, HAIR, 12));
            box.addView(gap(sans(label, 11.5f, GOLD, Theme.sansMedium()), 0, 4));
        }
        TextView t = sans("", 14.5f, SOFT, Theme.serif());
        t.setLineSpacing(dp(1), 1.1f);
        Md.render(t, Rich.toMarkdown(text));  // previews stay text: choices become a short list
        t.setMaxLines(label == null ? 6 : 4);
        t.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(t);
        TextView more = sans("Read all", 13, GOLD, Theme.sansMedium());
        more.setPadding(0, dp(8), 0, 0);
        int lines = label == null ? 6 : 4;
        more.setOnClickListener(v -> {
            boolean full = t.getMaxLines() == Integer.MAX_VALUE;
            t.setMaxLines(full ? lines : Integer.MAX_VALUE);
            t.setTextIsSelectable(!full);
            more.setText(full ? "Read all" : "Show less");
        });
        box.addView(more);
        return box;
    }

    private View thinkingRow() {
        String agent = council.thinkingAgent(chatId);
        LinearLayout r = row();
        r.setPadding(0, 0, 0, dp(8));
        View av;
        if (agent.isEmpty()) {
            av = new View(this);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(GOLD);
            av.setBackground(g);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(12), dp(12));
            lp.leftMargin = dp(8);
            lp.rightMargin = dp(8);
            r.addView(av, lp);
        } else {
            av = Theme.avatar(this, nice(agent), color(agent), 28);
            r.addView(av, new LinearLayout.LayoutParams(dp(28), dp(28)));
        }
        ObjectAnimator a = ObjectAnimator.ofFloat(av, "alpha", 1f, 0.35f);
        a.setDuration(750);
        a.setRepeatMode(ValueAnimator.REVERSE);
        a.setRepeatCount(ValueAnimator.INFINITE);
        a.start();
        pulses.add(a);
        String st = council.status(chatId);
        TextView t = sans(st.isEmpty() ? "Gathering the council\u2026" : st, 15, GOLD, Theme.serifItalic());
        t.setPadding(dp(12), 0, 0, 0);
        r.addView(t, weight());
        return r;
    }

    private void stopPulses() {
        for (ObjectAnimator a : pulses) a.cancel();
        pulses.clear();
    }

    // ================= building blocks =================

    private String nice(String id) {
        Models.Model m = models.get(id);
        return m == null ? id : m.name;
    }

    private int color(String id) { return Theme.modelColor(models.get(id), id); }

    private View avatarStack(List<String> ids, int size) {
        FrameLayout f = new FrameLayout(this);
        int step = Math.round(size * 0.68f);
        for (int i = 0; i < ids.size(); i++) {
            TextView a = Theme.avatar(this, nice(ids.get(i)), color(ids.get(i)), size);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(size), dp(size));
            lp.leftMargin = dp(step * i);
            a.setElevation(ids.size() - i);
            f.addView(a, lp);
        }
        f.setLayoutParams(new LinearLayout.LayoutParams(dp(size + step * Math.max(0, ids.size() - 1)), dp(size)));
        return f;
    }

    private View tile(String name, boolean code) {
        TextView t = sans(name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase(java.util.Locale.ROOT), 19, GOLD, Theme.serifBold());
        t.setGravity(Gravity.CENTER);
        t.setIncludeFontPadding(false);
        t.setBackground(Theme.rounded(this, GOLD_DIM, Theme.GOLD_LINE, 13));
        if (!code) { t.setLayoutParams(new LinearLayout.LayoutParams(dp(42), dp(42))); return t; }
        FrameLayout f = new FrameLayout(this);
        f.addView(t, new FrameLayout.LayoutParams(dp(42), dp(42)));
        ImageView badge = Theme.icon(this, Icons.Kind.CODE, GOLD);
        badge.setPadding(dp(3), dp(3), dp(3), dp(3));
        badge.setBackground(Theme.rounded(this, SURFACE2, BG, 8));
        FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.END | Gravity.BOTTOM);
        f.addView(badge, bl);
        f.setLayoutParams(new LinearLayout.LayoutParams(dp(46), dp(46)));
        return f;
    }

    /** A rounded square with a line icon: leads a row or a card. */
    private View iconTile(Icons.Kind kind, int fg, int bg) {
        FrameLayout f = new FrameLayout(this);
        f.setBackground(Theme.rounded(this, bg, 0, 12));
        ImageView i = Theme.icon(this, kind, fg);
        f.addView(i, new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));
        f.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
        return f;
    }

    /** A small rounded label, e.g. Architect, a branch name. */
    private TextView chip(String text, int fg, int bg) {
        TextView c = sans(text, 11.5f, fg, Theme.sansMedium());
        c.setPadding(dp(9), dp(3), dp(9), dp(4));
        c.setBackground(Theme.rounded(this, bg, 0, 9));
        c.setSingleLine(true);
        return c;
    }

    private View listRow(View lead, String title, String sub, boolean live) {
        LinearLayout r = row();
        r.setPadding(dp(16), dp(13), dp(14), dp(13));
        if (lead != null) r.addView(lead);
        LinearLayout c = column();
        c.setPadding(lead == null ? 0 : dp(14), 0, dp(8), 0);
        TextView t = sans(title, 15.5f, TEXT, Theme.sansMedium());
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        c.addView(t);
        LinearLayout subRow = row();
        subRow.setPadding(0, dp(3), 0, 0);
        if (live) {
            View dot = new View(this);
            dot.setBackground(Theme.oval(GOLD));
            LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(dp(7), dp(7));
            dl.rightMargin = dp(6);
            subRow.addView(dot, dl);
            ObjectAnimator a = ObjectAnimator.ofFloat(dot, "alpha", 1f, 0.3f);
            a.setDuration(700);
            a.setRepeatMode(ValueAnimator.REVERSE);
            a.setRepeatCount(ValueAnimator.INFINITE);
            a.start();
            pulses.add(a);
        }
        TextView s = sans(sub, 12.5f, live ? GOLD : MUTED, Theme.sans());
        s.setSingleLine(true);
        s.setEllipsize(TextUtils.TruncateAt.END);
        subRow.addView(s);
        c.addView(subRow);
        r.addView(c, weight());
        r.addView(Theme.icon(this, Icons.Kind.CHEVRON, Theme.blend(MUTED, BG, 0.25f)),
                new LinearLayout.LayoutParams(dp(16), dp(16)));
        r.setBackground(ripple(0));
        return r;
    }

    private View divider(int insetDp) {
        View d = new View(this);
        d.setBackgroundColor(HAIR);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        lp.leftMargin = dp(insetDp);
        d.setLayoutParams(lp);
        return d;
    }

    /** A round icon button (back, settings, edit). */
    private View iconButton(Icons.Kind kind, View.OnClickListener l) {
        FrameLayout f = new FrameLayout(this);
        f.setBackground(Theme.rounded(this, SURFACE, HAIR, 20));
        f.addView(Theme.icon(this, kind, SOFT), new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));
        f.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
        f.setContentDescription(kind.name().toLowerCase(java.util.Locale.US));
        f.setOnClickListener(l);
        return f;
    }

    private ImageView sendCircle() {
        ImageView s = new ImageView(this);
        s.setImageDrawable(new Icons(Icons.Kind.SEND, ON_GOLD, dp(2.2f)));
        s.setScaleType(ImageView.ScaleType.FIT_CENTER);
        s.setPadding(dp(9), dp(9), dp(9), dp(9));
        s.setBackground(Theme.oval(GOLD));
        s.setContentDescription("Send");
        return s;
    }

    private TextView pill(String text, boolean primary, View.OnClickListener l) {
        TextView b = sans(text, 15.5f, primary ? ON_GOLD : GOLD, Theme.sansBold());
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(18), dp(14), dp(18), dp(14));
        b.setBackground(Theme.rounded(this, primary ? GOLD : SURFACE2, primary ? 0 : LINE, 16));
        b.setOnClickListener(l);
        b.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return b;
    }

    /** A full-width button with an icon centred beside its label. */
    private View iconPill(String text, Icons.Kind kind, boolean primary, View.OnClickListener l) {
        LinearLayout b = row();
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(18), dp(14), dp(18), dp(14));
        b.setBackground(Theme.rounded(this, primary ? GOLD : SURFACE2, primary ? 0 : LINE, 16));
        int fg = primary ? ON_GOLD : GOLD;
        b.addView(Theme.icon(this, kind, fg), new LinearLayout.LayoutParams(dp(18), dp(18)));
        TextView t = sans(text, 15.5f, fg, Theme.sansBold());
        t.setPadding(dp(8), 0, 0, 0);
        b.addView(t);
        b.setOnClickListener(l);
        b.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return b;
    }

    private TextView smallPill(String text, View.OnClickListener l) { return smallPill(text, null, l); }

    private TextView smallPill(String text, Icons.Kind icon, View.OnClickListener l) {
        TextView b = sans(text, 13, SOFT, Theme.sansMedium());
        b.setPadding(dp(icon == null ? 12 : 10), dp(8), dp(12), dp(8));
        b.setBackground(Theme.rounded(this, SURFACE2, HAIR, 11));
        b.setGravity(Gravity.CENTER_VERTICAL);
        if (icon != null) withIcon(b, icon, SOFT);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(8);
        b.setLayoutParams(lp);
        return b;
    }

    private void withIcon(TextView t, Icons.Kind kind, int color) { withIcon(t, kind, color, false); }

    /** A line icon beside a label, sized to the text: before it, or after it with end=true. */
    private void withIcon(TextView t, Icons.Kind kind, int color, boolean end) {
        int size = Math.round(t.getTextSize() * 1.15f);
        Icons d = new Icons(kind, color, dp(1.8f));
        d.setBounds(0, 0, size, size);
        t.setCompoundDrawablesRelative(end ? null : d, null, end ? d : null, null);
        t.setCompoundDrawablePadding(dp(6));
    }

    /** Pressed state for rows: a soft highlight (API 21+ ripple, masked to the row). */
    private android.graphics.drawable.Drawable ripple(int radiusDp) {
        return new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Theme.blend(BG, TEXT, 0.10f)), null,
                Theme.rounded(this, 0xFF000000, 0, radiusDp));
    }

    private TextView label(String s) {
        TextView t = sans(s, 11, MUTED, Theme.sansBold());
        t.setLetterSpacing(0.12f);
        return t;
    }

    private AlertDialog.Builder dialog() {
        return new AlertDialog.Builder(this, R.style.IlluminatiDialog);
    }

    private void confirm(String q, String detail, Runnable yes) {
        AlertDialog.Builder d = dialog().setTitle(q);
        if (detail != null) d.setMessage(detail);
        d.setPositiveButton("Delete", (x, w) -> yes.run()).setNegativeButton("Cancel", null).show();
    }

    private EditText field(String hint, boolean multi) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setHintTextColor(MUTED);
        e.setTextColor(TEXT);
        e.setTextSize(15);
        e.setTypeface(Theme.sans());
        if (multi) {
            e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
            e.setMinLines(3);
            e.setMaxLines(8);
            e.setGravity(Gravity.TOP);
        } else {
            e.setSingleLine(true);
            e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        }
        return e;
    }

    private void hideKeyboard() {
        View f = getCurrentFocus();
        if (f != null) ((InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(f.getWindowToken(), 0);
    }

    private static String clip(String s, int n) {
        s = s.replaceAll("\\s+", " ");
        return s.length() > n ? s.substring(0, n) + "\u2026" : s;
    }

    private static String ago(long t) {
        if (t <= 0) return "";
        if (System.currentTimeMillis() - t < 60_000) return "just now";
        return DateUtils.getRelativeTimeSpanString(t, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString();
    }

    private ScrollView scroll(View v) {
        ScrollView s = new ScrollView(this);
        s.setVerticalScrollBarEnabled(false);
        s.addView(v);
        return s;
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private LinearLayout row() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private LinearLayout card(int radius) {
        LinearLayout c = column();
        c.setPadding(dp(18), dp(16), dp(18), dp(16));
        c.setBackground(Theme.rounded(this, SURFACE, LINE, radius));
        c.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return c;
    }

    /** Empty flexible space. Height 0: a bare View with wrap_content would take all the height it is offered. */
    private View spacer() { return new View(this); }

    private static LinearLayout.LayoutParams spacerParams() {
        return new LinearLayout.LayoutParams(0, 0, 1);
    }

    private static LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
    }

    private TextView sans(String s, float sp, int color, Typeface tf) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(tf);
        return t;
    }

    private <T extends View> T gap(T v, int topDp, int bottomDp) {
        ViewGroup.LayoutParams old = v.getLayoutParams();
        LinearLayout.LayoutParams lp = old instanceof LinearLayout.LayoutParams ? (LinearLayout.LayoutParams) old
                : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topDp);
        lp.bottomMargin = dp(bottomDp);
        v.setLayoutParams(lp);
        return v;
    }

    private int dp(float v) { return Theme.dp(this, v); }

    /** Runs once the message list has been measured and laid out, so positions are real. */
    private void afterLayout(Runnable r) {
        LinearLayout list = msgList;
        if (list == null) return;
        list.post(() -> { if (list.isLayoutRequested()) afterLayout(r); else r.run(); });
    }

    /** A view's top inside the message list (it may sit inside nested layouts). */
    private int topIn(View v) {
        int y = 0;
        for (View c = v; c != null && c != msgList; c = (View) c.getParent()) y += c.getTop();
        return y;
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
}
