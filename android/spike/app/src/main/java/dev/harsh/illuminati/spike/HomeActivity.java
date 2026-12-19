package dev.harsh.illuminati.spike;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.format.DateUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The app: projects -> chats -> a chat with the council. Settings (setup, sign-in, safety tests) is MainActivity. */
public class HomeActivity extends Activity implements Council.Listener {
    private static final int BG = Color.parseColor("#0E0F13");
    private static final int CARD = Color.parseColor("#181A21");
    private static final int CARD2 = Color.parseColor("#22252E");
    private static final int LINE = Color.parseColor("#262934");
    private static final int TEXT = Color.parseColor("#ECEDF1");
    private static final int MUTED = Color.parseColor("#8B8F9C");
    private static final int GOLD = Color.parseColor("#E3B341");
    private static final int GREEN = Color.parseColor("#3FB950");
    private static final int RED = Color.parseColor("#F85149");
    private static final int ORANGE = Color.parseColor("#DB8B3A");

    private enum Screen { PROJECTS, PROJECT, CHAT }

    private Screen screen = Screen.PROJECTS;
    private String projectId, chatId;
    private FrameLayout frame;
    private Store store;
    private Council council;
    private final Set<String> expandedTurns = new HashSet<>();
    // chat screen views, kept so a council update redraws only the messages
    private LinearLayout msgList;
    private ScrollView msgScroll;
    private TextView statusLine, stopBtn, sendBtn;
    private EditText input;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        store = Store.get(this);
        council = Council.get(this);
        frame = new FrameLayout(this);
        frame.setBackgroundColor(BG);
        setContentView(frame);
        if (b != null) {
            projectId = b.getString("p");
            chatId = b.getString("c");
            try { screen = Screen.valueOf(b.getString("s", "PROJECTS")); } catch (Exception ignored) { }
        }
        show();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("p", projectId);
        out.putString("c", chatId);
        out.putString("s", screen.name());
    }

    @Override protected void onResume() { super.onResume(); council.listen(this); show(); }
    @Override protected void onPause() { super.onPause(); council.unlisten(this); }

    @Override
    public void onBackPressed() {
        if (screen == Screen.CHAT) { screen = Screen.PROJECT; show(); }
        else if (screen == Screen.PROJECT) { screen = Screen.PROJECTS; show(); }
        else super.onBackPressed();
    }

    @Override
    public void onChange(String id) {
        if (screen == Screen.CHAT && id.equals(chatId)) renderMessages(true);
        else if (screen == Screen.PROJECT) show();
    }

    private void show() {
        if (screen == Screen.CHAT && store.chat(chatId) == null) screen = Screen.PROJECT;
        if (screen == Screen.PROJECT && store.project(projectId) == null) screen = Screen.PROJECTS;
        frame.removeAllViews();
        msgList = null;
        switch (screen) {
            case PROJECTS: frame.addView(projectsScreen()); break;
            case PROJECT: frame.addView(projectScreen()); break;
            case CHAT: frame.addView(chatScreen()); break;
        }
    }

    // ---------- projects ----------

    private View projectsScreen() {
        LinearLayout page = column();
        page.setPadding(dp(20), dp(28), dp(20), dp(20));
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text("Illuminati", 30, TEXT, true);
        head.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView gear = text("Settings", 15, GOLD, false);
        gear.setPadding(dp(12), dp(8), 0, dp(8));
        gear.setOnClickListener(v -> startActivity(new Intent(this, MainActivity.class)));
        head.addView(gear);
        page.addView(head);
        page.addView(spaced(text("Your AI council", 15, MUTED, false), 2, 14));

        List<String> on = council.enabledModels();
        LinearLayout c = card();
        if (on.isEmpty()) {
            c.addView(text("Set up the models first", 16, TEXT, true));
            c.addView(spaced(text("Install, sign in and pass the safety tests in Settings.", 14, MUTED, false), 4, 8));
            c.addView(button("Open Settings", true, v -> startActivity(new Intent(this, MainActivity.class))));
        } else {
            String arch = architect(on);
            c.addView(text("Council", 13, MUTED, false));
            StringBuilder crit = new StringBuilder();
            for (String id : on) if (!id.equals(arch)) crit.append(crit.length() > 0 ? ", " : "").append(nice(id));
            c.addView(spaced(text(nice(arch) + " designs · " + (crit.length() == 0 ? "no critics" : crit + " review"),
                    15, TEXT, false), 4, 2));
            TextView change = text("Change architect", 14, GOLD, false);
            change.setPadding(0, dp(8), 0, 0);
            change.setOnClickListener(v -> pickArchitect(on));
            c.addView(change);
        }
        page.addView(c);

        page.addView(button("+  New project", true, v -> editProject(null)));
        page.addView(spaced(text("Projects", 13, MUTED, false), 16, 6));
        for (JSONObject p : store.projects()) {
            LinearLayout pc = card();
            pc.addView(text(p.optString("name"), 17, TEXT, true));
            int n = p.optJSONArray("chats").length();
            String instr = p.optString("instructions").trim();
            pc.addView(spaced(text(n + (n == 1 ? " chat" : " chats") + " · " + ago(p.optLong("updated"))
                    + (instr.isEmpty() ? "" : "\n" + clip(instr, 90)), 13, MUTED, false), 4, 0));
            String id = p.optString("id");
            pc.setOnClickListener(v -> { projectId = id; screen = Screen.PROJECT; show(); });
            pc.setOnLongClickListener(v -> { confirm("Delete project \u201C" + p.optString("name")
                    + "\u201D and its chats?", () -> { store.deleteProject(id); show(); }); return true; });
            page.addView(pc);
        }
        return scroll(page);
    }

    private String architect(List<String> on) {
        String a = store.setting("architect", "claude");
        return on.contains(a) ? a : on.get(0);
    }

    private void pickArchitect(List<String> on) {
        String[] names = new String[on.size()];
        for (int i = 0; i < on.size(); i++) names[i] = nice(on.get(i));
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Who designs the answer?")
                .setItems(names, (d, i) -> { store.setSetting("architect", on.get(i)); show(); })
                .show();
    }

    private void editProject(JSONObject p) {
        LinearLayout box = column();
        box.setPadding(dp(20), dp(8), dp(20), 0);
        EditText name = field("Project name", false);
        EditText instr = field("Instructions for the council (optional): context, goals, constraints, style", true);
        if (p != null) { name.setText(p.optString("name")); instr.setText(p.optString("instructions")); }
        box.addView(name);
        box.addView(spaced(instr, 10, 0));
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle(p == null ? "New project" : "Edit project")
                .setView(box)
                .setPositiveButton("Save", (d, w) -> {
                    String n = name.getText().toString().trim();
                    if (n.isEmpty()) n = "Untitled";
                    if (p == null) { projectId = store.newProject(n, instr.getText().toString().trim()).optString("id"); screen = Screen.PROJECT; }
                    else store.updateProject(p.optString("id"), n, instr.getText().toString().trim());
                    show();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // ---------- one project ----------

    private View projectScreen() {
        JSONObject p = store.project(projectId);
        LinearLayout page = column();
        page.setPadding(dp(20), dp(16), dp(20), dp(20));
        page.addView(topBar(p.optString("name"), () -> { screen = Screen.PROJECTS; show(); }));

        LinearLayout ic = card();
        ic.addView(text("Instructions", 13, MUTED, false));
        String instr = p.optString("instructions").trim();
        ic.addView(spaced(text(instr.isEmpty() ? "None yet. Tap to tell the council what this project is about."
                : instr, 14, instr.isEmpty() ? MUTED : TEXT, false), 4, 0));
        ic.setOnClickListener(v -> editProject(p));
        page.addView(ic);

        page.addView(button("+  New chat", true, v -> {
            chatId = store.newChat(projectId).optString("id");
            screen = Screen.CHAT;
            show();
        }));
        List<JSONObject> chats = store.chats(projectId);
        page.addView(spaced(text(chats.isEmpty() ? "No chats yet" : "Chats", 13, MUTED, false), 16, 6));
        for (JSONObject c : chats) {
            String id = c.optString("id");
            LinearLayout cc = card();
            cc.addView(text(c.optString("title"), 16, TEXT, false));
            String state = council.isRunning(id) ? "debating now…" : lastState(id);
            cc.addView(spaced(text(ago(c.optLong("updated")) + (state.isEmpty() ? "" : " · " + state), 13,
                    council.isRunning(id) ? GOLD : MUTED, false), 4, 0));
            cc.setOnClickListener(v -> { chatId = id; screen = Screen.CHAT; show(); });
            cc.setOnLongClickListener(v -> { confirm("Delete this chat?", () -> { store.deleteChat(id); show(); }); return true; });
            page.addView(cc);
        }
        return scroll(page);
    }

    private String lastState(String id) {
        List<JSONObject> m = store.messages(id);
        for (int i = m.size() - 1; i >= 0; i--)
            if ("final".equals(m.get(i).optString("role"))) return stateLabel(m.get(i).optString("state"));
        return "";
    }

    // ---------- chat ----------

    private View chatScreen() {
        JSONObject c = store.chat(chatId);
        LinearLayout root = column();
        LinearLayout top = column();
        top.setPadding(dp(20), dp(16), dp(20), 0);
        top.addView(topBar(c.optString("title"), () -> { screen = Screen.PROJECT; show(); }));
        root.addView(top);

        msgList = column();
        msgList.setPadding(dp(16), 0, dp(16), dp(12));
        msgScroll = new ScrollView(this);
        msgScroll.addView(msgList);
        root.addView(msgScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        LinearLayout bottom = column();
        bottom.setPadding(dp(16), dp(6), dp(16), dp(12));
        bottom.setBackgroundColor(BG);
        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        statusLine = text("", 13, GOLD, false);
        statusRow.addView(statusLine, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        stopBtn = text("Stop", 14, RED, true);
        stopBtn.setPadding(dp(12), dp(6), dp(4), dp(6));
        stopBtn.setOnClickListener(v -> council.stop(chatId));
        statusRow.addView(stopBtn);
        bottom.addView(statusRow);
        bottom.addView(modeRow());

        LinearLayout composer = new LinearLayout(this);
        composer.setGravity(Gravity.BOTTOM);
        composer.setPadding(dp(14), dp(6), dp(6), dp(6));
        composer.setBackground(rounded(CARD, LINE, 22));
        input = new EditText(this);
        input.setHint("Ask the council…");
        input.setHintTextColor(MUTED);
        input.setTextColor(TEXT);
        input.setTextSize(16);
        input.setBackground(null);
        input.setMaxLines(6);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        composer.addView(input, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        sendBtn = text("\u2191", 20, BG, true);
        sendBtn.setGravity(Gravity.CENTER);
        sendBtn.setBackground(rounded(GOLD, GOLD, 20));
        sendBtn.setOnClickListener(v -> send());
        composer.addView(sendBtn, new LinearLayout.LayoutParams(dp(40), dp(40)));
        bottom.addView(spaced(composer, 6, 0));
        root.addView(bottom);
        renderMessages(false);
        msgScroll.post(() -> msgScroll.fullScroll(View.FOCUS_DOWN));
        return root;
    }

    private View modeRow() {
        LinearLayout row = new LinearLayout(this);
        row.setPadding(0, dp(6), 0, 0);
        String cur = store.setting("mode", "standard");
        String[][] modes = {{"quick", "Quick"}, {"standard", "Standard"}, {"deep", "Deep"}};
        for (String[] m : modes) {
            TextView chip = text(m[1], 13, m[0].equals(cur) ? BG : MUTED, m[0].equals(cur));
            chip.setPadding(dp(12), dp(5), dp(12), dp(5));
            chip.setBackground(rounded(m[0].equals(cur) ? GOLD : CARD, m[0].equals(cur) ? GOLD : LINE, 14));
            chip.setOnClickListener(v -> {
                store.setSetting("mode", m[0]);
                ViewGroup parent = (ViewGroup) row.getParent();
                int i = parent.indexOfChild(row);
                parent.removeViewAt(i);
                parent.addView(modeRow(), i);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(8);
            row.addView(chip, lp);
        }
        TextView hint = text(cur.equals("quick") ? "1 critic, 2 rounds" : cur.equals("deep") ? "2 critics, 5 rounds" : "2 critics, 3 rounds",
                12, MUTED, false);
        hint.setPadding(dp(4), dp(6), 0, 0);
        row.addView(hint);
        return row;
    }

    private void send() {
        String t = input.getText().toString().trim();
        if (t.isEmpty() || council.isRunning(chatId)) return;
        if (council.enabledModels().isEmpty()) { toast("No model has passed the safety tests yet. Open Settings."); return; }
        input.setText("");
        council.ask(chatId, t, store.setting("mode", "standard"));
        renderMessages(true);
    }

    private void renderMessages(boolean scrollDown) {
        if (msgList == null) return;
        boolean busy = council.isRunning(chatId);
        statusLine.setText(busy ? council.status(chatId) : "");
        stopBtn.setVisibility(busy ? View.VISIBLE : View.GONE);
        sendBtn.setAlpha(busy ? 0.4f : 1f);
        msgList.removeAllViews();
        List<JSONObject> msgs = store.messages(chatId);
        if (msgs.isEmpty()) {
            LinearLayout e = column();
            e.setPadding(dp(8), dp(48), dp(8), 0);
            e.addView(text("Ask anything", 22, TEXT, true));
            e.addView(spaced(text("One model drafts the answer, the others review it, and it's revised until "
                    + "they agree. You see the final answer; tap \u201CDebate\u201D to see how they got there.", 15, MUTED, false), 8, 0));
            msgList.addView(e);
            return;
        }
        // Group into turns: a user message, the debate, and the final answer.
        List<List<JSONObject>> turns = new ArrayList<>();
        for (JSONObject m : msgs) {
            if ("user".equals(m.optString("role")) || turns.isEmpty()) turns.add(new ArrayList<>());
            turns.get(turns.size() - 1).add(m);
        }
        for (int t = 0; t < turns.size(); t++) renderTurn(t, turns.get(t), busy && t == turns.size() - 1);
        if (scrollDown) msgScroll.post(() -> msgScroll.fullScroll(View.FOCUS_DOWN));
    }

    private void renderTurn(int index, List<JSONObject> turn, boolean live) {
        JSONObject fin = null;
        List<JSONObject> debate = new ArrayList<>();
        for (JSONObject m : turn) {
            String r = m.optString("role");
            if ("user".equals(r)) msgList.addView(userBubble(m.optString("text")));
            else if ("final".equals(r)) fin = m;
            else debate.add(m);
        }
        String key = chatId + ":" + index;
        boolean open = live || expandedTurns.contains(key);
        if (!debate.isEmpty() && !live) {
            int rounds = 0;
            for (JSONObject m : debate) if ("review".equals(m.optString("kind"))) rounds = Math.max(rounds, m.optInt("version"));
            TextView tog = text((open ? "\u25BE  " : "\u25B8  ") + "Debate · " + debate.size() + " steps"
                    + (rounds > 0 ? " · " + rounds + (rounds == 1 ? " round" : " rounds") : ""), 13, MUTED, false);
            tog.setPadding(dp(4), dp(10), 0, dp(4));
            tog.setOnClickListener(v -> { if (!expandedTurns.remove(key)) expandedTurns.add(key); renderMessages(false); });
            msgList.addView(tog);
        }
        if (open) {
            int lastArch = -1;  // while live, the newest draft is shown in full
            for (int i = 0; i < debate.size(); i++)
                if ("agent".equals(debate.get(i).optString("role")) && !"review".equals(debate.get(i).optString("kind"))) lastArch = i;
            for (int i = 0; i < debate.size(); i++) msgList.addView(debateItem(debate.get(i), live && i == lastArch));
        }
        if (fin != null) msgList.addView(finalCard(fin));
    }

    private View userBubble(String s) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setGravity(Gravity.END);
        wrap.setPadding(dp(48), dp(14), 0, dp(4));
        TextView t = text(s, 16, TEXT, false);
        t.setTextIsSelectable(true);
        t.setPadding(dp(14), dp(10), dp(14), dp(10));
        t.setBackground(rounded(CARD2, CARD2, 18));
        wrap.addView(t);
        return wrap;
    }

    private View debateItem(JSONObject m, boolean expanded) {
        String role = m.optString("role");
        if ("note".equals(role)) {
            TextView n = text(m.optString("text"), 13, MUTED, false);
            n.setTypeface(null, Typeface.ITALIC);
            n.setPadding(dp(4), dp(6), 0, dp(6));
            return n;
        }
        LinearLayout c = column();
        c.setPadding(dp(14), dp(12), dp(14), dp(12));
        c.setBackground(rounded(CARD, LINE, 14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        c.setLayoutParams(lp);
        String kind = m.optString("kind");
        String secs = m.has("seconds") ? " · " + Math.round(m.optDouble("seconds")) + " s" : "";
        if ("review".equals(kind)) {
            boolean ok = "approved".equals(m.optString("verdict"));
            c.addView(text(m.optString("name") + " · Critic · reviewed v" + m.optInt("version") + secs, 12, MUTED, false));
            JSONArray issues = m.optJSONArray("issues");
            int n = issues == null ? 0 : issues.length();
            c.addView(spaced(text(ok ? "\u2713 Approved" + (n > 0 ? " with " + n + " minor note" + (n == 1 ? "" : "s") : "")
                    : "Changes requested · " + n + (n == 1 ? " issue" : " issues"), 15, ok ? GREEN : ORANGE, true), 4, 2));
            for (int i = 0; i < n; i++) {
                JSONObject is = issues.optJSONObject(i);
                String sev = is.optString("severity");
                SpannableStringBuilder sb = new SpannableStringBuilder();
                sb.append(sev).append("  ");
                sb.setSpan(new ForegroundColorSpan("P1".equals(sev) ? RED : "P2".equals(sev) ? ORANGE : MUTED), 0, sev.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new StyleSpan(Typeface.BOLD), 0, sev.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.append(is.optString("problem"));
                if (!is.optString("fix").isEmpty()) {
                    int s0 = sb.length();
                    sb.append("\nFix: ").append(is.optString("fix"));
                    sb.setSpan(new ForegroundColorSpan(MUTED), s0, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                TextView it = text("", 14, TEXT, false);
                it.setText(sb);
                it.setTextIsSelectable(true);
                it.setPadding(0, dp(6), 0, 0);
                c.addView(it);
            }
        } else {
            boolean draft = "draft".equals(kind);
            c.addView(text(m.optString("name") + " · Architect · " + (draft ? "draft" : "revision") + " v" + m.optInt("version") + secs, 12, GOLD, false));
            TextView body = text("", 15, TEXT, false);
            body.setText(md(m.optString("text")));
            body.setPadding(0, dp(6), 0, 0);
            if (!expanded) {
                body.setMaxLines(6);
                body.setEllipsize(android.text.TextUtils.TruncateAt.END);
                TextView more = text("Show all", 13, GOLD, false);
                more.setPadding(0, dp(6), 0, 0);
                more.setOnClickListener(v -> {
                    boolean full = body.getMaxLines() == Integer.MAX_VALUE;
                    body.setMaxLines(full ? 6 : Integer.MAX_VALUE);
                    body.setTextIsSelectable(!full);
                    more.setText(full ? "Show all" : "Show less");
                });
                c.addView(body);
                c.addView(more);
            } else {
                body.setTextIsSelectable(true);
                c.addView(body);
            }
        }
        return c;
    }

    private View finalCard(JSONObject f) {
        String state = f.optString("state");
        String answer = f.optString("final");
        boolean good = "CONVERGED".equals(state);
        boolean hasAnswer = !answer.isEmpty();
        LinearLayout c = column();
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        c.setBackground(rounded(CARD, hasAnswer ? (good ? GOLD : ORANGE) : RED, 16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        c.setLayoutParams(lp);
        c.addView(text(stateLabel(state), 13, hasAnswer ? (good ? GOLD : ORANGE) : RED, true));
        String summary = f.optString("summary");
        if (!summary.isEmpty() && !good)
            c.addView(spaced(text(summary, 13, MUTED, false), 4, 0));
        if (hasAnswer) {
            TextView body = text("", 16, TEXT, false);
            body.setText(md(answer));
            body.setTextIsSelectable(true);
            body.setLineSpacing(0, 1.15f);
            c.addView(spaced(body, 8, 0));
            TextView copy = text("Copy", 14, GOLD, false);
            copy.setPadding(0, dp(10), 0, 0);
            copy.setOnClickListener(v -> {
                ((ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("answer", answer));
                toast("Copied");
            });
            c.addView(copy);
        }
        return c;
    }

    private static String stateLabel(String s) {
        switch (s) {
            case "CONVERGED": return "Final answer · all critics approved";
            case "ROUND_LIMIT_REACHED": return "Final answer · round limit reached, open issues may remain";
            case "PARTIAL_REVIEW": return "Final answer · only partly reviewed";
            case "PAUSED_AUTH": return "Paused · a model needs signing in again";
            case "PAUSED_QUOTA": return "Paused · a model hit its plan limit";
            case "CANCELLED": return "Stopped";
            case "FAILED": return "Failed";
            default: return s;
        }
    }

    // ---------- tiny Markdown: headings, bullets, **bold**, `code` ----------

    private static final Pattern BOLD = Pattern.compile("\\*\\*(.+?)\\*\\*");
    private static final Pattern CODE = Pattern.compile("`([^`]+)`");

    private CharSequence md(String src) {
        SpannableStringBuilder out = new SpannableStringBuilder();
        String[] lines = src.replace("\r", "").split("\n", -1);
        boolean fence = false;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.trim().startsWith("```")) { fence = !fence; continue; }
            int start = out.length();
            if (fence) {
                out.append(line);
                out.setSpan(new TypefaceSpan("monospace"), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else {
                int h = 0;
                while (h < line.length() && h < 6 && line.charAt(h) == '#') h++;
                if (h > 0 && h < line.length() && line.charAt(h) == ' ') {
                    inline(out, line.substring(h + 1));
                    out.setSpan(new StyleSpan(Typeface.BOLD), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    out.setSpan(new RelativeSizeSpan(h == 1 ? 1.3f : h == 2 ? 1.18f : 1.08f), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                } else {
                    String t = line;
                    Matcher bm = Pattern.compile("^(\\s*)[-*] (.*)").matcher(t);
                    if (bm.matches()) t = bm.group(1) + "\u2022 " + bm.group(2);
                    inline(out, t);
                }
            }
            if (i < lines.length - 1) out.append('\n');
        }
        return out;
    }

    private void inline(SpannableStringBuilder out, String s) {
        // code first (so ** inside code stays literal), then bold
        int pos = 0;
        Matcher m = CODE.matcher(s);
        while (m.find()) {
            bold(out, s.substring(pos, m.start()));
            int st = out.length();
            out.append(m.group(1));
            out.setSpan(new TypefaceSpan("monospace"), st, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            out.setSpan(new ForegroundColorSpan(GOLD), st, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            pos = m.end();
        }
        bold(out, s.substring(pos));
    }

    private void bold(SpannableStringBuilder out, String s) {
        int pos = 0;
        Matcher m = BOLD.matcher(s);
        while (m.find()) {
            out.append(s, pos, m.start());
            int st = out.length();
            out.append(m.group(1));
            out.setSpan(new StyleSpan(Typeface.BOLD), st, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            pos = m.end();
        }
        out.append(s.substring(pos));
    }

    // ---------- helpers ----------

    private String nice(String id) {
        try {
            for (Models.Model m : Models.load(this)) if (m.id.equals(id)) return m.name;
        } catch (Exception ignored) { }
        return id;
    }

    private View topBar(String title, Runnable back) {
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, 0, 0, dp(10));
        TextView b = text("\u2039", 30, TEXT, false);
        b.setPadding(0, 0, dp(14), dp(4));
        b.setOnClickListener(v -> back.run());
        bar.addView(b);
        TextView t = text(title, 19, TEXT, true);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        bar.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        return bar;
    }

    private void confirm(String q, Runnable yes) {
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setMessage(q)
                .setPositiveButton("Delete", (d, w) -> yes.run())
                .setNegativeButton("Cancel", null)
                .show();
    }

    private EditText field(String hint, boolean multi) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setHintTextColor(MUTED);
        e.setTextColor(TEXT);
        e.setTextSize(15);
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

    private static String clip(String s, int n) {
        s = s.replaceAll("\\s+", " ");
        return s.length() > n ? s.substring(0, n) + "…" : s;
    }

    private static String ago(long t) {
        if (t <= 0) return "";
        return DateUtils.getRelativeTimeSpanString(t, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString();
    }

    private ScrollView scroll(View v) {
        ScrollView s = new ScrollView(this);
        s.addView(v);
        return s;
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private LinearLayout card() {
        LinearLayout c = column();
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        c.setBackground(rounded(CARD, LINE, 16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        c.setLayoutParams(lp);
        return c;
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return t;
    }

    private TextView button(String label, boolean primary, View.OnClickListener l) {
        TextView b = text(label, 16, primary ? BG : GOLD, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(16), dp(13), dp(16), dp(13));
        b.setBackground(rounded(primary ? GOLD : CARD, GOLD, 24));
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        lp.bottomMargin = dp(4);
        b.setLayoutParams(lp);
        return b;
    }

    private <T extends View> T spaced(T v, int topDp, int bottomDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topDp);
        lp.bottomMargin = dp(bottomDp);
        v.setLayoutParams(lp);
        return v;
    }

    private GradientDrawable rounded(int fill, int stroke, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        g.setStroke(dp(1), stroke);
        return g;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
